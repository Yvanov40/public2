package app.clavier;

import android.content.ClipData;
import android.content.ClipDescription;
import android.content.ClipboardManager;
import android.content.Context;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.util.AtomicFile;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * L'historique du presse-papiers : textes et images copiés, gardés sur le téléphone seulement
 * (hors des sauvegardes). Les mots de passe signalés par Android ne sont jamais gardés.
 * S'utilise depuis le fil principal ; les fichiers sont écrits à côté.
 */
final class Presse {

    static final int MAX = 40, MAX_IMAGES = 15, MAX_TEXTE = 50_000;
    static final long DUREE = 7 * 24 * 3600_000L;

    static final class Element {
        String texte;          // ou bien :
        String fichier, type;  // une image
        String source = "";    // adresse d'origine de l'image, pour ne pas la garder deux fois
        long quand;
        boolean epingle;
        boolean image() { return fichier != null; }
    }

    private final Context c;
    private final File dossier;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService fil = Executors.newSingleThreadExecutor();
    private final ArrayList<Element> liste = new ArrayList<>();
    private String vu = ""; // dernière copie déjà traitée
    private String enCours = "";
    /** Prévenu quand la liste change. */
    Runnable change;

    Presse(Context ctx) {
        c = ctx.getApplicationContext();
        dossier = new File(c.getNoBackupFilesDir(), "presse");
        lire();
    }

    File image(Element e) { return new File(dossier, e.fichier); }

    /** Épinglés d'abord, puis du plus récent au plus ancien. */
    List<Element> liste() {
        trier();
        return new ArrayList<>(liste);
    }

    /** Range ce qui vient d'être copié. */
    void noter() {
        try {
            ClipboardManager m = c.getSystemService(ClipboardManager.class);
            ClipDescription d = m == null ? null : m.getPrimaryClipDescription();
            if (d == null) return;
            boolean secret = d.getExtras() != null && d.getExtras().getBoolean("android.content.extra.IS_SENSITIVE", false);
            if (secret) return;
            Images.Copie im = Images.copiee(c);
            ClipData k = im != null ? null : m.getPrimaryClip();
            CharSequence t = k == null || k.getItemCount() == 0 ? null : k.getItemAt(0).getText();
            // déjà traitée ? (elle a pu être effacée de l'historique depuis)
            String cle = d.getTimestamp() + ":" + (im != null ? im.uri.toString() : String.valueOf(t)).hashCode();
            if (cle.equals(vu)) return;
            vu = cle;
            if (im != null) { noterImage(im); return; }
            if (t == null || t.toString().trim().isEmpty() || t.length() > MAX_TEXTE) return;
            Element e = new Element();
            e.texte = t.toString();
            ajouter(e);
        } catch (RuntimeException e) {
            // presse-papiers illisible : on n'ajoute rien
        }
    }

    private void noterImage(Images.Copie im) {
        String s = im.uri.toString();
        for (Element e : liste) if (e.image() && e.source.equals(s)) { e.quand = maintenant(); fini(); return; }
        if (enCours.equals(s)) return; // Android prévient parfois deux fois
        enCours = s;
        fil.execute(() -> {
            File f = null;
            try { f = Images.copier(c, im, dossier); } catch (IOException ignored) { }
            File g = f;
            main.post(() -> {
                enCours = "";
                if (g == null) return;
                Element e = new Element();
                e.fichier = g.getName();
                e.type = im.type;
                e.source = s;
                ajouter(e);
            });
        });
    }

    /** L'heure, toujours après la copie la plus récente : l'ordre reste juste. */
    private long maintenant() {
        long t = System.currentTimeMillis();
        for (Element e : liste) t = Math.max(t, e.quand + 1);
        return t;
    }

    private void ajouter(Element e) {
        if (!e.image()) for (int i = 0; i < liste.size(); i++)
            if (e.texte.equals(liste.get(i).texte)) { e.epingle = liste.remove(i).epingle; break; }
        e.quand = maintenant();
        liste.add(e);
        fini();
    }

    void epingler(Element e) {
        e.epingle = !e.epingle;
        fini();
    }

    void supprimer(Element e) {
        if (liste.remove(e)) jeter(e);
        fini();
    }

    /** Tout sauf ce qui est épinglé. */
    void vider() {
        for (Element e : new ArrayList<>(liste)) if (!e.epingle) { liste.remove(e); jeter(e); }
        fini();
    }

    private void jeter(Element e) {
        if (!e.image()) return;
        File f = image(e);
        fil.execute(f::delete);
    }

    private void trier() {
        liste.sort((a, b) -> a.epingle != b.epingle ? (a.epingle ? -1 : 1) : Long.compare(b.quand, a.quand));
        int n = 0, im = 0;
        long limite = System.currentTimeMillis() - DUREE;
        for (Element e : new ArrayList<>(liste)) {
            if (e.epingle) continue;
            n++;
            if (e.image()) im++;
            if (n > MAX || e.image() && im > MAX_IMAGES || e.quand < limite) { liste.remove(e); jeter(e); }
        }
    }

    private void fini() {
        trier();
        ecrire();
        if (change != null) change.run();
    }

    // ---------------------------------------------------------------- fichier

    private void lire() {
        try {
            JSONObject o = new JSONObject(new String(new AtomicFile(new File(dossier, "liste.json")).readFully(), StandardCharsets.UTF_8));
            vu = o.optString("vu");
            JSONArray a = o.getJSONArray("liste");
            for (int i = 0; i < a.length(); i++) {
                JSONObject x = a.getJSONObject(i);
                Element e = new Element();
                e.quand = x.getLong("quand");
                e.epingle = x.optBoolean("epingle");
                if (x.has("texte")) e.texte = x.getString("texte");
                else {
                    e.fichier = x.getString("fichier");
                    e.type = x.getString("type");
                    e.source = x.optString("source");
                    if (!image(e).isFile()) continue;
                }
                liste.add(e);
            }
        } catch (IOException | JSONException e) {
            // rien de gardé pour l'instant
        }
    }

    private void ecrire() {
        JSONObject o = new JSONObject();
        try {
            JSONArray a = new JSONArray();
            for (Element e : liste) {
                JSONObject x = new JSONObject().put("quand", e.quand).put("epingle", e.epingle);
                if (e.image()) x.put("fichier", e.fichier).put("type", e.type).put("source", e.source);
                else x.put("texte", e.texte);
                a.put(x);
            }
            o.put("vu", vu).put("liste", a);
        } catch (JSONException e) {
            return;
        }
        byte[] b = o.toString().getBytes(StandardCharsets.UTF_8);
        fil.execute(() -> {
            if (!dossier.isDirectory() && !dossier.mkdirs()) return;
            AtomicFile f = new AtomicFile(new File(dossier, "liste.json"));
            FileOutputStream s = null;
            try {
                s = f.startWrite();
                s.write(b);
                f.finishWrite(s);
            } catch (IOException e) {
                f.failWrite(s);
            }
        });
    }

    void fermer() {
        change = null;
        fil.shutdown();
    }
}

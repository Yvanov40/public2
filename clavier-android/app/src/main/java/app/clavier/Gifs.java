package app.clavier;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.BitmapFactory;
import android.graphics.Outline;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.util.LruCache;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.view.animation.DecelerateInterpolator;
import android.widget.AbsListView;
import android.widget.BaseAdapter;
import android.widget.FrameLayout;
import android.widget.GridView;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Les GIF, à la place des touches. Pour chercher, le panneau se réduit à sa barre et les touches reviennent dessous. */
final class Gifs extends FrameLayout {

    interface Actions {
        /** lien : à écrire si l'appli n'accepte pas les GIF (ou null). */
        void envoyer(Giphy.Gif g);
        void saisie(boolean oui);
        void reglages();
        void fermer();
    }

    static final int HAUT = 46, GARDES = 18;
    private static final String[] IDEES = {"Merci", "Bravo", "Mdr", "Bonjour", "Bonne nuit", "Bisous", "Oui", "Non", "Anniversaire", "Fatigué", "Triste", "Amour", "Courage", "Surprise", "Café", "Week-end"};
    private static final ExecutorService FIL = Executors.newFixedThreadPool(4, r -> { Thread t = new Thread(r, "gif"); t.setDaemon(true); return t; });
    private static final LruCache<String, byte[]> APERCUS = new LruCache<String, byte[]>(10 << 20) {
        @Override protected int sizeOf(String k, byte[] b) { return b.length; }
    };

    private final Handler main = new Handler(Looper.getMainLooper());
    private final Palette p;
    private final Ui ui;
    private final Actions actions;
    private final String cle;
    private final LinearLayout corps;
    private final TextView champ, message, bouton;
    private final GridView grille;
    private final List<TextView> puces = new ArrayList<>();
    private final StringBuilder texte = new StringBuilder();
    private List<Giphy.Gif> liste = new ArrayList<>();
    private String cherche = ""; // ce que la grille montre ; null : les GIF déjà envoyés
    private int demande;         // les réponses en retard sont ignorées
    private boolean charge, fin, saisie;

    Gifs(Context c, Palette p, Prefs f, Actions a) {
        super(c);
        this.p = p;
        actions = a;
        ui = new Ui(c, p);
        cle = ui.sp.getString("gifCle", "").trim();

        LinearLayout col = ui.col();
        addView(col, new LayoutParams(-1, -1));
        LinearLayout haut = ui.row();
        haut.setBackgroundColor(p.bg1);
        haut.setClickable(true);
        haut.setPadding(ui.px(8), ui.px(4), ui.px(8), ui.px(4));
        haut.addView(ui.iconButton(Icones.GAUCHE, "Retour", v -> { if (saisie) saisir(false); else actions.fermer(); }), Ui.lp(ui.px(46), ui.px(38), 0));
        champ = ui.text("", 15.5f, p.dim, false);
        champ.setSingleLine(true);
        champ.setEllipsize(TextUtils.TruncateAt.START);
        champ.setGravity(Gravity.CENTER_VERTICAL);
        champ.setPadding(ui.px(14), 0, ui.px(10), 0);
        champ.setBackground(ui.round(p.keySpecial, 19));
        champ.setContentDescription("Chercher un GIF");
        champ.setOnClickListener(v -> { if (!saisie) saisir(true); });
        LinearLayout.LayoutParams l = Ui.lp(0, ui.px(38), 1);
        l.setMargins(ui.px(8), 0, ui.px(8), 0);
        haut.addView(champ, l);
        haut.addView(ui.iconButton(Icones.LOUPE, "Chercher", v -> { if (saisie) valider(); else saisir(true); }), Ui.lp(ui.px(46), ui.px(38), 0));
        col.addView(haut, Ui.lp(-1, ui.px(HAUT), 0));

        corps = ui.col();
        corps.setClickable(true);
        corps.setBackground(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, new int[]{p.bg1, p.bg2}));
        col.addView(corps, Ui.lp(-1, 0, 1));
        LinearLayout rangee = ui.row();
        rangee.setPadding(ui.px(8), ui.px(2), ui.px(8), ui.px(6));
        puce(rangee, "Du moment", "");
        puce(rangee, "Envoyés", null);
        for (String s : IDEES) puce(rangee, s, s);
        HorizontalScrollView d = new HorizontalScrollView(c);
        d.setHorizontalScrollBarEnabled(false);
        d.addView(rangee);
        corps.addView(d);

        FrameLayout milieu = new FrameLayout(c);
        grille = new GridView(c);
        grille.setNumColumns(ClavierView.couche(c) ? 6 : 3);
        grille.setHorizontalSpacing(ui.px(6));
        grille.setVerticalSpacing(ui.px(6));
        grille.setVerticalScrollBarEnabled(false);
        grille.setSelector(new android.graphics.drawable.ColorDrawable(0));
        grille.setPadding(ui.px(8), 0, ui.px(8), ui.px(6));
        grille.setClipToPadding(false);
        grille.setAdapter(contenu);
        grille.setOnItemClickListener((g, v, i, id) -> actions.envoyer(liste.get(i)));
        grille.setOnScrollListener(new AbsListView.OnScrollListener() {
            @Override public void onScrollStateChanged(AbsListView v, int etat) { }
            @Override public void onScroll(AbsListView v, int premier, int vus, int total) {
                if (total > 0 && premier > 0 && premier + vus >= total - 3 && total < 4 * Giphy.PAGE) suite();
            }
        });
        milieu.addView(grille, new LayoutParams(-1, -1));
        LinearLayout centre = ui.col();
        centre.setGravity(Gravity.CENTER);
        centre.setPadding(ui.px(24), 0, ui.px(24), 0);
        message = ui.text("", 14.5f, p.dim, false);
        message.setGravity(Gravity.CENTER);
        centre.addView(message, Ui.lp(-2, -2, 0));
        bouton = ui.button("Ajouter ma clé", true, v -> actions.reglages());
        LinearLayout.LayoutParams lb = Ui.lp(-2, -2, 0);
        lb.topMargin = ui.px(12);
        centre.addView(bouton, lb);
        milieu.addView(centre, new LayoutParams(-1, -1));
        corps.addView(milieu, Ui.lp(-1, 0, 1));
        TextView source = ui.text("Powered by GIPHY", 10.5f, p.dim, true); // demandé par GIPHY
        source.setGravity(Gravity.CENTER);
        source.setPadding(0, ui.px(2), 0, ui.px(5));
        corps.addView(source, Ui.lp(-1, -2, 0));

        montrer(cle.isEmpty() && !gardes(c).isEmpty() ? null : "");
        if (f.anim) {
            setAlpha(0);
            setTranslationY(ui.px(40));
            animate().alpha(1).translationY(0).setDuration(200).setInterpolator(new DecelerateInterpolator(2f));
        }
    }

    private void puce(LinearLayout r, String nom, String q) {
        TextView t = ui.text(nom, 13.5f, p.text, true);
        t.setGravity(Gravity.CENTER);
        t.setPadding(ui.px(13), 0, ui.px(13), 0);
        t.setTag(q);
        t.setOnClickListener(v -> { texte.setLength(0); montrer(q); });
        LinearLayout.LayoutParams l = Ui.lp(-2, ui.px(32), 0);
        l.setMarginEnd(ui.px(6));
        r.addView(t, l);
        puces.add(t);
    }

    // ---------------------------------------------------------------- recherche

    boolean saisie() { return saisie; }

    /** Les touches reviennent sous la barre pour écrire, ou laissent la place aux GIF. */
    void saisir(boolean oui) {
        if (oui == saisie) return;
        if (oui && cle.isEmpty()) { montrer(""); return; }
        saisie = oui;
        if (oui) texte.setLength(0);
        corps.setVisibility(oui ? GONE : VISIBLE);
        ViewGroup.LayoutParams l = getLayoutParams();
        if (l != null) { l.height = oui ? ui.px(HAUT) : -1; setLayoutParams(l); }
        actions.saisie(oui);
        afficher();
    }

    void valider() {
        String q = texte.toString().trim();
        saisir(false);
        montrer(q);
    }

    String texte() { return texte.toString(); }

    void texte(String s) {
        texte.setLength(0);
        texte.append(s.length() > 50 ? s.substring(0, 50) : s);
        afficher();
    }

    private void afficher() {
        boolean vide = texte.length() == 0;
        champ.setText(saisie ? texte + "|" : vide ? "Chercher un GIF" : texte);
        champ.setTextColor(saisie || !vide ? p.text : p.dim);
    }

    void montrer(String q) {
        cherche = q;
        liste = new ArrayList<>();
        fin = charge = false;
        demande++;
        for (TextView t : puces) {
            boolean oui = q == null ? t.getTag() == null : q.equals(t.getTag());
            t.setBackground(ui.ripple(oui ? ui.gradient(16) : ui.round(p.keySpecial, 16), 16));
            t.setTextColor(oui ? p.onAccent : p.text);
        }
        afficher();
        contenu.notifyDataSetChanged();
        grille.setSelection(0);
        if (q == null) {
            liste = gardes(getContext());
            fin = true;
            dire(liste.isEmpty() ? "Les GIF que vous envoyez restent ici." : "", false);
            contenu.notifyDataSetChanged();
        } else if (cle.isEmpty()) {
            dire("Les GIF viennent de GIPHY. Il faut une clé gratuite, à ajouter une seule fois.", true);
        } else {
            dire("Recherche…", false);
            suite();
        }
    }

    private void dire(String s, boolean clef) {
        message.setText(s);
        message.setVisibility(s.isEmpty() ? GONE : VISIBLE);
        bouton.setVisibility(clef ? VISIBLE : GONE);
    }

    private void suite() {
        if (charge || fin || cle.isEmpty() || cherche == null) return;
        charge = true;
        int n = demande, debut = liste.size();
        String q = cherche;
        FIL.execute(() -> {
            List<Giphy.Gif> r = null;
            String err = null;
            try { r = Giphy.chercher(cle, q, debut); } catch (IOException e) { err = Giphy.erreur(e); }
            List<Giphy.Gif> l = r;
            String m = err;
            main.post(() -> {
                if (n != demande) return;
                charge = false;
                if (l == null || l.isEmpty()) fin = true;
                if (l != null) for (Giphy.Gif g : l) {
                    boolean deja = false;
                    for (Giphy.Gif x : liste) if (x.id.equals(g.id)) { deja = true; break; }
                    if (!deja) liste.add(g);
                }
                contenu.notifyDataSetChanged();
                dire(!liste.isEmpty() ? "" : m != null ? m : "Aucun GIF pour « " + q + " ».", m != null && m.contains("clé"));
            });
        });
    }

    @Override protected void onDetachedFromWindow() {
        super.onDetachedFromWindow();
        demande++;
    }

    // ---------------------------------------------------------------- grille

    private final BaseAdapter contenu = new BaseAdapter() {
        @Override public int getCount() { return liste.size(); }
        @Override public Object getItem(int i) { return liste.get(i); }
        @Override public long getItemId(int i) { return i; }
        @Override public View getView(int i, View v, ViewGroup g) {
            ImageView t = (ImageView) v;
            if (t == null) {
                t = new ImageView(getContext());
                t.setLayoutParams(new GridView.LayoutParams(-1, ui.px(88)));
                t.setScaleType(ImageView.ScaleType.CENTER_CROP);
                t.setBackground(ui.round(p.key, 12));
                t.setOutlineProvider(new ViewOutlineProvider() {
                    @Override public void getOutline(View x, Outline o) { o.setRoundRect(0, 0, x.getWidth(), x.getHeight(), ui.px(12)); }
                });
                t.setClipToOutline(true);
            }
            Giphy.Gif x = liste.get(i);
            if (x.apercu.equals(t.getTag())) return t;
            t.setTag(x.apercu);
            t.setImageDrawable(null);
            t.setContentDescription(x.titre.isEmpty() ? "GIF" : x.titre);
            charger(t, x.apercu);
            return t;
        }
    };

    private void charger(ImageView v, String u) {
        int largeur = Math.max(160, getResources().getDisplayMetrics().widthPixels / (ClavierView.couche(getContext()) ? 6 : 3));
        FIL.execute(() -> {
            if (!u.equals(v.getTag())) return; // déjà défilé
            Drawable d = null;
            try {
                byte[] b = APERCUS.get(u);
                if (b == null) {
                    b = u.startsWith("/") ? Files.readAllBytes(new File(u).toPath()) : Giphy.reseau.lire(u);
                    APERCUS.put(u, b);
                }
                d = dessin(b, largeur);
            } catch (IOException | RuntimeException e) {
                // la case reste vide
            }
            Drawable x = d;
            main.post(() -> {
                if (x == null || !u.equals(v.getTag())) return;
                v.setImageDrawable(x);
                if (Build.VERSION.SDK_INT >= 28 && x instanceof android.graphics.drawable.AnimatedImageDrawable) ((android.graphics.drawable.AnimatedImageDrawable) x).start();
            });
        });
    }

    /** Animé à partir d'Android 9 ; avant, la première image. */
    private Drawable dessin(byte[] b, int largeur) throws IOException {
        if (Build.VERSION.SDK_INT >= 28) {
            return android.graphics.ImageDecoder.decodeDrawable(android.graphics.ImageDecoder.createSource(ByteBuffer.wrap(b)), (dec, info, src) -> {
                int w = info.getSize().getWidth(), h = info.getSize().getHeight();
                if (w > largeur) dec.setTargetSize(largeur, Math.max(1, h * largeur / w));
            });
        }
        return new BitmapDrawable(getResources(), BitmapFactory.decodeByteArray(b, 0, b.length));
    }

    // ---------------------------------------------------------------- GIF envoyés, gardés sur le téléphone

    private static File dossier(Context c) { return new File(c.getNoBackupFilesDir(), "gifs"); }

    private static SharedPreferences sp(Context c) { return c.getSharedPreferences("gifs", Context.MODE_PRIVATE); }

    static List<Giphy.Gif> gardes(Context c) {
        List<Giphy.Gif> r = new ArrayList<>();
        try {
            JSONArray a = new JSONArray(sp(c).getString("liste", "[]"));
            for (int i = 0; i < a.length(); i++) {
                JSONObject o = a.getJSONObject(i);
                Giphy.Gif g = new Giphy.Gif();
                g.id = o.getString("id");
                g.titre = o.optString("titre");
                g.lien = o.optString("lien");
                File f = new File(dossier(c), g.id + ".gif");
                if (!f.isFile()) continue;
                g.apercu = g.envoi = f.getPath();
                r.add(g);
            }
        } catch (JSONException e) {
            // liste abîmée : on repart de zéro
        }
        return r;
    }

    /** Le fichier du GIF, téléchargé au besoin (hors du fil principal). */
    static File fichier(Context c, Giphy.Gif g) throws IOException {
        File f = new File(dossier(c), g.id + ".gif");
        if (f.isFile() && f.length() > 0) return f;
        byte[] b = Giphy.reseau.lire(g.envoi);
        if (b.length < 6 || b[0] != 'G' || b[1] != 'I' || b[2] != 'F') throw new IOException("format non reconnu");
        if (!f.getParentFile().isDirectory() && !f.getParentFile().mkdirs()) throw new IOException("stockage plein");
        File t = File.createTempFile("gif", ".tmp", f.getParentFile());
        try (FileOutputStream o = new FileOutputStream(t)) { o.write(b); }
        if (!t.renameTo(f)) { t.delete(); throw new IOException("stockage plein"); }
        return f;
    }

    /** Range ce GIF en tête des envoyés ; garder faux (navigation privée) : ne laisse pas de trace. */
    static void retenir(Context c, Giphy.Gif g, boolean garder) {
        List<Giphy.Gif> l = gardes(c);
        boolean deja = l.removeIf(x -> x.id.equals(g.id));
        if (garder || deja) l.add(0, g);
        while (l.size() > GARDES) l.remove(l.size() - 1);
        JSONArray a = new JSONArray();
        java.util.HashSet<String> noms = new java.util.HashSet<>();
        try {
            for (Giphy.Gif x : l) { a.put(new JSONObject().put("id", x.id).put("titre", x.titre).put("lien", x.lien)); noms.add(x.id + ".gif"); }
        } catch (JSONException e) {
            return;
        }
        sp(c).edit().putString("liste", a.toString()).apply();
        File[] tous = dossier(c).listFiles();
        if (tous != null) for (File f : tous) if (!noms.contains(f.getName()) && System.currentTimeMillis() - f.lastModified() > 60000) f.delete();
    }
}

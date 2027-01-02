package app.clavier;

import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import android.content.pm.PackageInstaller;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.security.MessageDigest;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Mises à jour depuis la release GitHub « clavier ».
 * Avec le téléchargement du modèle de dictée (Ecoute), à la demande, c'est la seule communication réseau de l'appli.
 * Android refuse de toute façon une APK qui n'est pas signée avec la même clé.
 */
public final class MiseAJour {

    static final String URL_RELEASE = "https://api.github.com/repos/Yvanov40/public2/releases/tags/clavier";
    /** Petit fichier publié avec chaque version : l'API de GitHub, elle, refuse vite les réseaux mobiles partagés. */
    static final String DOSSIER = "https://github.com/Yvanov40/public2/releases/download/clavier/";
    static final String ACTION = "app.clavier.MAJ_ETAT";
    private static final Pattern NOM = Pattern.compile("clavier-v(\\d+)\\.apk");
    private static final long INTERVALLE = 12 * 3600_000L;

    public static final class Info {
        public int version;
        public String url, sha = "", notes = "";
    }

    public interface Suite { void fini(Info info, String erreur); }
    public interface Avance { void etat(int pourcent, String texte, boolean fini); }

    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final AtomicBoolean VERIF = new AtomicBoolean(), INSTALL = new AtomicBoolean();
    /** Écran de réglages ouvert : reçoit la suite de l'installation, même s'il a été recréé entre-temps. */
    static Avance ecran;
    static volatile int pourcent;
    static volatile String texte = "";
    /** Confirmation d'Android qui n'a pas pu s'afficher (on était dans une autre appli). */
    static Intent aConfirmer;
    private static final java.util.List<Suite> ATTENTE = new java.util.ArrayList<>();

    static boolean enCours() { return INSTALL.get(); }

    private MiseAJour() { }

    public static int version(Context c) {
        try {
            PackageInfo i = c.getPackageManager().getPackageInfo(c.getPackageName(), 0);
            return Build.VERSION.SDK_INT >= 28 ? (int) i.getLongVersionCode() : i.versionCode;
        } catch (Exception e) {
            return 0;
        }
    }

    /** Mise à jour déjà repérée et pas encore installée, ou null. */
    public static Info enAttente(Context c) {
        SharedPreferences s = Prefs.sp(c);
        Info i = new Info();
        i.version = s.getInt("majVersion", 0);
        if (i.version <= version(c)) return null;
        i.url = s.getString("majUrl", "");
        i.sha = s.getString("majSha", "");
        i.notes = s.getString("majNotes", "");
        return i.url.isEmpty() ? null : i;
    }

    public static boolean aVerifier(Context c) {
        long d = System.currentTimeMillis() - Prefs.sp(c).getLong("majDate", 0);
        return d < 0 || d > INTERVALLE;
    }

    /** Lit la dernière version publiée. info == null et erreur == null : déjà à jour. */
    public static void verifier(Context ctx, Suite suite) {
        final Context c = ctx.getApplicationContext();
        synchronized (ATTENTE) { if (suite != null) ATTENTE.add(suite); } // une recherche déjà lancée répondra à tout le monde
        if (!VERIF.compareAndSet(false, true)) return;
        new Thread(() -> {
            String err = null;
            try {
                chercher(c);
            } catch (Exception e) {
                err = "Impossible de joindre GitHub. Vérifiez la connexion.";
            }
            final String erreur = err;
            MAIN.post(() -> {
                VERIF.set(false);
                java.util.List<Suite> l;
                synchronized (ATTENTE) { l = new java.util.ArrayList<>(ATTENTE); ATTENTE.clear(); }
                for (Suite x : l) x.fini(erreur == null ? enAttente(c) : null, erreur);
            });
        }, "maj-verif").start();
    }

    /** Demande la dernière version et la retient. */
    static void chercher(Context c) throws Exception {
        Info i;
        try {
            i = lireVersion(new String(octets(DOSSIER + "version.json"), "UTF-8"));
        } catch (Exception e) {
            i = lire(new String(octets(URL_RELEASE), "UTF-8"));
        }
        SharedPreferences.Editor e = Prefs.sp(c).edit().putLong("majDate", System.currentTimeMillis());
        if (i != null) e.putInt("majVersion", i.version).putString("majUrl", i.url).putString("majSha", i.sha).putString("majNotes", i.notes);
        e.commit();
    }

    static Info lireVersion(String json) throws Exception {
        JSONObject o = new JSONObject(json);
        Info i = new Info();
        i.version = o.getInt("version");
        i.sha = o.getString("sha256");
        i.notes = o.optString("notes", "").trim();
        i.url = DOSSIER + "clavier-v" + i.version + ".apk";
        return i;
    }

    /** Extrait la version la plus récente de la réponse de GitHub. */
    static Info lire(String json) throws Exception {
        JSONObject o = new JSONObject(json);
        JSONArray a = o.getJSONArray("assets");
        Info best = null;
        for (int k = 0; k < a.length(); k++) {
            JSONObject x = a.getJSONObject(k);
            Matcher m = NOM.matcher(x.getString("name"));
            if (!m.matches()) continue;
            int v = Integer.parseInt(m.group(1));
            if (best != null && best.version >= v) continue;
            best = new Info();
            best.version = v;
            best.url = x.getString("browser_download_url");
            String d = x.isNull("digest") ? "" : x.optString("digest", "");
            best.sha = d.startsWith("sha256:") ? d.substring(7) : "";
            best.notes = o.isNull("body") ? "" : o.optString("body", "").trim();
        }
        return best;
    }

    interface Ouvreur { HttpURLConnection ouvrir(String u) throws IOException; }
    static Ouvreur ouvreur = u -> (HttpURLConnection) new URL(u).openConnection(); // remplacé dans les tests

    private static final class Introuvable extends IOException {
        Introuvable() { super("cette version n'est plus en ligne"); }
    }

    private static HttpURLConnection ouvrir(String u, long depuis) throws IOException {
        if (!u.startsWith("https://")) throw new IOException("adresse refusée");
        HttpURLConnection h = ouvreur.ouvrir(u);
        h.setConnectTimeout(12000);
        h.setReadTimeout(20000);
        h.setRequestProperty("User-Agent", "clavier-swipe");
        h.setRequestProperty("Accept-Encoding", "identity");
        if (depuis > 0) h.setRequestProperty("Range", "bytes=" + depuis + "-");
        int code = h.getResponseCode();
        if (code != 200 && !(code == 206 && depuis > 0)) {
            h.disconnect();
            if (code == 404) throw new Introuvable();
            throw new IOException("GitHub répond " + code);
        }
        return h;
    }

    private static byte[] octets(String u) throws IOException {
        HttpURLConnection h = ouvrir(u, 0);
        try (InputStream in = h.getInputStream()) {
            ByteArrayOutputStream o = new ByteArrayOutputStream();
            byte[] b = new byte[8192];
            for (int n; (n = in.read(b)) > 0; ) o.write(b, 0, n);
            return o.toByteArray();
        } finally {
            h.disconnect();
        }
    }

    public static boolean autorisee(Context c) { return c.getPackageManager().canRequestPackageInstalls(); }

    public static Intent demandeAutorisation(Context c) {
        return new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + c.getPackageName()));
    }

    /** Télécharge, vérifie puis installe. auto : sans jamais rien afficher (sinon on laisse tomber). false : déjà en cours. */
    public static boolean installer(Context ctx, boolean auto) {
        final Context c = ctx.getApplicationContext();
        if (!INSTALL.compareAndSet(false, true)) return false;
        pourcent = 0;
        new Thread(() -> {
            String echec = null;
            try {
                dire(0, "Téléchargement…");
                // la version repérée hier a pu être remplacée depuis
                try { chercher(c); } catch (Exception e) { /* on garde celle qu'on connaît */ }
                Info info = enAttente(c);
                if (info == null) echec = "Le clavier est déjà à jour.";
                else {
                    File f = telecharger(c.getCacheDir(), info, 2000);
                    dire(100, "Installation… le clavier se ferme un instant puis revient.");
                    poser(c, f, auto);
                }
            } catch (Exception e) {
                echec = "Échec : " + (e instanceof java.net.UnknownHostException ? "pas de connexion" : e.getMessage()) + ". Réessayez, le téléchargement reprendra où il en était.";
            }
            final String m = echec;
            MAIN.post(() -> {
                INSTALL.set(false);
                if (m != null && ecran != null) ecran.etat(0, m, true);
            });
        }, "maj-install").start();
        return true;
    }

    /** Rend le fichier complet et vérifié. Une coupure ne fait pas tout recommencer, même d'un essai à l'autre. */
    static File telecharger(File dossier, Info info, long pause) throws Exception {
        File f = new File(dossier, "maj-" + info.version + ".apk"), part = new File(dossier, "maj-" + info.version + ".part");
        File[] vieux = dossier.listFiles((d, n) -> n.startsWith("maj") && !n.equals(f.getName()) && !n.equals(part.getName()));
        if (vieux != null) for (File v : vieux) v.delete();
        if (f.exists()) {
            if (!info.sha.isEmpty() && info.sha.equalsIgnoreCase(empreinte(f))) return f;
            f.delete();
        }
        int vides = 0; // essais de suite qui n'ont rien apporté
        while (true) {
            long avant = part.length();
            try {
                recevoir(info.url, part);
                break;
            } catch (Introuvable e) {
                part.delete();
                throw e;
            } catch (IOException e) {
                vides = part.length() > avant ? 0 : vides + 1;
                if (vides >= 4) throw e;
                dire(pourcent, "Connexion coupée, je reprends…");
                Thread.sleep(pause * (vides + 1));
            }
        }
        if (!info.sha.isEmpty() && !info.sha.equalsIgnoreCase(empreinte(part))) {
            part.delete();
            throw new IOException("fichier abîmé");
        }
        if (!part.renameTo(f)) throw new IOException("pas assez de place");
        return f;
    }

    private static void recevoir(String url, File part) throws IOException {
        long deja = part.length();
        HttpURLConnection h;
        h = ouvrir(url, deja);
        try {
            boolean suite = h.getResponseCode() == 206;
            if (!suite) deja = 0;
            long reste = h.getContentLength(), total = reste > 0 ? deja + reste : -1, lu = deja;
            int dernier = -1;
            try (InputStream in = h.getInputStream(); OutputStream out = new FileOutputStream(part, suite)) {
                byte[] b = new byte[32768];
                for (int n; (n = in.read(b)) > 0; ) {
                    out.write(b, 0, n);
                    lu += n;
                    int p = total > 0 ? (int) (lu * 100 / total) : 50;
                    if (p != dernier) { dernier = p; dire(p, "Téléchargement… " + p + " %" + (total > 0 ? " de " + total / 1_000_000 + " Mo" : "")); }
                }
            }
            if (total > 0 && lu < total) throw new IOException("connexion coupée");
        } finally {
            h.disconnect();
        }
    }

    private static String empreinte(File f) throws Exception {
        MessageDigest md = MessageDigest.getInstance("SHA-256");
        try (InputStream in = new FileInputStream(f)) {
            byte[] b = new byte[32768];
            for (int n; (n = in.read(b)) > 0; ) md.update(b, 0, n);
        }
        StringBuilder sha = new StringBuilder();
        for (byte x : md.digest()) sha.append(String.format("%02x", x));
        return sha.toString();
    }

    private static void dire(int p, String t) {
        pourcent = p;
        texte = t;
        MAIN.post(() -> { if (ecran != null) ecran.etat(p, t, false); });
    }

    private static void poser(Context c, File f, boolean auto) throws IOException {
        PackageInstaller pi = c.getPackageManager().getPackageInstaller();
        PackageInstaller.SessionParams sp = new PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL);
        sp.setAppPackageName(c.getPackageName());
        sp.setSize(f.length());
        // Android 12+ : une appli peut se mettre à jour elle-même sans nouvelle confirmation
        if (Build.VERSION.SDK_INT >= 31) sp.setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED);
        // restes d'essais jamais confirmés : Android finit par en refuser de nouveaux
        for (PackageInstaller.SessionInfo x : pi.getMySessions()) try { pi.abandonSession(x.getSessionId()); } catch (RuntimeException ignored) { }
        aConfirmer = null;
        int id = pi.createSession(sp);
        try (PackageInstaller.Session s = pi.openSession(id)) {
            try (InputStream in = new FileInputStream(f); OutputStream out = s.openWrite("clavier.apk", 0, f.length())) {
                byte[] b = new byte[16384];
                for (int n; (n = in.read(b)) > 0; ) out.write(b, 0, n);
                s.fsync(out);
            }
            Intent i = new Intent(c, MajReceiver.class).setAction(ACTION).putExtra("auto", auto);
            int fl = PendingIntent.FLAG_UPDATE_CURRENT | (Build.VERSION.SDK_INT >= 31 ? PendingIntent.FLAG_MUTABLE : 0);
            s.commit(PendingIntent.getBroadcast(c, id, i, fl).getIntentSender());
        } catch (IOException | RuntimeException e) {
            pi.abandonSession(id);
            throw e;
        }
    }
}

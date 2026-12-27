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
    /** Écran de réglages ouvert : reçoit la suite de l'installation. */
    static Avance ecran;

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
        if (!VERIF.compareAndSet(false, true)) return;
        new Thread(() -> {
            String err = null;
            try {
                Info i = lire(new String(octets(URL_RELEASE), "UTF-8"));
                SharedPreferences.Editor e = Prefs.sp(c).edit().putLong("majDate", System.currentTimeMillis());
                if (i != null) e.putInt("majVersion", i.version).putString("majUrl", i.url).putString("majSha", i.sha).putString("majNotes", i.notes);
                e.apply();
            } catch (Exception e) {
                err = "Impossible de joindre GitHub. Vérifiez la connexion.";
            } finally {
                VERIF.set(false);
            }
            final String erreur = err;
            MAIN.post(() -> { if (suite != null) suite.fini(erreur == null ? enAttente(c) : null, erreur); });
        }, "maj-verif").start();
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

    private static HttpURLConnection ouvrir(String u) throws IOException {
        if (!u.startsWith("https://")) throw new IOException("adresse refusée");
        HttpURLConnection h = (HttpURLConnection) new URL(u).openConnection();
        h.setConnectTimeout(12000);
        h.setReadTimeout(20000);
        h.setRequestProperty("User-Agent", "clavier-swipe");
        if (h.getResponseCode() != 200) {
            int code = h.getResponseCode();
            h.disconnect();
            throw new IOException("HTTP " + code);
        }
        return h;
    }

    private static byte[] octets(String u) throws IOException {
        HttpURLConnection h = ouvrir(u);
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

    /** Télécharge, vérifie puis installe. auto : sans jamais rien afficher (sinon on laisse tomber). */
    public static void installer(Context ctx, Info info, boolean auto, Avance av) {
        final Context c = ctx.getApplicationContext();
        if (!INSTALL.compareAndSet(false, true)) return;
        new Thread(() -> {
            File f = new File(c.getCacheDir(), "maj.apk");
            try {
                dire(av, 0, "Téléchargement…", false);
                HttpURLConnection h = ouvrir(info.url);
                MessageDigest md = MessageDigest.getInstance("SHA-256");
                long total = h.getContentLength(), lu = 0;
                int dernier = -1;
                try (InputStream in = h.getInputStream(); OutputStream out = new FileOutputStream(f)) {
                    byte[] b = new byte[16384];
                    for (int n; (n = in.read(b)) > 0; ) {
                        out.write(b, 0, n);
                        md.update(b, 0, n);
                        lu += n;
                        int p = total > 0 ? (int) (lu * 100 / total) : 50;
                        if (p != dernier) { dernier = p; dire(av, p, "Téléchargement… " + p + " %", false); }
                    }
                } finally {
                    h.disconnect();
                }
                StringBuilder sha = new StringBuilder();
                for (byte x : md.digest()) sha.append(String.format("%02x", x));
                if (!info.sha.isEmpty() && !info.sha.equalsIgnoreCase(sha.toString())) throw new IOException("fichier incomplet, réessayez");
                dire(av, 100, "Installation… le clavier se ferme un instant puis revient.", false);
                poser(c, f, auto);
            } catch (Exception e) {
                dire(av, 0, "Échec : " + e.getMessage(), true);
            } finally {
                f.delete();
                INSTALL.set(false);
            }
        }, "maj-install").start();
    }

    private static void dire(Avance av, int p, String t, boolean fini) {
        if (av != null) MAIN.post(() -> av.etat(p, t, fini));
    }

    private static void poser(Context c, File f, boolean auto) throws IOException {
        PackageInstaller pi = c.getPackageManager().getPackageInstaller();
        PackageInstaller.SessionParams sp = new PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL);
        sp.setAppPackageName(c.getPackageName());
        sp.setSize(f.length());
        // Android 12+ : une appli peut se mettre à jour elle-même sans nouvelle confirmation
        if (Build.VERSION.SDK_INT >= 31) sp.setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED);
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

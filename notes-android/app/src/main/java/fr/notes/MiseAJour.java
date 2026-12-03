package fr.notes;

import android.app.Activity;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInstaller;
import android.net.Uri;
import android.os.Build;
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
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Mise à jour depuis l'appli : on lit la release « notes » du dépôt GitHub (les APK y
 * sont publiés par le workflow « APK Notes »), on télécharge le plus récent et on le
 * donne à l'installeur d'Android, qui le pose par-dessus (les notes sont conservées).
 */
final class MiseAJour {
    private static final String RELEASE = "https://api.github.com/repos/Yvanov40/public2/releases/tags/notes";
    private static final Pattern NOM = Pattern.compile("^notes-v(\\d+)\\.apk$");

    private MiseAJour() { }

    static int versionActuelle(Context c) {
        try { return (int) c.getPackageManager().getPackageInfo(c.getPackageName(), 0).getLongVersionCode(); }
        catch (Exception e) { return 0; }
    }

    /** {current, latest, url, size} : latest = 0 si aucune version publiée. */
    static JSONObject verifier(Context c) throws Exception {
        HttpURLConnection h = (HttpURLConnection) new URL(RELEASE).openConnection();
        h.setRequestProperty("Accept", "application/vnd.github+json");
        h.setConnectTimeout(15000);
        h.setReadTimeout(20000);
        int code = h.getResponseCode();
        if (code != 200) throw new IOException("GitHub répond " + code);
        JSONObject r = new JSONObject(lire(h.getInputStream()));
        JSONArray assets = r.getJSONArray("assets");
        int dernier = 0; String url = null; long taille = 0;
        for (int i = 0; i < assets.length(); i++) {
            JSONObject a = assets.getJSONObject(i);
            Matcher m = NOM.matcher(a.optString("name"));
            if (m.find()) {
                int v = Integer.parseInt(m.group(1));
                if (v > dernier) { dernier = v; url = a.optString("browser_download_url"); taille = a.optLong("size"); }
            }
        }
        return new JSONObject().put("state", "info").put("current", versionActuelle(c)).put("latest", dernier)
                .put("url", url == null ? JSONObject.NULL : url).put("size", taille);
    }

    /** Télécharge puis installe. Les étapes sont envoyées à la page par {@code js}. */
    static void installer(Activity a, String url, Consumer<JSONObject> etat) {
        if (Build.VERSION.SDK_INT >= 26 && !a.getPackageManager().canRequestPackageInstalls()) {
            envoyer(etat, "permission", "Autorise « Notes » à installer des applis, puis reviens et touche à nouveau Installer.");
            a.startActivity(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + a.getPackageName())));
            return;
        }
        new Thread(() -> {
            File apk = new File(a.getCacheDir(), "mise-a-jour.apk");
            try {
                HttpURLConnection h = (HttpURLConnection) new URL(url).openConnection();
                h.setInstanceFollowRedirects(true);
                h.setConnectTimeout(15000);
                h.setReadTimeout(30000);
                if (h.getResponseCode() != 200) throw new IOException("Téléchargement refusé (" + h.getResponseCode() + ")");
                long total = h.getContentLengthLong(), lu = 0; int dernierPct = -1;
                try (InputStream in = h.getInputStream(); OutputStream o = new FileOutputStream(apk)) {
                    byte[] b = new byte[64 * 1024]; int n;
                    while ((n = in.read(b)) > 0) {
                        o.write(b, 0, n); lu += n;
                        int pct = total > 0 ? (int) (lu * 100 / total) : -1;
                        if (pct != dernierPct && pct % 10 == 0) { dernierPct = pct; etat.accept(new JSONObject().put("state", "dl").put("pct", pct)); }
                    }
                }
                PackageInstaller pi = a.getPackageManager().getPackageInstaller();
                PackageInstaller.SessionParams p = new PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL);
                p.setAppPackageName(a.getPackageName());
                if (Build.VERSION.SDK_INT >= 31) p.setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED);
                int id = pi.createSession(p);
                try (PackageInstaller.Session s = pi.openSession(id)) {
                    try (OutputStream o = s.openWrite("notes.apk", 0, apk.length()); InputStream in = new FileInputStream(apk)) {
                        byte[] b = new byte[64 * 1024]; int n;
                        while ((n = in.read(b)) > 0) o.write(b, 0, n);
                        s.fsync(o);
                    }
                    int flags = PendingIntent.FLAG_UPDATE_CURRENT | (Build.VERSION.SDK_INT >= 31 ? PendingIntent.FLAG_MUTABLE : 0);
                    PendingIntent retour = PendingIntent.getBroadcast(a, id, new Intent(a, MiseAJourRetour.class).setPackage(a.getPackageName()), flags);
                    envoyer(etat, "install", "Installation…");
                    s.commit(retour.getIntentSender());
                }
            } catch (Exception e) {
                envoyer(etat, "error", "Échec de la mise à jour : " + e.getMessage());
            }
        }).start();
    }

    private static void envoyer(Consumer<JSONObject> etat, String state, String msg) {
        try { etat.accept(new JSONObject().put("state", state).put("msg", msg)); } catch (Exception ignored) { }
    }

    private static String lire(InputStream in) throws IOException {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        byte[] b = new byte[16 * 1024]; int n;
        while ((n = in.read(b)) > 0) o.write(b, 0, n);
        in.close();
        return o.toString("UTF-8");
    }
}

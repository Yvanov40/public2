package app.clavier;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/** La recherche de GIF chez GIPHY. Seuls le mot cherché et la clé de l'utilisateur sont envoyés. À appeler hors du fil principal. */
final class Giphy {

    static final int PAGE = 24;
    private static final int MAX = 12 << 20;

    /** Une erreur à montrer telle quelle. */
    static final class Refus extends IOException {
        Refus(String m) { super(m); }
    }

    static final class Gif {
        String id, titre, lien, apercu, envoi;
    }

    interface Reseau { byte[] lire(String url) throws IOException; }

    static Reseau reseau = Giphy::telecharger;

    private Giphy() {}

    /** Les GIF pour ce mot, ou ceux du moment si q est vide. */
    static List<Gif> chercher(String cle, String q, int debut) throws IOException {
        StringBuilder u = new StringBuilder("https://api.giphy.com/v1/gifs/").append(q.isEmpty() ? "trending" : "search")
                .append("?api_key=").append(coder(cle)).append("&limit=").append(PAGE).append("&offset=").append(debut).append("&rating=pg-13");
        if (!q.isEmpty()) u.append("&lang=fr&q=").append(coder(q.length() > 50 ? q.substring(0, 50) : q));
        List<Gif> r = new ArrayList<>();
        try {
            JSONArray a = new JSONObject(new String(reseau.lire(u.toString()), StandardCharsets.UTF_8)).getJSONArray("data");
            for (int i = 0; i < a.length(); i++) {
                JSONObject o = a.getJSONObject(i), im = o.optJSONObject("images");
                if (im == null) continue;
                Gif g = new Gif();
                g.id = o.optString("id").replaceAll("[^A-Za-z0-9]", "");
                g.titre = o.optString("title");
                g.lien = o.optString("url");
                // aperçu léger pour la grille, version de moins de 2 Mo pour l'envoi
                g.apercu = adresse(im, "fixed_width_downsampled", "fixed_width_small", "fixed_width");
                g.envoi = adresse(im, "downsized", "fixed_width", "original");
                if (!g.id.isEmpty() && g.apercu != null && g.envoi != null) r.add(g);
            }
        } catch (JSONException e) {
            throw new IOException("réponse illisible");
        }
        return r;
    }

    private static String adresse(JSONObject im, String... noms) {
        for (String n : noms) {
            JSONObject o = im.optJSONObject(n);
            String u = o == null ? "" : o.optString("url");
            if (sure(u)) return u;
        }
        return null;
    }

    private static boolean sure(String u) { return u.matches("https://([a-z0-9-]+\\.)*giphy\\.com/.*"); }

    private static String coder(String s) throws IOException { return URLEncoder.encode(s, "UTF-8"); }

    private static byte[] telecharger(String u) throws IOException {
        if (!sure(u)) throw new IOException("adresse refusée");
        HttpURLConnection h = (HttpURLConnection) new URL(u).openConnection();
        try {
            h.setConnectTimeout(10000);
            h.setReadTimeout(15000);
            h.setRequestProperty("User-Agent", "clavier-swipe");
            int code = h.getResponseCode();
            if (code == 401 || code == 403) throw new Refus("GIPHY refuse la clé. Vérifiez-la dans les réglages.");
            if (code == 429) throw new Refus("Limite de recherches atteinte. Réessayez dans une heure.");
            if (code != 200) throw new Refus("GIPHY ne répond pas (" + code + ").");
            try (InputStream in = h.getInputStream()) {
                ByteArrayOutputStream o = new ByteArrayOutputStream();
                byte[] b = new byte[16384];
                for (int n; (n = in.read(b)) > 0; ) {
                    if (o.size() + n > MAX) throw new IOException("trop lourd");
                    o.write(b, 0, n);
                }
                return o.toByteArray();
            }
        } finally {
            h.disconnect();
        }
    }

    static String erreur(IOException e) { return e instanceof Refus ? e.getMessage() : "Pas de connexion à GIPHY."; }
}

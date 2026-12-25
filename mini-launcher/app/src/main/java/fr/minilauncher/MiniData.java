package fr.minilauncher;

import android.content.ComponentName;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Rect;
import android.media.MediaMetadata;
import android.media.session.MediaController;
import android.media.session.MediaSessionManager;
import android.media.session.PlaybackState;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.util.ArrayList;
import java.util.List;

/** Ce que montrent les widgets du launcher : météo, soleil, lune, musique en cours. */
final class MiniData {

    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    private MiniData() {
    }

    // ------------------------------------------------------------ ciel

    /** Âge de la lune, de 0 (nouvelle) à 1 (la nouvelle suivante) ; 0,5 = pleine lune. */
    static double moonAge(long ms) {
        double days = (ms - 947182440000L) / 86400000.0; // nouvelle lune du 6 janvier 2000, 18 h 14 UTC
        double p = days / 29.530588853;
        return p - Math.floor(p);
    }

    static String moonName(double p) {
        String[] n = {"Nouvelle lune", "Premier croissant", "Premier quartier", "Gibbeuse croissante",
                "Pleine lune", "Gibbeuse décroissante", "Dernier quartier", "Dernier croissant"};
        return n[(int) Math.floor(p * 8 + 0.5) % 8];
    }

    /**
     * Lever et coucher du soleil (ms), pour le jour civil qui contient {@code noon} ; null si le
     * soleil ne se lève ou ne se couche pas ce jour-là. Précis à une ou deux minutes.
     */
    static long[] sun(double lat, double lon, long noon) {
        double n = Math.round(noon / 86400000.0 + 2440587.5 - 2451545.0 + lon / 360.0);
        double transit = n - lon / 360.0;
        double m = Math.toRadians((357.5291 + 0.98560028 * transit) % 360);
        double center = 1.9148 * Math.sin(m) + 0.02 * Math.sin(2 * m) + 0.0003 * Math.sin(3 * m);
        double l = Math.toRadians((Math.toDegrees(m) + center + 180 + 102.9372) % 360);
        double at = 2451545.0 + transit + 0.0053 * Math.sin(m) - 0.0069 * Math.sin(2 * l);
        double dec = Math.asin(Math.sin(l) * Math.sin(Math.toRadians(23.44)));
        double phi = Math.toRadians(lat);
        double cos = (Math.sin(Math.toRadians(-0.833)) - Math.sin(phi) * Math.sin(dec)) / (Math.cos(phi) * Math.cos(dec));
        if (cos < -1 || cos > 1) return null;
        double half = Math.toDegrees(Math.acos(cos)) / 360.0;
        return new long[]{ms(at - half), ms(at + half)};
    }

    private static long ms(double julian) {
        return Math.round((julian - 2440587.5) * 86400000.0);
    }

    // ------------------------------------------------------------ météo (Open-Meteo, sans compte)

    /** Prévisions d'une ville : maintenant, heures et jours à venir. */
    static final class Weather {
        String city = "";
        double lat, lon;
        boolean day = true;
        int code, wind;
        float temp;
        long at;
        final List<float[]> hours = new ArrayList<>(); // heure locale, température, code
        final List<float[]> days = new ArrayList<>();  // jour (Calendar), min, max, code
    }

    static String weatherName(int code) {
        if (code == 0) return "Ciel dégagé";
        if (code <= 2) return "Éclaircies";
        if (code == 3) return "Couvert";
        if (code == 45 || code == 48) return "Brouillard";
        if (code >= 51 && code <= 57) return "Bruine";
        if (code >= 61 && code <= 67) return "Pluie";
        if (code >= 71 && code <= 77) return "Neige";
        if (code >= 80 && code <= 82) return "Averses";
        if (code == 85 || code == 86) return "Averses de neige";
        if (code >= 95) return "Orage";
        return "Variable";
    }

    /** Lit la réponse d'Open-Meteo (dates locales de la ville). */
    static Weather parse(String city, double lat, double lon, String json, long at) throws JSONException {
        JSONObject o = new JSONObject(json);
        Weather w = new Weather();
        w.city = city;
        w.lat = lat;
        w.lon = lon;
        w.at = at;
        JSONObject cur = o.getJSONObject("current");
        w.temp = (float) cur.getDouble("temperature_2m");
        w.code = cur.optInt("weather_code");
        w.day = cur.optInt("is_day", 1) == 1;
        w.wind = (int) Math.round(cur.optDouble("wind_speed_10m", 0));
        String hourNow = cur.getString("time").substring(0, 13); // 2026-12-25T14
        JSONObject h = o.getJSONObject("hourly");
        JSONArray t = h.getJSONArray("time"), temps = h.getJSONArray("temperature_2m"), codes = h.getJSONArray("weather_code");
        for (int i = 0; i < t.length() && w.hours.size() < 24; i++) {
            String when = t.getString(i);
            if (when.substring(0, 13).compareTo(hourNow) < 0 || temps.isNull(i)) continue;
            w.hours.add(new float[]{Integer.parseInt(when.substring(11, 13)), (float) temps.getDouble(i), codes.optInt(i)});
        }
        JSONObject d = o.getJSONObject("daily");
        t = d.getJSONArray("time");
        JSONArray min = d.getJSONArray("temperature_2m_min"), max = d.getJSONArray("temperature_2m_max");
        codes = d.getJSONArray("weather_code");
        for (int i = 0; i < t.length(); i++) {
            if (min.isNull(i) || max.isNull(i)) continue;
            String when = t.getString(i);
            java.util.Calendar c = new java.util.GregorianCalendar(Integer.parseInt(when.substring(0, 4)),
                    Integer.parseInt(when.substring(5, 7)) - 1, Integer.parseInt(when.substring(8, 10)));
            w.days.add(new float[]{c.get(java.util.Calendar.DAY_OF_WEEK), (float) min.getDouble(i),
                    (float) max.getDouble(i), codes.optInt(i)});
        }
        return w;
    }

    private static Weather weather;
    private static String weatherFrom;
    private static long askedAt;
    private static boolean asking;

    /** La ville choisie {nom, latitude, longitude}, ou null. */
    static Object[] city(Store st) {
        String s = st.text("miniCity");
        if (s == null) return null;
        String[] p = s.split("\\|");
        try {
            return new Object[]{p[0], Double.parseDouble(p[1]), Double.parseDouble(p[2])};
        } catch (RuntimeException e) {
            return null;
        }
    }

    /** Dernières prévisions connues (même anciennes), ou null. */
    static Weather weather(Store st) {
        String raw = st.text("miniWeather");
        if (raw == null) return null;
        if (raw != weatherFrom && !raw.equals(weatherFrom)) {
            weatherFrom = raw;
            weather = null;
            Object[] c = city(st);
            int cut = raw.indexOf('\n');
            if (c != null && cut > 0) {
                try {
                    weather = parse((String) c[0], (Double) c[1], (Double) c[2], raw.substring(cut + 1),
                            Long.parseLong(raw.substring(0, cut)));
                } catch (JSONException | RuntimeException ignored) {
                }
            }
        }
        return weather;
    }

    /** Demande de nouvelles prévisions si les dernières ont plus d'une demi-heure. */
    static void refreshWeather(Context c, boolean force) {
        Store st = Store.get(c);
        Object[] city = city(st);
        long now = SystemClock.elapsedRealtime();
        if (city == null || asking) return;
        Weather w = weather(st);
        boolean fresh = w != null && Math.abs(System.currentTimeMillis() - w.at) < 30 * 60_000L;
        if (!force && (fresh || (askedAt > 0 && now - askedAt < 5 * 60_000L))) return;
        asking = true;
        askedAt = now;
        String url = "https://api.open-meteo.com/v1/forecast?latitude=" + city[1] + "&longitude=" + city[2]
                + "&current=temperature_2m,weather_code,is_day,wind_speed_10m&hourly=temperature_2m,weather_code"
                + "&daily=weather_code,temperature_2m_max,temperature_2m_min&timezone=auto&forecast_days=6";
        new Thread(() -> {
            String body = null;
            try {
                body = get(url);
                parse("", 0, 0, body, 0); // réponse lisible ? sinon on garde l'ancienne
            } catch (Exception e) {
                body = null;
            }
            String ok = body;
            MAIN.post(() -> {
                asking = false;
                Object[] still = city(st);
                if (still == null || !still[1].equals(city[1]) || !still[2].equals(city[2])) { // ville changée entre-temps
                    refreshWeather(c, true);
                    return;
                }
                if (ok != null) st.setText("miniWeather", System.currentTimeMillis() + "\n" + ok);
                MiniView.wakeAll("weather");
            });
        }, "meteo").start();
    }

    interface Cities {
        /** Villes trouvées {étiquette, nom, lat, lon} ; null si le réseau n'a pas répondu. */
        void on(List<String[]> found);
    }

    static void findCity(String name, Cities cb) {
        new Thread(() -> {
            List<String[]> out = null;
            try {
                JSONArray a = new JSONObject(get("https://geocoding-api.open-meteo.com/v1/search?count=8&language=fr&format=json&name="
                        + URLEncoder.encode(name, "UTF-8"))).optJSONArray("results");
                out = new ArrayList<>();
                for (int i = 0; a != null && i < a.length(); i++) {
                    JSONObject o = a.getJSONObject(i);
                    String n = o.getString("name").replace('|', ' ');
                    String where = o.optString("admin1", "");
                    String country = o.optString("country", "");
                    out.add(new String[]{n + (where.isEmpty() ? "" : ", " + where) + (country.isEmpty() ? "" : " (" + country + ")"),
                            n, String.valueOf(o.getDouble("latitude")), String.valueOf(o.getDouble("longitude"))});
                }
            } catch (Exception e) {
                out = null;
            }
            List<String[]> found = out;
            MAIN.post(() -> cb.on(found));
        }, "ville").start();
    }

    private static String get(String url) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setConnectTimeout(8000);
        c.setReadTimeout(8000);
        c.setRequestProperty("User-Agent", "MiniLauncher");
        try (InputStream in = c.getInputStream()) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            for (int n; (n = in.read(buf)) > 0; ) {
                out.write(buf, 0, n);
                if (out.size() > 1_000_000) throw new java.io.IOException("trop long");
            }
            return out.toString("UTF-8");
        } finally {
            c.disconnect();
        }
    }

    // ------------------------------------------------------------ musique

    /** Le morceau en cours, par la session multimédia de l'appli qui joue. */
    static final class Music {
        boolean allowed, playing;
        String title, artist;
        Bitmap cover;      // au plus 256 px
        Bitmap mood;       // la pochette en quelques pixels : le fond du widget
        int color;
        long length, position, positionAt;
        float speed = 1f;
        MediaController from;

        long now() {
            long p = position + (playing ? (long) ((SystemClock.elapsedRealtime() - positionAt) * speed) : 0);
            return Math.max(0, length > 0 ? Math.min(length, p) : p);
        }
    }

    static final Music music = new Music();
    private static MediaSessionManager sessions;

    private static final MediaController.Callback PLAYER = new MediaController.Callback() {
        @Override
        public void onPlaybackStateChanged(PlaybackState s) {
            state(s);
            MiniView.wakeAll("music");
        }

        @Override
        public void onMetadataChanged(MediaMetadata m) {
            meta(m);
            MiniView.wakeAll("music");
        }

        @Override
        public void onSessionDestroyed() {
            follow(null);
        }
    };

    /** Se branche sur les sessions multimédia (il faut l'accès aux notifications). */
    static void listenMusic(Context c) {
        if (sessions != null) return;
        MediaSessionManager m = c.getApplicationContext().getSystemService(MediaSessionManager.class);
        if (m == null) return;
        ComponentName me = new ComponentName(c, NotifService.class);
        try {
            m.addOnActiveSessionsChangedListener(MiniData::pick, me, MAIN);
            sessions = m;
            music.allowed = true;
            pick(m.getActiveSessions(me));
        } catch (RuntimeException e) {
            music.allowed = false; // accès non accordé : on réessaiera au prochain réveil
        }
    }

    private static void pick(List<MediaController> list) {
        MediaController best = null;
        if (list != null) {
            for (MediaController c : list) {
                PlaybackState s = c.getPlaybackState();
                if (best == null) best = c;
                if (s != null && s.getState() == PlaybackState.STATE_PLAYING) {
                    best = c;
                    break;
                }
            }
        }
        follow(best);
    }

    private static void follow(MediaController c) {
        if (music.from != null) music.from.unregisterCallback(PLAYER);
        music.from = c;
        if (c != null) {
            c.registerCallback(PLAYER, MAIN);
            meta(c.getMetadata());
            state(c.getPlaybackState());
        } else {
            meta(null);
            state(null);
        }
        MiniView.wakeAll("music");
    }

    private static void state(PlaybackState s) {
        music.playing = s != null && s.getState() == PlaybackState.STATE_PLAYING;
        music.position = s == null ? 0 : s.getPosition();
        music.positionAt = s == null || s.getLastPositionUpdateTime() == 0 ? SystemClock.elapsedRealtime() : s.getLastPositionUpdateTime();
        music.speed = s == null || s.getPlaybackSpeed() <= 0 ? 1f : s.getPlaybackSpeed();
    }

    private static void meta(MediaMetadata m) {
        music.title = m == null ? null : first(m, MediaMetadata.METADATA_KEY_TITLE, MediaMetadata.METADATA_KEY_DISPLAY_TITLE);
        music.artist = m == null ? null : first(m, MediaMetadata.METADATA_KEY_ARTIST, MediaMetadata.METADATA_KEY_ALBUM_ARTIST);
        music.length = m == null ? 0 : m.getLong(MediaMetadata.METADATA_KEY_DURATION);
        Bitmap b = null;
        if (m != null) {
            b = m.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART);
            if (b == null) b = m.getBitmap(MediaMetadata.METADATA_KEY_ART);
        }
        cover(b);
    }

    private static String first(MediaMetadata m, String a, String b) {
        String s = m.getString(a);
        return s == null || s.isEmpty() ? m.getString(b) : s;
    }

    static void cover(Bitmap b) {
        music.cover = music.mood = null;
        music.color = 0;
        if (b == null || b.isRecycled()) return;
        try {
            Bitmap soft = b.getConfig() == Bitmap.Config.HARDWARE ? b.copy(Bitmap.Config.ARGB_8888, false) : b;
            int side = Math.min(soft.getWidth(), soft.getHeight());
            Rect crop = new Rect((soft.getWidth() - side) / 2, (soft.getHeight() - side) / 2,
                    (soft.getWidth() + side) / 2, (soft.getHeight() + side) / 2);
            Paint p = new Paint(Paint.FILTER_BITMAP_FLAG);
            int size = Math.min(256, side);
            Bitmap big = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
            new Canvas(big).drawBitmap(soft, crop, new Rect(0, 0, size, size), p);
            // Par moitiés successives : une vraie moyenne, pas quelques pixels au hasard.
            Bitmap small = big;
            for (int s = size / 2; s >= 6; s /= 2) small = Bitmap.createScaledBitmap(small, s, s, true);
            music.cover = big;
            music.mood = small;
            music.color = vivid(small);
        } catch (RuntimeException ignored) {
        }
    }

    /** La couleur la plus vive de l'image, assez claire pour être lue sur du sombre. */
    private static int vivid(Bitmap b) {
        float[] hsv = new float[3], best = {0, 0, 1};
        float score = -1;
        for (int y = 0; y < b.getHeight(); y++) {
            for (int x = 0; x < b.getWidth(); x++) {
                Color.colorToHSV(b.getPixel(x, y), hsv);
                if (hsv[1] * hsv[2] > score) {
                    score = hsv[1] * hsv[2];
                    best = hsv.clone();
                }
            }
        }
        best[2] = Math.max(best[2], 0.95f);
        best[1] = Math.min(best[1], 0.62f);
        return Color.HSVToColor(best);
    }
}

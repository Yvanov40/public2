package fr.minilauncher;

import android.content.ComponentName;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Rect;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Pastilles de notification : nombres par appli (fournis par NotifService) et dessin. */
final class Badges {

    private static Map<String, Integer> counts = Collections.emptyMap();
    private static boolean connected;
    private static final List<Runnable> listeners = new ArrayList<>();
    private static final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private static final Paint text = new Paint(Paint.ANTI_ALIAS_FLAG);
    private static final Rect tb = new Rect();

    static final int[] COLORS = {0xFFFF5A5F, 0xFFFFB86B, 0xFF7EE0A1, 0xFF6FD3FF, 0x00000000};
    static final String[] COLOR_NAMES = {"Rouge", "Orange", "Vert", "Bleu ciel", "Couleur d'accent"};

    private Badges() {
    }

    /** Heure d'arrivée d'une nouvelle notification, par appli : la pastille « saute » un instant. */
    private static final Map<String, Long> popAt = new HashMap<>();
    private static String drawPkg; // appli dont on vient de demander le nombre (pour l'animation)
    static final long POP_MS = 420;

    /** Applis dont une notification vient d'arriver (moins d'une demi-seconde). */
    static java.util.Set<String> justPopped() {
        java.util.Set<String> out = new java.util.HashSet<>();
        long now = android.os.SystemClock.uptimeMillis();
        for (Map.Entry<String, Long> e : popAt.entrySet()) if (now - e.getValue() < 500) out.add(e.getKey());
        return out;
    }

    static void set(Map<String, Integer> c, boolean isConnected) {
        long now = android.os.SystemClock.uptimeMillis();
        for (Map.Entry<String, Integer> e : c.entrySet()) {
            Integer old = counts.get(e.getKey());
            if (connected && (old == null || e.getValue() > old)) popAt.put(e.getKey(), now);
        }
        counts = new HashMap<>(c);
        connected = isConnected;
        for (Runnable r : new ArrayList<>(listeners)) r.run();
    }

    static void addListener(Runnable r) {
        listeners.add(r);
    }

    static void removeListener(Runnable r) {
        listeners.remove(r);
    }

    static boolean isConnected() {
        return connected;
    }

    /** L'utilisateur a-t-il donné l'accès aux notifications ? */
    static boolean accessGranted(Context c) {
        ComponentName me = new ComponentName(c, NotifService.class);
        if (android.os.Build.VERSION.SDK_INT >= 27) {
            android.app.NotificationManager nm = c.getSystemService(android.app.NotificationManager.class);
            if (nm != null) return nm.isNotificationListenerAccessGranted(me);
        }
        String flat = android.provider.Settings.Secure.getString(c.getContentResolver(), "enabled_notification_listeners");
        return flat != null && flat.contains(me.flattenToString());
    }

    static int count(Context c, String pkg) {
        drawPkg = pkg;
        if (!Store.get(c).badges()) return 0;
        Integer n = counts.get(pkg);
        return n == null ? 0 : n;
    }

    static int count(Context c, AppRepository.AppEntry app) {
        return app == null ? 0 : count(c, app.component.getPackageName());
    }

    /** Somme pour une liste d'applis (dossier, lettre). */
    static int count(Context c, List<AppRepository.AppEntry> apps) {
        if (!Store.get(c).badges()) return 0;
        int sum = 0;
        for (AppRepository.AppEntry e : apps) sum += count(c, e);
        drawPkg = null; // un total (dossier, lettre) ne saute pas
        return sum;
    }

    private static int color(Context c) {
        int col = Store.get(c).badgeColor();
        return col == 0 ? Store.get(c).accent() : col;
    }

    /**
     * Dessine la pastille au coin haut-droit d'une icône de centre (x, y) et de demi-taille
     * {@code half}. Style : point ou nombre (réglage).
     */
    static void draw(Context c, Canvas canvas, float x, float y, float half, int n) {
        String pkg = drawPkg;
        drawPkg = null;
        if (n <= 0) return;
        float dp = c.getResources().getDisplayMetrics().density;
        boolean number = Store.get(c).badgeStyle() == 1;
        float bx = x + half * 0.78f, by = y - half * 0.78f;
        // Arrivée d'une notification : la pastille grossit puis revient, avec un petit rebond.
        float pop = 1f;
        Long at = pkg == null ? null : popAt.get(pkg);
        if (at != null) {
            float t = (android.os.SystemClock.uptimeMillis() - at) / (float) POP_MS;
            if (t >= 1f) popAt.remove(pkg);
            else pop = 1f + 0.55f * (float) Math.sin(Math.PI * t) * (1f - t * 0.5f);
        }
        if (!number) {
            float r = Math.max(4.5f * dp, half * 0.2f) * pop;
            // Contour sombre : la pastille se détache de l'icône.
            fill.setColor(0xD914161C);
            canvas.drawCircle(bx, by, r + 1.6f * dp, fill);
            fill.setColor(color(c));
            canvas.drawCircle(bx, by, r, fill);
            return;
        }
        fill.setColor(color(c));
        canvas.save();
        canvas.scale(pop, pop, bx, by);
        String s = n > 99 ? "99+" : String.valueOf(n);
        text.setColor(Color.WHITE);
        text.setFakeBoldText(true);
        text.setTextAlign(Paint.Align.CENTER);
        text.setTextSize(Math.max(10 * dp, half * 0.42f));
        text.getTextBounds(s, 0, s.length(), tb);
        float h = text.getTextSize() * 1.45f;
        float w = Math.max(h, tb.width() + h * 0.6f);
        float o = 1.6f * dp;
        fill.setColor(0xD914161C);
        canvas.drawRoundRect(bx - w / 2 - o, by - h / 2 - o, bx + w / 2 + o, by + h / 2 + o, h / 2 + o, h / 2 + o, fill);
        fill.setColor(color(c));
        canvas.drawRoundRect(bx - w / 2, by - h / 2, bx + w / 2, by + h / 2, h / 2, h / 2, fill);
        canvas.drawText(s, bx, by + tb.height() / 2f - tb.bottom, text);
        canvas.restore();
    }

    // ------------------------------------------------------------ applis nouvelles

    private static final Map<String, Long> installed = new HashMap<>();
    private static java.util.Set<String> launched;
    private static final android.graphics.Path star = new android.graphics.Path();

    /** Appli lancée depuis le launcher : elle n'est plus « nouvelle ». */
    static void launched(String key) {
        if (launched != null) launched.add(key);
    }

    /** Installée depuis moins de 3 jours et jamais ouverte depuis le launcher. */
    static boolean isNew(Context c, AppRepository.AppEntry app) {
        if (app == null || app.info == null) return false;
        if (launched == null) {
            launched = new java.util.HashSet<>();
            for (Map.Entry<String, Integer> u : Store.get(c).usage()) launched.add(u.getKey());
        }
        String key = Store.key(app.component);
        if (launched.contains(key)) return false;
        String pkg = app.component.getPackageName();
        Long t = installed.get(pkg);
        if (t == null) {
            try {
                t = c.getPackageManager().getPackageInfo(pkg, 0).firstInstallTime;
            } catch (Exception e) {
                t = 0L;
            }
            installed.put(pkg, t);
        }
        return System.currentTimeMillis() - t < 3L * 24 * 3600 * 1000;
    }

    /**
     * Étincelle « nouveau » au coin haut-gauche d'une icône : une petite étoile dorée qui
     * scintille (si {@code alive}, elle tourne et pulse doucement).
     */
    static void fresh(Context c, Canvas canvas, float x, float y, float half, AppRepository.AppEntry app, boolean alive) {
        if (!isNew(c, app)) return;
        float r = half * 0.34f;
        float bx = x - half * 0.8f, by = y - half * 0.8f;
        float rot = 0f, pulse = 1f;
        if (alive) {
            long now = android.os.SystemClock.uptimeMillis();
            rot = (now % 4000) / 4000f * 90f;
            pulse = 0.88f + 0.12f * (float) Math.sin(now / 300.0);
        }
        star.reset();
        for (int i = 0; i < 8; i++) {
            double a = Math.toRadians(rot - 90 + i * 45);
            float rad = (i % 2 == 0 ? r : r * 0.36f) * pulse;
            float px = bx + rad * (float) Math.cos(a), py = by + rad * (float) Math.sin(a);
            if (i == 0) star.moveTo(px, py);
            else star.lineTo(px, py);
        }
        star.close();
        fill.setColor(0xCC14161C);
        canvas.drawCircle(bx, by, r * 0.75f, fill);
        fill.setColor(0xFFFFD36B);
        canvas.drawPath(star, fill);
        fill.setColor(Color.WHITE);
        canvas.drawCircle(bx, by, r * 0.16f, fill);
    }

    /** Petit point à côté d'une lettre de l'alphabet. */
    static void dot(Context c, Canvas canvas, float x, float y, float r) {
        fill.setColor(color(c));
        canvas.drawCircle(x, y, r, fill);
    }
}

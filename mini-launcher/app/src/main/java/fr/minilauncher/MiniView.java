package fr.minilauncher;

import android.app.Activity;
import android.app.NotificationManager;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.media.AudioManager;
import android.os.BatteryManager;
import android.os.SystemClock;
import android.provider.Settings;
import android.text.TextPaint;
import android.text.TextUtils;
import android.view.HapticFeedbackConstants;
import android.view.View;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.List;
import java.util.Locale;
import java.util.TimeZone;

/**
 * Un widget du launcher : dessiné et animé directement sur l'accueil, dans le verre des autres
 * modules. Il s'anime quelques secondes quand on revient ou qu'on le touche, puis se calme : au
 * repos il ne se redessine que quand son contenu change.
 */
class MiniView extends View {

    static final long AWAKE = 5000, GROW = 900;
    private static final List<WeakReference<MiniView>> ALL = new ArrayList<>();
    static final Typeface MEDIUM = Typeface.create("sans-serif-medium", Typeface.NORMAL),
            BOLD = Typeface.create("sans-serif-medium", Typeface.BOLD),
            LIGHT = Typeface.create("sans-serif-light", Typeface.NORMAL);

    final String key, type;
    final boolean demo;
    final Store st;
    final float dp;
    final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
    final TextPaint tp = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    final RectF box = new RectF(), r = new RectF();
    final Path path = new Path(), clip = new Path();
    private final Fx.Comet comet = new Fx.Comet();
    final Calendar cal = Calendar.getInstance();

    // Cadre du dessin, recalculé à chaque image.
    float L, T, R, B, W, H, cx, cy, s, radius;
    int accent, ink, soft;
    float grow, anim; // arrivée 0 → 1 ; temps d'animation (s), arrêté au repos
    long now, wokeAt, lastAt, tapAt;
    float tapX, tapY;

    Shader glass, rim;
    private float glassW, glassH;
    private int glassFor;

    MiniView(Context c, String key, boolean demo) {
        super(c);
        this.key = key;
        this.type = Minis.type(key);
        this.demo = demo;
        st = Store.get(c);
        dp = getResources().getDisplayMetrics().density;
        setContentDescription(Minis.name(key));
    }

    // ------------------------------------------------------------ vie

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        ALL.add(new WeakReference<>(this));
        wake();
    }

    @Override
    protected void onDetachedFromWindow() {
        super.onDetachedFromWindow();
        ALL.removeIf(w -> w.get() == null || w.get() == this);
        removeCallbacks(tick);
        sense(false);
    }

    @Override
    protected void onWindowVisibilityChanged(int visibility) {
        super.onWindowVisibilityChanged(visibility);
        if (visibility == VISIBLE) wake();
        else {
            removeCallbacks(tick);
            sense(false);
        }
    }

    /** Retour sur l'accueil, donnée nouvelle, toucher : le widget s'anime un moment. */
    void wake() {
        wokeAt = SystemClock.uptimeMillis();
        if (!demo) {
            if (type.equals("music")) MiniData.listenMusic(getContext());
            if (type.equals("weather")) MiniData.refreshWeather(getContext(), false);
            sense(type.equals("compass"));
            woke();
        }
        invalidate();
    }

    static void wakeAll(String type) {
        for (WeakReference<MiniView> w : new ArrayList<>(ALL)) {
            MiniView v = w.get();
            if (v != null && (type == null || type.equals(v.type))) {
                if (type == null) v.wake();
                else {
                    v.wokeAt = Math.max(v.wokeAt, SystemClock.uptimeMillis() - GROW); // sans rejouer l'arrivée
                    v.invalidate();
                }
            }
        }
    }

    // ------------------------------------------------------------ prises pour MiniMore

    void more(Canvas c) {
    }

    long pace(long calm) {
        return calm;
    }

    void press(Activity a, float x, float y) {
        wokeAt = tapAt; // il rejoue son arrivée
    }

    void woke() {
    }

    /** Aperçu de la galerie : il attend d'être à l'écran pour s'animer. */
    boolean lazy;
    private final android.graphics.Rect seen = new android.graphics.Rect();

    private final Runnable tick = this::invalidate;

    /** Prochaine image : fluide tant qu'il s'anime, sinon au rythme de ce qu'il montre. */
    private void plan() {
        removeCallbacks(tick);
        if (Sheet.typing && !demo) return; // l'accueil est figé pendant la frappe ; thaw() le réveille
        boolean moves = st.speedFactor() != 0f;
        if (moves && (grow < 1f || now - tapAt < 700)) {
            postInvalidateOnAnimation();
            return;
        }
        if (demo) return;
        long wall = System.currentTimeMillis();
        long rest;
        switch (type) {
            case "clock":
                rest = 1000 - wall % 1000;
                break;
            case "chrono":
                rest = running() ? 100 : 60_000;
                break;
            case "timer":
                rest = num("end") > 0 ? 1000 - wall % 1000 : 60_000;
                break;
            case "music":
                rest = MiniData.music.playing ? (moves ? 66 : 1000) : 60_000;
                break;
            case "volume":
            case "light":
            case "toggles":
                rest = 2000;
                break;
            case "battery":
                rest = 20_000;
                break;
            default:
                rest = pace(60_000 - wall % 60_000);
        }
        if (moves && now - wokeAt < AWAKE) rest = Math.min(rest, 33);
        postDelayed(tick, Math.max(16, rest));
    }

    // ------------------------------------------------------------ réglages du widget

    String data(String name) {
        return st.text(key + ":" + name);
    }

    long num(String name) {
        try {
            String v = data(name);
            return v == null ? 0 : Long.parseLong(v);
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    void put(String name, long v) {
        st.setText(key + ":" + name, String.valueOf(v));
    }

    // ------------------------------------------------------------ dessin

    @Override
    protected void onDraw(Canvas c) {
        now = SystemClock.uptimeMillis();
        if (lazy) {
            if (!getLocalVisibleRect(seen)) {
                removeCallbacks(tick);
                postDelayed(tick, 150);
                return;
            }
            lazy = false;
            wokeAt = now;
        }
        float f = st.speedFactor();
        grow = f == 0f ? 1f : Math.min(1f, (now - wokeAt) / (GROW * f));
        if (f != 0f) anim += Math.min(0.1f, Math.max(0f, (now - lastAt) / 1000f));
        lastAt = now;
        cal.setTimeZone(TimeZone.getDefault());
        cal.setTimeInMillis(System.currentTimeMillis());

        float pad = 5 * dp;
        box.set(pad, pad, getWidth() - pad, getHeight() - pad);
        if (box.width() < 20 * dp || box.height() < 20 * dp) return;
        radius = Math.min(Math.max(st.widgetRadius(), 12) * dp + 4 * dp, Math.min(box.width(), box.height()) / 2f);
        int bg = st.num(key + ":bg", 0);
        int chosen = st.num(key + ":col", 0);
        accent = chosen != 0 ? chosen : st.accent();
        if (type.equals("music") && chosen == 0 && MiniData.music.color != 0) accent = MiniData.music.color;
        boolean dark = bg == 3 && HomeGrid.darkText;
        ink = dark ? 0xFF15171C : Color.WHITE;
        soft = dark ? 0x9915171C : 0x99FFFFFF;
        clip.reset();
        clip.addRoundRect(box, radius, radius, Path.Direction.CW);
        if (bg != 3) tile(c, bg);

        float in = Math.max(9 * dp, Math.min(box.width(), box.height()) * 0.09f);
        L = box.left + in;
        T = box.top + in;
        R = box.right - in;
        B = box.bottom - in;
        W = R - L;
        H = B - T;
        cx = (L + R) / 2f;
        cy = (T + B) / 2f;
        s = Math.min(W, H);

        switch (type) {
            case "clock": clock(c); break;
            case "digital": digital(c); break;
            case "date": date(c); break;
            case "month": month(c); break;
            case "battery": battery(c); break;
            case "music": music(c); break;
            case "weather": weather(c); break;
            case "sun": sun(c); break;
            case "moon": moon(c); break;
            case "light": dial(c, true); break;
            case "volume": dial(c, false); break;
            case "timer": timer(c); break;
            case "chrono": chrono(c); break;
            case "todo": todo(c); break;
            case "note": note(c); break;
            case "count": count(c); break;
            case "memory": memory(c); break;
            case "year": year(c); break;
            case "compass": compass(c); break;
            case "world": world(c); break;
            case "toggles": toggles(c); break;
            default: more(c);
        }
        lights(c, bg);
        plan();
    }

    /** Le verre : sombre, clair ou teinté, avec une lueur de la couleur du widget en haut. */
    private void tile(Canvas c, int bg) {
        int want = accent * 31 + bg;
        if (glass == null || glassFor != want || glassW != box.width() || glassH != box.height()) {
            glassFor = want;
            glassW = box.width();
            glassH = box.height();
            int top = bg == 1 ? 0x55FFFFFF : bg == 2 ? Tools.withAlpha(Tools.blend(accent, 0xFF14161E, 0.35f), 0xE6)
                    : Tools.withAlpha(Tools.blend(0xFF23262F, accent, 0.16f), 0xD0);
            int low = bg == 1 ? 0x26FFFFFF : bg == 2 ? Tools.withAlpha(Tools.blend(accent, 0xFF14161E, 0.72f), 0xE6)
                    : 0xD0101218;
            glass = new LinearGradient(box.left, box.top, box.left + glassW * 0.3f, box.bottom, top, low, Shader.TileMode.CLAMP);
            rim = new LinearGradient(box.left, box.top, box.right, box.bottom,
                    new int[]{0x70FFFFFF, 0x18FFFFFF, Tools.withAlpha(accent, 0x80)}, null, Shader.TileMode.CLAMP);
        }
        p.setColor(Color.BLACK);
        p.setStyle(Paint.Style.FILL);
        p.setShader(glass);
        c.drawPath(clip, p);
        p.setShader(rim);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(dp);
        c.drawPath(clip, p);
        p.setShader(null);
        p.setStyle(Paint.Style.FILL);
    }

    /** Par-dessus : la comète du contour à l'arrivée, l'onde du toucher. */
    private void lights(Canvas c, int bg) {
        if (st.speedFactor() == 0f) return;
        if (grow < 1f && bg != 3) {
            comet.draw(c, clip, box.centerX(), box.centerY(), 200 + 300 * Fx.easeOut(grow), 1.8f * dp, accent,
                    (float) Math.sin(Math.PI * grow));
        }
        float t = (now - tapAt) / 600f;
        if (tapAt > 0 && t < 1f) {
            c.save();
            c.clipPath(clip);
            Fx.wave(c, dp, tapX, tapY, 10 * dp + Math.max(W, H) * 0.9f * Fx.easeOut(t), t, accent, tapAt);
            c.restore();
        }
    }

    // ------------------------------------------------------------ outils de dessin

    /** Texte posé sur sa ligne de base, rétréci au besoin pour tenir dans maxW. align −1, 0, 1. */
    float text(Canvas c, String t, float x, float y, float size, int color, int align, Typeface face, float maxW) {
        tp.setTypeface(face);
        tp.setTextSize(size);
        tp.setColor(color);
        tp.setTextAlign(align < 0 ? Paint.Align.LEFT : align == 0 ? Paint.Align.CENTER : Paint.Align.RIGHT);
        float w = tp.measureText(t);
        if (w > maxW && maxW > 0) {
            float k = Math.max(0.72f, maxW / w);
            tp.setTextSize(size * k);
            if (tp.measureText(t) > maxW + 0.5f) {
                t = t.substring(0, tp.breakText(t, true, Math.max(0, maxW - tp.measureText("…")), null)).trim() + "…";
            }
            w = tp.measureText(t);
        }
        c.drawText(t, x, y, tp);
        return w;
    }

    /** Grand nombre : blanc en haut, couleur du widget en bas, centré verticalement sur y. */
    float big(Canvas c, String t, float x, float y, float size, int align, float maxW) {
        tp.setTypeface(BOLD);
        tp.setTextSize(size);
        float w = tp.measureText(t);
        if (w > maxW) {
            size *= maxW / w;
            tp.setTextSize(size);
            w = maxW;
        }
        float half = size * 0.36f;
        tp.setTextAlign(align < 0 ? Paint.Align.LEFT : align == 0 ? Paint.Align.CENTER : Paint.Align.RIGHT);
        tp.setColor(Color.WHITE);
        tp.setShader(new LinearGradient(0, y - half, 0, y + half * 1.1f, ink, Tools.blend(ink, accent, 0.75f), Shader.TileMode.CLAMP));
        c.drawText(t, x, y + half, tp);
        tp.setShader(null);
        return w;
    }

    void dot(Canvas c, float x, float y, float rad, int color) {
        p.setStyle(Paint.Style.FILL);
        p.setColor(color);
        c.drawCircle(x, y, rad, p);
    }

    void line(Canvas c, float x1, float y1, float x2, float y2, float w, int color) {
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeCap(Paint.Cap.ROUND);
        p.setStrokeWidth(w);
        p.setColor(color);
        c.drawLine(x1, y1, x2, y2, p);
    }

    /** Point brillant : un halo et son cœur blanc. */
    void spark(Canvas c, float x, float y, float rad, int color) {
        dot(c, x, y, rad * 2.6f, Tools.withAlpha(color, 0x30));
        dot(c, x, y, rad * 1.7f, Tools.withAlpha(color, 0x60));
        dot(c, x, y, rad, Color.WHITE);
    }

    /** Anneau lumineux : le rail, puis la part remplie avec son halo et sa pointe. */
    void ring(Canvas c, float x, float y, float rad, float w, float part, int color) {
        part = Math.max(0f, Math.min(1f, part));
        r.set(x - rad, y - rad, x + rad, y + rad);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeCap(Paint.Cap.ROUND);
        p.setStrokeWidth(w);
        p.setColor(Tools.withAlpha(ink, 0x1E));
        c.drawCircle(x, y, rad, p);
        if (part <= 0.001f) return;
        p.setStrokeWidth(w * 2.1f);
        p.setColor(Tools.withAlpha(color, 0x2C));
        c.drawArc(r, -90, 360 * part, false, p);
        p.setStrokeWidth(w);
        p.setColor(color);
        c.drawArc(r, -90, 360 * part, false, p);
        double a = Math.toRadians(-90 + 360 * part);
        spark(c, x + (float) Math.cos(a) * rad, y + (float) Math.sin(a) * rad, w * 0.42f, color);
    }

    void bar(Canvas c, float x1, float x2, float y, float w, float part, int color) {
        part = Math.max(0f, Math.min(1f, part));
        line(c, x1, y, x2, y, w, Tools.withAlpha(ink, 0x1E));
        if (part <= 0.001f) return;
        float x = x1 + (x2 - x1) * part;
        line(c, x1, y, x, y, w * 2.2f, Tools.withAlpha(color, 0x2C));
        line(c, x1, y, x, y, w, color);
        spark(c, x, y, w * 0.45f, color);
    }

    static String two(int n) {
        return n < 10 ? "0" + n : String.valueOf(n);
    }

    static String name(Calendar c, String pattern) {
        java.text.SimpleDateFormat f = new java.text.SimpleDateFormat(pattern, Locale.FRENCH);
        f.setTimeZone(c.getTimeZone());
        return f.format(c.getTime());
    }

    static String cap(String t) {
        return t.isEmpty() ? t : t.substring(0, 1).toUpperCase(Locale.FRENCH) + t.substring(1);
    }

    /** Message au centre quand il manque quelque chose (une ville, une autorisation…). */
    void ask(Canvas c, String title, String sub) {
        float size = Math.max(11 * dp, Math.min(17 * dp, s * 0.17f));
        text(c, title, cx, cy - size * 0.1f, size, ink, 0, BOLD, W);
        text(c, sub, cx, cy + size * 1.15f, size * 0.74f, accent, 0, MEDIUM, W);
    }

    // ------------------------------------------------------------ horloges

    private void clock(Canvas c) {
        boolean wide = W > H * 1.7f;
        float rad = s / 2f, x = wide ? L + rad : cx, y = cy;
        int sec = cal.get(Calendar.SECOND);
        boolean glide = st.speedFactor() != 0f && now - wokeAt < AWAKE;
        float secs = glide ? sec + cal.get(Calendar.MILLISECOND) / 1000f : sec;
        for (int i = 0; i < 60; i++) {
            double a = Math.toRadians(i * 6 - 90);
            float cos = (float) Math.cos(a), sin = (float) Math.sin(a);
            boolean five = i % 5 == 0;
            float behind = (secs - i + 60) % 60; // la traînée de la trotteuse
            float lit = Math.max(0f, 1f - behind / 22f) * grow;
            int col = lit > 0.02f ? Tools.withAlpha(accent, (int) (60 + 195 * lit)) : Tools.withAlpha(ink, five ? 0x90 : 0x2E);
            float in = rad * (five ? 0.86f : 0.91f) - lit * rad * 0.03f;
            line(c, x + cos * in, y + sin * in, x + cos * rad * 0.97f, y + sin * rad * 0.97f, (five ? 2.2f : 1.2f) * dp * (1f + 0.4f * lit), col);
        }
        float open = Fx.easeOut(grow), min = cal.get(Calendar.MINUTE) + sec / 60f, h = cal.get(Calendar.HOUR) + min / 60f;
        hand(c, x, y, h * 30 * open, rad * 0.5f, rad * 0.075f, ink);
        hand(c, x, y, min * 6 * open, rad * 0.75f, rad * 0.05f, Tools.blend(ink, accent, 0.55f));
        double a = Math.toRadians(secs * 6 - 90);
        float sx = x + (float) Math.cos(a) * rad * 0.8f, sy = y + (float) Math.sin(a) * rad * 0.8f;
        line(c, x - (sx - x) * 0.18f, y - (sy - y) * 0.18f, sx, sy, 1.3f * dp, Tools.withAlpha(accent, 0xB0));
        spark(c, sx, sy, Math.max(1.8f * dp, rad * 0.03f), accent);
        dot(c, x, y, rad * 0.07f, accent);
        dot(c, x, y, rad * 0.03f, 0xFF14161E);
        if (!wide) return;
        float tx = x + rad + 16 * dp, room = R - tx;
        big(c, cal.get(Calendar.HOUR_OF_DAY) + ":" + two(cal.get(Calendar.MINUTE)), tx, cy - s * 0.1f, s * 0.46f, -1, room);
        text(c, cap(name(cal, "EEEE d MMMM")), tx, cy + s * 0.32f, s * 0.15f, soft, -1, MEDIUM, room);
    }

    private void hand(Canvas c, float x, float y, float deg, float len, float w, int color) {
        double a = Math.toRadians(deg - 90);
        float ex = x + (float) Math.cos(a) * len, ey = y + (float) Math.sin(a) * len;
        line(c, x, y, ex, ey, w * 2.2f, Tools.withAlpha(color, 0x24));
        line(c, x, y, ex, ey, w, color);
    }

    private void digital(Canvas c) {
        String t = cal.get(Calendar.HOUR_OF_DAY) + ":" + two(cal.get(Calendar.MINUTE));
        boolean flat = H < 74 * dp;
        float size = Math.min(H * (flat ? 0.85f : 0.62f), W * 0.42f);
        float y = flat ? cy - 3 * dp : cy - H * 0.08f;
        float rise = (1f - Fx.easeOut(grow)) * 14 * dp;
        if (flat && W > H * 3.2f) { // tout en longueur : l'heure à gauche, la date à droite
            float w = big(c, t, L, y + rise, size, -1, W * 0.55f), z = Math.min(H * 0.26f, 17 * dp), room = W - w - 14 * dp;
            text(c, cap(name(cal, "EEEE")), R, y - z * 0.15f, z, ink, 1, BOLD, room);
            text(c, name(cal, "d MMMM"), R, y + z * 1.05f, z * 0.88f, accent, 1, MEDIUM, room);
        } else {
            big(c, t, cx, y + rise, size, 0, W);
        }
        if (!flat) {
            text(c, cap(name(cal, "EEEE d MMMM")), cx, y + size * 0.36f + Math.min(H * 0.2f, 26 * dp), Math.min(H * 0.13f, 15 * dp), soft, 0, MEDIUM, W);
        }
        // La journée qui avance, de minuit à minuit.
        float day = (cal.get(Calendar.HOUR_OF_DAY) * 60 + cal.get(Calendar.MINUTE)) / 1440f;
        bar(c, L + 4 * dp, R - 4 * dp, B - 1.5f * dp, 2.6f * dp, day * Fx.easeOut(grow), accent);
    }

    private static final String[][] ZONES = {
            {"Paris", "Europe/Paris"}, {"Londres", "Europe/London"}, {"New York", "America/New_York"},
            {"Montréal", "America/Toronto"}, {"Los Angeles", "America/Los_Angeles"}, {"Mexico", "America/Mexico_City"},
            {"São Paulo", "America/Sao_Paulo"}, {"Pointe-à-Pitre", "America/Guadeloupe"}, {"Dakar", "Africa/Dakar"},
            {"Alger", "Africa/Algiers"}, {"Casablanca", "Africa/Casablanca"}, {"La Réunion", "Indian/Reunion"},
            {"Istanbul", "Europe/Istanbul"}, {"Dubaï", "Asia/Dubai"}, {"Delhi", "Asia/Kolkata"},
            {"Bangkok", "Asia/Bangkok"}, {"Pékin", "Asia/Shanghai"}, {"Tokyo", "Asia/Tokyo"},
            {"Sydney", "Australia/Sydney"}, {"Nouméa", "Pacific/Noumea"}, {"Papeete", "Pacific/Tahiti"}};

    static String[] zoneNames() {
        String[] out = new String[ZONES.length];
        for (int i = 0; i < out.length; i++) out[i] = ZONES[i][0];
        return out;
    }

    static final int[] ZONE_DEFAULTS = {2, 17, 18};

    private void world(Canvas c) {
        int rows = 3;
        float row = H / rows;
        int here = cal.getTimeZone().getOffset(cal.getTimeInMillis());
        for (int i = 0; i < rows; i++) {
            int z = Math.max(0, Math.min(ZONES.length - 1, st.num(key + ":zone" + i, ZONE_DEFAULTS[i])));
            Calendar there = Calendar.getInstance(TimeZone.getTimeZone(ZONES[z][1]));
            there.setTimeInMillis(cal.getTimeInMillis());
            float y = T + row * (i + 0.5f), size = Math.min(row * 0.5f, W * 0.15f), slide = (1f - Fx.easeOut(grow)) * (12 + 14 * i) * dp;
            int h = there.get(Calendar.HOUR_OF_DAY);
            boolean day = h >= 7 && h < 20;
            float ic = Math.min(row * 0.17f, 8 * dp), ix = L + ic * 1.4f;
            if (day) sunIcon(c, ix, y, ic * 1.3f, 0xFFFFD166);
            else crescent(c, ix, y, ic * 1.15f, 0xFFB9C6FF);
            float x = L + ic * 3.6f;
            String t = h + ":" + two(there.get(Calendar.MINUTE));
            float w = text(c, t, R, y + size * 0.36f, size, ink, 1, BOLD, W * 0.45f);
            int diff = Math.round((there.getTimeZone().getOffset(cal.getTimeInMillis()) - here) / 60000f);
            String sign = diff == 0 ? "même heure" : (diff > 0 ? "+" : "−") + Math.abs(diff) / 60 + " h"
                    + (diff % 60 != 0 ? " " + Math.abs(diff) % 60 : "");
            int gap = there.get(Calendar.DAY_OF_YEAR) - cal.get(Calendar.DAY_OF_YEAR);
            if (gap != 0) sign += gap == 1 || gap < -1 ? " · demain" : " · hier";
            float room = R - w - x - 8 * dp;
            text(c, ZONES[z][0], x + slide, y - row * 0.02f, Math.min(row * 0.28f, 15 * dp), ink, -1, MEDIUM, room);
            text(c, sign, x + slide, y + row * 0.25f, Math.min(row * 0.2f, 11 * dp), accent, -1, MEDIUM, room);
            if (i > 0) line(c, L, T + row * i, R, T + row * i, 0.8f * dp, Tools.withAlpha(ink, 0x1E));
        }
    }

    // ------------------------------------------------------------ dates

    private void date(Canvas c) {
        int d = cal.get(Calendar.DAY_OF_MONTH), n = cal.getActualMaximum(Calendar.DAY_OF_MONTH);
        float rad = s / 2f - 3 * dp;
        for (int i = 1; i <= n; i++) { // un point par jour du mois
            double a = Math.toRadians(360.0 * (i - 1) / n - 90);
            float x = cx + (float) Math.cos(a) * rad, y = cy + (float) Math.sin(a) * rad;
            boolean in = i <= d && i <= n * Fx.easeOut(grow) + 0.5f;
            if (i == d) spark(c, x, y, Math.max(2.4f * dp, s * 0.024f), accent);
            else dot(c, x, y, Math.max(1.4f * dp, s * 0.013f), in ? accent : Tools.withAlpha(ink, 0x30));
        }
        text(c, name(cal, "EEEE").toUpperCase(Locale.FRENCH), cx, cy - s * 0.22f, s * 0.09f, accent, 0, BOLD, s * 0.66f);
        big(c, String.valueOf(d), cx, cy + s * 0.01f, s * 0.42f, 0, s * 0.7f);
        text(c, name(cal, "MMMM"), cx, cy + s * 0.31f, s * 0.1f, soft, 0, MEDIUM, s * 0.55f);
    }

    private int monthOff;
    private float monthSlide; // ±1 → 0 : le mois arrive de ce côté
    private long monthAt;

    private void month(Canvas c) {
        Calendar m = (Calendar) cal.clone();
        int today = m.get(Calendar.DAY_OF_MONTH);
        m.set(Calendar.DAY_OF_MONTH, 1);
        m.add(Calendar.MONTH, monthOff);
        float head = Math.min(H * 0.15f, 26 * dp), size = head * 0.62f;
        text(c, cap(name(m, "MMMM yyyy")), cx, T + head * 0.62f, size, ink, 0, BOLD, W - head * 3);
        for (int i = -1; i < 2; i += 2) { // ‹ ›
            float ax = i < 0 ? L + head * 0.4f : R - head * 0.4f, ay = T + head * 0.42f, k = head * 0.2f;
            line(c, ax - i * k * 0.5f, ay - k, ax + i * k * 0.5f, ay, 1.8f * dp, accent);
            line(c, ax + i * k * 0.5f, ay, ax - i * k * 0.5f, ay + k, 1.8f * dp, accent);
        }
        int lead = (m.get(Calendar.DAY_OF_WEEK) + 5) % 7, n = m.getActualMaximum(Calendar.DAY_OF_MONTH);
        int rows = 1 + (lead + n + 6) / 7;
        float cw = W / 7f, rh = (H - head) / rows, ts = Math.min(Math.min(rh * 0.56f, cw * 0.5f), 15 * dp);
        String days = "LMMJVSD";
        for (int i = 0; i < 7; i++) {
            text(c, days.substring(i, i + 1), L + cw * (i + 0.5f), T + head + rh * 0.5f + ts * 0.36f, ts * 0.85f,
                    i > 4 ? accent : soft, 0, BOLD, cw);
        }
        float t = st.speedFactor() == 0f ? 1f : Math.min(1f, (now - monthAt) / 260f);
        float dx = monthSlide * W * 0.35f * (1f - Fx.easeOut(t));
        if (t < 1f) postInvalidateOnAnimation();
        for (int d = 1; d <= n; d++) {
            int at = lead + d - 1, col = at % 7, row = 1 + at / 7;
            float x = L + cw * (col + 0.5f) + dx, y = T + head + rh * (row + 0.5f);
            float in = Math.max(0f, Math.min(1f, grow * 2.2f - (col + row) * 0.1f)) * t; // en diagonale
            boolean now = monthOff == 0 && d == today;
            if (now) {
                float rad = Math.min(cw, rh) * 0.5f;
                dot(c, x, y, rad * (1.25f + 0.08f * (float) Math.sin(anim * 3)), Tools.withAlpha(accent, 0x38));
                dot(c, x, y, rad, accent);
            }
            boolean past = monthOff < 0 || (monthOff == 0 && d < today);
            int color = now ? 0xFF12141B : col > 4 ? Tools.blend(ink, accent, 0.5f) : ink;
            text(c, String.valueOf(d), x, y + ts * 0.36f, ts, Tools.withAlpha(color, (int) ((past ? 0x70 : 0xFF) * in)), 0, now ? BOLD : MEDIUM, cw);
        }
    }

    private void count(Canvas c) {
        String name = demo ? "Vacances" : data("name");
        if (name == null) {
            ask(c, "Compte à rebours", "Touche pour choisir");
            return;
        }
        long today = Math.floorDiv(cal.getTimeInMillis() + cal.getTimeZone().getOffset(cal.getTimeInMillis()), 86400000L);
        long day = demo ? today + 12 : num("day"), from = demo ? today - 18 : num("from"), left = day - today;
        float part = left <= 0 ? 1f : Math.max(0f, Math.min(1f, (today - from) / (float) Math.max(1, day - from)));
        float rad = s / 2f - 5 * dp;
        ring(c, cx, cy, rad, Math.max(4 * dp, s * 0.045f), part * Fx.easeOut(grow), accent);
        String top = left == 0 ? "Jour J" : left > 0 ? "J − " + left : "J + " + -left;
        big(c, top, cx, cy - s * 0.04f, s * 0.26f, 0, s * 0.68f);
        text(c, name, cx, cy + s * 0.2f, s * 0.1f, soft, 0, MEDIUM, s * 0.62f);
        if (left == 0 && st.speedFactor() != 0f) { // le grand jour : des étincelles tournent
            for (int i = 0; i < 8; i++) {
                double a = anim * 1.4 + i * Math.PI / 4;
                float k = rad * (0.78f + 0.08f * (float) Math.sin(anim * 3 + i));
                dot(c, cx + (float) Math.cos(a) * k, cy + (float) Math.sin(a) * k, 2 * dp, Store.GROUP_COLORS[i % 8]);
            }
        }
    }

    private void year(Canvas c) {
        float day = (cal.get(Calendar.HOUR_OF_DAY) * 60 + cal.get(Calendar.MINUTE)) / 1440f;
        float week = ((cal.get(Calendar.DAY_OF_WEEK) + 5) % 7 + day) / 7f;
        float month = (cal.get(Calendar.DAY_OF_MONTH) - 1 + day) / cal.getActualMaximum(Calendar.DAY_OF_MONTH);
        float all = (cal.get(Calendar.DAY_OF_YEAR) - 1 + day) / cal.getActualMaximum(Calendar.DAY_OF_YEAR);
        String[] names = {"Jour", "Semaine", cap(name(cal, "MMMM")), String.valueOf(cal.get(Calendar.YEAR))};
        float[] parts = {day, week, month, all};
        float row = H / 4f, size = Math.min(row * 0.38f, 14 * dp);
        for (int i = 0; i < 4; i++) {
            float y = T + row * i, k = Math.max(0f, Math.min(1f, grow * 1.6f - i * 0.2f));
            int col = Tools.blend(accent, Color.WHITE, i * 0.16f);
            text(c, names[i], L, y + size, size, ink, -1, MEDIUM, W * 0.65f);
            text(c, (int) (parts[i] * 100) + " %", R, y + size, size, col, 1, BOLD, W * 0.35f);
            bar(c, L + 3 * dp, R - 3 * dp, y + size + Math.min(row * 0.3f, 9 * dp), Math.min(4.5f * dp, row * 0.13f), parts[i] * Fx.easeOut(k), col);
        }
    }

    // ------------------------------------------------------------ ciel

    private void sunIcon(Canvas c, float x, float y, float rad, int col) {
        for (int i = 0; i < 8; i++) {
            double a = i * Math.PI / 4 + anim * 0.5;
            float cos = (float) Math.cos(a), sin = (float) Math.sin(a);
            line(c, x + cos * rad * 0.76f, y + sin * rad * 0.76f, x + cos * rad, y + sin * rad, Math.max(1f, rad * 0.11f), col);
        }
        dot(c, x, y, rad * 0.72f, Tools.withAlpha(col, 0x38));
        dot(c, x, y, rad * 0.52f, col);
    }

    void crescent(Canvas c, float x, float y, float rad, int col) {
        path.reset();
        path.addCircle(x, y, rad, Path.Direction.CW);
        Path cut = new Path();
        cut.addCircle(x + rad * 0.5f, y - rad * 0.28f, rad * 0.85f, Path.Direction.CW);
        path.op(cut, Path.Op.DIFFERENCE);
        p.setStyle(Paint.Style.FILL);
        p.setColor(col);
        c.drawPath(path, p);
    }

    private void cloud(Canvas c, float x, float y, float w, int col) {
        path.reset();
        path.setFillType(Path.FillType.WINDING);
        path.addCircle(x - w * 0.25f, y + w * 0.02f, w * 0.17f, Path.Direction.CW);
        path.addCircle(x - w * 0.02f, y - w * 0.1f, w * 0.24f, Path.Direction.CW);
        path.addCircle(x + w * 0.25f, y + w * 0.01f, w * 0.18f, Path.Direction.CW);
        path.addRoundRect(x - w * 0.42f, y - w * 0.02f, x + w * 0.43f, y + w * 0.19f, w * 0.105f, w * 0.105f, Path.Direction.CW);
        p.setStyle(Paint.Style.FILL);
        p.setColor(col);
        c.drawPath(path, p);
    }

    /** Le temps qu'il fait, animé, dans un carré de côté w centré en (x, y). */
    private void sky(Canvas c, int code, boolean day, float x, float y, float w) {
        int gold = 0xFFFFD166, moon = 0xFFB9C6FF, white = 0xFFF1F4FF, gray = 0xFFB8C0D4;
        float drift = (float) Math.sin(anim * 0.9) * w * 0.025f;
        if (code == 0) {
            if (day) sunIcon(c, x, y, w * 0.46f, gold);
            else crescent(c, x, y, w * 0.36f, moon);
            return;
        }
        if (code == 1 || code == 2) {
            if (day) sunIcon(c, x + w * 0.14f, y - w * 0.14f, w * 0.32f, gold);
            else crescent(c, x + w * 0.16f, y - w * 0.16f, w * 0.24f, moon);
            cloud(c, x - w * 0.06f + drift, y + w * 0.14f, w * 0.8f, white);
            return;
        }
        if (code == 45 || code == 48) {
            for (int i = 0; i < 4; i++) {
                float d = (float) Math.sin(anim * 0.8 + i * 1.3) * w * 0.07f, half = w * (i % 2 == 0 ? 0.36f : 0.28f);
                line(c, x - half + d, y + (i - 1.5f) * w * 0.17f, x + half + d, y + (i - 1.5f) * w * 0.17f, w * 0.07f, i % 2 == 0 ? white : gray);
            }
            return;
        }
        boolean snow = (code >= 71 && code <= 77) || code == 85 || code == 86, storm = code >= 95, wet = code >= 51;
        if (code == 3) cloud(c, x + w * 0.14f - drift, y - w * 0.12f, w * 0.7f, gray);
        float cy0 = y - (wet ? w * 0.12f : 0);
        if (wet) {
            int n = code < 60 ? 3 : 4;
            for (int i = 0; i < n; i++) {
                float t = (anim * (snow ? 0.45f : 1.3f) + i * 0.37f) % 1f, dx = x + (i - (n - 1) / 2f) * w * 0.19f;
                float dy = cy0 + w * (0.2f + 0.34f * t);
                int a = (int) (255 * Math.sin(Math.PI * Math.min(1f, t * 1.05f)));
                if (snow) dot(c, dx + (float) Math.sin(anim * 2 + i) * w * 0.03f, dy, w * 0.04f, Tools.withAlpha(Color.WHITE, a));
                else line(c, dx, dy, dx - w * 0.03f, dy + w * 0.09f, w * 0.045f, Tools.withAlpha(0xFF6FD3FF, a));
            }
        }
        if (storm) {
            float flash = (anim * 0.7f) % 1f;
            path.reset();
            path.moveTo(x + w * 0.06f, cy0 + w * 0.08f);
            path.lineTo(x - w * 0.1f, cy0 + w * 0.36f);
            path.lineTo(x + w * 0.0f, cy0 + w * 0.36f);
            path.lineTo(x - w * 0.05f, cy0 + w * 0.6f);
            path.lineTo(x + w * 0.14f, cy0 + w * 0.27f);
            path.lineTo(x + w * 0.04f, cy0 + w * 0.27f);
            path.close();
            p.setStyle(Paint.Style.FILL);
            p.setColor(flash < 0.12f ? Color.WHITE : gold);
            c.drawPath(path, p);
        }
        cloud(c, x + drift, cy0, w * 0.86f, storm || code == 3 ? 0xFFD5DBEA : white);
    }

    private static MiniData.Weather sample;

    private static MiniData.Weather sample() {
        if (sample != null) return sample;
        MiniData.Weather w = new MiniData.Weather();
        w.city = "Ma ville";
        w.lat = 48.86;
        w.lon = 2.35;
        w.temp = 21;
        w.code = 2;
        w.wind = 12;
        float[] t = {21, 22, 23, 22, 20, 18, 17, 16};
        int[] k = {2, 1, 0, 0, 2, 3, 61, 61};
        for (int i = 0; i < 8; i++) w.hours.add(new float[]{14 + i, t[i], k[i]});
        for (int i = 0; i < 6; i++) w.days.add(new float[]{1 + (i + 2) % 7, 13 + i % 3, 23 - i % 4, k[i + 1]});
        return sample = w;
    }

    private static String deg(float t) {
        int n = Math.round(t);
        return (n < 0 ? "−" + -n : String.valueOf(n)) + "°";
    }

    private void weather(Canvas c) {
        MiniData.Weather w = demo ? sample() : MiniData.weather(st);
        if (w == null) {
            boolean city = MiniData.city(st) != null;
            ask(c, city ? "Météo en route…" : "Météo", city ? "Il faut Internet" : "Touche pour choisir ta ville");
            return;
        }
        boolean wide = W > H * 1.25f, tall = H > 100 * dp;
        float hi = w.days.isEmpty() ? w.temp : w.days.get(0)[2], lo = w.days.isEmpty() ? w.temp : w.days.get(0)[1];
        String range = "↑" + deg(hi) + "  ↓" + deg(lo);
        boolean old = !demo && Math.abs(System.currentTimeMillis() - w.at) > 3 * 3600_000L; // prévisions anciennes : on le dit
        String under = old ? "Relevé de " + age(w.at) : MiniData.weatherName(w.code);
        if (!wide) {
            float ic = s * 0.42f;
            sky(c, w.code, w.day, L + ic * 0.5f, T + ic * 0.5f, ic * (0.8f + 0.2f * Fx.easeOut(grow)));
            big(c, deg(w.temp), R, T + ic * 0.5f, s * 0.34f, 1, W - ic);
            float z = s * 0.105f;
            text(c, w.city, L, B - z * 2.75f, z * 1.15f, ink, -1, BOLD, W);
            text(c, under, L, B - z * 1.4f, z, soft, -1, MEDIUM, W);
            text(c, range, L, B - z * 0.1f, z, accent, -1, MEDIUM, W);
            return;
        }
        float top = tall ? H * 0.46f : H, ic = Math.min(top, W * 0.26f), my = T + top / 2f;
        sky(c, w.code, w.day, L + ic * 0.5f, my, ic * (0.8f + 0.2f * Fx.easeOut(grow)));
        float tw = big(c, deg(w.temp), L + ic * 1.12f, my, top * 0.62f, -1, W * 0.3f);
        float x = L + ic * 1.12f + tw + 12 * dp, room = R - x, z = Math.min(top * 0.24f, 15 * dp);
        text(c, w.city, x, my - z * 0.75f, z * 1.1f, ink, -1, BOLD, room);
        text(c, under, x, my + z * 0.5f, z * 0.92f, soft, -1, MEDIUM, room);
        text(c, range, x, my + z * 1.7f, z * 0.92f, accent, -1, MEDIUM, room);
        if (!tall) return;
        // Les heures qui viennent : la courbe des températures et le temps prévu.
        int n = Math.min(w.hours.size(), Math.max(4, Math.min(8, (int) (W / (44 * dp)))));
        if (n < 2) return;
        float cw = W / n, y1 = T + top + H * 0.03f, y2 = B, h = y2 - y1, min = 99, max = -99, lab = Math.min(h * 0.2f, 11.5f * dp);
        for (int i = 0; i < n; i++) {
            min = Math.min(min, w.hours.get(i)[1]);
            max = Math.max(max, w.hours.get(i)[1]);
        }
        float curveTop = y1 + lab * 1.35f, curveH = h * 0.2f, lx = 0, ly = 0;
        path.reset();
        float[] ys = new float[n];
        for (int i = 0; i < n; i++) {
            float px = L + cw * (i + 0.5f);
            ys[i] = curveTop + curveH * (1f - (w.hours.get(i)[1] - min) / Math.max(1f, max - min)) + (1f - Fx.easeOut(grow)) * h * 0.3f;
            if (i == 0) path.moveTo(px, ys[i]);
            else path.cubicTo((lx + px) / 2f, ly, (lx + px) / 2f, ys[i], px, ys[i]);
            lx = px;
            ly = ys[i];
        }
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(5 * dp);
        p.setColor(Tools.withAlpha(accent, 0x30));
        c.drawPath(path, p);
        p.setStrokeWidth(1.8f * dp);
        p.setColor(accent);
        c.drawPath(path, p);
        for (int i = 0; i < n; i++) {
            float[] o = w.hours.get(i);
            float px = L + cw * (i + 0.5f);
            if (i == 0) spark(c, px, ys[0], 2.2f * dp, accent);
            else dot(c, px, ys[i], 2 * dp, accent);
            text(c, deg(o[1]), px, ys[i] - lab * 0.55f, lab, ink, 0, MEDIUM, cw);
            boolean day = o[0] >= 7 && o[0] < 21;
            float small = Math.min(h * 0.28f, cw * 0.62f);
            sky(c, (int) o[2], day, px, y2 - lab * 1.35f - small * 0.5f, small);
            text(c, i == 0 ? "Là" : (int) o[0] + " h", px, y2 - lab * 0.1f, lab * 0.92f, soft, 0, MEDIUM, cw);
        }
    }

    private static String age(long at) {
        long h = Math.max(1, (System.currentTimeMillis() - at) / 3600_000L);
        return h < 48 ? "il y a " + h + " h" : "il y a " + h / 24 + " j";
    }

    private void sun(Canvas c) {
        Object[] city = demo ? new Object[]{"", 48.86, 2.35} : MiniData.city(st);
        if (city == null) {
            ask(c, "Lever et coucher", "Touche pour choisir ta ville");
            return;
        }
        Calendar noon = (Calendar) cal.clone();
        noon.set(Calendar.HOUR_OF_DAY, 12);
        noon.set(Calendar.MINUTE, 0);
        long[] rs = MiniData.sun((Double) city[1], (Double) city[2], noon.getTimeInMillis());
        if (rs == null) {
            ask(c, "Pas de lever aujourd'hui", (String) city[0]);
            return;
        }
        float z = Math.min(H * 0.13f, 14 * dp), base = B - z * 2.5f, rx = W * 0.42f, ry = Math.min(base - T - 8 * dp, rx * 1.1f);
        float t = (cal.getTimeInMillis() - rs[0]) / (float) (rs[1] - rs[0]);
        boolean up = t >= 0 && t <= 1;
        r.set(cx - rx, base - ry, cx + rx, base + ry);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(2 * dp);
        p.setColor(Tools.withAlpha(ink, 0x28));
        c.drawArc(r, 180, 180, false, p);
        int gold = 0xFFFFC857;
        float at = Math.max(0f, Math.min(1f, t)) * Fx.easeOut(grow);
        if (t > 0) {
            p.setStrokeWidth(6 * dp);
            p.setColor(Tools.withAlpha(gold, 0x30));
            c.drawArc(r, 180, 180 * at, false, p);
            p.setStrokeWidth(2.4f * dp);
            p.setColor(gold);
            c.drawArc(r, 180, 180 * at, false, p);
        }
        line(c, L, base, R, base, dp, Tools.withAlpha(ink, 0x50));
        if (up) {
            double a = Math.PI * (1 + at);
            float x = cx + (float) Math.cos(a) * rx, y = base + (float) Math.sin(a) * ry;
            dot(c, x, y, 17 * dp, Tools.withAlpha(gold, 0x26));
            sunIcon(c, x, y, 11 * dp, gold);
        }
        Calendar k = (Calendar) cal.clone();
        for (int i = 0; i < 2; i++) {
            k.setTimeInMillis(rs[i]);
            text(c, k.get(Calendar.HOUR_OF_DAY) + ":" + two(k.get(Calendar.MINUTE)), i == 0 ? L : R, B - z * 0.95f, z * 1.15f, ink, i == 0 ? -1 : 1, BOLD, W * 0.4f);
            text(c, i == 0 ? "lever" : "coucher", i == 0 ? L : R, B, z * 0.8f, soft, i == 0 ? -1 : 1, MEDIUM, W * 0.4f);
        }
        long left = up ? rs[1] - cal.getTimeInMillis() : -1;
        String mid = up ? left / 3600000 + " h " + two((int) (left / 60000 % 60)) : "Nuit";
        text(c, mid, cx, base - ry * 0.28f, Math.min(ry * 0.32f, z * 1.8f), ink, 0, BOLD, rx * 1.2f);
        if (up) text(c, "de jour encore", cx, base - ry * 0.28f + z, z * 0.8f, soft, 0, MEDIUM, rx * 1.3f);
    }

    private static final float[][] CRATERS = {{-0.35f, -0.3f, 0.2f}, {0.25f, -0.42f, 0.13f}, {0.32f, 0.12f, 0.24f},
            {-0.22f, 0.3f, 0.16f}, {-0.62f, 0.12f, 0.1f}, {0.05f, 0.66f, 0.13f}, {0.02f, -0.06f, 0.09f}};

    private void moon(Canvas c) {
        double age = MiniData.moonAge(cal.getTimeInMillis());
        double shown = age * Fx.easeOut(grow); // elle passe par ses phases en arrivant
        boolean wide = W > H * 1.6f;
        float rad = wide ? s * 0.44f : s * 0.34f, x = wide ? L + rad + 4 * dp : cx, y = wide ? cy : T + rad + 3 * dp;
        dot(c, x, y, rad * 1.12f, 0x14FFFFFF);
        dot(c, x, y, rad, 0xFF262A38);
        // Partie éclairée : un demi-disque et la demi-ellipse du terminateur.
        boolean waxing = shown < 0.5;
        float k = (float) Math.cos(2 * Math.PI * shown);
        path.reset();
        r.set(x - rad, y - rad, x + rad, y + rad);
        path.addArc(r, waxing ? -90 : 90, 180);
        float ex = Math.abs(k) * rad;
        r.set(x - ex, y - rad, x + ex, y + rad);
        // Du bas vers le haut (lune montante) ou du haut vers le bas, par le bon côté.
        path.arcTo(r, waxing ? 90 : -90, (k > 0) ? -180 : 180, false);
        path.close();
        p.setStyle(Paint.Style.FILL);
        p.setColor(0xFFF3EFDD);
        c.drawPath(path, p);
        c.save();
        c.clipPath(path);
        for (float[] q : CRATERS) dot(c, x + q[0] * rad, y + q[1] * rad, q[2] * rad, 0x1E3A3524);
        c.restore();
        int lit = (int) Math.round((1 - Math.cos(2 * Math.PI * age)) * 50);
        double full = ((0.5 - age + 1) % 1) * 29.530588853;
        String next = MiniData.moonName(age).equals("Pleine lune") ? lit + " % éclairée" : "Pleine lune dans " + Math.max(1, Math.round(full)) + " j";
        float z = wide ? Math.min(H * 0.2f, 16 * dp) : Math.min(s * 0.105f, 15 * dp);
        if (wide) {
            float tx = x + rad + 14 * dp, room = R - tx;
            text(c, MiniData.moonName(age), tx, cy - z * 0.6f, z, ink, -1, BOLD, room);
            text(c, lit + " % éclairée", tx, cy + z * 0.6f, z * 0.82f, soft, -1, MEDIUM, room);
            if (!next.endsWith("éclairée")) text(c, next, tx, cy + z * 1.7f, z * 0.82f, accent, -1, MEDIUM, room);
        } else {
            text(c, MiniData.moonName(age), cx, B - z * 1.25f, z, ink, 0, BOLD, W);
            text(c, next, cx, B, z * 0.85f, accent, 0, MEDIUM, W);
        }
    }

    // ------------------------------------------------------------ téléphone

    int level = 72;
    boolean charging;
    private float heat;
    private long full = -1, batteryAt;

    void readBattery() {
        if (demo || (batteryAt > 0 && now - batteryAt < 3000)) return;
        batteryAt = now;
        try {
            Intent i = getContext().getApplicationContext().registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
            if (i != null) {
                int max = Math.max(1, i.getIntExtra(BatteryManager.EXTRA_SCALE, 100));
                level = Math.round(100f * i.getIntExtra(BatteryManager.EXTRA_LEVEL, 0) / max);
                int state = i.getIntExtra(BatteryManager.EXTRA_STATUS, 0);
                charging = state == BatteryManager.BATTERY_STATUS_CHARGING || state == BatteryManager.BATTERY_STATUS_FULL;
                heat = i.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) / 10f;
            }
            BatteryManager bm = getContext().getSystemService(BatteryManager.class);
            full = charging && bm != null && android.os.Build.VERSION.SDK_INT >= 28 ? bm.computeChargeTimeRemaining() : -1;
        } catch (RuntimeException ignored) {
        }
    }

    /** Remplit le widget jusqu'à fill (0–1) ; renvoie la hauteur de la surface. */
    float liquid(Canvas c, float fill, int col) {
        float y = box.bottom - box.height() * fill;
        c.save();
        c.clipPath(clip);
        for (int k = 0; k < 2; k++) {
            float amp = (fill >= 0.99f ? 0 : 3.2f * dp) * (1f + (1f - grow) * 2.5f), len = box.width() * (k == 0 ? 0.9f : 0.65f);
            path.reset();
            path.moveTo(box.left, box.bottom);
            for (int i = 0; i <= 24; i++) {
                float x = box.left + box.width() * i / 24f;
                path.lineTo(x, y + amp * (float) Math.sin(x / len * 2 * Math.PI + anim * (k == 0 ? 2.1 : -1.6) + k * 2));
            }
            path.lineTo(box.right, box.bottom);
            path.close();
            p.setStyle(Paint.Style.FILL);
            p.setShader(new LinearGradient(0, y, 0, box.bottom, Tools.withAlpha(col, k == 0 ? 0x60 : 0xB0),
                    Tools.withAlpha(Tools.blend(col, 0xFF101218, 0.55f), k == 0 ? 0x60 : 0xB0), Shader.TileMode.CLAMP));
            p.setAlpha(255);
            c.drawPath(path, p);
            p.setShader(null);
        }
        c.restore();
        return y;
    }

    private void battery(Canvas c) {
        readBattery();
        int col = level <= 15 && !charging ? 0xFFFF6B6B : level <= 30 && !charging ? 0xFFFFB86B : charging ? 0xFF7EE0A1 : accent;
        // Le liquide monte jusqu'au niveau, deux vagues en opposition, des bulles pendant la charge.
        float y = liquid(c, level / 100f * Fx.easeOut(grow), col);
        c.save();
        c.clipPath(clip);
        if (charging) {
            for (int i = 0; i < 9; i++) {
                float t = (anim * (0.22f + i % 3 * 0.07f) + i * 0.31f) % 1f;
                float bx = box.left + box.width() * ((i * 0.37f + 0.12f) % 1f) + (float) Math.sin(anim * 2 + i) * 3 * dp;
                dot(c, bx, box.bottom - (box.bottom - y) * t, (1.4f + i % 3) * dp, Tools.withAlpha(Color.WHITE, (int) (120 * (1f - t))));
            }
        }
        c.restore();
        boolean flat = H < 82 * dp && W > H * 2f, wide = W > H * 1.7f;
        float size = flat ? H * 0.66f : s * 0.38f;
        String sub = charging ? (full > 0 ? "Pleine dans " + span(full) : level >= 100 ? "Chargée" : "En charge")
                : demo || heat <= 0 ? "Batterie" : "Batterie · " + Math.round(heat) + " °C";
        float x = wide ? L : cx;
        float w = big(c, level + " %", x, flat ? cy : cy - s * 0.08f, size, wide ? -1 : 0, W * (wide ? 0.5f : 1f));
        if (flat) text(c, sub, R, cy + 5 * dp, Math.min(15 * dp, H * 0.34f), ink, 1, MEDIUM, W - w - 24 * dp);
        else text(c, sub, x, cy + s * 0.24f, Math.min(s * 0.11f, 15 * dp), ink, wide ? -1 : 0, MEDIUM, W);
        if (charging && !flat) bolt(c, wide ? R - s * 0.2f : cx, wide ? cy : T + s * 0.09f, s * (wide ? 0.4f : 0.13f), 0xFFFFE07A);
    }

    void bolt(Canvas c, float x, float y, float h, int col) {
        path.reset();
        path.moveTo(x + h * 0.12f, y - h * 0.5f);
        path.lineTo(x - h * 0.28f, y + h * 0.08f);
        path.lineTo(x - h * 0.02f, y + h * 0.08f);
        path.lineTo(x - h * 0.12f, y + h * 0.5f);
        path.lineTo(x + h * 0.28f, y - h * 0.1f);
        path.lineTo(x + h * 0.02f, y - h * 0.1f);
        path.close();
        p.setStyle(Paint.Style.FILL);
        p.setColor(col);
        c.drawPath(path, p);
    }

    static String span(long ms) {
        long m = Math.max(1, ms / 60000);
        return m >= 60 ? m / 60 + " h " + two((int) (m % 60)) : m + " min";
    }

    private long diskAt, diskFree, diskAll;

    private void memory(Canvas c) {
        if (diskAt == 0 || now - diskAt > 30_000) {
            diskAt = now;
            try {
                android.os.StatFs f = new android.os.StatFs(android.os.Environment.getDataDirectory().getPath());
                diskAll = f.getTotalBytes();
                diskFree = f.getAvailableBytes();
            } catch (RuntimeException ignored) {
            }
        }
        android.app.ActivityManager.MemoryInfo mi = new android.app.ActivityManager.MemoryInfo();
        android.app.ActivityManager am = getContext().getSystemService(android.app.ActivityManager.class);
        if (am != null) am.getMemoryInfo(mi);
        float disk = demo ? 0.62f : diskAll <= 0 ? 0 : 1f - diskFree / (float) diskAll;
        float ram = demo ? 0.48f : mi.totalMem <= 0 ? 0 : 1f - mi.availMem / (float) mi.totalMem;
        boolean wide = W > H * 1.5f;
        float w = Math.max(5 * dp, s * 0.07f), rad = s / 2f - w, x = wide ? L + s / 2f : cx, open = Fx.easeOut(grow);
        int second = Tools.blend(accent, 0xFFFF8FA3, 0.65f);
        ring(c, x, cy, rad, w, disk * open, accent);
        ring(c, x, cy, rad - w * 2f, w, ram * open, second);
        String d = Math.round(disk * 100) + " %", m = Math.round(ram * 100) + " %";
        if (wide) {
            float tx = x + s / 2f + 14 * dp, room = R - tx, z = Math.min(H * 0.17f, 16 * dp);
            text(c, "Stockage " + d, tx, cy - z * 1.1f, z, accent, -1, BOLD, room);
            text(c, demo ? "49 Go libres" : diskFree / 1000000000L + " Go libres", tx, cy - z * 0.05f, z * 0.8f, soft, -1, MEDIUM, room);
            text(c, "Mémoire " + m, tx, cy + z * 1.45f, z, second, -1, BOLD, room);
            text(c, "utilisée par les applis", tx, cy + z * 2.4f, z * 0.8f, soft, -1, MEDIUM, room);
        } else {
            float room = (rad - w * 2.8f) * 1.7f;
            text(c, d, cx, cy + s * 0.01f, s * 0.13f, accent, 0, BOLD, room);
            text(c, m, cx, cy + s * 0.13f, s * 0.1f, second, 0, BOLD, room);
        }
    }

    // ------------------------------------------------------------ molettes (luminosité, volume, minuteur)

    private float held = -1f; // position tenue par le doigt
    private int lightMax;

    private float dialValue(boolean light) {
        if (demo) return light ? 0.64f : 0.4f;
        if (held >= 0) return held;
        if (light) return Brightness.get(getContext());
        AudioManager am = getContext().getSystemService(AudioManager.class);
        if (am == null) return 0;
        return am.getStreamVolume(AudioManager.STREAM_MUSIC) / (float) Math.max(1, am.getStreamMaxVolume(AudioManager.STREAM_MUSIC));
    }

    private void dial(Canvas c, boolean light) {
        float v = dialValue(light), shown = v * Fx.easeOut(grow), rad = s / 2f - 2 * dp;
        int col = light ? Tools.blend(accent, 0xFFFFD166, 0.6f) : accent, n = 44;
        // Deux cent soixante-dix degrés de barrettes, qui s'allument jusqu'à la valeur.
        for (int i = 0; i < n; i++) {
            float k = i / (n - 1f), lit = Math.max(0f, Math.min(1f, (shown - k) * n + 1f));
            if (shown <= 0.001f) lit = 0;
            double a = Math.toRadians(135 + 270 * k);
            float cos = (float) Math.cos(a), sin = (float) Math.sin(a), in = rad * (0.84f - 0.05f * lit * k);
            if (lit > 0) line(c, cx + cos * in, cy + sin * in, cx + cos * rad, cy + sin * rad, s * 0.045f, Tools.withAlpha(col, (int) (0x24 * lit)));
            line(c, cx + cos * in, cy + sin * in, cx + cos * rad, cy + sin * rad, Math.max(1.6f * dp, s * 0.016f),
                    lit > 0 ? Tools.withAlpha(Tools.blend(col, Color.WHITE, 0.45f * k), (int) (90 + 165 * lit)) : Tools.withAlpha(ink, 0x26));
        }
        double a = Math.toRadians(135 + 270 * shown);
        spark(c, cx + (float) Math.cos(a) * rad * 0.7f, cy + (float) Math.sin(a) * rad * 0.7f, Math.max(2.2f * dp, s * 0.022f), col);
        big(c, Math.round(v * 100) + "", cx, cy - s * 0.03f, s * 0.32f, 0, s * 0.6f);
        float y = cy + s * 0.27f;
        if (light && !demo && !Brightness.allowed(getContext())) text(c, "À autoriser", cx, y + s * 0.03f, s * 0.085f, soft, 0, MEDIUM, s * 0.5f);
        else if (light) sunIcon(c, cx, y, s * 0.075f * (0.7f + 0.5f * v), col);
        else speaker(c, cx, y, s * 0.13f, v, col);
    }

    private void speaker(Canvas c, float x, float y, float h, float v, int col) {
        path.reset();
        float x0 = x - h * 0.55f;
        path.moveTo(x0, y - h * 0.18f);
        path.lineTo(x0 + h * 0.22f, y - h * 0.18f);
        path.lineTo(x0 + h * 0.52f, y - h * 0.45f);
        path.lineTo(x0 + h * 0.52f, y + h * 0.45f);
        path.lineTo(x0 + h * 0.22f, y + h * 0.18f);
        path.lineTo(x0, y + h * 0.18f);
        path.close();
        p.setStyle(Paint.Style.FILL);
        p.setColor(col);
        c.drawPath(path, p);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(h * 0.1f);
        for (int i = 0; i < 2; i++) {
            float q = h * (0.24f + 0.24f * i);
            if (v <= i * 0.5f) break;
            r.set(x0 + h * 0.55f - q, y - q, x0 + h * 0.55f + q, y + q);
            c.drawArc(r, -42, 84, false, p);
        }
    }

    private void timer(Canvas c) {
        long end = demo ? 0 : num("end"), total = Math.max(1, num("total")), left = end - System.currentTimeMillis();
        if (end > 0 && left <= 0) {
            put("end", 0); // l'appli Horloge sonne ; ici l'anneau se vide et s'éteint
            end = 0;
            tapAt = now;
            tapX = cx;
            tapY = cy;
        }
        int min = demo ? 25 : minutes();
        float rad = s / 2f - 2 * dp, part = end > 0 ? left / (float) total : min / 60f;
        part = Math.min(part, end > 0 ? 1f : 60f) * Fx.easeOut(grow);
        for (int i = 0; i < 60; i++) {
            double a = Math.toRadians(i * 6 - 90);
            float cos = (float) Math.cos(a), sin = (float) Math.sin(a), in = rad * (i % 5 == 0 ? 0.83f : 0.88f);
            boolean lit = i < part * 60;
            line(c, cx + cos * in, cy + sin * in, cx + cos * rad, cy + sin * rad, Math.max(1.6f * dp, s * 0.015f),
                    lit ? Tools.blend(accent, Color.WHITE, i / 130f) : Tools.withAlpha(ink, 0x26));
        }
        double a = Math.toRadians(part * 360 - 90);
        spark(c, cx + (float) Math.cos(a) * rad * 0.74f, cy + (float) Math.sin(a) * rad * 0.74f, Math.max(2.2f * dp, s * 0.022f), accent);
        if (end > 0) {
            long sec = (left + 999) / 1000;
            big(c, sec >= 3600 ? sec / 3600 + ":" + two((int) (sec / 60 % 60)) + ":" + two((int) (sec % 60))
                    : sec / 60 + ":" + two((int) (sec % 60)), cx, cy - s * 0.03f, s * 0.26f, 0, s * 0.62f);
            text(c, "en cours", cx, cy + s * 0.2f, s * 0.085f, soft, 0, MEDIUM, s * 0.5f);
        } else {
            big(c, String.valueOf(min), cx, cy - s * 0.05f, s * 0.32f, 0, s * 0.6f);
            text(c, "min", cx, cy + s * 0.17f, s * 0.09f, soft, 0, MEDIUM, s * 0.5f);
            play(c, cx, cy + s * 0.28f, s * 0.05f, accent);
        }
    }

    private int minutes() {
        if (held >= 0) return Math.max(1, Math.round(held * 60));
        int m = (int) num("min");
        return m <= 0 ? 10 : m;
    }

    void play(Canvas c, float x, float y, float h, int col) {
        path.reset();
        path.moveTo(x - h * 0.7f, y - h);
        path.lineTo(x + h, y);
        path.lineTo(x - h * 0.7f, y + h);
        path.close();
        p.setStyle(Paint.Style.FILL_AND_STROKE);
        p.setStrokeJoin(Paint.Join.ROUND);
        p.setStrokeWidth(h * 0.4f);
        p.setColor(col);
        c.drawPath(path, p);
    }

    // ------------------------------------------------------------ chronomètre

    private boolean running() {
        return num("since") > 0;
    }

    private long elapsed() {
        long since = num("since");
        return num("sum") + (since > 0 ? Math.max(0, System.currentTimeMillis() - since) : 0);
    }

    private void chrono(Canvas c) {
        long ms = demo ? 83_400 : elapsed();
        boolean on = !demo && running();
        float rad = s / 2f - 6 * dp, sec = ms % 60000 / 60000f;
        ring(c, cx, cy, rad, Math.max(4 * dp, s * 0.04f), sec * Fx.easeOut(grow), accent);
        if (on) { // la traînée du tour en cours
            for (int i = 1; i < 10; i++) {
                double a = Math.toRadians(sec * 360 - 90 - i * 5);
                dot(c, cx + (float) Math.cos(a) * rad * 0.88f, cy + (float) Math.sin(a) * rad * 0.88f, (2.6f - i * 0.22f) * dp,
                        Tools.withAlpha(accent, 220 - i * 22));
            }
        }
        long m = ms / 60000;
        String t = m >= 60 ? m / 60 + ":" + two((int) (m % 60)) + ":" + two((int) (ms / 1000 % 60)) : m + ":" + two((int) (ms / 1000 % 60));
        big(c, t, cx, cy - s * 0.05f, s * 0.27f, 0, s * 0.62f);
        text(c, "," + ms / 100 % 10, cx, cy + s * 0.165f, s * 0.1f, accent, 0, BOLD, s * 0.4f);
        float y = cy + s * 0.29f;
        if (on) {
            line(c, cx - s * 0.025f, y - s * 0.035f, cx - s * 0.025f, y + s * 0.035f, s * 0.025f, soft);
            line(c, cx + s * 0.025f, y - s * 0.035f, cx + s * 0.025f, y + s * 0.035f, s * 0.025f, soft);
        } else if (ms > 0) { // remise à zéro
            r.set(cx - s * 0.05f, y - s * 0.05f, cx + s * 0.05f, y + s * 0.05f);
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(s * 0.02f);
            p.setColor(soft);
            c.drawArc(r, -50, 290, false, p);
            double a = Math.toRadians(-50); // pointe de flèche, à rebours des aiguilles
            float ux = (float) Math.cos(a), uy = (float) Math.sin(a), px = cx + ux * s * 0.05f, py = y + uy * s * 0.05f, q = s * 0.032f;
            path.reset();
            path.moveTo(px + uy * q * 1.3f, py - ux * q * 1.3f);
            path.lineTo(px + ux * q, py + uy * q);
            path.lineTo(px - ux * q, py - uy * q);
            path.close();
            p.setStyle(Paint.Style.FILL);
            c.drawPath(path, p);
        } else {
            play(c, cx, y, s * 0.045f, accent);
        }
    }

    // ------------------------------------------------------------ musique

    private final RectF[] keys = {new RectF(), new RectF(), new RectF()};

    private void music(Canvas c) {
        MiniData.Music m = MiniData.music;
        for (RectF k : keys) k.setEmpty();
        if (!demo && !m.allowed) {
            ask(c, "Musique", "Touche pour autoriser l'accès");
            return;
        }
        String title = demo ? "Mon morceau" : m.title, artist = demo ? "Artiste" : m.artist;
        boolean on = demo || m.playing, any = demo || m.from != null;
        if (!demo && m.mood != null) { // l'ambiance de la pochette emplit le verre
            c.save();
            c.clipPath(clip);
            p.setFilterBitmap(true);
            p.setColor(Color.BLACK);
            p.setAlpha(150);
            c.drawBitmap(m.mood, null, box, p);
            p.setAlpha(255);
            c.drawColor(0x66101218);
            c.restore();
        }
        boolean wide = W > H * 1.5f;
        float side = wide ? Math.min(H, W * 0.34f) : s * 0.44f, ax = wide ? L : cx - side / 2f, ay = wide ? cy - side / 2f : T;
        r.set(ax, ay, ax + side, ay + side);
        cover(c, demo ? null : m.cover, r, on);
        float x = wide ? ax + side + 14 * dp : L, room = R - x, mid = wide ? (x + R) / 2f : cx;
        float z = wide ? Math.min(H * 0.17f, 16 * dp) : Math.min(s * 0.1f, 15 * dp), y = wide ? T + z : ay + side + z * 1.15f;
        text(c, title == null ? "Rien en lecture" : title, wide ? x : cx, y, z, ink, wide ? -1 : 0, BOLD, wide && on ? room - 26 * dp : room);
        text(c, artist == null ? (any ? "" : "Touche lecture pour reprendre") : artist, wide ? x : cx, y + z * 1.15f, z * 0.82f, soft, wide ? -1 : 0, MEDIUM, room);
        if (wide && on) { // égaliseur
            for (int i = 0; i < 4; i++) {
                float h = z * (0.35f + 0.65f * Math.abs((float) Math.sin(anim * (4.1 + i * 1.3) + i * 1.7)));
                line(c, R - 16 * dp + i * 5 * dp, y + 1 * dp, R - 16 * dp + i * 5 * dp, y + 1 * dp - h, 2.6f * dp, accent);
            }
        }
        float key = wide ? Math.min(H * 0.17f, 15 * dp) : Math.min(s * 0.085f, 14 * dp), ky = B - key * 1.05f;
        float gap = Math.min(room * 0.32f, 56 * dp), by = (y + z * 1.15f + ky - key) / 2f + 2 * dp;
        long len = demo ? 200 : m.length;
        if (len > 0 && by - y > z * 1.5f) bar(c, x + 2 * dp, R - 2 * dp, by, 2.8f * dp, (demo ? 80 : m.now()) / (float) len * Fx.easeOut(grow), accent);
        dot(c, mid, ky, key * 1.5f, Tools.withAlpha(accent, 0x38));
        if (on) {
            line(c, mid - key * 0.32f, ky - key * 0.55f, mid - key * 0.32f, ky + key * 0.55f, key * 0.34f, ink);
            line(c, mid + key * 0.32f, ky - key * 0.55f, mid + key * 0.32f, ky + key * 0.55f, key * 0.34f, ink);
        } else {
            play(c, mid, ky, key * 0.6f, ink);
        }
        for (int i = -1; i < 2; i += 2) {
            c.save();
            c.translate(mid + gap * i, ky);
            c.scale(i, 1);
            play(c, -key * 0.15f, 0, key * 0.5f, ink);
            line(c, key * 0.6f, -key * 0.5f, key * 0.6f, key * 0.5f, key * 0.2f, ink);
            c.restore();
        }
        for (int i = 0; i < 3; i++) keys[i].set(mid + gap * (i - 1.5f), ky - key * 2.2f, mid + gap * (i - 0.5f), box.bottom);
    }

    private void cover(Canvas c, Bitmap b, RectF at, boolean on) {
        float rad = at.width() * 0.16f, k = on ? 1f + 0.015f * (float) Math.sin(anim * 4) : 0.96f;
        c.save();
        c.scale(k, k, at.centerX(), at.centerY());
        path.reset();
        path.addRoundRect(at, rad, rad, Path.Direction.CW);
        p.setStyle(Paint.Style.FILL);
        if (b != null) {
            android.graphics.BitmapShader bs = new android.graphics.BitmapShader(b, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP);
            Matrix mx = new Matrix();
            mx.setScale(at.width() / b.getWidth(), at.height() / b.getHeight());
            mx.postTranslate(at.left, at.top);
            bs.setLocalMatrix(mx);
            p.setColor(Color.BLACK);
            p.setShader(bs);
            c.drawPath(path, p);
            p.setShader(null);
        } else { // sans pochette : un disque qui tourne
            float cx0 = at.centerX(), cy0 = at.centerY(), q = at.width() / 2f;
            dot(c, cx0, cy0, q, 0xFF0E1016);
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(dp * 0.8f);
            p.setColor(0x26FFFFFF);
            for (int i = 0; i < 4; i++) c.drawCircle(cx0, cy0, q * (0.52f + 0.13f * i), p);
            r.set(cx0 - q * 0.78f, cy0 - q * 0.78f, cx0 + q * 0.78f, cy0 + q * 0.78f);
            p.setStrokeWidth(q * 0.26f);
            p.setStrokeCap(Paint.Cap.BUTT);
            p.setColor(0x24FFFFFF);
            for (int i = 0; i < 2; i++) c.drawArc(r, anim * 120 + 180 * i, 34, false, p);
            p.setStrokeCap(Paint.Cap.ROUND);
            dot(c, cx0, cy0, q * 0.36f, accent);
            dot(c, cx0, cy0, q * 0.07f, 0xFF0E1016);
        }
        c.restore();
    }

    // ------------------------------------------------------------ notes et tâches

    private void note(Canvas c) {
        String t = demo ? "Acheter du pain, rappeler Mamie" : data("text");
        if (t == null || t.isEmpty()) {
            ask(c, "Note", "Touche pour écrire");
            return;
        }
        // Les lignes du papier, puis le texte le plus grand possible.
        float size = Math.min(26 * dp, H * 0.4f);
        android.text.StaticLayout sl;
        tp.setTypeface(MEDIUM);
        tp.setTextAlign(Paint.Align.LEFT);
        tp.setColor(ink);
        do {
            tp.setTextSize(size);
            sl = android.text.StaticLayout.Builder.obtain(t, 0, t.length(), tp, Math.max(1, (int) (W - 10 * dp)))
                    .setMaxLines(Math.max(1, (int) (H / (size * 1.25f)))).setEllipsize(TextUtils.TruncateAt.END)
                    .setLineSpacing(size * 0.12f, 1f).build();
            boolean cut = sl.getLineCount() > 0 && sl.getEllipsisCount(sl.getLineCount() - 1) > 0;
            if (sl.getHeight() <= H && !cut) break;
            size *= 0.92f;
        } while (size > 11 * dp);
        line(c, L, T + 2 * dp, L, T + 2 * dp + (H - 4 * dp) * Fx.easeOut(grow), 3 * dp, accent);
        c.save();
        c.translate(L + 10 * dp, Math.max(T, cy - sl.getHeight() / 2f));
        sl.draw(c);
        c.restore();
    }

    private float todoRow = 1, todoTop;
    private int todoShown;
    private int tickedAt = -1;

    private void todo(Canvas c) {
        List<String> all = demo ? java.util.Arrays.asList("1Arroser les plantes", "0Appeler le garage", "0Courses", "0Lire")
                : Minis.tasks(st, key);
        int done = 0;
        for (String t : all) if (t.charAt(0) == '1') done++;
        float head = Math.min(H * 0.2f, 24 * dp), z = head * 0.66f;
        text(c, "À faire", L, T + z, z, ink, -1, BOLD, W * 0.5f);
        if (!all.isEmpty()) text(c, done + "/" + all.size(), R - head * 1.35f, T + z, z * 0.9f, accent, 1, BOLD, W * 0.3f);
        float px = R - head * 0.4f, py = T + z * 0.62f, k = head * 0.26f;
        dot(c, px, py, head * 0.48f, Tools.withAlpha(accent, 0x38));
        line(c, px - k, py, px + k, py, 2 * dp, accent);
        line(c, px, py - k, px, py + k, 2 * dp, accent);
        todoTop = T + head * 1.15f;
        int fit = Math.max(1, (int) ((B - todoTop) / (25 * dp)));
        todoRow = Math.min(32 * dp, (B - todoTop) / fit);
        if (all.isEmpty()) {
            todoShown = 0;
            text(c, "Touche + pour ajouter", cx, (todoTop + B) / 2f + z * 0.3f, z * 0.85f, soft, 0, MEDIUM, W);
            return;
        }
        bar(c, L + 2 * dp, R - 2 * dp, T + head * 1.02f, 1.8f * dp, done / (float) all.size() * Fx.easeOut(grow), accent);
        todoShown = Math.min(fit, all.size());
        boolean more = all.size() > fit;
        for (int i = 0; i < todoShown; i++) {
            float y = todoTop + todoRow * (i + 0.5f), q = Math.min(todoRow * 0.28f, 8 * dp), x = L + q + dp;
            if (more && i == todoShown - 1 && fit > 1) { // la dernière ligne dit ce qui ne tient pas
                text(c, "+ " + (all.size() - fit + 1) + " autres", x + q * 2.2f, y + 4.5f * dp, Math.min(todoRow * 0.46f, 12 * dp), soft, -1, MEDIUM, W);
                todoShown--;
                break;
            }
            boolean ok = all.get(i).charAt(0) == '1';
            float pop = tickedAt == i ? Fx.easeOut((now - tapAt) / 380f) : 1f, a = Math.max(0f, Math.min(1f, grow * 2.4f - i * 0.2f));
            if (ok) {
                dot(c, x, y, q * pop, accent);
                line(c, x - q * 0.42f, y, x - q * 0.1f, y + q * 0.34f, 1.8f * dp, 0xFF12141B);
                line(c, x - q * 0.1f, y + q * 0.34f, x + q * 0.45f, y - q * 0.34f, 1.8f * dp, 0xFF12141B);
            } else {
                p.setStyle(Paint.Style.STROKE);
                p.setStrokeWidth(1.6f * dp);
                p.setColor(soft);
                c.drawCircle(x, y, q, p);
            }
            float tx = x + q * 2.2f + (1f - a) * 14 * dp, ts = Math.min(todoRow * 0.5f, 14 * dp);
            float w = text(c, all.get(i).substring(1), tx, y + ts * 0.35f, ts, Tools.withAlpha(ink, (int) ((ok ? 0x70 : 0xFF) * a)), -1, MEDIUM, R - tx);
            if (ok) line(c, tx, y, tx + w * pop, y, 1.4f * dp, Tools.withAlpha(accent, 0xB0));
        }
    }

    // ------------------------------------------------------------ boussole

    private float heading = 32;
    private boolean sensing, noCompass;

    private final SensorEventListener compassEar = new SensorEventListener() {
        private final float[] m = new float[9], o = new float[3];

        @Override
        public void onSensorChanged(SensorEvent e) {
            if (Sheet.typing) return;
            float[] v = e.values.length > 4 ? java.util.Arrays.copyOf(e.values, 4) : e.values;
            SensorManager.getRotationMatrixFromVector(m, v);
            SensorManager.getOrientation(m, o);
            float to = (float) Math.toDegrees(o[0]);
            float d = ((to - heading) % 360 + 540) % 360 - 180;
            if (Math.abs(d) < 0.6f) return;
            heading += d * 0.35f; // l'aiguille flotte
            heading = (heading % 360 + 360) % 360;
            invalidate();
        }

        @Override
        public void onAccuracyChanged(Sensor s, int a) {
        }
    };

    private void sense(boolean on) {
        if (on == sensing || demo) return;
        SensorManager sm = getContext().getSystemService(SensorManager.class);
        if (sm == null) return;
        if (on) {
            Sensor q = sm.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR);
            noCompass = q == null;
            if (q == null) return;
            sm.registerListener(compassEar, q, SensorManager.SENSOR_DELAY_UI);
        } else {
            sm.unregisterListener(compassEar);
        }
        sensing = on;
    }

    private void compass(Canvas c) {
        if (noCompass) {
            ask(c, "Boussole", "Pas de capteur sur ce téléphone");
            return;
        }
        float rad = s / 2f - 2 * dp, turn = -heading - (1f - Fx.easeOut(grow)) * 120;
        String[] names = {"N", "E", "S", "O"};
        for (int i = 0; i < 72; i++) {
            double a = Math.toRadians(i * 5 + turn - 90);
            float cos = (float) Math.cos(a), sin = (float) Math.sin(a);
            boolean main = i % 18 == 0, mid = i % 6 == 0;
            if (main) {
                text(c, names[i / 18], cx + cos * rad * 0.88f, cy + sin * rad * 0.88f + s * 0.04f, s * 0.115f, i == 0 ? 0xFFFF6B6B : ink, 0, BOLD, s);
                continue;
            }
            line(c, cx + cos * rad * (mid ? 0.85f : 0.9f), cy + sin * rad * (mid ? 0.85f : 0.9f), cx + cos * rad * 0.97f, cy + sin * rad * 0.97f,
                    (mid ? 1.8f : 1f) * dp, Tools.withAlpha(ink, mid ? 0x80 : 0x34));
        }
        // L'aiguille : rouge vers le nord.
        c.save();
        c.rotate(turn, cx, cy);
        for (int i = 0; i < 2; i++) {
            path.reset();
            path.moveTo(cx, cy - (i == 0 ? 1 : -1) * rad * 0.7f);
            path.lineTo(cx + rad * 0.13f, cy);
            path.lineTo(cx - rad * 0.13f, cy);
            path.close();
            p.setStyle(Paint.Style.FILL);
            p.setColor(i == 0 ? 0xFFFF6B6B : Tools.withAlpha(ink, 0x50));
            c.drawPath(path, p);
        }
        c.restore();
        dot(c, cx, cy, rad * 0.34f, 0xF014161E);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(1.4f * dp);
        p.setColor(accent);
        c.drawCircle(cx, cy, rad * 0.34f, p);
        String[] eight = {"N", "NE", "E", "SE", "S", "SO", "O", "NO"};
        text(c, Math.round(heading) % 360 + "°", cx, cy + s * 0.012f, s * 0.1f, Color.WHITE, 0, BOLD, rad * 0.6f);
        text(c, eight[Math.round(heading / 45f) % 8], cx, cy + s * 0.095f, s * 0.07f, accent, 0, BOLD, rad * 0.5f);
        // Le repère fixe, en haut : la direction du téléphone.
        path.reset();
        path.moveTo(cx, box.top + 9 * dp);
        path.lineTo(cx - 5 * dp, box.top + 3 * dp);
        path.lineTo(cx + 5 * dp, box.top + 3 * dp);
        path.close();
        p.setStyle(Paint.Style.FILL);
        p.setColor(accent);
        c.drawPath(path, p);
    }

    // ------------------------------------------------------------ interrupteurs

    private static final int[] SWITCHES = {Actions.TORCH, Actions.NIGHT_LIGHT, Actions.DND, Actions.ROTATION,
            Actions.WIFI_PANEL, Actions.BLUETOOTH, Actions.AUTO_BRIGHTNESS, Actions.AIRPLANE};
    private static final String[] SWITCH_NAMES = {"Lampe", "Veilleuse", "Silence", "Rotation", "Internet", "Bluetooth", "Auto", "Avion"};
    private int swCols = 2, swRows = 2;

    /** Allumé, éteint, ou inconnu (simple raccourci). */
    private int switchState(int action) {
        if (demo) return action == Actions.TORCH || action == Actions.ROTATION ? 1 : 0;
        try {
            switch (action) {
                case Actions.TORCH:
                    return Torch.isOn() ? 1 : 0;
                case Actions.DND: {
                    NotificationManager nm = getContext().getSystemService(NotificationManager.class);
                    return nm != null && nm.getCurrentInterruptionFilter() > NotificationManager.INTERRUPTION_FILTER_ALL ? 1 : 0;
                }
                case Actions.ROTATION:
                    return Settings.System.getInt(getContext().getContentResolver(), Settings.System.ACCELEROMETER_ROTATION, 0);
                case Actions.AUTO_BRIGHTNESS:
                    return Settings.System.getInt(getContext().getContentResolver(), Settings.System.SCREEN_BRIGHTNESS_MODE, 0);
                case Actions.AIRPLANE:
                    return Settings.Global.getInt(getContext().getContentResolver(), Settings.Global.AIRPLANE_MODE_ON, 0);
                default:
                    return 0;
            }
        } catch (RuntimeException e) {
            return 0;
        }
    }

    private void toggles(Canvas c) {
        swCols = W > H * 1.4f ? 4 : 2;
        swRows = Math.max(1, Math.min(8 / swCols, Math.round(H / (W / swCols))));
        float cw = W / swCols, ch = H / swRows, rad = Math.min(cw, ch) * 0.42f;
        boolean names = ch > rad * 2 + 13 * dp;
        for (int i = 0; i < swCols * swRows; i++) {
            float x = L + cw * (i % swCols + 0.5f), y = T + ch * (i / swCols + 0.5f) - (names ? 7 * dp : 0);
            boolean on = switchState(SWITCHES[i]) == 1;
            float in = Fx.easeOut(Math.max(0f, Math.min(1f, grow * 1.8f - i * 0.1f))), q = rad * in;
            if (on) dot(c, x, y, q * (1.13f + 0.03f * (float) Math.sin(anim * 3 + i)), Tools.withAlpha(accent, 0x38));
            dot(c, x, y, q, on ? accent : Tools.withAlpha(ink, 0x1C));
            glyph(c, SWITCHES[i], x, y, q * 0.5f, on ? 0xFF12141B : ink);
            if (names) text(c, SWITCH_NAMES[i], x, y + rad + 13 * dp, 10.5f * dp, soft, 0, MEDIUM, cw);
        }
    }

    private void glyph(Canvas c, int action, float x, float y, float h, int col) {
        float w = h * 0.2f;
        switch (action) {
            case Actions.TORCH:
                path.reset();
                path.moveTo(x - h * 0.55f, y - h * 0.9f);
                path.lineTo(x + h * 0.55f, y - h * 0.9f);
                path.lineTo(x + h * 0.55f, y - h * 0.55f);
                path.lineTo(x + h * 0.28f, y - h * 0.1f);
                path.lineTo(x + h * 0.28f, y + h);
                path.lineTo(x - h * 0.28f, y + h);
                path.lineTo(x - h * 0.28f, y - h * 0.1f);
                path.lineTo(x - h * 0.55f, y - h * 0.55f);
                path.close();
                p.setStyle(Paint.Style.STROKE);
                p.setStrokeJoin(Paint.Join.ROUND);
                p.setStrokeWidth(w);
                p.setColor(col);
                c.drawPath(path, p);
                line(c, x, y + h * 0.2f, x, y + h * 0.42f, w, col);
                break;
            case Actions.NIGHT_LIGHT:
                crescent(c, x, y, h * 0.85f, col);
                break;
            case Actions.DND:
                p.setStyle(Paint.Style.STROKE);
                p.setStrokeWidth(w);
                p.setColor(col);
                c.drawCircle(x, y, h * 0.85f, p);
                line(c, x - h * 0.4f, y, x + h * 0.4f, y, w, col);
                break;
            case Actions.ROTATION:
                r.set(x - h * 0.8f, y - h * 0.8f, x + h * 0.8f, y + h * 0.8f);
                p.setStyle(Paint.Style.STROKE);
                p.setStrokeWidth(w);
                p.setColor(col);
                c.drawArc(r, 200, 130, false, p);
                c.drawArc(r, 20, 130, false, p);
                for (int i = 0; i < 2; i++) {
                    double a = Math.toRadians(330 + 180 * i);
                    float ex = x + (float) Math.cos(a) * h * 0.8f, ey = y + (float) Math.sin(a) * h * 0.8f, k = i == 0 ? 1 : -1;
                    line(c, ex, ey, ex - k * h * 0.42f, ey + k * h * 0.02f, w, col);
                    line(c, ex, ey, ex + k * h * 0.08f, ey - k * h * 0.42f, w, col);
                }
                break;
            case Actions.WIFI_PANEL:
                p.setStyle(Paint.Style.STROKE);
                p.setStrokeWidth(w);
                p.setColor(col);
                for (int i = 1; i < 4; i++) {
                    float q = h * 0.5f * i;
                    r.set(x - q, y + h * 0.7f - q, x + q, y + h * 0.7f + q);
                    c.drawArc(r, -132, 84, false, p);
                }
                dot(c, x, y + h * 0.7f, w * 0.75f, col);
                break;
            case Actions.BLUETOOTH:
                path.reset();
                path.moveTo(x - h * 0.5f, y - h * 0.48f);
                path.lineTo(x + h * 0.48f, y + h * 0.45f);
                path.lineTo(x, y + h * 0.95f);
                path.lineTo(x, y - h * 0.95f);
                path.lineTo(x + h * 0.48f, y - h * 0.45f);
                path.lineTo(x - h * 0.5f, y + h * 0.48f);
                p.setStyle(Paint.Style.STROKE);
                p.setStrokeJoin(Paint.Join.ROUND);
                p.setStrokeWidth(w);
                p.setColor(col);
                c.drawPath(path, p);
                break;
            case Actions.AUTO_BRIGHTNESS:
                sunIcon(c, x, y, h, col);
                break;
            default: { // avion
                path.reset();
                path.moveTo(x, y - h);
                path.lineTo(x + h * 0.16f, y - h * 0.7f);
                path.lineTo(x + h * 0.16f, y - h * 0.2f);
                path.lineTo(x + h, y + h * 0.35f);
                path.lineTo(x + h, y + h * 0.55f);
                path.lineTo(x + h * 0.16f, y + h * 0.3f);
                path.lineTo(x + h * 0.13f, y + h * 0.72f);
                path.lineTo(x + h * 0.38f, y + h * 0.95f);
                path.lineTo(x - h * 0.38f, y + h * 0.95f);
                path.lineTo(x - h * 0.13f, y + h * 0.72f);
                path.lineTo(x - h * 0.16f, y + h * 0.3f);
                path.lineTo(x - h, y + h * 0.55f);
                path.lineTo(x - h, y + h * 0.35f);
                path.lineTo(x - h * 0.16f, y - h * 0.2f);
                path.lineTo(x - h * 0.16f, y - h * 0.7f);
                path.close();
                p.setStyle(Paint.Style.FILL);
                p.setColor(col);
                c.drawPath(path, p);
            }
        }
    }

    // ------------------------------------------------------------ toucher

    private boolean isDial() {
        return type.equals("light") || type.equals("volume") || (type.equals("timer") && num("end") == 0);
    }

    private float grabAngle, grabbed;
    private boolean radial;
    private int notch;

    /** Le doigt glisse depuis (x, y) : une molette le garde, sinon le geste reste à l'accueil. */
    boolean grab(float x, float y) {
        if (!isDial()) return false;
        if (type.equals("light") && !Brightness.allowed(getContext())) return false;
        grabbed = type.equals("timer") ? minutes() / 60f : dialValue(type.equals("light"));
        held = grabbed;
        radial = Math.hypot(x - cx, y - cy) > s * 0.2f; // près du centre l'angle n'a pas de sens : on glisse
        grabAngle = radial ? (float) Math.toDegrees(Math.atan2(y - cy, x - cx)) : x - y;
        lightMax = type.equals("light") ? Brightness.max(getContext()) : 0;
        notch = -1;
        wokeAt = Math.min(wokeAt, now - GROW * 2);
        return true;
    }

    void drag(float x, float y) {
        float d, at = radial ? (float) Math.toDegrees(Math.atan2(y - cy, x - cx)) : x - y;
        if (radial) {
            d = ((at - grabAngle) % 360 + 540) % 360 - 180;
            d /= type.equals("timer") ? 360f : 270f; // la pointe suit le doigt
        } else {
            d = (at - grabAngle) / (s * 1.4f);
        }
        grabAngle = at;
        boolean timer = type.equals("timer");
        grabbed = Math.max(timer ? 1 / 60f : 0f, Math.min(timer ? 3f : 1f, grabbed + d)); // minuteur : jusqu'à 3 h
        held = grabbed;
        int step;
        if (timer) {
            step = Math.round(held * 60);
        } else if (type.equals("light")) {
            Brightness.set(getContext(), held, lightMax);
            step = Math.round(held * 40);
        } else {
            AudioManager am = getContext().getSystemService(AudioManager.class);
            int max = am == null ? 1 : Math.max(1, am.getStreamMaxVolume(AudioManager.STREAM_MUSIC));
            step = Math.round(held * max);
            if (am != null && step != notch) {
                try {
                    am.setStreamVolume(AudioManager.STREAM_MUSIC, step, 0);
                } catch (RuntimeException ignored) {
                }
            }
        }
        if (step != notch) {
            if (notch >= 0) Haptics.play(this, HapticFeedbackConstants.CLOCK_TICK);
            notch = step;
        }
        invalidate();
    }

    void drop() {
        if (type.equals("timer") && held >= 0) put("min", minutes());
        held = -1f;
        wokeAt = Math.max(wokeAt, SystemClock.uptimeMillis() - (long) (GROW * 2));
        invalidate();
    }

    /** Toucher simple, dans le repère du widget. */
    void tap(Activity a, float x, float y) {
        tapAt = now = SystemClock.uptimeMillis();
        tapX = x;
        tapY = y;
        wokeAt = Math.max(wokeAt, tapAt - (long) (GROW * 2)); // reste éveillé, sans rejouer l'arrivée
        tickedAt = -1;
        Haptics.play(this, HapticFeedbackConstants.VIRTUAL_KEY);
        switch (type) {
            case "clock":
            case "digital":
            case "world":
                Minis.open(a, new Intent(android.provider.AlarmClock.ACTION_SHOW_ALARMS));
                break;
            case "date":
                calendar(a);
                break;
            case "month": {
                float head = Math.min(H * 0.15f, 26 * dp);
                if (y < T + head * 1.4f && (x < L + W * 0.3f || x > R - W * 0.3f)) {
                    int d = x < cx ? -1 : 1;
                    monthOff += d;
                    monthSlide = d;
                    monthAt = tapAt;
                } else if (y < T + head * 1.4f && monthOff != 0) { // le titre ramène au mois en cours
                    monthSlide = monthOff > 0 ? -1 : 1;
                    monthOff = 0;
                    monthAt = tapAt;
                } else {
                    calendar(a);
                }
                break;
            }
            case "battery":
                Minis.open(a, new Intent(Intent.ACTION_POWER_USAGE_SUMMARY));
                break;
            case "memory":
                Minis.open(a, new Intent(Settings.ACTION_INTERNAL_STORAGE_SETTINGS));
                break;
            case "weather":
                if (MiniData.city(st) == null) Minis.askCity(a);
                else MiniData.refreshWeather(a, true);
                break;
            case "sun":
                if (MiniData.city(st) == null) Minis.askCity(a);
                else wokeAt = tapAt;
                break;
            case "light":
                if (!Brightness.allowed(a)) {
                    Minis.open(a, new Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS, android.net.Uri.parse("package:" + a.getPackageName())));
                }
                break;
            case "volume":
                Actions.run(a, Actions.VOLUME, null);
                break;
            case "timer":
                timerTap(a);
                break;
            case "chrono":
                if (running()) {
                    put("sum", elapsed());
                    put("since", 0);
                } else if (elapsed() > 0 && y > cy + s * 0.17f) {
                    put("sum", 0);
                } else {
                    put("since", System.currentTimeMillis());
                }
                break;
            case "note":
            case "count":
                Minis.edit(a, key);
                break;
            case "todo": {
                int row = (int) Math.floor((y - todoTop) / todoRow);
                if (y < todoTop || todoShown == 0) {
                    if (x > cx || todoShown == 0) Minis.addTask(a, key);
                    else Minis.showTasks(a, key);
                } else if (row < todoShown) {
                    Minis.flipTask(st, key, row);
                    tickedAt = row;
                } else {
                    Minis.showTasks(a, key);
                }
                break;
            }
            case "music":
                musicTap(a, x, y);
                break;
            case "toggles": {
                int col = (int) Math.max(0, Math.min(swCols - 1, (x - L) / (W / swCols)));
                int row = (int) Math.max(0, Math.min(swRows - 1, (y - T) / (H / swRows)));
                int action = SWITCHES[row * swCols + col];
                if (action == Actions.TORCH) Torch.toggle(a);
                else Actions.run(a, action, null);
                break;
            }
            default:
                press(a, x, y);
        }
        invalidate();
    }

    void calendar(Activity a) {
        Minis.open(a, new Intent(Intent.ACTION_VIEW, android.net.Uri.parse("content://com.android.calendar/time/" + System.currentTimeMillis())));
    }

    private void timerTap(Activity a) {
        if (num("end") > 0) {
            put("end", 0);
            // La sonnerie appartient à l'appli Horloge : on y va pour l'arrêter aussi.
            Minis.open(a, new Intent(android.provider.AlarmClock.ACTION_SHOW_TIMERS));
            return;
        }
        int min = minutes();
        Intent i = new Intent(android.provider.AlarmClock.ACTION_SET_TIMER)
                .putExtra(android.provider.AlarmClock.EXTRA_LENGTH, min * 60)
                .putExtra(android.provider.AlarmClock.EXTRA_MESSAGE, "Minuteur")
                .putExtra(android.provider.AlarmClock.EXTRA_SKIP_UI, true);
        if (!Minis.open(a, i)) return;
        put("total", min * 60_000L);
        put("end", System.currentTimeMillis() + min * 60_000L);
    }

    private void musicTap(Activity a, float x, float y) {
        MiniData.Music m = MiniData.music;
        if (!m.allowed) {
            MiniData.listenMusic(a);
            if (!m.allowed) Minis.open(a, new Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS));
            return;
        }
        for (int i = 0; i < 3; i++) {
            if (!keys[i].contains(x, y)) continue;
            Actions.run(a, i == 0 ? Actions.PREV_TRACK : i == 1 ? Actions.PLAY_PAUSE : Actions.NEXT_TRACK, null);
            return;
        }
        if (m.from == null) return;
        Intent i = a.getPackageManager().getLaunchIntentForPackage(m.from.getPackageName());
        if (i != null) Minis.open(a, i);
    }
}

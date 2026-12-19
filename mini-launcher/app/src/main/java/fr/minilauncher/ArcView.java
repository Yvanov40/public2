package fr.minilauncher;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.drawable.Drawable;
import android.os.SystemClock;
import android.text.TextPaint;
import android.text.TextUtils;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Arc du pouce : dans le coin bas de l'écran, sous le pouce. Appuyer ouvre deux arcs : à
 * l'intérieur les applis les plus utilisées (glisser, lâcher) ; à l'extérieur une molette avec
 * toutes les applis, qu'on fait tourner du pouce — celle qui passe sous le repère est choisie,
 * lâcher l'ouvre.
 */
final class ArcView extends View {

    private final float dp;
    private final Store store;
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint line = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final TextPaint text = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final TextPaint big = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final Rect safe = new Rect();
    private final RectF oval = new RectF();

    private final List<AppRepository.AppEntry> all = new ArrayList<>();
    private final List<AppRepository.AppEntry> favs = new ArrayList<>();
    private boolean open, tracking, dialing;
    private long openedAt, closedAt, tickAt;
    private float offset, dialStartOffset, lastAngle, turned;
    private int favHover = -1, lastMarker = -1;
    private float fx, fy;
    private Runnable onOpen, onClose;

    private static final float MARK = 225f; // repère : le milieu de l'arc (en degrés, repère « droitier »)

    ArcView(Context c) {
        super(c);
        dp = getResources().getDisplayMetrics().density;
        store = Store.get(c);
        text.setTextAlign(Paint.Align.CENTER);
        text.setColor(Color.WHITE);
        text.setTextSize(13 * getResources().getDisplayMetrics().scaledDensity);
        text.setTypeface(android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL));
        big.setTextAlign(Paint.Align.CENTER);
        big.setTypeface(android.graphics.Typeface.create("sans-serif-light", android.graphics.Typeface.NORMAL));
        line.setStyle(Paint.Style.STROKE);
    }

    void setSafe(Rect s) {
        safe.set(s);
    }

    void setFocus(Runnable open, Runnable close) {
        onOpen = open;
        onClose = close;
    }

    boolean enabled() {
        return store.flag("arcOn", true);
    }

    boolean busy() {
        return open || tracking;
    }

    void recede(boolean away) {
        if (open) return;
        float f = store.speedFactor();
        animate().alpha(away ? 0f : 1f).setDuration((long) ((away ? 140 : 260) * Math.max(0.01f, f))).start();
    }

    // ------------------------------------------------------------ géométrie

    private boolean left() {
        return store.num("arcSide", 0) == 1; // 0 droite, 1 gauche
    }

    private float ox() {
        return left() ? 6 * dp : getWidth() - 6 * dp;
    }

    private float oy() {
        return getHeight() - Math.max(safe.bottom, 8 * dp) - 6 * dp;
    }

    private float r1() {
        return 112 * dp;
    }

    private float r2() {
        return 196 * dp;
    }

    /** Pas angulaire entre deux applis de la molette (degrés). */
    private float step() {
        return (float) Math.toDegrees(60 * dp / r2());
    }

    /** Point à l'angle a (degrés, repère droitier : 180 = gauche, 270 = haut) et au rayon r. */
    private float px(float a, float r) {
        float x = (float) Math.cos(Math.toRadians(a)) * r;
        return left() ? ox() - x : ox() + x;
    }

    private float py(float a, float r) {
        return oy() + (float) Math.sin(Math.toRadians(a)) * r;
    }

    /** Angle du doigt vu depuis le coin, dans le repère droitier. */
    private float angleOf(float x, float y) {
        float dx = left() ? ox() - x : x - ox();
        float a = (float) Math.toDegrees(Math.atan2(y - oy(), dx));
        if (a < 0) a += 360f;
        return a;
    }

    boolean hit(float x, float y) {
        return enabled() && getWidth() > 0 && getAlpha() > 0.5f && Math.hypot(x - ox(), y - oy()) < 62 * dp;
    }

    // ------------------------------------------------------------ données

    private void load() {
        all.clear();
        all.addAll(AppRepository.get(getContext()).cached());
        favs.clear();
        Map<String, AppRepository.AppEntry> byKey = new HashMap<>();
        for (AppRepository.AppEntry e : all) byKey.put(Store.key(e.component), e);
        for (Map.Entry<String, Integer> u : store.usage()) {
            AppRepository.AppEntry e = byKey.get(u.getKey());
            if (e != null && favs.size() < 6) favs.add(e);
        }
        if (favs.isEmpty()) for (int i = 0; i < Math.min(6, all.size()); i++) favs.add(all.get(i));
        // La molette reprend là où on l'avait laissée.
        offset = Math.max(0, Math.min(Math.max(0, all.size() - 1), store.num("arcOffset", 0)));
        lastMarker = marker();
    }

    private int marker() {
        if (all.isEmpty()) return -1;
        int n = all.size();
        return ((Math.round(offset) % n) + n) % n;
    }

    // ------------------------------------------------------------ toucher

    boolean handleTouch(MotionEvent e) {
        float x = e.getX(), y = e.getY();
        fx = x;
        fy = y;
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                load();
                if (all.isEmpty()) return true;
                open = true;
                tracking = true;
                dialing = false;
                turned = 0f;
                favHover = -1;
                openedAt = SystemClock.uptimeMillis();
                haptic(HapticFeedbackConstants.VIRTUAL_KEY);
                if (onOpen != null) onOpen.run();
                invalidate();
                return true;
            case MotionEvent.ACTION_MOVE: {
                if (!tracking) return true;
                float r = (float) Math.hypot(x - ox(), y - oy());
                float a = angleOf(x, y);
                if (r > (r1() + r2()) / 2f) {
                    // Molette : le pouce la fait tourner, l'appli sous le repère est choisie.
                    if (!dialing) {
                        dialing = true;
                        lastAngle = a;
                        favHover = -1;
                    }
                    float da = a - lastAngle;
                    if (da > 180) da -= 360;
                    if (da < -180) da += 360;
                    offset -= da / step();
                    turned += Math.abs(da);
                    lastAngle = a;
                    int m = marker();
                    if (m != lastMarker) {
                        lastMarker = m;
                        tickAt = SystemClock.uptimeMillis();
                        haptic(HapticFeedbackConstants.CLOCK_TICK);
                    }
                } else {
                    dialing = false;
                    int h = -1;
                    float best = 34 * dp;
                    for (int i = 0; i < favs.size(); i++) {
                        float fa = favAngle(i);
                        float d = (float) Math.hypot(x - px(fa, r1()), y - py(fa, r1()));
                        if (d < best) {
                            best = d;
                            h = i;
                        }
                    }
                    if (h != favHover) {
                        favHover = h;
                        tickAt = SystemClock.uptimeMillis();
                        if (h >= 0) haptic(HapticFeedbackConstants.CLOCK_TICK);
                    }
                }
                invalidate();
                return true;
            }
            case MotionEvent.ACTION_UP: {
                tracking = false;
                store.setNum("arcOffset", Math.round(offset));
                if (favHover >= 0 && !dialing) {
                    launch(favs.get(favHover), px(favAngle(favHover), r1()), py(favAngle(favHover), r1()));
                } else if (dialing && turned > step() * 0.5f && marker() >= 0) {
                    launch(all.get(marker()), px(MARK, r2()), py(MARK, r2()));
                } else if (dialing && marker() >= 0
                        && Math.hypot(x - px(MARK, r2()), y - py(MARK, r2())) < 40 * dp) {
                    launch(all.get(marker()), px(MARK, r2()), py(MARK, r2())); // lâché sur l'appli du repère
                } else {
                    close();
                }
                return true;
            }
            case MotionEvent.ACTION_CANCEL:
                tracking = false;
                close();
                return true;
        }
        return true;
    }

    private float favAngle(int i) {
        int n = Math.max(1, favs.size());
        return 188f + (264f - 188f) * (n == 1 ? 0.5f : i / (float) (n - 1));
    }

    private void launch(AppRepository.AppEntry app, float x, float y) {
        int[] loc = new int[2];
        getLocationOnScreen(loc);
        int h = (int) (26 * dp);
        Rect b = new Rect((int) x - h + loc[0], (int) y - h + loc[1], (int) x + h + loc[0], (int) y + h + loc[1]);
        if (android.os.Build.VERSION.SDK_INT >= 30) haptic(HapticFeedbackConstants.CONFIRM);
        Launcher.launch(getContext(), app, b, this);
        close();
    }

    private void close() {
        if (!open) return;
        open = false;
        closedAt = SystemClock.uptimeMillis();
        if (onClose != null) onClose.run();
        invalidate();
    }

    private void haptic(int type) {
        if (store.haptic()) performHapticFeedback(type);
    }

    // ------------------------------------------------------------ dessin

    @Override
    protected void onDraw(Canvas c) {
        if (!enabled()) return;
        long now = SystemClock.uptimeMillis();
        float f = store.speedFactor();
        float t = open ? (f == 0f ? 1f : Math.min(1f, (now - openedAt) / (300f * f)))
                : (f == 0f ? 0f : Math.max(0f, 1f - (now - closedAt) / (200f * f)));
        if (t <= 0f) {
            drawHint(c);
            return;
        }
        float e = open ? (float) (1 - Math.pow(1 - t, 3)) : t * t;
        float spring = open && t < 1f ? e + 0.08f * (float) Math.sin(t * Math.PI) : e;
        int accent = store.accent();
        c.drawColor(Color.argb((int) (255 * store.dimPercent() / 100f * e), 0, 0, 0));

        // Les deux bandes, qui se déploient depuis le coin.
        float b1 = r1() * spring, b2 = r2() * spring;
        line.setStrokeCap(Paint.Cap.ROUND);
        line.setColor(0xFF000000 | store.folderBg());
        line.setAlpha((int) (255 * store.folderBgAlpha() / 100f * e));
        line.setStrokeWidth(64 * dp);
        drawBand(c, b1, 184f, 268f);
        line.setStrokeWidth(76 * dp);
        drawBand(c, b2, 182f, 268f);
        line.setStrokeCap(Paint.Cap.BUTT);
        line.setColor(Color.WHITE);
        line.setStrokeWidth(Math.max(1f, 0.8f * dp));
        line.setAlpha((int) (40 * e));
        drawBand(c, b2 + 38 * dp, 182f, 268f);

        // Repère de la molette : un point d'accent juste à l'extérieur, au milieu de l'arc.
        fill.setColor(accent);
        fill.setAlpha((int) (230 * e));
        c.drawCircle(px(MARK, b2 + 46 * dp), py(MARK, b2 + 46 * dp), 5 * dp, fill);

        // La molette : toutes les applis, celle du repère plus grande.
        int n = all.size();
        float st = step();
        int center = Math.round(offset);
        for (int k = -6; k <= 6 && n > 0; k++) {
            int idx = ((center + k) % n + n) % n;
            float a = MARK + ((center + k) - offset) * st;
            float dist = Math.abs(a - MARK);
            if (a < 176f || a > 274f) continue;
            float fade = Math.max(0f, 1f - Math.max(0f, dist - 32f) / 18f);
            float near = Math.max(0f, 1f - dist / st);
            float pop = idx == lastMarker ? popAt(now) : 0f;
            float half = (19 + 9 * near) * dp * (1f + 0.15f * pop) * e;
            float x = px(a, b2), y = py(a, b2);
            if (near > 0.5f) {
                fill.setColor(accent);
                fill.setAlpha((int) (110 * near * e));
                c.drawCircle(x, y, half + 6 * dp, fill);
            }
            drawIcon(c, all.get(idx).icon, x, y, half, (int) (255 * fade * e));
        }
        // La lettre en cours, en grand, dans le coin intérieur.
        int m = marker();
        if (m >= 0 && dialing) {
            big.setColor(accent);
            big.setAlpha((int) (200 * e));
            big.setTextSize(44 * dp);
            float lx = px(MARK, r1() * 0.42f), ly = py(MARK, r1() * 0.42f) + 15 * dp;
            c.drawText(all.get(m).letter, lx, ly, big);
        }

        // L'arc intérieur : les applis les plus utilisées.
        for (int i = 0; i < favs.size(); i++) {
            float a = favAngle(i);
            float k = Math.max(0f, Math.min(1f, e * 1.4f - 0.4f * i / Math.max(1, favs.size())));
            float x = px(a, b1), y = py(a, b1);
            boolean h = i == favHover;
            float half = 22 * dp * (h ? 1.25f : 1f) * (0.6f + 0.4f * k);
            if (h) {
                fill.setColor(accent);
                fill.setAlpha(120);
                c.drawCircle(x, y, half + 6 * dp, fill);
            }
            drawIcon(c, favs.get(i).icon, x, y, half, (int) (255 * k));
        }

        // Le nom de l'appli choisie, au-dessus des arcs.
        AppRepository.AppEntry sel = favHover >= 0 ? favs.get(favHover) : dialing && m >= 0 ? all.get(m) : null;
        if (sel != null && open) {
            CharSequence nm = TextUtils.ellipsize(sel.label, text, 220 * dp, TextUtils.TruncateAt.END);
            float tw = text.measureText(nm, 0, nm.length());
            float cx = left() ? ox() + r2() * 0.62f : ox() - r2() * 0.62f;
            float cy = oy() - r2() - 64 * dp;
            fill.setColor(0xF21B1D26);
            oval.set(cx - tw / 2 - 14 * dp, cy - 20 * dp, cx + tw / 2 + 14 * dp, cy + 9 * dp);
            c.drawRoundRect(oval, 15 * dp, 15 * dp, fill);
            c.drawText(nm, 0, nm.length(), cx, cy, text);
        }
        if (t < 1f || !open || now - tickAt < 200) postInvalidateOnAnimation();
    }

    private float popAt(long now) {
        float t = (now - tickAt) / 180f;
        return t >= 1f ? 0f : (float) Math.sin(t * Math.PI);
    }

    private void drawBand(Canvas c, float r, float from, float to) {
        float x = ox(), y = oy();
        oval.set(x - r, y - r, x + r, y + r);
        if (left()) c.drawArc(oval, 180f - to, to - from, false, line); // miroir : a → 180 − a
        else c.drawArc(oval, from, to - from, false, line);
    }

    private static void drawIcon(Canvas c, Drawable d, float x, float y, float half, int alpha) {
        if (d == null || half <= 0) return;
        d.setBounds((int) (x - half), (int) (y - half), (int) (x + half), (int) (y + half));
        d.setAlpha(alpha);
        d.draw(c);
        d.setAlpha(255);
    }

    /** Au repos : un quart de disque discret dans le coin, avec un petit arc d'accent. */
    private void drawHint(Canvas c) {
        float x = ox(), y = oy(), r = 30 * dp;
        fill.setShader(new RadialGradient(x, y, r * 1.6f, new int[]{0xCC2C303C, 0x00161820}, null,
                Shader.TileMode.CLAMP));
        c.drawCircle(x, y, r * 1.6f, fill);
        fill.setShader(null);
        line.setColor(store.accent());
        line.setAlpha(190);
        line.setStrokeWidth(2.2f * dp);
        line.setStrokeCap(Paint.Cap.ROUND);
        drawBand(c, r, 192f, 258f);
        line.setAlpha(110);
        drawBand(c, r * 0.62f, 200f, 250f);
        line.setStrokeCap(Paint.Cap.BUTT);
    }
}

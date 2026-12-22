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
    private final Fx.Trail trail = new Fx.Trail();
    private final Fx.Shine shine = new Fx.Shine();
    private AppRepository.AppEntry launched; // pendant la fermeture : elle grossit, les autres s'envolent
    private float launchX, launchY;
    private long nameAt;
    private String lastName;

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

    /** Arc ouvert (il reste ouvert entre deux gestes sur la molette). */
    boolean isOpen() {
        return open;
    }

    private float vel;          // vitesse de la molette (crans par milliseconde) pour l'élan
    private long lastMoveT, downT;
    private float downX, downY;
    private boolean coasting, firstTouch;

    boolean handleTouch(MotionEvent e) {
        float x = e.getX(), y = e.getY();
        fx = x;
        fy = y;
        long now = e.getEventTime();
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN: {
                downX = x;
                downY = y;
                downT = now;
                lastMoveT = now;
                vel = 0f;
                coasting = false;
                snapping = false;
                firstTouch = !open;
                if (!open) {
                    load();
                    if (all.isEmpty()) return true;
                    open = true;
                    launched = null;
                    openedAt = SystemClock.uptimeMillis();
                    favHover = -1;
                    haptic(HapticFeedbackConstants.VIRTUAL_KEY);
                    if (onOpen != null) onOpen.run();
                } else {
                    // Arc déjà ouvert : toucher loin des arcs le referme.
                    float r = (float) Math.hypot(x - ox(), y - oy());
                    if (r > r2() + 64 * dp) {
                        tracking = false;
                        close();
                        return true;
                    }
                }
                tracking = true;
                dialing = false;
                turned = 0f;
                invalidate();
                return true;
            }
            case MotionEvent.ACTION_MOVE: {
                if (!tracking) return true;
                trail.add(x, y);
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
                    float d = -da / step();
                    offset += d;
                    float dt = Math.max(1, now - lastMoveT);
                    vel = vel * 0.4f + (d / dt) * 0.6f; // vitesse lissée, pour l'élan au lâcher
                    lastMoveT = now;
                    turned += Math.abs(da);
                    lastAngle = a;
                    tick();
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
                boolean tap = Math.hypot(x - downX, y - downY) < 12 * dp && now - downT < 350;
                if (favHover >= 0 && !dialing) {
                    launch(favs.get(favHover), px(favAngle(favHover), r1()), py(favAngle(favHover), r1()));
                    return true;
                }
                if (tap) {
                    // Toucher une appli de la molette (ou un favori) l'ouvre.
                    int d = dialAt(x, y);
                    if (d != Integer.MIN_VALUE && !all.isEmpty()) {
                        int n = all.size();
                        int idx = ((d % n) + n) % n;
                        float a = MARK + (d - offset) * step();
                        launch(all.get(idx), px(a, r2()), py(a, r2()));
                        return true;
                    }
                    int f = favAt(x, y);
                    if (f >= 0) {
                        launch(favs.get(f), px(favAngle(f), r1()), py(favAngle(f), r1()));
                        return true;
                    }
                    // Toucher le coin referme (sauf le toucher qui vient d'ouvrir l'arc).
                    if (!firstTouch && Math.hypot(x - ox(), y - oy()) < r1() * 0.6f) close();
                    return true;
                }
                // Lâché après avoir tourné la molette : elle continue sur sa lancée, puis se cale.
                // Rien ne s'ouvre : on peut reprendre la molette autant de fois qu'il faut.
                if (dialing) {
                    coasting = Math.abs(vel) > 0.004f && store.speedFactor() != 0f;
                    if (!coasting) snapTo(Math.round(offset));
                    lastMoveT = SystemClock.uptimeMillis();
                }
                dialing = false;
                store.setNum("arcOffset", Math.round(offset));
                invalidate();
                return true;
            }
            case MotionEvent.ACTION_CANCEL:
                tracking = false;
                close();
                return true;
        }
        return true;
    }

    private boolean snapping;
    private float snapFrom, snapTo;
    private long snapAt;

    private void snapTo(float target) {
        snapFrom = offset;
        snapTo = target;
        snapAt = SystemClock.uptimeMillis();
        snapping = true;
    }

    private void tick() {
        int m = marker();
        if (m != lastMarker) {
            lastMarker = m;
            tickAt = SystemClock.uptimeMillis();
            haptic(HapticFeedbackConstants.CLOCK_TICK);
        }
    }

    /** Position (non bornée) de l'appli de la molette sous le doigt, ou Integer.MIN_VALUE. */
    private int dialAt(float x, float y) {
        int center = Math.round(offset);
        float best = 34 * dp;
        int hit = Integer.MIN_VALUE;
        for (int k = -6; k <= 6; k++) {
            float a = MARK + ((center + k) - offset) * step();
            if (a < 176f || a > 274f) continue;
            float d = (float) Math.hypot(x - px(a, r2()), y - py(a, r2()));
            if (d < best) {
                best = d;
                hit = center + k;
            }
        }
        return hit;
    }

    private int favAt(float x, float y) {
        for (int i = 0; i < favs.size(); i++) {
            float fa = favAngle(i);
            if (Math.hypot(x - px(fa, r1()), y - py(fa, r1())) < 34 * dp) return i;
        }
        return -1;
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
        launched = app;
        launchX = x;
        launchY = y;
        close();
    }

    void dismiss() {
        if (open) launched = null;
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
        Haptics.play(this, type);
    }

    // ------------------------------------------------------------ dessin

    @Override
    protected void onDraw(Canvas c) {
        if (!enabled()) return;
        long now = SystemClock.uptimeMillis();
        float f = store.speedFactor();
        float t = open ? (f == 0f ? 1f : Math.min(1f, (now - openedAt) / (Fx.OPEN_MS * f)))
                : (f == 0f ? 0f : Math.max(0f, 1f - (now - closedAt) / (Fx.CLOSE_MS * f)));
        if (t <= 0f) {
            drawHint(c);
            if (trail.draw(c, dp, store.accent(), f != 0f)) postInvalidateOnAnimation();
            return;
        }
        float e = open ? Fx.easeOut(t) : t * t;
        // Appli lancée : les arcs restent en place et s'effacent, au lieu de rentrer dans le coin.
        boolean burst = !open && launched != null;
        float out = burst ? 1f - e : 0f, grow = burst ? 1f : e;
        float spring = open && t < 1f ? e + 0.08f * (float) Math.sin(t * Math.PI) : grow;
        // Élan de la molette, puis calage sur l'appli la plus proche.
        if (open && !tracking && coasting) {
            float dt = Math.max(1, now - lastMoveT);
            lastMoveT = now;
            offset += vel * dt;
            vel *= (float) Math.pow(0.992, dt);
            tick();
            if (Math.abs(vel) < 0.003f) {
                coasting = false;
                snapTo(Math.round(offset));
            }
            postInvalidateOnAnimation();
        } else if (open && !tracking && snapping) {
            float st = Math.min(1f, (now - snapAt) / 220f);
            offset = snapFrom + (snapTo - snapFrom) * (1f - (1f - st) * (1f - st));
            if (st >= 1f) {
                snapping = false;
                store.setNum("arcOffset", Math.round(offset));
            }
            tick();
            postInvalidateOnAnimation();
        }
        int accent = store.accent();
        c.drawColor(Color.argb((int) (255 * store.dimPercent() / 100f * e), 0, 0, 0));

        if (open && t < 1f) {
            Fx.wave(c, dp, ox(), oy(), (float) Math.hypot(getWidth(), getHeight()) * 0.5f * e, t, accent, openedAt);
        }
        shine.begin(c, store, getWidth(), getHeight(), openedAt, e);

        // Les deux bandes, qui se déploient depuis le coin.
        float b1 = r1() * spring, b2 = r2() * spring;
        line.setStrokeCap(Paint.Cap.ROUND);
        line.setColor(0xFF000000 | store.folderBg());
        line.setAlpha((int) (255 * store.folderBgAlpha() / 100f * e));
        line.setStrokeWidth(64 * dp);
        drawBand(c, b1, 184f, 268f);
        line.setStrokeWidth(76 * dp);
        drawBand(c, b2, 182f, 268f);
        if (PanelFx.enabled(store) && b1 > 1f) {
            if (glass == null) glass = new Glass(dp);
            if (glassFor != openedAt) {
                glassFor = openedAt;
                glassFav = -1;
                glass.reset(accent);
            }
            if (open) {
                AppRepository.AppEntry aim = favHover >= 0 && favHover < favs.size() ? favs.get(favHover)
                        : lastMarker >= 0 && lastMarker < all.size() ? all.get(lastMarker) : null;
                glass.tint(Glass.tone(aim, accent));
                if (favHover != glassFav && favHover >= 0) glass.ripple(fx, fy);
                glassFav = favHover;
            }
            glassShape.reset();
            line.setStrokeWidth(64 * dp);
            addBand(b1, 184f, 268f);
            line.setStrokeWidth(76 * dp);
            addBand(b2, 182f, 268f);
            float reach = b2 + 38 * dp;
            glass.back(c, glassShape, left() ? ox() : ox() - reach, oy() - reach, reach, reach, 0.8f * e, f);
            glass.rim(c, glassShape, ox(), oy(), 0.8f * e);
            postInvalidateOnAnimation();
        }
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
            float half = (19 + 9 * near) * dp * (1f + 0.15f * pop) * grow;
            float x = px(a, b2), y = py(a, b2);
            if (near > 0.5f && !burst) {
                boolean on = idx == lastMarker;
                Fx.hover(c, dp, x, y, half, accent, near * e, on ? Fx.ping(tickAt) : 1f, 10 * dp, open && f != 0f && on);
                if (open && f != 0f) postInvalidateOnAnimation();
            }
            if (burst) {
                boolean it = isLaunched(all.get(idx), x, y);
                x = Fx.fly(x, launchX, it ? 0f : out);
                y = Fx.fly(y, launchY, it ? 0f : out);
                half *= it ? Fx.chosen(out) : Fx.others(out);
            }
            drawIcon(c, all.get(idx).icon, x, y, half, (int) (255 * fade * e));
        }
        // La lettre en cours, en grand, dans le coin intérieur.
        int m = marker();
        if (m >= 0 && (dialing || !tracking)) {
            big.setColor(accent);
            big.setAlpha((int) (200 * e));
            big.setTextSize(44 * dp);
            float lx = px(MARK, r1() * 0.42f), ly = py(MARK, r1() * 0.42f) + 15 * dp;
            c.drawText(all.get(m).letter, lx, ly, big);
        }

        // L'arc intérieur : les applis les plus utilisées.
        for (int i = 0; i < favs.size(); i++) {
            float a = favAngle(i);
            float k = burst ? 1f : Math.max(0f, Math.min(1f, e * 1.4f - 0.4f * i / Math.max(1, favs.size())));
            float x = px(a, b1), y = py(a, b1);
            boolean h = i == favHover;
            float half = 22 * dp * (h ? 1.25f : 1f) * (0.6f + 0.4f * k);
            if (h && !burst) {
                Fx.hover(c, dp, x, y, half, accent, e, Fx.ping(tickAt), 10 * dp, f != 0f);
                if (f != 0f) postInvalidateOnAnimation();
            }
            if (burst) {
                boolean it = isLaunched(favs.get(i), x, y);
                x = Fx.fly(x, launchX, it ? 0f : out);
                y = Fx.fly(y, launchY, it ? 0f : out);
                half *= it ? Fx.chosen(out) : Fx.others(out);
            }
            drawIcon(c, favs.get(i).icon, x, y, half, (int) (255 * k * (burst ? e : 1f)));
        }
        if (shine.end(c, open ? 1f : 0f)) postInvalidateOnAnimation();

        // Le nom de l'appli choisie, au-dessus des arcs.
        AppRepository.AppEntry sel = favHover >= 0 ? favs.get(favHover) : m >= 0 && !(tracking && !dialing) ? all.get(m) : null;
        if (sel != null && open) {
            CharSequence nm = TextUtils.ellipsize(sel.label, text, 220 * dp, TextUtils.TruncateAt.END);
            float cx = left() ? ox() + r2() * 0.62f : ox() - r2() * 0.62f;
            float cy = oy() - r2() - 64 * dp;
            if (!sel.label.equals(lastName)) {
                lastName = sel.label;
                nameAt = now;
            }
            Fx.tag(c, dp, nm, cx, cy, Fx.pop(nameAt, f != 0f), text);
            if (now - nameAt < 260) postInvalidateOnAnimation();
        }
        if (trail.draw(c, dp, accent, f != 0f)) postInvalidateOnAnimation();
        if (t < 1f || !open || now - tickAt < 200) postInvalidateOnAnimation();
    }

    /** Cette icône est-elle celle qu'on vient de lancer (l'appli peut figurer sur les deux arcs) ? */
    private boolean isLaunched(AppRepository.AppEntry a, float x, float y) {
        return a == launched && Math.hypot(x - launchX, y - launchY) < 20 * dp;
    }

    private float popAt(long now) {
        float t = (now - tickAt) / 180f;
        return t >= 1f ? 0f : (float) Math.sin(t * Math.PI);
    }

    private Glass glass;
    private long glassFor = -1;
    private int glassFav = -1;
    private final android.graphics.Path glassShape = new android.graphics.Path(), glassLine = new android.graphics.Path(),
            glassBand = new android.graphics.Path();

    /** Ajoute le contour d'une bande à la forme de verre (épaisseur : celle de {@code line}). */
    private void addBand(float r, float from, float to) {
        oval.set(ox() - r, oy() - r, ox() + r, oy() + r);
        glassLine.reset();
        glassLine.addArc(oval, left() ? 180f - to : from, to - from);
        glassBand.reset();
        line.getFillPath(glassLine, glassBand);
        glassShape.addPath(glassBand);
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
    /** L'arc passe dans l'autre coin du bas. */
    void switchSide() {
        store.setNum("arcSide", left() ? 0 : 1);
        if (store.haptic()) performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
        invalidate();
    }

    private void drawHint(Canvas c) {
        if (HomeView.arranging) {
            float lx = left() ? ox() + 80 * dp : ox() - 80 * dp;
            HomeView.moduleLabel(c, dp, "Arc du pouce · toucher : changer de coin", lx, oy() - 70 * dp, store.accent());
        }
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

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
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * Bulle sphère : une bulle posée sur l'accueil. Appuyer dessus ouvre une sphère de lettres ;
 * le doigt la fait tourner, la lettre de face montre ses applis, on glisse jusqu'à l'appli et
 * on lâche. Maintenir la bulle sans bouger : on la déplace.
 */
final class SphereView extends View {

    private static final class Letter {
        String label;
        float x, y, z;          // position sur la sphère (rayon 1)
        float sx, sy, sz;       // après rotation
        final List<AppRepository.AppEntry> apps = new ArrayList<>();
    }

    private static final class Cell {
        float x, y;
        AppRepository.AppEntry app;
        float glow;
    }

    private final float dp;
    private final Store store;
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint line = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final TextPaint text = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final TextPaint label = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final Rect tb = new Rect();
    private final RectF oval = new RectF();
    private final Rect safe = new Rect();

    private final List<Letter> letters = new ArrayList<>();
    private final List<Cell> cells = new ArrayList<>();
    private boolean open, sticky, tracking, movingBubble, moved;
    private long openedAt, closedAt, snapAt;
    private float yaw, pitch, velYaw, velPitch, snapYaw, snapPitch, snapFromYaw, snapFromPitch;
    private boolean snapping;
    private float cx, cy, radius;
    private float lastX, lastY, downX, downY;
    private long lastT;
    private int front = -1, hover = -1;
    private boolean panelBelow = true;

    private final Runnable holdBubble = () -> {
        // Bulle maintenue sans bouger : on la déplace au lieu d'ouvrir la sphère.
        if (!open || moved) return;
        open = false;
        movingBubble = true;
        haptic(HapticFeedbackConstants.LONG_PRESS);
        invalidate();
    };

    SphereView(Context c) {
        super(c);
        dp = getResources().getDisplayMetrics().density;
        store = Store.get(c);
        text.setTextAlign(Paint.Align.CENTER);
        text.setTypeface(android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL));
        label.setTextAlign(Paint.Align.CENTER);
        label.setColor(Color.WHITE);
        label.setTextSize(11 * getResources().getDisplayMetrics().scaledDensity);
        label.setShadowLayer(3 * dp, 0, dp, 0xCC000000);
        line.setStyle(Paint.Style.STROKE);
    }

    void setSafe(Rect r) {
        safe.set(r);
    }

    boolean enabled() {
        return store.flag("sphereOn", true);
    }

    boolean isOpen() {
        return open || movingBubble;
    }

    // ------------------------------------------------------------ bulle

    private float bubbleR() {
        return 27 * dp;
    }

    private float bubbleX() {
        float m = bubbleR() + 8 * dp;
        float f = store.num("sphereBx", 820) / 1000f;
        return Math.max(m, Math.min(getWidth() - m, f * getWidth()));
    }

    private float bubbleY() {
        float m = bubbleR() + 8 * dp;
        float f = store.num("sphereBy", 780) / 1000f;
        return Math.max(safe.top + m, Math.min(getHeight() - safe.bottom - m, f * getHeight()));
    }

    boolean hitBubble(float x, float y) {
        return enabled() && getWidth() > 0 && Math.hypot(x - bubbleX(), y - bubbleY()) < bubbleR() + 10 * dp;
    }

    // ------------------------------------------------------------ sphère

    private void build() {
        letters.clear();
        Map<String, Letter> by = new TreeMap<>((a, b) -> {
            if (a.equals(b)) return 0;
            if (a.equals("#")) return 1;
            if (b.equals("#")) return -1;
            return a.compareTo(b);
        });
        for (AppRepository.AppEntry e : AppRepository.get(getContext()).cached()) {
            Letter l = by.get(e.letter);
            if (l == null) {
                l = new Letter();
                l.label = e.letter;
                by.put(e.letter, l);
            }
            l.apps.add(e);
        }
        letters.addAll(by.values());
        // Les applis les plus utilisées en premier dans chaque lettre.
        Map<String, Integer> usage = new java.util.HashMap<>();
        for (Map.Entry<String, Integer> u : store.usage()) usage.put(u.getKey(), u.getValue());
        for (Letter l : letters) {
            l.apps.sort((a, b) -> Integer.compare(usage.getOrDefault(Store.key(b.component), 0),
                    usage.getOrDefault(Store.key(a.component), 0)));
        }
        // Répartition régulière sur la sphère (spirale de Fibonacci), A en haut.
        int n = letters.size();
        double golden = Math.PI * (3 - Math.sqrt(5));
        for (int i = 0; i < n; i++) {
            double y = 1 - (i + 0.5) * 2.0 / n;
            double r = Math.sqrt(1 - y * y);
            double th = golden * i;
            Letter l = letters.get(i);
            l.x = (float) (Math.cos(th) * r);
            l.y = (float) -y;
            l.z = (float) (Math.sin(th) * r);
        }
    }

    private void openSphere() {
        build();
        if (letters.isEmpty()) return;
        open = true;
        sticky = false;
        snapping = false;
        velYaw = velPitch = 0;
        openedAt = SystemClock.uptimeMillis();
        radius = Math.min(getWidth(), getHeight()) * 0.3f;
        cx = getWidth() / 2f;
        cy = safe.top + (getHeight() - safe.top - safe.bottom) * 0.38f;
        // La dernière lettre regardée revient de face.
        int last = Math.max(0, Math.min(letters.size() - 1, store.num("sphereLast", 0)));
        aim(letters.get(last), false);
        project();
        pickFront(false);
        invalidate();
    }

    private void close() {
        if (!open) return;
        open = false;
        closedAt = SystemClock.uptimeMillis();
        removeCallbacks(holdBubble);
        invalidate();
    }

    /** Rotation qui amène la lettre de face (voir le calcul dans le commentaire du dessin). */
    private void aim(Letter l, boolean animate) {
        float ty = (float) Math.atan2(-l.x, l.z);
        float rxz = (float) Math.hypot(l.x, l.z);
        float tp = (float) Math.atan2(l.y, rxz);
        if (!animate) {
            yaw = ty;
            pitch = tp;
            return;
        }
        // Le plus court chemin pour le lacet.
        while (ty - yaw > Math.PI) ty -= (float) (2 * Math.PI);
        while (ty - yaw < -Math.PI) ty += (float) (2 * Math.PI);
        snapFromYaw = yaw;
        snapFromPitch = pitch;
        snapYaw = ty;
        snapPitch = tp;
        snapAt = SystemClock.uptimeMillis();
        snapping = true;
    }

    /** Rotation : lacet (autour de l'axe vertical) puis tangage (autour de l'axe horizontal). */
    private void project() {
        float cyw = (float) Math.cos(yaw), syw = (float) Math.sin(yaw);
        float cp = (float) Math.cos(pitch), sp = (float) Math.sin(pitch);
        for (Letter l : letters) {
            float x1 = l.x * cyw + l.z * syw, z1 = -l.x * syw + l.z * cyw, y1 = l.y;
            l.sx = x1;
            l.sy = y1 * cp - z1 * sp;
            l.sz = y1 * sp + z1 * cp;
        }
    }

    private void pickFront(boolean feedback) {
        int best = -1;
        float bz = -2;
        for (int i = 0; i < letters.size(); i++) {
            if (letters.get(i).sz > bz) {
                bz = letters.get(i).sz;
                best = i;
            }
        }
        if (best != front) {
            front = best;
            hover = -1;
            layoutApps();
            if (feedback) haptic(HapticFeedbackConstants.CLOCK_TICK);
        }
    }

    /** Applis de la lettre de face : une grille sous la sphère (ou au-dessus s'il manque de place). */
    private void layoutApps() {
        cells.clear();
        if (front < 0) return;
        List<AppRepository.AppEntry> apps = letters.get(front).apps;
        int cols = Math.min(4, Math.max(1, apps.size()));
        float cw = Math.min(82 * dp, (getWidth() - 32 * dp) / cols), ch = 84 * dp;
        float below = getHeight() - safe.bottom - (cy + radius + 24 * dp);
        float above = cy - radius - 24 * dp - safe.top;
        int rowsFit = (int) (Math.max(below, above) / ch);
        int rows = Math.max(1, Math.min(rowsFit, (apps.size() + cols - 1) / cols));
        panelBelow = below >= above;
        int count = Math.min(apps.size(), rows * cols);
        float x0 = cx - cols * cw / 2f + cw / 2f;
        for (int i = 0; i < count; i++) {
            int r = i / cols, c = i % cols;
            Cell cell = new Cell();
            cell.x = x0 + c * cw;
            cell.y = panelBelow ? cy + radius + 24 * dp + ch / 2f + r * ch - 8 * dp
                    : cy - radius - 24 * dp - ch / 2f - r * ch;
            cell.app = apps.get(i);
            cells.add(cell);
        }
    }

    private int cellAt(float x, float y) {
        for (int i = 0; i < cells.size(); i++) {
            Cell c = cells.get(i);
            if (Math.abs(x - c.x) < 38 * dp && Math.abs(y - c.y) < 40 * dp) return i;
        }
        return -1;
    }

    private void haptic(int type) {
        if (store.haptic()) performHapticFeedback(type);
    }

    private void launch(Cell c) {
        int[] loc = new int[2];
        getLocationOnScreen(loc);
        int half = (int) (24 * dp);
        Rect b = new Rect((int) c.x - half + loc[0], (int) c.y - half + loc[1],
                (int) c.x + half + loc[0], (int) c.y + half + loc[1]);
        store.setNum("sphereLast", front);
        Launcher.launch(getContext(), c.app, b, this);
        close();
    }

    // ------------------------------------------------------------ toucher

    boolean handleTouch(MotionEvent e) {
        float x = e.getX(), y = e.getY();
        long now = SystemClock.uptimeMillis();
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                downX = lastX = x;
                downY = lastY = y;
                lastT = now;
                moved = false;
                tracking = true;
                if (!open) {
                    openSphere();
                    haptic(HapticFeedbackConstants.VIRTUAL_KEY);
                    postDelayed(holdBubble, 550);
                    return true;
                }
                snapping = false;
                velYaw = velPitch = 0;
                hover = cellAt(x, y);
                // Toucher en dehors de la sphère et des applis : on ferme.
                if (hover < 0 && Math.hypot(x - cx, y - cy) > radius * 1.25f) {
                    tracking = false;
                    close();
                }
                return true;

            case MotionEvent.ACTION_MOVE: {
                if (!tracking) return true;
                if (!moved && Math.hypot(x - downX, y - downY) > 10 * dp) {
                    moved = true;
                    removeCallbacks(holdBubble);
                }
                if (movingBubble) {
                    store.setNum("sphereBx", (int) (x / getWidth() * 1000));
                    store.setNum("sphereBy", (int) (y / getHeight() * 1000));
                    invalidate();
                    return true;
                }
                int h = cellAt(x, y);
                if (h != hover) {
                    hover = h;
                    if (h >= 0) haptic(HapticFeedbackConstants.CLOCK_TICK);
                }
                boolean inPanel = panelBelow ? y > cy + radius + 12 * dp : y < cy - radius - 12 * dp;
                if (h < 0 && !inPanel) {
                    // Le doigt fait tourner la sphère, comme une boule sous la main.
                    float dt = Math.max(1, now - lastT);
                    float dyaw = (x - lastX) / radius, dpitch = -(y - lastY) / radius;
                    yaw += dyaw;
                    pitch += dpitch;
                    velYaw = dyaw / dt;
                    velPitch = dpitch / dt;
                    project();
                    pickFront(true);
                }
                lastX = x;
                lastY = y;
                lastT = now;
                invalidate();
                return true;
            }

            case MotionEvent.ACTION_UP:
                removeCallbacks(holdBubble);
                if (!tracking) return true;
                tracking = false;
                if (movingBubble) {
                    movingBubble = false;
                    invalidate();
                    return true;
                }
                int hit = cellAt(x, y);
                if (hit >= 0) {
                    launch(cells.get(hit));
                    return true;
                }
                // Lâché sur la sphère : elle reste ouverte, finit de tourner puis se cale.
                sticky = true;
                if (Math.abs(velYaw) + Math.abs(velPitch) < 0.0004f && front >= 0) aim(letters.get(front), true);
                invalidate();
                return true;

            case MotionEvent.ACTION_CANCEL:
                removeCallbacks(holdBubble);
                tracking = false;
                movingBubble = false;
                close();
                return true;
        }
        return true;
    }

    // ------------------------------------------------------------ dessin

    @Override
    protected void onDraw(Canvas c) {
        if (!enabled()) return;
        long now = SystemClock.uptimeMillis();
        float f = store.speedFactor();
        boolean animating = false;

        float openT = open ? (f == 0f ? 1f : Math.min(1f, (now - openedAt) / (240f * f)))
                : (f == 0f ? 0f : Math.max(0f, 1f - (now - closedAt) / (180f * f)));
        if (!open && openT <= 0f) {
            drawBubble(c, 1f);
            return;
        }
        animating |= openT > 0f && openT < 1f;
        float ease = 1f - (1f - openT) * (1f - openT);

        // Inertie après un lancer, puis calage de la lettre de face.
        if (open && sticky && !tracking) {
            if (snapping) {
                float t = Math.min(1f, (now - snapAt) / 260f);
                float e = 1f - (1f - t) * (1f - t);
                yaw = snapFromYaw + (snapYaw - snapFromYaw) * e;
                pitch = snapFromPitch + (snapPitch - snapFromPitch) * e;
                if (t >= 1f) snapping = false;
                animating = true;
                project();
            } else if (Math.abs(velYaw) + Math.abs(velPitch) > 0.0004f) {
                yaw += velYaw * 16;
                pitch += velPitch * 16;
                velYaw *= 0.92f;
                velPitch *= 0.92f;
                project();
                pickFront(true);
                if (Math.abs(velYaw) + Math.abs(velPitch) <= 0.0004f && front >= 0) aim(letters.get(front), true);
                animating = true;
            }
        }

        // Fond assombri, la sphère sort de la bulle.
        c.drawColor(Color.argb((int) (255 * store.dimPercent() / 100f * ease), 0, 0, 0));
        float bx = bubbleX(), by = bubbleY();
        float scx = bx + (cx - bx) * ease, scy = by + (cy - by) * ease, r = radius * (0.2f + 0.8f * ease);
        int accent = store.accent();

        // La sphère : verre sombre, reflet en haut à gauche, liseré clair.
        fill.setShader(new RadialGradient(scx - r * 0.35f, scy - r * 0.4f, r * 1.5f,
                new int[]{0xCC2A2E3A, 0xCC15171E, 0xE60C0D12}, new float[]{0f, 0.6f, 1f}, Shader.TileMode.CLAMP));
        fill.setAlpha((int) (255 * ease));
        c.drawCircle(scx, scy, r, fill);
        fill.setShader(null);
        line.setStrokeWidth(Math.max(1f, dp));
        line.setColor(Color.WHITE);
        line.setAlpha((int) (50 * ease));
        c.drawCircle(scx, scy, r, line);
        // Quelques méridiens qui tournent avec la sphère.
        line.setAlpha((int) (18 * ease));
        for (int m = 0; m < 3; m++) {
            float a = yaw + m * (float) Math.PI / 3;
            float wdt = Math.abs((float) Math.sin(a)) * r;
            oval.set(scx - wdt, scy - r, scx + wdt, scy + r);
            c.drawOval(oval, line);
        }
        oval.set(scx - r, scy - r * Math.abs((float) Math.sin(pitch + 0.0001f)), scx + r,
                scy + r * Math.abs((float) Math.sin(pitch + 0.0001f)));
        c.drawOval(oval, line);

        // Lettres, de l'arrière vers l'avant.
        List<Letter> order = new ArrayList<>(letters);
        order.sort((a, b) -> Float.compare(a.sz, b.sz));
        for (Letter l : order) {
            float depth = (l.sz + 1f) / 2f; // 0 derrière, 1 devant
            float px = scx + l.sx * r * 0.86f, py = scy + l.sy * r * 0.86f;
            boolean isFront = letters.indexOf(l) == front;
            float size = (12 + 14 * depth) * dp * (isFront ? 1.35f : 1f) * (0.5f + 0.5f * ease);
            if (isFront) {
                fill.setColor(accent);
                fill.setAlpha((int) (60 * ease));
                c.drawCircle(px, py, size * 0.95f, fill);
                fill.setAlpha((int) (255 * ease));
                c.drawCircle(px, py, size * 0.68f, fill);
            }
            text.setTextSize(size * 0.8f);
            text.setColor(isFront ? 0xFF111320 : Color.WHITE);
            text.setAlpha((int) ((isFront ? 255 : 40 + 200 * depth * depth) * ease));
            text.getTextBounds(l.label, 0, l.label.length(), tb);
            c.drawText(l.label, px, py + tb.height() / 2f - tb.bottom, text);
        }

        // Les applis de la lettre de face.
        if (ease > 0.6f) {
            float half = 23 * dp;
            for (int i = 0; i < cells.size(); i++) {
                Cell cell = cells.get(i);
                float target = i == hover ? 1f : 0f;
                if (Math.abs(target - cell.glow) > 0.01f) {
                    cell.glow += (target - cell.glow) * 0.3f;
                    animating = true;
                } else cell.glow = target;
                float hh = half * (1f + 0.16f * cell.glow);
                if (cell.glow > 0.01f) {
                    fill.setColor(accent);
                    fill.setAlpha((int) (110 * cell.glow));
                    c.drawCircle(cell.x, cell.y - 8 * dp, hh + 7 * dp, fill);
                }
                Drawable icon = cell.app.icon;
                if (icon != null) {
                    icon.setBounds((int) (cell.x - hh), (int) (cell.y - 8 * dp - hh),
                            (int) (cell.x + hh), (int) (cell.y - 8 * dp + hh));
                    icon.draw(c);
                }
                Badges.draw(getContext(), c, cell.x, cell.y - 8 * dp, hh, Badges.count(getContext(), cell.app));
                CharSequence nm = TextUtils.ellipsize(cell.app.label, label, 72 * dp, TextUtils.TruncateAt.END);
                c.drawText(nm, 0, nm.length(), cell.x, cell.y + 30 * dp, label);
            }
        }
        if (animating) postInvalidateOnAnimation();
    }

    /** La bulle sur l'accueil : verre sombre, petit globe dessiné, liseré d'accent. */
    private void drawBubble(Canvas c, float a) {
        float x = bubbleX(), y = bubbleY(), r = bubbleR() * (movingBubble ? 1.15f : 1f);
        int accent = store.accent();
        fill.setColor(0x33000000);
        c.drawCircle(x, y + 2 * dp, r + 2 * dp, fill);
        fill.setShader(new RadialGradient(x - r * 0.3f, y - r * 0.35f, r * 1.4f,
                new int[]{0xE62C303C, 0xE6161820}, null, Shader.TileMode.CLAMP));
        c.drawCircle(x, y, r, fill);
        fill.setShader(null);
        line.setStrokeWidth(1.4f * dp);
        line.setColor(accent);
        line.setAlpha(170);
        c.drawCircle(x, y, r, line);
        // Petit globe : un cercle, un méridien, un parallèle.
        line.setColor(Color.WHITE);
        line.setAlpha(200);
        float g = r * 0.5f;
        c.drawCircle(x, y, g, line);
        oval.set(x - g * 0.45f, y - g, x + g * 0.45f, y + g);
        c.drawOval(oval, line);
        c.drawLine(x - g, y, x + g, y, line);
        text.setTextSize(9 * dp);
        text.setColor(accent);
        text.setAlpha(230);
        c.drawText("A", x - g * 0.9f, y - g * 0.75f, text);
        c.drawText("Z", x + g * 0.95f, y + g * 1.15f, text);
    }
}

package fr.minilauncher;

import android.graphics.Camera;
import android.graphics.Canvas;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.os.SystemClock;
import android.view.View;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.WeakHashMap;
import java.util.function.Consumer;

/**
 * Les effets de l'accueil appliqués aux modules (bulles, mosaïque, barre de recherche), pour
 * qu'ils vivent comme les icônes : reflet qui suit l'inclinaison, éclat au retour, anneau de
 * lumière au toucher, relief 3D, rebond en gelée à la secousse, neige qui se pose dessus.
 */
final class ModuleFx {

    /** Un module dit où il est dessiné au repos (repère de l'accueil) et l'arrondi de sa forme. */
    interface Module {
        /** Forme au repos, ou false s'il n'est pas affiché ou en cours d'utilisation. */
        boolean shape(RectF out);

        /** Rayon des coins (la moitié de la hauteur pour une pilule ou un disque). */
        float corner(RectF shape);
    }

    private static final class State {
        float snow;          // épaisseur de la neige posée
        long shakeAt = -1;   // début du rebond
        float shakeSeed;
        final List<float[]> chunks = new ArrayList<>(); // x, y, vx, vy, rayon
        long chunksAt;
    }

    private static final List<WeakReference<View>> views = new ArrayList<>();
    private static final WeakHashMap<View, State> states = new WeakHashMap<>();
    private static final Camera camera = new Camera();
    private static final Matrix matrix = new Matrix();
    private static final Paint glint = new Paint();
    private static final Paint snow = new Paint(Paint.ANTI_ALIAS_FLAG);
    private static final Path clip = new Path();
    private static final RectF r = new RectF();
    private static final Random rnd = new Random();
    private static float tiltX, tiltY;
    private static long sweepAt = -1, flashAt = -1;
    private static float flashX, flashY;

    private ModuleFx() {
    }

    static void register(View v) {
        views.add(new WeakReference<>(v));
    }

    private static State state(View v) {
        State s = states.get(v);
        if (s == null) {
            s = new State();
            states.put(v, s);
        }
        return s;
    }

    private static void invalidateAll() {
        for (WeakReference<View> w : views) {
            View v = w.get();
            if (v != null) v.invalidate();
        }
    }

    private static boolean calm(View v) {
        Store st = Store.get(v.getContext());
        return !HomeView.arranging && st.speedFactor() != 0f && v.getAlpha() > 0.05f;
    }

    // ------------------------------------------------------------ événements

    static void tilt(float x, float y) {
        if (Math.abs(x - tiltX) < 0.004f && Math.abs(y - tiltY) < 0.004f) return;
        tiltX = x;
        tiltY = y;
        invalidateAll();
    }

    static void sweep() {
        sweepAt = SystemClock.uptimeMillis();
        invalidateAll();
    }

    static void flash(float x, float y) {
        flashX = x;
        flashY = y;
        flashAt = SystemClock.uptimeMillis();
        invalidateAll();
    }

    /** Secousse : chaque module rebondit à sa façon, et sa neige tombe. */
    static void shake() {
        long now = SystemClock.uptimeMillis();
        for (WeakReference<View> w : views) {
            View v = w.get();
            if (v == null) continue;
            State s = state(v);
            s.shakeAt = now + rnd.nextInt(120);
            s.shakeSeed = rnd.nextFloat() * 2 - 1;
            drop(v);
            v.invalidate();
        }
    }

    /** La neige du module tombe en morceaux (toucher, secousse). */
    static void drop(View v) {
        State s = state(v);
        if (s.snow < 1f || !(v instanceof Module) || !((Module) v).shape(r)) {
            s.snow = 0;
            return;
        }
        float dp = v.getResources().getDisplayMetrics().density;
        int n = (int) (5 + s.snow / dp * 2);
        for (int i = 0; i < n; i++) {
            s.chunks.add(new float[]{r.centerX() + (rnd.nextFloat() * 2 - 1) * r.width() * 0.35f,
                    r.top - rnd.nextFloat() * s.snow, (rnd.nextFloat() * 2 - 1) * 60 * dp,
                    -rnd.nextFloat() * 120 * dp, (1.2f + rnd.nextFloat() * 2.2f) * dp});
        }
        s.chunksAt = SystemClock.uptimeMillis();
        s.snow = 0;
        v.invalidate();
    }

    static void melt() {
        for (WeakReference<View> w : views) {
            View v = w.get();
            if (v != null && state(v).snow > 0) {
                state(v).snow = 0;
                v.invalidate();
            }
        }
    }

    /** Un flocon passe de y0 à y1 en x : se pose-t-il sur le haut d'un module ? */
    static boolean land(float x, float y0, float y1) {
        for (WeakReference<View> w : views) {
            View v = w.get();
            if (!(v instanceof Module) || v.getAlpha() < 0.5f || !((Module) v).shape(r)) continue;
            if (Math.abs(x - r.centerX()) > r.width() * 0.38f) continue;
            State s = state(v);
            float surface = r.top - s.snow;
            if (y0 <= surface && y1 >= surface) {
                float dp = v.getResources().getDisplayMetrics().density;
                s.snow = Math.min(8 * dp, s.snow + 0.05f * dp);
                v.invalidate();
                return true;
            }
        }
        return false;
    }

    // ------------------------------------------------------------ dessin

    /** Lumière qui doit être dessinée maintenant (reflet, éclat, anneau) ? */
    static boolean lit(View v) {
        if (Store.get(v.getContext()).num("glint", 1) == 0) return false;
        long now = SystemClock.uptimeMillis();
        return Math.hypot(tiltX, tiltY) * 2.2f > 0.02f || (sweepAt >= 0 && now - sweepAt < 1300)
                || (flashAt >= 0 && now - flashAt < 650);
    }

    /**
     * Dessine la lumière commune (reflet d'inclinaison, éclat du retour, anneau du toucher), dans
     * le repère de l'accueil. atop : dans un calque, seulement sur ce qui est déjà dessiné.
     * Renvoie true s'il faut redessiner à la prochaine image.
     */
    static boolean drawLight(View v, Canvas c, boolean atop) {
        int mode = Store.get(v.getContext()).num("glint", 1);
        if (mode == 0) return false;
        float dp = v.getResources().getDisplayMetrics().density;
        long now = SystemClock.uptimeMillis();
        View parent = v.getParent() instanceof View ? (View) v.getParent() : v;
        int w = parent.getWidth(), h = parent.getHeight();
        boolean anim = false;
        float shown = Math.min(1f, (float) Math.hypot(tiltX, tiltY) * 2.2f);
        float sw = sweepAt < 0 ? 2f : (now - sweepAt - 180) / 1100f;
        float fl = flashAt < 0 ? 2f : (now - flashAt) / 650f;
        if (shown > 0.02f) HomeGrid.glint(c, glint, w, h, mode, 0.5f + tiltX * 0.75f + tiltY * 0.55f, shown * 0.7f, atop);
        if (sw >= 0f && sw < 1f) {
            HomeGrid.glint(c, glint, w, h, mode, -0.35f + 1.7f * (1f - (1f - sw) * (1f - sw)), 0.75f, atop);
            anim = true;
        } else if (sw < 0f) {
            anim = true;
        }
        if (fl < 1f) {
            float rad = 40 * dp + fl * 260 * dp;
            int a = (int) (130 * (1f - fl) * (1f - fl));
            glint.setXfermode(atop ? new android.graphics.PorterDuffXfermode(android.graphics.PorterDuff.Mode.SRC_ATOP) : null);
            glint.setShader(new android.graphics.RadialGradient(flashX, flashY, rad,
                    new int[]{a / 3 << 24 | 0xFFFFFF, a << 24 | 0xFFFFFF, 0}, new float[]{0f, 0.82f, 1f},
                    android.graphics.Shader.TileMode.CLAMP));
            c.drawCircle(flashX, flashY, rad, glint);
            anim = true;
        }
        glint.setXfermode(null);
        return anim;
    }

    /** À appeler depuis draw(Canvas) du module, avec super::draw. */
    static void draw(View v, Canvas c, Consumer<Canvas> drawSuper) {
        if (!(v instanceof Module) || !calm(v) || !((Module) v).shape(r)) {
            drawSuper.accept(c);
            drawChunks(v, c);
            return;
        }
        Module m = (Module) v;
        State s = state(v);
        Store st = Store.get(v.getContext());
        float dp = v.getResources().getDisplayMetrics().density;
        long now = SystemClock.uptimeMillis();
        float cx = r.centerX(), cy = r.centerY();
        boolean anim = false;

        c.save();
        // Rebond en gelée : bascule et écrasement amortis.
        if (s.shakeAt >= 0 && now >= s.shakeAt) {
            float t = (now - s.shakeAt) / 1000f;
            if (t > 0.9f) s.shakeAt = -1;
            else {
                float damp = (float) Math.exp(-t * 5.5f);
                float wob = (float) Math.sin(t * 26f) * damp;
                c.translate(0, -Math.abs((float) Math.sin(t * 13f)) * 14 * dp * damp);
                c.rotate(wob * 12f * (s.shakeSeed >= 0 ? 1 : -1), cx, cy);
                c.scale(1f + wob * 0.08f, 1f - wob * 0.08f, cx, cy);
                anim = true;
            }
        } else if (s.shakeAt >= 0) {
            anim = true;
        }
        // Relief 3D : le module pivote un peu avec l'inclinaison, comme les icônes.
        if (st.flag("icons3d", true) && (Math.abs(tiltX) > 0.01f || Math.abs(tiltY) > 0.01f)) {
            float k = Math.min(10f, 14f * 60 * dp / Math.max(60 * dp, Math.max(r.width(), r.height())));
            camera.save();
            camera.setLocation(0, 0, -24);
            camera.rotateY(tiltX * k);
            camera.rotateX(-tiltY * k);
            camera.getMatrix(matrix);
            camera.restore();
            matrix.preTranslate(-cx, -cy);
            matrix.postTranslate(cx, cy);
            c.concat(matrix);
        }
        drawSuper.accept(c);

        // Reflets dans la forme du module (même bande que sur les icônes).
        if (lit(v)) {
            float corner = m.corner(r);
            clip.reset();
            clip.addRoundRect(r, corner, corner, Path.Direction.CW);
            c.save();
            c.clipPath(clip);
            anim |= drawLight(v, c, false);
            c.restore();
        }

        // Neige posée sur le haut du module.
        if (s.snow > 0.6f * dp) {
            float half = r.width() * (m.corner(r) >= r.height() / 2f - 1 && r.width() < r.height() * 1.3f ? 0.33f : 0.4f);
            snow.setColor(0xFFF7FBFF);
            snow.setShadowLayer(2 * dp, 0, dp, 0x40306090);
            float top = r.top;
            c.drawRoundRect(cx - half, top - s.snow, cx + half, top + Math.min(s.snow, 3 * dp), s.snow, s.snow, snow);
            c.drawCircle(cx - half * 0.35f, top - s.snow * 0.75f, s.snow * 0.7f, snow);
            c.drawCircle(cx + half * 0.3f, top - s.snow * 0.6f, s.snow * 0.55f, snow);
            snow.clearShadowLayer();
        }
        c.restore();
        drawChunks(v, c);
        if (anim) v.postInvalidateOnAnimation();
    }

    private static void drawChunks(View v, Canvas c) {
        State s = states.get(v);
        if (s == null || s.chunks.isEmpty()) return;
        float dp = v.getResources().getDisplayMetrics().density;
        long now = SystemClock.uptimeMillis();
        float dt = Math.min(0.05f, (now - s.chunksAt) / 1000f);
        s.chunksAt = now;
        snow.setColor(0xFFF7FBFF);
        for (int i = s.chunks.size() - 1; i >= 0; i--) {
            float[] p = s.chunks.get(i);
            p[3] += 900 * dp * dt;
            p[0] += p[2] * dt;
            p[1] += p[3] * dt;
            if (p[1] > v.getHeight() + 10 * dp) {
                s.chunks.remove(i);
                continue;
            }
            c.drawCircle(p[0], p[1], p[4], snow);
        }
        v.postInvalidateOnAnimation();
    }
}

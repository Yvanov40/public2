package fr.minilauncher;

import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.os.SystemClock;

/**
 * La signature visuelle du launcher, au même endroit pour tous les écrans (dossiers, bulles,
 * alphabet, mosaïque, arc, recherche) : durées, traînée du doigt, halo et orbite de l'appli
 * visée, onde d'ouverture, reflets, envol au lancement, étiquette du nom.
 */
final class Fx {

    /** Durées communes (à multiplier par la vitesse des animations). */
    static final float OPEN_MS = 300f, CLOSE_MS = 200f, PING_MS = 340f;

    private static final Paint P = new Paint(Paint.ANTI_ALIAS_FLAG); // dessin : fil principal seulement
    private static final RectF O = new RectF();

    private Fx() {
    }

    /** Ouverture : part très vite, se pose en douceur. */
    static float easeOut(float t) {
        float q = 1f - Math.max(0f, Math.min(1f, t));
        return 1f - q * q * q * q;
    }

    // ------------------------------------------------------------ appli visée

    /**
     * Derrière l'icône visée : halo d'accent, onde qui jaillit à l'arrivée du doigt, arcs en
     * orbite. {@code glow} 0…1 : présence du survol ; {@code ping} : âge de l'arrivée, 1 = finie ;
     * {@code gap} : distance de l'orbite à l'icône. Sans animations, seul le halo reste.
     */
    static void hover(Canvas c, float dp, float x, float y, float half, int accent, float glow, float ping,
                      float gap, boolean animated) {
        if (glow > 0.01f) {
            P.setStyle(Paint.Style.FILL);
            P.setColor(accent);
            P.setAlpha((int) (45 * glow));
            c.drawCircle(x, y, half + (gap + 3 * dp) * glow, P);
            P.setAlpha((int) (115 * glow));
            c.drawCircle(x, y, half + gap * 0.6f, P);
        }
        if (animated) orbit(c, dp, x, y, half, accent, glow, ping, gap);
    }

    /** L'onde et les arcs en orbite, sans le halo (se pose aussi par-dessus une icône). */
    static void orbit(Canvas c, float dp, float x, float y, float half, int accent, float glow, float ping, float gap) {
        P.setStyle(Paint.Style.STROKE);
        if (ping >= 0f && ping < 1f) {
            P.setColor(accent);
            P.setAlpha((int) (200 * (1f - ping)));
            P.setStrokeWidth(2.5f * dp * (1f - ping) + 0.5f * dp);
            c.drawCircle(x, y, half + gap * 0.6f + 22 * dp * ping, P);
        }
        if (glow > 0.01f) {
            float orb = (SystemClock.uptimeMillis() % 1600) / 1600f * 360f, r = half + gap;
            O.set(x - r, y - r, x + r, y + r);
            P.setStrokeWidth(2 * dp);
            P.setStrokeCap(Paint.Cap.ROUND);
            P.setColor(Color.WHITE);
            P.setAlpha((int) (190 * glow));
            c.drawArc(O, orb, 70f, false, P);
            c.drawArc(O, orb + 180f, 70f, false, P);
            P.setColor(accent);
            P.setAlpha((int) (150 * glow));
            c.drawArc(O, orb + 90f, 30f, false, P);
            c.drawArc(O, orb + 270f, 30f, false, P);
            P.setStrokeCap(Paint.Cap.BUTT);
        }
    }

    static float ping(long since) {
        return since <= 0 ? 1f : Math.min(1f, (SystemClock.uptimeMillis() - since) / PING_MS);
    }

    // ------------------------------------------------------------ ouverture

    /** Onde d'ouverture : un front de lumière de rayon {@code r} et ses étincelles ; t 0 → 1. */
    static void wave(Canvas c, float dp, float x, float y, float r, float t, int accent, long seedAt) {
        if (t >= 1f) return;
        P.setStyle(Paint.Style.STROKE);
        P.setColor(accent);
        P.setAlpha((int) (130 * (1f - t)));
        P.setStrokeWidth(3 * dp * (1f - t) + dp);
        c.drawCircle(x, y, r, P);
        P.setStyle(Paint.Style.FILL);
        P.setAlpha((int) (220 * (1f - t) * (1f - t)));
        for (int i = 0; i < 18; i++) {
            double seed = Math.sin(i * 12.9898 + seedAt * 0.001) * 43758.5453;
            float rnd = (float) (seed - Math.floor(seed));
            double ang = i * Math.PI * 2 / 18 + rnd * 0.6;
            float pr = r * (0.45f + 0.5f * rnd);
            c.drawCircle(x + (float) Math.cos(ang) * pr, y + (float) Math.sin(ang) * pr,
                    (1.5f + 2f * rnd) * dp * (1f - t * 0.7f), P);
        }
    }

    // ------------------------------------------------------------ envol au lancement

    /** Taille de l'appli lancée (elle vient vers l'utilisateur) ; out 0 → 1. */
    static float chosen(float out) {
        return 1f + 0.8f * out;
    }

    /** Taille des autres applis. */
    static float others(float out) {
        return 1f - 0.3f * out;
    }

    /** Les autres s'éloignent du point {@code from} : nouvelle coordonnée. */
    static float fly(float v, float from, float out) {
        return from + (v - from) * (1f + 0.8f * out);
    }

    // ------------------------------------------------------------ étiquette

    /** Le nom de l'appli visée dans sa pastille de verre ; y = ligne de base, pop = rebond (1 = posée). */
    static void tag(Canvas c, float dp, CharSequence name, float x, float y, float pop, Paint text) {
        float w = text.measureText(name, 0, name.length()) / 2f + 14 * dp;
        c.save();
        c.scale(pop, pop, x, y - 5 * dp);
        O.set(x - w, y - 20 * dp, x + w, y + 9 * dp);
        P.setStyle(Paint.Style.FILL);
        P.setColor(0xF01B1D26);
        c.drawRoundRect(O, 15 * dp, 15 * dp, P);
        P.setStyle(Paint.Style.STROKE);
        P.setStrokeWidth(Math.max(1f, 0.8f * dp));
        P.setColor(0x28FFFFFF);
        c.drawRoundRect(O, 15 * dp, 15 * dp, P);
        c.drawText(name, 0, name.length(), x, y, text);
        c.restore();
    }

    /** Rebond de l'étiquette quand le nom change. */
    static float pop(long since, boolean animated) {
        float t = Math.min(1f, (SystemClock.uptimeMillis() - since) / 260f);
        return animated ? 1f + 0.14f * (float) Math.sin(t * Math.PI) * (1f - t * 0.3f) : 1f;
    }

    // ------------------------------------------------------------ traînée

    /** Traînée lumineuse du doigt ; elle finit de s'éteindre après le lâcher. */
    static final class Trail {
        private final float[] px = new float[18], py = new float[18];
        private final long[] at = new long[18];
        private int head;

        void add(float x, float y) {
            px[head] = x;
            py[head] = y;
            at[head] = SystemClock.uptimeMillis();
            head = (head + 1) % at.length;
        }

        void clear() {
            java.util.Arrays.fill(at, 0);
        }

        /** Renvoie true tant qu'il reste de la lumière (redessiner). */
        boolean draw(Canvas c, float dp, int accent, boolean animated) {
            if (!animated) return false;
            long now = SystemClock.uptimeMillis();
            boolean any = false;
            P.setStyle(Paint.Style.FILL);
            for (int i = 0; i < at.length; i++) {
                float age = (now - at[i]) / 380f;
                if (at[i] == 0 || age >= 1f) continue;
                any = true;
                float k = 1f - age;
                P.setColor(accent);
                P.setAlpha((int) (90 * k * k));
                c.drawCircle(px[i], py[i], (10 + 6 * k) * dp * k, P);
                P.setColor(Color.WHITE);
                P.setAlpha((int) (200 * k * k));
                c.drawCircle(px[i], py[i], 2.2f * dp * k, P);
            }
            return any;
        }
    }

    // ------------------------------------------------------------ reflets

    /**
     * Reflets sur ce qui est dessiné entre begin et end : un éclat balaie l'écran à l'ouverture,
     * puis la bande suit l'inclinaison du téléphone (réglage « Reflets »).
     */
    static final class Shine {
        private final Paint paint = new Paint();
        private int mode, layer, w, h;
        private float sweep, shown;

        void begin(Canvas c, Store st, int w, int h, long openedAt, float strength) {
            float f = st.speedFactor();
            this.w = w;
            this.h = h;
            mode = st.num("glint", 1);
            sweep = mode == 0 || f == 0f ? 2f : Math.max(0f, (SystemClock.uptimeMillis() - openedAt - 120) / (750f * f));
            shown = mode == 0 ? 0f : Math.min(1f, (float) Math.hypot(FolderWheelView.tiltX(),
                    FolderWheelView.tiltY()) * 2.2f) * strength;
            layer = sweep < 1f || shown > 0.02f ? c.saveLayer(0, 0, w, h, null) : -1;
        }

        /** Renvoie true tant que l'éclat passe (redessiner). */
        boolean end(Canvas c, float strength) {
            if (layer < 0) return false;
            if (shown > 0.02f) {
                HomeGrid.glint(c, paint, w, h, mode, 0.5f + FolderWheelView.tiltX() * 0.75f
                        + FolderWheelView.tiltY() * 0.55f, shown * 0.85f);
            }
            if (sweep < 1f) {
                float k = 1f - (1f - sweep) * (1f - sweep);
                HomeGrid.glint(c, paint, w, h, mode, -0.35f + 1.7f * k, 0.8f * strength);
            }
            c.restoreToCount(layer);
            return sweep < 1f;
        }
    }

    // ------------------------------------------------------------ contours

    /** Deux traits de lumière opposés qui courent sur un contour, avec leur halo. */
    static final class Comet {
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final android.graphics.Matrix m = new android.graphics.Matrix();
        private android.graphics.SweepGradient sweep;
        private int sweepFor;

        void draw(Canvas c, android.graphics.Path path, float cx, float cy, float deg, float stroke, int col, float strength) {
            if (sweep == null || sweepFor != col) {
                sweepFor = col;
                int none = Tools.withAlpha(col, 0), hot = Color.WHITE;
                sweep = new android.graphics.SweepGradient(0, 0,
                        new int[]{none, col, hot, col, none, none, col, hot, col, none, none},
                        new float[]{0f, 0.08f, 0.12f, 0.16f, 0.24f, 0.5f, 0.58f, 0.62f, 0.66f, 0.74f, 1f});
            }
            m.setRotate(deg);
            m.postTranslate(cx, cy);
            sweep.setLocalMatrix(m);
            p.setStyle(Paint.Style.STROKE);
            p.setShader(sweep);
            p.setAlpha((int) (70 * strength));
            p.setStrokeWidth(stroke * 4f);
            c.drawPath(path, p);
            p.setAlpha((int) (235 * strength));
            p.setStrokeWidth(stroke);
            c.drawPath(path, p);
        }
    }

    /** Lumière qui fait un tour de carte puis s'éteint (à l'arrivée, à un changement). */
    static final class EdgeLight extends android.graphics.drawable.Drawable {
        private final android.view.View host;
        private final float dp, radius;
        private final int color;
        private final Comet comet = new Comet();
        private final android.graphics.Path path = new android.graphics.Path();
        private final RectF r = new RectF();
        private long start;

        EdgeLight(android.view.View host, float dp, float radius, int color) {
            this.host = host;
            this.dp = dp;
            this.radius = radius;
            this.color = 0xFF000000 | color;
        }

        void play(long delay) {
            start = SystemClock.uptimeMillis() + delay;
            host.postInvalidateDelayed(delay);
        }

        @Override
        public void draw(Canvas c) {
            float t = (SystemClock.uptimeMillis() - start) / 1300f;
            if (start == 0 || t >= 1f) return;
            if (t < 0f) { // pas encore son tour
                host.postInvalidateDelayed(Math.max(1, start - SystemClock.uptimeMillis()));
                return;
            }
            float in = 1.2f * dp;
            r.set(in, in, getBounds().width() - in, getBounds().height() - in);
            path.reset();
            path.addRoundRect(r, radius - in, radius - in, android.graphics.Path.Direction.CW);
            comet.draw(c, path, r.centerX(), r.centerY(), 200f + 300f * easeOut(t), 1.8f * dp, color,
                    (float) Math.sin(Math.PI * t));
            host.postInvalidateOnAnimation();
        }

        @Override
        public void setAlpha(int a) {
        }

        @Override
        public void setColorFilter(android.graphics.ColorFilter f) {
        }

        @Override
        public int getOpacity() {
            return android.graphics.PixelFormat.TRANSLUCENT;
        }
    }
}

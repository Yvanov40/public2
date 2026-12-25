package fr.minilauncher;

import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RadialGradient;
import android.graphics.Shader;
import android.os.SystemClock;

/**
 * Verre vivant, le même partout (recherche, menus, dossiers, alphabet, mosaïque, arc) : des nappes
 * de lumière dérivent dans une forme, des ondes la traversent, deux traits lumineux courent sur
 * son contour ; le tout glisse vers la couleur de l'appli visée.
 */
final class Glass {

    private static final long TINT_MS = 420, RIPPLE_MS = 750;

    private final float dp;
    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Matrix m = new Matrix();
    private final Fx.Comet comet = new Fx.Comet();
    private final RadialGradient[] glow = new RadialGradient[3];
    private int glowFor;
    private long born = SystemClock.uptimeMillis();
    private int from, to;
    private long tintAt;
    private final long[] rippleAt = new long[4];
    private final float[] rippleX = new float[4], rippleY = new float[4];
    private int head;

    Glass(float dp) {
        this.dp = dp;
    }

    /** Couleur d'une appli ; {@code other} si elle n'a pas d'icône à elle. */
    static int tone(AppRepository.AppEntry app, int other) {
        return app == null || app.component == null || app.icon == null ? other : HomeGrid.dominant(app);
    }

    /** Nouvelle ouverture. */
    void reset(int color) {
        born = SystemClock.uptimeMillis();
        from = to = 0xFF000000 | color;
        java.util.Arrays.fill(rippleAt, 0);
    }

    void tint(int color) {
        color |= 0xFF000000;
        if (color == to) return;
        from = color();
        to = color;
        tintAt = SystemClock.uptimeMillis();
    }

    /** Des ondes, une couleur ou l'ouverture sont en cours : pleine cadence. */
    boolean busy() {
        long now = SystemClock.uptimeMillis();
        if (now - born < 1400 || now - tintAt < TINT_MS + 40) return true;
        for (long r : rippleAt) if (now - r < 2 * RIPPLE_MS) return true;
        return false;
    }

    /** Couleur du moment, par paliers : chaque nouvelle couleur refait des dégradés, c'est coûteux. */
    int color() {
        float t = Math.min(1f, (SystemClock.uptimeMillis() - tintAt) / (float) TINT_MS);
        t = (float) Math.ceil(t * 7f) / 7f;
        return 0xFF000000 | Tools.blend(from, to, t);
    }

    void ripple(float x, float y) {
        rippleX[head] = x;
        rippleY[head] = y;
        rippleAt[head] = SystemClock.uptimeMillis();
        head = (head + 1) % rippleAt.length;
    }

    /** Dans la forme (qui tient dans le rectangle l, t, w, h) : nappes et ondes. */
    void back(Canvas c, Path shape, float l, float t, float w, float h, float strength, float speed) {
        long now = SystemClock.uptimeMillis();
        int col = color();
        if (glow[0] == null || glowFor != col) {
            glowFor = col;
            float[] hsv = new float[3];
            for (int i = 0; i < 3; i++) { // la couleur et ses deux voisines
                Color.colorToHSV(col, hsv);
                hsv[0] = (hsv[0] + (i == 1 ? 32 : i == 2 ? 328 : 0)) % 360f;
                int k = Color.HSVToColor(hsv);
                glow[i] = new RadialGradient(0, 0, 1f, new int[]{Tools.withAlpha(k, 105),
                        Tools.withAlpha(k, 38), Tools.withAlpha(k, 0)}, new float[]{0f, 0.5f, 1f}, Shader.TileMode.CLAMP);
            }
        }
        c.save();
        c.clipPath(shape);
        double s = (now - born) / 1000.0;
        float in = Math.min(1f, (now - born) / 600f);
        p.setStyle(Paint.Style.FILL);
        for (int i = 0; i < 3; i++) {
            float x = l + w * (0.5f + 0.46f * (float) Math.sin(s * (0.42 + 0.11 * i) + i * 2.1));
            float y = t + h * (0.5f + 0.5f * (float) Math.cos(s * (0.33 + 0.09 * i) + i * 1.7));
            float rad = w * (0.52f + 0.07f * (float) Math.sin(s * 0.8 + i));
            m.setScale(rad, rad);
            m.postTranslate(x, y);
            glow[i].setLocalMatrix(m);
            p.setShader(glow[i]);
            p.setAlpha((int) (255 * in * strength));
            c.drawCircle(x, y, rad, p);
        }
        p.setShader(null);
        p.setStyle(Paint.Style.STROKE);
        for (int i = 0; i < rippleAt.length; i++) {
            float a = (now - rippleAt[i]) / (RIPPLE_MS * speed);
            if (rippleAt[i] == 0 || a >= 1f) continue;
            float e = 1f - (1f - a) * (1f - a), rad = 20 * dp + w * 0.8f * e;
            p.setColor(col);
            p.setAlpha((int) (70 * (1f - a) * strength));
            p.setStrokeWidth(26 * dp * (1f - 0.5f * a));
            c.drawCircle(rippleX[i], rippleY[i], rad, p);
            p.setColor(Color.WHITE);
            p.setAlpha((int) (90 * (1f - a) * strength));
            p.setStrokeWidth(1.4f * dp);
            c.drawCircle(rippleX[i], rippleY[i], rad, p);
        }
        c.restore();
    }

    /** Sur le contour : un tour rapide à l'ouverture, puis lentement. */
    void rim(Canvas c, Path shape, float cx, float cy, float strength) {
        float t = (SystemClock.uptimeMillis() - born) / 1000f;
        comet.draw(c, shape, cx, cy, 50f * t + 300f * (1f - (float) Math.exp(-2.2f * t)), 2 * dp, color(), strength);
    }
}

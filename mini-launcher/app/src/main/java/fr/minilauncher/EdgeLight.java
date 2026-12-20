package fr.minilauncher;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PathMeasure;
import android.graphics.RectF;
import android.os.SystemClock;
import android.view.View;

/**
 * Bords lumineux : quand une notification arrive sur l'accueil, deux traînées de lumière de la
 * couleur de l'appli partent du haut de l'écran, font le tour par les bords arrondis et se
 * rejoignent en bas ; puis tout le contour luit un instant et s'éteint. Ne capte aucun toucher.
 */
final class EdgeLight extends View {

    private static final long RUN = 1300, GLOW = 700;
    private final float dp;
    private final Paint line = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path edge = new Path(), seg = new Path();
    private final RectF arc = new RectF();
    private PathMeasure measure;
    private int builtW, builtH;
    private long start = -1;
    private int color;

    EdgeLight(Context c) {
        super(c);
        dp = c.getResources().getDisplayMetrics().density;
        line.setStyle(Paint.Style.STROKE);
        line.setStrokeCap(Paint.Cap.ROUND);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
    }

    void play(int c) {
        Store st = Store.get(getContext());
        if (!st.flag("edgeLight", true) || st.speedFactor() == 0f) return;
        color = c;
        start = SystemClock.uptimeMillis();
        bringToFront();
        invalidate();
    }

    /** Contour de l'écran, coins arrondis, qui part du milieu du haut dans le sens horaire. */
    private void build(int w, int h) {
        builtW = w;
        builtH = h;
        float inset = 2.5f * dp, r = cornerRadius();
        float l = inset, t = inset, rt = w - inset, b = h - inset;
        edge.reset();
        edge.moveTo(w / 2f, t);
        edge.lineTo(rt - r, t);
        arc.set(rt - 2 * r, t, rt, t + 2 * r);
        edge.arcTo(arc, -90, 90);
        edge.lineTo(rt, b - r);
        arc.set(rt - 2 * r, b - 2 * r, rt, b);
        edge.arcTo(arc, 0, 90);
        edge.lineTo(l + r, b);
        arc.set(l, b - 2 * r, l + 2 * r, b);
        edge.arcTo(arc, 90, 90);
        edge.lineTo(l, t + r);
        arc.set(l, t, l + 2 * r, t + 2 * r);
        edge.arcTo(arc, 180, 90);
        edge.close();
        measure = new PathMeasure(edge, true);
    }

    /** Rayon des coins de l'écran (Android 12+), sinon une valeur courante. */
    private float cornerRadius() {
        float r = 36 * dp;
        if (android.os.Build.VERSION.SDK_INT >= 31 && getRootWindowInsets() != null) {
            android.view.RoundedCorner rc = getRootWindowInsets().getRoundedCorner(android.view.RoundedCorner.POSITION_TOP_LEFT);
            if (rc != null && rc.getRadius() > 0) r = rc.getRadius();
        }
        return r;
    }

    @Override
    protected void onDraw(Canvas c) {
        if (start < 0) return;
        long t = SystemClock.uptimeMillis() - start;
        if (t > RUN + GLOW) {
            start = -1;
            return;
        }
        int w = getWidth(), h = getHeight();
        if (measure == null || w != builtW || h != builtH) build(w, h);
        float len = measure.getLength();
        float half = len / 2f;
        if (t <= RUN) {
            // Deux comètes : la tête avance (décélérée), la queue s'étire derrière elle.
            float k = t / (float) RUN;
            float head = half * (1f - (1f - k) * (1f - k));
            float tail = len * 0.22f;
            int parts = 14;
            for (int dir = 0; dir < 2; dir++) {
                for (int i = 0; i < parts; i++) {
                    float a0 = head - tail * (i + 1) / parts, a1 = head - tail * i / parts;
                    if (a1 <= 0) continue;
                    a0 = Math.max(0, a0);
                    float fade = 1f - i / (float) parts;
                    seg.reset();
                    if (dir == 0) measure.getSegment(a0, a1, seg, true);
                    else measure.getSegment(len - a1, len - a0, seg, true);
                    // Halo large et doux, puis cœur fin et clair.
                    line.setStrokeWidth(12 * dp);
                    line.setColor(Tools.withAlpha(color, (int) (60 * fade)));
                    c.drawPath(seg, line);
                    line.setStrokeWidth(3.5f * dp);
                    line.setColor(Tools.withAlpha(Tools.blend(color, Color.WHITE, 0.45f * fade), (int) (255 * fade)));
                    c.drawPath(seg, line);
                }
            }
        } else {
            // Les deux traînées se sont rejointes : tout le contour luit puis s'éteint.
            float g = 1f - (t - RUN) / (float) GLOW;
            line.setStrokeWidth(14 * dp);
            line.setColor(Tools.withAlpha(color, (int) (70 * g)));
            c.drawPath(edge, line);
            line.setStrokeWidth(3 * dp);
            line.setColor(Tools.withAlpha(color, (int) (200 * g * g)));
            c.drawPath(edge, line);
        }
        postInvalidateOnAnimation();
    }
}

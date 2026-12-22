package fr.minilauncher;

import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.os.SystemClock;

/**
 * Lumière du déplacement d'une icône ou d'un widget : la grille ne s'éclaire qu'autour du doigt,
 * et un cadre lumineux glisse jusqu'à la case où l'élément se posera (rouge si la place est prise ;
 * autour du dossier ou de l'appli si l'élément va y entrer).
 */
final class DragLight {

    static final int FREE = 0, TAKEN = 1, INTO = 2;
    private static final int RED = 0xFFFF6B6B;

    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();
    private final RectF r = new RectF();
    private final Fx.Comet comet = new Fx.Comet();
    final Fx.Trail trail = new Fx.Trail();
    /** Cadre affiché (il rattrape la case visée) et case visée. */
    private final RectF box = new RectF(), goal = new RectF();
    private boolean on;
    private float x, y;
    private int state;
    private long since;

    /** Nouvelle visée ; renvoie true si la case ou son état a changé. */
    boolean aim(float x, float y, float l, float t, float rr, float b, int state) {
        this.x = x;
        this.y = y;
        trail.add(x, y);
        boolean changed = !on || state != this.state || Math.abs(goal.left - l) > 1 || Math.abs(goal.top - t) > 1;
        goal.set(l, t, rr, b);
        if (!on) box.set(goal);
        if (changed) since = SystemClock.uptimeMillis();
        on = true;
        this.state = state;
        return changed;
    }

    void stop() {
        on = false;
    }

    /** Sous les icônes : lueur du doigt, repères de la grille, fond de la case visée. */
    void under(Canvas c, float dp, float left, float top, float cw, float ch, int cols, int rows, int accent) {
        int col = state == TAKEN ? RED : accent;
        float reach = 190 * dp;
        if (on) {
            p.setStyle(Paint.Style.FILL);
            p.setShader(new RadialGradient(x, y, reach, new int[]{Tools.withAlpha(col, 80),
                    Tools.withAlpha(col, 24), Tools.withAlpha(col, 0)}, null, Shader.TileMode.CLAMP));
            c.drawCircle(x, y, reach, p);
            p.setShader(null);
        }
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeCap(Paint.Cap.ROUND);
        for (int i = 0; i <= rows; i++) {
            for (int j = 0; j <= cols; j++) {
                float px = left + j * cw, py = top + i * ch;
                float k = on ? near(px, py, reach) : 0f; // 1 sous le doigt, 0 au loin
                float arm = (3 + 5 * k) * dp;
                p.setStrokeWidth((1.2f + 0.8f * k) * dp);
                p.setColor(Tools.withAlpha(Tools.blend(0xFFFFFFFF, col, 0.5f * k), (int) (50 + 190 * k)));
                c.drawLine(px - arm, py, px + arm, py, p);
                c.drawLine(px, py - arm, px, py + arm, p);
                if (i == rows || j == cols) continue;
                k = on ? near(px + cw / 2, py + ch / 2, reach) : 0f;
                p.setColor(Tools.withAlpha(0xFFFFFFFF, (int) (14 + 46 * k)));
                c.drawRoundRect(px + 5 * dp, py + 5 * dp, px + cw - 5 * dp, py + ch - 5 * dp, 16 * dp, 16 * dp, p);
            }
        }
        if (!on) return;
        p.setStyle(Paint.Style.FILL);
        p.setColor(Tools.withAlpha(col, state == INTO ? 70 : 40));
        c.drawRoundRect(box, 18 * dp, 18 * dp, p);
    }

    /** Sur les icônes : le cadre lumineux de la case visée et la traînée du doigt. */
    void over(Canvas c, float dp, int accent, boolean animated) {
        if (!on) return;
        int col = state == TAKEN ? RED : accent;
        float k = animated ? 0.3f : 1f;
        box.left += (goal.left - box.left) * k;
        box.top += (goal.top - box.top) * k;
        box.right += (goal.right - box.right) * k;
        box.bottom += (goal.bottom - box.bottom) * k;
        // Changement de case : le cadre se resserre d'un coup, puis se détend.
        float pt = Math.min(1f, (SystemClock.uptimeMillis() - since) / 260f);
        float in = (animated ? 5 * (1f - pt) : 0f) * dp;
        r.set(box);
        r.inset(in, in);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(1.4f * dp);
        p.setColor(Tools.withAlpha(col, 150));
        c.drawRoundRect(r, 18 * dp, 18 * dp, p);
        if (!animated) return;
        path.reset();
        path.addRoundRect(r, 18 * dp, 18 * dp, Path.Direction.CW);
        comet.draw(c, path, r.centerX(), r.centerY(), (SystemClock.uptimeMillis() % 1800) / 1800f * 360f,
                2 * dp, col, 1f);
        trail.draw(c, dp, col, true);
    }

    private float near(float px, float py, float reach) {
        float k = Math.max(0f, 1f - (float) Math.hypot(px - x, py - y) / reach);
        return k * k;
    }
}

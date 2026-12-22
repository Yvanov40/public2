package fr.minilauncher;

import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.RadialGradient;
import android.graphics.Shader;
import android.graphics.drawable.Drawable;
import android.os.SystemClock;
import android.view.View;

/**
 * Fond des Réglages : la lueur du haut de page dérive lentement, à la couleur de la tuile ouverte,
 * et l'onde des dossiers part de la tuile touchée.
 */
final class LiveGlow extends Drawable {

    private final View host;
    private final int bg, color;
    private final float dp, speed, waveX, waveY;
    private final long born = SystemClock.uptimeMillis();
    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Matrix m = new Matrix();
    private final RadialGradient glow;

    /** waveX, waveY : départ de l'onde ; NaN = pas d'onde. */
    LiveGlow(View host, int bg, int color, float dp, float speed, float waveX, float waveY) {
        this.host = host;
        this.bg = bg;
        this.color = 0xFF000000 | color;
        this.dp = dp;
        this.speed = speed;
        this.waveX = waveX;
        this.waveY = waveY;
        glow = new RadialGradient(0, 0, 1f, new int[]{Tools.withAlpha(color, 60), Tools.withAlpha(color, 20),
                Tools.withAlpha(color, 0)}, null, Shader.TileMode.CLAMP);
    }

    @Override
    public void draw(Canvas c) {
        c.drawColor(bg);
        float w = getBounds().width(), h = getBounds().height();
        long age = SystemClock.uptimeMillis() - born;
        double t = age / 1000.0;
        p.setShader(glow);
        for (int i = 0; i < 3; i++) {
            float rad = w * (0.62f + 0.08f * (float) Math.sin(t * 0.7 + i * 2));
            m.setScale(rad, rad);
            float x = w * (0.5f + 0.42f * (float) Math.sin(t * (0.31 + 0.08 * i) + i * 2.1));
            float y = 110 * dp + 90 * dp * (float) Math.cos(t * (0.27 + 0.07 * i) + i * 1.7);
            m.postTranslate(x, y);
            glow.setLocalMatrix(m);
            c.drawCircle(x, y, rad, p);
        }
        p.setShader(null);
        float wt = age / (520f * speed);
        if (!Float.isNaN(waveX) && wt < 1f) {
            Fx.wave(c, dp, waveX, waveY, (float) Math.hypot(w, h) * Fx.easeOut(wt), wt, color, born);
        }
        host.postInvalidateOnAnimation();
    }

    @Override
    public void setAlpha(int a) {
    }

    @Override
    public void setColorFilter(ColorFilter f) {
    }

    @Override
    public int getOpacity() {
        return PixelFormat.OPAQUE;
    }
}

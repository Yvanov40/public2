package fr.minilauncher;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RadialGradient;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.os.BatteryManager;
import android.os.SystemClock;
import android.view.View;

import java.util.Random;

/**
 * Animation de branchement du chargeur : un liquide lumineux monte du bas de l'écran jusqu'au
 * niveau de la batterie, avec des vagues et des bulles, le pourcentage compte jusqu'à sa valeur,
 * puis tout redescend et s'efface. Ne capte aucun toucher.
 */
final class ChargeFx extends View {

    private static final long RISE = 750, HOLD = 1500, FALL = 650;
    private final Paint liquid = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint glow = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint bubble = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint big = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint small = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path wave = new Path();
    private final float dp;
    private final float[][] bubbles = new float[18][4]; // x (0..1), vitesse, rayon, phase
    private long start = -1;
    private int level;
    private int color;

    ChargeFx(Context c) {
        super(c);
        dp = c.getResources().getDisplayMetrics().density;
        setWillNotDraw(false);
        big.setColor(Color.WHITE);
        big.setTextAlign(Paint.Align.CENTER);
        big.setTextSize(64 * dp);
        big.setTypeface(Typeface.create("sans-serif-light", Typeface.NORMAL));
        small.setColor(0xCCFFFFFF);
        small.setTextAlign(Paint.Align.CENTER);
        small.setTextSize(15 * dp);
        small.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
    }

    /** Lance l'animation (le chargeur vient d'être branché). */
    void play() {
        Store st = Store.get(getContext());
        if (!st.flag("chargeFx", true) || st.speedFactor() == 0f) return;
        BatteryManager bm = getContext().getSystemService(BatteryManager.class);
        level = bm == null ? 0 : bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY);
        if (level <= 0 || level > 100) return;
        // Rouge-orangé quand c'est presque vide, vert ensuite, teinté de l'accent.
        int base = level < 20 ? 0xFFFF6B4A : level < 50 ? 0xFFFFC145 : 0xFF34D399;
        color = Tools.blend(base, st.accent(), 0.25f);
        Random r = new Random();
        for (float[] b : bubbles) {
            b[0] = r.nextFloat();
            b[1] = 0.25f + r.nextFloat() * 0.6f;
            b[2] = (2 + r.nextFloat() * 4.5f) * dp;
            b[3] = r.nextFloat();
        }
        start = SystemClock.uptimeMillis();
        Haptics.play(this, android.view.HapticFeedbackConstants.VIRTUAL_KEY);
        bringToFront();
        invalidate();
    }

    boolean playing() {
        return start >= 0;
    }

    @Override
    protected void onDraw(Canvas c) {
        if (start < 0) return;
        long t = SystemClock.uptimeMillis() - start;
        if (t > RISE + HOLD + FALL) {
            start = -1;
            return;
        }
        int w = getWidth(), h = getHeight();
        float rise = t < RISE ? easeOut(t / (float) RISE) : 1f;
        float fall = t > RISE + HOLD ? easeIn((t - RISE - HOLD) / (float) FALL) : 0f;
        float fill = rise * (1f - fall);
        float alpha = 1f - fall * fall;

        // Hauteur du liquide : jusqu'à 40 % de l'écran pour une batterie pleine.
        float maxH = h * 0.40f;
        float surface = h - maxH * (0.12f + 0.88f * level / 100f) * fill;
        float sec = t / 1000f;

        // Lueur au-dessus de la surface.
        glow.setShader(new LinearGradient(0, surface - 120 * dp, 0, surface,
                0, Tools.withAlpha(color, (int) (90 * alpha)), Shader.TileMode.CLAMP));
        c.drawRect(0, surface - 120 * dp, w, surface + 2, glow);

        // Deux vagues décalées : l'arrière plus pâle, l'avant plus dense.
        for (int layer = 0; layer < 2; layer++) {
            float amp = (layer == 0 ? 10 : 7) * dp * (0.4f + 0.6f * (1f - rise * 0.6f));
            float len = w * (layer == 0 ? 0.9f : 0.62f);
            float phase = sec * (layer == 0 ? 2.2f : -3.1f);
            wave.reset();
            wave.moveTo(0, h);
            for (int x = 0; x <= w; x += Math.max(4, (int) (6 * dp))) {
                float y = surface + (layer == 0 ? -6 * dp : 0)
                        + (float) Math.sin(x / len * Math.PI * 2 + phase) * amp;
                wave.lineTo(x, y);
            }
            wave.lineTo(w, surface + (float) Math.sin(w / len * Math.PI * 2 + phase) * amp);
            wave.lineTo(w, h);
            wave.close();
            int top = Tools.withAlpha(color, (int) ((layer == 0 ? 70 : 150) * alpha));
            int bottom = Tools.withAlpha(Tools.blend(color, Color.BLACK, 0.35f), (int) ((layer == 0 ? 60 : 200) * alpha));
            liquid.setShader(new LinearGradient(0, surface, 0, h, top, bottom, Shader.TileMode.CLAMP));
            c.drawPath(wave, liquid);
        }

        // Bulles qui montent dans le liquide.
        float depth = h - surface;
        if (depth > 20 * dp) {
            for (float[] b : bubbles) {
                float p = (b[3] + sec * b[1]) % 1f;
                float y = h - p * depth;
                float x = b[0] * w + (float) Math.sin(sec * 3 + b[3] * 9) * 6 * dp;
                int a = (int) (170 * alpha * Math.sin(p * Math.PI));
                bubble.setShader(new RadialGradient(x - b[2] * 0.3f, y - b[2] * 0.3f, b[2] * 1.4f,
                        Tools.withAlpha(Color.WHITE, a), Tools.withAlpha(color, a / 3), Shader.TileMode.CLAMP));
                c.drawCircle(x, y, b[2], bubble);
            }
        }

        // Pourcentage qui compte jusqu'au niveau, posé dans le liquide.
        int shown = Math.round(level * Math.min(1f, t / (float) (RISE + 250)));
        float ty = Math.min(h - 90 * dp, surface + 76 * dp);
        big.setAlpha((int) (255 * alpha));
        small.setAlpha((int) (204 * alpha));
        big.setShadowLayer(18 * dp, 0, 0, Tools.withAlpha(color, (int) (200 * alpha)));
        c.drawText(shown + " %", w / 2f, ty, big);
        c.drawText("⚡ En charge", w / 2f, ty + 26 * dp, small);

        postInvalidateOnAnimation();
    }

    private static float easeOut(float x) {
        float i = 1f - x;
        return 1f - i * i * i;
    }

    private static float easeIn(float x) {
        return x * x;
    }
}

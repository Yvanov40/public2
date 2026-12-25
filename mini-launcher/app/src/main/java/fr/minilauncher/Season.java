package fr.minilauncher;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RadialGradient;
import android.graphics.Shader;
import android.os.SystemClock;
import android.view.View;

import java.util.Calendar;
import java.util.Random;

/**
 * Effets de saison, derrière les icônes : neige en hiver, feuilles mortes en automne, pétales au
 * printemps, lucioles l'été. Le vent suit l'inclinaison du téléphone, et toucher le vide écarte
 * les flocons (ou les feuilles) autour du doigt.
 */
final class Season extends View {

    static final String[] NAMES = {"Selon la saison", "Neige", "Feuilles d'automne", "Pétales", "Lucioles", "Aucun"};
    private static final int SNOW = 1, LEAVES = 2, PETALS = 3, FIREFLIES = 4, NONE = 5;
    private static final int[] LEAF_COLORS = {0xFFE07A2E, 0xFFC94A24, 0xFFE8B04A, 0xFF9C5A2B, 0xFFD9682F};
    private static final int[] PETAL_COLORS = {0xFFFFC7DA, 0xFFFFB0CB, 0xFFFFE1EA, 0xFFF8A5C2};

    private final float dp;
    private final Random rnd = new Random();
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path leaf = new Path();
    private float[][] parts = new float[0][]; // x, y, vx, vy, taille, phase, rotation, couleur
    private int kind = -1;
    private long last;
    private float wind;
    /** Neige posée : la grille (haut des icônes) et la congère du bas de l'écran. */
    HomeGrid grid;
    private final float[] drift = new float[40];
    private final Path driftPath = new Path();

    Season(Context c) {
        super(c);
        dp = c.getResources().getDisplayMetrics().density;
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        // Feuille : deux arcs symétriques, la pointe en haut.
        leaf.moveTo(0, -1f);
        leaf.quadTo(0.75f, -0.2f, 0, 1f);
        leaf.quadTo(-0.75f, -0.2f, 0, -1f);
        leaf.close();
    }

    /** Effet actif d'après le réglage (0 = selon le mois). */
    private int resolve() {
        Store st = Store.get(getContext());
        if (st.speedFactor() == 0f) return NONE;
        int m = st.num("season", 0);
        if (m != 0) return m;
        int month = Calendar.getInstance().get(Calendar.MONTH); // 0 = janvier
        if (month == 11 || month <= 1) return SNOW;
        if (month <= 4) return PETALS;
        if (month <= 7) return FIREFLIES;
        return LEAVES;
    }

    void tilt(float x, float y) {
        wind = x;
    }

    /** Toucher le vide : les particules proches sont soufflées loin du doigt. */
    void poke(float x, float y) {
        float reach = 130 * dp;
        for (float[] p : parts) {
            float dx = p[0] - x, dy = p[1] - y, d = (float) Math.hypot(dx, dy);
            if (d > reach || d < 1) continue;
            float f = (1f - d / reach) * 420 * dp;
            p[2] += dx / d * f;
            p[3] += dy / d * f * (kind == FIREFLIES ? 1f : 0.5f);
        }
    }

    /** Secousse : la congère du bas s'effondre. */
    void clearSnow() {
        java.util.Arrays.fill(drift, 0f);
        invalidate();
    }

    private void reset(int k) {
        kind = k;
        clearSnow();
        if (grid != null && k != SNOW) grid.meltSnow();
        if (k != SNOW) ModuleFx.melt();
        int n = k == SNOW ? 80 : k == LEAVES ? 16 : k == PETALS ? 26 : k == FIREFLIES ? 28 : 0;
        parts = new float[n][8];
        for (float[] p : parts) spawn(p, true);
    }

    private void spawn(float[] p, boolean anywhere) {
        int w = Math.max(1, getWidth()), h = Math.max(1, getHeight());
        p[0] = rnd.nextFloat() * w;
        p[1] = anywhere ? rnd.nextFloat() * h : -20 * dp;
        p[2] = 0;
        p[5] = rnd.nextFloat() * 6.28f;
        p[6] = rnd.nextFloat() * 360f;
        switch (kind) {
            case SNOW:
                p[4] = (1.2f + rnd.nextFloat() * rnd.nextFloat() * 3.3f) * dp; // proches = gros et rapides
                p[3] = (18 + p[4] / dp * 14) * dp;
                break;
            case LEAVES:
                p[4] = (9 + rnd.nextFloat() * 7) * dp;
                p[3] = (34 + rnd.nextFloat() * 30) * dp;
                p[7] = LEAF_COLORS[rnd.nextInt(LEAF_COLORS.length)];
                break;
            case PETALS:
                p[4] = (4 + rnd.nextFloat() * 4) * dp;
                p[3] = (24 + rnd.nextFloat() * 22) * dp;
                p[7] = PETAL_COLORS[rnd.nextInt(PETAL_COLORS.length)];
                break;
            default: // lucioles : n'importe où, elles errent
                p[1] = rnd.nextFloat() * h;
                p[4] = (1.6f + rnd.nextFloat() * 1.6f) * dp;
                p[3] = 0;
                break;
        }
    }

    @Override
    protected void onDraw(Canvas c) {
        int k = resolve();
        if (k != kind) reset(k);
        if (kind == NONE || parts.length == 0) return;
        long now = SystemClock.uptimeMillis();
        float dt = last == 0 ? 0.016f : Math.min(0.05f, (now - last) / 1000f);
        last = now;
        int w = getWidth(), h = getHeight();
        float sec = now / 1000f;
        float windPx = wind * 90 * dp;

        for (float[] p : parts) {
            // Les poussées du doigt s'amortissent.
            p[2] *= (float) Math.pow(0.12, dt);
            switch (kind) {
                case SNOW: {
                    float sway = (float) Math.sin(sec * 1.3f + p[5]) * 14 * dp;
                    p[0] += (p[2] + windPx * (p[4] / (3 * dp)) + sway) * dt;
                    float y0 = p[1];
                    p[1] += p[3] * dt;
                    // Les flocons proches (les gros) se posent sur les icônes et en bas de l'écran.
                    if (p[4] > 2 * dp) {
                        if ((grid != null && grid.landSnow(p[0], y0, p[1])) || ModuleFx.land(p[0], y0, p[1])) {
                            spawn(p, false);
                            break;
                        }
                        int col = (int) (p[0] / Math.max(1, w) * drift.length);
                        if (col >= 0 && col < drift.length && p[1] >= h - drift[col]) {
                            for (int d = -2; d <= 2; d++) {
                                int i = col + d;
                                if (i >= 0 && i < drift.length) drift[i] = Math.min(28 * dp, drift[i] + (0.5f - Math.abs(d) * 0.18f) * dp);
                            }
                            spawn(p, false);
                            break;
                        }
                    }
                    paint.setShader(null);
                    paint.setColor(Color.WHITE);
                    paint.setAlpha((int) (120 + 110 * Math.min(1f, p[4] / (3 * dp))));
                    c.drawCircle(p[0], p[1], p[4], paint);
                    break;
                }
                case LEAVES:
                case PETALS: {
                    float flutter = (float) Math.sin(sec * (kind == LEAVES ? 1.6f : 2.2f) + p[5]);
                    p[0] += (p[2] + windPx + flutter * 30 * dp) * dt;
                    p[1] += (p[3] + Math.abs(flutter) * 10 * dp) * dt;
                    p[6] += (kind == LEAVES ? 90 : 140) * flutter * dt;
                    c.save();
                    c.translate(p[0], p[1]);
                    c.rotate(p[6]);
                    // Le basculement en 3D : la feuille s'aplatit en tournant.
                    c.scale(p[4] * (0.35f + 0.65f * Math.abs((float) Math.cos(sec * 2 + p[5]))), p[4]);
                    paint.setShader(null);
                    paint.setColor((int) p[7]);
                    paint.setAlpha(kind == LEAVES ? 225 : 200);
                    if (kind == LEAVES) c.drawPath(leaf, paint);
                    else c.drawOval(-0.6f, -1f, 0.6f, 1f, paint);
                    c.restore();
                    break;
                }
                default: { // lucioles
                    p[5] += dt * 0.6f;
                    float vx = (float) Math.cos(p[5] * 1.7f + p[6]) * 22 * dp, vy = (float) Math.sin(p[5] * 1.3f + p[6] * 2) * 18 * dp;
                    p[3] *= (float) Math.pow(0.12, dt);
                    p[0] += (vx + p[2] + windPx * 0.4f) * dt;
                    p[1] += (vy + p[3]) * dt;
                    if (p[0] < 0) p[0] += w;
                    if (p[0] > w) p[0] -= w;
                    if (p[1] < 0) p[1] += h;
                    if (p[1] > h) p[1] -= h;
                    float pulse = 0.5f + 0.5f * (float) Math.sin(sec * 2.4f + p[6]);
                    int a = (int) (40 + 200 * pulse * pulse);
                    float rad = p[4] * 6;
                    paint.setShader(new RadialGradient(p[0], p[1], rad,
                            new int[]{Color.argb(a, 230, 255, 150), Color.argb(a / 4, 180, 255, 90), 0},
                            new float[]{0f, 0.25f, 1f}, Shader.TileMode.CLAMP));
                    c.drawCircle(p[0], p[1], rad, paint);
                    break;
                }
            }
            if (kind != FIREFLIES && (p[1] > h + 20 * dp || p[0] < -40 * dp || p[0] > w + 40 * dp)) {
                spawn(p, false);
                if (p[0] < 0 || p[0] > w) p[0] = rnd.nextFloat() * w;
            }
        }
        paint.setShader(null);
        if (kind == SNOW) drawDrift(c, w, h);
        if (!Sheet.typing) postInvalidateOnAnimation();
    }

    /** Congère du bas : un bourrelet de neige lissé, légèrement bleuté dessous. */
    private void drawDrift(Canvas c, int w, int h) {
        float max = 0;
        for (float d : drift) max = Math.max(max, d);
        if (max < 1.5f * dp) return;
        driftPath.reset();
        driftPath.moveTo(0, h);
        float step = w / (float) (drift.length - 1);
        driftPath.lineTo(0, h - drift[0]);
        for (int i = 1; i < drift.length; i++) {
            float x0 = (i - 1) * step, x1 = i * step;
            driftPath.quadTo(x0, h - drift[i - 1], (x0 + x1) / 2, h - (drift[i - 1] + drift[i]) / 2);
        }
        driftPath.lineTo(w, h - drift[drift.length - 1]);
        driftPath.lineTo(w, h);
        driftPath.close();
        paint.setShader(new android.graphics.LinearGradient(0, h - max, 0, h, 0xF2FFFFFF, 0xFFD8E6F5,
                Shader.TileMode.CLAMP));
        c.drawPath(driftPath, paint);
        paint.setShader(null);
    }

    @Override
    protected void onVisibilityChanged(View v, int visibility) {
        super.onVisibilityChanged(v, visibility);
        last = 0; // pas de saut au retour
    }
}

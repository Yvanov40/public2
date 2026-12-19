package fr.minilauncher;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RadialGradient;
import android.graphics.Shader;
import android.os.SystemClock;
import android.view.View;

import java.util.Calendar;
import java.util.Random;

/**
 * Ciel vivant : un fond qui suit l'heure réelle. Aube rosée, ciel bleu du jour, couchant orangé,
 * nuit étoilée avec la lune. Le soleil et la lune suivent leur course, les étoiles scintillent
 * et filent de temps en temps, et le ciel glisse un peu quand on incline le téléphone.
 */
final class Sky extends View {

    // Heure → couleur du haut, couleur de l'horizon.
    private static final float[] HOURS = {0f, 5f, 6.5f, 8f, 12f, 17f, 19f, 20.5f, 22f, 24f};
    private static final int[] TOP = {0xFF04060F, 0xFF0A0F26, 0xFF2E3A73, 0xFF3A78D0, 0xFF2D7BE5,
            0xFF3B78C9, 0xFF3A2C6E, 0xFF161A3D, 0xFF070A1A, 0xFF04060F};
    private static final int[] LOW = {0xFF101633, 0xFF1C2147, 0xFFF2A07B, 0xFFA9D6FF, 0xFF9ED2FF,
            0xFFFFC58A, 0xFFFF7B5C, 0xFF52357A, 0xFF181C3C, 0xFF101633};

    private final float dp;
    private final Paint sky = new Paint();
    private final Paint star = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint glow = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint body = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path moonShade = new Path();
    private final float[][] stars = new float[140][4]; // x, y (0..1), taille, phase
    private float tiltX, tiltY;
    private long shootAt = -1;
    private float shootX, shootY, shootA;
    private final Random rnd = new Random();
    private int lastTop, lastLow, lastH;

    Sky(Context c) {
        super(c);
        dp = c.getResources().getDisplayMetrics().density;
        Random r = new Random(7);
        for (float[] s : stars) {
            s[0] = r.nextFloat();
            s[1] = (float) Math.pow(r.nextFloat(), 1.6f) * 0.85f; // plus denses en haut
            s[2] = (0.5f + r.nextFloat() * r.nextFloat() * 1.6f) * dp;
            s[3] = r.nextFloat() * 6.28f;
        }
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
    }

    static boolean enabled(Context c) {
        return Store.get(c).flag("sky", false);
    }

    void tilt(float x, float y) {
        if (!enabled(getContext()) || (Math.abs(x - tiltX) < 0.01f && Math.abs(y - tiltY) < 0.01f)) return;
        tiltX = x;
        tiltY = y;
        invalidate();
    }

    @Override
    protected void onDraw(Canvas c) {
        if (!enabled(getContext())) return;
        int w = getWidth(), h = getHeight();
        Calendar cal = Calendar.getInstance();
        float hour = cal.get(Calendar.HOUR_OF_DAY) + cal.get(Calendar.MINUTE) / 60f;
        int k = 0;
        while (k < HOURS.length - 2 && hour >= HOURS[k + 1]) k++;
        float t = (hour - HOURS[k]) / (HOURS[k + 1] - HOURS[k]);
        int top = Tools.blend(TOP[k], TOP[k + 1], t), low = Tools.blend(LOW[k], LOW[k + 1], t);
        if (top != lastTop || low != lastLow || h != lastH) {
            lastTop = top;
            lastLow = low;
            lastH = h;
            sky.setShader(new LinearGradient(0, 0, 0, h, new int[]{top, Tools.blend(top, low, 0.45f), low},
                    new float[]{0f, 0.55f, 1f}, Shader.TileMode.CLAMP));
        }
        c.drawRect(0, 0, w, h, sky);

        // Nuit : 0 en plein jour, 1 en pleine nuit.
        float night = hour < 5f || hour > 21.5f ? 1f : hour < 7f ? (7f - hour) / 2f
                : hour > 19.5f ? (hour - 19.5f) / 2f : 0f;
        long now = SystemClock.uptimeMillis();
        float px = -tiltX * 14 * dp, py = tiltY * 14 * dp;

        // Étoiles, avec un léger relief (elles bougent moins que les icônes).
        if (night > 0.02f) {
            for (float[] s : stars) {
                float tw = 0.55f + 0.45f * (float) Math.sin(now / 900.0 + s[3]);
                star.setColor(Color.WHITE);
                star.setAlpha((int) (230 * night * tw * (1f - s[1] * 0.6f)));
                c.drawCircle(s[0] * w + px * 0.5f, s[1] * h + py * 0.5f, s[2], star);
            }
            drawShootingStar(c, w, h, now, night);
        }

        // Soleil (6 h → 20 h) ou lune (19 h → 7 h) sur un arc au-dessus de l'horizon.
        float sunT = (hour - 6f) / 14f;
        if (sunT > -0.05f && sunT < 1.05f) {
            float sx = w * (0.08f + 0.84f * sunT) + px, sy = h * (0.62f - 0.48f * (float) Math.sin(Math.PI * clamp(sunT))) + py;
            float warm = 1f - (float) Math.sin(Math.PI * clamp(sunT)); // plus orangé bas sur l'horizon
            int core = Tools.blend(0xFFFFF6D8, 0xFFFFA45C, warm);
            float rad = 26 * dp;
            glow.setShader(new RadialGradient(sx, sy, rad * 6, new int[]{Tools.withAlpha(core, 150),
                    Tools.withAlpha(core, 40), 0}, new float[]{0f, 0.35f, 1f}, Shader.TileMode.CLAMP));
            c.drawCircle(sx, sy, rad * 6, glow);
            body.setColor(core);
            c.drawCircle(sx, sy, rad, body);
        }
        float moonT = ((hour + 24f - 19f) % 24f) / 12f;
        if (moonT < 1f && night > 0.05f) {
            float mx = w * (0.85f - 0.7f * moonT) + px * 0.7f, my = h * (0.5f - 0.36f * (float) Math.sin(Math.PI * moonT)) + py * 0.7f;
            float rad = 20 * dp;
            int a = (int) (255 * night);
            glow.setShader(new RadialGradient(mx, my, rad * 5, new int[]{Color.argb(a * 70 / 255, 200, 215, 255), 0},
                    null, Shader.TileMode.CLAMP));
            c.drawCircle(mx, my, rad * 5, glow);
            body.setColor(Color.argb(a, 236, 240, 255));
            // Croissant : la lune moins un disque décalé.
            moonShade.reset();
            moonShade.addCircle(mx, my, rad, Path.Direction.CW);
            Path cut = new Path();
            cut.addCircle(mx + rad * 0.55f, my - rad * 0.25f, rad * 0.92f, Path.Direction.CW);
            moonShade.op(cut, Path.Op.DIFFERENCE);
            c.drawPath(moonShade, body);
        }

        // De nuit, les étoiles vivent : on redessine souvent ; de jour, une fois par minute suffit.
        if (night > 0.02f) postInvalidateDelayed(40);
        else postInvalidateDelayed(60_000);
    }

    private void drawShootingStar(Canvas c, int w, int h, long now, float night) {
        if (shootAt < 0 && rnd.nextFloat() < 0.0025f) { // une toutes les ~15 s environ
            shootAt = now;
            shootX = w * (0.2f + rnd.nextFloat() * 0.7f);
            shootY = h * (0.05f + rnd.nextFloat() * 0.3f);
            shootA = (float) Math.toRadians(140 + rnd.nextFloat() * 30);
        }
        if (shootAt < 0) return;
        float p = (now - shootAt) / 900f;
        if (p > 1f) {
            shootAt = -1;
            return;
        }
        float len = 120 * dp, dist = 260 * dp * p;
        float hx = shootX + (float) Math.cos(shootA) * dist, hy = shootY + (float) Math.sin(shootA) * dist;
        float tx = hx - (float) Math.cos(shootA) * len, ty = hy - (float) Math.sin(shootA) * len;
        int a = (int) (255 * night * Math.sin(Math.PI * p));
        star.setShader(new LinearGradient(hx, hy, tx, ty, Color.argb(a, 255, 255, 255), 0, Shader.TileMode.CLAMP));
        star.setStrokeWidth(2 * dp);
        star.setAlpha(255);
        c.drawLine(hx, hy, tx, ty, star);
        star.setShader(null);
    }

    private static float clamp(float v) {
        return Math.max(0f, Math.min(1f, v));
    }
}

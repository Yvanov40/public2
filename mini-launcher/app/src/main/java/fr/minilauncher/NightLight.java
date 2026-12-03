package fr.minilauncher;

import android.app.Activity;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.os.Bundle;
import android.os.SystemClock;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;

/**
 * Veilleuse pour enfants : une lumière douce en plein écran, qui garde l'écran allumé.
 * Glisser vers le haut ou le bas : plus ou moins forte ; vers la gauche ou la droite : autre
 * couleur ; toucher : les réglages. Pour quitter, il faut maintenir le doigt 2 secondes (un
 * enfant qui tapote ne la ferme pas). Minuterie : la lumière s'éteint en fondu.
 */
public final class NightLight extends Activity {

    static final String[] COLOR_NAMES = {"Ambre", "Bougie", "Rose", "Lune", "Lavande", "Menthe"};
    static final int[] COLORS = {0xFFFFB45C, 0xFFFF8A3D, 0xFFFF9FB2, 0xFFA9C8FF, 0xFFC7A6FF, 0xFF8FE3B8};
    static final String[] TIMERS = {"Sans fin", "15 min", "30 min", "1 h", "2 h"};
    private static final int[] TIMER_MIN = {0, 15, 30, 60, 120};

    private Store store;
    private Glow glow;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        store = Store.get(this);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
                | WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED
                | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS);
        immersive();
        glow = new Glow(this);
        setContentView(glow);
        if (store.flag("nightPin", false)) {
            try {
                startLockTask(); // épinglage : Android demande une confirmation la première fois
            } catch (RuntimeException ignored) {
            }
        }
    }

    @SuppressWarnings("deprecation")
    private void immersive() {
        getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_FULLSCREEN
                | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                | View.SYSTEM_UI_FLAG_LAYOUT_STABLE);
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) immersive();
    }

    /** Retour : sans effet (un enfant ne ferme pas la veilleuse par erreur). */
    @Override
    @SuppressWarnings("deprecation")
    public void onBackPressed() {
        if (glow != null) glow.showHint();
    }

    void quit() {
        try {
            stopLockTask();
        } catch (RuntimeException ignored) {
        }
        finish();
    }

    /** Luminosité de l'écran (0…1), très basse possible pour la nuit. */
    private float lastBright = -1f;

    void brightness(float level) {
        if (Math.abs(level - lastBright) < 0.001f) return; // ne change que si besoin
        lastBright = level;
        WindowManager.LayoutParams lp = getWindow().getAttributes();
        lp.screenBrightness = Math.max(0.004f, Math.min(1f, level));
        getWindow().setAttributes(lp);
    }

    private final class Glow extends View {
        private final float dp;
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint text = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint chip = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF r = new RectF();
        private int color = Math.max(0, Math.min(COLORS.length - 1, store.num("nightColor", 0)));
        private int level = Math.max(1, Math.min(100, store.num("nightLevel", 12)));   // %
        private int timer = Math.max(0, Math.min(TIMERS.length - 1, store.num("nightTimer", 2)));
        private boolean stars = store.flag("nightStars", true);
        private final long started = SystemClock.uptimeMillis();
        private long panelUntil, hintUntil, pressAt, colorFlash;
        private float downX, downY, downLevel;
        private boolean swiping, holding;
        private final float[][] starPos = new float[18][3];

        Glow(Context c) {
            super(c);
            dp = getResources().getDisplayMetrics().density;
            text.setColor(0x99FFFFFF); // discret, pour ne pas éblouir la nuit
            text.setTextAlign(Paint.Align.CENTER);
            text.setTextSize(14 * getResources().getDisplayMetrics().scaledDensity);
            text.setTypeface(android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL));
            java.util.Random rnd = new java.util.Random(7);
            for (float[] s : starPos) {
                s[0] = rnd.nextFloat();
                s[1] = rnd.nextFloat() * 0.85f;
                s[2] = rnd.nextFloat() * 6.28f;
            }
            panelUntil = SystemClock.uptimeMillis() + 4000; // les réglages se montrent au début
            brightness(level / 100f);
        }

        void showHint() {
            hintUntil = SystemClock.uptimeMillis() + 2500;
            invalidate();
        }

        private void save() {
            store.setNum("nightColor", color);
            store.setNum("nightLevel", level);
            store.setNum("nightTimer", timer);
            store.setFlag("nightStars", stars);
        }

        /** Part restante de la lumière : 1, puis fondu les 2 dernières minutes de la minuterie. */
        private float fade(long now) {
            int min = TIMER_MIN[timer];
            if (min == 0) return 1f;
            long left = min * 60_000L - (now - started);
            if (left <= 0) {
                post(NightLight.this::quit);
                return 0f;
            }
            return Math.min(1f, left / 120_000f);
        }

        @Override
        protected void onDraw(Canvas c) {
            long now = SystemClock.uptimeMillis();
            int w = getWidth(), h = getHeight();
            // Courbe douce : le bas de l'échelle descend presque jusqu'au noir.
            float lv = level / 100f;
            float k = lv * lv * fade(now);
            // Respiration très lente : la lumière vit sans clignoter.
            float breath = 0.94f + 0.06f * (float) Math.sin(now / 2600.0);
            int base = COLORS[color];
            int core = mix(Color.BLACK, base, Math.min(1f, (0.05f + 0.95f * k) * breath));
            int edge = mix(Color.BLACK, base, 0.1f * k);
            paint.setShader(new RadialGradient(w / 2f, h * 0.45f, Math.max(w, h) * 0.75f,
                    new int[]{core, mix(Color.BLACK, base, 0.02f + 0.4f * k), edge},
                    new float[]{0f, 0.55f, 1f}, Shader.TileMode.CLAMP));
            c.drawRect(0, 0, w, h, paint);
            paint.setShader(null);
            brightness(Math.max(0.004f, k)); // au plus bas que l'écran permet

            if (stars) {
                for (float[] s : starPos) {
                    float tw = 0.5f + 0.5f * (float) Math.sin(now / 900.0 + s[2]);
                    paint.setColor(Color.WHITE);
                    paint.setAlpha((int) (70 * tw * Math.max(0.12f, Math.min(1f, k * 3))));
                    c.drawCircle(s[0] * w, s[1] * h, (1.2f + tw) * dp, paint);
                }
            }

            boolean panel = now < panelUntil;
            if (panel) drawPanel(c, w, h);
            if (holding) {
                // Anneau qui se remplit : maintenir 2 s pour quitter.
                float p = Math.min(1f, (now - pressAt) / 2000f);
                paint.setStyle(Paint.Style.STROKE);
                paint.setStrokeWidth(5 * dp);
                paint.setStrokeCap(Paint.Cap.ROUND);
                paint.setColor(0x55FFFFFF);
                r.set(downX - 44 * dp, downY - 44 * dp, downX + 44 * dp, downY + 44 * dp);
                c.drawArc(r, 0, 360, false, paint);
                paint.setColor(Color.WHITE);
                c.drawArc(r, -90, 360 * p, false, paint);
                paint.setStyle(Paint.Style.FILL);
                if (p >= 1f) {
                    holding = false;
                    post(NightLight.this::quit);
                }
            } else if (now < hintUntil) {
                pill(c, "Maintiens le doigt pour quitter", w / 2f, h - 70 * dp);
            }
            if (now - colorFlash < 900) pill(c, COLOR_NAMES[color], w / 2f, h * 0.45f);
            postInvalidateOnAnimation();
        }

        private void drawPanel(Canvas c, int w, int h) {
            float y = h - 210 * dp;
            pill(c, "Lumière " + level + " %   ·   " + TIMERS[timer], w / 2f, y);
            // Pastilles de couleur.
            float gap = 46 * dp, x0 = w / 2f - gap * (COLORS.length - 1) / 2f;
            for (int i = 0; i < COLORS.length; i++) {
                chip.setColor(COLORS[i]);
                c.drawCircle(x0 + i * gap, y + 50 * dp, (i == color ? 15 : 11) * dp, chip);
                if (i == color) {
                    chip.setStyle(Paint.Style.STROKE);
                    chip.setStrokeWidth(2 * dp);
                    chip.setColor(Color.WHITE);
                    c.drawCircle(x0 + i * gap, y + 50 * dp, 20 * dp, chip);
                    chip.setStyle(Paint.Style.FILL);
                }
            }
            pill(c, "Minuterie   ·   Étoiles " + (stars ? "oui" : "non"), w / 2f, y + 104 * dp);
            text.setAlpha(150);
            c.drawText("Glisser ↕ : intensité   ·   ↔ : couleur", w / 2f, y + 150 * dp, text);
            c.drawText("Maintenir le doigt 2 s : quitter", w / 2f, y + 172 * dp, text);
            text.setAlpha(255);
        }

        private void pill(Canvas c, String s, float cx, float cy) {
            float tw = text.measureText(s);
            chip.setColor(0x66000000);
            r.set(cx - tw / 2 - 18 * dp, cy - 22 * dp, cx + tw / 2 + 18 * dp, cy + 12 * dp);
            c.drawRoundRect(r, 17 * dp, 17 * dp, chip);
            c.drawText(s, cx, cy, text);
        }

        @Override
        public boolean onTouchEvent(MotionEvent e) {
            float x = e.getX(), y = e.getY();
            long now = SystemClock.uptimeMillis();
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    downX = x;
                    downY = y;
                    downLevel = level;
                    swiping = false;
                    holding = true;
                    pressAt = now;
                    return true;
                case MotionEvent.ACTION_MOVE: {
                    float dx = x - downX, dy = y - downY;
                    if (!swiping && Math.hypot(dx, dy) > 18 * dp) {
                        swiping = true;
                        holding = false;
                    }
                    if (!swiping) return true;
                    if (Math.abs(dy) >= Math.abs(dx)) {
                        level = (int) Math.max(1, Math.min(100, downLevel - dy / (getHeight() * 0.6f) * 100));
                        panelUntil = now + 2500;
                    }
                    return true;
                }
                case MotionEvent.ACTION_UP: {
                    holding = false;
                    float dx = x - downX, dy = y - downY;
                    if (swiping && Math.abs(dx) > Math.abs(dy) && Math.abs(dx) > 60 * dp) {
                        color = (color + (dx < 0 ? 1 : COLORS.length - 1)) % COLORS.length;
                        colorFlash = now;
                    } else if (!swiping) {
                        if (now < panelUntil) tapPanel(x, y);
                        panelUntil = now + 4000;
                    }
                    save();
                    return true;
                }
                case MotionEvent.ACTION_CANCEL:
                    holding = false;
                    return true;
            }
            return true;
        }

        /** Toucher sur les réglages affichés : couleur, minuterie, étoiles. */
        private void tapPanel(float x, float y) {
            float h = getHeight(), w = getWidth(), base = h - 210 * dp;
            float gap = 46 * dp, x0 = w / 2f - gap * (COLORS.length - 1) / 2f;
            if (Math.abs(y - (base + 50 * dp)) < 24 * dp) {
                for (int i = 0; i < COLORS.length; i++) {
                    if (Math.abs(x - (x0 + i * gap)) < gap / 2) color = i;
                }
            } else if (Math.abs(y - (base + 98 * dp)) < 24 * dp) {
                if (x < w / 2f) timer = (timer + 1) % TIMERS.length;
                else stars = !stars;
            }
        }
    }

    private static int mix(int a, int b, float t) {
        t = Math.max(0f, Math.min(1f, t));
        return Color.rgb((int) (Color.red(a) + (Color.red(b) - Color.red(a)) * t),
                (int) (Color.green(a) + (Color.green(b) - Color.green(a)) * t),
                (int) (Color.blue(a) + (Color.blue(b) - Color.blue(a)) * t));
    }
}

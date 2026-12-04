package fr.minilauncher;

import android.app.Activity;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.Shader;
import android.os.Bundle;
import android.os.SystemClock;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;

/**
 * Veilleuse pour enfants : une lumière douce en plein écran, qui garde l'écran allumé.
 * Rien ne s'affiche : tout se règle par gestes (voir Glow). Pour quitter, il faut maintenir le
 * doigt 2 secondes (un enfant qui tapote ne la ferme pas). Minuterie : extinction en fondu.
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

    /** Petites vibrations : seul retour des réglages, rien ne s'affiche. */
    @SuppressWarnings("deprecation")
    void buzz(int count) {
        android.os.Vibrator v = getSystemService(android.os.Vibrator.class);
        if (v == null || !v.hasVibrator()) return;
        if (count <= 0) { // une longue vibration : sans fin
            try {
                v.vibrate(android.os.VibrationEffect.createOneShot(320, android.os.VibrationEffect.DEFAULT_AMPLITUDE));
            } catch (RuntimeException ignored) {
            }
            return;
        }
        long[] pattern = new long[count * 2];
        for (int k = 0; k < count; k++) {
            pattern[2 * k] = k == 0 ? 0 : 140;
            pattern[2 * k + 1] = count == 1 ? 60 : 35;
        }
        try {
            v.vibrate(android.os.VibrationEffect.createWaveform(pattern, -1));
        } catch (RuntimeException ignored) {
        }
    }

    /**
     * La lumière : un halo au centre, qui se fond dans le noir vers les bords. Aucun texte.
     * Deux doigts ↕ : intensité ; un doigt ↔ : couleur ; pincer / écarter : minuterie (vibrations : une longue
     * = sans fin, 1 courte = 15 min, 2 = 30 min, 3 = 1 h, 4 = 2 h) ; maintenir 2 s : quitter.
     */
    private final class Glow extends View {
        private final float dp;
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private int color = Math.max(0, Math.min(COLORS.length - 1, store.num("nightColor", 0)));
        private int prevColor = color;
        private long colorAt;
        private int level = Math.max(1, Math.min(100, store.num("nightLevel", 12)));   // %
        private int timer = Math.max(0, Math.min(TIMERS.length - 1, store.num("nightTimer", 0)));
        private long started = SystemClock.uptimeMillis();
        private float downX, downY, downLevel, pinchStart, midStart, spreadStart;
        /** Geste à deux doigts : 0 pas encore décidé, 1 glisser (luminosité), 2 pincer (minuterie). */
        private int twoMode;
        private boolean swiping, pinching, holdArmed;
        private final Runnable hold = () -> {
            buzz(2);
            quit();
        };

        Glow(Context c) {
            super(c);
            dp = getResources().getDisplayMetrics().density;
            brightness(level / 100f);
        }

        void showHint() {
            // Rien à l'écran : Retour est simplement ignoré.
        }

        private void save() {
            store.setNum("nightColor", color);
            store.setNum("nightLevel", level);
            store.setNum("nightTimer", timer);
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
            c.drawColor(Color.BLACK);
            // Courbe douce : le bas de l'échelle descend presque jusqu'au noir.
            float lv = level / 100f;
            float k = lv * lv * fade(now);
            float breath = 0.95f + 0.05f * (float) Math.sin(now / 2600.0);
            // Changement de couleur en fondu.
            float ct = Math.min(1f, (now - colorAt) / 600f);
            int base = mix(COLORS[prevColor], COLORS[color], ct);
            // Halo au milieu ; il occupe le centre de l'écran et laisse les bords dans le noir.
            float radius = Math.min(w, h) * 0.62f;
            int core = mix(Color.BLACK, base, Math.min(1f, (0.05f + 0.95f * k) * breath));
            paint.setShader(new RadialGradient(w / 2f, h / 2f, radius,
                    new int[]{core, mix(Color.BLACK, base, (0.05f + 0.95f * k) * 0.55f),
                            mix(Color.BLACK, base, (0.05f + 0.95f * k) * 0.18f), Color.BLACK},
                    new float[]{0f, 0.35f, 0.7f, 1f}, Shader.TileMode.CLAMP));
            c.drawRect(0, 0, w, h, paint);
            paint.setShader(null);
            brightness(Math.max(0.004f, k)); // au plus bas que l'écran permet
            postInvalidateOnAnimation();
        }

        @Override
        public boolean onTouchEvent(MotionEvent e) {
            float x = e.getX(), y = e.getY();
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    downX = x;
                    downY = y;
                    downLevel = level;
                    swiping = false;
                    pinching = false;
                    holdArmed = true;
                    postDelayed(hold, 2000);
                    return true;
                case MotionEvent.ACTION_POINTER_DOWN:
                    if (e.getPointerCount() == 2) {
                        removeCallbacks(hold);
                        pinching = true;
                        swiping = false;
                        twoMode = 0;
                        pinchStart = spread(e);
                        spreadStart = pinchStart;
                        midStart = (e.getY(0) + e.getY(1)) / 2f;
                        downLevel = level;
                    }
                    return true;
                case MotionEvent.ACTION_MOVE: {
                    if (pinching) {
                        if (e.getPointerCount() < 2 || pinchStart <= 0) return true;
                        float mid = (e.getY(0) + e.getY(1)) / 2f;
                        if (twoMode == 0) {
                            // Les deux doigts bougent ensemble : luminosité ; ils s'écartent : minuterie.
                            float dMid = Math.abs(mid - midStart), dSpread = Math.abs(spread(e) - spreadStart);
                            if (dSpread > 36 * dp && dSpread > dMid) twoMode = 2;
                            else if (dMid > 22 * dp) twoMode = 1;
                            else return true;
                        }
                        if (twoMode == 1) {
                            // Deux doigts vers le haut : plus de lumière ; vers le bas : moins.
                            level = (int) Math.max(1, Math.min(100,
                                    downLevel - (mid - midStart) / (getHeight() * 0.5f) * 100));
                            return true;
                        }
                        float ratio = spread(e) / pinchStart;
                        int step = ratio > 1.35f ? 1 : ratio < 0.74f ? -1 : 0;
                        if (step != 0) {
                            int t = Math.max(0, Math.min(TIMERS.length - 1, timer + step));
                            if (t != timer) {
                                timer = t;
                                started = SystemClock.uptimeMillis(); // la durée repart de maintenant
                                buzz(timer);
                            }
                            pinchStart = spread(e);
                        }
                        return true;
                    }
                    float dx = x - downX, dy = y - downY;
                    if (!swiping && Math.hypot(dx, dy) > 18 * dp) {
                        swiping = true;
                        removeCallbacks(hold);
                    }
                    // Un seul doigt ne change pas la lumière (un enfant qui glisse ne la règle pas).
                    return true;
                }
                case MotionEvent.ACTION_UP: {
                    removeCallbacks(hold);
                    float dx = x - downX, dy = y - downY;
                    if (!pinching && swiping && Math.abs(dx) > Math.abs(dy) && Math.abs(dx) > 60 * dp) {
                        prevColor = color;
                        color = (color + (dx < 0 ? 1 : COLORS.length - 1)) % COLORS.length;
                        colorAt = SystemClock.uptimeMillis();
                    }
                    save();
                    return true;
                }
                case MotionEvent.ACTION_CANCEL:
                    removeCallbacks(hold);
                    return true;
            }
            return true;
        }

        private float spread(MotionEvent e) {
            if (e.getPointerCount() < 2) return 0f;
            return (float) Math.hypot(e.getX(0) - e.getX(1), e.getY(0) - e.getY(1));
        }
    }

    private static int mix(int a, int b, float t) {
        t = Math.max(0f, Math.min(1f, t));
        return Color.rgb((int) (Color.red(a) + (Color.red(b) - Color.red(a)) * t),
                (int) (Color.green(a) + (Color.green(b) - Color.green(a)) * t),
                (int) (Color.blue(a) + (Color.blue(b) - Color.blue(a)) * t));
    }
}

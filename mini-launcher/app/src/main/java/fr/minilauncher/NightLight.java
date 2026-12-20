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
        try { // la luminosité du téléphone avant la veilleuse
            savedBright = android.provider.Settings.System.getInt(getContentResolver(),
                    android.provider.Settings.System.SCREEN_BRIGHTNESS);
            savedMode = android.provider.Settings.System.getInt(getContentResolver(),
                    android.provider.Settings.System.SCREEN_BRIGHTNESS_MODE);
        } catch (Exception e) {
            savedBright = -1;
        }
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
                | WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED
                | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS);
        immersive();
        glow = new Glow(this);
        setContentView(glow);
        getWindow().setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(Color.BLACK));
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

    private boolean quitting, released;
    /** Moment où la veilleuse a quitté l'écran (l'accueil revient alors en fondu depuis le noir). */
    static volatile long leftAt = -1;
    /** Luminosité du téléphone avant la veilleuse (valeur et mode), pour la rendre exactement. */
    static int savedBright = -1, savedMode = -1;

    /**
     * Lance la veilleuse. La première fois, si le launcher ne peut pas remettre la luminosité
     * lui-même, on propose de l'autoriser (sinon certains téléphones repartent au maximum).
     */
    static void start(android.app.Activity a) {
        Store st = Store.get(a);
        if (!Brightness.allowed(a) && !st.flag("nightAskedBright", false)) {
            st.setFlag("nightAskedBright", true);
            new android.app.AlertDialog.Builder(a, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                    .setTitle("Luminosité à la sortie")
                    .setMessage("Certains téléphones remettent la luminosité au maximum en quittant la "
                            + "veilleuse. Autorise « Modifier les paramètres système » pour que Mini "
                            + "Launcher remette exactement ta luminosité.")
                    .setPositiveButton("Autoriser", (d, w) -> {
                        try {
                            a.startActivity(new android.content.Intent(android.provider.Settings.ACTION_MANAGE_WRITE_SETTINGS,
                                    android.net.Uri.parse("package:" + a.getPackageName())));
                        } catch (RuntimeException e) {
                            a.startActivity(new android.content.Intent(a, NightLight.class));
                        }
                    })
                    .setNegativeButton("Plus tard", (d, w) -> a.startActivity(new android.content.Intent(a, NightLight.class)))
                    .show();
            return;
        }
        a.startActivity(new android.content.Intent(a, NightLight.class));
    }

    /**
     * Remet la luminosité notée avant la veilleuse (si le launcher en a le droit). On écrit d'abord
     * une valeur voisine puis la vraie : HyperOS ignore une écriture identique à la valeur
     * enregistrée, alors qu'il a remis l'écran sur son propre réglage en quittant la veilleuse.
     */
    static void restoreBrightness(Context c) {
        if (savedBright < 0 || !Brightness.allowed(c)) return;
        try {
            android.content.ContentResolver cr = c.getContentResolver();
            String B = android.provider.Settings.System.SCREEN_BRIGHTNESS;
            String M = android.provider.Settings.System.SCREEN_BRIGHTNESS_MODE;
            android.provider.Settings.System.putInt(cr, M, android.provider.Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL);
            android.provider.Settings.System.putInt(cr, B, savedBright > 1 ? savedBright - 1 : savedBright + 1);
            android.provider.Settings.System.putInt(cr, B, savedBright);
            if (savedMode >= 0) android.provider.Settings.System.putInt(cr, M, savedMode);
        } catch (RuntimeException ignored) {
        }
    }

    @Override
    protected void onPause() {
        super.onPause();
        // Quelle que soit la sortie (maintien, minuterie, bouton Accueil…), l'accueil reprendra
        // depuis un écran noir et s'éclairera lentement : pas d'éblouissement.
        leftAt = SystemClock.uptimeMillis();
    }

    @Override
    protected void onResume() {
        super.onResume();
        leftAt = -1;
    }
    private long quitAt;

    /**
     * Extinction sans éblouissement : la lumière descend jusqu'au noir (l'écran reste noir,
     * l'accueil n'apparaît pas derrière), puis la luminosité du téléphone reprend la main
     * pendant que l'écran est encore noir, et seulement ensuite la veilleuse se ferme.
     */
    void quit() {
        if (quitting) return;
        quitting = true;
        quitAt = SystemClock.uptimeMillis();
        if (glow != null) glow.invalidate();
        new android.os.Handler(android.os.Looper.getMainLooper()).postDelayed(() -> {
            // Écran tout noir : on rend la luminosité au téléphone, le saut éventuel est invisible.
            released = true;
            restoreBrightness(this);
            WindowManager.LayoutParams lp = getWindow().getAttributes();
            lp.screenBrightness = WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE;
            getWindow().setAttributes(lp);
        }, 400);
        new android.os.Handler(android.os.Looper.getMainLooper()).postDelayed(() -> {
            try {
                stopLockTask();
            } catch (RuntimeException ignored) {
            }
            leftAt = SystemClock.uptimeMillis();
            finish();
            overridePendingTransition(0, 0); // l'accueil apparaît noir, puis s'éclaire lentement
        }, 650);
    }

    /** Part de lumière restante pendant l'extinction (1 → 0 en 0,38 s). */
    float exitFactor(long now) {
        if (!quitting) return 1f;
        float t = Math.min(1f, (now - quitAt) / 380f);
        return (1f - t) * (1f - t);
    }

    /** Luminosité de l'écran (0…1), très basse possible pour la nuit. */
    private float lastBright = -1f;

    void brightness(float level) {
        if (released) return; // la luminosité est rendue au téléphone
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
     * Glisser ↕ : intensité ; ↔ : couleur ; tourner deux doigts → : bougie, ← : sans ;
     * pincer / écarter : minuterie (vibrations : une longue
     * = sans fin, 1 courte = 15 min, 2 = 30 min, 3 = 1 h, 4 = 2 h) ; maintenir 1,2 s : quitter.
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
        private final long openedAt = SystemClock.uptimeMillis();
        private float downX, downY, downLevel, pinchStart, angleStart, spreadStart;
        /** Deux doigts : 0 pas encore décidé, 1 pincer (minuterie), 2 tourner (bougie). */
        private int twoMode;
        private boolean candle = store.flag("nightCandle", false);
        private long candleAt;           // bascule de l'effet bougie (fondu)
        // Flamme : intensité qui suit une valeur cible tirée au hasard, plus un léger frisson.
        private float flame = 1f, flameTarget = 1f, wobbleX, wobbleY;
        private long nextFlicker;
        private final java.util.Random rnd = new java.util.Random();
        private boolean swiping, pinching, holdArmed;
        private long lastTapAt;
        private float lastTapX, lastTapY;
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
            ToolWidgets.refreshNight(getContext().getApplicationContext());
            store.setNum("nightLevel", level);
            store.setNum("nightTimer", timer);
            store.setFlag("nightCandle", candle);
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
            // Allumage en fondu depuis le noir (1,5 s).
            float wake = Math.min(1f, (now - openedAt) / 1500f);
            float ex = exitFactor(now) * wake; // extinction et allumage : vraiment noir aux bouts
            float k = lv * lv * fade(now) * wake * wake * exitFactor(now);
            float breath = 0.95f + 0.05f * (float) Math.sin(now / 2600.0);
            // Changement de couleur en fondu.
            float ct = Math.min(1f, (now - colorAt) / 600f);
            int base = mix(COLORS[prevColor], COLORS[color], ct);
            // Effet bougie : la flamme vacille (intensité, un peu plus orangée, le halo bouge à peine).
            float cw = Math.min(1f, (now - candleAt) / 800f);
            float candleMix = candle ? cw : 1f - cw;
            if (candleMix > 0f) {
                if (now >= nextFlicker) {
                    flameTarget = 0.78f + rnd.nextFloat() * 0.27f;
                    if (rnd.nextFloat() < 0.07f) flameTarget = 0.62f; // petit coup de vent
                    nextFlicker = now + 60 + rnd.nextInt(140);
                }
                flame += (flameTarget - flame) * 0.18f;
                wobbleX += ((rnd.nextFloat() - 0.5f) * 10 * dp - wobbleX) * 0.08f;
                wobbleY += ((rnd.nextFloat() - 0.5f) * 8 * dp - wobbleY) * 0.08f;
                breath *= 1f + (flame - 1f) * candleMix;
                base = mix(base, 0xFFFF8A2E, 0.35f * candleMix);
            }
            // Halo au milieu ; il occupe le centre de l'écran et laisse les bords dans le noir.
            float radius = Math.min(w, h) * 0.62f * (1f + (flame - 1f) * 0.12f * candleMix);
            int core = mix(Color.BLACK, base, Math.min(1f, (0.05f * ex + 0.95f * k) * breath));
            paint.setShader(new RadialGradient(w / 2f + wobbleX * candleMix, h / 2f + wobbleY * candleMix, radius,
                    new int[]{core, mix(Color.BLACK, base, (0.05f * ex + 0.95f * k) * 0.55f),
                            mix(Color.BLACK, base, (0.05f * ex + 0.95f * k) * 0.18f), Color.BLACK},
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
                    postDelayed(hold, 1200);
                    return true;
                case MotionEvent.ACTION_POINTER_DOWN:
                    if (e.getPointerCount() == 2) {
                        removeCallbacks(hold);
                        pinching = true;
                        swiping = false;
                        twoMode = 0;
                        pinchStart = spread(e);
                        spreadStart = pinchStart;
                        angleStart = angle(e);
                    }
                    return true;
                case MotionEvent.ACTION_MOVE: {
                    if (pinching) {
                        if (e.getPointerCount() < 2 || pinchStart <= 0) return true;
                        if (twoMode == 0) {
                            // Tourner les deux doigts : effet bougie ; les écarter ou pincer : minuterie.
                            float turn = turn(angle(e) - angleStart);
                            float grow = Math.abs(spread(e) - spreadStart);
                            if (Math.abs(turn) > 30f) {
                                twoMode = 2;
                                boolean on = turn > 0; // sens des aiguilles d'une montre : allumer
                                if (on != candle) {
                                    candle = on;
                                    candleAt = SystemClock.uptimeMillis();
                                    save();
                                }
                                buzz(on ? 2 : 1);
                                return true;
                            }
                            if (grow > 40 * dp) twoMode = 1;
                            else return true;
                        }
                        if (twoMode == 2) return true;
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
                    if (swiping && Math.abs(dy) >= Math.abs(dx)) {
                        level = (int) Math.max(1, Math.min(100, downLevel - dy / (getHeight() * 0.6f) * 100));
                    }
                    return true;
                }
                case MotionEvent.ACTION_UP: {
                    removeCallbacks(hold);
                    float dx = x - downX, dy = y - downY;
                    // Double tap sur la lumière : la veilleuse s'éteint (comme le maintien).
                    if (!pinching && !swiping && e.getEventTime() - e.getDownTime() < 300) {
                        float r = Math.min(getWidth(), getHeight()) * 0.62f * 0.6f;
                        boolean onLight = Math.hypot(x - getWidth() / 2f, y - getHeight() / 2f) < r;
                        long now = e.getEventTime();
                        if (onLight && now - lastTapAt < 380 && Math.hypot(x - lastTapX, y - lastTapY) < 90 * dp) {
                            lastTapAt = 0;
                            buzz(2);
                            quit();
                            return true;
                        }
                        lastTapAt = onLight ? now : 0;
                        lastTapX = x;
                        lastTapY = y;
                    }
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

        /** Angle (en degrés) de la ligne qui relie les deux doigts. */
        private float angle(MotionEvent e) {
            if (e.getPointerCount() < 2) return 0f;
            return (float) Math.toDegrees(Math.atan2(e.getY(1) - e.getY(0), e.getX(1) - e.getX(0)));
        }

        /** Écart d'angle ramené entre -180 et 180 (positif : sens des aiguilles d'une montre). */
        private float turn(float d) {
            while (d > 180f) d -= 360f;
            while (d < -180f) d += 360f;
            return d;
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

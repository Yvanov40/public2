package fr.minilauncher;

import android.app.Activity;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.os.Bundle;
import android.util.DisplayMetrics;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.util.Locale;

/**
 * Accessoires : un mètre (règle à l'échelle réelle de l'écran, avec deux lignes à placer) et un
 * niveau à bulle (bulle ronde quand le téléphone est à plat, tube et horizon quand il est sur la
 * tranche). On passe de l'un à l'autre avec la pilule du bas.
 */
public final class Tools extends Activity {

    static final String EXTRA_TOOL = "tool";
    static final String RULER = "ruler", LEVEL = "level";
    private static final int GREEN = 0xFF34D399;
    private static final float CARD_MM = 85.60f; // carte bancaire, côté long

    private Store store;
    private float dp;
    private int accent;
    private FrameLayout stage;
    private Ruler ruler;
    private Level level;
    private TextView tabRuler, tabLevel, chip;
    private boolean onLevel;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        store = Store.get(this);
        dp = getResources().getDisplayMetrics().density;
        accent = store.accent();
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        getWindow().getAttributes().layoutInDisplayCutoutMode =
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
        getWindow().setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(0xFF0B0D12));
        immersive();

        FrameLayout root = new FrameLayout(this);
        stage = new FrameLayout(this);
        root.addView(stage, new FrameLayout.LayoutParams(-1, -1));
        ruler = new Ruler(this);
        level = new Level(this);
        stage.addView(ruler, new FrameLayout.LayoutParams(-1, -1));
        stage.addView(level, new FrameLayout.LayoutParams(-1, -1));

        LinearLayout bottom = new LinearLayout(this);
        bottom.setOrientation(LinearLayout.VERTICAL);
        bottom.setGravity(Gravity.CENTER_HORIZONTAL);
        chip = new TextView(this);
        chip.setTextColor(0xCCFFFFFF);
        chip.setTextSize(13);
        chip.setPadding(px(16), px(8), px(16), px(8));
        chip.setBackground(pill(0x22FFFFFF, 0));
        chip.setOnClickListener(v -> onChip());
        chip.setOnLongClickListener(v -> onChipLong());
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(-2, -2);
        clp.bottomMargin = px(12);
        bottom.addView(chip, clp);

        LinearLayout tabs = new LinearLayout(this);
        tabs.setBackground(pill(0x1AFFFFFF, 0x22FFFFFF));
        tabs.setPadding(px(4), px(4), px(4), px(4));
        tabRuler = tab("Mètre", false);
        tabLevel = tab("Niveau", true);
        tabs.addView(tabRuler);
        tabs.addView(tabLevel);
        bottom.addView(tabs);
        FrameLayout.LayoutParams blp = new FrameLayout.LayoutParams(-2, -2,
                Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        blp.bottomMargin = px(28);
        root.addView(bottom, blp);
        setContentView(root);

        show(LEVEL.equals(getIntent().getStringExtra(EXTRA_TOOL))
                || (getIntent().getStringExtra(EXTRA_TOOL) == null && store.flag("toolLevel", false)), false);
    }

    private TextView tab(String text, boolean isLevel) {
        TextView t = new TextView(this);
        t.setText(text);
        t.setTextSize(15);
        t.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        t.setGravity(Gravity.CENTER);
        t.setPadding(px(22), px(10), px(22), px(10));
        t.setOnClickListener(v -> {
            if (onLevel != isLevel) {
                Haptics.play(v, HapticFeedbackConstants.CLOCK_TICK);
                show(isLevel, true);
            }
        });
        return t;
    }

    private GradientDrawable pill(int fill, int stroke) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(fill);
        g.setCornerRadius(px(40));
        if (stroke != 0) g.setStroke(Math.max(1, px(1)), stroke);
        return g;
    }

    private void show(boolean levelTool, boolean animate) {
        onLevel = levelTool;
        store.setFlag("toolLevel", levelTool);
        View in = levelTool ? level : ruler, out = levelTool ? ruler : level;
        in.setVisibility(View.VISIBLE);
        if (animate) {
            in.setAlpha(0f);
            in.setScaleX(0.96f);
            in.setScaleY(0.96f);
            in.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(260).withLayer().start();
            out.animate().alpha(0f).setDuration(180).withLayer()
                    .withEndAction(() -> out.setVisibility(View.GONE)).start();
        } else {
            in.setAlpha(1f);
            out.setVisibility(View.GONE);
        }
        tabRuler.setBackground(levelTool ? null : pill(accent, 0));
        tabLevel.setBackground(levelTool ? pill(accent, 0) : null);
        tabRuler.setTextColor(levelTool ? 0x99FFFFFF : Color.WHITE);
        tabLevel.setTextColor(levelTool ? Color.WHITE : 0x99FFFFFF);
        if (levelTool) level.start();
        else level.stop();
        updateChip();
    }

    private void updateChip() {
        if (onLevel) chip.setText("Zéro ici  ·  appui long : réinitialiser");
        else chip.setText(ruler.calibrating ? "Valider la calibration" : "Calibrer avec une carte");
    }

    private void onChip() {
        Haptics.play(chip, HapticFeedbackConstants.CLOCK_TICK);
        if (onLevel) {
            level.zero();
            Toast.makeText(this, "Zéro réglé sur cette position", Toast.LENGTH_SHORT).show();
        } else if (ruler.calibrating) {
            ruler.finishCalibration();
            Toast.makeText(this, "Mètre calibré", Toast.LENGTH_SHORT).show();
        } else {
            ruler.startCalibration();
        }
        updateChip();
    }

    private boolean onChipLong() {
        Haptics.play(chip, HapticFeedbackConstants.LONG_PRESS);
        if (onLevel) {
            level.resetZero();
            Toast.makeText(this, "Zéro d'usine", Toast.LENGTH_SHORT).show();
        } else {
            ruler.resetCalibration();
            Toast.makeText(this, "Calibration d'usine", Toast.LENGTH_SHORT).show();
        }
        updateChip();
        return true;
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (onLevel) level.start();
    }

    @Override
    protected void onPause() {
        super.onPause();
        level.stop();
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

    private int px(float v) {
        return Math.round(v * dp);
    }

    private static String fmt(String pattern, Object... args) {
        return String.format(Locale.FRANCE, pattern, args);
    }

    // =================================================================== mètre

    /**
     * Règle à l'échelle réelle : centimètres sur le bord gauche, pouces sur le bord droit, le zéro
     * suit la ligne du haut. On mesure l'écart entre les deux lignes, qu'on fait glisser.
     */
    private final class Ruler extends View {
        final Paint tick = new Paint(Paint.ANTI_ALIAS_FLAG);
        final Paint label = new Paint(Paint.ANTI_ALIAS_FLAG);
        final Paint line = new Paint(Paint.ANTI_ALIAS_FLAG);
        final Paint big = new Paint(Paint.ANTI_ALIAS_FLAG);
        final Paint small = new Paint(Paint.ANTI_ALIAS_FLAG);
        final Paint fill = new Paint();
        final Paint knob = new Paint(Paint.ANTI_ALIAS_FLAG);
        final RectF r = new RectF();
        float yA = -1, yB, grabOffset;
        int dragging = -1, lastMm = Integer.MIN_VALUE;
        boolean calibrating;
        float calibBefore;

        Ruler(Context c) {
            super(c);
            tick.setColor(0xD9FFFFFF);
            tick.setStrokeWidth(Math.max(1f, dp * 0.9f));
            label.setColor(0xCCFFFFFF);
            label.setTextSize(13 * dp);
            label.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
            line.setColor(accent);
            line.setStrokeWidth(2 * dp);
            big.setColor(Color.WHITE);
            big.setTextSize(56 * dp);
            big.setTextAlign(Paint.Align.CENTER);
            big.setTypeface(Typeface.create("sans-serif-light", Typeface.NORMAL));
            small.setColor(0x99FFFFFF);
            small.setTextSize(15 * dp);
            small.setTextAlign(Paint.Align.CENTER);
            knob.setColor(accent);
        }

        /** Pixels par millimètre, dans la hauteur de l'écran (calibration comprise). */
        float pxPerMm() {
            DisplayMetrics m = getResources().getDisplayMetrics();
            return m.ydpi / 25.4f * calib();
        }

        float calib() {
            return store.num("rulerCal", 10000) / 10000f;
        }

        float mm() {
            return Math.abs(yB - yA) / pxPerMm();
        }

        void startCalibration() {
            calibrating = true;
            calibBefore = calib();
            yB = yA + CARD_MM * pxPerMm();
            clampLines();
            invalidate();
        }

        void finishCalibration() {
            calibrating = false;
            float ratio = Math.abs(yB - yA) / (CARD_MM * pxPerMm());
            float cal = Math.max(0.7f, Math.min(1.3f, calibBefore * ratio));
            store.setNum("rulerCal", Math.round(cal * 10000));
            invalidate();
        }

        void resetCalibration() {
            calibrating = false;
            store.setNum("rulerCal", 10000);
            invalidate();
        }

        void clampLines() {
            float max = getHeight() - 1;
            yA = Math.max(0, Math.min(max, yA));
            yB = Math.max(0, Math.min(max, yB));
        }

        @Override
        protected void onSizeChanged(int w, int h, int ow, int oh) {
            if (yA < 0) {
                yA = 10 * pxPerMm();
                yB = yA + 50 * pxPerMm();
                clampLines();
            }
        }

        @Override
        protected void onDraw(Canvas c) {
            int w = getWidth(), h = getHeight();
            float ppm = pxPerMm();
            float top = Math.min(yA, yB), bot = Math.max(yA, yB);

            // Zone mesurée : un voile de la couleur d'accent qui s'estompe vers le centre.
            fill.setShader(new LinearGradient(0, 0, w, 0,
                    new int[]{Color.argb(70, Color.red(accent), Color.green(accent), Color.blue(accent)),
                            Color.argb(18, Color.red(accent), Color.green(accent), Color.blue(accent)),
                            Color.argb(70, Color.red(accent), Color.green(accent), Color.blue(accent))},
                    null, Shader.TileMode.CLAMP));
            c.drawRect(0, top, w, bot, fill);

            // Centimètres, bord gauche : le zéro est sur la ligne du haut.
            label.setTextAlign(Paint.Align.LEFT);
            for (int i = (int) Math.floor(-top / ppm); ; i++) {
                float y = top + i * ppm;
                if (y > h) break;
                if (y < 0) continue;
                float len = i % 10 == 0 ? 30 * dp : i % 5 == 0 ? 20 * dp : 11 * dp;
                tick.setAlpha(y >= top && y <= bot ? 255 : 150);
                c.drawLine(0, y, len, y, tick);
                if (i % 10 == 0 && i != 0) c.drawText(String.valueOf(i / 10), 36 * dp, y + 5 * dp, label);
            }
            // Pouces, bord droit (seizièmes).
            float ppi = ppm * 25.4f;
            label.setTextAlign(Paint.Align.RIGHT);
            for (int i = (int) Math.floor(-top / (ppi / 16)); ; i++) {
                float y = top + i * ppi / 16;
                if (y > h) break;
                if (y < 0) continue;
                float len = i % 16 == 0 ? 30 * dp : i % 8 == 0 ? 22 * dp : i % 4 == 0 ? 15 * dp : i % 2 == 0 ? 10 * dp : 6 * dp;
                tick.setAlpha(y >= top && y <= bot ? 255 : 150);
                c.drawLine(w - len, y, w, y, tick);
                if (i % 16 == 0 && i != 0) c.drawText(i / 16 + "\"", w - 36 * dp, y + 5 * dp, label);
            }

            // Les deux lignes, avec leur poignée.
            drawLine(c, yA, dragging == 0, w);
            drawLine(c, yB, dragging == 1, w);

            // Lecture.
            float mm = mm();
            float ry = h - 150 * dp;
            if (calibrating) {
                small.setColor(0xDDFFFFFF);
                c.drawText("Pose une carte bancaire, côté long,", w / 2f, ry - 40 * dp, small);
                c.drawText("entre les lignes, et ajuste-les à ses bords", w / 2f, ry - 18 * dp, small);
                small.setColor(0x99FFFFFF);
            } else {
                c.drawText(mm >= 10 ? fmt("%.1f cm", mm / 10f) : fmt("%.1f mm", mm), w / 2f, ry - 20 * dp, big);
                c.drawText(fmt("%.1f mm  ·  %.2f in", mm, mm / 25.4f), w / 2f, ry + 6 * dp, small);
            }
        }

        void drawLine(Canvas c, float y, boolean active, int w) {
            line.setStrokeWidth((active ? 3f : 2f) * dp);
            c.drawLine(0, y, w, y, line);
            float kw = (active ? 52 : 44) * dp, kh = (active ? 26 : 22) * dp;
            r.set(w / 2f - kw / 2, y - kh / 2, w / 2f + kw / 2, y + kh / 2);
            knob.setColor(accent);
            c.drawRoundRect(r, kh / 2, kh / 2, knob);
            knob.setColor(0xCCFFFFFF);
            for (int i = -1; i <= 1; i++) {
                c.drawCircle(w / 2f + i * 8 * dp, y, 1.8f * dp, knob);
            }
        }

        @Override
        public boolean onTouchEvent(MotionEvent e) {
            float y = e.getY();
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    dragging = Math.abs(y - yA) <= Math.abs(y - yB) ? 0 : 1;
                    grabOffset = (dragging == 0 ? yA : yB) - y;
                    if (Math.abs(grabOffset) > 60 * dp) grabOffset = 0; // loin : la ligne saute au doigt
                    lastMm = (int) Math.floor(mm());
                    moveTo(y);
                    Haptics.play(this, HapticFeedbackConstants.CLOCK_TICK);
                    return true;
                case MotionEvent.ACTION_MOVE:
                    if (dragging >= 0) moveTo(y);
                    return true;
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    dragging = -1;
                    invalidate();
                    return true;
                default:
                    return true;
            }
        }

        void moveTo(float y) {
            if (dragging == 0) yA = y + grabOffset;
            else yB = y + grabOffset;
            clampLines();
            int mm = (int) Math.floor(mm());
            if (mm != lastMm) {
                if (mm / 10 != lastMm / 10 || mm % 10 == 0) Haptics.play(this, HapticFeedbackConstants.CLOCK_TICK);
                else performHapticFeedback(HapticFeedbackConstants.TEXT_HANDLE_MOVE);
                lastMm = mm;
            }
            invalidate();
        }
    }

    // ============================================================ niveau à bulle

    /**
     * À plat : bulle ronde (inclinaison sur deux axes). Sur la tranche : un horizon qui reste
     * vraiment horizontal, un tube à bulle et l'angle d'écart au plus proche quart de tour.
     * Vert et petite vibration quand c'est d'aplomb.
     */
    private final class Level extends View implements SensorEventListener {
        final Paint ring = new Paint(Paint.ANTI_ALIAS_FLAG);
        final Paint bubble = new Paint(Paint.ANTI_ALIAS_FLAG);
        final Paint big = new Paint(Paint.ANTI_ALIAS_FLAG);
        final Paint small = new Paint(Paint.ANTI_ALIAS_FLAG);
        final Paint water = new Paint(Paint.ANTI_ALIAS_FLAG);
        final RectF r = new RectF();
        float gx, gy, gz = 9.81f;
        boolean has, flat = true, wasLevel, listening, frozen;
        float levelMix; // 0 → accent, 1 → vert, adouci

        Level(Context c) {
            super(c);
            ring.setStyle(Paint.Style.STROKE);
            big.setColor(Color.WHITE);
            big.setTextSize(64 * dp);
            big.setTextAlign(Paint.Align.CENTER);
            big.setTypeface(Typeface.create("sans-serif-light", Typeface.NORMAL));
            small.setColor(0x99FFFFFF);
            small.setTextSize(15 * dp);
            small.setTextAlign(Paint.Align.CENTER);
        }

        void start() {
            if (listening) return;
            SensorManager sm = getContext().getSystemService(SensorManager.class);
            Sensor s = sm == null ? null : sm.getDefaultSensor(Sensor.TYPE_ACCELEROMETER);
            if (s == null) return;
            listening = sm.registerListener(this, s, SensorManager.SENSOR_DELAY_GAME);
        }

        void stop() {
            if (!listening) return;
            SensorManager sm = getContext().getSystemService(SensorManager.class);
            if (sm != null) sm.unregisterListener(this);
            listening = false;
        }

        @Override
        public void onSensorChanged(SensorEvent e) {
            if (frozen) return; // mesure figée : on la garde pour la lire tranquillement
            float k = has ? 0.12f : 1f;
            gx += (e.values[0] - gx) * k;
            gy += (e.values[1] - gy) * k;
            gz += (e.values[2] - gz) * k;
            has = true;
            float n = (float) Math.sqrt(gx * gx + gy * gy + gz * gz);
            if (n < 1f) return;
            float z = Math.abs(gz) / n;
            if (flat && z < 0.70f) flat = false;
            else if (!flat && z > 0.80f) flat = true;
            invalidate();
        }

        @Override
        public void onAccuracyChanged(Sensor sensor, int accuracy) {
        }

        /** Toucher l'écran fige la mesure (pratique quand on ne voit pas l'écran), et la relâche. */
        @Override
        public boolean onTouchEvent(MotionEvent e) {
            if (e.getActionMasked() == MotionEvent.ACTION_UP && has) {
                frozen = !frozen;
                Haptics.play(this, frozen ? HapticFeedbackConstants.LONG_PRESS : HapticFeedbackConstants.CLOCK_TICK);
                animate().cancel();
                setScaleX(0.985f);
                setScaleY(0.985f);
                animate().scaleX(1f).scaleY(1f).setDuration(220).start();
                invalidate();
            }
            return true;
        }

        /** Bandeau du haut : consigne, ou « figé » bien visible. */
        void drawState(Canvas c, float cx, float y) {
            if (frozen) {
                String t = "❚❚  FIGÉ · touche pour reprendre";
                float tw = small.measureText(t);
                r.set(cx - tw / 2 - 16 * dp, y - 22 * dp, cx + tw / 2 + 16 * dp, y + 10 * dp);
                water.setShader(null);
                water.setColor(0x33FFFFFF);
                c.drawRoundRect(r, 16 * dp, 16 * dp, water);
                small.setColor(Color.WHITE);
                c.drawText(t, cx, y, small);
                small.setColor(0x99FFFFFF);
            } else {
                small.setColor(0x66FFFFFF);
                c.drawText("Touche l'écran pour figer la mesure", cx, y, small);
                small.setColor(0x99FFFFFF);
            }
        }

        float tiltX() {
            return (float) Math.toDegrees(Math.atan2(gx, Math.abs(gz))) - store.num("lvlX", 0) / 100f;
        }

        float tiltY() {
            return (float) Math.toDegrees(Math.atan2(gy, Math.abs(gz))) - store.num("lvlY", 0) / 100f;
        }

        float roll() {
            return (float) Math.toDegrees(Math.atan2(gx, gy));
        }

        float snap() {
            return Math.round(roll() / 90f) * 90f;
        }

        float dev() {
            return roll() - snap() - store.num("lvlT", 0) / 100f;
        }

        void zero() {
            if (flat) {
                store.setNum("lvlX", Math.round((float) Math.toDegrees(Math.atan2(gx, Math.abs(gz))) * 100));
                store.setNum("lvlY", Math.round((float) Math.toDegrees(Math.atan2(gy, Math.abs(gz))) * 100));
            } else {
                store.setNum("lvlT", Math.round((roll() - snap()) * 100));
            }
            invalidate();
        }

        void resetZero() {
            store.setNum("lvlX", 0);
            store.setNum("lvlY", 0);
            store.setNum("lvlT", 0);
            invalidate();
        }

        int mixColor() {
            return blend(accent, GREEN, levelMix);
        }

        void settle(boolean isLevel) {
            levelMix += ((isLevel ? 1f : 0f) - levelMix) * 0.25f;
            if (isLevel && !wasLevel && !frozen) Haptics.play(this, HapticFeedbackConstants.CONFIRM);
            if (isLevel) wasLevel = true;
            else if (Math.abs(flat ? Math.hypot(tiltX(), tiltY()) : dev()) > 0.6) wasLevel = false;
        }

        @Override
        protected void onDraw(Canvas c) {
            if (!has) {
                c.drawText("Capteur indisponible", getWidth() / 2f, getHeight() / 2f, small);
                return;
            }
            if (flat) drawFlat(c);
            else drawEdge(c);
            if (Math.abs(levelMix - (wasLevel ? 1 : 0)) > 0.01f) postInvalidateOnAnimation();
        }

        void drawFlat(Canvas c) {
            int w = getWidth(), h = getHeight();
            float cx = w / 2f, cy = h * 0.44f, R = Math.min(w, h) * 0.40f;
            float tx = tiltX(), ty = tiltY();
            float t = (float) Math.hypot(tx, ty);
            settle(t < 0.3f);
            int col = mixColor();

            // Fond du « verre » : un dégradé radial léger.
            water.setShader(new RadialGradient(cx, cy, R, new int[]{withAlpha(col, 40), withAlpha(col, 8)},
                    null, Shader.TileMode.CLAMP));
            c.drawCircle(cx, cy, R, water);
            ring.setColor(withAlpha(Color.WHITE, 60));
            ring.setStrokeWidth(1 * dp);
            for (int i = 1; i <= 3; i++) c.drawCircle(cx, cy, R * i / 3f, ring);
            c.drawLine(cx - R, cy, cx + R, cy, ring);
            c.drawLine(cx, cy - R, cx, cy + R, ring);
            ring.setColor(col);
            ring.setStrokeWidth(2 * dp);
            float br = 30 * dp;
            c.drawCircle(cx, cy, br + 4 * dp, ring); // cible : la bulle y entre quand c'est plat

            // La bulle monte du côté haut ; 10° = bord du cercle.
            float bx = tx / 10f, by = -ty / 10f;
            float m = (float) Math.hypot(bx, by);
            if (m > 1) {
                bx /= m;
                by /= m;
            }
            float px = cx + bx * (R - br), py = cy + by * (R - br);
            drawBubble(c, px, py, br, col);

            c.drawText(fmt("%.1f°", t), cx, cy + R + 84 * dp, big);
            c.drawText(fmt("↔ %.1f°   ↕ %.1f°", tx, ty), cx, cy + R + 112 * dp, small);
            drawState(c, cx, cy - R - 36 * dp);
        }

        void drawEdge(Canvas c) {
            int w = getWidth(), h = getHeight();
            float cx = w / 2f, cy = h / 2f;
            float roll = roll(), snap = snap(), d = dev();
            settle(Math.abs(d) < 0.2f);
            int col = mixColor();
            float diag = (float) Math.hypot(w, h);

            // Horizon : il reste vraiment horizontal, l'eau en dessous.
            c.save();
            c.rotate(roll - store.num("lvlT", 0) / 100f, cx, cy);
            water.setShader(new LinearGradient(0, cy, 0, cy + diag / 2,
                    withAlpha(col, 70), withAlpha(col, 15), Shader.TileMode.CLAMP));
            c.drawRect(cx - diag, cy, cx + diag, cy + diag, water);
            ring.setColor(col);
            ring.setStrokeWidth(2 * dp);
            c.drawLine(cx - diag, cy, cx + diag, cy, ring);
            c.restore();

            // Tube et chiffres, posés droit dans le sens où l'on tient le téléphone.
            c.save();
            c.rotate(snap, cx, cy);
            boolean landscape = Math.abs(snap) % 180 == 90;
            float span = (landscape ? h : w) * 0.36f, tubeH = 34 * dp;
            float ty = cy - 120 * dp;
            r.set(cx - span, ty - tubeH / 2, cx + span, ty + tubeH / 2);
            water.setShader(new LinearGradient(0, r.top, 0, r.bottom,
                    withAlpha(col, 90), withAlpha(col, 30), Shader.TileMode.CLAMP));
            c.drawRoundRect(r, tubeH / 2, tubeH / 2, water);
            ring.setColor(withAlpha(Color.WHITE, 90));
            ring.setStrokeWidth(1.2f * dp);
            c.drawRoundRect(r, tubeH / 2, tubeH / 2, ring);
            float gap = 22 * dp;
            c.drawLine(cx - gap, r.top - 6 * dp, cx - gap, r.bottom + 6 * dp, ring);
            c.drawLine(cx + gap, r.top - 6 * dp, cx + gap, r.bottom + 6 * dp, ring);
            float b = Math.max(-1f, Math.min(1f, d / 8f));
            float bw = 18 * dp;
            drawBubble(c, cx + b * (span - tubeH / 2 - bw / 2), ty, tubeH / 2 - 4 * dp, col);

            c.drawText(fmt("%.1f°", Math.abs(d)), cx, cy + 110 * dp, big);
            c.drawText(Math.abs(d) < 0.2f ? "D'aplomb" : d > 0 ? "Monte à droite" : "Monte à gauche",
                    cx, cy + 140 * dp, small);
            drawState(c, cx, ty - 70 * dp);
            c.restore();
        }

        void drawBubble(Canvas c, float x, float y, float rad, int col) {
            bubble.setShader(new RadialGradient(x - rad * 0.35f, y - rad * 0.4f, rad * 1.3f,
                    new int[]{0xFFFFFFFF, blend(Color.WHITE, col, 0.55f), withAlpha(col, 200)},
                    new float[]{0f, 0.45f, 1f}, Shader.TileMode.CLAMP));
            c.drawCircle(x, y, rad, bubble);
        }
    }

    static int withAlpha(int color, int a) {
        return (color & 0x00FFFFFF) | (a << 24);
    }

    static int blend(int a, int b, float t) {
        t = Math.max(0f, Math.min(1f, t));
        return Color.rgb(
                Math.round(Color.red(a) + (Color.red(b) - Color.red(a)) * t),
                Math.round(Color.green(a) + (Color.green(b) - Color.green(a)) * t),
                Math.round(Color.blue(a) + (Color.blue(b) - Color.blue(a)) * t));
    }
}

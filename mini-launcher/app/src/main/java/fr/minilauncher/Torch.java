package fr.minilauncher;

import android.app.Activity;
import android.app.Dialog;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraManager;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.Toast;

/**
 * Lampe torche à intensité réglable (Android 13+, si le téléphone le permet) : une grande
 * capsule de verre qu'on remplit de lumière en glissant, des rayons qui s'intensifient, un bouton
 * d'allumage. Sur les téléphones sans réglage, la lampe s'allume et s'éteint simplement.
 */
final class Torch {

    private static boolean on, listening, known;
    private static String camId;
    private static Context app;
    private static int max = 1;

    private Torch() {
    }

    private static CameraManager cm(Context c) {
        return c.getSystemService(CameraManager.class);
    }

    /** Trouve la lampe et son intensité maximale ; false s'il n'y en a pas. */
    private static boolean init(Context c) {
        if (app == null) app = c.getApplicationContext();
        CameraManager cm = cm(c);
        if (cm == null) return false;
        try {
            if (!listening) {
                listening = true;
                cm.registerTorchCallback(new CameraManager.TorchCallback() {
                    @Override
                    public void onTorchModeChanged(String id, boolean enabled) {
                        if (id.equals(camId)) {
                            boolean changed = !known || on != enabled;
                            on = enabled;
                            known = true;
                            if (changed && app != null) ToolWidgets.refreshTorch(app);
                        }
                    }
                }, new Handler(Looper.getMainLooper()));
            }
            if (camId != null) return true;
            for (String id : cm.getCameraIdList()) {
                CameraCharacteristics ch = cm.getCameraCharacteristics(id);
                if (Boolean.TRUE.equals(ch.get(CameraCharacteristics.FLASH_INFO_AVAILABLE))) {
                    camId = id;
                    if (Build.VERSION.SDK_INT >= 33) {
                        Integer m = ch.get(CameraCharacteristics.FLASH_INFO_STRENGTH_MAXIMUM_LEVEL);
                        max = m == null ? 1 : m;
                    }
                    return true;
                }
            }
        } catch (Exception ignored) {
        }
        return false;
    }

    static boolean adjustable(Context c) {
        return init(c) && max > 1;
    }

    private static int savedLevel(Context c) {
        int pct = Math.max(1, Store.get(c).num("torchLevel", 60));
        return Math.max(1, Math.round(max * pct / 100f));
    }

    private static void set(Context c, boolean wanted, int level) {
        CameraManager cm = cm(c);
        if (cm == null || camId == null) return;
        try {
            if (wanted && max > 1 && Build.VERSION.SDK_INT >= 33) {
                cm.turnOnTorchWithStrengthLevel(camId, Math.max(1, Math.min(max, level)));
            } else {
                cm.setTorchMode(camId, wanted);
            }
            on = wanted;
            known = true;
            ToolWidgets.refreshTorch(c.getApplicationContext());
        } catch (Exception e) {
            Toast.makeText(c, "Lampe indisponible pour le moment", Toast.LENGTH_SHORT).show();
        }
    }

    static boolean isOn() {
        return on;
    }

    /** Toucher le widget : allume (intensité mémorisée) ou éteint, sans ouvrir de fenêtre. */
    static void widgetToggle(Context c) {
        if (!init(c)) {
            Toast.makeText(c, "Pas de lampe sur ce téléphone", Toast.LENGTH_SHORT).show();
            return;
        }
        Runnable flip = () -> set(c, !on, savedLevel(c));
        // Premier appel : l'état réel de la lampe arrive par le rappel, on l'attend un instant.
        if (known) flip.run();
        else new Handler(Looper.getMainLooper()).postDelayed(flip, 250);
    }

    /**
     * L'action « Lampe torche » : éteinte, elle s'allume à l'intensité choisie la dernière fois et
     * le réglage apparaît ; allumée, elle s'éteint tout de suite.
     */
    static void toggle(Activity a) {
        if (!init(a)) {
            Toast.makeText(a, "Pas de lampe sur ce téléphone", Toast.LENGTH_SHORT).show();
            return;
        }
        if (on) {
            set(a, false, 0);
            return;
        }
        set(a, true, savedLevel(a));
        if (max > 1) show(a, true);
    }

    /** Le réglage d'intensité (autoClose : se range seul s'il n'est pas touché). */
    static void show(Activity a, boolean autoClose) {
        if (!init(a)) {
            Toast.makeText(a, "Pas de lampe sur ce téléphone", Toast.LENGTH_SHORT).show();
            return;
        }
        if (max <= 1) {
            set(a, !on, 1);
            Toast.makeText(a, "Ce téléphone ne permet pas de régler l'intensité de la lampe",
                    Toast.LENGTH_LONG).show();
            return;
        }
        Dialog d = new Dialog(a, android.R.style.Theme_Translucent_NoTitleBar_Fullscreen);
        d.requestWindowFeature(Window.FEATURE_NO_TITLE);
        Panel p = new Panel(a, d);
        d.setContentView(p, new ViewGroup.LayoutParams(-1, -1));
        d.show();
        p.enter();
        if (autoClose) p.postDelayed(() -> {
            if (!p.touched && d.isShowing()) p.leave();
        }, 3200);
    }

    /**
     * Molette : on fait tourner un grand cercle (deux tours pour aller de 0 à 100 %, donc un geste
     * hésitant ne change presque rien), et « − » / « + » ajustent à l'unité (maintenir : en continu).
     */
    private static final class Panel extends View {
        private static final float DEG_PER_PCT = 7.2f; // 2 tours = 100 %
        private final Dialog dialog;
        private final float dp;
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint text = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF oval = new RectF();
        private float cx, cy, ring;
        private float minusX, plusX, btnY, powerY;
        private int pct;          // 0 = éteinte
        private float shownPct;   // affiché, suit pct en douceur
        private float accum;      // rotation accumulée non encore convertie en %
        private float lastAng;
        private long enterAt, lastTick;
        boolean touched;
        private boolean dragging, leaving;
        private int repeatDir;
        private final Runnable repeat = new Runnable() {
            @Override
            public void run() {
                if (repeatDir == 0) return;
                step(repeatDir);
                postDelayed(this, 70);
            }
        };

        Panel(Context c, Dialog d) {
            super(c);
            dialog = d;
            dp = getResources().getDisplayMetrics().density;
            text.setColor(Color.WHITE);
            text.setTextAlign(Paint.Align.CENTER);
            pct = on ? Store.get(c).num("torchLevel", 60) : 0;
            shownPct = pct;
        }

        void enter() {
            enterAt = SystemClock.uptimeMillis();
            setAlpha(0f);
            animate().alpha(1f).setDuration(220).start();
            Haptics.play(this, HapticFeedbackConstants.VIRTUAL_KEY);
        }

        void leave() {
            if (leaving) return;
            leaving = true;
            repeatDir = 0;
            animate().alpha(0f).setDuration(200).withEndAction(dialog::dismiss).start();
        }

        private void layout() {
            int w = getWidth(), h = getHeight();
            cx = w / 2f;
            cy = h * 0.44f;
            ring = Math.min(w * 0.36f, h * 0.24f);
            btnY = cy + ring + 70 * dp;
            minusX = cx - ring * 0.95f;
            plusX = cx + ring * 0.95f;
            powerY = btnY;
        }

        /** Applique un pourcentage (0 = éteinte) à la lampe, avec un cran sous le doigt. */
        private void setPct(int p) {
            p = Math.max(0, Math.min(100, p));
            if (p == pct) return;
            int before = pct;
            pct = p;
            Context c = getContext();
            if (p == 0) set(c, false, 0);
            else set(c, true, Math.max(1, Math.round(max * p / 100f)));
            if (p > 0) Store.get(c).setNum("torchLevel", p);
            long now = SystemClock.uptimeMillis();
            boolean edge = p == 0 || p == 100 || p % 10 == 0;
            if (now - lastTick > 25 || edge) {
                lastTick = now;
                if (edge && before != p) Haptics.play(this, HapticFeedbackConstants.LONG_PRESS);
                else performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
            }
            invalidate();
        }

        private void step(int dir) {
            setPct(pct + dir);
        }

        @Override
        protected void onDraw(Canvas c) {
            layout();
            int w = getWidth(), h = getHeight();
            shownPct += (pct - shownPct) * 0.3f;
            boolean moving = Math.abs(pct - shownPct) > 0.05f;
            float lvl = shownPct / 100f;
            float pop = Math.min(1f, (SystemClock.uptimeMillis() - enterAt) / 380f);
            float scale = 0.9f + 0.1f * (1f - (1f - pop) * (1f - pop) * (1f - pop));

            // Fond sombre, réchauffé par la lumière.
            paint.setShader(new RadialGradient(cx, cy, Math.max(w, h) * 0.75f,
                    new int[]{Color.argb((int) (110 + 30 * (1 - lvl)), 12, 9, 4), 0xEB000000}, null, Shader.TileMode.CLAMP));
            c.drawRect(0, 0, w, h, paint);
            paint.setShader(null);
            c.save();
            c.scale(scale, scale, cx, cy);
            if (lvl > 0.005f) {
                paint.setShader(new RadialGradient(cx, cy, ring * 1.9f,
                        Color.argb((int) (40 + 150 * lvl), 255, 214, 140), 0, Shader.TileMode.CLAMP));
                c.drawCircle(cx, cy, ring * 1.9f, paint);
                paint.setShader(null);
            }

            // Graduations : 100 crans autour (un par %), plus longs tous les 10.
            paint.setStrokeCap(Paint.Cap.ROUND);
            for (int i = 0; i < 100; i++) {
                double a = Math.toRadians(-90 + i * 3.6);
                boolean lit = i < Math.round(shownPct);
                float r0 = ring + 14 * dp, r1 = ring + (i % 10 == 0 ? 30 : 22) * dp;
                paint.setStrokeWidth((i % 10 == 0 ? 2.6f : 1.6f) * dp);
                paint.setColor(lit ? 0xFFFFD27A : 0x40FFFFFF);
                c.drawLine(cx + (float) Math.cos(a) * r0, cy + (float) Math.sin(a) * r0,
                        cx + (float) Math.cos(a) * r1, cy + (float) Math.sin(a) * r1, paint);
            }
            // Arc de lumière (niveau sur un tour).
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(6 * dp);
            oval.set(cx - ring - 6 * dp, cy - ring - 6 * dp, cx + ring + 6 * dp, cy + ring + 6 * dp);
            paint.setColor(0x26FFFFFF);
            c.drawOval(oval, paint);
            if (lvl > 0) {
                paint.setShader(new android.graphics.SweepGradient(cx, cy,
                        new int[]{0xFFFFC768, 0xFFFFFBEF, 0xFFFFC768}, null));
                c.save();
                c.rotate(-90, cx, cy);
                c.drawArc(oval, 0, 360f * lvl, false, paint);
                c.restore();
                paint.setShader(null);
            }
            paint.setStyle(Paint.Style.FILL);

            // Molette : disque de verre qui tourne (2 tours pour 0 → 100 %), avec stries.
            float rot = shownPct * DEG_PER_PCT;
            paint.setShader(new RadialGradient(cx - ring * 0.3f, cy - ring * 0.35f, ring * 1.5f,
                    new int[]{0xFF3A3E4A, 0xFF1C1E25, 0xFF121318}, new float[]{0f, 0.6f, 1f}, Shader.TileMode.CLAMP));
            c.drawCircle(cx, cy, ring, paint);
            paint.setShader(null);
            c.save();
            c.rotate(rot, cx, cy);
            paint.setStrokeWidth(2 * dp);
            for (int i = 0; i < 36; i++) {
                double a = Math.toRadians(i * 10);
                float r0 = ring * 0.84f, r1 = ring * 0.95f;
                paint.setColor(0x30FFFFFF);
                c.drawLine(cx + (float) Math.cos(a) * r0, cy + (float) Math.sin(a) * r0,
                        cx + (float) Math.cos(a) * r1, cy + (float) Math.sin(a) * r1, paint);
            }
            paint.setColor(pct > 0 ? 0xFFFFD27A : 0xCCFFFFFF);
            c.drawCircle(cx, cy - ring * 0.72f, 6 * dp, paint); // repère
            c.restore();
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(1.3f * dp);
            paint.setColor(0x40FFFFFF);
            c.drawCircle(cx, cy, ring, paint);
            paint.setStyle(Paint.Style.FILL);

            // Pourcentage au centre.
            text.setTypeface(Typeface.create("sans-serif-light", Typeface.NORMAL));
            text.setTextSize(ring * 0.42f);
            text.setAlpha(255);
            c.drawText(pct == 0 ? "Éteinte" : pct + " %", cx, cy + ring * 0.14f, text);
            text.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
            text.setTextSize(12 * dp);
            text.setAlpha(130);
            if (pct > 0 && max < 100) {
                c.drawText("niveau " + Math.max(1, Math.round(max * pct / 100f)) + " / " + max, cx, cy + ring * 0.38f, text);
            }
            c.restore();

            // Titre.
            text.setTextSize(16 * dp);
            text.setAlpha(200);
            c.drawText("Lampe torche", cx, cy - ring - 56 * dp, text);

            // − et + (à l'unité), bouton d'allumage au milieu.
            drawRound(c, minusX, btnY, 30 * dp, false);
            drawRound(c, plusX, btnY, 30 * dp, false);
            paint.setColor(Color.WHITE);
            paint.setStrokeWidth(3 * dp);
            paint.setStyle(Paint.Style.STROKE);
            c.drawLine(minusX - 10 * dp, btnY, minusX + 10 * dp, btnY, paint);
            c.drawLine(plusX - 10 * dp, btnY, plusX + 10 * dp, btnY, paint);
            c.drawLine(plusX, btnY - 10 * dp, plusX, btnY + 10 * dp, paint);
            drawRound(c, cx, powerY, 32 * dp, pct > 0);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(2.4f * dp);
            paint.setColor(pct > 0 ? 0xFF3A2A10 : Color.WHITE);
            float rr = 12 * dp;
            c.drawArc(cx - rr, powerY - rr, cx + rr, powerY + rr, -60, 300, false, paint);
            c.drawLine(cx, powerY - rr - 2 * dp, cx, powerY - 2 * dp, paint);
            paint.setStyle(Paint.Style.FILL);
            text.setTextSize(13 * dp);
            text.setAlpha(130);
            c.drawText("Tourne le cercle · − / + à l'unité · touche ailleurs pour fermer", cx, btnY + 64 * dp, text);

            if (moving || pop < 1f) postInvalidateOnAnimation();
        }

        private void drawRound(Canvas c, float x, float y, float r, boolean lit) {
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(lit ? 0xFFFFD27A : 0x2EFFFFFF);
            c.drawCircle(x, y, r, paint);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(1.2f * dp);
            paint.setColor(0x40FFFFFF);
            c.drawCircle(x, y, r, paint);
            paint.setStyle(Paint.Style.FILL);
        }

        private float angle(float x, float y) {
            return (float) Math.toDegrees(Math.atan2(y - cy, x - cx));
        }

        @Override
        public boolean onTouchEvent(MotionEvent e) {
            touched = true;
            float x = e.getX(), y = e.getY();
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN: {
                    float d = (float) Math.hypot(x - cx, y - cy);
                    dragging = d > ring * 0.2f && d < ring + 60 * dp;
                    if (dragging) {
                        lastAng = angle(x, y);
                        accum = 0;
                        return true;
                    }
                    if (Math.hypot(x - minusX, y - btnY) < 42 * dp) repeatDir = -1;
                    else if (Math.hypot(x - plusX, y - btnY) < 42 * dp) repeatDir = 1;
                    if (repeatDir != 0) {
                        step(repeatDir);
                        postDelayed(repeat, 420); // maintenu : défile en continu
                    }
                    return true;
                }
                case MotionEvent.ACTION_MOVE:
                    if (dragging) {
                        float a = angle(x, y), da = a - lastAng;
                        if (da > 180) da -= 360;
                        if (da < -180) da += 360;
                        lastAng = a;
                        accum += da;
                        int steps = (int) (accum / DEG_PER_PCT);
                        if (steps != 0) {
                            accum -= steps * DEG_PER_PCT;
                            setPct(pct + steps);
                        }
                    }
                    return true;
                case MotionEvent.ACTION_UP:
                    if (dragging) {
                        dragging = false;
                    } else if (repeatDir != 0) {
                        repeatDir = 0;
                        removeCallbacks(repeat);
                    } else if (Math.hypot(x - cx, y - powerY) < 44 * dp) {
                        setPct(pct > 0 ? 0 : Math.max(1, Store.get(getContext()).num("torchLevel", 60)));
                        Haptics.play(this, HapticFeedbackConstants.CONFIRM);
                    } else {
                        leave();
                    }
                    return true;
                case MotionEvent.ACTION_CANCEL:
                    dragging = false;
                    repeatDir = 0;
                    removeCallbacks(repeat);
                    return true;
                default:
                    return true;
            }
        }
    }
}

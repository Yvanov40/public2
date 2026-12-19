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

    private static boolean on, listening;
    private static String camId;
    private static int max = 1;

    private Torch() {
    }

    private static CameraManager cm(Context c) {
        return c.getSystemService(CameraManager.class);
    }

    /** Trouve la lampe et son intensité maximale ; false s'il n'y en a pas. */
    private static boolean init(Context c) {
        CameraManager cm = cm(c);
        if (cm == null) return false;
        try {
            if (!listening) {
                listening = true;
                cm.registerTorchCallback(new CameraManager.TorchCallback() {
                    @Override
                    public void onTorchModeChanged(String id, boolean enabled) {
                        if (id.equals(camId)) on = enabled;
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
        int pct = Store.get(c).num("torchLevel", 60);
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
        } catch (Exception e) {
            Toast.makeText(c, "Lampe indisponible pour le moment", Toast.LENGTH_SHORT).show();
        }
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

    private static final class Panel extends View {
        private final Dialog dialog;
        private final float dp;
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint text = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF cap = new RectF(), btn = new RectF();
        private final Path beam = new Path();
        private float shown; // niveau affiché (0..1), suit le réel avec douceur
        private float levelPct;
        private int lastStep = -1;
        private long lastTick, enterAt;
        boolean touched;
        private boolean dragging, leaving;

        Panel(Context c, Dialog d) {
            super(c);
            dialog = d;
            dp = getResources().getDisplayMetrics().density;
            text.setColor(Color.WHITE);
            text.setTextAlign(Paint.Align.CENTER);
            levelPct = on ? Store.get(c).num("torchLevel", 60) / 100f : 0f;
            shown = 0f;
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
            animate().alpha(0f).setDuration(200).withEndAction(dialog::dismiss).start();
        }

        private void layout() {
            int w = getWidth(), h = getHeight();
            float cw = 116 * dp, ch = Math.min(380 * dp, h * 0.48f);
            float cy = h * 0.5f;
            cap.set(w / 2f - cw / 2, cy - ch / 2, w / 2f + cw / 2, cy + ch / 2);
            float b = 64 * dp;
            btn.set(w / 2f - b / 2, cap.bottom + 70 * dp, w / 2f + b / 2, cap.bottom + 70 * dp + b);
        }

        @Override
        protected void onDraw(Canvas c) {
            layout();
            int w = getWidth(), h = getHeight();
            float target = on ? levelPct : 0f;
            shown += (target - shown) * 0.22f;
            boolean moving = Math.abs(target - shown) > 0.002f;
            float pop = Math.min(1f, (SystemClock.uptimeMillis() - enterAt) / 380f);
            float scale = 0.9f + 0.1f * (1f - (1f - pop) * (1f - pop) * (1f - pop));

            // Fond : voile sombre, plus clair derrière la capsule quand la lampe éclaire.
            paint.setShader(new RadialGradient(w / 2f, cap.centerY(), Math.max(w, h) * 0.7f,
                    new int[]{Color.argb((int) (90 + 40 * (1 - shown)), 10, 8, 4), 0xE6000000},
                    null, Shader.TileMode.CLAMP));
            c.drawRect(0, 0, w, h, paint);
            paint.setShader(null);

            c.save();
            c.scale(scale, scale, w / 2f, cap.centerY());
            // Rayons au-dessus de la capsule, de plus en plus intenses.
            if (shown > 0.01f) {
                for (int i = -3; i <= 3; i++) {
                    float ang = (float) Math.toRadians(-90 + i * 13);
                    float len = (140 + 120 * shown) * dp;
                    float bx = w / 2f + i * 9 * dp, by = cap.top + 8 * dp;
                    float ex = bx + (float) Math.cos(ang) * len, ey = by + (float) Math.sin(ang) * len;
                    float spread = (10 + 16 * shown) * dp;
                    float nx = (float) -Math.sin(ang) * spread, ny = (float) Math.cos(ang) * spread;
                    beam.reset();
                    beam.moveTo(bx - nx * 0.15f, by - ny * 0.15f);
                    beam.lineTo(ex - nx, ey - ny);
                    beam.lineTo(ex + nx, ey + ny);
                    beam.lineTo(bx + nx * 0.15f, by + ny * 0.15f);
                    beam.close();
                    paint.setShader(new LinearGradient(bx, by, ex, ey,
                            Color.argb((int) (120 * shown * (1 - Math.abs(i) * 0.18f)), 255, 236, 190), 0,
                            Shader.TileMode.CLAMP));
                    c.drawPath(beam, paint);
                }
                paint.setShader(new RadialGradient(w / 2f, cap.centerY(), cap.height() * 0.9f,
                        Color.argb((int) (150 * shown), 255, 214, 140), 0, Shader.TileMode.CLAMP));
                c.drawCircle(w / 2f, cap.centerY(), cap.height() * 0.9f, paint);
                paint.setShader(null);
            }

            // Capsule de verre.
            float r = cap.width() / 2f;
            paint.setShader(new LinearGradient(cap.left, 0, cap.right, 0,
                    new int[]{0xCC2C2F38, 0xCC1A1C22, 0xCC2A2D35}, null, Shader.TileMode.CLAMP));
            c.drawRoundRect(cap, r, r, paint);
            paint.setShader(null);
            // Lumière qui remplit la capsule depuis le bas.
            if (shown > 0.005f) {
                c.save();
                Path clip = new Path();
                clip.addRoundRect(cap, r, r, Path.Direction.CW);
                c.clipPath(clip);
                float top = cap.bottom - cap.height() * shown;
                paint.setShader(new LinearGradient(0, top, 0, cap.bottom, 0xFFFFFBEF, 0xFFFFC768, Shader.TileMode.CLAMP));
                c.drawRect(cap.left, top, cap.right, cap.bottom, paint);
                paint.setShader(null);
                paint.setColor(0x99FFFFFF);
                c.drawRect(cap.left, top, cap.right, top + 2 * dp, paint);
                c.restore();
            }
            // Reflet et liseré.
            paint.setColor(0x22FFFFFF);
            c.drawRoundRect(cap.left + 10 * dp, cap.top + 8 * dp, cap.left + 26 * dp, cap.bottom - 8 * dp, 8 * dp, 8 * dp, paint);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(1.4f * dp);
            paint.setColor(on ? 0xAAFFE2A8 : 0x44FFFFFF);
            c.drawRoundRect(cap, r, r, paint);
            paint.setStyle(Paint.Style.FILL);
            // Petite ampoule dessinée au milieu.
            float bx = w / 2f, by = cap.top + 36 * dp;
            paint.setColor(shown > 0.5f ? 0xFF5A4520 : 0xCCFFFFFF);
            c.drawCircle(bx, by, 7 * dp, paint);
            c.drawRect(bx - 4 * dp, by + 6 * dp, bx + 4 * dp, by + 12 * dp, paint);
            c.restore();

            // Titre, pourcentage, aide.
            text.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
            text.setTextSize(16 * dp);
            text.setAlpha(200);
            c.drawText("Lampe torche", w / 2f, cap.top - 40 * dp, text);
            text.setTypeface(Typeface.create("sans-serif-light", Typeface.NORMAL));
            text.setTextSize(40 * dp);
            text.setAlpha(255);
            c.drawText(on ? Math.max(1, Math.round(levelPct * 100)) + " %" : "Éteinte", w / 2f, cap.bottom + 46 * dp, text);

            // Bouton d'allumage.
            paint.setColor(on ? 0xFFFFD27A : 0x33FFFFFF);
            c.drawOval(btn, paint);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(2.4f * dp);
            paint.setStrokeCap(Paint.Cap.ROUND);
            paint.setColor(on ? 0xFF3A2A10 : Color.WHITE);
            float ccx = btn.centerX(), ccy = btn.centerY(), rr = 13 * dp;
            c.drawArc(ccx - rr, ccy - rr, ccx + rr, ccy + rr, -60, 300, false, paint);
            c.drawLine(ccx, ccy - rr - 2 * dp, ccx, ccy - 2 * dp, paint);
            paint.setStyle(Paint.Style.FILL);
            text.setTextSize(13 * dp);
            text.setAlpha(130);
            c.drawText("Glisse sur la capsule · touche ailleurs pour fermer", w / 2f, btn.bottom + 34 * dp, text);

            if (moving || pop < 1f) postInvalidateOnAnimation();
        }

        @Override
        public boolean onTouchEvent(MotionEvent e) {
            touched = true;
            float x = e.getX(), y = e.getY();
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    RectF hit = new RectF(cap);
                    hit.inset(-30 * dp, -20 * dp);
                    dragging = hit.contains(x, y);
                    if (dragging) apply(y);
                    return true;
                case MotionEvent.ACTION_MOVE:
                    if (dragging) apply(y);
                    return true;
                case MotionEvent.ACTION_UP:
                    if (dragging) {
                        dragging = false;
                        if (on) Store.get(getContext()).setNum("torchLevel", Math.round(levelPct * 100));
                    } else if (btn.contains(x, y) || Math.hypot(x - btn.centerX(), y - btn.centerY()) < 50 * dp) {
                        boolean want = !on;
                        set(getContext(), want, savedLevel(getContext()));
                        if (want) levelPct = Store.get(getContext()).num("torchLevel", 60) / 100f;
                        Haptics.play(this, HapticFeedbackConstants.CONFIRM);
                        invalidate();
                    } else {
                        leave();
                    }
                    return true;
                default:
                    return true;
            }
        }

        /** Le doigt règle l'intensité ; tout en bas, la lampe s'éteint. */
        private void apply(float y) {
            float f = (cap.bottom - y) / cap.height();
            f = Math.max(0f, Math.min(1f, f));
            int step = f < 0.03f ? 0 : Math.max(1, Math.round(f * max));
            if (step != lastStep) {
                lastStep = step;
                if (step == 0) set(getContext(), false, 0);
                else set(getContext(), true, step);
                long now = SystemClock.uptimeMillis();
                if (now - lastTick > 35) {
                    lastTick = now;
                    Haptics.play(this, step == 0 || step == max ? HapticFeedbackConstants.LONG_PRESS
                            : HapticFeedbackConstants.CLOCK_TICK);
                }
            }
            levelPct = step == 0 ? levelPct : step / (float) max;
            invalidate();
        }
    }
}

package fr.minilauncher;

import android.animation.ValueAnimator;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Shader;
import android.widget.TextView;

/**
 * Encre de l'horloge : unie, couleur d'accent, dégradé, aurore animée (les couleurs coulent
 * lentement dans les chiffres) ou holographique (les reflets suivent l'inclinaison du téléphone).
 */
final class ClockInk {

    static final String[] NAMES = {"Unie", "Couleur d'accent", "Dégradé", "Aurore animée", "Holographique"};
    private final TextView[] views;
    private final Matrix m = new Matrix();
    private int mode;
    private float phase, tx, ty;
    private ValueAnimator anim;

    ClockInk(TextView... views) {
        this.views = views;
        for (TextView v : views) {
            v.addOnLayoutChangeListener((x, l, t, r, b, ol, ot, or, ob) -> {
                if (r - l != or - ol || b - t != ob - ot) x.post(this::rebuild);
            });
        }
    }

    int mode() {
        return mode;
    }

    /** Relit le réglage ; à appeler après chaque changement de couleur du texte. */
    void apply(int mode) {
        this.mode = mode;
        rebuild();
        if (mode == 3) start();
        else stop();
    }

    void start() {
        if (mode != 3 || anim != null || Store.get(views[0].getContext()).speedFactor() == 0f) return;
        anim = ValueAnimator.ofFloat(0f, 1f);
        anim.setDuration(14000);
        anim.setRepeatCount(ValueAnimator.INFINITE);
        anim.setInterpolator(new android.view.animation.LinearInterpolator());
        anim.addUpdateListener(a -> {
            phase = (float) a.getAnimatedValue();
            move();
        });
        anim.start();
    }

    void stop() {
        if (anim != null) anim.cancel();
        anim = null;
    }

    /** Inclinaison (−1..1) : en mode holographique, les couleurs glissent dans les chiffres. */
    void tilt(float x, float y) {
        if (mode != 4) return;
        if (Math.abs(x - tx) < 0.005f && Math.abs(y - ty) < 0.005f) return;
        tx = x;
        ty = y;
        move();
    }

    private void rebuild() {
        int accent = Store.get(views[0].getContext()).accent();
        for (TextView v : views) {
            int w = Math.max(1, v.getWidth()), h = Math.max(1, v.getHeight());
            Shader s = null;
            switch (mode) {
                case 1:
                    s = new LinearGradient(0, 0, 0, h, accent, accent, Shader.TileMode.CLAMP);
                    break;
                case 2:
                    s = new LinearGradient(0, 0, w, h * 0.6f, Tools.blend(accent, Color.WHITE, 0.25f),
                            shift(accent, 55), Shader.TileMode.MIRROR);
                    break;
                case 3:
                    s = new LinearGradient(0, 0, w * 1.2f, 0,
                            new int[]{accent, shift(accent, 70), shift(accent, 150), shift(accent, 230), accent},
                            null, Shader.TileMode.REPEAT);
                    break;
                case 4:
                    s = new LinearGradient(0, 0, w * 0.9f, h * 0.5f,
                            new int[]{0xFFE8FAFF, 0xFF7FE3FF, 0xFFFF9BE6, 0xFFFFFFFF, 0xFFFFE27A, 0xFF8CFFC6, 0xFFE8FAFF},
                            null, Shader.TileMode.MIRROR);
                    break;
                default:
                    break;
            }
            v.getPaint().setShader(s);
            v.invalidate();
        }
        move();
    }

    private void move() {
        for (TextView v : views) {
            Shader s = v.getPaint().getShader();
            if (s == null) continue;
            float w = v.getWidth();
            m.reset();
            if (mode == 3) m.setTranslate(phase * w * 1.2f, 0);
            else if (mode == 4) m.setTranslate(tx * w * 0.8f + ty * w * 0.4f, ty * v.getHeight() * 0.3f);
            s.setLocalMatrix(m);
            v.invalidate();
        }
    }

    /** La même couleur, teinte décalée de deg degrés. */
    static int shift(int color, float deg) {
        float[] hsv = new float[3];
        Color.colorToHSV(color, hsv);
        hsv[0] = (hsv[0] + deg) % 360f;
        hsv[1] = Math.max(0.45f, hsv[1]);
        hsv[2] = Math.max(0.85f, hsv[2]);
        return Color.HSVToColor(hsv);
    }
}

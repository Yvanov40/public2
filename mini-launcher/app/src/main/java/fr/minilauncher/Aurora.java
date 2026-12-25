package fr.minilauncher;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.Shader;
import android.os.SystemClock;
import android.view.View;

/**
 * Aurore : de grandes lueurs colorées, très douces, qui ondulent lentement derrière les icônes
 * (couleur d'accent et deux teintes voisines). Environ 30 images par seconde, seulement quand
 * l'accueil est affiché.
 */
final class Aurora extends View {

    private final Store store;
    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final android.graphics.Matrix m = new android.graphics.Matrix();
    private RadialGradient[] blobs;
    private int builtFor;
    private float pokeX, pokeY;
    private long pokeAt = -1;
    private RadialGradient pokeShader;
    private final Paint pokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);

    /** Toucher dans le vide : une lueur s'allume là où le doigt s'est posé, puis s'étend et s'éteint. */
    void poke(float x, float y) {
        if (!store.flag("aurora", true) || store.speedFactor() == 0f) return;
        pokeX = x;
        pokeY = y;
        pokeAt = SystemClock.uptimeMillis();
        invalidate();
    }

    /** La nuit (22 h – 6 h) : plus discrète et plus chaude ; douce transition autour. */
    private static float night() {
        java.util.Calendar c = java.util.Calendar.getInstance();
        float h = c.get(java.util.Calendar.HOUR_OF_DAY) + c.get(java.util.Calendar.MINUTE) / 60f;
        if (h >= 22f || h < 6f) return 1f;
        if (h >= 21f) return h - 21f;
        if (h < 7f) return 7f - h;
        return 0f;
    }

    /** Battement de la musique (0..1), lissé ; -1 : fonction coupée. */
    private float beat = -1f;

    void setBeat(float b) {
        beat = b;
    }

    Aurora(Context c) {
        super(c);
        store = Store.get(c);
    }

    private static int hue(int color, float shift, float alpha) {
        float[] hsv = new float[3];
        Color.colorToHSV(color, hsv);
        hsv[0] = (hsv[0] + shift + 360f) % 360f;
        hsv[1] = Math.max(0.45f, hsv[1]);
        hsv[2] = 1f;
        return Color.HSVToColor((int) (255 * alpha), hsv);
    }

    @Override
    protected void onDraw(Canvas c) {
        if (!store.flag("aurora", true)) return;
        int w = getWidth(), h = getHeight();
        if (w == 0) return;
        int accent = store.accent();
        float nt = night();
        float k = store.num("auroraLevel", 45) / 100f * (1f - 0.55f * nt);
        if (nt > 0f) { // vers l'ambre la nuit
            float[] hsv = new float[3];
            Color.colorToHSV(accent, hsv);
            float target = 32f, d = ((target - hsv[0] + 540f) % 360f) - 180f;
            hsv[0] = (hsv[0] + d * 0.6f * nt + 360f) % 360f;
            accent = Color.HSVToColor(hsv);
        }
        boolean music = beat >= 0f;
        if (music) k = Math.min(1f, k * 1.6f); // plus de marge : le battement module l'opacité
        int key = accent ^ (int) (k * 1000) ^ (w << 8);
        if (blobs == null || builtFor != key) {
            builtFor = key;
            float r = Math.max(w, h) * 0.55f;
            float[] shifts = {0f, 48f, -56f};
            blobs = new RadialGradient[3];
            for (int i = 0; i < 3; i++) {
                blobs[i] = new RadialGradient(0, 0, r, hue(accent, shifts[i], 0.55f * k), 0x00000000,
                        Shader.TileMode.CLAMP);
            }
        }
        double t = SystemClock.uptimeMillis() / 1000.0;
        float[][] path = {{0.25f, 0.78f, 0.22f, 0.12f, 0.11f}, {0.8f, 0.55f, 0.18f, 0.14f, 0.07f},
                {0.5f, 0.95f, 0.26f, 0.08f, 0.05f}};
        for (int i = 0; i < 3; i++) {
            float[] q = path[i];
            float x = w * (q[0] + q[2] * (float) Math.sin(t * q[4] * 2 + i * 2.1));
            float y = h * (q[1] + q[3] * (float) Math.cos(t * q[4] * 1.6 + i * 1.3));
            float s = 0.85f + 0.2f * (float) Math.sin(t * 0.21 + i);
            if (music) {
                s *= 1f + 0.22f * beat;
                p.setAlpha((int) (255 * (0.6f + 0.4f * beat)));
            } else {
                p.setAlpha(255);
            }
            m.setScale(s, s * 0.8f);
            m.postTranslate(x, y);
            blobs[i].setLocalMatrix(m);
            p.setShader(blobs[i]);
            c.drawRect(0, 0, w, h, p);
        }
        // Lueur du toucher.
        if (pokeAt >= 0) {
            float pt = (SystemClock.uptimeMillis() - pokeAt) / 900f;
            if (pt >= 1f) {
                pokeAt = -1;
            } else {
                float r = (60 + 260 * (1f - (1f - pt) * (1f - pt))) * getResources().getDisplayMetrics().density;
                pokeShader = new RadialGradient(pokeX, pokeY, r, hue(accent, 20f, 0.5f * (1f - pt)), 0x00000000,
                        Shader.TileMode.CLAMP);
                pokePaint.setShader(pokeShader);
                c.drawCircle(pokeX, pokeY, r, pokePaint);
                postInvalidateOnAnimation();
                return;
            }
        }
        if (Sheet.typing) return;
        if (music) postInvalidateOnAnimation();
        else postInvalidateDelayed(33);
    }
}

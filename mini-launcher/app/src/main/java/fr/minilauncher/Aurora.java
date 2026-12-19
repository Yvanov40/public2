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
        float k = store.num("auroraLevel", 45) / 100f;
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
            m.setScale(s, s * 0.8f);
            m.postTranslate(x, y);
            blobs[i].setLocalMatrix(m);
            p.setShader(blobs[i]);
            c.drawRect(0, 0, w, h, p);
        }
        postInvalidateDelayed(33);
    }
}

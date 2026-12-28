package app.clavier;

import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Outline;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PathMeasure;
import android.graphics.PixelFormat;
import android.graphics.RadialGradient;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.SweepGradient;
import android.graphics.drawable.Drawable;
import android.os.SystemClock;

/** Thème « Verre » : la plaque teintée derrière les touches, et la lumière qui court sur son bord. */
final class Vitre {
    static final float RAYON = 30; // dp

    private Vitre() {}

    /** La plaque : translucide, teintée aux couleurs du thème (vert d'eau à gauche et mauve à droite d'origine). Le flou derrière est fait par Android. */
    static final class Fond extends Drawable {
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF r = new RectF();
        private final float dp;
        private float opacite;
        private Shader base, gauche, droite;

        private final Palette pal;

        Fond(float dp, float opacite, Palette p) { this.dp = dp; this.opacite = opacite; pal = p; }

        void opacite(float o) { if (o != opacite) { opacite = o; prepare(); invalidateSelf(); } }

        private void prepare() {
            Rect b = getBounds();
            if (b.isEmpty()) return;
            r.set(b);
            int a = Math.round(255 * opacite) << 24;
            float w = b.width(), h = b.height();
            base = new LinearGradient(0, b.top, 0, b.bottom, a | pal.bg1 & 0xFFFFFF, a | pal.plaque & 0xFFFFFF, Shader.TileMode.CLAMP);
            gauche = new RadialGradient(b.left + w * 0.08f, b.top + h * 0.30f, w * 0.42f, 0x4A000000 | pal.teinteG & 0xFFFFFF, pal.teinteG & 0xFFFFFF, Shader.TileMode.CLAMP);
            droite = new RadialGradient(b.left + w * 0.72f, b.top + h * 0.32f, w * 0.55f, 0x46000000 | pal.teinteD & 0xFFFFFF, pal.teinteD & 0xFFFFFF, Shader.TileMode.CLAMP);
        }

        @Override protected void onBoundsChange(Rect b) { prepare(); }

        @Override public void draw(Canvas c) {
            if (base == null) return;
            float k = RAYON * dp;
            for (Shader s : new Shader[]{base, gauche, droite}) { p.setShader(s); c.drawRoundRect(r, k, k, p); }
        }

        @Override public void getOutline(Outline o) { if (!getBounds().isEmpty()) { o.setRoundRect(getBounds(), RAYON * dp); o.setAlpha(0); } }
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
        @Override public void setAlpha(int a) { }
        @Override public void setColorFilter(ColorFilter f) { }
    }

    /** Deux reflets opposés qui font le tour de la plaque ; ils accélèrent quand on tape et s'endorment sans activité. */
    static final class Reflet extends Drawable implements Runnable {
        private static final float TOUR = 8000;       // durée d'un tour, en ms
        private static final long VEILLE = 15000;      // sans activité, la lumière s'arrête (batterie)

        private final Paint trait = new Paint(Paint.ANTI_ALIAS_FLAG), lueur = new Paint();
        private final Path bord = new Path();
        private final PathMeasure mesure = new PathMeasure();
        private final Matrix m = new Matrix();
        private final RectF r = new RectF();
        private final float dp;
        private final boolean anime;
        private final float[] pos = new float[2];
        // [0] : couleur habituelle ; [1] : le micro écoute
        private final SweepGradient[] tour = new SweepGradient[2];
        private final RadialGradient[] halo = new RadialGradient[2];
        private final int[] teintes;
        private boolean micro;
        private float voix; // passage d'une couleur à l'autre, de 0 à 1
        private float t = 0.03f, elan, allure = 1;   // place sur le bord (0 à 1), élan donné par la frappe, vitesse
        private long derniere, activite;
        private boolean prevu;

        Reflet(float dp, boolean anime, Palette p) {
            teintes = new int[]{p.reflet, p.micro};
            this.dp = dp;
            this.anime = anime;
            trait.setStyle(Paint.Style.STROKE);
            activite = SystemClock.uptimeMillis();
        }

        /** Une touche vient d'être enfoncée, ou le doigt glisse. */
        void toucher() {
            activite = SystemClock.uptimeMillis();
            elan = Math.min(1, elan + 0.35f);
            if (!prevu) { derniere = 0; invalidateSelf(); }
        }

        /** Le micro écoute, ou plus : la lumière change de couleur en douceur, et ne s'endort pas tant qu'il écoute. */
        void micro(boolean oui) {
            if (oui == micro) return;
            micro = oui;
            if (!anime) voix = oui ? 1 : 0;
            reveiller();
        }

        void reveiller() { activite = SystemClock.uptimeMillis(); derniere = 0; invalidateSelf(); }

        /** Place de la lumière sur le bord, de 0 à 1. */
        float place() { return t; }

        @Override protected void onBoundsChange(Rect b) {
            if (b.isEmpty()) return;
            float e = 2.2f * dp, k = RAYON * dp - e;
            r.set(b.left + e, b.top + e, b.right - e, b.bottom - e);
            bord.rewind();
            bord.addRoundRect(r, k, k, Path.Direction.CW);
            mesure.setPath(bord, true);
            // cercle unité, étiré ensuite aux dimensions de la plaque
            for (int i = 0; i < 2; i++) {
                int v = teintes[i] & 0xFFFFFF, coeur = Palette.mix(teintes[i], 0xFFFFFFFF, 0.3f) & 0xFFFFFF;
                tour[i] = new SweepGradient(0, 0,
                        new int[]{0xFFFFFFFF, 0xD0000000 | v, 0x50000000 | v, v, v, 0x50000000 | v, 0xD0000000 | v, 0xFFFFFFFF, 0xD0000000 | v, 0x50000000 | v, v, v, 0x50000000 | v, 0xD0000000 | v, 0xFFFFFFFF},
                        new float[]{0, 0.035f, 0.085f, 0.14f, 0.36f, 0.415f, 0.465f, 0.5f, 0.535f, 0.585f, 0.64f, 0.86f, 0.915f, 0.965f, 1});
                halo[i] = new RadialGradient(0, 0, 1, new int[]{0x30000000 | coeur, 0x10000000 | coeur, coeur}, new float[]{0, 0.45f, 1}, Shader.TileMode.CLAMP);
            }
        }

        private void avancer() {
            long n = SystemClock.uptimeMillis();
            float dt = derniere == 0 ? 0 : Math.min(60, n - derniere);
            derniere = n;
            if (micro) activite = n;
            voix += ((micro ? 1 : 0) - voix) * (1 - (float) Math.exp(-dt / 220f));
            float but = n - activite < VEILLE ? 1 : 0;
            allure += (but - allure) * (1 - (float) Math.exp(-dt / 700f));
            elan *= (float) Math.exp(-dt / 450f);
            t += dt / TOUR * (allure + 2.6f * elan);
            t -= (float) Math.floor(t);
        }

        @Override public void draw(Canvas c) {
            if (tour[0] == null) return;
            if (anime) avancer();
            float cx = r.centerX(), cy = r.centerY(), w = r.width() / 2, h = r.height() / 2;
            mesure.getPosTan(t * mesure.getLength(), pos, null);
            float x = pos[0] - cx, y = pos[1] - cy;

            // reflet doux posé sur la vitre, sous chaque lumière
            float g = Math.min(w, h * 1.6f) * 0.9f;
            int s = c.save();
            c.clipPath(bord);
            for (int i = -1; i <= 1; i += 2) {
                m.setScale(g, g);
                m.postTranslate(cx + i * x, cy + i * y);
                for (int q = 0; q < 2; q++) {
                    float part = q == 0 ? 1 - voix : voix;
                    if (part < 0.01f) continue;
                    halo[q].setLocalMatrix(m);
                    lueur.setShader(halo[q]);
                    lueur.setAlpha(Math.round(255 * part));
                    c.drawCircle(cx + i * x, cy + i * y, g, lueur);
                }
            }
            c.restoreToCount(s);

            // bord fixe, à peine visible
            trait.setShader(null);
            trait.setStrokeWidth(dp);
            trait.setColor(0x2EFFFFFF);
            c.drawPath(bord, trait);

            // lumière : lueur large, puis trait vif
            m.setRotate((float) Math.toDegrees(Math.atan2(y / h, x / w)));
            m.postScale(w, h);
            m.postTranslate(cx, cy);
            float f = 1 + 0.5f * elan;
            for (int q = 0; q < 2; q++) {
                float part = q == 0 ? 1 - voix : voix;
                if (part < 0.01f) continue;
                tour[q].setLocalMatrix(m);
                trait.setShader(tour[q]);
                trait.setAlpha(Math.round(46 * part));
                trait.setStrokeWidth(8.5f * dp * f);
                c.drawPath(bord, trait);
                trait.setAlpha(Math.round(95 * part));
                trait.setStrokeWidth(4 * dp * f);
                c.drawPath(bord, trait);
                trait.setAlpha(Math.round(235 * part));
                trait.setStrokeWidth(1.7f * dp);
                c.drawPath(bord, trait);
            }
            trait.setAlpha(255);

            if (anime && isVisible() && (allure > 0.02f || elan > 0.02f)) {
                if (!prevu) {
                    prevu = true;
                    // 30 images par seconde suffisent à un mouvement lent
                    scheduleSelf(this, SystemClock.uptimeMillis() + (elan > 0.06f ? 15 : 32));
                }
            } else derniere = 0;
        }

        @Override public void run() { prevu = false; invalidateSelf(); }

        @Override public boolean setVisible(boolean v, boolean recommencer) {
            boolean ch = super.setVisible(v, recommencer);
            if (!v) { unscheduleSelf(this); prevu = false; derniere = 0; }
            else if (ch) reveiller();
            return ch;
        }

        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
        @Override public void setAlpha(int a) { }
        @Override public void setColorFilter(ColorFilter f) { }
    }
}

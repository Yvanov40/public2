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

/** La plaque teintée du thème « Verre », et la lumière qui court autour du clavier quand le micro écoute. */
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

    /** Deux lumières opposées qui font le tour du clavier tant que le micro écoute, sur tous les thèmes. Micro fermé : rien ne bouge. */
    static final class Reflet extends Drawable implements Runnable {
        private static final float TOUR = 8000; // durée d'un tour, en ms

        private final Paint trait = new Paint(Paint.ANTI_ALIAS_FLAG), lueur = new Paint();
        private final Path bord = new Path();
        private final PathMeasure mesure = new PathMeasure();
        private final Matrix m = new Matrix();
        private final RectF r = new RectF();
        private final float dp;
        private final boolean anime, verre;
        private final float[] pos = new float[2];
        private final int teinte, vif; // la lumière, et son trait le plus fort
        private SweepGradient tour;
        private RadialGradient halo;
        private float haut, bas;       // arrondi des coins, en pixels
        private boolean micro;
        private float voix;            // la lumière apparaît et disparaît, de 0 à 1
        private float t = 0.03f, elan; // place sur le bord (0 à 1), élan donné par la frappe
        private long derniere;
        private boolean prevu;

        Reflet(float dp, boolean anime, Palette p) {
            this.dp = dp;
            this.anime = anime;
            verre = p.verre;
            teinte = p.micro;
            vif = p.dark ? 0xFFFFFFFF : Palette.mix(teinte, 0xFF000000, 0.12f); // du blanc ne se verrait pas sur un clavier clair
            haut = bas = (verre ? RAYON : 14) * dp;
            trait.setStyle(Paint.Style.STROKE);
        }

        /** Les coins du bas suivent ceux de l'écran. */
        void coinsBas(float rayon) { bas = Math.max(bas, rayon); }

        /** Remplace une autre lumière (thème ou couleur changés) sans repartir de zéro. */
        void suite(Reflet a) {
            if (a == null) return;
            t = a.t;
            voix = a.voix;
            micro = a.micro;
        }

        /** Une touche vient d'être enfoncée, ou le doigt glisse. */
        void toucher() { if (micro) elan = Math.min(1, elan + 0.35f); }

        void micro(boolean oui) {
            if (oui == micro) return;
            micro = oui;
            if (!anime) voix = oui ? 1 : 0;
            derniere = 0;
            invalidateSelf();
        }

        /** Place de la lumière sur le bord, de 0 à 1. */
        float place() { return t; }

        @Override protected void onBoundsChange(Rect b) {
            if (b.isEmpty()) return;
            float e = 2.2f * dp, h = haut - e, k = bas - e;
            r.set(b.left + e, b.top + e, b.right - e, b.bottom - e);
            bord.rewind();
            bord.addRoundRect(r, new float[]{h, h, h, h, k, k, k, k}, Path.Direction.CW);
            mesure.setPath(bord, true);
            // cercle unité, étiré ensuite aux dimensions du clavier
            int v = teinte & 0xFFFFFF, coeur = Palette.mix(teinte, 0xFFFFFFFF, 0.3f) & 0xFFFFFF;
            tour = new SweepGradient(0, 0,
                    new int[]{vif, 0xD0000000 | v, 0x50000000 | v, v, v, 0x50000000 | v, 0xD0000000 | v, vif, 0xD0000000 | v, 0x50000000 | v, v, v, 0x50000000 | v, 0xD0000000 | v, vif},
                    new float[]{0, 0.035f, 0.085f, 0.14f, 0.36f, 0.415f, 0.465f, 0.5f, 0.535f, 0.585f, 0.64f, 0.86f, 0.915f, 0.965f, 1});
            halo = new RadialGradient(0, 0, 1, new int[]{0x30000000 | coeur, 0x10000000 | coeur, coeur}, new float[]{0, 0.45f, 1}, Shader.TileMode.CLAMP);
        }

        private void avancer() {
            long n = SystemClock.uptimeMillis();
            float dt = derniere == 0 ? 0 : Math.min(60, n - derniere);
            derniere = n;
            voix += ((micro ? 1 : 0) - voix) * (1 - (float) Math.exp(-dt / 220f));
            if (!micro && voix < 0.01f) voix = elan = 0;
            elan *= (float) Math.exp(-dt / 450f);
            t += dt / TOUR * (1 + 2.6f * elan);
            t -= (float) Math.floor(t);
        }

        @Override public void draw(Canvas c) {
            if (tour == null) return;
            if (verre) { // arête fixe de la vitre, à peine visible
                trait.setShader(null);
                trait.setStrokeWidth(dp);
                trait.setColor(0x2EFFFFFF);
                c.drawPath(bord, trait);
            }
            if (!micro && voix == 0) { derniere = 0; return; }
            if (anime) avancer();
            float cx = r.centerX(), cy = r.centerY(), w = r.width() / 2, h = r.height() / 2;
            mesure.getPosTan(t * mesure.getLength(), pos, null);
            float x = pos[0] - cx, y = pos[1] - cy;

            // reflet doux posé sur le clavier, sous chaque lumière
            float g = Math.min(w, h * 1.6f) * 0.9f;
            int s = c.save();
            c.clipPath(bord);
            lueur.setShader(halo);
            lueur.setAlpha(Math.round(255 * voix));
            for (int i = -1; i <= 1; i += 2) {
                m.setScale(g, g);
                m.postTranslate(cx + i * x, cy + i * y);
                halo.setLocalMatrix(m);
                c.drawCircle(cx + i * x, cy + i * y, g, lueur);
            }
            c.restoreToCount(s);

            // lumière : lueur large, puis trait vif
            m.setRotate((float) Math.toDegrees(Math.atan2(y / h, x / w)));
            m.postScale(w, h);
            m.postTranslate(cx, cy);
            float f = 1 + 0.5f * elan;
            tour.setLocalMatrix(m);
            trait.setColor(0xFF000000);
            trait.setShader(tour);
            trait.setAlpha(Math.round(46 * voix));
            trait.setStrokeWidth(8.5f * dp * f);
            c.drawPath(bord, trait);
            trait.setAlpha(Math.round(95 * voix));
            trait.setStrokeWidth(4 * dp * f);
            c.drawPath(bord, trait);
            trait.setAlpha(Math.round(235 * voix));
            trait.setStrokeWidth(1.7f * dp);
            c.drawPath(bord, trait);

            if (anime && isVisible() && !prevu) {
                prevu = true;
                // 30 images par seconde suffisent à un mouvement lent
                scheduleSelf(this, SystemClock.uptimeMillis() + (elan > 0.06f ? 15 : 32));
            }
        }

        @Override public void run() { prevu = false; invalidateSelf(); }

        @Override public boolean setVisible(boolean v, boolean recommencer) {
            boolean ch = super.setVisible(v, recommencer);
            if (!v) { unscheduleSelf(this); prevu = false; derniere = 0; }
            else if (ch) invalidateSelf();
            return ch;
        }

        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
        @Override public void setAlpha(int a) { }
        @Override public void setColorFilter(ColorFilter f) { }
    }
}

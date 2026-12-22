package fr.minilauncher;

import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.Matrix;
import android.graphics.Outline;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.SweepGradient;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.LayerDrawable;
import android.os.SystemClock;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.widget.EditText;

/**
 * Panneaux vivants (recherche, menus, choix) : des nappes de lumière dérivent dans le verre, une
 * lumière court sur le contour, un reflet balaie le panneau à l'ouverture puis suit l'inclinaison.
 * Dans la recherche, plus fort : la lumière prend la couleur de l'appli en tête, le champ
 * s'illumine, chaque lettre lance une onde, et au lancement l'appli grossit, les autres s'envolent.
 */
final class PanelFx {

    private static final long TINT_MS = 420, RIPPLE_MS = 750;

    private final Sheet s;
    private final Store store;
    private final View box;
    private final EditText field;
    private final float dp, speed, strength;
    private final long born = SystemClock.uptimeMillis();
    private final int glintMode;

    private int tintFrom, tintTo;
    private long tintAt;
    /** Ondes de frappe : {x, y, heure}. */
    private final long[] rippleAt = new long[4];
    private final float[] rippleX = new float[4], rippleY = new float[4];
    private int rippleHead;

    static boolean enabled(Store st) {
        return st.flag("searchFx", true) && st.speedFactor() != 0f;
    }

    /** Pose les effets sur le panneau de recherche ; null s'ils sont coupés. */
    static PanelFx attach(Sheet s, EditText field) {
        Store st = Store.get(s.activity);
        return enabled(st) ? new PanelFx(s, field, st) : null;
    }

    /** Pose les effets sur un panneau ordinaire (menu, liste), plus calmes, à sa couleur. */
    static PanelFx attach(Sheet s) {
        Store st = Store.get(s.activity);
        return enabled(st) ? new PanelFx(s, null, st) : null;
    }

    private PanelFx(Sheet s, EditText field, Store st) {
        this.s = s;
        this.field = field;
        store = st;
        box = field == null ? null : (View) field.getParent();
        dp = s.dp;
        speed = st.speedFactor();
        glintMode = st.num("glint", 1);
        strength = field == null ? 0.65f : 1f;
        tintFrom = tintTo = s.tint;
        s.panel.setBackground(new LayerDrawable(new Drawable[]{s.panel.getBackground(), new Back()}));
        s.panel.setForeground(new Front());
        if (field == null) return;
        box.setForeground(new Rim(24 * dp, 1.6f * dp, 2600));
        s.content.setClipChildren(false);
        openField();
    }

    /** Le champ s'ouvre depuis son centre, et l'invite s'écrit lettre par lettre. */
    private void openField() {
        float[] k = {0f};
        ViewOutlineProvider before = box.getOutlineProvider();
        box.setOutlineProvider(new ViewOutlineProvider() {
            @Override
            public void getOutline(View v, Outline o) {
                float half = v.getHeight() / 2f + (v.getWidth() - v.getHeight()) / 2f * k[0];
                int c = v.getWidth() / 2;
                o.setRoundRect((int) (c - half), 0, (int) (c + half), v.getHeight(), 24 * dp);
            }
        });
        box.setClipToOutline(true);
        android.animation.ValueAnimator an = android.animation.ValueAnimator.ofFloat(0f, 1f);
        an.setStartDelay((long) (90 * speed));
        an.setDuration((long) (420 * speed));
        an.setInterpolator(new android.view.animation.DecelerateInterpolator(2f));
        an.addUpdateListener(v -> {
            k[0] = (float) v.getAnimatedValue();
            box.invalidateOutline();
        });
        an.addListener(new android.animation.AnimatorListenerAdapter() {
            @Override
            public void onAnimationEnd(android.animation.Animator x) {
                box.setClipToOutline(false);
                box.setOutlineProvider(before);
            }
        });
        an.start();

        String hint = String.valueOf(field.getHint());
        field.setHint("");
        for (int i = 1; i <= hint.length(); i++) {
            String part = hint.substring(0, i);
            field.postDelayed(() -> field.setHint(part), (long) ((260 + 22 * i) * speed));
        }
    }

    // ------------------------------------------------------------ ce qui se passe

    /** Résultats à jour : la lumière prend la couleur de l'appli en tête (accent si rien). */
    void lead(AppRepository.AppEntry app) {
        int c = app == null ? s.accent : HomeGrid.dominant(app);
        if (c == tintTo) return;
        tintFrom = tint();
        tintTo = c;
        tintAt = SystemClock.uptimeMillis();
    }

    /** Une lettre tapée ou effacée : une onde part du curseur, la loupe tressaille. */
    void key() {
        float x = field.getLeft() + field.getTotalPaddingLeft();
        android.text.Layout l = field.getLayout();
        int sel = field.getSelectionEnd();
        if (l != null && sel >= 0 && sel <= l.getText().length()) x += l.getPrimaryHorizontal(sel) - field.getScrollX();
        rippleX[rippleHead] = box.getLeft() + x;
        rippleY[rippleHead] = box.getTop() + box.getHeight() / 2f;
        rippleAt[rippleHead] = SystemClock.uptimeMillis();
        rippleHead = (rippleHead + 1) % rippleAt.length;
        View glass = ((ViewGroup) box).getChildAt(0);
        glass.animate().cancel();
        glass.setRotation(-22f);
        glass.setScaleX(1.25f);
        glass.setScaleY(1.25f);
        glass.animate().rotation(0f).scaleX(1f).scaleY(1f).setDuration((long) (380 * speed))
                .setInterpolator(new android.view.animation.OvershootInterpolator(3f)).start();
    }

    /** Lancement : la case choisie grossit, les autres s'envolent autour d'elle. */
    void burst(AppRepository.AppEntry app) {
        View chosen = s.content.findViewWithTag(app);
        if (chosen == null) return;
        int[] at = new int[2], o = new int[2];
        chosen.getLocationInWindow(at);
        long ms = (long) (190 * speed);
        ViewGroup mine = (ViewGroup) chosen.getParent();
        mine.setTranslationZ(0.01f); // par-dessus les autres rangées, sans changer leur ordre
        chosen.setTranslationZ(0.01f);
        for (int i = 0; i < s.content.getChildCount(); i++) {
            View row = s.content.getChildAt(i);
            if (!(row instanceof ViewGroup)) continue;
            for (int j = 0; j < ((ViewGroup) row).getChildCount(); j++) {
                View v = ((ViewGroup) row).getChildAt(j);
                if (!(v.getTag() instanceof AppRepository.AppEntry)) continue;
                v.animate().cancel();
                if (v == chosen) {
                    v.animate().setStartDelay(0).scaleX(1.5f).scaleY(1.5f).setDuration(ms).start();
                    continue;
                }
                v.getLocationInWindow(o);
                v.animate().setStartDelay(0).translationX((o[0] - at[0]) * 0.7f).translationY((o[1] - at[1]) * 0.7f)
                        .scaleX(0.6f).scaleY(0.6f).alpha(0f).setDuration(ms).start();
            }
        }
    }

    private int tint() {
        float t = Math.min(1f, (SystemClock.uptimeMillis() - tintAt) / (float) TINT_MS);
        return 0xFF000000 | Tools.blend(tintFrom, tintTo, t);
    }

    // ------------------------------------------------------------ dessin

    /** Base des calques : transparents, redessinés à chaque image tant que le panneau est affiché. */
    private abstract static class Layer extends Drawable {
        final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        final Matrix m = new Matrix();

        @Override
        public void setAlpha(int a) {
        }

        @Override
        public void setColorFilter(ColorFilter f) {
        }

        @Override
        public int getOpacity() {
            return PixelFormat.TRANSLUCENT;
        }

        @Override
        public void getOutline(Outline o) {
            o.setEmpty(); // la forme reste celle du panneau
        }
    }

    /** Forme du panneau (coins arrondis selon sa position). */
    private void shape(Path out, RectF r) {
        float c = Math.max(0f, store.panelRadius() * dp - r.left);
        float t = s.top ? 0f : c, b = s.top || s.center ? c : 0f;
        out.reset();
        out.addRoundRect(r, new float[]{t, t, t, t, b, b, b, b}, Path.Direction.CW);
    }

    /** Derrière le contenu : trois nappes de lumière qui dérivent, et les ondes de frappe. */
    private final class Back extends Layer {
        private final Path clip = new Path();
        private final RectF r = new RectF();
        private final RadialGradient[] glow = new RadialGradient[3];
        private int glowFor;

        @Override
        public void draw(Canvas c) {
            float w = getBounds().width(), h = getBounds().height();
            if (w == 0 || h == 0) return;
            long now = SystemClock.uptimeMillis();
            int col = tint();
            if (glow[0] == null || glowFor != col) {
                glowFor = col;
                float[] hsv = new float[3];
                for (int i = 0; i < 3; i++) { // la couleur et ses deux voisines
                    Color.colorToHSV(col, hsv);
                    hsv[0] = (hsv[0] + (i == 1 ? 32 : i == 2 ? 328 : 0)) % 360f;
                    int k = Color.HSVToColor(hsv);
                    glow[i] = new RadialGradient(0, 0, 1f, new int[]{Tools.withAlpha(k, 105),
                            Tools.withAlpha(k, 38), Tools.withAlpha(k, 0)}, new float[]{0f, 0.5f, 1f}, Shader.TileMode.CLAMP);
                }
            }
            c.save();
            r.set(0, 0, w, h);
            shape(clip, r);
            c.clipPath(clip);
            double t = (now - born) / 1000.0;
            float in = Math.min(1f, (now - born) / 600f);
            p.setStyle(Paint.Style.FILL);
            for (int i = 0; i < 3; i++) {
                float x = w * (0.5f + 0.46f * (float) Math.sin(t * (0.42 + 0.11 * i) + i * 2.1));
                float y = h * (0.5f + 0.5f * (float) Math.cos(t * (0.33 + 0.09 * i) + i * 1.7));
                float rad = w * (0.52f + 0.07f * (float) Math.sin(t * 0.8 + i));
                m.setScale(rad, rad);
                m.postTranslate(x, y);
                glow[i].setLocalMatrix(m);
                p.setShader(glow[i]);
                p.setAlpha((int) (255 * in * strength));
                c.drawCircle(x, y, rad, p);
            }
            p.setShader(null);
            // Ondes de frappe : un anneau de lumière traverse le panneau depuis le curseur.
            p.setStyle(Paint.Style.STROKE);
            for (int i = 0; i < rippleAt.length; i++) {
                float a = (now - rippleAt[i]) / (RIPPLE_MS * speed);
                if (rippleAt[i] == 0 || a >= 1f) continue;
                float e = 1f - (1f - a) * (1f - a), rad = 20 * dp + w * 0.8f * e;
                p.setColor(col);
                p.setAlpha((int) (70 * (1f - a)));
                p.setStrokeWidth(26 * dp * (1f - 0.5f * a));
                c.drawCircle(rippleX[i], rippleY[i], rad, p);
                p.setColor(Color.WHITE);
                p.setAlpha((int) (90 * (1f - a)));
                p.setStrokeWidth(1.4f * dp);
                c.drawCircle(rippleX[i], rippleY[i], rad, p);
            }
            c.restore();
            s.panel.postInvalidateOnAnimation();
        }
    }

    /** Devant : la lumière qui court sur le contour, et le reflet. */
    private final class Front extends Layer {
        private final Path path = new Path();
        private final RectF r = new RectF();
        private final Comet comet = new Comet();
        private final Paint glint = new Paint();

        @Override
        public void draw(Canvas c) {
            int w = getBounds().width(), h = getBounds().height();
            if (w == 0 || h == 0) return;
            long now = SystemClock.uptimeMillis();
            if (glintMode != 0) {
                float gx = FolderWheelView.tiltX(), gy = FolderWheelView.tiltY();
                float shown = Math.min(1f, (float) Math.hypot(gx, gy) * 2.2f) * 0.45f;
                float sw = (now - born - 220) / (900f * speed);
                boolean sweep = sw > 0f && sw < 1f;
                if (shown > 0.02f || sweep) {
                    c.save();
                    r.set(0, 0, w, h);
                    shape(path, r);
                    c.clipPath(path);
                    if (shown > 0.02f) HomeGrid.glint(c, glint, w, h, glintMode, 0.5f + gx * 0.75f + gy * 0.55f, shown, false);
                    if (sweep) {
                        float k = 1f - (1f - sw) * (1f - sw);
                        HomeGrid.glint(c, glint, w, h, glintMode, -0.35f + 1.7f * k, 0.75f, false);
                    }
                    c.restore();
                }
            }
            float in = 1.2f * dp;
            r.set(in, in, w - in, h - in);
            shape(path, r);
            // Un tour rapide à l'ouverture, puis lentement.
            float t = (now - born) / 1000f;
            comet.draw(c, path, w / 2f, h / 2f, 50f * t + 300f * (1f - (float) Math.exp(-2.2f * t)), 2 * dp);
        }
    }

    /** Contour lumineux du champ, en sens inverse de celui du panneau. */
    private final class Rim extends Layer {
        private final float radius, stroke;
        private final int turnMs;
        private final Path path = new Path();
        private final RectF r = new RectF();
        private final Comet comet = new Comet();

        Rim(float radius, float stroke, int turnMs) {
            this.radius = radius;
            this.stroke = stroke;
            this.turnMs = turnMs;
        }

        @Override
        public void draw(Canvas c) {
            float w = getBounds().width(), h = getBounds().height();
            if (w == 0 || h == 0) return;
            r.set(stroke, stroke, w - stroke, h - stroke);
            path.reset();
            path.addRoundRect(r, radius - stroke, radius - stroke, Path.Direction.CW);
            float turn = ((SystemClock.uptimeMillis() - born) % turnMs) / (float) turnMs * 360f;
            comet.draw(c, path, w / 2f, h / 2f, -turn, stroke);
            box.postInvalidateOnAnimation();
        }
    }

    /** Deux traits de lumière opposés sur un contour, avec leur halo. */
    private final class Comet {
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Matrix m = new Matrix();
        private SweepGradient sweep;
        private int sweepFor;

        void draw(Canvas c, Path path, float cx, float cy, float deg, float stroke) {
            int col = tint();
            if (sweep == null || sweepFor != col) {
                sweepFor = col;
                int none = Tools.withAlpha(col, 0), hot = Color.WHITE;
                sweep = new SweepGradient(0, 0,
                        new int[]{none, col, hot, col, none, none, col, hot, col, none, none},
                        new float[]{0f, 0.08f, 0.12f, 0.16f, 0.24f, 0.5f, 0.58f, 0.62f, 0.66f, 0.74f, 1f});
            }
            m.setRotate(deg);
            m.postTranslate(cx, cy);
            sweep.setLocalMatrix(m);
            p.setStyle(Paint.Style.STROKE);
            p.setShader(sweep);
            p.setAlpha((int) (70 * strength));
            p.setStrokeWidth(stroke * 4f);
            c.drawPath(path, p);
            p.setAlpha((int) (235 * strength));
            p.setStrokeWidth(stroke);
            c.drawPath(path, p);
        }
    }
}

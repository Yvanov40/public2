package fr.minilauncher;

import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Outline;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.RectF;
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

    private final Sheet s;
    private final Store store;
    private final View box;
    private final EditText field;
    private final float dp, speed, strength;
    private final long born = SystemClock.uptimeMillis();
    private final int glintMode;

    private final Glass glass;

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
        return enabled(st) ? new PanelFx(s, s.field, st) : null;
    }

    private PanelFx(Sheet s, EditText field, Store st) {
        this.s = s;
        this.field = field;
        store = st;
        // Recherche d'applis : la capsule contient la loupe et le champ ; ailleurs, le champ seul.
        box = field == null ? null : field == s.field ? field : (View) field.getParent();
        dp = s.dp;
        speed = st.speedFactor();
        glintMode = st.num("glint", 1);
        strength = field == null ? 0.65f : 1f;
        glass = new Glass(dp);
        glass.reset(s.tint);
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

        if (field.getHint() == null) return;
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
        glass.tint(app == null ? s.accent : HomeGrid.dominant(app));
    }

    /** Listes filtrées : l'orbite entoure l'icône de la première ligne trouvée (null : aucune). */
    void leadRow(View row) {
        if (row == led) return;
        if (led != null) led.setForeground(null);
        led = row;
        if (row != null) row.setForeground(new Mark(row));
    }

    private View led;

    /** Une lettre tapée ou effacée : une onde part du curseur, la loupe tressaille. */
    void key() {
        int[] at = new int[2], o = new int[2];
        field.getLocationInWindow(at);
        s.panel.getLocationInWindow(o);
        float x = at[0] - o[0] + field.getTotalPaddingLeft();
        android.text.Layout l = field.getLayout();
        int sel = field.getSelectionEnd();
        if (l != null && sel >= 0 && sel <= l.getText().length()) x += l.getPrimaryHorizontal(sel) - field.getScrollX();
        glass.ripple(x, at[1] - o[1] + field.getHeight() / 2f);
        if (box == field) return;
        View lens = ((ViewGroup) box).getChildAt(0);
        lens.animate().cancel();
        lens.setRotation(-22f);
        lens.setScaleX(1.25f);
        lens.setScaleY(1.25f);
        lens.animate().rotation(0f).scaleX(1f).scaleY(1f).setDuration((long) (380 * speed))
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

    // ------------------------------------------------------------ dessin

    /** Base des calques : transparents, redessinés à chaque image tant que le panneau est affiché. */
    private abstract static class Layer extends Drawable {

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

    /** Image suivante : pleine cadence quand il se passe quelque chose, 60 par seconde au plus sinon. */
    private void next(View v) {
        if (glass.busy()) v.postInvalidateOnAnimation();
        else v.postInvalidateDelayed(16);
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

        @Override
        public void draw(Canvas c) {
            float w = getBounds().width(), h = getBounds().height();
            if (w == 0 || h == 0) return;
            r.set(0, 0, w, h);
            shape(clip, r);
            glass.back(c, clip, 0, 0, w, h, strength, speed);
            next(s.panel);
        }
    }

    /** Orbite autour de l'icône d'une ligne. */
    private final class Mark extends Layer {
        private final View row, icon;
        private final long since = SystemClock.uptimeMillis();
        private final int[] at = new int[2], o = new int[2];

        Mark(View row) {
            this.row = row;
            icon = image(row);
        }

        private View image(View v) {
            if (v instanceof android.widget.ImageView) return v;
            if (v instanceof ViewGroup) for (int i = 0; i < ((ViewGroup) v).getChildCount(); i++) {
                View f = image(((ViewGroup) v).getChildAt(i));
                if (f != null) return f;
            }
            return null;
        }

        @Override
        public void draw(Canvas c) {
            if (icon == null) return;
            icon.getLocationInWindow(at);
            row.getLocationInWindow(o);
            Fx.orbit(c, dp, at[0] - o[0] + icon.getWidth() / 2f, at[1] - o[1] + icon.getHeight() / 2f,
                    icon.getWidth() / 2f, s.accent, 1f, Fx.ping(since), 5 * dp);
            row.postInvalidateOnAnimation();
        }
    }

    /** Devant : la lumière qui court sur le contour, et le reflet. */
    private final class Front extends Layer {
        private final Path path = new Path();
        private final RectF r = new RectF();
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
            glass.rim(c, path, w / 2f, h / 2f, strength);
        }
    }

    /** Contour lumineux du champ, en sens inverse de celui du panneau. */
    private final class Rim extends Layer {
        private final float radius, stroke;
        private final int turnMs;
        private final Path path = new Path();
        private final RectF r = new RectF();
        private final Fx.Comet comet = new Fx.Comet();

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
            comet.draw(c, path, w / 2f, h / 2f, -turn, stroke, glass.color(), strength);
            next(box);
        }
    }
}

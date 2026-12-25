package fr.minilauncher;

import android.app.Activity;
import android.app.Dialog;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.text.Editable;
import android.text.InputType;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Panneau qui monte du bas de l'écran, dans le style des réglages : titre, liste de lignes
 * (avec icône, pastille de couleur, coche, ou en rouge), recherche facultative.
 * Remplace les listes Android par défaut.
 */
final class Sheet {

    // Couleurs du thème choisi (Réglages > Panneaux), mises à jour à chaque ouverture.
    static int CARD = 0xFF1A1C23;
    static int TEXT = 0xFFF2F3F7;
    static int MUTED = 0xFF8C92A3;
    static int DIVIDER = 0xFF272A34;
    static int FIELD = 0xFF242730;   // champ de saisie, cartes
    static int HANDLE = 0xFF3A3D48;  // poignée, fond de case
    static int SUBTLE = 0xFF5C6273;  // chevrons, contours
    static int RIPPLE = 0x22FFFFFF;
    static final int DANGER = 0xFFFF8F8F;

    static final String[] THEMES = {"Sombre", "Noir", "Anthracite", "Bleu nuit", "Clair"};
    private static final int[][] PALETTES = {
            // fond, texte, secondaire, séparateur, champ, poignée, discret
            {0x1A1C23, 0xFFF2F3F7, 0xFF8C92A3, 0xFF272A34, 0xFF242730, 0xFF3A3D48, 0xFF5C6273},
            {0x000000, 0xFFF2F3F7, 0xFF8C92A3, 0xFF1E1F24, 0xFF16171B, 0xFF33353D, 0xFF5C6273},
            {0x2A2C33, 0xFFF2F3F7, 0xFF9AA0B0, 0xFF383B45, 0xFF34373F, 0xFF4A4D58, 0xFF6A7080},
            {0x141B33, 0xFFEEF1FA, 0xFF8E98B8, 0xFF222B48, 0xFF1E2641, 0xFF34406A, 0xFF5A668E},
            {0xF6F7FA, 0xFF15171C, 0xFF6B7080, 0xFFE2E4EA, 0xFFE9EBF0, 0xFFC9CCD5, 0xFF9AA0AE}};

    static void applyTheme(Store st) {
        int[] p = PALETTES[Math.max(0, Math.min(PALETTES.length - 1, st.panelTheme()))];
        int alpha = (int) (255 * Math.max(50, Math.min(100, st.panelAlpha())) / 100f);
        CARD = (alpha << 24) | p[0];
        TEXT = p[1];
        MUTED = p[2];
        DIVIDER = p[3];
        FIELD = p[4];
        HANDLE = p[5];
        SUBTLE = p[6];
        RIPPLE = st.panelTheme() == 4 ? 0x1A000000 : 0x22FFFFFF;
    }

    /** Panneaux ouverts : le bouton Accueil les ferme tous. */
    private static final List<java.lang.ref.WeakReference<Sheet>> OPEN = new ArrayList<>();

    static void dismissAll() {
        for (java.lang.ref.WeakReference<Sheet> r : new ArrayList<>(OPEN)) {
            Sheet s = r.get();
            if (s != null && s.dialog.isShowing()) {
                try {
                    s.dialog.dismiss();
                } catch (RuntimeException ignored) {
                }
            }
        }
        OPEN.clear();
    }

    interface IntCallback {
        void on(int index);
    }

    /** Une ligne de la liste. */
    static final class Item {
        final String label;
        String subtitle;
        Drawable icon;
        int swatch;          // 0 = pas de pastille
        boolean danger, checked, selected;
        Runnable action;

        Item(String label) {
            this.label = label;
        }
    }

    final Activity activity;
    final Dialog dialog;
    final float dp;
    final int accent;
    /** Couleur de la lumière du panneau (celle de l'appli ou du dossier concerné) ; accent sinon. */
    int tint;
    PanelFx fx;
    EditText field; // champ de saisie du panneau : il a les mêmes lumières que la recherche

    // ------------------------------------------------------------ clavier du launcher

    EditText input;          // champ que le clavier du launcher remplit (aussi celui de la recherche)
    Keys keys;
    Runnable enter;          // touche « valider » ; sinon l'action du champ, sinon le clavier se range
    java.util.function.Supplier<List<String>> words; // recherche : noms à reconnaître en glissant (lus hors du fil d'affichage)
    Runnable closed;         // panneau fermé
    Runnable onSystemKeys;   // passage au clavier du téléphone
    private boolean ownKeys; // ce panneau a la place pour le clavier du launcher

    /** Le clavier du launcher sort sous le panneau, qui se pose dessus. */
    void openKeys() {
        if (!ownKeys || keys != null || panel.getParent() == null) return;
        FrameLayout root = (FrameLayout) panel.getParent();
        keys = new Keys(activity, input, tint, top || center, new Keys.Host() {
            @Override
            public void onEnter() {
                if (enter != null) enter.run();
                else if ((input.getImeOptions() & android.view.inputmethod.EditorInfo.IME_MASK_ACTION)
                        == android.view.inputmethod.EditorInfo.IME_ACTION_GO) {
                    input.onEditorAction(android.view.inputmethod.EditorInfo.IME_ACTION_GO);
                } else closeKeys();
            }

            @Override
            public void onSystem() {
                systemKeys();
            }

            @Override
            public void onResize() {
                if (keys == null) return;
                int now = keys.tall();
                if (now == keys.getLayoutParams().height) return;
                keys.getLayoutParams().height = now;
                seat(now);
            }
        });
        List<AppRepository.AppEntry> apps = AppRepository.get(activity).cached();
        java.util.function.Supplier<List<String>> extra = words;
        keys.words(() -> {
            List<String> all = new ArrayList<>();
            for (AppRepository.AppEntry e : apps) all.add(e.label);
            if (extra != null) all.addAll(extra.get());
            return all;
        }, extra != null);
        int h = keys.tall();
        root.addView(keys, new FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, h, Gravity.BOTTOM));
        root.addView(keys.over, new FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT));
        freeze(true);
        seat(h);
        float f = Store.get(activity).speedFactor();
        if (f == 0f) return;
        android.view.animation.Interpolator ease = new android.view.animation.DecelerateInterpolator(2f);
        keys.setTranslationY(h);
        keys.animate().translationY(0f).setDuration((long) (Fx.OPEN_MS * f)).setInterpolator(ease).start();
        if (!top && dialog.isShowing()) { // panneau déjà affiché : il monte avec le clavier
            panel.setTranslationY(center ? h / 2f : h);
            panel.animate().translationY(0f).setDuration((long) (Fx.OPEN_MS * f)).setInterpolator(ease).start();
        }
    }

    /** On tape : l'accueil, caché derrière le flou, s'arrête de bouger (sinon tout est recalculé). */
    static boolean typing;

    private void freeze(boolean on) {
        if (!(activity instanceof HomeActivity) || typing == on) return;
        typing = on;
        if (!on) ((HomeActivity) activity).thaw();
    }

    /** Le clavier se range, le panneau redescend. */
    void closeKeys() {
        if (keys == null) return;
        Keys k = keys;
        keys = null;
        freeze(false);
        ((ViewGroup) k.getParent()).removeView(k.over);
        int h = k.getHeight();
        float f = Store.get(activity).speedFactor();
        seat(0);
        if (f == 0f) {
            ((ViewGroup) k.getParent()).removeView(k);
            return;
        }
        k.animate().translationY(h).setDuration((long) (Fx.CLOSE_MS * f)).withEndAction(() -> {
            if (k.getParent() != null) ((ViewGroup) k.getParent()).removeView(k);
        }).start();
        if (!top) {
            panel.setTranslationY(center ? -h / 2f : -h);
            panel.animate().translationY(0f).setDuration((long) (Fx.CLOSE_MS * f)).start();
        }
    }

    /** Place laissée au clavier sous le panneau. */
    private void seat(int h) {
        FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) panel.getLayoutParams();
        lp.bottomMargin = center ? h / 2 : h; // au milieu, la carte se centre dans la place restante
        panel.setLayoutParams(lp);
        MaxScroll ms = (MaxScroll) scroll;
        int screen = activity.getResources().getDisplayMetrics().heightPixels;
        ms.max = Math.max(px(90), Math.min((int) (screen * 0.80f) - px(150), screen - h - px(top ? 210 : 230)));
        ms.requestLayout();
    }

    /** Clavier du téléphone à la place (emoji, dictée, glissé), pour cette fois. */
    private void systemKeys() {
        closeKeys();
        ownKeys = false;
        input.setShowSoftInputOnFocus(true);
        input.setOnClickListener(null);
        Window w = dialog.getWindow();
        if (w == null) return;
        w.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        w.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        if (onSystemKeys != null) onSystemKeys.run();
        input.requestFocus();
        input.postDelayed(() -> {
            android.view.inputmethod.InputMethodManager im =
                    activity.getSystemService(android.view.inputmethod.InputMethodManager.class);
            if (im != null) im.showSoftInput(input, 0);
        }, 120);
    }

    /** Champ prêt pour la frappe dès l'ouverture : clavier du launcher, sinon celui du téléphone. */
    void typeNow() {
        input.requestFocus();
        if (ownKeys) {
            openKeys();
            return;
        }
        if (dialog.getWindow() != null) {
            dialog.getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE
                    | WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        }
        if (onSystemKeys != null) onSystemKeys.run();
    }

    private void live(EditText e) {
        field = input = e;
        e.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int st, int c, int a) {
            }

            @Override
            public void onTextChanged(CharSequence s, int st, int b, int c) {
            }

            @Override
            public void afterTextChanged(Editable s) {
                if (fx != null) fx.key();
            }
        });
    }
    final LinearLayout panel;
    final LinearLayout content;
    private final ScrollView scroll;

    /** Défilement limité en hauteur : le panneau ne dépasse jamais ~80 % de l'écran. */
    private static final class MaxScroll extends ScrollView {
        int max, fit = Integer.MAX_VALUE; // fit : place réelle quand le clavier est ouvert

        MaxScroll(android.content.Context c) {
            super(c);
        }

        @Override
        protected void onMeasure(int w, int h) {
            super.onMeasure(w, View.MeasureSpec.makeMeasureSpec(Math.min(max, fit), View.MeasureSpec.AT_MOST));
        }
    }

    static final int BOTTOM = 0, TOP = 1, CENTER = 2;
    final boolean top;    // panneau en haut de l'écran au lieu d'en bas
    final boolean center; // carte flottante au milieu (recherche)

    /** Copie d'une icône : chaque vue a la sienne (une icône partagée se fait redimensionner). */
    static Drawable copy(Drawable d) {
        if (d == null) return null;
        Drawable.ConstantState cs = d.getConstantState();
        return cs != null ? cs.newDrawable().mutate() : d;
    }

    Sheet(Activity a, String title, int position) {
        this(a, title, position == TOP, position == CENTER);
    }

    Sheet(Activity a, String title) {
        this(a, title, false);
    }

    Sheet(Activity a, String title, boolean top) {
        this(a, title, top, false);
    }

    private Sheet(Activity a, String title, boolean top, boolean center) {
        activity = a;
        this.top = top;
        this.center = center;
        dp = a.getResources().getDisplayMetrics().density;
        Store st = Store.get(a);
        applyTheme(st);
        accent = tint = st.accent();
        dialog = new Dialog(a) {
            private boolean leaving;

            /** Fermeture : le panneau repart vers son bord (ou rétrécit au centre), puis disparaît. */
            @Override
            public void dismiss() {
                freeze(false);
                float f = Store.get(activity).speedFactor();
                if (leaving || f == 0f || !isShowing() || panel.getHeight() == 0) {
                    super.dismiss();
                    return;
                }
                leaving = true;
                android.view.ViewPropertyAnimator an = panel.animate().setDuration((long) (190 * f))
                        .setInterpolator(new android.view.animation.AccelerateInterpolator(1.6f));
                if (keys != null) {
                    keys.leave();
                    keys.animate().translationY(keys.getHeight()).setDuration((long) (190 * f))
                            .setInterpolator(new android.view.animation.AccelerateInterpolator(1.8f)).start();
                }
                if (Sheet.this.center) an.alpha(0f).scaleX(0.92f).scaleY(0.92f);
                else an.translationY(Sheet.this.top ? -panel.getHeight()
                        : panel.getHeight() + (keys != null ? keys.getHeight() : 0));
                an.withEndAction(() -> {
                    try {
                        super.dismiss();
                    } catch (RuntimeException ignored) {
                    }
                }).start();
            }
        };
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);

        panel = new LinearLayout(a);
        panel.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(CARD);
        float r = st.panelRadius() * dp;
        bg.setCornerRadii(center ? new float[]{r, r, r, r, r, r, r, r}
                : top ? new float[]{0, 0, 0, 0, r, r, r, r} : new float[]{r, r, r, r, 0, 0, 0, 0});
        bg.setStroke(Math.max(1, px(0.8f)), 0x24FFFFFF); // liseré clair, effet verre
        panel.setBackground(bg);
        panel.setClipToOutline(true);
        panel.setPadding(0, top ? px(44) : center ? px(14) : px(10), 0, px(center ? 10 : 16));

        if (!top && !center) {
            // Poignée
            View handle = new View(a);
            GradientDrawable hb = new GradientDrawable();
            hb.setColor(HANDLE);
            hb.setCornerRadius(px(3));
            handle.setBackground(hb);
            LinearLayout.LayoutParams hl = new LinearLayout.LayoutParams(px(38), px(5));
            hl.gravity = Gravity.CENTER_HORIZONTAL;
            hl.bottomMargin = px(10);
            panel.addView(handle, hl);
        }

        if (title != null) {
            TextView t = text(title, 19, TEXT);
            t.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
            t.setSingleLine(true);
            t.setEllipsize(TextUtils.TruncateAt.END);
            t.setPadding(px(22), px(4), px(22), px(10));
            panel.addView(t);
        }

        content = new LinearLayout(a);
        content.setOrientation(LinearLayout.VERTICAL);
        MaxScroll ms = new MaxScroll(a);
        ms.max = (int) (a.getResources().getDisplayMetrics().heightPixels * 0.80f) - px(150);
        scroll = ms;
        scroll.setVerticalScrollBarEnabled(false);
        scroll.addView(content);
        panel.addView(scroll, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));
    }

    int px(float v) {
        return (int) (v * dp);
    }

    TextView text(String s, float sp, int color) {
        TextView t = new TextView(activity);
        t.setText(s);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        t.setTextColor(color);
        return t;
    }

    static void ripple(View v) {
        GradientDrawable mask = new GradientDrawable();
        mask.setColor(Color.WHITE);
        v.setBackground(new RippleDrawable(ColorStateList.valueOf(RIPPLE), null, mask));
    }

    /** Champ de recherche en haut du panneau. */
    EditText addSearch(String hint) {
        EditText e = new EditText(activity);
        e.setHint(hint);
        e.setHintTextColor(MUTED);
        e.setTextColor(TEXT);
        e.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        e.setSingleLine(true);
        e.setInputType(InputType.TYPE_CLASS_TEXT);
        GradientDrawable g = new GradientDrawable();
        g.setColor(FIELD);
        g.setCornerRadius(px(24)); // la capsule de la recherche
        g.setStroke(Math.max(1, px(1.2f)), (accent & 0x00FFFFFF) | 0x88000000);
        e.setBackground(g);
        e.setPadding(px(16), px(12), px(16), px(12));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.setMargins(px(18), 0, px(18), px(10));
        panel.addView(e, panel.indexOfChild(scroll), lp);
        live(e);
        return e;
    }

    /** Une ligne standard. */
    View row(Item it) {
        LinearLayout r = new LinearLayout(activity);
        r.setOrientation(LinearLayout.HORIZONTAL);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setMinimumHeight(px(56));
        r.setPadding(px(22), px(8), px(20), px(8));
        if (it.icon != null) {
            ImageView iv = new ImageView(activity);
            iv.setImageDrawable(copy(it.icon));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(px(36), px(36));
            lp.rightMargin = px(16);
            r.addView(iv, lp);
        } else if (it.swatch != 0) {
            View dot = new View(activity);
            GradientDrawable g = new GradientDrawable();
            g.setShape(GradientDrawable.OVAL);
            g.setColor(it.swatch);
            g.setStroke(px(1), 0x33FFFFFF);
            dot.setBackground(g);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(px(26), px(26));
            lp.rightMargin = px(16);
            r.addView(dot, lp);
        }
        LinearLayout texts = new LinearLayout(activity);
        texts.setOrientation(LinearLayout.VERTICAL);
        TextView t = text(it.label, 16, it.danger ? DANGER : it.selected ? accent : TEXT);
        texts.addView(t);
        if (it.subtitle != null) {
            TextView s = text(it.subtitle, 13, MUTED);
            s.setPadding(0, px(2), 0, 0);
            texts.addView(s);
        }
        r.addView(texts, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        if (it.selected) {
            TextView mark = text("✓", 18, accent);
            r.addView(mark);
        }
        ripple(r);
        return r;
    }

    /** Coche ronde pour les choix multiples. */
    View checkRow(Item it) {
        LinearLayout r = (LinearLayout) row(it);
        View box = new View(activity);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(px(24), px(24));
        lp.leftMargin = px(12);
        r.addView(box, lp);
        Runnable paint = () -> {
            GradientDrawable g = new GradientDrawable();
            g.setShape(GradientDrawable.OVAL);
            if (it.checked) {
                g.setColor(accent);
            } else {
                g.setColor(Color.TRANSPARENT);
                g.setStroke(px(2), SUBTLE);
            }
            box.setBackground(g);
        };
        paint.run();
        r.setOnClickListener(v -> {
            it.checked = !it.checked;
            paint.run();
        });
        return r;
    }

    void addDivider() {
        View line = new View(activity);
        line.setBackgroundColor(DIVIDER);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,
                Math.max(1, px(0.7f)));
        lp.leftMargin = px(22);
        content.addView(line, lp);
    }

    /** Boutons en bas (Annuler / OK). */
    void addButtons(String ok, Runnable onOk) {
        LinearLayout bar = new LinearLayout(activity);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.END);
        bar.setPadding(px(16), px(10), px(16), 0);
        bar.addView(button("Annuler", MUTED, false, v -> dialog.dismiss()));
        bar.addView(button(ok, 0xFF111320, true, v -> {
            dialog.dismiss();
            onOk.run();
        }));
        panel.addView(bar);
    }

    private TextView button(String label, int color, boolean filled, View.OnClickListener l) {
        TextView b = text(label, 15, color);
        b.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        b.setPadding(px(20), px(11), px(20), px(11));
        GradientDrawable g = new GradientDrawable();
        g.setCornerRadius(px(22));
        g.setColor(filled ? accent : Color.TRANSPARENT);
        GradientDrawable mask = new GradientDrawable();
        mask.setCornerRadius(px(22));
        mask.setColor(Color.WHITE);
        b.setBackground(new RippleDrawable(ColorStateList.valueOf(0x33FFFFFF), g, mask));
        b.setOnClickListener(l);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.leftMargin = px(8);
        b.setLayoutParams(lp);
        return b;
    }

    /**
     * Le panneau se tire vers son bord pour le fermer : il suit le doigt (avec une résistance
     * élastique dans l'autre sens) ; lâché assez loin ou d'un geste vif, il se ferme, sinon il
     * revient en place avec un ressort.
     */
    private final class DragRoot extends FrameLayout {
        private float downY, lastY;
        private long lastT;
        private float vel;
        private boolean dragging, onKeys;
        private final float slop = android.view.ViewConfiguration.get(activity).getScaledTouchSlop();

        DragRoot() {
            super(activity);
        }

        /** Le panneau tient toujours entre le haut de l'écran et le clavier : au besoin, sa liste défile. */
        @Override
        protected void onMeasure(int w, int h) {
            MaxScroll ms = (MaxScroll) scroll;
            if (ms.fit != Integer.MAX_VALUE) refit(ms, Integer.MAX_VALUE);
            super.onMeasure(w, h);
            if (keys == null) return;
            // Mesuré sans limite : le panneau seul, pour connaître sa vraie hauteur.
            panel.measure(View.MeasureSpec.makeMeasureSpec(panel.getMeasuredWidth(), View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
            int room = getMeasuredHeight() - getPaddingTop() - getPaddingBottom() - keys.tall() - px(top ? 8 : 16);
            int over = panel.getMeasuredHeight() - room;
            if (over > 0) refit(ms, Math.max(px(60), ms.getMeasuredHeight() - over));
            super.onMeasure(w, h);
        }

        private void refit(MaxScroll ms, int fit) {
            ms.fit = fit;
            for (View v = ms; v != this; v = (View) v.getParent()) v.forceLayout();
        }

        private float dir() {
            return top ? -1f : 1f; // sens de fermeture
        }

        @Override
        public boolean onInterceptTouchEvent(android.view.MotionEvent e) {
            if (e.getActionMasked() == android.view.MotionEvent.ACTION_DOWN) {
                onKeys = keys != null && e.getY() >= keys.getTop();
            }
            if (center || onKeys) return false; // les doigts du clavier restent au clavier
            switch (e.getActionMasked()) {
                case android.view.MotionEvent.ACTION_DOWN:
                    downY = lastY = e.getRawY();
                    lastT = e.getEventTime();
                    dragging = false;
                    break;
                case android.view.MotionEvent.ACTION_MOVE: {
                    float d = (e.getRawY() - downY) * dir();
                    boolean atEdge = top ? !scroll.canScrollVertically(1) : !scroll.canScrollVertically(-1);
                    if (d > slop * 1.5f && atEdge) {
                        dragging = true;
                        return true;
                    }
                    break;
                }
                default:
                    break;
            }
            return false;
        }

        @Override
        public boolean onTouchEvent(android.view.MotionEvent e) {
            if (!dragging) {
                // Toucher à côté du panneau : il se ferme (la fenêtre couvre l'écran, à cause du clavier).
                boolean out = ownKeys && !onKeys && (e.getY() < panel.getTop() || e.getY() > panel.getBottom()
                        || e.getX() < panel.getLeft() || e.getX() > panel.getRight());
                if (out && e.getActionMasked() == android.view.MotionEvent.ACTION_UP) dialog.dismiss();
                return out;
            }
            float y = e.getRawY();
            switch (e.getActionMasked()) {
                case android.view.MotionEvent.ACTION_MOVE: {
                    float dt = Math.max(1, e.getEventTime() - lastT);
                    vel = (y - lastY) / dt * dir();
                    lastY = y;
                    lastT = e.getEventTime();
                    float d = (y - downY) * dir();
                    // Vers l'intérieur : il résiste (élastique).
                    float off = d >= 0 ? d : -(float) Math.sqrt(-d) * 3f;
                    panel.setTranslationY(off * dir());
                    return true;
                }
                case android.view.MotionEvent.ACTION_UP:
                case android.view.MotionEvent.ACTION_CANCEL: {
                    dragging = false;
                    float d = panel.getTranslationY() * dir();
                    if (d > panel.getHeight() * 0.28f || vel > 1.1f) {
                        dialog.dismiss(); // repart vers le bord depuis là où il est
                    } else {
                        panel.animate().translationY(0f).setDuration(320)
                                .setInterpolator(new android.view.animation.OvershootInterpolator(1.6f)).start();
                    }
                    return true;
                }
                default:
                    return true;
            }
        }
    }

    void show() {
        if (fx == null) fx = PanelFx.attach(this);
        FrameLayout root = new DragRoot();
        int screenW = activity.getResources().getDisplayMetrics().widthPixels;
        int cardW = Math.min(screenW - px(32), px(420));
        FrameLayout.LayoutParams pl = new FrameLayout.LayoutParams(
                center ? cardW : FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT,
                center ? Gravity.CENTER : top ? Gravity.TOP : Gravity.BOTTOM);
        root.addView(panel, pl);
        if (center) panel.setElevation(px(12));
        dialog.setContentView(root);
        Window w = dialog.getWindow();
        if (w != null) {
            w.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            ownKeys = input != null && Keys.enabled(activity);
            w.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ownKeys ? ViewGroup.LayoutParams.MATCH_PARENT
                    : ViewGroup.LayoutParams.WRAP_CONTENT);
            if (ownKeys) {
                input.setShowSoftInputOnFocus(false);
                input.setOnClickListener(v -> openKeys());
                w.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN);
                // Si la fenêtre passe sous la barre de navigation, le clavier reste au-dessus.
                root.setOnApplyWindowInsetsListener((v, in) -> {
                    v.setPadding(0, 0, 0, in.getSystemWindowInsetBottom());
                    return in;
                });
            }
            w.setGravity(center ? Gravity.CENTER : top ? Gravity.TOP : Gravity.BOTTOM);
            boolean spring = Store.get(activity).speedFactor() != 0f;
            if (spring) w.setWindowAnimations(0); // notre propre arrivée, avec ressort (voir springIn)
            else w.setWindowAnimations(top || center ? android.R.style.Animation_Dialog : android.R.style.Animation_InputMethod);
            if (top) {
                w.addFlags(WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN);
                w.setStatusBarColor(Color.TRANSPARENT);
            }
            w.setDimAmount(0.55f);
            w.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
            // Android 12+ : le fond devient flou derrière le panneau (si le téléphone le permet).
            Store st = Store.get(activity);
            if (android.os.Build.VERSION.SDK_INT >= 31 && st.blur()) {
                try {
                    WindowManager wm = activity.getSystemService(WindowManager.class);
                    if (wm != null && wm.isCrossWindowBlurEnabled()) {
                        w.addFlags(WindowManager.LayoutParams.FLAG_BLUR_BEHIND);
                        w.getAttributes().setBlurBehindRadius(px(22));
                        w.setDimAmount(0.38f);
                    }
                } catch (RuntimeException ignored) {
                }
            }
        }
        cascade();
        springIn();
        OPEN.add(new java.lang.ref.WeakReference<>(this));
        dialog.setOnDismissListener(d -> {
            freeze(false);
            for (int i = OPEN.size() - 1; i >= 0; i--) if (OPEN.get(i).get() == this) OPEN.remove(i);
            if (closed != null) closed.run();
        });
        dialog.show();
    }

    /** Arrivée du panneau : il glisse depuis le bord avec un léger ressort (ou grandit au centre). */
    private void springIn() {
        float f = Store.get(activity).speedFactor();
        if (f == 0f) return;
        panel.setAlpha(0f);
        panel.post(() -> {
            float h = Math.max(panel.getHeight(), px(200));
            if (center) {
                panel.setScaleX(0.88f);
                panel.setScaleY(0.88f);
                panel.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration((long) (300 * f))
                        .setInterpolator(new android.view.animation.OvershootInterpolator(1.4f)).start();
            } else {
                panel.setTranslationY(top ? -h : h);
                panel.setAlpha(1f);
                panel.animate().translationY(0f).setDuration((long) (320 * f))
                        .setInterpolator(new android.view.animation.OvershootInterpolator(0.9f)).withLayer().start();
            }
        });
    }

    /** Les lignes du panneau apparaissent l'une après l'autre, en glissant légèrement. */
    private void cascade() {
        float f = Store.get(activity).speedFactor();
        if (f == 0f) return;
        int n = Math.min(content.getChildCount(), 12);
        for (int i = 0; i < n; i++) {
            View v = content.getChildAt(i);
            v.setAlpha(0f);
            v.setTranslationY(px(top ? -10 : 10));
            v.animate().alpha(1f).translationY(0f).setStartDelay((long) ((40 + 22 * i) * f))
                    .setDuration((long) (200 * f)).setInterpolator(new android.view.animation.DecelerateInterpolator(1.6f))
                    .start();
        }
    }

    // ------------------------------------------------------------ raccourcis

    /** Liste simple : un toucher choisit et ferme. */
    static void list(Activity a, String title, String[] labels, IntCallback cb) {
        List<Item> items = new ArrayList<>();
        for (String l : labels) items.add(new Item(l));
        list(a, title, items, cb);
    }

    static void list(Activity a, String title, List<Item> items, IntCallback cb) {
        Sheet s = new Sheet(a, title);
        for (int i = 0; i < items.size(); i++) {
            if (i > 0) s.addDivider();
            View r = s.row(items.get(i));
            int index = i;
            r.setOnClickListener(v -> {
                s.dialog.dismiss();
                cb.on(index);
            });
            s.content.addView(r);
        }
        s.show();
    }

    /** Liste avec pastilles de couleur. */
    static void colors(Activity a, String title, String[] names, int[] colors, int current, IntCallback cb) {
        List<Item> items = new ArrayList<>();
        for (int i = 0; i < names.length; i++) {
            Item it = new Item(names[i]);
            it.swatch = 0xFF000000 | colors[i];
            it.selected = (0xFFFFFF & colors[i]) == (0xFFFFFF & current);
            items.add(it);
        }
        list(a, title, items, cb);
    }

    /** Liste d'applis avec icônes et recherche. */
    static void apps(Activity a, String title, List<AppRepository.AppEntry> apps, Menus.AppCallback cb) {
        Sheet s = new Sheet(a, title);
        EditText search = s.addSearch("Rechercher");
        List<View> rows = new ArrayList<>();
        for (AppRepository.AppEntry e : apps) {
            Item it = new Item(e.label);
            it.icon = e.icon;
            View r = s.row(it);
            r.setTag(fold(e.label));
            r.setOnClickListener(v -> {
                s.dialog.dismiss();
                cb.onApp(e);
            });
            rows.add(r);
            s.content.addView(r);
        }
        s.filterOn(search, rows, apps);
        s.show();
    }

    /** Choix multiple d'applis (cases rondes), avec recherche. */
    static void pickApps(Activity a, String title, List<AppRepository.AppEntry> apps, List<String> selected,
                         Menus.AppsCallback cb) {
        Sheet s = new Sheet(a, title);
        EditText search = s.addSearch("Rechercher");
        List<Item> items = new ArrayList<>();
        List<View> rows = new ArrayList<>();
        for (AppRepository.AppEntry e : apps) {
            Item it = new Item(e.label);
            it.icon = e.icon;
            it.checked = selected.contains(Store.key(e.component));
            items.add(it);
            View r = s.checkRow(it);
            r.setTag(fold(e.label));
            rows.add(r);
            s.content.addView(r);
        }
        s.filterOn(search, rows, apps);
        s.addButtons("OK", () -> {
            List<String> keys = new ArrayList<>();
            for (int i = 0; i < apps.size(); i++) if (items.get(i).checked) keys.add(Store.key(apps.get(i).component));
            cb.onApps(keys);
        });
        s.show();
    }

    /** Saisie d'un nom. */
    static void askName(Activity a, String title, String initial, Menus.NameCallback ok) {
        Sheet s = new Sheet(a, title);
        EditText input = new EditText(a);
        input.setText(initial);
        input.setSelection(initial.length());
        input.setTextColor(TEXT);
        input.setTextSize(TypedValue.COMPLEX_UNIT_SP, 17);
        input.setSingleLine(true);
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        GradientDrawable g = new GradientDrawable();
        g.setColor(FIELD);
        g.setCornerRadius(s.px(24));
        g.setStroke(Math.max(1, s.px(1.2f)), (s.accent & 0x00FFFFFF) | 0x88000000);
        input.setBackground(g);
        input.setPadding(s.px(16), s.px(14), s.px(16), s.px(14));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.setMargins(s.px(18), s.px(4), s.px(18), s.px(4));
        s.content.addView(input, lp);
        s.live(input);
        s.addButtons("OK", () -> {
            String name = input.getText().toString().trim();
            if (!name.isEmpty()) ok.onName(name);
        });
        s.enter = () -> {
            String name = input.getText().toString().trim();
            if (name.isEmpty()) return;
            s.dialog.dismiss();
            ok.onName(name);
        };
        s.show();
        s.typeNow();
    }

    /** Filtre les lignes (étiquette = texte sans accents en minuscules) selon la recherche. */
    void filterOn(EditText search, List<View> rows, List<AppRepository.AppEntry> apps) {
        search.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int st, int c, int a) {
            }

            @Override
            public void onTextChanged(CharSequence s, int st, int b, int c) {
            }

            @Override
            public void afterTextChanged(Editable s) {
                String q = fold(s.toString());
                int first = -1;
                for (int i = 0; i < rows.size(); i++) {
                    View r = rows.get(i);
                    Object tag = r.getTag();
                    boolean ok = q.isEmpty() || (tag instanceof String && ((String) tag).contains(q));
                    r.setVisibility(ok ? View.VISIBLE : View.GONE);
                    if (ok && first < 0) first = i;
                }
                if (keys != null) {
                    String all = null;
                    if (!q.isEmpty()) {
                        StringBuilder b = new StringBuilder();
                        for (View r : rows) if (r.getTag() instanceof String) b.append(r.getTag()).append('\n');
                        String hay = b.toString();
                        b.setLength(0);
                        for (char c = 'a'; c <= 'z'; c++) if (hay.contains(q + c)) b.append(c);
                        all = b.length() == 0 ? null : b.toString();
                    }
                    keys.guide(all, (char) 0, q.isEmpty() || first < 0 ? accent : Glass.tone(apps.get(first), accent));
                }
                if (fx == null) return;
                // La première trouvée donne sa couleur au panneau, l'orbite l'entoure.
                boolean lead = !q.isEmpty() && first >= 0;
                fx.lead(lead ? apps.get(first) : null);
                fx.leadRow(lead ? rows.get(first) : null);
            }
        });
    }

    static String fold(String s) {
        return Normalizer.normalize(s, Normalizer.Form.NFD).replaceAll("\\p{M}", "").toLowerCase(Locale.ROOT);
    }
}

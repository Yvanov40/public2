package app.clavier;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.Switch;
import android.widget.TextView;

/** Éléments d'interface partagés par le panneau rapide et l'écran de réglages, aux couleurs du thème. */
final class Ui {
    final Context c;
    final Palette p;
    final SharedPreferences sp;
    final float dp;
    static final Typeface MOYEN = Typeface.create("sans-serif-medium", Typeface.NORMAL);

    Ui(Context c, Palette p) {
        this.c = c;
        this.p = p;
        this.sp = Prefs.sp(c);
        this.dp = c.getResources().getDisplayMetrics().density;
    }

    int px(float v) { return Math.round(v * dp); }

    static LinearLayout.LayoutParams lp(int w, int h, float weight) { return new LinearLayout.LayoutParams(w, h, weight); }

    TextView text(String s, float size, int color, boolean medium) {
        TextView t = new TextView(c);
        t.setText(s);
        t.setTextSize(size);
        t.setTextColor(color);
        t.setTypeface(medium ? MOYEN : Typeface.DEFAULT);
        return t;
    }

    Drawable round(int color, float r) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(r * dp);
        return g;
    }

    Drawable gradient(float r) {
        GradientDrawable g = new GradientDrawable(GradientDrawable.Orientation.TL_BR, new int[]{p.accent, p.accent2});
        g.setCornerRadius(r * dp);
        return g;
    }

    Drawable ripple(Drawable bg, float r) {
        return new RippleDrawable(ColorStateList.valueOf(Palette.alpha(p.text, 0.16f)), bg, round(0xFFFFFFFF, r));
    }

    LinearLayout row() {
        LinearLayout l = new LinearLayout(c);
        l.setGravity(Gravity.CENTER_VERTICAL);
        return l;
    }

    LinearLayout col() {
        LinearLayout l = new LinearLayout(c);
        l.setOrientation(LinearLayout.VERTICAL);
        return l;
    }

    TextView button(String label, boolean primary, View.OnClickListener l) {
        TextView t = text(label, 14.5f, primary ? p.onAccent : p.text, true);
        t.setGravity(Gravity.CENTER);
        t.setPadding(px(16), px(12), px(16), px(12));
        t.setMinHeight(px(46));
        t.setBackground(ripple(primary ? gradient(14) : round(p.keySpecial, 14), 14));
        t.setOnClickListener(l);
        return t;
    }

    /** Icône ronde cliquable. */
    View iconButton(String icon, String desc, View.OnClickListener l) {
        IconView v = new IconView(c, icon, p.text, 20 * dp);
        v.setBackground(ripple(round(p.keySpecial, 21), 21));
        v.setContentDescription(desc);
        v.setOnClickListener(l);
        return v;
    }

    /** Tuile marche/arrêt : icône + libellé. */
    View tile(String icon, String label, boolean on, View.OnClickListener l) {
        LinearLayout t = col();
        t.setGravity(Gravity.CENTER);
        t.setPadding(px(4), px(9), px(4), px(8));
        IconView i = new IconView(c, icon, on ? p.onAccent : p.text, 21 * dp);
        t.addView(i, lp(px(24), px(24), 0));
        TextView s = text(label, 11.5f, on ? p.onAccent : p.text, true);
        s.setSingleLine(true);
        s.setEllipsize(TextUtils.TruncateAt.END);
        s.setPadding(0, px(4), 0, 0);
        t.addView(s, lp(-2, -2, 0));
        t.setBackground(ripple(on ? gradient(15) : round(p.key, 15), 15));
        t.setContentDescription(label + (on ? ", activé" : ", désactivé"));
        t.setOnClickListener(l);
        return t;
    }

    void toggle(LinearLayout parent, String nom, String label, String sub, boolean def) {
        String key = Prefs.cle(c, nom);
        LinearLayout r = row();
        r.setPadding(0, px(9), 0, px(9));
        LinearLayout tx = col();
        tx.addView(text(label, 15.5f, p.text, false));
        if (sub != null) {
            TextView s = text(sub, 12.5f, p.dim, false);
            s.setPadding(0, px(2), 0, 0);
            tx.addView(s);
        }
        r.addView(tx, lp(0, -2, 1));
        Switch s = new Switch(c);
        s.setChecked(sp.getBoolean(key, def));
        int[][] st = {{android.R.attr.state_checked}, {}};
        s.setThumbTintList(new ColorStateList(st, new int[]{p.accent, Palette.mix(p.dim, p.key, 0.35f)}));
        s.setTrackTintList(new ColorStateList(st, new int[]{Palette.alpha(p.accent, 0.5f), Palette.alpha(p.dim, 0.4f)}));
        s.setContentDescription(label);
        s.setOnCheckedChangeListener((v, on) -> sp.edit().putBoolean(key, on).apply());
        r.addView(s);
        r.setOnClickListener(v -> s.toggle());
        parent.addView(r);
    }

    void slider(LinearLayout parent, String nom, String label, int min, int max, int def, String unit) {
        String key = Prefs.cle(c, nom);
        LinearLayout h = row();
        h.setPadding(0, px(9), 0, px(2));
        int val = Math.max(min, Math.min(max, sp.getInt(key, def)));
        h.addView(text(label, 15.5f, p.text, false), lp(0, -2, 1));
        TextView v = text(val + unit, 14, p.accent, true);
        h.addView(v);
        parent.addView(h);
        SeekBar s = new SeekBar(c);
        s.setMax(max - min);
        s.setProgress(val - min);
        s.setProgressTintList(ColorStateList.valueOf(p.accent));
        s.setThumbTintList(ColorStateList.valueOf(p.accent));
        s.setProgressBackgroundTintList(ColorStateList.valueOf(p.dim));
        s.setContentDescription(label);
        s.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar b, int x, boolean u) { v.setText((x + min) + unit); }
            @Override public void onStartTrackingTouch(SeekBar b) { }
            @Override public void onStopTrackingTouch(SeekBar b) { sp.edit().putInt(key, b.getProgress() + min).apply(); }
        });
        parent.addView(s, lp(-1, px(34), 0));
    }

    /** Boutons côte à côte. Un défaut entier = réglage stocké en entier. */
    void choice(LinearLayout parent, String nom, String label, String[] values, String[] labels, Object def) {
        String key = Prefs.cle(c, nom);
        TextView t = text(label, 15.5f, p.text, false);
        t.setPadding(0, px(9), 0, px(7));
        parent.addView(t);
        LinearLayout r = row();
        r.setBackground(round(Palette.alpha(p.dim, 0.16f), 13));
        r.setPadding(px(3), px(3), px(3), px(3));
        boolean isInt = def instanceof Integer;
        String cur = isInt ? String.valueOf(sp.getInt(key, (Integer) def)) : sp.getString(key, (String) def);
        TextView[] all = new TextView[values.length];
        for (int i = 0; i < values.length; i++) {
            final int k = i;
            TextView b = all[i] = text(labels[i], 13.5f, p.text, true);
            b.setGravity(Gravity.CENTER);
            b.setMinHeight(px(38));
            b.setOnClickListener(v -> {
                if (isInt) sp.edit().putInt(key, Integer.parseInt(values[k])).apply();
                else sp.edit().putString(key, values[k]).apply();
                for (int j = 0; j < all.length; j++) segment(all[j], j == k);
            });
            segment(b, values[i].equals(cur));
            r.addView(b, lp(0, -2, 1));
        }
        parent.addView(r, lp(-1, -2, 0));
        parent.addView(new View(c), lp(1, px(6), 0));
    }

    void forme(LinearLayout parent) {
        choice(parent, "forme", ClavierView.couche(c) ? "Forme, téléphone couché" : "Forme, téléphone droit", new String[]{"normal", "mini", "volant"}, new String[]{"Normal", "Mini", "Volant"}, "normal");
        slider(parent, "volVoile", "Transparence du clavier volant", 0, 90, 45, " %");
    }

    /** Réglages du clavier quand le téléphone est couché. */
    void paysage(LinearLayout parent) {
        choice(parent, "paysage", "Téléphone couché", new String[]{"deux", "groupe", "large"}, new String[]{"Deux pouces", "Groupé", "Pleine largeur"}, "deux");
        slider(parent, "paysageHaut", "Part de l'écran, téléphone couché", 35, 65, 45, " %");
    }

    private void segment(TextView b, boolean on) {
        b.setBackground(on ? gradient(10) : null);
        b.setTextColor(on ? p.onAccent : p.text);
    }

    /** Rangée de vignettes de thèmes. */
    LinearLayout themes() {
        LinearLayout tout = col(), r = null; // deux rangées : moins à faire défiler
        String cur = sp.getString("theme", "auto");
        for (int i = 0; i < Palette.IDS.length; i++) {
            String id = Palette.IDS[i];
            if (i % ((Palette.IDS.length + 1) / 2) == 0) {
                r = row();
                if (i > 0) r.setPadding(0, px(9), 0, 0);
                tout.addView(r);
            }
            LinearLayout it = col();
            it.setGravity(Gravity.CENTER_HORIZONTAL);
            Vignette v = new Vignette(c, Palette.of(c, id), id.equals(cur) ? p.accent : 0);
            it.addView(v, lp(px(66), px(48), 0));
            TextView t = text(Palette.NOMS[i], 11.5f, id.equals(cur) ? p.text : p.dim, true);
            t.setPadding(0, px(4), 0, 0);
            it.addView(t, lp(-2, -2, 0));
            it.setContentDescription("Thème " + Palette.NOMS[i]);
            it.setOnClickListener(x -> sp.edit().putString("theme", id).apply());
            LinearLayout.LayoutParams l = lp(px(70), -2, 0);
            l.setMarginEnd(px(5));
            r.addView(it, l);
        }
        return tout;
    }

    static void remove(View v) {
        if (v != null && v.getParent() instanceof ViewGroup) ((ViewGroup) v.getParent()).removeView(v);
    }

    static final class IconView extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final String icon;
        private final int color;
        private final float size;

        IconView(Context c, String icon, int color, float size) {
            super(c);
            this.icon = icon;
            this.color = color;
            this.size = size;
        }

        @Override protected void onDraw(Canvas c) { Icones.draw(c, icon, getWidth() / 2f, getHeight() / 2f, size, color, false, paint); }
    }

    /** Mini-clavier aux couleurs d'un thème. */
    static final class Vignette extends View {
        private final Paint q = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Palette p;
        private final int ring;

        Vignette(Context c, Palette p, int ring) {
            super(c);
            this.p = p;
            this.ring = ring;
        }

        @Override
        protected void onDraw(Canvas c) {
            float d = getResources().getDisplayMetrics().density, w = getWidth(), h = getHeight(), m = 3.5f * d;
            q.setStyle(Paint.Style.FILL);
            q.setShader(new LinearGradient(0, 0, 0, h, p.bg1, p.bg2, Shader.TileMode.CLAMP));
            c.drawRoundRect(m, m, w - m, h - m, 10 * d, 10 * d, q);
            q.setShader(null);
            float x0 = m + 5 * d, kw = (w - 2 * x0) / 5, kh = (h - 2 * m - 10 * d) / 3;
            for (int r = 0; r < 3; r++)
                for (int k = 0; k < 5; k++) {
                    if (r == 2 && k > 0 && k < 4) continue;
                    q.setColor(r == 2 ? (k == 4 ? p.accent : p.keySpecial) : p.key);
                    key(c, x0 + k * kw, m + 5 * d + r * kh, kw, kh, d);
                }
            q.setColor(p.key);
            key(c, x0 + kw, m + 5 * d + 2 * kh, 3 * kw, kh, d);
            q.setStyle(Paint.Style.STROKE);
            q.setStrokeWidth(ring != 0 ? 2.4f * d : d);
            q.setColor(ring != 0 ? ring : Palette.alpha(p.dim, p.verre ? 0.9f : 0.35f));
            float e = ring != 0 ? 1.3f * d : m;
            c.drawRoundRect(e, e, w - e, h - e, 12 * d, 12 * d, q);
        }

        private void key(Canvas c, float x, float y, float w, float h, float d) {
            float k = p.rond ? 20 * d : 2.5f * d;
            c.drawRoundRect(x + d, y + d, x + w - d, y + h - d, k, k, q);
            if (!p.contour && !p.verre || q.getColor() == p.accent) return;
            int plein = q.getColor();
            q.setStyle(Paint.Style.STROKE);
            q.setStrokeWidth(0.8f * d);
            q.setColor(Palette.alpha(p.text, 0.3f));
            c.drawRoundRect(x + d, y + d, x + w - d, y + h - d, k, k, q);
            q.setStyle(Paint.Style.FILL);
            q.setColor(plein);
        }
    }
}

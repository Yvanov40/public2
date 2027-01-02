package app.clavier;

import android.content.Context;
import android.view.Gravity;
import android.view.View;
import android.view.animation.DecelerateInterpolator;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

/** Réglages rapides affichés par-dessus les touches (appui long sur ?123). */
final class Panneau extends FrameLayout {

    interface Actions {
        void fermer();
        void changerClavier();
        void tousLesReglages(boolean maj);
    }

    private final ScrollView sv;
    private final HorizontalScrollView hs;

    Panneau(Context c, Palette p, Prefs f, Actions a, boolean entree) {
        super(c);
        Ui ui = new Ui(c, p);
        setBackground(new android.graphics.drawable.GradientDrawable(
                android.graphics.drawable.GradientDrawable.Orientation.TOP_BOTTOM, new int[]{p.bg1, p.bg2}));
        setClickable(true);
        LinearLayout root = ui.col();
        addView(root, new LayoutParams(-1, -1));

        LinearLayout h = ui.row();
        h.setPadding(ui.px(16), ui.px(6), ui.px(8), ui.px(4));
        h.addView(ui.text("Réglages rapides", 16.5f, p.text, true), Ui.lp(0, -2, 1));
        MiseAJour.Info maj = MiseAJour.enAttente(c);
        if (maj != null) {
            TextView b = ui.button("Mettre à jour", true, v -> a.tousLesReglages(true));
            b.setMinHeight(0);
            b.setTextSize(13);
            b.setPadding(ui.px(14), ui.px(8), ui.px(14), ui.px(8));
            LinearLayout.LayoutParams l = Ui.lp(-2, -2, 0);
            l.setMarginEnd(ui.px(8));
            h.addView(b, l);
        }
        h.addView(ui.iconButton(Icones.FERMER, "Fermer", v -> a.fermer()), Ui.lp(ui.px(42), ui.px(42), 0));
        root.addView(h);

        sv = new ScrollView(c);
        sv.setVerticalScrollBarEnabled(false);
        root.addView(sv, Ui.lp(-1, 0, 1));
        LinearLayout body = ui.col();
        body.setPadding(ui.px(12), ui.px(2), ui.px(12), ui.px(14));
        sv.addView(body);

        if (ClavierView.couche(c)) ui.paysage(body);
        hs = new HorizontalScrollView(c);
        hs.setHorizontalScrollBarEnabled(false);
        hs.addView(ui.themes());
        body.addView(hs);

        Object[][] t = {
                {Icones.UNE_MAIN, "Une main", "oneHand", f.oneHand}, {Icones.T9, "T9", "t9Mode", f.t9Mode},
                {Icones.CHIFFRES, "Chiffres", "numberRow", f.numberRow}, {Icones.VIBRER, "Vibreur", "vibrate", f.vibrate > 0},
                {Icones.SON, "Son", "sound", f.sound}, {Icones.TRACE, "Trace", "trail", f.trail},
                {Icones.GLOBE, "Anglais", "english", f.english}, {Icones.CLAVIER, "Contours", "borders", f.borders},
        };
        LinearLayout r = null;
        for (int i = 0; i < t.length; i++) {
            if (i % 4 == 0) {
                r = ui.row();
                LinearLayout.LayoutParams l = Ui.lp(-1, -2, 0);
                l.topMargin = ui.px(i == 0 ? 12 : 8);
                body.addView(r, l);
            }
            String key = Prefs.cle(c, (String) t[i][2]);
            boolean on = (Boolean) t[i][3];
            View v = ui.tile((String) t[i][0], (String) t[i][1], on, x -> {
                if (key.equals("vibrate")) ui.sp.edit().putInt(key, on ? 0 : 12).apply();
                else ui.sp.edit().putBoolean(key, !on).apply();
            });
            LinearLayout.LayoutParams l = Ui.lp(0, -2, 1);
            if (i % 4 != 3) l.setMarginEnd(ui.px(8));
            r.addView(v, l);
        }
        View globe = ui.button("Changer de clavier", false, v -> a.changerClavier());
        LinearLayout.LayoutParams lg = Ui.lp(-1, -2, 0);
        lg.topMargin = ui.px(10);
        body.addView(globe, lg);
        ui.forme(body);
        if (!ClavierView.couche(c)) if (f.oneHand || f.t9Mode) ui.slider(body, "oneHandWidth", "Largeur (une main et T9)", 45, 100, 78, " %");
        else ui.slider(body, "largeur", "Largeur du clavier", 50, 100, 100, " %");
        if (!ClavierView.couche(c)) ui.slider(body, "keyHeight", "Hauteur des touches", 38, 72, 54, " dp");
        LinearLayout b = ui.row();
        b.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams l = Ui.lp(0, -2, 1);
        l.setMarginEnd(ui.px(8));
        b.addView(ui.button("Mises à jour", false, v -> a.tousLesReglages(true)), l);
        b.addView(ui.button("Tous les réglages", false, v -> a.tousLesReglages(false)), Ui.lp(0, -2, 1));
        LinearLayout.LayoutParams lb = Ui.lp(-1, -2, 0);
        lb.topMargin = ui.px(10);
        body.addView(b, lb);

        if (entree && f.anim) {
            setAlpha(0);
            setTranslationY(ui.px(48));
            animate().alpha(1).translationY(0).setDuration(230).setInterpolator(new DecelerateInterpolator(2f));
        }
    }

    int[] position() { return new int[]{sv.getScrollY(), hs.getScrollX()}; }

    void replacer(int[] pos) {
        post(() -> { sv.scrollTo(0, pos[0]); hs.scrollTo(pos[1], 0); });
    }

    void sortir(boolean anim, Runnable fin) {
        if (!anim) { fin.run(); return; }
        animate().alpha(0).translationY(getHeight() * 0.18f).setDuration(150).withEndAction(fin);
    }
}

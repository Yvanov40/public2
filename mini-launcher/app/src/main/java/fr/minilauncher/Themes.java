package fr.minilauncher;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Shader;
import android.view.View;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;

/**
 * Thèmes complets : un seul choix règle la couleur d'accent, les reflets, l'encre et le style
 * de l'horloge, le ciel, l'aurore, les effets de saison, le relief, les couleurs des cercles, de
 * l'alphabet et des panneaux. Chaque réglage reste modifiable ensuite.
 */
final class Themes {

    static final String[] NAMES = {"Classique", "Verre", "Néon", "Papier", "Nuit polaire", "Aurore boréale",
            "Coucher de soleil"};

    // accent, reflets, encre, ciel, aurore (0 = éteinte), saison, relief, style horloge,
    // fond des cercles, opacité, fond de l'alphabet, opacité, lettres, panneaux, assombrissement
    private static final int[][] T = {
            {0xFF8FA6FF, 1, 0, 0, 45, 0, 1, 0, 0x1B1D26, 92, 0x1B1D26, 88, 0xFFFFFFFF, 0, 65},
            {0xFF9FD8FF, 1, 2, 0, 30, 0, 1, 1, 0x2A3040, 62, 0x3A4256, 50, 0xFFFFFFFF, 2, 50},
            {0xFFFF4FD8, 2, 3, 0, 90, 5, 1, 2, 0x07040F, 94, 0x000000, 75, 0xFFFF9BE6, 1, 78},
            {0xFFD9874A, 1, 0, 0, 0, 5, 0, 4, 0xF2EEE6, 96, 0xF2EEE6, 88, 0xFF2A2420, 4, 30},
            {0xFF7FE3FF, 2, 4, 1, 60, 1, 1, 1, 0x182040, 90, 0x182040, 70, 0xFFFFFFFF, 3, 65},
            {0xFF7EE0A1, 2, 3, 1, 100, 0, 1, 1, 0x0E2A22, 88, 0x0E2A22, 70, 0xFFCFFFE6, 3, 60},
            {0xFFFFB86B, 1, 2, 1, 50, 0, 1, 0, 0x3A1420, 88, 0x3A1420, 70, 0xFFFFFFFF, 0, 60},
    };

    // Couleurs de l'aperçu (haut, bas) de chaque thème.
    private static final int[][] PREVIEW = {
            {0xFF1E2333, 0xFF0D0F16}, {0xFF5A7A9C, 0xFF1C2433}, {0xFF2A0838, 0xFF05020A},
            {0xFFF6F1E8, 0xFFE6DDCF}, {0xFF0A1230, 0xFF2E3A73}, {0xFF052018, 0xFF1A5A48},
            {0xFF3A2C6E, 0xFFFF7B5C},
    };

    private Themes() {
    }

    static int current(Context c) {
        return Store.get(c).num("theme", -1);
    }

    static void apply(Context c, int i) {
        Store s = Store.get(c);
        int[] t = T[i];
        s.setNum("theme", i);
        s.setNum(Store.ACCENT, t[0]);
        s.setNum("glint", t[1]);
        s.setNum("clockInk", t[2]);
        s.setFlag("sky", t[3] == 1);
        s.setFlag("aurora", t[4] > 0);
        if (t[4] > 0) s.setNum("auroraLevel", t[4]);
        s.setNum("season", t[5]);
        s.setFlag("icons3d", t[6] == 1);
        s.setNum("clockStyle", t[7]);
        s.setNum(Store.F_BG, t[8]);
        s.setNum(Store.F_BG_ALPHA, t[9]);
        s.setNum(Store.STRIP_BG, t[10]);
        s.setNum(Store.STRIP_ALPHA, t[11]);
        s.setNum(Store.STRIP_FG, t[12]);
        s.setNum(Store.PANEL_THEME, t[13]);
        s.setNum(Store.DIM, t[14]);
    }

    /** Rangée de cartes d'aperçu ; toucher une carte applique le thème, puis after. */
    static View row(Context c, Runnable after) {
        float dp = c.getResources().getDisplayMetrics().density;
        HorizontalScrollView hs = new HorizontalScrollView(c);
        hs.setHorizontalScrollBarEnabled(false);
        LinearLayout row = new LinearLayout(c);
        row.setPadding((int) (12 * dp), (int) (10 * dp), (int) (12 * dp), (int) (12 * dp));
        int cur = current(c);
        for (int i = 0; i < NAMES.length; i++) {
            int index = i;
            Card card = new Card(c, i, i == cur);
            card.setOnClickListener(v -> {
                Haptics.play(v, android.view.HapticFeedbackConstants.CONFIRM);
                v.animate().scaleX(0.92f).scaleY(0.92f).setDuration(90).withEndAction(() ->
                        v.animate().scaleX(1f).scaleY(1f).setDuration(260)
                                .setInterpolator(new android.view.animation.OvershootInterpolator(3f)).start()).start();
                apply(c, index);
                v.postDelayed(after, 220);
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams((int) (92 * dp), (int) (132 * dp));
            lp.rightMargin = (int) (10 * dp);
            row.addView(card, lp);
        }
        hs.addView(row);
        if (cur > 1) hs.post(() -> hs.scrollTo((int) ((cur - 1) * 102 * dp), 0));
        return hs;
    }

    /** Mini accueil du thème : fond, petites icônes, horloge à l'encre, nom. */
    private static final class Card extends View {
        private final int i;
        private final boolean selected;
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF r = new RectF();
        private final float dp;

        Card(Context c, int i, boolean selected) {
            super(c);
            this.i = i;
            this.selected = selected;
            dp = c.getResources().getDisplayMetrics().density;
            setContentDescription("Thème " + NAMES[i]);
        }

        @Override
        protected void onDraw(Canvas c) {
            int w = getWidth(), h = getHeight();
            int[] t = T[i];
            int accent = t[0];
            r.set(dp, dp, w - dp, h - dp);
            p.setShader(new LinearGradient(0, 0, 0, h, PREVIEW[i][0], PREVIEW[i][1], Shader.TileMode.CLAMP));
            c.drawRoundRect(r, 16 * dp, 16 * dp, p);
            p.setShader(null);
            boolean light = i == 3;
            // Horloge à l'encre du thème.
            p.setTextSize(22 * dp);
            p.setTextAlign(Paint.Align.CENTER);
            p.setTypeface(android.graphics.Typeface.create(t[7] == 2 ? "sans-serif-black" : t[7] == 1
                    ? "sans-serif-thin" : "sans-serif-light", android.graphics.Typeface.NORMAL));
            if (t[2] >= 2) {
                p.setShader(new LinearGradient(w * 0.2f, 0, w * 0.8f, 0,
                        new int[]{accent, ClockInk.shift(accent, 70), ClockInk.shift(accent, 150)}, null, Shader.TileMode.CLAMP));
            } else {
                p.setColor(light ? 0xFF2A2420 : Color.WHITE);
            }
            c.drawText("12:30", w / 2f, 38 * dp, p);
            p.setShader(null);
            // Petite grille d'icônes.
            float s = 13 * dp, gap = 7 * dp, x0 = (w - 3 * s - 2 * gap) / 2f;
            for (int k = 0; k < 6; k++) {
                float x = x0 + (k % 3) * (s + gap), y = 52 * dp + (k / 3) * (s + gap);
                p.setColor(k == 1 ? accent : light ? 0xFFCFC4B4 : Tools.blend(0xFF000000 | t[8], Color.WHITE, 0.25f));
                c.drawRoundRect(x, y, x + s, y + s, 4 * dp, 4 * dp, p);
            }
            // Reflet holographique ou brillant en diagonale.
            p.setShader(new LinearGradient(0, h * 0.2f, w, h * 0.7f, t[1] == 2
                    ? new int[]{0, 0x447FE3FF, 0x55FF9BE6, 0x44FFE27A, 0}
                    : new int[]{0, 0, 0x33FFFFFF, 0, 0}, null, Shader.TileMode.CLAMP));
            c.drawRoundRect(r, 16 * dp, 16 * dp, p);
            p.setShader(null);
            // Flocons ou étoiles selon le thème.
            if (t[5] == 1 || t[3] == 1) {
                p.setColor(Color.WHITE);
                for (int k = 0; k < 9; k++) {
                    double sd = Math.sin(k * 12.9898 + i) * 43758.5453;
                    float rx = (float) (sd - Math.floor(sd));
                    p.setAlpha(170);
                    c.drawCircle(r.left + 6 * dp + rx * (w - 12 * dp), 8 * dp + ((k * 37) % 90) * dp * 0.9f, dp * (1f + rx), p);
                }
                p.setAlpha(255);
            }
            // Nom.
            p.setTypeface(android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL));
            p.setTextSize(11.5f * dp);
            p.setColor(light ? 0xFF2A2420 : Color.WHITE);
            c.drawText(NAMES[i], w / 2f, h - 12 * dp, p);
            // Contour : accent épais si sélectionné.
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(selected ? 3 * dp : dp);
            p.setColor(selected ? accent : 0x33FFFFFF);
            c.drawRoundRect(r, 16 * dp, 16 * dp, p);
            p.setStyle(Paint.Style.FILL);
        }
    }
}

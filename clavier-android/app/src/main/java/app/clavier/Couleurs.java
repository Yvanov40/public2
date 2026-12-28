package app.clavier;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.view.Gravity;
import android.view.View;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.TextView;

/** Les couleurs choisies pour chaque thème, et le petit éditeur des réglages. */
final class Couleurs {

    static final String[] ROLES = {"fond", "touches", "lettres", "accent", "reflets", "micro"};
    private static final String[] NOMS = {"Fond", "Touches", "Lettres", "Accent", "Reflets", "Micro"};
    private static final int[] PROPOSEES = {
            0xFFFFFFFF, 0xFFB8BECB, 0xFF5B6270, 0xFF22252E, 0xFF000000,
            0xFFF25F5C, 0xFFFF9466, 0xFFFFC857, 0xFFB5E36B, 0xFF4CC38A, 0xFF5BD5F5,
            0xFF3A86F0, 0xFF6C63F0, 0xFFB08BFF, 0xFFF48FB1, 0xFFD9486A,
            0xFF10304A, 0xFF17302A, 0xFF35191F, 0xFF2A1F4A, 0xFFF6E7D3, 0xFFDDEBFA};

    private Couleurs() {}

    static String cle(String theme, String role) { return "coul." + theme + "." + role; }

    /** La couleur choisie, ou null : celle du thème. */
    static Integer choisie(SharedPreferences sp, String theme, String role) {
        String k = cle(theme, role);
        return sp.contains(k) ? (Integer) (sp.getInt(k, 0) | 0xFF000000) : null;
    }

    static boolean modifie(SharedPreferences sp, String theme) {
        for (String r : ROLES) if (sp.contains(cle(theme, r))) return true;
        return false;
    }

    /** Change quand une couleur du thème change. */
    static String signature(Context c, String theme) {
        SharedPreferences sp = Prefs.sp(c);
        StringBuilder s = new StringBuilder(theme).append(Palette.night(c) ? 'n' : 'j');
        for (String r : ROLES) s.append(',').append(choisie(sp, theme, r));
        return s.toString();
    }

    private static int actuelle(Palette p, String role) {
        switch (role) {
            case "fond": return p.bg1;
            case "touches": return p.key;
            case "lettres": return p.text;
            case "accent": return p.accent;
            case "micro": return p.micro;
            default: return p.reflet;
        }
    }

    /** ouvert : couleur en cours de réglage ou null. choisir : ouvre (ou ferme) une couleur ; refaire : redessine l'écran. */
    static void editeur(LinearLayout carte, Ui ui, Palette p, String theme, String ouvert, java.util.function.Consumer<String> choisir, Runnable refaire) {
        SharedPreferences sp = ui.sp;
        TextView t = ui.text("Couleurs du thème " + nomTheme(theme), 15.5f, p.text, false);
        t.setPadding(0, ui.px(8), 0, ui.px(8));
        carte.addView(t);
        LinearLayout r = ui.row();
        Pastille[] active = {null};
        for (int i = 0; i < ROLES.length; i++) {
            String role = ROLES[i];
            if ((role.equals("reflets") || role.equals("micro")) && !p.verre) continue;
            LinearLayout col = ui.col();
            col.setGravity(Gravity.CENTER_HORIZONTAL);
            Pastille d = new Pastille(ui.c, actuelle(p, role), role.equals(ouvert) ? p.accent : 0, p.dim);
            if (role.equals(ouvert)) active[0] = d;
            col.addView(d, Ui.lp(ui.px(42), ui.px(42), 0));
            TextView n = ui.text(NOMS[i], 12, role.equals(ouvert) ? p.text : p.dim, true);
            n.setPadding(0, ui.px(3), 0, 0);
            col.addView(n, Ui.lp(-2, -2, 0));
            col.setContentDescription("Couleur : " + NOMS[i]);
            col.setOnClickListener(v -> choisir.accept(role.equals(ouvert) ? null : role));
            r.addView(col, Ui.lp(0, -2, 1));
        }
        carte.addView(r);
        if (active[0] != null) {
            if (ouvert.equals("micro")) {
                TextView h = ui.text("La lumière prend cette couleur tant que le micro écoute.", 13, p.dim, false);
                h.setPadding(0, ui.px(8), 0, 0);
                carte.addView(h);
            }
            String k = cle(theme, ouvert);
            LinearLayout l = ui.row();
            for (int x : PROPOSEES) {
                Pastille d = new Pastille(ui.c, x, x == actuelle(p, ouvert) ? p.accent : 0, p.dim);
                d.setContentDescription(String.format("Couleur %06X", x & 0xFFFFFF));
                d.setOnClickListener(v -> { sp.edit().putInt(k, x).apply(); refaire.run(); });
                l.addView(d, Ui.lp(ui.px(40), ui.px(40), 0));
            }
            HorizontalScrollView h = new HorizontalScrollView(ui.c);
            h.setHorizontalScrollBarEnabled(false);
            h.setPadding(0, ui.px(10), 0, ui.px(4));
            h.addView(l);
            carte.addView(h);
            float[] hsv = new float[3];
            Color.colorToHSV(actuelle(p, ouvert), hsv);
            String[] noms = {"Teinte", "Intensité", "Clarté"};
            int[] max = {359, 100, 100};
            for (int i = 0; i < 3; i++) {
                int q = i;
                LinearLayout lg = ui.row();
                lg.addView(ui.text(noms[i], 13.5f, p.dim, false), Ui.lp(ui.px(72), -2, 0));
                SeekBar s = new SeekBar(ui.c);
                s.setMax(max[i]);
                s.setProgress(Math.round(i == 0 ? hsv[0] : hsv[i] * 100));
                s.setContentDescription(noms[i]);
                s.setProgressTintList(android.content.res.ColorStateList.valueOf(p.accent));
                s.setThumbTintList(android.content.res.ColorStateList.valueOf(p.accent));
                s.setProgressBackgroundTintList(android.content.res.ColorStateList.valueOf(p.dim));
                s.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
                    @Override public void onProgressChanged(SeekBar b, int v, boolean doigt) {
                        if (!doigt) return;
                        hsv[q] = q == 0 ? v : v / 100f;
                        int c = Color.HSVToColor(hsv);
                        active[0].couleur(c);
                        sp.edit().putInt(k, c).apply(); // l'aperçu suit le doigt
                    }
                    @Override public void onStartTrackingTouch(SeekBar b) { }
                    @Override public void onStopTrackingTouch(SeekBar b) { refaire.run(); }
                });
                lg.addView(s, Ui.lp(0, ui.px(36), 1));
                carte.addView(lg);
            }
        }
        if (modifie(sp, theme)) {
            LinearLayout.LayoutParams m = Ui.lp(-1, -2, 0);
            m.topMargin = ui.px(8);
            carte.addView(ui.button("Remettre les couleurs d'origine", false, v -> {
                SharedPreferences.Editor e = sp.edit();
                for (String x : ROLES) e.remove(cle(theme, x));
                e.apply();
                refaire.run();
            }), m);
        }
    }

    private static String nomTheme(String id) {
        for (int i = 0; i < Palette.IDS.length; i++) if (Palette.IDS[i].equals(id)) return Palette.NOMS[i];
        return Palette.NOMS[0];
    }

    /** Rond de couleur, cerclé quand il est choisi. */
    private static final class Pastille extends View {
        private final Paint q = new Paint(Paint.ANTI_ALIAS_FLAG);
        private int couleur;
        private final int anneau, bord;

        Pastille(Context c, int couleur, int anneau, int bord) {
            super(c);
            this.couleur = couleur;
            this.anneau = anneau;
            this.bord = bord;
        }

        void couleur(int c) { couleur = c; invalidate(); }

        @Override protected void onDraw(Canvas c) {
            float d = getResources().getDisplayMetrics().density, x = getWidth() / 2f, y = getHeight() / 2f, r = Math.min(x, y) - 5 * d;
            q.setStyle(Paint.Style.FILL);
            q.setColor(couleur);
            c.drawCircle(x, y, r, q);
            q.setStyle(Paint.Style.STROKE);
            q.setStrokeWidth(d);
            q.setColor(Palette.alpha(bord, 0.5f));
            c.drawCircle(x, y, r, q);
            if (anneau == 0) return;
            q.setStrokeWidth(2.4f * d);
            q.setColor(anneau);
            c.drawCircle(x, y, r + 3 * d, q);
        }
    }
}

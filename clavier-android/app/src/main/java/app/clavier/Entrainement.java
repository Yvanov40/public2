package app.clavier;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Intent;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Bundle;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.style.ForegroundColorSpan;
import android.text.style.UnderlineSpan;
import android.util.DisplayMetrics;
import android.view.Gravity;
import android.view.WindowInsets;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.List;

/** On glisse des phrases imposées : le clavier sait quel mot était voulu et apprend le geste. Rien ne part tout seul. */
public class Entrainement extends Activity {

    static final String[] PHRASES = {
            "je pense que c'est la prédiction qui fait défaut",
            "on se retrouve devant la gare à midi",
            "tu peux me rappeler le nom du restaurant",
            "voyons ce que ça donne avec le même système",
            "il faut encore améliorer le clavier",
            "merci beaucoup pour ton message d'hier soir"};

    /** Phrases du T9 : toutes les touches, des mots courts et des mots longs. */
    static final String[] PHRASES_T9 = {
            "bonjour tu vas bien aujourd'hui",
            "je suis en retard mais j'arrive dans dix minutes",
            "tu veux manger quoi ce soir",
            "il faut passer chercher les enfants avant dix-huit heures",
            "merci pour hier c'était vraiment une bonne soirée",
            "je ne sais pas encore si je peux venir demain",
            "envoie moi le message quand tu arrives chez toi"};

    private boolean t9;
    private String[] phrases;

    /** En T9, un mot dont toutes les lettres sont sur la même touche (« on ») ne se glisse pas. */
    static boolean glissable(String mot, boolean t9) {
        String n = Dico.norm(mot);
        if (!t9) return n.length() > 1;
        for (int i = 1; i < n.length(); i++) if (Dico.T9.charAt(n.charAt(i) - 'a') != Dico.T9.charAt(n.charAt(0) - 'a')) return true;
        return false;
    }

    private Ui ui;
    private Palette pal;
    private Prefs p;
    private ClavierView clavier;
    private TextView phrase, compte;
    private LinearLayout fin;
    private final List<String> mots = new ArrayList<>(), traces = new ArrayList<>();
    private final List<float[]> gestes = new ArrayList<>();
    private final List<String> notes = new ArrayList<>();
    private int fait;

    static boolean saute(Swipe s, String mot, String suivant, float[] u, int n, float[][] c) {
        double e = s.ecart(mot, u, n, c), f = s.ecart(suivant, u, n, c);
        return e > 1.2 && f < 0.6 && f < 0.3 * e;
    }

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        p = Prefs.load(this);
        pal = Palette.of(this, p.theme);
        ui = new Ui(this, pal);
        t9 = getIntent() != null && getIntent().getBooleanExtra("t9", false);
        phrases = t9 ? PHRASES_T9 : PHRASES;
        for (String s : phrases) for (String m : s.split(" ")) if (glissable(m, t9)) mots.add(m);

        FrameLayout page = new FrameLayout(this);
        page.setBackground(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, new int[]{pal.bg1, pal.bg2}));
        page.setOnApplyWindowInsetsListener((v, in) -> {
            if (Build.VERSION.SDK_INT >= 30) {
                android.graphics.Insets i = in.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
                v.setPadding(i.left, i.top, i.right, i.bottom);
            } else v.setPadding(in.getSystemWindowInsetLeft(), in.getSystemWindowInsetTop(), in.getSystemWindowInsetRight(), in.getSystemWindowInsetBottom());
            return in;
        });
        LinearLayout haut = ui.col();
        haut.setPadding(ui.px(22), ui.px(26), ui.px(22), 0);
        haut.addView(ui.text(t9 ? "Entraîner le T9 glissé" : "Entraîner le swipe", 26, pal.text, true));
        TextView aide = ui.text(t9 ? "Glissez de touche en touche pour le mot souligné, à votre vitesse habituelle, sans vous appliquer. Une touche sert une seule fois si deux lettres de suite sont dessus."
                : "Glissez le mot souligné, à votre vitesse habituelle, sans vous appliquer. Le clavier passe tout seul au suivant.", 14.5f, pal.dim, false);
        aide.setPadding(0, ui.px(8), 0, ui.px(26));
        haut.addView(aide);
        phrase = ui.text("", 24, pal.text, false);
        phrase.setGravity(Gravity.CENTER);
        haut.addView(phrase, Ui.lp(-1, -2, 0));
        compte = ui.text("", 13.5f, pal.dim, false);
        compte.setGravity(Gravity.CENTER);
        compte.setPadding(0, ui.px(16), 0, ui.px(16));
        haut.addView(compte, Ui.lp(-1, -2, 0));
        fin = ui.col();
        TextView copier = ui.button("Copier les tracés", true, v -> copier());
        fin.addView(copier, Ui.lp(-1, -2, 0));
        TextView part = ui.button("Partager", false, v -> startActivity(Intent.createChooser(
                new Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, texte()), "Partager les tracés")));
        LinearLayout.LayoutParams l = Ui.lp(-1, -2, 0);
        l.topMargin = ui.px(8);
        fin.addView(part, l);
        haut.addView(fin);
        page.addView(haut, new FrameLayout.LayoutParams(-1, -2, Gravity.TOP));

        clavier = new ClavierView(this);
        clavier.setListener(new Doigt());
        clavier.journal = s -> { if (notes.size() < 60 && fait < mots.size()) notes.add(mots.get(fait) + " : " + s); };
        Prefs q = Prefs.load(this);
        q.t9Mode = t9;
        q.swipe = true;
        clavier.configure(q, t9 ? Disposition.t9() : Disposition.lettres(p.layout, p.numberRow, p.digitHints));
        FrameLayout.LayoutParams lc = new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM);
        if (pal.verre) {
            // même largeur que la vraie vitre : même geste
            lc.leftMargin = lc.rightMargin = ui.px(7);
            clavier.setBackground(new Vitre.Fond(getResources().getDisplayMetrics().density, 0.6f, pal));
            clavier.setForeground(new Vitre.Reflet(getResources().getDisplayMetrics().density, p.anim, pal));
        }
        page.addView(clavier, lc);
        setContentView(page);
        montrer();
    }

    private void montrer() {
        boolean fini = fait >= mots.size();
        fin.setVisibility(fini ? android.view.View.VISIBLE : android.view.View.GONE);
        clavier.setVisibility(fini ? android.view.View.INVISIBLE : android.view.View.VISIBLE);
        if (fini) {
            phrase.setText("C'est fini, merci !");
            compte.setText("Le clavier tient déjà compte de votre geste. Envoyez les tracés pour régler le reste : ils ne contiennent que ces phrases.");
            return;
        }
        // la phrase du mot en cours
        int n = 0;
        for (String s : phrases) {
            String[] w = s.split(" ");
            int k = 0;
            for (String m : w) if (glissable(m, t9)) k++;
            if (fait >= n + k) { n += k; continue; }
            SpannableStringBuilder t = new SpannableStringBuilder();
            for (String m : w) {
                int at = t.length();
                t.append(m);
                boolean glisse = glissable(m, t9);
                if (glisse && n == fait) {
                    t.setSpan(new UnderlineSpan(), at, t.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                    t.setSpan(new ForegroundColorSpan(pal.accent), at, t.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                } else t.setSpan(new ForegroundColorSpan(pal.dim), at, t.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                if (glisse) n++;
                t.append(' ');
            }
            phrase.setText(t);
            break;
        }
        compte.setText((fait + 1) + " / " + mots.size() + "   ·   ⌫ pour refaire le mot d'avant");
    }

    String texte() {
        DisplayMetrics d = getResources().getDisplayMetrics();
        StringBuilder s = new StringBuilder("tracés 2 ").append(t9 ? Traces.t9(clavier.centers()) : p.layout).append(' ').append(d.widthPixels).append("px densité ").append(d.density)
                .append(" touche ").append(Math.round(clavier.uniteX())).append('x').append(Math.round(clavier.uniteY())).append('\n');
        for (String t : traces) s.append(t).append('\n');
        for (String t : notes) s.append("# ").append(t).append('\n');
        return s.toString();
    }

    private void copier() {
        getSystemService(ClipboardManager.class).setPrimaryClip(ClipData.newPlainText("tracés", texte()));
        Toast.makeText(this, "Copié : collez-le dans la conversation", Toast.LENGTH_LONG).show();
    }

    /** Tous les mots sont connus : la mémoire du geste repart de zéro avec eux. */
    private void retenir() {
        Swipe w = new Swipe();
        int bons = 0;
        for (int i = 0; i < gestes.size(); i++) if (gestes.get(i) != null && w.apprendre(mots.get(i), gestes.get(i), gestes.get(i).length / 2, clavier.centers())) bons++;
        if (bons >= 12) getSharedPreferences("geste", MODE_PRIVATE).edit().putString(Swipe.MEMOIRE + (t9 ? "t9" : "abc"), w.geste()).apply();
    }

    private final class Doigt implements ClavierView.Listener {
        @Override public void onSwipe(float[] pts, int count) {
            if (fait >= mots.size()) return;
            float kw = clavier.uniteX(), kh = clavier.uniteY();
            float[] u = new float[2 * count];
            for (int i = 0; i < count; i++) { u[2 * i] = pts[2 * i] / kw; u[2 * i + 1] = pts[2 * i + 1] / kh; }
            // le geste du mot souligné s'est perdu et l'on est déjà au suivant : on se recale
            if (fait + 1 < mots.size() && saute(new Swipe(), mots.get(fait), mots.get(fait + 1), u, count, clavier.centers())) {
                traces.add("# manque " + mots.get(fait));
                gestes.add(null);
                fait++;
            }
            String m = mots.get(fait);
            traces.add(Traces.ligne(m, u, count, clavier.centers()));
            gestes.add(u);
            fait++;
            if (fait == mots.size()) retenir();
            montrer();
        }
        @Override public void onKey(Disposition.Key k, float x, float y) {
            if (k.code == Disposition.DEL && fait > 0) {
                fait--;
                traces.remove(traces.size() - 1);
                gestes.remove(gestes.size() - 1);
                montrer();
            } else clavier.message(t9 ? "Glissez d'une touche à l'autre" : "Glissez d'une lettre à l'autre", 1200);
        }
        @Override public String onSwipeLive(float[] pts, int count) { return null; }
        @Override public void onText(String s) { }
        @Override public boolean onLongPress(Disposition.Key k) { return false; }
        @Override public void onCursor(int d) { }
        @Override public void onDeleteWords(int n) { }
        @Override public void onSuggestion(int i) { }
        @Override public void onStopDictation() { }
        @Override public void onTool(int code) { }
    }
}

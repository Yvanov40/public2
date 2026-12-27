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

    private Ui ui;
    private Palette pal;
    private Prefs p;
    private ClavierView clavier;
    private TextView phrase, compte;
    private LinearLayout fin;
    private final List<String> mots = new ArrayList<>(), traces = new ArrayList<>();
    private final List<float[]> decalages = new ArrayList<>();
    private int fait;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        p = Prefs.load(this);
        pal = Palette.of(this, p.theme);
        ui = new Ui(this, pal);
        for (String s : PHRASES) for (String m : s.split(" ")) if (Dico.norm(m).length() > 1) mots.add(m);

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
        haut.addView(ui.text("Entraîner le swipe", 26, pal.text, true));
        TextView aide = ui.text("Glissez le mot souligné, à votre vitesse habituelle, sans vous appliquer. Le clavier passe tout seul au suivant.", 14.5f, pal.dim, false);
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
        Prefs q = Prefs.load(this);
        q.t9Mode = false;
        q.swipe = true;
        clavier.configure(q, Disposition.lettres(p.layout, p.numberRow, p.digitHints));
        FrameLayout.LayoutParams lc = new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM);
        if (pal.verre) {
            // même largeur que la vraie vitre : même geste
            lc.leftMargin = lc.rightMargin = ui.px(7);
            clavier.setBackground(new Vitre.Fond(getResources().getDisplayMetrics().density, 0.6f));
            clavier.setForeground(new Vitre.Reflet(getResources().getDisplayMetrics().density, p.anim));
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
        for (String s : PHRASES) {
            String[] w = s.split(" ");
            int k = 0;
            for (String m : w) if (Dico.norm(m).length() > 1) k++;
            if (fait >= n + k) { n += k; continue; }
            SpannableStringBuilder t = new SpannableStringBuilder();
            for (String m : w) {
                int at = t.length();
                t.append(m);
                boolean glisse = Dico.norm(m).length() > 1;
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
        StringBuilder s = new StringBuilder("tracés 2 ").append(p.layout).append(' ').append(d.widthPixels).append("px densité ").append(d.density)
                .append(" touche ").append(Math.round(clavier.keyW())).append('x').append(Math.round(clavier.keyH())).append('\n');
        for (String t : traces) s.append(t).append('\n');
        return s.toString();
    }

    private void copier() {
        getSystemService(ClipboardManager.class).setPrimaryClip(ClipData.newPlainText("tracés", texte()));
        Toast.makeText(this, "Copié : collez-le dans la conversation", Toast.LENGTH_LONG).show();
    }

    /** Le décalage habituel, d'après des mots connus : la valeur du milieu résiste aux gestes ratés. */
    private void retenir() {
        if (decalages.size() < 12) return;
        float[] x = new float[decalages.size()], y = new float[x.length];
        for (int i = 0; i < x.length; i++) { x[i] = decalages.get(i)[0]; y[i] = decalages.get(i)[1]; }
        java.util.Arrays.sort(x);
        java.util.Arrays.sort(y);
        List<Float> amp = new ArrayList<>();
        for (float[] o : decalages) if (!Float.isNaN(o[2])) amp.add(o[2]);
        java.util.Collections.sort(amp);
        getSharedPreferences("geste", MODE_PRIVATE).edit().putFloat("a", amp.size() < 8 ? 1 : Swipe.borne(amp.get(amp.size() / 2) + 0.03f))
                .putFloat("x", Math.max(-0.5f, Math.min(0.5f, x[x.length / 2]))).putFloat("y", Math.max(-0.5f, Math.min(0.5f, y[y.length / 2]))).apply();
    }

    private final class Doigt implements ClavierView.Listener {
        @Override public void onSwipe(float[] pts, int count) {
            if (fait >= mots.size()) return;
            float kw = clavier.keyW(), kh = clavier.keyH();
            float[] u = new float[2 * count];
            for (int i = 0; i < count; i++) { u[2 * i] = pts[2 * i] / kw; u[2 * i + 1] = pts[2 * i + 1] / kh; }
            String m = mots.get(fait);
            traces.add(Traces.ligne(m, u, count, clavier.centers()));
            float[] o = new Swipe().offset(m, u, count, clavier.centers());
            decalages.add(o == null ? new float[]{Float.NaN, Float.NaN, Float.NaN} : o);
            fait++;
            if (fait == mots.size()) {
                decalages.removeIf(z -> Float.isNaN(z[0]));
                retenir();
            }
            montrer();
        }
        @Override public void onKey(Disposition.Key k, float x, float y) {
            if (k.code == Disposition.DEL && fait > 0) {
                fait--;
                traces.remove(traces.size() - 1);
                decalages.remove(decalages.size() - 1);
                montrer();
            } else clavier.message("Glissez d'une lettre à l'autre", 1200);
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

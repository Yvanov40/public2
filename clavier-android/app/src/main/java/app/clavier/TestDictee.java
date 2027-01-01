package app.clavier;

import android.Manifest;
import android.app.Activity;
import android.content.pm.PackageManager;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Bundle;
import android.os.SystemClock;
import android.view.WindowInsets;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.Locale;

/** Mesure la dictée : on lit des phrases connues, on compte les mots bien compris et l'attente. */
public class TestDictee extends Activity implements Dictee.Callback {

    static final String[] PHRASES = {
            "je passe te chercher demain matin vers huit heures",
            "tu peux acheter du pain et deux bouteilles de lait",
            "la réunion a été repoussée à jeudi après-midi",
            "franchement je ne m'attendais pas à ça de sa part",
            "Chloé et Mehdi arrivent de Marseille en train ce soir"};

    private Ui ui;
    private Palette pal;
    private Prefs p;
    private Dictee dictee;
    private TextView consigne, phrase, entendu, resultat, bouton;
    private int i, bons, total, mesures;
    private long attente;
    private boolean recu;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        p = Prefs.load(this);
        pal = Palette.of(this, p.theme).uni();
        ui = new Ui(this, pal);
        dictee = new Dictee(this, this);
        ScrollView sv = new ScrollView(this);
        sv.setBackground(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, new int[]{pal.bg1, pal.bg2}));
        sv.setOnApplyWindowInsetsListener((v, in) -> {
            if (Build.VERSION.SDK_INT >= 30) {
                android.graphics.Insets s = in.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
                v.setPadding(s.left, s.top, s.right, s.bottom);
            } else v.setPadding(in.getSystemWindowInsetLeft(), in.getSystemWindowInsetTop(), in.getSystemWindowInsetRight(), in.getSystemWindowInsetBottom());
            return in;
        });
        LinearLayout c = ui.col();
        c.setPadding(ui.px(22), ui.px(26), ui.px(22), ui.px(26));
        sv.addView(c);
        c.addView(ui.text("Tester la dictée", 26, pal.text, true));
        consigne = ui.text("", 14.5f, pal.dim, false);
        consigne.setPadding(0, ui.px(8), 0, ui.px(24));
        c.addView(consigne);
        phrase = ui.text("", 23, pal.text, false);
        c.addView(phrase);
        entendu = ui.text("", 16, pal.accent, false);
        entendu.setPadding(0, ui.px(18), 0, 0);
        c.addView(entendu);
        resultat = ui.text("", 15, pal.dim, false);
        resultat.setPadding(0, ui.px(10), 0, ui.px(24));
        c.addView(resultat);
        bouton = ui.button("", true, v -> appuyer());
        c.addView(bouton, Ui.lp(-1, -2, 0));
        setContentView(sv);
        montrer();
    }

    private void montrer() {
        consigne.setText("Moteur : " + Dictee.nomMoteur(this, p) + "\nTouchez le bouton, puis lisez la phrase normalement.");
        phrase.setText(i < PHRASES.length ? "« " + PHRASES[i] + " »" : bilan());
        bouton.setText(i < PHRASES.length ? "Lire la phrase " + (i + 1) + " / " + PHRASES.length : "Recommencer");
    }

    private String bilan() {
        if (total == 0) return "Rien n'a été entendu";
        return Math.round(100f * bons / total) + " % des mots compris"
                + (mesures == 0 ? "" : String.format(Locale.FRENCH, "\n%.1f s d'attente en moyenne", attente / 1000f / mesures));
    }

    private void appuyer() {
        if (dictee.running()) { dictee.stop(); montrer(); return; }
        if (i >= PHRASES.length) { i = bons = total = mesures = 0; attente = 0; entendu.setText(""); resultat.setText(""); montrer(); return; }
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, 1);
            return;
        }
        if (!Dictee.available(this)) { resultat.setText("Aucune reconnaissance vocale sur ce téléphone"); return; }
        recu = false;
        entendu.setText("");
        resultat.setText("");
        bouton.setText("Je vous écoute…");
        dictee.start(p.dictLang, false, p.dictOffline, p.dictEngine);
    }

    /** {mots justes, mots attendus} : alignement au mieux des deux phrases ; casse et ponctuation ne comptent pas. */
    static int[] noter(String voulu, String dit) {
        String[] a = mots(voulu), b = mots(dit);
        int[][] m = new int[a.length + 1][b.length + 1];
        for (int x = 1; x <= a.length; x++)
            for (int y = 1; y <= b.length; y++)
                m[x][y] = Math.max(Math.max(m[x - 1][y], m[x][y - 1]), m[x - 1][y - 1] + (a[x - 1].equals(b[y - 1]) ? 1 : 0));
        return new int[]{m[a.length][b.length], a.length};
    }

    private static String[] mots(String s) {
        s = s.toLowerCase(Locale.FRENCH).replace('’', '\'').replace("8 heures", "huit heures").replace("8h", "huit heures").replaceAll("\\b2 ", "deux ");
        s = s.replaceAll("[^\\p{L}\\p{N}']+", " ").trim();
        return s.isEmpty() ? new String[0] : s.split(" ");
    }

    @Override public void onCalcul() { entendu.setText("Je transcris…"); }
    @Override public void onPartial(String t) { if (!t.isEmpty()) entendu.setText(t); }
    @Override public void onLevel(float r) { bouton.setAlpha(0.75f + 0.25f * Math.max(0, Math.min(1, r / 10f))); }

    @Override
    public void onFinal(String t) {
        if (recu || i >= PHRASES.length) return;
        recu = true;
        entendu.setText(t);
        int[] n = noter(PHRASES[i], t);
        bons += n[0];
        total += n[1];
        if (dictee.finParole > 0) { attente += SystemClock.uptimeMillis() - dictee.finParole; mesures++; }
        resultat.setText(n[0] + " mots justes sur " + n[1]);
        i++;
    }

    @Override
    public void onStopped(String erreur) {
        bouton.setAlpha(1);
        if (!recu) resultat.setText(erreur != null ? erreur : "Rien entendu, réessayez");
        montrer();
    }

    @Override
    protected void onPause() {
        super.onPause();
        dictee.stop();
        bouton.setAlpha(1);
        montrer();
    }
}

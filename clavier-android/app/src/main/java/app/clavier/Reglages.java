package app.clavier;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.provider.Settings;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.InputMethodInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.Switch;
import android.widget.TextView;

import java.io.File;
import java.util.List;

/** Écran de réglages (et de mise en route). */
public final class Reglages extends Activity {

    private SharedPreferences sp;
    private LinearLayout root;
    private TextView status;
    private float dp;
    private int cText, cDim, cCard, cAccent;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        sp = Prefs.sp(this);
        dp = getResources().getDisplayMetrics().density;
        boolean night = (getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES;
        cText = night ? 0xFFF2F4F7 : 0xFF111827;
        cDim = night ? 0xFF9AA3AF : 0xFF6B7280;
        cCard = night ? 0xFF262A31 : 0xFFFFFFFF;
        cAccent = night ? 0xFF60A5FA : 0xFF2563EB;
        build();
        if (getIntent().getBooleanExtra("micro", false)) askMic();
    }

    @Override
    protected void onResume() {
        super.onResume();
        refreshStatus();
    }

    private int px(float v) { return (int) (v * dp + 0.5f); }

    private void build() {
        ScrollView sv = new ScrollView(this);
        sv.setFillViewport(true);
        root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(px(16), px(20), px(16), px(40));
        sv.addView(root);
        setContentView(sv);
        sv.setFitsSystemWindows(true);

        TextView title = new TextView(this);
        title.setText("Clavier Swipe");
        title.setTextSize(26);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setTextColor(cText);
        root.addView(title);

        // ------------------------------------------------ mise en route
        LinearLayout c = card("Mise en route");
        status = new TextView(this);
        status.setTextColor(cDim);
        status.setTextSize(14);
        status.setPadding(0, 0, 0, px(8));
        c.addView(status);
        c.addView(button("1. Activer le clavier", v -> startActivity(new Intent(Settings.ACTION_INPUT_METHOD_SETTINGS))));
        c.addView(button("2. Le choisir comme clavier", v -> {
            InputMethodManager imm = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
            if (imm != null) imm.showInputMethodPicker();
        }));
        c.addView(button("3. Autoriser le micro (dictée)", v -> askMic()));
        EditText test = new EditText(this);
        test.setHint("Zone d'essai : tapez ou glissez ici");
        test.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        test.setMinLines(2);
        test.setTextColor(cText);
        test.setHintTextColor(cDim);
        c.addView(test, new LinearLayout.LayoutParams(-1, -2));

        // ------------------------------------------------ disposition
        c = card("Disposition");
        choice(c, "layout", "Disposition des lettres", new String[]{"azerty", "qwerty", "qwertz"}, new String[]{"AZERTY", "QWERTY", "QWERTZ"}, "azerty");
        toggle(c, "numberRow", "Rangée de chiffres", "Toujours visible au-dessus des lettres", false);
        toggle(c, "digitHints", "Chiffres sur la 1re rangée", "Appui long sur A, Z, E… pour 1, 2, 3…", true);
        slider(c, "keyHeight", "Hauteur des touches", 38, 72, 54, " dp");
        slider(c, "bottomPad", "Marge sous le clavier", 0, 40, 0, " dp");
        choice(c, "theme", "Thème", new String[]{"auto", "clair", "sombre", "noir"}, new String[]{"Auto", "Clair", "Sombre", "Noir"}, "auto");

        // ------------------------------------------------ swipe
        c = card("Swipe (glisser)");
        toggle(c, "swipe", "Écrire en glissant", null, true);
        toggle(c, "trail", "Afficher la trace du doigt", null, true);
        toggle(c, "autoSpace", "Espace automatique entre les mots glissés", null, true);
        toggle(c, "swipeDeleteWord", "⌫ efface tout le mot glissé", null, true);
        slider(c, "swipeShape", "Importance du tracé", 20, 200, 90, "");
        slider(c, "swipeFreq", "Importance des mots fréquents", 10, 150, 55, "");
        slider(c, "swipeTol", "Tolérance (tracés approximatifs)", 60, 160, 100, " %");
        hint(c, "Tracé fort : suit votre geste au plus près. Fréquence forte : préfère les mots courants. Tolérance haute : accepte des tracés qui passent loin des touches.");

        // ------------------------------------------------ frappe
        c = card("Frappe");
        choice(c, "autocorrect", "Correction automatique", new String[]{"0", "1", "2"}, new String[]{"Non", "Douce", "Forte"}, "1");
        hint(c, "Douce : accents évidents (ca → ça, etait → était) et fautes de frappe sur mots inconnus. ⌫ juste après annule la correction.");
        toggle(c, "autoCap", "Majuscule en début de phrase", null, true);
        toggle(c, "doubleSpace", "Double espace → point", null, true);
        toggle(c, "swapPunct", "Ponctuation collée au mot (« mot , » → « mot, »)", null, true);
        toggle(c, "frenchSpace", "Espace fine avant ? ! : ;", "Typographie française", false);
        toggle(c, "recapture", "Reprendre le mot en effaçant", "Pour le corriger avec les suggestions", true);
        toggle(c, "english", "Mots anglais aussi", "Français + anglais dans le même dictionnaire", false);
        toggle(c, "learn", "Apprendre mes mots", "Les mots tapés deux fois sont retenus", true);
        toggle(c, "preview", "Aperçu de la touche", null, true);
        slider(c, "longPress", "Délai de l'appui long", 150, 700, 320, " ms");
        slider(c, "vibrate", "Vibration", 0, 50, 12, " ms");
        toggle(c, "sound", "Son des touches", null, false);

        // ------------------------------------------------ gestes
        c = card("Gestes rapides");
        toggle(c, "spaceCursor", "Glisser sur espace = déplacer le curseur", null, true);
        toggle(c, "delSwipe", "Glisser ⌫ vers la gauche = effacer des mots", null, true);
        hint(c, "Appui long sur espace : changer de clavier. Appui long sur 🎤 : réglages. Appui long sur ⇧ : majuscules bloquées. Barre du haut (sans suggestion) : réglages, une main, T9, coller, clavier suivant.");

        // ------------------------------------------------ une main
        c = card("Une main");
        toggle(c, "oneHand", "Mode une main", "Clavier réduit et collé sur un côté", false);
        toggle(c, "oneHandRight", "Côté droit", "Sinon côté gauche", true);
        slider(c, "oneHandWidth", "Largeur en mode une main", 55, 95, 78, " %");
        toggle(c, "t9Mode", "T9 (9 touches, prédiction)", "Touche ⟳ : mot suivant ; barre du haut : choisir le mot", false);

        // ------------------------------------------------ dictée
        c = card("Dictée");
        choice(c, "dictLang", "Langue", new String[]{"fr-FR", "fr-CA", "fr-BE", "en-US", "en-GB"}, new String[]{"FR", "CA", "BE", "US", "GB"}, "fr-FR");
        toggle(c, "dictContinuous", "Dictée continue", "Continue après les pauses jusqu'à ce que vous touchiez", true);
        toggle(c, "dictOffline", "Hors ligne si possible", "Android 13+ : reconnaissance sur le téléphone", false);
        toggle(c, "dictCommands", "Ponctuation à la voix", "« virgule », « point », « à la ligne », « point d'interrogation »…", true);

        // ------------------------------------------------ mots appris
        c = card("Mots appris");
        TextView learned = new TextView(this);
        learned.setTextColor(cDim);
        c.addView(learned);
        c.addView(button("Voir les mots appris", v -> showLearned()));
        c.addView(button("Tout oublier", v -> new AlertDialog.Builder(this)
                .setMessage("Effacer tous les mots appris et l'historique de frappe ?")
                .setPositiveButton("Effacer", (d, w) -> {
                    new File(getFilesDir(), "appris.txt").delete();
                    sp.edit().putLong("reset", System.currentTimeMillis()).apply();
                    learned.setText("Effacé (pris en compte au prochain démarrage du clavier)");
                })
                .setNegativeButton("Annuler", null).show()));
        learned.setText(learnedSummary());
    }

    private String learnedSummary() {
        File f = new File(getFilesDir(), "appris.txt");
        if (!f.exists()) return "Aucun mot appris pour l'instant.";
        return "Historique de frappe : " + (f.length() / 1024 + 1) + " Ko";
    }

    private void showLearned() {
        File f = new File(getFilesDir(), "appris.txt");
        StringBuilder s = new StringBuilder();
        try (java.io.BufferedReader r = new java.io.BufferedReader(new java.io.FileReader(f))) {
            String line;
            int n = 0;
            java.util.ArrayList<String[]> l = new java.util.ArrayList<>();
            while ((line = r.readLine()) != null) {
                String[] p = line.split("\t");
                if (p.length >= 2) l.add(p);
            }
            l.sort((a, b) -> Integer.parseInt(b[1]) - Integer.parseInt(a[1]));
            for (String[] p : l) {
                s.append(p[0]).append("  (").append(p[1]).append(p.length > 2 ? ", en attente" : "").append(")\n");
                if (++n > 300) break;
            }
        } catch (Exception e) {
            s.append("Aucun mot.");
        }
        TextView t = new TextView(this);
        t.setText(s);
        t.setPadding(px(20), px(10), px(20), px(10));
        t.setTextIsSelectable(true);
        ScrollView sv = new ScrollView(this);
        sv.addView(t);
        new AlertDialog.Builder(this).setTitle("Mots les plus utilisés").setView(sv).setPositiveButton("OK", null).show();
    }

    private void askMic() {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, 1);
        } else refreshStatus();
    }

    @Override
    public void onRequestPermissionsResult(int rc, String[] p, int[] g) {
        refreshStatus();
    }

    private void refreshStatus() {
        if (status == null) return;
        InputMethodManager imm = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
        boolean enabled = false;
        if (imm != null) {
            List<InputMethodInfo> l = imm.getEnabledInputMethodList();
            for (InputMethodInfo i : l) if (i.getPackageName().equals(getPackageName())) enabled = true;
        }
        String cur = Settings.Secure.getString(getContentResolver(), Settings.Secure.DEFAULT_INPUT_METHOD);
        boolean selected = cur != null && cur.startsWith(getPackageName() + "/");
        boolean mic = checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED;
        status.setText((enabled ? "✅" : "⬜") + " Clavier activé\n" + (selected ? "✅" : "⬜") + " Clavier choisi\n"
                + (mic ? "✅" : "⬜") + " Micro autorisé" + (Dictee.available(this) ? "" : " (aucune reconnaissance vocale trouvée)"));
    }

    // ---------------------------------------------------------------- éléments

    private LinearLayout card(String title) {
        TextView t = new TextView(this);
        t.setText(title);
        t.setTextSize(13);
        t.setAllCaps(true);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setTextColor(cAccent);
        t.setPadding(px(4), px(22), 0, px(6));
        root.addView(t);
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setPadding(px(14), px(10), px(14), px(10));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(cCard);
        bg.setCornerRadius(px(14));
        c.setBackground(bg);
        root.addView(c, new LinearLayout.LayoutParams(-1, -2));
        return c;
    }

    private Button button(String label, View.OnClickListener l) {
        Button b = new Button(this);
        b.setText(label);
        b.setAllCaps(false);
        b.setOnClickListener(l);
        return b;
    }

    private void hint(LinearLayout c, String s) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(12.5f);
        t.setTextColor(cDim);
        t.setPadding(0, px(4), 0, px(6));
        c.addView(t);
    }

    private void toggle(LinearLayout c, String key, String label, String sub, boolean def) {
        Switch s = new Switch(this);
        s.setText(sub == null ? label : label + "\n" + sub);
        s.setTextColor(cText);
        s.setTextSize(15);
        s.setChecked(sp.getBoolean(key, def));
        s.setPadding(0, px(8), 0, px(8));
        s.setOnCheckedChangeListener((v, on) -> sp.edit().putBoolean(key, on).apply());
        c.addView(s, new LinearLayout.LayoutParams(-1, -2));
    }

    private void slider(LinearLayout c, String key, String label, int min, int max, int def, String unit) {
        TextView t = new TextView(this);
        t.setTextColor(cText);
        t.setTextSize(15);
        t.setPadding(0, px(8), 0, 0);
        int val = sp.getInt(key, def);
        t.setText(label + " : " + val + unit);
        SeekBar s = new SeekBar(this);
        s.setMax(max - min);
        s.setProgress(val - min);
        s.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar b, int p, boolean u) { t.setText(label + " : " + (p + min) + unit); }
            @Override public void onStartTrackingTouch(SeekBar b) { }
            @Override public void onStopTrackingTouch(SeekBar b) { sp.edit().putInt(key, b.getProgress() + min).apply(); }
        });
        c.addView(t);
        c.addView(s, new LinearLayout.LayoutParams(-1, -2));
    }

    /** Choix en boutons ; les clés « autocorrect » sont stockées en entier. */
    private void choice(LinearLayout c, String key, String label, String[] values, String[] labels, String def) {
        TextView t = new TextView(this);
        t.setText(label);
        t.setTextColor(cText);
        t.setTextSize(15);
        t.setPadding(0, px(8), 0, px(4));
        c.addView(t);
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        boolean isInt = key.equals("autocorrect");
        String cur = isInt ? String.valueOf(sp.getInt(key, Integer.parseInt(def))) : sp.getString(key, def);
        Button[] bs = new Button[values.length];
        for (int i = 0; i < values.length; i++) {
            Button b = new Button(this);
            b.setText(labels[i]);
            b.setAllCaps(false);
            b.setTextSize(13);
            final int k = i;
            bs[i] = b;
            b.setOnClickListener(v -> {
                if (isInt) sp.edit().putInt(key, Integer.parseInt(values[k])).apply();
                else sp.edit().putString(key, values[k]).apply();
                for (int j = 0; j < bs.length; j++) style(bs[j], j == k);
            });
            style(b, values[i].equals(cur));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1);
            lp.setMargins(px(2), 0, px(2), 0);
            row.addView(b, lp);
        }
        c.addView(row, new LinearLayout.LayoutParams(-1, -2));
    }

    private void style(Button b, boolean on) {
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(px(10));
        bg.setColor(on ? cAccent : (cCard == 0xFFFFFFFF ? 0xFFE5E7EB : 0xFF3A3F47));
        b.setBackground(bg);
        b.setTextColor(on ? 0xFFFFFFFF : cText);
        b.setGravity(Gravity.CENTER);
    }
}

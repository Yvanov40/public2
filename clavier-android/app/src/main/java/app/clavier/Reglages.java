package app.clavier;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.text.InputType;
import android.view.MotionEvent;
import android.view.View;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.inputmethod.InputMethodInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;

/** Écran de réglages : mise en route, mises à jour, aperçu en direct et toutes les options. */
public final class Reglages extends Activity implements SharedPreferences.OnSharedPreferenceChangeListener {

    private SharedPreferences sp;
    private Ui ui;
    private Palette pal;
    private String theme;
    private ScrollView sv;
    private HorizontalScrollView themes;
    private LinearLayout root;
    private FrameLayout cadre;
    private String couleur; // en cours de réglage
    private ClavierView apercu;
    private TextView[] etapes;
    private TextView majTitre, majTexte, majBouton;
    private View majBarre;
    private FrameLayout majFond;
    private boolean majEnCours, attendAutorisation, visible;
    private final MiseAJour.Avance majSuite = this::majEtat;
    private TextView majNavigateur;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        sp = Prefs.sp(this);
        sp.registerOnSharedPreferenceChangeListener(this);
        build(0, 0);
        MiseAJour.ecran = majSuite;
        attendAutorisation = b != null && b.getBoolean("autorisation");
        if (MiseAJour.enCours()) majSuivre();
        traiter(getIntent());
    }

    @Override
    protected void onNewIntent(Intent i) {
        super.onNewIntent(i);
        setIntent(i);
        traiter(i);
    }

    private void traiter(Intent i) {
        if (i.getBooleanExtra("micro", false)) askMic();
        if (i.getBooleanExtra("gif", false)) {
            i.removeExtra("gif");
            sv.post(() -> sv.post(() -> sv.smoothScrollTo(0, carteGif.getTop())));
        }
        if (i.getBooleanExtra("maj", false)) {
            i.removeExtra("maj");
            sv.post(() -> sv.scrollTo(0, 0));
            if (MiseAJour.enAttente(this) != null) installer(); else verifier();
        }
    }

    @Override
    protected void onDestroy() {
        sp.unregisterOnSharedPreferenceChangeListener(this);
        if (MiseAJour.ecran == majSuite) MiseAJour.ecran = null;
        super.onDestroy();
    }

    @Override
    protected void onSaveInstanceState(Bundle b) {
        super.onSaveInstanceState(b);
        b.putBoolean("autorisation", attendAutorisation); // Android ferme parfois l'appli quand on l'accorde
    }

    @Override
    protected void onPause() {
        visible = false;
        super.onPause();
    }

    @Override
    protected void onResume() {
        super.onResume();
        visible = true;
        refreshStatus();
        if (majEnCours && !MiseAJour.enCours() && MiseAJour.aConfirmer == null) majEnCours = false; // restée sans réponse : on peut recommencer
        if (attendAutorisation) {
            attendAutorisation = false;
            if (MiseAJour.autorisee(this)) installer();
        } else if (MiseAJour.aConfirmer != null) {
            majConfirmer();
        } else if (!majEnCours) {
            majAffiche(null);
            // on vient souvent ici pour ça : réponse fraîche, sans attendre les douze heures
            long age = System.currentTimeMillis() - sp.getLong("majDate", 0);
            if (sp.getBoolean("majAuto", true) && (age < 0 || age > 10 * 60_000L)) verifier();
        }
    }

    @Override
    public void onWindowFocusChanged(boolean f) {
        super.onWindowFocusChanged(f);
        if (f) refreshStatus(); // retour du sélecteur de clavier
    }

    @Override
    public void onSharedPreferenceChanged(SharedPreferences s, String key) {
        if (key == null || key.startsWith("maj") || key.equals("presseDepuis")) return;
        if (key.startsWith("coul.")) { // l'aperçu suit ; l'écran entier est refait quand le doigt se lève
            majApercu();
            habiller(Palette.of(this, theme));
            return;
        }
        if (key.equals("theme") && !sp.getString("theme", "auto").equals(theme)) {
            couleur = null;
            refaire();
        } else majApercu();
        if (key.equals("presseImages") && sp.getString(key, "").equals("toutes")) {
            sp.edit().putLong("presseDepuis", System.currentTimeMillis() / 1000).apply();
            if (!Presse.autorise(this)) requestPermissions(new String[]{Presse.permission()}, 2);
        }
    }

    private void refaire() {
        int y = sv.getScrollY(), x = themes.getScrollX();
        // après le geste en cours, sinon la vue touchée disparaît sous le doigt
        sv.post(() -> { build(y, x); refreshStatus(); majAffiche(null); });
    }

    private Vitre.Reflet lumiere;

    /** Le fond de l'aperçu, et la lumière du micro quand on règle sa couleur. */
    private void habiller(Palette p) {
        float dp = getResources().getDisplayMetrics().density;
        Vitre.Reflet r = new Vitre.Reflet(dp, sp.getBoolean("anim", true), p);
        r.suite(lumiere);
        lumiere = r;
        cadre.setBackground(p.verre ? new Vitre.Fond(dp, 0.6f, p) : ui.round(p.bg2, 14));
        cadre.setForeground(r);
        r.micro("micro".equals(couleur));
        apercu.pulse = r::toucher;
    }

    // ---------------------------------------------------------------- construction

    private void build(int scrollY, int scrollX) {
        theme = sp.getString("theme", "auto");
        pal = Palette.of(this, theme).uni();
        ui = new Ui(this, pal);
        fenetre();

        sv = new ScrollView(this);
        sv.setBackground(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, new int[]{pal.bg1, pal.bg2}));
        sv.setVerticalScrollBarEnabled(false);
        sv.setClipToPadding(false);
        sv.setOnApplyWindowInsetsListener((v, in) -> {
            if (Build.VERSION.SDK_INT >= 30) {
                android.graphics.Insets i = in.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.ime() | WindowInsets.Type.displayCutout());
                v.setPadding(i.left, i.top, i.right, i.bottom);
            } else v.setPadding(in.getSystemWindowInsetLeft(), in.getSystemWindowInsetTop(), in.getSystemWindowInsetRight(), in.getSystemWindowInsetBottom());
            return in;
        });
        root = ui.col();
        root.setPadding(ui.px(16), ui.px(18), ui.px(16), ui.px(36));
        root.setFocusableInTouchMode(true); // pas de clavier ouvert d'office
        sv.addView(root);
        setContentView(sv);

        TextView title = ui.text("Clavier Swipe", 29, pal.text, true);
        title.setPadding(ui.px(4), 0, 0, ui.px(14));
        root.addView(title);

        cartePremiersPas();
        carteMaj();

        // ------------------------------------------------ apparence
        LinearLayout c = card("Apparence");
        cadre = new FrameLayout(this) {
            @Override public boolean dispatchTouchEvent(MotionEvent e) {
                getParent().requestDisallowInterceptTouchEvent(true); // l'aperçu se touche et se glisse
                return super.dispatchTouchEvent(e);
            }
        };
        apercu = new ClavierView(this);
        apercu.setListener(new Demo());
        cadre.addView(apercu, new FrameLayout.LayoutParams(-1, -2));
        habiller(pal.vraie());
        cadre.setClipToOutline(true);
        c.addView(cadre);
        themes = new HorizontalScrollView(this);
        themes.setHorizontalScrollBarEnabled(false);
        themes.setPadding(0, ui.px(14), 0, ui.px(6));
        themes.addView(ui.themes());
        c.addView(themes);
        Couleurs.editeur(c, ui, pal, theme, couleur, r -> { couleur = r; refaire(); }, this::refaire);
        ui.slider(c, "vitre", "Transparence (thèmes Verre)", 0, 80, 40, " %");
        ui.slider(c, "largeur", "Largeur du clavier", 50, 100, 100, " %");
        ui.slider(c, "keyHeight", "Hauteur des touches", 38, 72, 54, " dp");
        ui.forme(c);
        hint(c, "« Mini » est très bas et laisse presque tout l'écran. « Volant » se pose où vous voulez : tirez la poignée sous les touches, ou son coin droit pour la taille.");
        hint(c, "Forme, T9, une main et largeur se règlent à part pour chaque sens du téléphone. Tournez-le pour régler l'autre, ou changez directement depuis le clavier.");
        ui.paysage(c);
        hint(c, "« Deux pouces » coupe le clavier en deux et met les mots proposés au milieu. « Groupé » rapproche les touches : plus pratique pour glisser.");
        ui.slider(c, "radius", "Arrondi des touches", 0, 26, 10, " dp");
        ui.slider(c, "bottomPad", "Marge sous le clavier", 0, 40, 0, " dp");
        ui.toggle(c, "borders", "Contour des touches", "Sinon les lettres sont posées sur le fond", true);
        ui.toggle(c, "bold", "Lettres plus épaisses", null, false);
        ui.toggle(c, "anim", "Animations", "Touches, trace, changements de page", true);
        ui.toggle(c, "preview", "Bulle au-dessus de la touche", null, true);
        majApercu();

        c = card("Disposition");
        ui.choice(c, "layout", "Lettres", new String[]{"azerty", "qwerty", "qwertz"}, new String[]{"AZERTY", "QWERTY", "QWERTZ"}, "azerty");
        ui.toggle(c, "numberRow", "Rangée de chiffres", "Toujours visible au-dessus des lettres", false);
        ui.toggle(c, "digitHints", "Chiffres sur la première rangée", "Appui long sur A, Z, E…", true);
        ui.toggle(c, "signes", "Signes en appui long sur les lettres", "Affichés en petit dans le coin : @ # € & ( ) ! ?…", true);

        c = card("Swipe");
        ui.toggle(c, "swipe", "Écrire en glissant", null, true);
        c.addView(ui.button("Entraîner le swipe (2 minutes)", true, v -> startActivity(new android.content.Intent(this, Entrainement.class))), Ui.lp(-1, -2, 0));
        LinearLayout.LayoutParams le = Ui.lp(-1, -2, 0);
        le.topMargin = ui.px(8);
        c.addView(ui.button("Entraîner le T9 glissé (2 minutes)", false, v -> startActivity(new android.content.Intent(this, Entrainement.class).putExtra("t9", true))), le);
        hint(c, "Quelques phrases à glisser : le clavier apprend votre geste, à part pour le clavier complet et pour le T9.");
        ui.toggle(c, "ia", "Comprendre la phrase", "Choisit les mots d'après toute la phrase, en swipe et en T9. Tout se passe sur le téléphone.", true);
        ui.toggle(c, "live", "Mot deviné pendant le geste", "Affiché en haut avant de lever le doigt", true);
        ui.toggle(c, "trail", "Trace lumineuse", null, true);
        ui.toggle(c, "autoSpace", "Espace automatique après un mot glissé", "Le mot suivant se détache tout seul, glissé ou tapé", true);
        ui.toggle(c, "swipeDeleteWord", "Effacer retire tout le mot glissé", null, true);
        ui.slider(c, "swipeShape", "Importance du tracé", 20, 200, 50, "");
        ui.slider(c, "swipeFreq", "Importance des mots courants", 10, 150, 100, "");
        ui.slider(c, "swipeTol", "Tolérance", 60, 160, 120, " %");
        hint(c, "Mauvais mot mais tracé précis : montez le tracé. Mots rares proposés trop souvent : montez les mots courants. Mot non reconnu : montez la tolérance.");
        ui.toggle(c, "rec", "Enregistrer mes tracés", "Les 300 derniers mots glissés, pour régler le swipe sur votre geste. Rien ne part tout seul.", false);
        LinearLayout tr = new LinearLayout(this);
        LinearLayout.LayoutParams ltr = Ui.lp(0, -2, 1);
        ltr.rightMargin = ui.px(8);
        tr.addView(ui.button("Partager les tracés", false, v -> partagerTraces()), ltr);
        tr.addView(ui.button("Effacer", false, v -> { Traces.effacer(this); android.widget.Toast.makeText(this, "Tracés effacés", android.widget.Toast.LENGTH_SHORT).show(); }), Ui.lp(-2, -2, 0));
        c.addView(tr, Ui.lp(-1, -2, 0));

        c = card("Frappe");
        ui.choice(c, "autocorrect", "Correction automatique", new String[]{"0", "1", "2"}, new String[]{"Non", "Douce", "Forte"}, 1);
        hint(c, "Effacer juste après une correction la retire.");
        ui.toggle(c, "autoCap", "Majuscule en début de phrase", null, true);
        ui.toggle(c, "doubleSpace", "Double espace pour un point", null, true);
        ui.toggle(c, "doigt", "Touches qui s'adaptent à vos doigts", "Si vous tapez toujours un peu à côté, les zones se décalent sans que rien ne bouge à l'écran", true);
        ui.toggle(c, "swapPunct", "Ponctuation collée au mot", "« mot , » devient « mot, »", true);
        ui.toggle(c, "espaceDeux", "Espace avant : ; ? !", "« Ça va ? » et non « Ça va? ». Pas dans les heures ni les liens.", true);
        ui.toggle(c, "recapture", "Reprendre le mot en effaçant", "Pour le corriger avec les suggestions", true);
        ui.toggle(c, "english", "Mots anglais en plus", null, false);
        ui.slider(c, "longPress", "Durée de l'appui long", 150, 700, 320, " ms");
        ui.slider(c, "vibrate", "Vibration", 0, 50, 12, " ms");
        ui.toggle(c, "sound", "Son des touches", null, false);

        c = card("Gestes");
        ui.toggle(c, "spaceCursor", "Glisser sur espace déplace le curseur", null, true);
        ui.toggle(c, "delSwipe", "Glisser effacer vers la gauche", "Efface plusieurs mots d'un coup", true);
        ui.toggle(c, "effaceHaut", "Glisser effacer vers le haut", "Efface tout le texte. Redescendez avant de relâcher pour l'éviter ; « Annuler » remet le texte.", true);
        hint(c, "Appuis longs : ?123 pour les réglages rapides, espace pour changer de clavier, majuscule pour la bloquer, entrée pour aller à la ligne.");

        c = card("Une main");
        ui.toggle(c, "oneHand", "Clavier réduit sur un côté", null, false);
        ui.toggle(c, "oneHandRight", "Côté droit", "Sinon à gauche", true);
        ui.slider(c, "oneHandWidth", "Largeur (une main et T9)", 45, 100, 78, " %");
        ui.toggle(c, "t9Mode", "T9", "9 touches, le mot est deviné", false);

        c = card("Dictée");
        ui.choice(c, "dictLang", "Langue", new String[]{"fr-FR", "fr-BE", "fr-CH", "fr-CA", "en-US"}, new String[]{"France", "Belg.", "Suisse", "Canada", "Anglais"}, "fr-FR");
        TextView[] mot = new TextView[1];
        mot[0] = ui.button("Moteur : " + Dictee.nomMoteur(this, Prefs.load(this)), false, v -> choisirMoteur(mot[0]));
        c.addView(mot[0], Ui.lp(-1, -2, 0));
        LinearLayout.LayoutParams lt = Ui.lp(-1, -2, 0);
        lt.topMargin = ui.px(8);
        LinearLayout.LayoutParams lh = Ui.lp(-1, -2, 0);
        lh.topMargin = ui.px(8);
        for (Ecoute.Modele m : Ecoute.MODELES) {
            TextView hl = ui.button(texteHorsLigne(m), false, v -> horsLigne(m, mot[0]));
            boutonsModele.put(m, hl);
            c.addView(hl, new LinearLayout.LayoutParams(lh));
        }
        hint(c, "Hors ligne, rien n'est envoyé : la voix est comprise sur le téléphone. « En direct » écrit pendant que vous parlez, en français seulement. « Plus précis » se trompe moins, comprend aussi l'anglais, mais n'écrit qu'après une pause et demande un téléphone assez puissant.");
        hint(c, "Modèles : Kroko, de Banafo (CC BY-SA) et Canary 180M Flash, de NVIDIA (CC BY 4.0).");
        c.addView(ui.button("Tester la dictée", true, v -> startActivity(new android.content.Intent(this, TestDictee.class))), lt);
        hint(c, "Cinq phrases à lire : pourcentage de mots compris et temps d'attente. Pratique pour comparer deux moteurs.");
        ui.toggle(c, "dictContinuous", "Continuer après les pauses", "Jusqu'à ce que vous touchiez le clavier", true);
        ui.toggle(c, "dictCommands", "Ponctuation à la voix", "« virgule », « point », « à la ligne »…", true);
        ui.toggle(c, "dictOffline", "Hors ligne si possible", "À partir d'Android 13", false);

        c = card("Presse-papiers");
        ui.toggle(c, "presse", "Historique des copies", "Le bouton Coller montre vos derniers textes et images. Coupé, il colle directement la dernière copie.", true);
        ui.choice(c, "presseImages", "Images dans l'historique", new String[]{"non", "copiees", "toutes"}, new String[]{"Aucune", "Copiées", "+ Enregistrées"}, "copiees");
        hint(c, "« + Enregistrées » ajoute aussi vos captures d'écran et les images téléchargées, à partir de maintenant, mais pas les photos de l'appareil. Android demande alors l'accès aux photos : choisissez « Tout autoriser ».");
        hint(c, "Gardé 7 jours sur ce téléphone, jamais envoyé ; ce qui est épinglé reste. Les mots de passe signalés par Android ne sont pas gardés.");

        carteGif();

        c = card("Mots appris");
        ui.toggle(c, "learn", "Apprendre mes mots", "Gardés sur ce téléphone, jamais envoyés", true);
        LinearLayout r = ui.row();
        LinearLayout.LayoutParams l = Ui.lp(0, -2, 1);
        l.setMarginEnd(ui.px(8));
        r.addView(ui.button("Voir", false, v -> showLearned()), l);
        r.addView(ui.button("Tout oublier", false, v -> oublier()), Ui.lp(0, -2, 1));
        LinearLayout.LayoutParams lr = Ui.lp(-1, -2, 0);
        lr.topMargin = ui.px(6);
        c.addView(r, lr);

        sv.post(() -> { sv.scrollTo(0, scrollY); themes.scrollTo(scrollX, 0); });
    }

    private void fenetre() {
        Window w = getWindow();
        if (Build.VERSION.SDK_INT < 35) {
            w.setStatusBarColor(pal.bg1);
            w.setNavigationBarColor(pal.bg2);
        }
        if (Build.VERSION.SDK_INT >= 30) {
            w.setDecorFitsSystemWindows(false);
            WindowInsetsController ic = w.getDecorView().getWindowInsetsController();
            int f = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS | WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
            if (ic != null) ic.setSystemBarsAppearance(pal.dark ? 0 : f, f);
        } else {
            w.getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_LAYOUT_STABLE | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                    | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                    | (pal.dark ? 0 : View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR));
        }
    }

    private LinearLayout carteGif;

    private void carteGif() {
        LinearLayout c = carteGif = card("GIF");
        hint(c, "Touche smiley, puis « GIF » (ou appui long sur la touche smiley). Les GIF viennent de GIPHY, qui demande une clé gratuite : 100 recherches par heure.");
        hint(c, "1. Touchez « Créer ma clé » et ouvrez un compte GIPHY.\n2. Là-bas : « Create an App », choisissez « API », donnez un nom.\n3. Copiez la clé affichée et collez-la ici.");
        EditText e = new EditText(this);
        e.setHint("Clé GIPHY");
        e.setText(sp.getString("gifCle", ""));
        e.setSingleLine(true);
        e.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS | InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD);
        e.setTextColor(pal.text);
        e.setHintTextColor(pal.dim);
        e.setBackground(ui.round(Palette.alpha(pal.dim, 0.16f), 14));
        e.setPadding(ui.px(14), ui.px(13), ui.px(14), ui.px(13));
        e.addTextChangedListener(new android.text.TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int n) { }
            @Override public void onTextChanged(CharSequence s, int a, int b, int n) { }
            @Override public void afterTextChanged(android.text.Editable s) { sp.edit().putString("gifCle", s.toString().trim()).apply(); }
        });
        LinearLayout.LayoutParams l = Ui.lp(-1, -2, 0);
        l.topMargin = l.bottomMargin = ui.px(8);
        c.addView(e, l);
        LinearLayout r = ui.row();
        LinearLayout.LayoutParams lg = Ui.lp(0, -2, 1);
        lg.setMarginEnd(ui.px(8));
        r.addView(ui.button("Créer ma clé", false, v -> {
            try {
                startActivity(new Intent(Intent.ACTION_VIEW, android.net.Uri.parse("https://developers.giphy.com/dashboard/")));
            } catch (android.content.ActivityNotFoundException x) {
                android.widget.Toast.makeText(this, "Ouvrez developers.giphy.com dans un navigateur", android.widget.Toast.LENGTH_LONG).show();
            }
        }), lg);
        r.addView(ui.button("Vérifier", true, v -> {
            TextView b = (TextView) v;
            String cle = sp.getString("gifCle", "");
            if (cle.isEmpty()) { b.setText("Clé vide"); return; }
            b.setText("…");
            new Thread(() -> {
                String m;
                try { m = Giphy.chercher(cle, "", 0).isEmpty() ? "Aucun GIF reçu" : "Clé valide"; }
                catch (java.io.IOException x) { m = Giphy.erreur(x); }
                String t = m;
                b.post(() -> { b.setText(t.length() < 20 ? t : "Échec"); if (t.length() >= 20) android.widget.Toast.makeText(this, t, android.widget.Toast.LENGTH_LONG).show(); });
            }, "gif").start();
        }), Ui.lp(0, -2, 1));
        c.addView(r);
        hint(c, "GIPHY reçoit les mots que vous cherchez dans cet onglet, jamais vos messages. Les 18 derniers GIF envoyés restent sur le téléphone.");
    }

    private LinearLayout card(String title) {
        LinearLayout c = ui.col();
        c.setPadding(ui.px(16), ui.px(14), ui.px(16), ui.px(14));
        c.setBackground(ui.round(Palette.alpha(pal.key, pal.dark ? 0.55f : 0.85f), 22));
        TextView t = ui.text(title, 18, pal.text, true);
        t.setPadding(0, 0, 0, ui.px(8));
        c.addView(t);
        LinearLayout.LayoutParams l = Ui.lp(-1, -2, 0);
        l.bottomMargin = ui.px(14);
        root.addView(c, l);
        return c;
    }

    private void hint(LinearLayout c, String s) {
        TextView t = ui.text(s, 13, pal.dim, false);
        t.setPadding(0, ui.px(6), 0, ui.px(6));
        t.setLineSpacing(0, 1.12f);
        c.addView(t);
    }

    // ---------------------------------------------------------------- aperçu

    private void majApercu() {
        Prefs p = Prefs.load(this);
        p.keyHeight = Math.round(p.keyHeight * 0.80f);
        p.bottomPad = 0;
        p.vibrate = 0;
        p.sound = false;
        apercu.configure(p, p.t9Mode ? Disposition.t9() : Disposition.lettres(p));
    }

    /** L'aperçu réagit aux gestes mais n'écrit rien. */
    private final class Demo implements ClavierView.Listener {
        private int maj;
        @Override public void onKey(Disposition.Key k, float x, float y) {
            if (k.code == Disposition.SHIFT) maj = 1 - maj; else maj = 0;
            apercu.setShift(maj);
        }
        @Override public void onText(String s) { }
        @Override public void onSwipe(float[] pts, int count) { }
        @Override public String onSwipeLive(float[] pts, int count) { return null; }
        @Override public boolean onLongPress(Disposition.Key k) { return false; }
        @Override public void onCursor(int d) { }
        @Override public void onDeleteWords(int n) { }
        @Override public void onSuggestion(int i) { }
        @Override public void onStopDictation() { }
        @Override public void onTool(int code) {
            if (code == Disposition.ONEHAND || code == ClavierView.EXIT_ONEHAND && !sp.getBoolean(Prefs.cle(Reglages.this, "t9Mode"), false)) inverse(Prefs.cle(Reglages.this, "oneHand"), false);
            else if (code == Disposition.T9 || code == ClavierView.EXIT_ONEHAND) inverse(Prefs.cle(Reglages.this, "t9Mode"), false);
            else if (code == ClavierView.SIDE) inverse(Prefs.cle(Reglages.this, "oneHandRight"), true);
        }
        private void inverse(String k, boolean def) { sp.edit().putBoolean(k, !sp.getBoolean(k, def)).apply(); }
    }

    // ---------------------------------------------------------------- premiers pas

    private void cartePremiersPas() {
        LinearLayout c = card("Mise en route");
        String[] l = {"Activer le clavier", "Le choisir comme clavier", "Autoriser le micro pour la dictée"};
        etapes = new TextView[3];
        for (int i = 0; i < 3; i++) {
            final int k = i;
            LinearLayout r = ui.row();
            r.setPadding(0, ui.px(5), 0, ui.px(5));
            r.addView(ui.text(l[i], 15.5f, pal.text, false), Ui.lp(0, -2, 1));
            etapes[i] = ui.button("", true, v -> etape(k));
            etapes[i].setMinHeight(ui.px(38));
            etapes[i].setPadding(ui.px(16), ui.px(8), ui.px(16), ui.px(8));
            r.addView(etapes[i]);
            c.addView(r);
        }
        EditText test = new EditText(this);
        test.setHint("Essayez le clavier ici");
        test.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        test.setTextColor(pal.text);
        test.setHintTextColor(pal.dim);
        test.setBackground(ui.round(Palette.alpha(pal.dim, 0.16f), 14));
        test.setPadding(ui.px(14), ui.px(13), ui.px(14), ui.px(13));
        LinearLayout.LayoutParams lp = Ui.lp(-1, -2, 0);
        lp.topMargin = ui.px(8);
        c.addView(test, lp);
    }

    private void etape(int i) {
        if (i == 0) startActivity(new Intent(Settings.ACTION_INPUT_METHOD_SETTINGS));
        else if (i == 1) {
            InputMethodManager imm = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
            if (imm != null) imm.showInputMethodPicker();
        } else askMic();
    }

    private void refreshStatus() {
        if (etapes == null) return;
        InputMethodManager imm = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
        boolean enabled = false;
        if (imm != null) for (InputMethodInfo i : imm.getEnabledInputMethodList()) if (i.getPackageName().equals(getPackageName())) enabled = true;
        String cur = Settings.Secure.getString(getContentResolver(), Settings.Secure.DEFAULT_INPUT_METHOD);
        boolean[] ok = {enabled, cur != null && cur.startsWith(getPackageName() + "/"),
                checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED};
        String[] a = {"Activer", "Choisir", "Autoriser"};
        for (int i = 0; i < 3; i++) {
            etapes[i].setText(ok[i] ? "Fait" : a[i]);
            etapes[i].setEnabled(!ok[i]);
            etapes[i].setTextColor(ok[i] ? pal.dim : pal.onAccent);
            etapes[i].setBackground(ok[i] ? ui.round(Palette.alpha(pal.dim, 0.16f), 14) : ui.ripple(ui.gradient(14), 14));
        }
    }

    private void askMic() {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED)
            requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, 1);
    }

    @Override
    public void onRequestPermissionsResult(int rc, String[] p, int[] g) {
        refreshStatus();
        if (rc != 2) return;
        if (Presse.autorise(this)) {
            sp.edit().putLong("presseDepuis", System.currentTimeMillis() / 1000).apply();
        } else {
            sp.edit().putString("presseImages", "copiees").apply();
            android.widget.Toast.makeText(this, "Sans l'accès à toutes les photos, seules les images copiées sont gardées", android.widget.Toast.LENGTH_LONG).show();
            refaire();
        }
    }

    // ---------------------------------------------------------------- mises à jour

    private void carteMaj() {
        LinearLayout c = card("Mises à jour");
        majTitre = ui.text("", 15.5f, pal.text, true);
        c.addView(majTitre);
        majTexte = ui.text("", 13.5f, pal.dim, false);
        majTexte.setPadding(0, ui.px(4), 0, ui.px(10));
        majTexte.setLineSpacing(0, 1.15f);
        c.addView(majTexte);
        majFond = new FrameLayout(this);
        majFond.setBackground(ui.round(Palette.alpha(pal.dim, 0.25f), 4));
        majFond.setClipToOutline(true);
        majBarre = new View(this);
        majBarre.setBackground(ui.gradient(4));
        majBarre.setPivotX(0);
        majFond.addView(majBarre, new FrameLayout.LayoutParams(-1, -1));
        majFond.setVisibility(View.GONE);
        LinearLayout.LayoutParams lf = Ui.lp(-1, ui.px(7), 0);
        lf.bottomMargin = ui.px(12);
        c.addView(majFond, lf);
        majBouton = ui.button("", true, v -> { if (MiseAJour.enAttente(this) != null) installer(); else verifier(); });
        c.addView(majBouton);
        majNavigateur = ui.button("Télécharger avec le navigateur", false, v -> {
            try { startActivity(new Intent(Intent.ACTION_VIEW, android.net.Uri.parse(MiseAJour.DOSSIER + "clavier.apk"))); } catch (RuntimeException ignored) { }
        });
        majNavigateur.setVisibility(View.GONE);
        LinearLayout.LayoutParams ln = Ui.lp(-1, -2, 0);
        ln.topMargin = ui.px(8);
        c.addView(majNavigateur, ln);
        ui.toggle(c, "majAuto", "Vérifier automatiquement", "Deux fois par jour au plus ; une pastille prévient", true);
        if (Build.VERSION.SDK_INT >= 31) ui.toggle(c, "majInstall", "Installer sans demander", "Quand le clavier ne sert pas", false);
        if (majEnCours) majSuivre(); else majAffiche(null);
    }

    private void majAffiche(String erreur) {
        if (majTitre == null || majEnCours) return;
        MiseAJour.Info i = MiseAJour.enAttente(this);
        int v = MiseAJour.version(this);
        majFond.setVisibility(View.GONE);
        majNavigateur.setVisibility(erreur != null && i != null ? View.VISIBLE : View.GONE);
        majBouton.setEnabled(true);
        majBouton.setAlpha(1);
        if (i != null) {
            majTitre.setText("Version " + i.version + " disponible");
            majTexte.setText(erreur != null ? erreur : "Vous avez la version " + v + "." + (i.notes.isEmpty() ? "" : "\n\n" + i.notes));
            majBouton.setText("Installer la mise à jour");
        } else {
            majTitre.setText("Version " + v);
            long d = sp.getLong("majDate", 0);
            majTexte.setText(erreur != null ? erreur : d == 0 ? "Pas encore vérifié."
                    : "Le clavier est à jour. Vérifié " + (System.currentTimeMillis() - d < 60000 ? "à l'instant" : android.text.format.DateUtils.getRelativeTimeSpanString(d, System.currentTimeMillis(), 60000).toString().toLowerCase()) + ".");
            majBouton.setText("Vérifier maintenant");
        }
    }

    private void verifier() {
        majBouton.setText("Vérification…");
        majBouton.setEnabled(false);
        majBouton.setAlpha(0.6f);
        MiseAJour.verifier(this, (i, err) -> { if (!isDestroyed() && !majEnCours) majAffiche(err); });
    }

    private void installer() {
        MiseAJour.Info i = MiseAJour.enAttente(this);
        if (i == null || majEnCours) return;
        if (!MiseAJour.autorisee(this)) {
            new AlertDialog.Builder(this).setTitle("Une autorisation, une seule fois")
                    .setMessage("Android demande votre accord pour que le clavier installe ses propres mises à jour. Activez l'interrupteur puis revenez ici.")
                    .setPositiveButton("Continuer", (d, w) -> { attendAutorisation = true; startActivity(MiseAJour.demandeAutorisation(this)); })
                    .setNegativeButton("Plus tard", null).show();
            return;
        }
        MiseAJour.installer(this, false); // déjà lancée ? on suit celle-là
        majSuivre();
    }

    private void majSuivre() {
        majEnCours = true;
        majBouton.setText("Mise à jour…");
        majBouton.setEnabled(false);
        majBouton.setAlpha(0.6f);
        majNavigateur.setVisibility(View.GONE);
        majBarre.setScaleX(MiseAJour.pourcent / 100f);
        majTexte.setText(MiseAJour.texte);
        majFond.setVisibility(View.VISIBLE);
        getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON); // écran éteint, le réseau se coupe
    }

    /** Ouvre la question d'Android ; sans réponse, le bouton reste là pour la reposer. */
    private void majConfirmer() {
        Intent q = MiseAJour.aConfirmer;
        MiseAJour.aConfirmer = null;
        majEnCours = false;
        getWindow().clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        majAffiche("Téléchargée. Acceptez la question d'Android pour finir.");
        majBouton.setText("Reposer la question");
        try { startActivity(q); } catch (RuntimeException e) { majAffiche("Android a refusé d'ouvrir l'installation."); }
    }

    private void majEtat(int pourcent, String texte, boolean fini) {
        if (isDestroyed()) return;
        if (MiseAJour.aConfirmer != null) {
            if (visible) majConfirmer();
            return;
        }
        if (fini) {
            majEnCours = false;
            getWindow().clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
            majAffiche(texte);
            return;
        }
        majTexte.setText(texte);
        majBarre.animate().scaleX(pourcent / 100f).setDuration(120);
    }

    // ---------------------------------------------------------------- mots appris

    private void oublier() {
        new AlertDialog.Builder(this).setMessage("Effacer tous les mots appris et l'historique de frappe ?")
                .setPositiveButton("Effacer", (d, w) -> {
                    new File(getFilesDir(), "appris.txt").delete();
                    getSharedPreferences("geste", MODE_PRIVATE).edit().clear().apply();
                    sp.edit().putLong("reset", System.currentTimeMillis()).apply();
                })
                .setNegativeButton("Annuler", null).show();
    }

    private void showLearned() {
        ArrayList<String[]> l = new ArrayList<>();
        try (BufferedReader r = new BufferedReader(new InputStreamReader(new FileInputStream(new File(getFilesDir(), "appris.txt")), StandardCharsets.UTF_8))) {
            for (String line; (line = r.readLine()) != null; ) {
                String[] p = line.split("\t");
                if (p.length >= 2) l.add(p);
            }
        } catch (Exception ignored) {
            // rien d'appris pour l'instant
        }
        l.sort((a, b) -> Integer.parseInt(b[1]) - Integer.parseInt(a[1]));
        StringBuilder s = new StringBuilder(l.isEmpty() ? "Aucun mot pour l'instant." : "");
        for (int i = 0; i < Math.min(300, l.size()); i++) s.append(l.get(i)[0]).append("  ").append(l.get(i)[1]).append('\n');
        new AlertDialog.Builder(this).setTitle("Mots les plus utilisés").setMessage(s).setPositiveButton("Fermer", null).show();
    }

    private String texteHorsLigne(Ecoute.Modele m) {
        return (m.prete(this) ? "Supprimer : " : "Installer : ") + m.nom.toLowerCase(java.util.Locale.FRENCH).replace("kroko", "Kroko").replace("canary", "Canary") + (m.prete(this) ? "" : ", " + m.taille + " Mo");
    }

    private final java.util.HashMap<Ecoute.Modele, TextView> boutonsModele = new java.util.HashMap<>();

    private void horsLigne(Ecoute.Modele m, TextView moteur) {
        TextView b = boutonsModele.get(m);
        if (m.prete(this)) {
            new AlertDialog.Builder(this).setMessage("Supprimer ce moteur de dictée ? Il faudra le retélécharger pour s'en resservir.")
                    .setPositiveButton("Supprimer", (d, i) -> {
                        Ecoute.supprimer(this, m);
                        if (m.id.equals(sp.getString("dictEngine", ""))) sp.edit().putString("dictEngine", "").apply();
                        b.setText(texteHorsLigne(m));
                        moteur.setText("Moteur : " + Dictee.nomMoteur(this, Prefs.load(this)));
                    }).setNegativeButton("Annuler", null).show();
            return;
        }
        moteur.setText("Moteur : téléchargement…");
        Ecoute.telecharger(this, m, (p, err) -> {
            if (err != null) { b.setText("Échec : " + err + ". Toucher pour réessayer"); moteur.setText("Moteur : " + Dictee.nomMoteur(this, Prefs.load(this))); }
            else if (p < 100) { b.setText("Téléchargement… " + p + " %"); moteur.setText("Moteur : téléchargement… " + p + " %"); }
            else {
                sp.edit().putString("dictEngine", m.id).apply();
                b.setText(texteHorsLigne(m));
                moteur.setText("Moteur : " + Dictee.nomMoteur(this, Prefs.load(this)));
            }
        });
    }

    private void choisirMoteur(TextView bouton) {
        java.util.List<String[]> l = new java.util.ArrayList<>();
        // les moteurs hors ligne sont toujours proposés, même pas encore téléchargés
        for (Ecoute.Modele m : Ecoute.MODELES) if (!m.prete(this)) l.add(new String[]{m.id, m.nom + "\nà télécharger, " + m.taille + " Mo"});
        l.addAll(Dictee.moteurs(this));
        String[] noms = new String[l.size() + 1];
        noms[0] = "Celui du téléphone";
        int cur = 0;
        for (int i = 0; i < l.size(); i++) {
            noms[i + 1] = l.get(i)[1];
            if (l.get(i)[0].equals(sp.getString("dictEngine", ""))) cur = i + 1;
        }
        new AlertDialog.Builder(this).setTitle("Moteur de dictée").setSingleChoiceItems(noms, cur, (d, i) -> {
            for (Ecoute.Modele m : Ecoute.MODELES) if (i > 0 && l.get(i - 1)[0].equals(m.id) && !m.prete(this)) { d.dismiss(); horsLigne(m, bouton); return; }
            sp.edit().putString("dictEngine", i == 0 ? "" : l.get(i - 1)[0]).apply();
            bouton.setText("Moteur : " + Dictee.nomMoteur(this, Prefs.load(this)));
            d.dismiss();
        }).setNegativeButton("Annuler", null).show();
    }

    private void partagerTraces() {
        String t = Traces.lire(this);
        if (t.isEmpty()) { android.widget.Toast.makeText(this, "Aucun tracé : activez l'option puis glissez quelques phrases", android.widget.Toast.LENGTH_LONG).show(); return; }
        startActivity(android.content.Intent.createChooser(new android.content.Intent(android.content.Intent.ACTION_SEND).setType("text/plain")
                .putExtra(android.content.Intent.EXTRA_TEXT, t), "Partager les tracés"));
    }
}

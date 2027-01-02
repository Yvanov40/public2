package app.clavier;

import android.Manifest;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.inputmethodservice.InputMethodService;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.view.KeyEvent;
import android.view.View;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.ExtractedText;
import android.view.inputmethod.ExtractedTextRequest;
import android.view.inputmethod.InputConnection;
import android.view.inputmethod.InputMethodInfo;
import android.view.inputmethod.InputMethodManager;
import android.view.inputmethod.InputMethodSubtype;
import android.widget.FrameLayout;

import java.io.File;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicReference;

/** Le clavier : logique de saisie (mots en cours, corrections, swipe, T9, dictée). */
public class ClavierService extends InputMethodService implements ClavierView.Listener, Dictee.Callback,
        SharedPreferences.OnSharedPreferenceChangeListener {

    // Dictionnaire partagé (chargé une fois, en arrière-plan)
    private static final AtomicReference<Dico> DICO = new AtomicReference<>();
    private static volatile String dicoKey = "";
    private static final Object LOCK = new Object();

    private final Handler main = new Handler(Looper.getMainLooper());
    private ClavierView view;
    private FrameLayout root;
    private Cadre cadre; // le clavier et ses panneaux, dans root
    private Panneau panel;
    private Prefs p;
    private final Swipe swipe = new Swipe();
    private Dictee dictee;

    // champ courant
    private EditorInfo info;
    private boolean noSuggest, noLearn, noAutoCap, noCorrect, password, multiLine;
    private int enterAction;

    // mot en cours
    private final StringBuilder word = new StringBuilder();
    private final ArrayList<float[]> taps = new ArrayList<>();
    private boolean wordSwiped;
    private List<String> shown = new ArrayList<>();
    private List<Dico.Cand> lastCands;
    // correction automatique prévue pour le mot en cours (calculée pour fixFor)
    private Dico.Fix fix;
    private String fixFor;
    private int ctx = -1;                 // ce qu'attend la grammaire ; -1 : pas encore regardé
    private String prevRaw, prevOut;      // mot validé juste avant : tel que tapé, tel qu'écrit
    private boolean manualShift, capManual;
    private Dico.Past past;               // mot précédent, revu quand on connaît le suivant
    private float[] lastTap;
    private Frappe.Avant avant;           // mot tapé juste avant, avec le modèle de phrases
    private float[] signeTap;             // où le doigt a touché l'espace, le point ou la virgule
    private Doigt doigt = new Doigt();    // de quel côté tombent les doigts
    private int doigtMots;
    private List<Dico.Cand> swipeCands;
    private final Phrase phrase = new Phrase(); // les derniers mots glissés, encore réparables
    private float[] decodedPts;            // tracé qu'on vient de lire, en unités de touche
    private float[] lastPts;               // tracé du mot en cours
    private final Runnable suggest = this::computeSuggestions;

    // état
    private int shift;                // 0 non, 1 une lettre, 2 verrouillé
    private long lastShiftTap;
    private String page = "lettres";  // lettres, sym, sym2, num, t9
    private int selStart = -1, selEnd = -1;
    private String undoTyped, undoCorrected; // annuler la dernière correction par ⌫
    private boolean lastWasSpace, lastSpaceAfterWord;
    private long lastSpaceTime;
    private String dictPrefix = "";
    private boolean dictOpen, dictCaps;

    // T9
    private final StringBuilder t9 = new StringBuilder();
    private List<String> t9c = new ArrayList<>();
    private int t9i;
    private long lastPunct;
    private int punctIdx;
    private static final String PUNCT = ".,?!'-";

    // ---------------------------------------------------------------- cycle de vie

    @Override
    public void onCreate() {
        super.onCreate();
        p = Prefs.load(this);
        Prefs.sp(this).registerOnSharedPreferenceChangeListener(this);
        applySwipePrefs();
        loadDico();
        presse = new Presse(this);
        android.content.ClipboardManager m = getSystemService(android.content.ClipboardManager.class);
        if (m != null) m.addPrimaryClipChangedListener(copie);
    }

    private Presse presse;
    private Copies copies;
    private final android.content.ClipboardManager.OnPrimaryClipChangedListener copie = this::noterCopie;

    private void noterCopie() {
        if (!p.presse || presse == null) return;
        presse.noter(!p.presseImages.equals("non"));
        noterGalerie();
    }

    // ---- images enregistrées sur le téléphone, si l'utilisateur l'a demandé et autorisé

    private android.database.ContentObserver galerie;
    private final Runnable noterGalerie = this::noterGalerie;

    private void noterGalerie() {
        boolean oui = p.presse && presse != null && p.presseImages.equals("toutes") && Presse.autorise(this);
        if (oui) presse.noterEnregistrees(Prefs.sp(this).getLong("presseDepuis", Long.MAX_VALUE));
        if (oui == (galerie != null)) return;
        if (!oui) {
            getContentResolver().unregisterContentObserver(galerie);
            galerie = null;
            return;
        }
        galerie = new android.database.ContentObserver(main) {
            @Override public void onChange(boolean soi) { // plusieurs signaux par image : on attend la fin
                main.removeCallbacks(noterGalerie);
                main.postDelayed(noterGalerie, 900);
            }
        };
        getContentResolver().registerContentObserver(android.provider.MediaStore.Images.Media.EXTERNAL_CONTENT_URI, true, galerie);
    }

    @Override
    public void onDestroy() {
        android.content.ClipboardManager m = getSystemService(android.content.ClipboardManager.class);
        if (m != null) m.removePrimaryClipChangedListener(copie);
        main.removeCallbacks(noterGalerie);
        if (galerie != null) getContentResolver().unregisterContentObserver(galerie);
        galerie = null;
        presse.fermer();
        presse = null;
        Prefs.sp(this).unregisterOnSharedPreferenceChangeListener(this);
        stopDictation();
        saveUser();
        if (Build.VERSION.SDK_INT >= 31 && flou != null) getSystemService(android.view.WindowManager.class).removeCrossWindowBlurEnabledListener(flou);
        super.onDestroy();
    }

    @Override
    public void onSharedPreferenceChanged(SharedPreferences s, String cle) {
        String key = Prefs.nom(cle);
        if (key != null && key.startsWith("maj")) {
            if (view != null) main.post(this::updateBadge);
            return;
        }
        p = Prefs.load(this);
        if (key != null && key.startsWith("vol") && !key.equals("volVoile")) return; // place du clavier volant : déjà à l'écran
        applySwipePrefs();
        if (key != null && key.startsWith("presse")) noterGalerie();
        if ("english".equals(key)) loadDico();
        if ("t9Mode".equals(key) && (page.equals("t9") || page.equals("lettres"))) {
            if (word.length() > 0) commitWord(false);
            t9Commit(false);
            page = p.t9Mode ? "t9" : "lettres";
        }
        if ("reset".equals(key)) { doigt = new Doigt(); if (view != null) view.doigt = doigt; }
        if ("reset".equals(key) && dico() != null) {
            dico().clearLearning();
            saveUser();
        }
        if (view != null) main.post(() -> {
            refreshLayout();
            showSuggestions();
            if (panel != null) openPanel(false); // redessiné aux nouvelles couleurs
        });
    }

    private void applySwipePrefs() {
        swipe.freqW = p.swipeFreq / 100.0;
        gesteDe = null;
        swipe.shapeW = p.swipeShape / 10.0;
        swipe.tolerance = p.swipeTol / 100.0;
    }

    private String gesteDe;

    /** Le doigt ne fait pas le même geste en T9 : chaque clavier a sa mémoire. */
    private String geste() {
        String k = view.disposition().name.equals("t9") ? "t9" : "abc";
        if (!k.equals(gesteDe)) {
            swipe.geste(getSharedPreferences("geste", MODE_PRIVATE).getString(Swipe.MEMOIRE + k, null));
            gesteDe = k;
        }
        return k;
    }

    private void loadDico() {
        final String key = p.english ? "fr+en" : "fr";
        if (key.equals(dicoKey) && DICO.get() != null) return;
        dicoKey = key;
        final File user = new File(getFilesDir(), "appris.txt");
        new Thread(() -> {
            synchronized (LOCK) {
                try {
                    Dico old = DICO.get();
                    if (old != null) old.saveUser(user);
                    Dico d = new Dico();
                    if (key.equals("fr+en")) {
                        d.load(new InputStream[]{getAssets().open("fr.txt"), getAssets().open("en.txt")}, new int[]{0, 40});
                    } else {
                        d.load(new InputStream[]{getAssets().open("fr.txt")}, new int[]{0});
                    }
                    d.loadPairs(getAssets().open("paires.bin"));
                    d.loadUser(user);
                    DICO.set(d);
                    if (REGARD.get() == null) REGARD.set(new Regard(getAssets().open("geste.txt")));
                    if (LANGUE.get() == null) LANGUE.set(langue());
                } catch (Exception e) {
                    e.printStackTrace();
                }
            }
        }, "dico").start();
    }

    static final java.util.concurrent.atomic.AtomicReference<Langue> LANGUE = new java.util.concurrent.atomic.AtomicReference<>();

    /** Poids appris pour juger les tracés de près. */
    static final java.util.concurrent.atomic.AtomicReference<Regard> REGARD = new java.util.concurrent.atomic.AtomicReference<>();

    /** Le modèle de phrases, lu sur place dans l'appli (rien n'est chargé en mémoire). */
    private Langue langue() {
        try (android.content.res.AssetFileDescriptor f = getAssets().openFd("langue.lm"); java.io.FileInputStream s = f.createInputStream()) {
            return new Langue(s.getChannel().map(java.nio.channels.FileChannel.MapMode.READ_ONLY, f.getStartOffset(), f.getLength()));
        } catch (Exception e) {
            e.printStackTrace();
            return null; // le clavier marche sans, en moins bien
        }
    }

    /** Le modèle s'il est prêt et voulu. */
    private Langue phrases() { return p.ia ? LANGUE.get() : null; }

    private Dico dico() { return DICO.get(); }

    private void saveUser() {
        Dico d = dico();
        if (d != null) {
            final File f = new File(getFilesDir(), "appris.txt");
            new Thread(() -> d.saveUser(f)).start();
        }
    }

    @Override
    public View onCreateInputView() {
        view = new ClavierView(this);
        view.setListener(this);
        doigt = Doigt.lire(getSharedPreferences("geste", MODE_PRIVATE).getString("doigt", null));
        view.doigt = doigt;
        panel = null;
        emojis = null;
        copies = null;
        gifs = null;
        if (pageAvantGifs != null) { page = pageAvantGifs; pageAvantGifs = null; }
        root = new Racine(this);
        cadre = new Cadre(this, new Cadre.Actions() {
            @Override public void range(float fx, float fy, int largeur) {
                String k = cleVolant();
                Prefs.sp(ClavierService.this).edit().putFloat("volX" + k, fx).putFloat("volY" + k, fy).putInt("volL" + k, largeur).apply();
            }
            @Override public void poser() { Prefs.sp(ClavierService.this).edit().putString(Prefs.cle(ClavierService.this, "forme"), "normal").apply(); }
        });
        root.addView(cadre, new FrameLayout.LayoutParams(-1, -2));
        cadre.addView(view, new FrameLayout.LayoutParams(-1, -2));
        refreshLayout();
        if (micro) view.setDictation(true, ""); // écran tourné pendant la dictée
        updateBadge();
        return root;
    }

    /** Conteneur du clavier : laisse la place de la barre de navigation quand Android dessine dessous. */
    private static final class Racine extends FrameLayout {
        Racine(Context c) { super(c); }

        @Override
        public WindowInsets onApplyWindowInsets(WindowInsets in) {
            int b = Build.VERSION.SDK_INT >= 30
                    ? in.getInsets(WindowInsets.Type.navigationBars() | WindowInsets.Type.tappableElement()).bottom
                    : in.getSystemWindowInsetBottom();
            if (b != getPaddingBottom()) {
                setPadding(0, 0, 0, b);
                // Android peut prévenir au milieu d'une mise en page et oublier la demande faite à ce moment-là :
                // la fenêtre resterait trop courte et la dernière rangée coupée. On redemande juste après.
                post(this::requestLayout);
            }
            return in;
        }

        private static final int ESSAIS = 5;
        private int essais;
        private final Runnable agrandir = this::requestLayout;

        @Override
        protected void onAttachedToWindow() {
            super.onAttachedToWindow();
            requestApplyInsets();
        }

        /** Garde-fou : si le clavier ne tient pas en entier dans la fenêtre, on redemande la bonne hauteur. */
        @Override
        protected void onMeasure(int w, int h) {
            super.onMeasure(w, h);
            // clavier volant : tout l'écran, pour pouvoir le poser n'importe où
            if (getChildAt(0) instanceof Cadre && ((Cadre) getChildAt(0)).volant)
                setMeasuredDimension(getMeasuredWidth(), MeasureSpec.getMode(h) == MeasureSpec.UNSPECIFIED ? getResources().getDisplayMetrics().heightPixels : MeasureSpec.getSize(h));
        }

        @Override
        protected void onLayout(boolean ch, int l, int t, int r, int b) {
            super.onLayout(ch, l, t, r, b);
            View v = getChildAt(0);
            if (v instanceof Cadre && ((Cadre) v).volant) { ((Cadre) v).placer(r - l, b - t - getPaddingBottom()); return; }
            if (v instanceof Cadre) v = ((Cadre) v).getChildAt(0); // le clavier dit la hauteur voulue, le cadre se laisse rogner
            if (v == null || v.getMeasuredHeight() + getPaddingBottom() <= b - t) { essais = 0; removeCallbacks(agrandir); return; }
            if (essais >= ESSAIS) return; // écran vraiment trop petit : on n'insiste pas
            removeCallbacks(agrandir);
            postDelayed(agrandir, 16L << essais++);
        }
    }

    // ---------------------------------------------------------------- panneau rapide et mises à jour

    private void openPanel(boolean entree) {
        if (root == null) return;
        if (word.length() > 0) commitWord(false);
        t9Commit(false);
        int[] pos = panel == null ? null : panel.position();
        Ui.remove(panel);
        panel = new Panneau(this, view.palette().uni(), p, new Panneau.Actions() {
            @Override public void fermer() { closePanel(true); }
            @Override public void changerClavier() { closePanel(false); onTool(ClavierView.SWITCH_IME); }
            @Override public void tousLesReglages(boolean maj) { openSettings("maj", maj); }
        }, entree);
        hauteurPanneau(true);
        cadre.addView(panel, new FrameLayout.LayoutParams(-1, -1));
        if (pos != null) panel.replacer(pos);
    }

    private Emojis emojis;

    private void openEmojis() {
        if (root == null || emojis != null) return;
        t9Commit(true);
        if (word.length() > 0) commitWord(true);
        updateShift();
        showSuggestions();
        emojis = new Emojis(this, view.palette().uni(), p, new Emojis.Actions() {
            @Override public void ecrire(String e) { emoji(e); }
            @Override public void effacer() { dictMain(); backspace(); }
            @Override public void gifs() { closePanel(false); ouvrirGifs(); }
            @Override public void fermer() { closePanel(true); }
        });
        hauteurPanneau(true);
        cadre.addView(emojis, new FrameLayout.LayoutParams(-1, -1));
    }

    // ---- GIF

    private Gifs gifs;
    private String pageAvantGifs;

    private void ouvrirGifs() {
        if (root == null || gifs != null) return;
        if (micro) onStopDictation();
        t9Commit(true);
        if (word.length() > 0) commitWord(true);
        gifs = new Gifs(this, view.palette().uni(), p, new Gifs.Actions() {
            @Override public void envoyer(Giphy.Gif g) { closePanel(false); envoyerGif(g); }
            @Override public void saisie(boolean oui) { saisieGif(oui); }
            @Override public void reglages() { openSettings("gif", true); }
            @Override public void fermer() { closePanel(true); }
        });
        hauteurPanneau(true);
        cadre.addView(gifs, new FrameLayout.LayoutParams(-1, -1));
    }

    /** Pendant la recherche, les touches écrivent dans la barre des GIF et non dans l'appli. */
    private void saisieGif(boolean oui) {
        if (oui == (pageAvantGifs != null)) return;
        hauteurPanneau(!oui);
        if (oui) {
            pageAvantGifs = page;
            page = "lettres";
            view.setListener(new RechercheGif());
        } else {
            page = pageAvantGifs;
            pageAvantGifs = null;
            view.setListener(this);
        }
        refreshLayout();
        if (oui) { shift = 0; view.setShift(0); view.setEnterIcon(Icones.LOUPE); } else updateShift();
    }

    private final class RechercheGif implements ClavierView.Listener {
        private final List<float[]> touches = new ArrayList<>();

        /** Corrige le dernier mot tapé, comme dans un message. */
        private void corriger() {
            String t = gifs.texte();
            int i = t.lastIndexOf(' ') + 1;
            if (dico() == null || p.autocorrect == 0 || touches.size() != t.length() - i || touches.isEmpty()) return;
            Dico.Fix f = dico().correct(t.substring(i), touches.toArray(new float[0][]), view.centers(), 0, null, p.autocorrect, false);
            if (f != null && !f.merge) gifs.texte(t.substring(0, i) + f.out);
            touches.clear();
        }

        @Override public void onKey(Disposition.Key k, float x, float y) {
            if (gifs == null) return;
            String t = gifs.texte();
            switch (k.code) {
                case Disposition.DEL:
                    touches.clear();
                    if (!t.isEmpty()) gifs.texte(t.substring(0, t.length() - Emojis.dernier(t)));
                    return;
                case Disposition.ENTER: corriger(); gifs.valider(); return;
                case Disposition.SYM: changer("sym"); return;
                case Disposition.SYM2: changer("sym2"); return;
                case Disposition.ABC: changer("lettres"); return;
                case ' ': corriger(); if (!gifs.texte().isEmpty() && !gifs.texte().endsWith(" ")) gifs.texte(gifs.texte() + " "); return;
            }
            if (k.code <= 0) return;
            if (k.isLetter()) {
                if (t.isEmpty() || t.endsWith(" ")) touches.clear();
                touches.add(toUnits(x, y));
            } else touches.clear();
            gifs.texte(t + (k.text != null ? k.text : k.label));
        }

        private void changer(String nom) { page = nom; refreshLayout(); view.setEnterIcon(Icones.LOUPE); }

        @Override public void onText(String s) { if (gifs != null) { touches.clear(); gifs.texte(gifs.texte() + s); } }

        @Override public void onSwipe(float[] pts, int n) {
            if (gifs == null || dico() == null) return;
            corriger();
            touches.clear();
            String t = gifs.texte();
            List<Dico.Cand> r = decode(pts, n, 20);
            if (r.isEmpty()) return;
            if (phrases() != null) r = phrases().ranger(dico(), r, t);
            gifs.texte(t + (t.isEmpty() || t.endsWith(" ") ? "" : " ") + r.get(0).w + " ");
        }

        @Override public String onSwipeLive(float[] pts, int n) { return null; }
        @Override public boolean onLongPress(Disposition.Key k) { return false; }
        @Override public void onCursor(int d) { }
        @Override public void onDeleteWords(int n) {
            if (gifs == null) return;
            touches.clear();
            String t = gifs.texte().trim();
            for (; n > 0 && !t.isEmpty(); n--) t = t.substring(0, t.lastIndexOf(' ') + 1).trim();
            gifs.texte(t.isEmpty() ? "" : t + " ");
        }
        @Override public void onSuggestion(int i) { }
        @Override public void onTool(int code) { if (code == ClavierView.SIDE || code == ClavierView.EXIT_ONEHAND && p.oneHand) ClavierService.this.onTool(code); }
        @Override public void onStopDictation() { }
        @Override public boolean onEffacerDebut() { return gifs != null && !gifs.texte().isEmpty(); }
        @Override public void onEffacerTout() { if (gifs != null) { touches.clear(); gifs.texte(""); } }
    }

    private void envoyerGif(Giphy.Gif g) {
        EditorInfo pour = info;
        if (!"image/gif".equals(Images.accepte("image/gif", pour == null ? null : pour.contentMimeTypes))) {
            if (g.lien.isEmpty()) { view.message("Cette appli n'accepte pas les GIF ici", 2500); return; }
            collerTexte(g.lien);
            view.message("Pas de GIF possible ici : lien collé", 2500);
            return;
        }
        boolean garder = !noLearn;
        view.message("Envoi du GIF…", 15000);
        new Thread(() -> {
            File f = null;
            try { f = Gifs.fichier(this, g); } catch (java.io.IOException e) { /* dit plus bas */ }
            File x = f;
            main.post(() -> {
                if (view == null) return;
                if (x == null) { view.message("GIF non téléchargé : vérifiez la connexion", 2500); return; }
                Gifs.retenir(this, g, garder);
                if (info == pour) envoyerImage(new Images.Copie(android.net.Uri.fromFile(x), "image/gif"));
                else view.message("", 1);
            });
        }, "gif").start();
    }

    private void ouvrirCopies() {
        if (root == null || copies != null) return;
        copies = new Copies(this, view.palette().uni(), p, presse, new Copies.Actions() {
            @Override public void coller(Presse.Element e) {
                closePanel(false);
                if (e.image()) envoyerImage(new Images.Copie(android.net.Uri.fromFile(presse.image(e)), e.type));
                else collerTexte(e.texte);
            }
            @Override public void fermer() { closePanel(false); }
        });
        Copies x = copies;
        presse.change = x::actualiser;
        hauteurPanneau(true);
        cadre.addView(copies, new FrameLayout.LayoutParams(-1, -1));
    }

    // ---- effacer maintenu : tout le texte

    private static final int BLOC = 4000;
    private String avantEffacer = "";   // ce qui précédait le curseur quand la touche a été maintenue
    private String toutEfface;          // de quoi annuler
    private final Runnable oubli = () -> { oublierEfface(); showSuggestions(); };

    private void oublierEfface() {
        toutEfface = null;
        main.removeCallbacks(oubli);
    }

    private static String texte(CharSequence c) { return c == null ? "" : c.toString(); }

    @Override
    public boolean onEffacerDebut() {
        InputConnection ic = ic();
        if (ic == null) return false;
        undoTyped = null; // on efface pour de bon : pas de retour à la frappe d'origine
        avantEffacer = texte(ic.getTextBeforeCursor(BLOC, 0)) + texte(ic.getSelectedText(0));
        return !avantEffacer.isEmpty() || !texte(ic.getTextAfterCursor(1, 0)).isEmpty();
    }

    /** Ce que la répétition a déjà effacé entre avant et maintenant. */
    static String dejaEfface(String avant, String reste) {
        for (int k = Math.min(avant.length(), reste.length()); k >= 0; k--)
            if (reste.endsWith(avant.substring(0, k))) return k == 0 && !reste.isEmpty() ? "" : avant.substring(k);
        return "";
    }

    @Override
    public void onEffacerTout() {
        dictMain();
        InputConnection ic = ic();
        if (ic == null) return;
        ic.beginBatchEdit();
        ic.finishComposingText();
        resetWord();
        t9.setLength(0);
        t9c = new ArrayList<>();
        t9i = 0;
        String choisi = texte(ic.getSelectedText(0));
        if (!choisi.isEmpty()) ic.commitText("", 1);
        String b = texte(ic.getTextBeforeCursor(BLOC, 0)), a = texte(ic.getTextAfterCursor(BLOC, 0));
        StringBuilder tout = new StringBuilder(dejaEfface(avantEffacer, b + choisi));
        tout.insert(0, choisi);
        while (!b.isEmpty() || !a.isEmpty()) {
            ic.deleteSurroundingText(b.length(), a.length());
            tout.insert(0, b).append(a);
            String b2 = texte(ic.getTextBeforeCursor(BLOC, 0)), a2 = texte(ic.getTextAfterCursor(BLOC, 0));
            if (b2.equals(b) && a2.equals(a)) {
                // l'appli refuse ou garde un reste : on sélectionne tout et on remplace
                ic.performContextMenuAction(android.R.id.selectAll);
                ic.commitText("", 1);
                break;
            }
            b = b2;
            a = a2;
        }
        ic.endBatchEdit();
        avantEffacer = "";
        past = null;
        avant = null;
        prevRaw = null;
        undoTyped = null;
        lastWasSpace = false;
        if (!password && tout.length() > 0) {
            toutEfface = tout.toString();
            main.postDelayed(oubli, 10_000);
        }
        updateShift();
        showSuggestions();
    }

    private void remettre() {
        String t = toutEfface;
        dictMain();
        InputConnection ic = ic();
        if (t == null || ic == null) return;
        ic.commitText(t, 1);
        updateShift();
        showSuggestions();
    }

    private void collerTexte(String t) {
        dictMain();
        InputConnection ic = ic();
        if (ic == null) return;
        ic.commitText(t, 1);
        undoTyped = null;
        past = null;
        avant = null;
        prevRaw = null;
        lastWasSpace = false;
        updateShift();
        showSuggestions();
    }

    private void emoji(String e) {
        dictMain();
        InputConnection ic = ic();
        if (ic == null) return;
        String b = charBefore();
        boolean colle = !p.autoSpace || b.isEmpty() || !Character.isLetterOrDigit(b.charAt(0)) && ".,;:!?…)'’".indexOf(b.charAt(0)) < 0;
        ic.commitText(colle ? e : " " + e, 1);
        undoTyped = null;
        past = null;
        avant = null;
        prevRaw = null;
        lastWasSpace = false;
    }

    /** Téléphone couché, le clavier est trop bas pour un panneau : il s'agrandit le temps de l'ouvrir. */
    private void hauteurPanneau(boolean ouvert) {
        float h = getResources().getDisplayMetrics().heightPixels;
        cadre.panneau(ouvert, !ouvert ? 0 : ClavierView.couche(this) ? Math.round(h * 0.62f) : p.forme.equals("mini") ? Math.round(h * 0.33f) : 0);
    }

    private void closePanel(boolean anim) {
        if (root != null) hauteurPanneau(false);
        Gifs g = gifs;
        if (g != null) { saisieGif(false); hauteurPanneau(false); gifs = null; Ui.remove(g); updateShift(); }
        Copies z = copies;
        copies = null;
        if (z != null) { presse.change = null; Ui.remove(z); updateShift(); }
        Emojis y = emojis;
        emojis = null;
        if (y != null) { Ui.remove(y); updateShift(); }
        Panneau x = panel;
        panel = null;
        if (x != null) x.sortir(anim && p.anim, () -> Ui.remove(x));
    }

    private void openSettings(String extra, boolean on) {
        closePanel(false);
        requestHideSelf(0);
        startActivity(new Intent(this, Reglages.class).putExtra(extra, on)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP));
    }

    private void updateBadge() {
        if (view != null) view.setBadge(MiseAJour.enAttente(this) != null);
    }

    private static boolean versionVue;

    private void checkUpdates() {
        if (!versionVue) { // l'installation ferme tout sans rien dire
            versionVue = true;
            int v = MiseAJour.version(this), avant = Prefs.sp(this).getInt("majVue", 0);
            if (v != avant) {
                Prefs.sp(this).edit().putInt("majVue", v).apply();
                File[] restes = getCacheDir().listFiles((d, n) -> n.startsWith("maj")); // l'installateur ne sert plus
                if (restes != null) for (File f : restes) f.delete();
            }
            if (avant > 0 && v > avant) view.message("Clavier mis à jour : version " + v, 3500);
        }
        if (!p.majAuto || !MiseAJour.aVerifier(this)) return;
        MiseAJour.verifier(this, (i, err) -> {
            updateBadge();
            if (i != null && view != null && word.length() == 0) view.message("Mise à jour disponible : ouvrez les réglages", 3500);
        });
    }

    private final Runnable autoInstall = () -> {
        MiseAJour.Info i = MiseAJour.enAttente(this);
        if (i != null && p.majInstall && Prefs.sp(this).getInt("majDemande", 0) != i.version && Build.VERSION.SDK_INT >= 31 && !isInputViewShown() && MiseAJour.autorisee(this)) {
            MiseAJour.installer(this, true);
        }
    };

    @Override
    public boolean onEvaluateFullscreenMode() { return false; }

    @Override
    public void onStartInputView(EditorInfo ei, boolean restarting) {
        super.onStartInputView(ei, restarting);
        if (gifs != null && gifs.saisie()) closePanel(false); // le champ a changé pendant la recherche
        info = ei;
        p = Prefs.load(this);
        applySwipePrefs();
        int cls = ei.inputType & InputType.TYPE_MASK_CLASS;
        int var = ei.inputType & InputType.TYPE_MASK_VARIATION;
        int flags = ei.inputType & InputType.TYPE_MASK_FLAGS;
        password = cls == InputType.TYPE_CLASS_TEXT && (var == InputType.TYPE_TEXT_VARIATION_PASSWORD
                || var == InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD || var == InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD)
                || cls == InputType.TYPE_CLASS_NUMBER && var == InputType.TYPE_NUMBER_VARIATION_PASSWORD;
        boolean emailOrUrl = cls == InputType.TYPE_CLASS_TEXT && (var == InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS
                || var == InputType.TYPE_TEXT_VARIATION_WEB_EMAIL_ADDRESS || var == InputType.TYPE_TEXT_VARIATION_URI
                || var == InputType.TYPE_TEXT_VARIATION_FILTER);
        boolean incognito = (ei.imeOptions & EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING) != 0;
        noSuggest = password || cls != InputType.TYPE_CLASS_TEXT; // TYPE_NULL (terminaux) : texte brut
        noCorrect = noSuggest || emailOrUrl || (flags & InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS) != 0 && !(cls == InputType.TYPE_CLASS_TEXT && var == 0);
        noAutoCap = password || emailOrUrl;
        noLearn = password || incognito || !p.learn;
        multiLine = (flags & InputType.TYPE_TEXT_FLAG_MULTI_LINE) != 0;
        enterAction = ei.imeOptions & EditorInfo.IME_MASK_ACTION;
        if ((ei.imeOptions & EditorInfo.IME_FLAG_NO_ENTER_ACTION) != 0) enterAction = EditorInfo.IME_ACTION_NONE;

        if (cls == InputType.TYPE_CLASS_NUMBER || cls == InputType.TYPE_CLASS_PHONE || cls == InputType.TYPE_CLASS_DATETIME) page = "num";
        else page = p.t9Mode ? "t9" : "lettres";

        selStart = ei.initialSelStart;
        selEnd = ei.initialSelEnd;
        resetWord();
        t9.setLength(0);
        undoTyped = null;
        oublierEfface();
        lastWasSpace = false;
        shift = 0;
        refreshLayout();
        updateShift();
        showSuggestions();
        main.removeCallbacks(autoInstall);
        noterCopie(); // copié pendant que le clavier était fermé
        styleWindow();
        checkUpdates();
        if (suspendu) reprendre();
    }

    // ---- thème Verre : la fenêtre du clavier est elle-même la vitre

    private Vitre.Fond fond;
    private Palette vitreDe; // couleurs avec lesquelles la vitre a été faite
    private Vitre.Reflet reflet;
    private Palette refletDe;
    private boolean refletAnime, micro;

    /** Le micro écoute, ou plus : la lumière autour du clavier le montre. */
    private void micro(boolean oui) {
        micro = oui;
        if (reflet != null) reflet.micro(oui);
    }

    private java.util.function.Consumer<Boolean> flou;

    private boolean flouPossible() {
        if (Build.VERSION.SDK_INT < 31) return false;
        android.view.WindowManager m = getSystemService(android.view.WindowManager.class);
        return m != null && m.isCrossWindowBlurEnabled();
    }

    /** Sans flou (téléphone ancien, économie d'énergie), la vitre se fait plus opaque pour rester lisible. */
    private float opacite(boolean flou) {
        float o = 1 - p.vitre / 100f;
        return flou ? o : Math.max(o, 0.88f);
    }

    // ---- clavier volant : la fenêtre couvre l'écran, mais seul le clavier s'y voit et reçoit les doigts

    private boolean volant() { return p.forme.equals("volant"); }

    /** Une place et une taille pour chaque sens de l'écran, à part pour le T9. */
    private String cleVolant() {
        return (ClavierView.couche(this) ? "L" : "P") + (view != null && view.disposition() != null && view.disposition().rowUnits == 4 ? "9" : "");
    }

    private boolean pleinEcran; // la fenêtre, elle, survit quand l'écran tourne et que le cadre est recréé

    private void flotter(Window w, Palette c) {
        if (!volant()) {
            cadre.fixe();
            if (!pleinEcran) return;
            pleinEcran = false;
            if (c.verre) largeurVitre(w); else w.setLayout(-1, -2);
            return;
        }
        String k = cleVolant();
        SharedPreferences s = Prefs.sp(this);
        float ecran = getResources().getDisplayMetrics().widthPixels / getResources().getDisplayMetrics().density;
        int l = k.endsWith("9") ? 250 : ClavierView.couche(this) ? 420 : Math.round(Math.min(380, ecran * 0.88f));
        boolean avant = cadre.volant;
        cadre.volant(c, p.volVoile / 100f, s.getFloat("volX" + k, k.equals("P") ? 0.5f : 1), s.getFloat("volY" + k, 0.94f), s.getInt("volL" + k, l));
        if (avant && w.getAttributes().height == -1) return;
        w.setFormat(android.graphics.PixelFormat.TRANSLUCENT);
        w.setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(0));
        if (Build.VERSION.SDK_INT >= 29) w.setNavigationBarContrastEnforced(false);
        w.setLayout(-1, -1);
        pleinEcran = true;
    }

    /** L'appli garde tout l'écran, et ce qui est à côté du clavier volant reste à elle. */
    @Override
    public void onComputeInsets(Insets o) {
        super.onComputeInsets(o);
        if (cadre == null || !cadre.volant || !cadre.isShown()) return;
        o.contentTopInsets = o.visibleTopInsets = root.getRootView().getHeight();
        o.touchableInsets = Insets.TOUCHABLE_INSETS_REGION;
        int[] q = new int[2];
        cadre.getLocationInWindow(q);
        o.touchableRegion.set(q[0], q[1], q[0] + cadre.getWidth(), q[1] + cadre.getHeight());
    }

    private void verre(Window w, boolean oui) {
        float dp = getResources().getDisplayMetrics().density;
        if (!oui) {
            if (fond == null) return;
            fond = null;
            w.setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(0));
            if (Build.VERSION.SDK_INT >= 31) w.setBackgroundBlurRadius(0);
            root.setClipToOutline(false);
            w.setLayout(-1, -2);
            return;
        }
        boolean f = flouPossible();
        Palette pal = view.palette();
        if (pal != vitreDe) { fond = null; vitreDe = pal; }
        if (fond == null) {
            fond = new Vitre.Fond(dp, opacite(f), pal);
            w.setFormat(android.graphics.PixelFormat.TRANSLUCENT);
            w.setBackgroundDrawable(fond);
            if (Build.VERSION.SDK_INT >= 31) w.setBackgroundBlurRadius(Math.round(26 * dp));
            if (Build.VERSION.SDK_INT >= 29) w.setNavigationBarContrastEnforced(false);
        } else fond.opacite(opacite(f));
        if (Build.VERSION.SDK_INT >= 31 && flou == null) {
            flou = b -> { if (fond != null) fond.opacite(opacite(b)); };
            getSystemService(android.view.WindowManager.class).addCrossWindowBlurEnabledListener(flou);
        }
        // le panneau rapide suit l'arrondi du haut
        root.setOutlineProvider(new android.view.ViewOutlineProvider() {
            @Override public void getOutline(android.view.View v, android.graphics.Outline o) {
                float k = Vitre.RAYON * dp;
                o.setRoundRect(0, 0, v.getWidth(), v.getHeight() + (int) k, k);
            }
        });
        root.setClipToOutline(true);
        largeurVitre(w);
    }

    /** La lumière du micro, autour de la vitre ou du clavier entier selon le thème. */
    private void lumiere(Window w, Palette c) {
        android.view.View decor = w.getDecorView(), cible = volant() ? cadre : c.verre ? decor : root;
        boolean anime = p.anim && android.animation.ValueAnimator.areAnimatorsEnabled();
        if (reflet == null || c != refletDe || anime != refletAnime || cible.getForeground() != reflet) {
            Vitre.Reflet r = new Vitre.Reflet(getResources().getDisplayMetrics().density, anime, c);
            if (!c.verre && !volant()) r.coinsBas(coinEcran());
            r.suite(reflet);
            reflet = r;
            refletDe = c;
            refletAnime = anime;
            for (android.view.View x : new android.view.View[]{decor, root, cadre}) if (x != cible) x.setForeground(null);
            cible.setForeground(r);
        }
        reflet.micro(micro);
        view.pulse = anime ? reflet::toucher : null;
    }

    /** Arrondi du bas de l'écran, en pixels (0 si inconnu). */
    private float coinEcran() {
        if (Build.VERSION.SDK_INT < 31) return 0;
        android.view.WindowManager m = getSystemService(android.view.WindowManager.class);
        android.view.RoundedCorner k = m == null ? null : m.getDefaultDisplay().getRoundedCorner(android.view.RoundedCorner.POSITION_BOTTOM_LEFT);
        return k == null ? 0 : k.getRadius();
    }

    /** La vitre flotte : un peu de vide de chaque côté. */
    private void largeurVitre(Window w) {
        android.util.DisplayMetrics d = getResources().getDisplayMetrics();
        w.setGravity(android.view.Gravity.BOTTOM | android.view.Gravity.CENTER_HORIZONTAL);
        w.setLayout(d.widthPixels - Math.round(14 * d.density), -2);
    }

    @Override
    public void onConfigureWindow(Window w, boolean isFullscreen, boolean isCandidatesOnly) {
        super.onConfigureWindow(w, isFullscreen, isCandidatesOnly);
        if (volant()) w.setLayout(-1, -1);
        else if (fond != null) largeurVitre(w); // Android vient de remettre toute la largeur
    }

    /** Barre de navigation de la même couleur que le clavier. */
    private void styleWindow() {
        if (root == null || getWindow() == null || getWindow().getWindow() == null) return;
        Palette c = view.palette();
        Window w = getWindow().getWindow();
        boolean v = volant();
        verre(w, c.verre && !v);
        flotter(w, c);
        lumiere(w, c);
        if (c.verre || v) root.setBackground(null); else root.setBackgroundColor(c.bg2);
        if (Build.VERSION.SDK_INT < 35) w.setNavigationBarColor(c.verre || v ? 0 : c.bg2);
        if (Build.VERSION.SDK_INT >= 30 && w.getInsetsController() != null) {
            int f = WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
            w.getInsetsController().setSystemBarsAppearance(c.dark ? 0 : f, f);
        }
    }

    @Override
    public void onFinishInputView(boolean finishing) {
        super.onFinishInputView(finishing);
        if ((micro || suspendu) && tourne()) suspendre(); else stopDictation();
        oublierEfface();
        closePanel(false);
        saveUser();
        // l'installation ferme le clavier : on attend qu'il ne serve plus
        main.removeCallbacks(autoInstall);
        main.postDelayed(autoInstall, 20000);
    }

    @Override
    public void onFinishInput() {
        super.onFinishInput();
        resetWord();
        t9.setLength(0);
    }

    @Override
    public void onUpdateSelection(int os, int oe, int ns, int ne, int cs, int ce) {
        super.onUpdateSelection(os, oe, ns, ne, cs, ce);
        selStart = ns;
        selEnd = ne;
        if (dictOpen && (ns != ne || ce >= 0 && ns != ce)) dictFiger(); // curseur déplacé : la suite s'écrira là
        boolean composing = word.length() > 0 || t9.length() > 0;
        if (composing && (ns != ne || ce >= 0 && ns != ce || cs < 0 && !stillThere())) {
            // le curseur a bougé ailleurs : on abandonne le mot en cours
            resetWord();
            t9.setLength(0);
            InputConnection ic = getCurrentInputConnection();
            if (ic != null) ic.finishComposingText();
            showSuggestions();
        }
        if (word.length() == 0 && t9.length() == 0) updateShift();
    }

    /** Annonce en retard de l'appli (frappe rapide) : le mot en cours est-il toujours juste avant le curseur ? */
    private boolean stillThere() {
        InputConnection ic = ic();
        String w = t9.length() > 0 ? t9Text() : word.toString();
        CharSequence b = ic == null ? null : ic.getTextBeforeCursor(w.length(), 0);
        return b != null && w.contentEquals(b);
    }

    private String t9Text() {
        String w = t9c.isEmpty() ? "" : t9c.get(Math.min(t9i, t9c.size() - 1));
        return w.substring(0, Math.min(w.length(), t9.length()));
    }

    private void refreshLayout() {
        if (view == null) return;
        Disposition d;
        switch (page) {
            case "sym": d = Disposition.symboles(1); break;
            case "sym2": d = Disposition.symboles(2); break;
            case "num": {
                int cls = info == null ? 0 : info.inputType & InputType.TYPE_MASK_CLASS;
                d = Disposition.pave(cls == InputType.TYPE_CLASS_PHONE);
                break;
            }
            case "t9": d = Disposition.t9(); break;
            default: {
                boolean couche = ClavierView.couche(this) && !volant(); // pas la place d'une cinquième rangée
                d = Disposition.lettres(p.layout, p.numberRow && !couche, p.digitHints || p.numberRow && couche, p.signes);
            }
        }
        view.bandeEnHaut(pageAvantGifs != null);
        view.volant(volant(), p.volVoile / 100f);
        view.configure(p, d);
        styleWindow();
        view.setShift(shift);
        view.setEnterIcon(enterIcon());
        view.setSpaceLabel(p.english ? "FR · EN" : "Français");
    }

    private String enterIcon() {
        if (multiLine && enterAction != EditorInfo.IME_ACTION_SEARCH && enterAction != EditorInfo.IME_ACTION_SEND) return Icones.ENTREE;
        switch (enterAction) {
            case EditorInfo.IME_ACTION_GO:
            case EditorInfo.IME_ACTION_NEXT: return Icones.SUIVANT;
            case EditorInfo.IME_ACTION_SEARCH: return Icones.LOUPE;
            case EditorInfo.IME_ACTION_SEND: return Icones.ENVOYER;
            case EditorInfo.IME_ACTION_DONE: return Icones.OK;
            default: return Icones.ENTREE;
        }
    }

    // ---------------------------------------------------------------- outils

    private InputConnection ic() { return getCurrentInputConnection(); }

    private void resetWord() {
        word.setLength(0);
        taps.clear();
        wordSwiped = false;
        lastCands = null;
        fix = null;
        fixFor = null;
        ctx = -1;
        capManual = false;
    }

    private String charBefore() {
        InputConnection ic = ic();
        if (ic == null) return "";
        CharSequence s = ic.getTextBeforeCursor(1, 0);
        return s == null ? "" : s.toString();
    }

    private void updateShift() {
        manualShift = false;
        if (shift == 2) { if (view != null) view.setShift(2); return; }
        int s = 0;
        if (p.autoCap && !noAutoCap && info != null && word.length() == 0 && t9.length() == 0) {
            InputConnection ic = ic();
            if (ic != null && ic.getCursorCapsMode(info.inputType) != 0) s = 1;
        }
        shift = s;
        if (view != null) view.setShift(shift);
    }

    private float[] toUnits(float x, float y) {
        return new float[]{x / view.keyW(), y / view.keyH()};
    }

    private String applyCase(String w, boolean firstUpper, boolean allUpper) {
        if (allUpper) return w.toUpperCase(Locale.FRENCH);
        if (firstUpper && !w.isEmpty()) return w.substring(0, 1).toUpperCase(Locale.FRENCH) + w.substring(1);
        return w;
    }

    private void setComposing() {
        InputConnection ic = ic();
        if (ic != null) ic.setComposingText(word, 1);
    }

    // ---------------------------------------------------------------- suggestions

    /** Le mot en cours, avec la majuscule du début (même après une apostrophe tapée par erreur). */
    private static boolean firstUp(String w) {
        int i = w.length() > 1 && w.charAt(0) == '\'' ? 1 : 0;
        return !w.isEmpty() && Character.isUpperCase(w.charAt(i));
    }

    private static boolean allUp(String w) {
        return w.length() > 1 && w.equals(w.toUpperCase(Locale.FRENCH)) && !w.equals(w.toLowerCase(Locale.FRENCH)) && Dico.norm(w).length() > 1;
    }

    private float[][] tapArray() { return taps.size() == word.length() ? taps.toArray(new float[0][]) : null; }

    /** Texte avant le mot en cours. */
    private String textBeforeWord() {
        InputConnection ic = ic();
        CharSequence b = ic == null ? null : ic.getTextBeforeCursor(60 + word.length(), 0);
        if (b == null) return "";
        String s = b.toString();
        return s.endsWith(word.toString()) ? s.substring(0, s.length() - word.length()) : s;
    }

    /** Calcule (une fois par mot tapé) la correction que fera l'espace. */
    private Dico.Fix currentFix() {
        String typed = word.toString();
        if (typed.equals(fixFor)) return fix;
        fixFor = typed;
        fix = null;
        Dico d = dico();
        if (d == null || noCorrect || wordSwiped || typed.isEmpty() || allUp(typed)) return null;
        String before = null;
        if (ctx < 0) { before = textBeforeWord(); ctx = d.context(before); }
        Langue lm = phrases();
        if (lm != null) {
            if (before == null) before = textBeforeWord();
            fix = Frappe.corriger(d, lm, typed, tapArray(), view.centers(), before, avantDans(before), p.autocorrect, capManual);
            if (fix != null && !fix.merge && applyCase(fix.out, firstUp(typed), false).equals(typed)) fix = null;
            return fix;
        }
        String prev = null;
        if (prevRaw != null) {
            if (before == null) before = textBeforeWord();
            if (before.endsWith(prevOut + " ")) prev = prevRaw;
        }
        fix = d.correct(typed, tapArray(), view.centers(), ctx, prev, p.autocorrect, capManual);
        if (fix != null && !fix.merge && applyCase(fix.out, firstUp(typed), false).equals(typed)) fix = null;
        return fix;
    }

    /** Le mot tapé juste avant, s'il est toujours là et n'est suivi que d'un signe. */
    private Frappe.Avant avantDans(String before) {
        int n = before.length() - 1;
        if (avant == null || n < avant.out.length() || " .,".indexOf(before.charAt(n)) < 0 || !before.startsWith(avant.out, n - avant.out.length())) return null;
        return avant = Frappe.suivi(avant, before.substring(0, n - avant.out.length()), before.charAt(n), signeTap);
    }

    /** Le mot gardé dit où les doigts tombent vraiment : les zones de touche suivront. */
    private void apprendreDoigt(String typed, String out, float[][] t) {
        if (noLearn || t == null || typed.length() != out.length() || !p.doigt || !dico().known(out)) return;
        float[][] c = view.centers();
        float m = view.milieu();
        for (int i = 0; i < t.length; i++) {
            String l = Dico.norm(out.substring(i, i + 1));
            int k = l.length() == 1 ? l.charAt(0) - 'a' : -1;
            if (k < 0 || k > 25 || t[i] == null || Float.isNaN(c[k][0]) || Math.abs(t[i][0] - c[k][0]) + Math.abs(t[i][1] - c[k][1]) < 1e-3) continue; // position inventée
            doigt.apprendre(t[i][0] + doigt.x(t[i][0], m), t[i][1] + doigt.y(t[i][0], m), c[k][0], c[k][1], m);
        }
        if (++doigtMots % 8 == 0) getSharedPreferences("geste", MODE_PRIVATE).edit().putString("doigt", doigt.ecrire()).apply();
    }

    /** Choix du swipe, si le mot écrit en vient (sinon l'utilisateur a choisi lui-même : on n'y touche plus). */
    private List<Dico.Cand> pastCands(String out) {
        List<Dico.Cand> l = swipeCands;
        return l != null && !l.isEmpty() && l.get(0).w.equalsIgnoreCase(out) ? l : new ArrayList<>();
    }

    private String fixText(Dico.Fix f, String typed) {
        return applyCase(f.out, f.merge ? firstUp(f.repris > 0 && avant != null ? avant.out : prevOut) : firstUp(typed), false);
    }

    private void showSuggestions() {
        main.removeCallbacks(suggest);
        // pendant la frappe : la touche s'affiche d'abord, le calcul suit
        if (word.length() > 0 && !wordSwiped && !page.equals("t9")) main.postDelayed(suggest, 8);
        else computeSuggestions();
    }

    private void computeSuggestions() {
        if (view == null) return;
        if (toutEfface != null) {
            if (word.length() == 0 && t9.length() == 0) { view.setSuggestions(java.util.Collections.singletonList("Annuler"), 0); return; }
            oublierEfface();
        }
        if (page.equals("t9") && (t9.length() > 0 || word.length() == 0)) {
            if (t9.length() == 0) view.setSuggestions(null, -1);
            else view.setSuggestions(new ArrayList<>(t9c.subList(0, Math.min(3, t9c.size()))), Math.min(t9i, 2));
            return;
        }
        Dico d = dico();
        if (word.length() == 0 || noSuggest || d == null) {
            shown = new ArrayList<>();
            view.setSuggestions(null, -1);
            return;
        }
        String typed = word.toString();
        boolean firstUp = firstUp(typed), allUp = allUp(typed);
        if (wordSwiped) {
            // après un swipe : le mot choisi au milieu, les autres autour
            List<String> s = new ArrayList<>();
            if (lastCands != null) for (Dico.Cand c : lastCands) {
                String w = applyCase(c.w, firstUp, allUp);
                if (!s.contains(w)) s.add(w);
                if (d.alsoName(c.idx) && !firstUp && s.size() < 3) { // « pierre » : Pierre est proposé aussi
                    String n = applyCase(c.w, true, false);
                    if (!s.contains(n)) s.add(n);
                }
            }
            s.remove(typed);
            List<String> out = new ArrayList<>();
            if (!s.isEmpty()) out.add(s.get(0));
            out.add(typed);
            if (s.size() > 1) out.add(s.get(1));
            shown = out;
            view.setSuggestions(out, out.indexOf(typed));
            return;
        }
        Dico.Fix f = currentFix();
        List<Dico.Cand> cands = phrases() == null ? d.suggest(typed, tapArray(), view.centers(), 1.0, 8, Math.max(ctx, 0))
                : phrases().ranger(d, d.suggest(typed, tapArray(), view.centers(), 1.0, 24, 0), textBeforeWord());
        lastCands = cands;
        String auto = f == null ? null : fixText(f, typed);
        List<String> out = new ArrayList<>();
        String low = typed.toLowerCase(Locale.FRENCH);
        // gauche : ce qui est tapé ; milieu : la correction ou le meilleur ; droite : le suivant
        String mid = auto != null ? auto : (cands.isEmpty() ? null : cands.get(0).w);
        out.add(typed);
        if (auto != null) out.add(auto);
        else if (mid != null && !mid.equals(low)) { String m = applyCase(mid, firstUp, allUp); if (!m.equals(typed)) out.add(m); }
        int known = d.indexOf(typed);
        if (d.alsoName(known) && !firstUp && out.size() < 3) out.add(applyCase(d.word(known), true, false));
        for (Dico.Cand c : cands) {
            if (out.size() >= 3) break;
            String w = applyCase(c.w, firstUp, allUp);
            if (!out.contains(w) && !c.w.equals(low)) out.add(w);
        }
        // affichage [gauche, milieu, droite] = [tapé, correction ou meilleur, autre] ; en gras ce qu'écrira l'espace
        shown = out;
        view.setSuggestions(out, auto != null ? 1 : 0);
    }

    // ---------------------------------------------------------------- valider un mot

    /** Valide le mot en cours ; correct = appliquer la correction automatique. Renvoie le mot écrit. */
    private String commitWord(boolean correct) {
        if (word.length() == 0) return "";
        InputConnection ic = ic();
        String typed = word.toString(), tape = typed;
        String out = typed;
        float[][] doigts = tapArray();
        main.removeCallbacks(suggest);
        Dico.Fix f = correct ? currentFix() : null;
        if (f != null) out = fixText(f, typed);
        if (f != null && f.merge && ic != null) {
            // « met fre » : on efface aussi le mot d'avant et son espace
            String before = prevOut + " ";
            ic.setComposingText("", 1);
            if (f.repris > 0) {
                CharSequence b = ic.getTextBeforeCursor(f.repris, 0);
                before = b == null ? "" : b.toString();
                if (!noLearn) for (String w : before.split("[ .,]")) dico().unused(w);
            }
            ic.deleteSurroundingText(before.length(), 0);
            typed = before + typed;
        }
        if (ic != null) {
            ic.setComposingText(out, 1);
            ic.finishComposingText();
        }
        Dico.Past me = f != null && f.merge || capManual || noCorrect || allUp(typed) || out.contains(" ") || out.contains("'") && !wordSwiped && f == null ? null
                : new Dico.Past(typed, out, wordSwiped ? null : tapArray(), Math.max(ctx, 0), wordSwiped ? pastCands(out) : null);
        if (past != null && correct && ic != null && dico() != null && !(f != null && f.merge) && !(wordSwiped && past.swiped != null) && !(phrases() != null && !wordSwiped && past.swiped == null)) {
            // « ou est » → « où est » : le mot qu'on vient d'écrire éclaire celui d'avant
            String better = dico().revise(past, out, view.centers(), p.autocorrect);
            CharSequence b = better == null ? null : ic.getTextBeforeCursor(past.out.length() + 1 + out.length(), 0);
            if (b != null && (past.out + " " + out).contentEquals(b)) {
                better = applyCase(better, firstUp(past.out), false);
                if (!noLearn) dico().unused(past.out);
                ic.deleteSurroundingText(b.length(), 0);
                ic.commitText(better + " " + out, 1);
                typed = past.out + " " + typed;
                out = better + " " + out;
            }
        }
        if (correct && !noCorrect && p.autocorrect > 0 && ic != null && !out.contains(" ")) {
            CharSequence b = ic.getTextBeforeCursor(30, 0);
            String[] e = b == null || !b.toString().endsWith(out) ? null : Dico.expression(b.toString());
            if (e != null) { // « a peu près » → « à peu près »
                ic.deleteSurroundingText(e[0].length(), 0);
                ic.commitText(e[1], 1);
                String t = e[0].substring(0, Math.max(0, e[0].length() - out.length())) + typed;
                typed = t;
                out = e[1];
                me = null;
                doigts = null;
            }
        }
        past = me;
        avant = correct && !wordSwiped && !noCorrect ? Frappe.avant(tape, out, f != null && f.merge ? null : doigts, "") : null;
        if (correct && !wordSwiped && ic != null && dico() != null) apprendreDoigt(tape, out, doigts);
        if (!out.equals(typed)) { undoTyped = typed; undoCorrected = out; } else undoTyped = null;
        if (!noLearn && dico() != null) for (String w : out.split(" ")) { if (wordSwiped) dico().usedAuto(w); else dico().used(w, false); }
        if (wordSwiped && correct) adapter(word.toString());
        if (p.rec && !noLearn && wordSwiped && lastPts != null) {
            Traces.ajouter(this, view.disposition().name.equals("t9") ? Traces.t9(view.centers()) : p.layout, word.toString(), swipeCands == null || swipeCands.isEmpty() ? "" : swipeCands.get(0).w, lastPts, lastPts.length / 2);
        }
        lastPts = null;
        prevRaw = wordSwiped || !correct || out.contains(" ") ? null : (f != null && f.merge ? out : typed);
        prevOut = out;
        resetWord();
        return out;
    }

    // ---------------------------------------------------------------- touches

    @Override
    public void onKey(Disposition.Key k, float x, float y) {
        if (k.code == Disposition.MIC && dictee != null && dictee.running()) { onStopDictation(); return; }
        if (k.isLetter() || page.equals("t9") && k.code >= '2' && k.code <= '9') dictAvantLettre();
        else if (k.code != Disposition.SHIFT) dictMain();
        if (k.code == Disposition.EMOJI) { openEmojis(); return; }
        if (page.equals("t9")) { t9Tap = new float[]{x / view.uniteX(), y / view.uniteY()}; t9Key(k); return; }
        int code = k.code;
        lastTap = page.equals("lettres") ? toUnits(x, y) : null;
        if (code == ' ' || code == '.' || code == ',') signeTap = lastTap;
        switch (code) {
            case Disposition.SHIFT: {
                long now = System.currentTimeMillis();
                if (shift == 0) shift = 1;
                else if (shift == 1 && now - lastShiftTap < 350) shift = 2;
                else shift = 0;
                lastShiftTap = now;
                manualShift = shift > 0;
                view.setShift(shift);
                return;
            }
            case Disposition.DEL: backspace(); return;
            case Disposition.ENTER: enter(); return;
            case Disposition.SYM: page = "sym"; refreshLayout(); return;
            case Disposition.SYM2: page = "sym2"; refreshLayout(); return;
            case Disposition.ABC: page = p.t9Mode ? "t9" : "lettres"; refreshLayout(); updateShift(); return;
            case Disposition.MIC: startDictation(); return;
            case ' ': space(); return;
        }
        if (code <= 0) return;
        String t = k.text != null ? k.text : k.label;
        if (k.isLetter() && t.length() == 1) {
            letter(shift > 0 ? t.toUpperCase(Locale.FRENCH) : t, x, y);
        } else {
            text(t);
        }
    }

    /** Un mot glissé est complet : ce qui suit commence un nouveau mot, l'espace se met tout seul. */
    private void spaceAfterSwipe(InputConnection ic) {
        if (!p.autoSpace || !wordSwiped || word.length() == 0) return;
        ic.beginBatchEdit();
        commitWord(true);
        ic.commitText(" ", 1);
        ic.endBatchEdit();
    }

    private void letter(String c, float x, float y) {
        InputConnection ic = ic();
        if (ic == null) return;
        spaceAfterSwipe(ic);
        undoTyped = null;
        lastWasSpace = false;
        if (noSuggest) {
            ic.commitText(c, 1);
        } else {
            if (word.length() == 0) capManual = shift > 0 && manualShift;
            word.append(c);
            taps.add(toUnits(x, y));
            setComposing();
        }
        if (shift == 1) { shift = 0; view.setShift(0); }
        showSuggestions();
    }

    @Override
    public void onText(String s) {
        if (s.length() == 1 && Character.isLetter(s.charAt(0))) dictAvantLettre(); else dictMain();
        if (page.equals("t9")) {
            t9Commit(true);
            if (word.length() > 0) commitWord(true);
            if (s.length() == 1) ic().commitText(frenchSpace(s.charAt(0)) + s, 1); else ic().commitText(s, 1);
            return;
        }
        if (s.length() == 1 && Character.isLetter(s.charAt(0))) {
            String c = shift > 0 ? s.toUpperCase(Locale.FRENCH) : s;
            // lettre accentuée : fait partie du mot, sans position précise
            InputConnection ic = ic();
            if (ic == null) return;
            spaceAfterSwipe(ic);
            undoTyped = null;
            if (noSuggest) ic.commitText(c, 1);
            else {
                word.append(c);
                taps.add(null);
                setComposing();
            }
            if (shift == 1) { shift = 0; view.setShift(0); }
            showSuggestions();
            return;
        }
        text(s);
    }

    /** Ponctuation, chiffres, symboles. */
    private void text(String s) {
        InputConnection ic = ic();
        if (ic == null) return;
        char c = s.charAt(0);
        if ((c == '\'' || c == '’') && word.length() > 0) {
            // élision : « l' », « qu' »… validée seule, sans espace
            String w = word.toString().toLowerCase(Locale.FRENCH) + "'";
            Dico d = dico();
            if (d != null && d.known(w)) {
                word.append('\'');
                commitWord(false);
                updateShift();
                showSuggestions();
                return;
            }
            word.append('\'');
            taps.add(lastTap); // peut-être un « n » ou une espace à côté : la correction en tiendra compte
            setComposing();
            showSuggestions();
            return;
        }
        if (c == '\'' && !noSuggest && !noCorrect && page.equals("lettres") && lastTap != null && startOfWord()) {
            // « 'a » : souvent un « l » ou un « m » raté juste au-dessus
            word.append('\'');
            taps.add(lastTap);
            undoTyped = null;
            setComposing();
            showSuggestions();
            return;
        }
        if (Character.isLetterOrDigit(c) || "(«&".indexOf(c) >= 0) spaceAfterSwipe(ic);
        boolean endPunct = ".,;:!?)…".indexOf(c) >= 0;
        boolean hadWord = word.length() > 0;
        if (hadWord) commitWord(endPunct);
        ic.beginBatchEdit();
        if (endPunct && !hadWord && p.swapPunct && lastWasSpace && lastSpaceAfterWord && " ".equals(charBefore())) {
            // « mot ,» → « mot, »
            ic.deleteSurroundingText(1, 0);
            ic.commitText(frenchSpace(c) + s + " ", 1);
        } else {
            ic.commitText(frenchSpace(c) + s, 1);
        }
        ic.endBatchEdit();
        lastWasSpace = false;
        if (page.equals("sym") && c == '\'') { page = "lettres"; refreshLayout(); }
        updateShift();
        showSuggestions();
    }

    /** Le texte finit-il par un signe et l'espace mis avant lui ? */
    private static boolean signeEspace(CharSequence b) {
        int n = b == null ? 0 : b.length();
        return n > 1 && b.charAt(n - 2) == '\u00A0' && "?!:;".indexOf(b.charAt(n - 1)) >= 0;
    }

    private boolean startOfWord() {
        String b = charBefore();
        return b.isEmpty() || Character.isWhitespace(b.charAt(0));
    }

    /** « nom : », « ça va ? » : espace insécable (le signe ne part jamais seul à la ligne). Rien dans 12:30, un lien ou une adresse. */
    private String frenchSpace(char c) {
        InputConnection ic = ic();
        if (!p.espaceDeux || "?!:;".indexOf(c) < 0 || noSuggest || noCorrect || ic == null) return "";
        CharSequence cs = ic.getTextBeforeCursor(200, 0);
        String b = cs == null ? "" : cs.toString();
        if (b.isEmpty()) return "";
        char d = b.charAt(b.length() - 1);
        boolean apres = Character.isLetter(d) || Character.isSurrogate(d) || ")»\"”%€…".indexOf(d) >= 0 || c != ':' && Character.isDigit(d);
        if (!apres) return "";
        int i = b.length();
        while (i > 0 && !Character.isWhitespace(b.charAt(i - 1))) i--;
        String mot = b.substring(i).toLowerCase(Locale.FRENCH);
        if (mot.contains("://") || mot.startsWith("www.") || c == ':' && mot.matches("(.*[^\\p{L}])?(https?|ftp|mailto|tel)")) return "";
        return "\u00A0";
    }

    /** Le texte finit-il par « d' », « qu' », « jusqu' »… ? */
    private boolean elisionAvant(InputConnection ic) {
        CharSequence cs = ic.getTextBeforeCursor(12, 0);
        if (cs == null || cs.length() < 2 || cs.charAt(cs.length() - 1) != '\'' || dico() == null) return false;
        int i = cs.length() - 1;
        while (i > 0 && Character.isLetter(cs.charAt(i - 1))) i--;
        return i < cs.length() - 1 && dico().known(cs.subSequence(i, cs.length()).toString());
    }

    private void space() {
        InputConnection ic = ic();
        if (ic == null) return;
        long now = System.currentTimeMillis();
        if (word.length() > 0) {
            String w = commitWord(true);
            // après une élision (« l' ») pas d'espace, mais après 'mot' entre apostrophes, si
            if (!w.endsWith("'") || dico() == null || !dico().known(w)) ic.commitText(" ", 1);
            lastWasSpace = true;
            lastSpaceAfterWord = true;
            lastSpaceTime = now;
        } else {
            undoTyped = null;
            String before = "";
            CharSequence cs = ic.getTextBeforeCursor(2, 0);
            if (cs != null) before = cs.toString();
            if (!lastWasSpace && elisionAvant(ic)) {
                // espace par habitude après « d' » : le mot suivant doit se coller (un second appui la met quand même)
                lastWasSpace = true;
                lastSpaceAfterWord = false;
                lastSpaceTime = 0;
                return;
            }
            if (p.doubleSpace && lastWasSpace && now - lastSpaceTime < 900 && before.length() == 2
                    && before.charAt(1) == ' ' && Character.isLetterOrDigit(before.charAt(0))) {
                ic.deleteSurroundingText(1, 0);
                ic.commitText(". ", 1);
                lastWasSpace = false;
            } else {
                ic.commitText(" ", 1);
                lastWasSpace = true;
                lastSpaceAfterWord = false;
                lastSpaceTime = now;
            }
        }
        if (page.equals("sym") || page.equals("sym2")) { page = p.t9Mode ? "t9" : "lettres"; refreshLayout(); }
        updateShift();
        showSuggestions();
    }

    private void enter() {
        InputConnection ic = ic();
        if (ic == null) return;
        if (page.equals("t9")) t9Commit(true);
        if (word.length() > 0) commitWord(true);
        undoTyped = null;
        lastWasSpace = false;
        boolean action = enterAction != EditorInfo.IME_ACTION_NONE && enterAction != EditorInfo.IME_ACTION_UNSPECIFIED
                && !(multiLine && enterAction != EditorInfo.IME_ACTION_SEARCH && enterAction != EditorInfo.IME_ACTION_SEND);
        if (action) ic.performEditorAction(enterAction);
        else sendKeyChar('\n');
        updateShift();
        showSuggestions();
    }

    private void backspace() {
        InputConnection ic = ic();
        if (ic == null) return;
        lastWasSpace = false;
        past = null;
        avant = null; // l'utilisateur revient en arrière : on ne retouche plus ce qui est écrit
        prevRaw = null;
        if (undoTyped != null && word.length() == 0) {
            // annuler la correction automatique : on remet ce qui avait été tapé
            CharSequence before = ic.getTextBeforeCursor(undoCorrected.length() + 1, 0);
            String b = before == null ? "" : before.toString();
            String tail = b.endsWith(" ") ? undoCorrected + " " : undoCorrected;
            if (b.endsWith(tail)) {
                ic.deleteSurroundingText(tail.length(), 0);
                ic.commitText(undoTyped, 1);
                if (!noLearn && dico() != null) for (String w : undoCorrected.split(" ")) dico().unused(w);
                if (!noLearn && dico() != null) dico().used(undoTyped, false);
                undoTyped = null;
                updateShift();
                showSuggestions();
                return;
            }
            undoTyped = null;
        }
        if (word.length() > 0) {
            if (wordSwiped && p.swipeDeleteWord) {
                word.setLength(0);
                ic.commitText("", 1);
                resetWord();
            } else {
                int cut = Character.charCount(word.codePointBefore(word.length()));
                word.setLength(word.length() - cut);
                if (!taps.isEmpty()) taps.remove(taps.size() - 1);
                wordSwiped = false;
                if (word.length() == 0) { ic.commitText("", 1); resetWord(); }
                else setComposing();
            }
            if (word.length() == 0) updateShift();
            showSuggestions();
            return;
        }
        if (selStart != selEnd && selStart >= 0) {
            ic.commitText("", 1);
        } else {
            CharSequence b = ic.getTextBeforeCursor(24, 0);
            if (b == null || b.length() == 0) {
                sendDownUpKeyEvents(KeyEvent.KEYCODE_DEL);
            } else {
                ic.deleteSurroundingText(signeEspace(b) ? 2 : Emojis.dernier(b), 0); // le signe part avec son espace
            }
            if (p.recapture && !noSuggest) recapture();
        }
        updateShift();
        showSuggestions();
    }

    /** Reprendre le mot juste avant le curseur pour pouvoir le corriger avec les suggestions. */
    private void recapture() {
        InputConnection ic = ic();
        if (ic == null) return;
        CharSequence after = ic.getTextAfterCursor(1, 0);
        if (after != null && after.length() > 0 && Character.isLetter(after.charAt(0))) return;
        CharSequence bc = ic.getTextBeforeCursor(40, 0);
        if (bc == null || bc.length() == 0) return;
        String b = bc.toString();
        int i = b.length();
        while (i > 0 && (Character.isLetter(b.charAt(i - 1)) || b.charAt(i - 1) == '-')) i--;
        String w = b.substring(i);
        if (w.length() < 1 || w.length() > 30) return;
        if (i > 0 && b.charAt(i - 1) == '\'') {
            // « c'es| » : on reprend le mot entier s'il commence par une élision, sinon on laisse
            int j = i - 1;
            while (j > 0 && Character.isLetter(b.charAt(j - 1))) j--;
            Dico d = dico();
            if (j == i - 1 || d == null || !d.known(b.substring(j, i))) return;
            w = b.substring(j);
            if (w.length() > 30) return;
        }
        // positions : centres des touches
        float[][] cs = view.centers();
        String nm = Dico.norm(w);
        ArrayList<float[]> t = new ArrayList<>();
        boolean ok = nm.length() == w.length();
        for (int k = 0; ok && k < nm.length(); k++) {
            int ci = nm.charAt(k) - 'a';
            if (ci < 0 || ci >= 26 || Float.isNaN(cs[ci][0])) { ok = false; break; }
            t.add(new float[]{cs[ci][0], cs[ci][1]});
        }
        if (selStart < 0) return;
        int end = selStart - 1; // un caractère vient d'être effacé
        // on retrouve la position réelle depuis le texte extrait
        ExtractedText et = ic.getExtractedText(new ExtractedTextRequest(), 0);
        if (et != null) end = et.startOffset + et.selectionStart;
        if (end < w.length()) return;
        ic.setComposingRegion(end - w.length(), end);
        word.setLength(0);
        word.append(w);
        taps.clear();
        if (ok) taps.addAll(t);
        wordSwiped = false;
    }

    /** Le doigt vise souvent un peu à côté, toujours du même côté : le mot gardé dit de combien. */
    private void adapter(String mot) {
        if (lastPts == null || noLearn || view == null) return;
        String k = geste();
        if (swipe.apprendre(mot, lastPts, lastPts.length / 2, view.centers()))
            getSharedPreferences("geste", MODE_PRIVATE).edit().putString(Swipe.MEMOIRE + k, swipe.geste()).apply();
    }

    private List<Dico.Cand> decode(float[] pts, int count, int max) {
        InputConnection ic = ic();
        CharSequence b = ic == null ? null : ic.getTextBeforeCursor(60, 0);
        swipe.ctx = b == null ? 0 : dico().context(b.toString());
        geste();
        float kw = view.uniteX(), kh = view.uniteY();
        float[] u = new float[2 * count];
        for (int i = 0; i < count; i++) { u[2 * i] = pts[2 * i] / kw; u[2 * i + 1] = pts[2 * i + 1] / kh; }
        decodedPts = u;
        swipe.regard = phrases() == null ? null : REGARD.get(); // réglé pour marcher avec le modèle de phrases
        return swipe.decode(dico(), u, count, view.centers(), max);
    }

    @Override
    public String onSwipeLive(float[] pts, int count) {
        if (dico() == null) return null;
        List<Dico.Cand> r = decode(pts, count, 20);
        Langue lm = phrases();
        if (lm != null && r.size() > 1) {
            InputConnection ic = ic();
            CharSequence b = ic == null ? null : ic.getTextBeforeCursor(60, 0);
            for (int i = 0; i < r.size(); i++) { Dico.Cand c = r.get(i); r.set(i, new Dico.Cand(c.w, c.idx, c.cost + swipe.ctxW * dico().bonus(c.idx, swipe.ctx), c.kind)); }
            r = lm.ranger(dico(), r, b == null ? "" : b);
        }
        return r.isEmpty() ? null : applyCase(r.get(0).w, shift > 0, shift == 2);
    }

    /**
     * Le mot glissé, choisi avec toute la phrase. Peut aussi réparer jusqu'à trois mots glissés juste avant.
     * Le meilleur choix passe en tête de res.
     */
    private String enPhrase(InputConnection ic, List<Dico.Cand> res) {
        Dico d = dico();
        CharSequence cs = ic.getTextBeforeCursor(80, 0);
        String txt = cs == null ? "" : cs.toString();
        String[] old = phrase.affiche().clone();
        String queue = Phrase.coller(old, old.length);
        boolean suite = phrase.active() && old.length > 0 && p.autocorrect > 0 && txt.length() >= queue.length()
                && txt.substring(txt.length() - queue.length()).equalsIgnoreCase(queue);
        phrase.langue = phrases();
        if (!suite) { phrase.commencer(txt); old = new String[0]; queue = ""; }
        List<Dico.Cand> l = new ArrayList<>();
        for (Dico.Cand c : res) l.add(new Dico.Cand(c.w, c.idx, c.cost + swipe.ctxW * d.bonus(c.idx, swipe.ctx), c.kind));
        String[] g = phrase.ajouter(d, l);
        if (phrase.langue != null) {
            List<Dico.Cand> r = phrase.langue.ranger(d, l, txt);
            res.clear();
            res.addAll(r);
        }
        if (g.length == 0) return res.get(0).w;
        int deb = old.length + 1 - g.length; // mots devenus trop anciens pour changer
        String vu = txt.substring(txt.length() - queue.length());
        StringBuilder neuf = new StringBuilder();
        boolean change = false;
        for (int i = 0, at = 0; i < old.length; i++) {
            String ecran = vu.substring(at, at + old[i].length()), m = ecran;
            at += old[i].length() + (old[i].endsWith("'") ? 0 : 1);
            if (i >= deb && !g[i - deb].equalsIgnoreCase(old[i])) {
                change = true;
                // majuscule de début de phrase gardée ; celle d'un nom propre part avec lui
                m = applyCase(g[i - deb], firstUp(ecran) && !firstUp(old[i]), ecran.length() > 1 && allUp(ecran));
                if (!noLearn) { d.unused(old[i]); d.usedAuto(g[i - deb]); }
            }
            neuf.append(m);
            if (!m.endsWith("'")) neuf.append(' ');
        }
        if (change) {
            ic.deleteSurroundingText(queue.length(), 0);
            ic.commitText(neuf, 1);
            past = null;
            avant = null;
            undoTyped = null;
        }
        String w = g[g.length - 1];
        for (int i = 1; i < res.size(); i++) if (res.get(i).w.equals(w)) { res.add(0, res.remove(i)); break; }
        while (res.size() > 20) res.remove(res.size() - 1); // le reste ne servait qu'à la phrase
        return w;
    }

    @Override
    public void onSwipe(float[] pts, int count) {
        dictMain();
        Dico d = dico();
        if (d == null) { view.message("Dictionnaire en cours de chargement…", 1500); return; }
        List<Dico.Cand> res = decode(pts, count, phrases() == null ? 20 : 60);
        if (res.isEmpty()) { view.message("Mot non reconnu", 1000); return; }
        InputConnection ic = ic();
        if (ic == null) return;
        ic.beginBatchEdit();
        if (t9.length() > 0) t9Commit(true);
        if (word.length() > 0) commitWord(true);
        if (p.autoSpace) {
            String b = charBefore();
            if (!b.isEmpty() && !Character.isWhitespace(b.charAt(0)) && "'’-(«\"/\n\u202F\u00A0@#".indexOf(b.charAt(0)) < 0) {
                ic.commitText(" ", 1);
                // « fin. » + espace automatique : la majuscule n'était pas encore possible avant l'espace
                if (shift == 0) updateShift();
            }
        }
        boolean firstUp = shift > 0, allUp = shift == 2;
        String w = applyCase(enPhrase(ic, res), firstUp, allUp);
        word.setLength(0);
        word.append(w);
        taps.clear();
        wordSwiped = true;
        lastCands = res;
        swipeCands = res;
        lastPts = decodedPts; // seulement ici : le mot d'avant vient d'être validé avec son propre tracé
        undoTyped = null;
        lastWasSpace = false;
        if (w.endsWith("'")) {
            // élision glissée : validée tout de suite, le mot suivant se colle
            setComposing();
            commitWord(false);
        } else {
            setComposing();
        }
        ic.endBatchEdit();
        if (shift == 1) { shift = 0; view.setShift(0); }
        showSuggestions();
    }

    @Override
    public boolean onLongPress(Disposition.Key k) {
        switch (k.code) {
            case Disposition.SYM:
            case Disposition.ABC:
            case Disposition.MIC:
                openPanel(true);
                return true;
            case ' ': {
                InputMethodManager imm = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
                if (imm != null) imm.showInputMethodPicker();
                return true;
            }
            case Disposition.EMOJI:
                ouvrirGifs();
                return true;
            case Disposition.SHIFT:
                shift = 2;
                view.setShift(2);
                return true;
            case Disposition.ENTER: {
                // appui long : retour à la ligne, même dans un champ « Envoyer »
                if (word.length() > 0) commitWord(true);
                InputConnection ic = ic();
                if (ic != null) ic.commitText("\n", 1);
                return true;
            }
        }
        return false;
    }

    @Override
    public void onCursor(int delta) {
        dictMain();
        InputConnection ic = ic();
        if (ic == null) return;
        if (word.length() > 0) { ic.finishComposingText(); resetWord(); showSuggestions(); }
        int code = delta < 0 ? KeyEvent.KEYCODE_DPAD_LEFT : KeyEvent.KEYCODE_DPAD_RIGHT;
        for (int i = 0; i < Math.abs(delta); i++) sendDownUpKeyEvents(code);
    }

    @Override
    public void onDeleteWords(int n) {
        dictMain();
        InputConnection ic = ic();
        if (ic == null) return;
        if (word.length() > 0) {
            ic.commitText("", 1);
            resetWord();
            n--;
        }
        if (n > 0) {
            CharSequence bc = ic.getTextBeforeCursor(400, 0);
            if (bc != null) {
                String b = bc.toString();
                int i = b.length();
                for (int k = 0; k < n && i > 0; k++) {
                    while (i > 0 && !Character.isLetterOrDigit(b.charAt(i - 1))) i--;
                    while (i > 0 && Character.isLetterOrDigit(b.charAt(i - 1))) i--;
                }
                // garder l'espace avant le mot si c'est le dernier effacé
                ic.deleteSurroundingText(b.length() - i, 0);
            }
        }
        undoTyped = null;
        updateShift();
        showSuggestions();
    }

    @Override
    public void onSuggestion(int i) {
        if (toutEfface != null && word.length() == 0 && t9.length() == 0) { remettre(); return; }
        dictMain();
        if (page.equals("t9") && t9.length() > 0) {
            if (i < t9c.size()) { t9i = i; t9Show(); t9Key(new Disposition.Key(" ", ' ', 1)); }
            return;
        }
        if (i < 0 || i >= shown.size() || word.length() == 0) return;
        String w = shown.get(i);
        InputConnection ic = ic();
        if (ic == null) return;
        String typed = word.toString();
        if (wordSwiped) {
            word.setLength(0);
            word.append(w);
            setComposing();
            if (!noLearn && dico() != null) dico().used(w, true);
            showSuggestions();
            return;
        }
        Dico.Fix f = currentFix();
        if (f != null && f.merge && w.equals(fixText(f, typed))) {
            commitWord(true);
            ic.commitText(" ", 1);
            lastWasSpace = true;
            lastSpaceAfterWord = true;
            lastSpaceTime = System.currentTimeMillis();
            updateShift();
            showSuggestions();
            return;
        }
        prevRaw = null;
        past = null;
        avant = null; // choisi à la main
        ic.setComposingText(w, 1);
        ic.finishComposingText();
        ic.commitText(" ", 1);
        lastWasSpace = true;
        lastSpaceAfterWord = true;
        lastSpaceTime = System.currentTimeMillis();
        if (!noLearn && dico() != null) dico().used(w, w.equals(typed));
        if (wordSwiped) { adapter(w); phrase.imposer(w); }
        lastPts = null;
        resetWord();
        undoTyped = null;
        updateShift();
        showSuggestions();
    }

    /** Le presse-papiers contient-il une image ? Si oui, on s'en occupe (vrai). */
    private boolean collerImage() {
        Images.Copie im = Images.copiee(this);
        if (im != null) envoyerImage(im);
        return im != null;
    }

    private void envoyerImage(Images.Copie im) {
        EditorInfo pour = info;
        String type = Images.accepte(im.type, pour == null ? null : pour.contentMimeTypes);
        if (type == null) { view.message("Cette appli n'accepte pas d'image ici", 2500); return; }
        view.message("Collage de l'image…", 4000);
        new Thread(() -> {
            android.net.Uri u = null;
            String err = null;
            try { u = Images.preparer(this, im, type); } catch (java.io.IOException e) { err = e.getMessage(); }
            android.net.Uri uri = u;
            String erreur = err;
            main.post(() -> {
                if (view == null) return;
                InputConnection ic = ic();
                boolean ok = uri != null && ic != null && info == pour // toujours le même champ
                        && ic.commitContent(new android.view.inputmethod.InputContentInfo(uri, new android.content.ClipDescription("Image", new String[]{type}), null),
                        InputConnection.INPUT_CONTENT_GRANT_READ_URI_PERMISSION, null);
                view.message(ok ? "Image collée" : erreur != null ? "Image non collée : " + erreur : "L'appli a refusé l'image", ok ? 900 : 2500);
            });
        }, "image").start();
    }

    @Override
    public void onTool(int code) {
        switch (code) {
            case ClavierView.PANEL:
                openPanel(true);
                break;
            case ClavierView.FORME: { // normal, mini, volant, puis retour
                String f = p.forme.equals("normal") ? "mini" : p.forme.equals("mini") ? "volant" : "normal";
                Prefs.sp(this).edit().putString(Prefs.cle(ClavierService.this, "forme"), f).apply();
                main.postDelayed(() -> { if (view != null) view.message(f.equals("mini") ? "Clavier mini" : f.equals("volant") ? "Volant : tirez la poignée" : "Clavier normal", 1800); }, 80);
                break;
            }
            case Disposition.ONEHAND:
                if (volant()) { Prefs.sp(this).edit().putString(Prefs.cle(ClavierService.this, "forme"), "normal").putBoolean(Prefs.cle(ClavierService.this, "oneHand"), true).apply(); break; }
                Prefs.sp(this).edit().putBoolean(Prefs.cle(ClavierService.this, "oneHand"), !p.oneHand).apply();
                break;
            case Disposition.T9:
                Prefs.sp(this).edit().putBoolean(Prefs.cle(ClavierService.this, "t9Mode"), !p.t9Mode).apply();
                break;
            case Disposition.MIC:
                if (dictee != null && dictee.running()) onStopDictation(); else startDictation();
                break;
            case ClavierView.PASTE: {
                InputConnection ic = ic();
                if (ic != null) {
                    dictMain();
                    if (word.length() > 0) commitWord(false);
                    t9Commit(true);
                    noterCopie();
                    if (p.presse) ouvrirCopies();
                    else if (!collerImage()) ic.performContextMenuAction(android.R.id.paste);
                }
                break;
            }
            case ClavierView.SWITCH_IME: {
                if (Build.VERSION.SDK_INT >= 28) switchToNextInputMethod(false);
                else {
                    InputMethodManager imm = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
                    if (imm != null) imm.showInputMethodPicker();
                }
                break;
            }
            case ClavierView.SIDE:
                Prefs.sp(this).edit().putBoolean(Prefs.cle(ClavierService.this, "oneHandRight"), !p.oneHandRight).apply();
                break;
            case ClavierView.EXIT_ONEHAND:
                if (page.equals("t9")) onTool(Disposition.T9);
                else Prefs.sp(this).edit().putBoolean(Prefs.cle(ClavierService.this, "oneHand"), false).apply();
                break;
        }
    }

    // ---------------------------------------------------------------- T9

    private void t9Key(Disposition.Key k) {
        InputConnection ic = ic();
        if (ic == null) return;
        int code = k.code;
        // un mot glissé attend encore d'être validé
        if (word.length() > 0) {
            if (code == Disposition.T9_NEXT) {
                if (shown.size() > 1) {
                    int j = 0;
                    for (int i = 0; i < shown.size(); i++) if (shown.get(i).contentEquals(word)) j = i + 1;
                    word.setLength(0);
                    word.append(shown.get(j % shown.size()));
                    List<String> tour = new ArrayList<>(shown);
                    setComposing();
                    shown = tour;
                    view.setSuggestions(tour, j % tour.size());
                }
                return;
            }
            if (code == ' ') { space(); return; }
            if (code == Disposition.DEL) { backspace(); return; }
            if (code >= '2' && code <= '9') {
                spaceAfterSwipe(ic);
                if (word.length() > 0) commitWord(true);
                updateShift();
            } else if (code == Disposition.T9_PUNCT || code == Disposition.SYM) commitWord(true);
        }
        if (code >= '2' && code <= '9') {
            if (noSuggest) { ic.commitText(String.valueOf((char) code), 1); return; }
            if (t9.length() == 0) {
                CharSequence av = ic.getTextBeforeCursor(60, 0);
                t9Avant = av == null ? "" : av.toString();
                t9Ctx = dico() == null ? 0 : dico().context(t9Avant);
            }
            if (t9.length() == 0) t9Taps.clear();
            undoTyped = null;
            t9.append((char) code);
            t9Taps.add(t9Tap);
            t9i = 0;
            t9Show();
            return;
        }
        switch (code) {
            case Disposition.T9_NEXT:
                if (t9.length() > 0 && !t9c.isEmpty()) { t9i = (t9i + 1) % t9c.size(); t9Show(); }
                return;
            case Disposition.T9_PUNCT: {
                long now = System.currentTimeMillis();
                if (t9.length() == 0 && now - lastPunct < 900) {
                    punctIdx = (punctIdx + 1) % PUNCT.length();
                    ic.deleteSurroundingText(signeEspace(ic.getTextBeforeCursor(2, 0)) ? 2 : 1, 0);
                } else {
                    t9Commit(true);
                    punctIdx = 0;
                    if (p.swapPunct && lastWasSpace && lastSpaceAfterWord && " ".equals(charBefore())) ic.deleteSurroundingText(1, 0);
                    lastWasSpace = false;
                }
                ic.commitText(frenchSpace(PUNCT.charAt(punctIdx)) + PUNCT.charAt(punctIdx), 1);
                lastPunct = now;
                updateShift();
                return;
            }
            case ' ':
                if (t9.length() == 0) { space(); return; }
                t9Commit(true); // le mot proposé, en entier
                if (!elisionAvant(ic)) ic.commitText(" ", 1);
                lastWasSpace = true;
                lastSpaceAfterWord = true;
                lastSpaceTime = System.currentTimeMillis();
                updateShift();
                showSuggestions();
                return;
            case Disposition.DEL:
                if (t9.length() > 0) {
                    t9.setLength(t9.length() - 1);
                    if (t9Taps.size() > t9.length()) t9Taps.remove(t9Taps.size() - 1);
                    t9i = 0;
                    if (t9.length() == 0) { ic.commitText("", 1); t9c.clear(); showSuggestions(); updateShift(); }
                    else t9Show();
                } else {
                    backspace();
                }
                return;
            case Disposition.SHIFT:
                shift = shift == 0 ? 1 : (shift == 1 ? 2 : 0);
                view.setShift(shift);
                if (t9.length() > 0) t9Show();
                return;
            case Disposition.ENTER:
                enter();
                return;
            case Disposition.SYM:
                t9Commit(true);
                page = "sym";
                refreshLayout();
                return;
            case Disposition.MIC:
                t9Commit(true);
                startDictation();
                return;
        }
        t9Commit(true);
        if (code > 0) text(k.text != null ? k.text : k.label); // « ? »
    }

    private boolean t9FirstUpper;
    private int t9Ctx;
    private String t9Avant = "";
    private float[] t9Tap;
    private final ArrayList<float[]> t9Taps = new ArrayList<>();
    private List<Dico.Cand> t9Lus = new ArrayList<>(); // mots possibles, sans compter la phrase
    private String t9CodeAvant = "", t9MotAvant = "";   // mot validé juste avant

    private void t9Show() {
        Dico d = dico();
        if (t9.length() == 1) t9FirstUpper = shift > 0;
        t9Lus = d == null || phrases() == null ? new ArrayList<>() : p.autocorrect == 0 ? d.t9c(t9.toString(), 40)
                : Frappe.t9(d, t9.toString(), t9Taps.size() == t9.length() ? t9Taps.toArray(new float[0][]) : null, view.centers(), 60);
        List<String> c = d == null ? new ArrayList<>() : phrases() == null ? d.t9(t9.toString(), 12, t9Ctx) : Dico.noms(phrases().ranger(d, t9Lus, t9Avant), 12);
        if (c.isEmpty()) {
            // pas de mot connu : on garde le dernier et on complète avec la 1re lettre de la touche
            String prev = t9c.isEmpty() ? "" : t9c.get(Math.min(t9i, t9c.size() - 1));
            char last = t9.charAt(t9.length() - 1);
            String letters = "abcdefghijklmnopqrstuvwxyz";
            char first = 'a';
            for (int i = 0; i < 26; i++) if (Dico.T9.charAt(i) == last) { first = letters.charAt(i); break; }
            c = new ArrayList<>();
            c.add((prev.length() >= t9.length() ? prev.substring(0, t9.length() - 1) : prev) + first);
        }
        List<String> cased = new ArrayList<>();
        for (String w : c) cased.add(applyCase(w, t9FirstUpper, shift == 2));
        t9c = cased;
        if (t9i >= t9c.size()) t9i = 0;
        InputConnection ic = ic();
        // complétion : on n'écrit que le début correspondant aux touches (le mot entier est dans la barre)
        String w = t9c.get(t9i);
        boolean corrige = !t9Lus.isEmpty() && !Dico.t9code(Dico.norm(w)).startsWith(t9.toString()); // une touche était fausse : le mot en entier
        if (ic != null) ic.setComposingText(corrige ? w : w.substring(0, Math.min(w.length(), t9.length())), 1);
        if (shift == 1 && t9.length() == 1) { shift = 0; view.setShift(0); }
        showSuggestions();
    }

    /** whole = écrire le mot complet proposé (même s'il est plus long que les touches). */
    private void t9Commit(boolean whole) {
        if (t9.length() == 0) return;
        InputConnection ic = ic();
        String w = t9c.isEmpty() ? "" : t9c.get(Math.min(t9i, t9c.size() - 1));
        if (!whole && w.length() > t9.length()) w = w.substring(0, t9.length());
        undoTyped = null;
        String recolle = null;
        if (ic != null) {
            ic.beginBatchEdit();
            if (whole && phrases() != null && p.autocorrect > 0 && !t9Lus.isEmpty()) {
                ic.setComposingText("", 1);
                CharSequence cs = ic.getTextBeforeCursor(80, 0);
                String b = cs == null ? "" : cs.toString();
                int n = b.length() - 1 - t9MotAvant.length();
                if (t9i == 0 && !t9MotAvant.isEmpty() && n >= 0 && b.startsWith(t9MotAvant, n) && " .".indexOf(b.charAt(b.length() - 1)) >= 0)
                    recolle = Frappe.t9Recolle(dico(), phrases(), b.substring(0, n), t9CodeAvant, t9MotAvant, b.charAt(b.length() - 1), t9.toString(), w);
                if (recolle != null) { // « bon jour » : l'espace ou le point n'était pas voulu
                    ic.deleteSurroundingText(b.length() - n, 0);
                    if (!noLearn) dico().unused(t9MotAvant);
                    undoTyped = b.substring(n) + w;
                    w = undoCorrected = applyCase(recolle, firstUp(t9MotAvant), false);
                    phrase.vider();
                } else {
                    // le nouveau mot éclaire aussi ceux d'avant
                    swipe.ctx = 0;
                    String g = enPhrase(ic, new ArrayList<>(t9Lus));
                    if (t9i == 0) w = applyCase(g, t9FirstUpper, w.length() > 1 && allUp(w)); else phrase.imposer(w);
                }
            } else phrase.vider();
            ic.setComposingText(w, 1);
            ic.finishComposingText();
            ic.endBatchEdit();
        }
        t9CodeAvant = !whole ? "" : recolle != null ? t9CodeAvant + t9 : t9.toString();
        t9MotAvant = whole && t9i == 0 ? w : "";
        if (!noLearn && dico() != null && w.length() > 0) dico().used(w, false);
        t9Taps.clear();
        t9.setLength(0);
        t9c = new ArrayList<>();
        t9i = 0;
        updateShift();
        showSuggestions();
    }

    // ---------------------------------------------------------------- dictée

    private void startDictation() {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            view.message("Autorisez le micro (réglages du clavier)", 2500);
            openSettings("micro", true);
            return;
        }
        if (!Dictee.available(this)) {
            if (!switchToVoiceIme()) view.message("Aucune reconnaissance vocale sur ce téléphone", 2500);
            return;
        }
        if (word.length() > 0) commitWord(true);
        if (t9.length() > 0) t9Commit(true);
        if (dictee == null) dictee = new Dictee(this, this);
        dictVider();
        view.setDictation(true, "");
        micro(true);
        sens = sensEcran();
        tourneA = -10_000;
        dictAppli = info == null ? null : info.packageName;
        dictee.start(p.dictLang, p.dictContinuous, p.dictOffline, p.dictEngine);
    }

    private boolean switchToVoiceIme() {
        InputMethodManager imm = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
        if (imm == null || Build.VERSION.SDK_INT < 28) return false;
        for (InputMethodInfo im : imm.getEnabledInputMethodList()) {
            for (InputMethodSubtype st : imm.getEnabledInputMethodSubtypeList(im, true)) {
                if ("voice".equals(st.getMode())) {
                    switchInputMethod(im.getId(), st);
                    return true;
                }
            }
        }
        return false;
    }

    // ---- écran tourné : l'appli se recharge et le clavier se ferme un instant. Le micro reste ouvert,
    // ce qui est dit attend, et la dictée reprend dès que le clavier revient.

    private int sens = -1;             // sens de l'écran la dernière fois
    private long tourneA = -10_000;
    private boolean suspendu;
    private String dictAppli;
    private final Runnable abandon = this::stopDictation;

    private int sensEcran() {
        android.view.Display d = getSystemService(android.hardware.display.DisplayManager.class).getDisplay(android.view.Display.DEFAULT_DISPLAY);
        return d == null ? 0 : d.getRotation();
    }

    /** L'écran vient-il de tourner ? */
    private boolean tourne() {
        long t = android.os.SystemClock.uptimeMillis();
        int s = sensEcran();
        if (s != sens) { sens = s; tourneA = t; }
        return t - tourneA < 3000;
    }

    private void suspendre() {
        if (!suspendu) { dictFiger(); suspendu = true; }
        main.removeCallbacks(abandon);
        main.postDelayed(abandon, 2500); // le clavier n'est pas revenu : on ferme le micro
    }

    private void reprendre() {
        main.removeCallbacks(abandon);
        suspendu = false;
        if (noSuggest || info == null || !java.util.Objects.equals(info.packageName, dictAppli)) { stopDictation(); return; } // autre appli ou mot de passe
        view.setDictation(micro, "");
        dictPoser(false);
    }

    @Override
    public void onConfigurationChanged(android.content.res.Configuration c) {
        if (micro) {
            if (tourne()) suspendre();
            else dictFiger();
        }
        p = Prefs.load(this); // l'autre sens a ses propres réglages
        if (pageAvantGifs != null && (pageAvantGifs.equals("t9") || pageAvantGifs.equals("lettres"))) pageAvantGifs = p.t9Mode ? "t9" : "lettres";
        else if (page.equals("t9") || page.equals("lettres")) {
            t9Commit(false);
            page = p.t9Mode ? "t9" : "lettres";
        }
        super.onConfigurationChanged(c); // recrée le clavier, puis onStartInputView
    }

    private void stopDictation() {
        main.removeCallbacks(abandon);
        suspendu = false;
        if (dictee != null) dictee.stop();
        micro(false);
        dictVider();
        InputConnection ic = ic();
        if (ic != null) ic.finishComposingText();
        if (view != null) view.setDictation(false, "");
    }

    @Override
    public void onStopDictation() {
        if (dictee != null && dictee.terminer()) { micro(false); return; } // les derniers mots arrivent, puis onStopped
        if (dictee != null) dictee.stop();
        dictFinir();
    }

    /** Fin voulue : tout ce qui a été compris est écrit, un mot en cours de frappe reste en cours. */
    private void dictFinir() {
        micro(false);
        if (view != null) dictPoser(true);
        dictFiger();
        dictVider();
        if (view != null) view.setDictation(false, "");
    }

    /** Espace et majuscule à mettre devant le texte dicté. */
    private String dictLead(String text) {
        String b = charBefore();
        String lead = (!b.isEmpty() && !Character.isWhitespace(b.charAt(0)) && "'’-(«\"/".indexOf(b.charAt(0)) < 0) ? " " : "";
        return lead;
    }

    /** Comme capsHere, mais l'espace après le point n'est pas encore là : la dictée l'ajoute. */
    private boolean dictMaj() {
        String b = charBefore();
        return capsHere() || p.autoCap && !noAutoCap && !b.isEmpty() && ".?!…".contains(b);
    }

    private boolean capsHere() {
        InputConnection ic = ic();
        return p.autoCap && !noAutoCap && info != null && ic != null && ic.getCursorCapsMode(info.inputType) != 0;
    }

    // Le clavier reste utilisable pendant la dictée. Dès qu'on touche une touche, le texte provisoire est figé
    // et la parole attend la fin de la frappe ; elle s'écrit ensuite là où est le curseur.

    private final java.util.ArrayDeque<String> dictFinals = new java.util.ArrayDeque<>();
    private String dictAttente;                      // dernier texte provisoire, pas encore écrit
    private String dictEcrit = "", dictFige = "";    // paroles du moteur : affichées, et déjà définitives
    private String dictVient = "";                   // fin du texte que la dictée vient d'écrire
    private long dictTouche = -10_000;
    private final Runnable dictSuite = () -> dictPoser(false);

    @Override
    public void onPartial(String text) {
        view.setDictation(true, text);
        dictAttente = text;
        dictPoser(false);
    }

    @Override
    public void onFinal(String text) {
        boolean suite = dictee != null && dictee.running();
        if (!suite) micro(false);
        view.setDictation(suite, "");
        dictFinals.add(text);
        dictAttente = null;
        dictPoser(false);
    }

    @Override
    public void onCalcul() { view.setDictation(true, "Je transcris…"); }

    private void dictVider() {
        main.removeCallbacks(dictSuite);
        dictFinals.clear();
        dictAttente = null;
        dictEcrit = dictFige = dictVient = "";
        dictOpen = false;
        dictTouche = -10_000;
    }

    /** L'utilisateur touche au texte pendant la dictée. */
    private void dictMain() {
        if (toutEfface != null) oubli.run(); // on écrit autre chose : plus rien à annuler
        dictTouche = android.os.SystemClock.uptimeMillis();
        dictVient = "";
        dictFiger();
    }

    private void dictFiger() {
        if (!dictOpen) return;
        dictOpen = false;
        dictFige = dictEcrit;
        InputConnection ic = ic();
        if (ic != null) ic.finishComposingText();
    }

    /** Une lettre tapée juste après un mot dicté commence un nouveau mot. */
    private void dictAvantLettre() {
        String fin = dictVient;
        dictMain();
        InputConnection ic = ic();
        if (ic == null || fin.isEmpty() || !p.autoSpace || noSuggest || word.length() > 0 || t9.length() > 0) return;
        char c = fin.charAt(fin.length() - 1);
        CharSequence b = ic.getTextBeforeCursor(fin.length(), 0);
        if (b == null || !fin.contentEquals(b) || !Character.isLetterOrDigit(c) && ".,;:!?…".indexOf(c) < 0) return;
        ic.commitText(" ", 1);
        if (!manualShift) updateShift();
    }

    /** Écrit ce que la dictée a en réserve, sauf si une frappe est en cours. */
    private void dictPoser(boolean force) {
        main.removeCallbacks(dictSuite);
        if (suspendu || dictFinals.isEmpty() && dictAttente == null) return;
        InputConnection ic = ic();
        if (ic == null) { dictVider(); return; }
        if (!force) {
            boolean lettres = t9.length() > 0 || word.length() > 0 && !wordSwiped;
            long r = dictTouche + (lettres ? 2000 : 900) - android.os.SystemClock.uptimeMillis();
            if (view.touchee()) r = Math.max(r, 200);
            if (r > 0) { main.postDelayed(dictSuite, r); return; }
        }
        while (!dictFinals.isEmpty()) dictFin(ic, dictFinals.poll());
        String t = dictAttente;
        dictAttente = null;
        if (t != null) dictProvisoire(ic, t);
    }

    /** Ce qui n'est pas encore écrit dans ces paroles. */
    private String dictReste(InputConnection ic, String brut) {
        if (dictFige.isEmpty()) return brut;
        String[] a = Reprise.mots(dictFige), b = Reprise.mots(brut);
        int j = Reprise.coupe(a, b);
        if (!dictOpen && j > 0 && a.length > 0 && Reprise.debut(a[a.length - 1], b[j - 1])) {
            // le dernier mot figé n'était pas fini : on le complète sur place
            String w = Reprise.nu(a[a.length - 1]), n = Reprise.nu(b[j - 1]);
            dictMot();
            CharSequence cs = ic.getTextBeforeCursor(120, 0);
            String t = cs == null ? "" : cs.toString();
            int i = t.toLowerCase(Locale.FRENCH).lastIndexOf(w.toLowerCase(Locale.FRENCH)), e = i + w.length();
            if (i >= 0 && (i == 0 || !Character.isLetter(t.charAt(i - 1))) && (e == t.length() || !Character.isLetter(t.charAt(e)))) {
                ic.beginBatchEdit();
                ic.deleteSurroundingText(t.length() - e, 0);
                ic.commitText(n.substring(w.length()) + t.substring(e), 1);
                ic.endBatchEdit();
            }
            dictFige = Reprise.joindre(b, 0, j);
        }
        return Reprise.joindre(b, j, b.length);
    }

    /** Valide le mot tapé ou glissé avant d'écrire la suite de la dictée. */
    private void dictMot() {
        if (word.length() > 0) commitWord(true);
        if (t9.length() > 0) t9Commit(true);
        undoTyped = null;
        past = null;
        avant = null;
        prevRaw = null;
        lastWasSpace = false;
        showSuggestions();
    }

    private void dictProvisoire(InputConnection ic, String brut) {
        String reste = dictReste(ic, brut);
        if (Reprise.nu(reste).isEmpty()) {
            if (dictOpen) ic.setComposingText("", 1);
            dictOpen = false;
            return;
        }
        if (!dictOpen) { // mesuré avant que le texte provisoire ne soit affiché
            dictMot();
            dictOpen = true;
            dictPrefix = dictLead(reste);
            dictCaps = dictMaj();
        }
        String t = commands(reste);
        dictEcrit = brut;
        dictVient = dictPrefix + (dictCaps ? cap(t) : t);
        ic.setComposingText(dictVient, 1);
    }

    /** Au milieu d'une phrase, après une pause : pas de majuscule, sauf nom propre. */
    private String enSuite(String t) {
        int e = 0;
        while (e < t.length() && Character.isLetter(t.charAt(e))) e++;
        if (e == 0 || dico() == null) return t;
        String bas = t.substring(0, e).toLowerCase(Locale.FRENCH);
        boolean elision = e == 1 && t.length() > 1 && t.charAt(1) == '\'';
        return elision || dico().commun(bas) ? bas + t.substring(e) : t;
    }

    private void dictFin(InputConnection ic, String brut) {
        boolean suite = !dictFige.isEmpty();
        String reste = dictReste(ic, brut);
        dictFige = dictEcrit = "";
        String t = suite && Reprise.nu(reste).isEmpty() ? "" : commands(reste).trim();
        if (dictOpen) ic.setComposingText("", 1);
        else if (!t.isEmpty()) dictMot();
        dictOpen = false;
        if (t.isEmpty()) return;
        String lead = dictLead(t);
        if (t.startsWith(",") || t.startsWith(".") || t.startsWith("\n")) lead = "";
        else if ("?!:;".indexOf(t.charAt(0)) >= 0) lead = frenchSpace(t.charAt(0));
        if (dictMaj()) t = cap(t);
        else if (Dictee.locale(this, p.dictLang, p.dictEngine)) t = enSuite(t);
        CharSequence ap = ic.getTextAfterCursor(1, 0);
        if (ap != null && ap.length() > 0 && Character.isLetterOrDigit(ap.charAt(0)) && !t.endsWith("\n")) t += " "; // au milieu d'une phrase
        ic.commitText(lead + t, 1);
        dictVient = lead + t;
        if (!noLearn && dico() != null) {
            for (String w : t.split("[\\s,.;:!?]+")) if (dico().known(w.toLowerCase(Locale.FRENCH))) dico().used(w, false);
        }
    }

    private static String cap(String t) {
        if (t.isEmpty()) return t;
        return t.substring(0, 1).toUpperCase(Locale.FRENCH) + t.substring(1);
    }

    /** Commandes vocales de ponctuation. */
    private String commands(String t) {
        if (!p.dictCommands) return t;
        String s = " " + t + " ";
        String[][] r = {
                {" point à la ligne ", ".\n"}, {" point d'interrogation ", "? "}, {" point d'exclamation ", "! "}, {" points de suspension ", "… "},
                {" point virgule ", "; "}, {" point-virgule ", "; "}, {" deux points ", ": "}, {" deux-points ", ": "},
                {" virgule ", ", "}, {" nouveau paragraphe ", "\n\n"}, {" à la ligne ", "\n"}, {" nouvelle ligne ", "\n"},
                {" ouvrez les guillemets ", " « "}, {" fermez les guillemets ", " » "},
                {" ouvrir la parenthèse ", " ("}, {" fermer la parenthèse ", ") "},
                {" point final ", ". "},
                {" question mark ", "? "}, {" comma ", ", "}, {" period ", ". "}, {" new line ", "\n"},
        };
        for (String[] x : r) {
            s = s.replaceAll("(?iu)" + java.util.regex.Pattern.quote(x[0]), java.util.regex.Matcher.quoteReplacement(x[1]));
        }
        // « point » seul en fin de phrase dictée
        if (s.toLowerCase(Locale.FRENCH).endsWith(" point ")) s = s.substring(0, s.length() - 7) + ". ";
        s = s.replaceAll(" +([,.?!…;:])", "$1").replaceAll("\n +", "\n");
        if (p.espaceDeux && !p.dictLang.startsWith("en"))
            s = s.replaceAll("(?<=[\\p{L})»\"”%€…]):(?=\\s|$)", "\u00A0:").replaceAll("(?<=[\\p{L}\\p{N})»\"”%€…])([?!;])(?=\\s|$|[?!])", "\u00A0$1");
        // majuscule après un point dicté
        StringBuilder b = new StringBuilder(s);
        for (int i = 0; i + 2 < b.length(); i++) {
            char c = b.charAt(i);
            if ((c == '.' || c == '?' || c == '!' || c == '\n') && (b.charAt(i + 1) == ' ' || c == '\n')) {
                int j = c == '\n' ? i + 1 : i + 2;
                if (j < b.length()) b.setCharAt(j, Character.toUpperCase(b.charAt(j)));
            }
        }
        return b.toString().replaceAll("^ +", "").replaceAll(" +$", "");
    }

    @Override
    public void onLevel(float rms) { if (view != null) view.setRms(rms); }

    @Override
    public void onStopped(String error) {
        if (suspendu) { main.postDelayed(() -> onStopped(error), 200); return; } // les derniers mots attendent le clavier
        main.post(() -> {
            dictFinir();
            if (view != null) {
                if (error != null) view.message(error, 3000);
            }
        });
    }
}

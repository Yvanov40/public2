package app.clavier;

import android.Manifest;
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
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.ExtractedText;
import android.view.inputmethod.ExtractedTextRequest;
import android.view.inputmethod.InputConnection;
import android.view.inputmethod.InputMethodInfo;
import android.view.inputmethod.InputMethodManager;
import android.view.inputmethod.InputMethodSubtype;

import java.io.File;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicReference;

/** Le clavier : logique de saisie (mots en cours, corrections, swipe, T9, dictée). */
public final class ClavierService extends InputMethodService implements ClavierView.Listener, Dictee.Callback,
        SharedPreferences.OnSharedPreferenceChangeListener {

    // Dictionnaire partagé (chargé une fois, en arrière-plan)
    private static final AtomicReference<Dico> DICO = new AtomicReference<>();
    private static volatile String dicoKey = "";
    private static final Object LOCK = new Object();

    private final Handler main = new Handler(Looper.getMainLooper());
    private ClavierView view;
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

    // état
    private int shift;                // 0 non, 1 une lettre, 2 verrouillé
    private long lastShiftTap;
    private String page = "lettres";  // lettres, sym, sym2, num, t9
    private int selStart = -1, selEnd = -1;
    private String undoTyped, undoCorrected; // annuler la dernière correction par ⌫
    private boolean lastWasSpace, lastSpaceAfterWord;
    private long lastSpaceTime;
    private String dictPrefix = "";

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
    }

    @Override
    public void onDestroy() {
        Prefs.sp(this).unregisterOnSharedPreferenceChangeListener(this);
        stopDictation();
        saveUser();
        super.onDestroy();
    }

    @Override
    public void onSharedPreferenceChanged(SharedPreferences s, String key) {
        p = Prefs.load(this);
        applySwipePrefs();
        if ("english".equals(key)) loadDico();
        if ("reset".equals(key) && dico() != null) {
            dico().clearLearning();
            saveUser();
        }
        if (view != null) main.post(this::refreshLayout);
    }

    private void applySwipePrefs() {
        swipe.freqW = p.swipeFreq / 100.0;
        swipe.shapeW = p.swipeShape / 10.0;
        swipe.tolerance = p.swipeTol / 100.0;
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
                    d.loadUser(user);
                    DICO.set(d);
                } catch (Exception e) {
                    e.printStackTrace();
                }
            }
        }, "dico").start();
    }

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
        refreshLayout();
        return view;
    }

    @Override
    public boolean onEvaluateFullscreenMode() { return false; }

    @Override
    public void onStartInputView(EditorInfo ei, boolean restarting) {
        super.onStartInputView(ei, restarting);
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
        lastWasSpace = false;
        shift = 0;
        refreshLayout();
        updateShift();
        showSuggestions();
    }

    @Override
    public void onFinishInputView(boolean finishing) {
        super.onFinishInputView(finishing);
        stopDictation();
        saveUser();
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
        boolean composing = word.length() > 0 || t9.length() > 0;
        if (composing && (ns != ne || (ce >= 0 && ns != ce) || cs < 0)) {
            // le curseur a bougé ailleurs : on abandonne le mot en cours
            resetWord();
            t9.setLength(0);
            InputConnection ic = getCurrentInputConnection();
            if (ic != null) ic.finishComposingText();
            showSuggestions();
        }
        if (!composing && (ns != os)) {
            undoTyped = null;
        }
        if (word.length() == 0 && t9.length() == 0) updateShift();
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
            default: d = Disposition.lettres(p.layout, p.numberRow, p.digitHints);
        }
        view.configure(p, d);
        view.setShift(shift);
        view.setEnterLabel(enterLabel());
        view.setSpaceLabel(p.english ? "FR · EN" : "Français");
    }

    private String enterLabel() {
        if (multiLine && enterAction != EditorInfo.IME_ACTION_SEARCH && enterAction != EditorInfo.IME_ACTION_SEND) return "⏎";
        switch (enterAction) {
            case EditorInfo.IME_ACTION_GO: return "Aller";
            case EditorInfo.IME_ACTION_SEARCH: return "🔍";
            case EditorInfo.IME_ACTION_SEND: return "➤";
            case EditorInfo.IME_ACTION_NEXT: return "➔";
            case EditorInfo.IME_ACTION_DONE: return "✓";
            default: return "⏎";
        }
    }

    // ---------------------------------------------------------------- outils

    private InputConnection ic() { return getCurrentInputConnection(); }

    private void resetWord() {
        word.setLength(0);
        taps.clear();
        wordSwiped = false;
        lastCands = null;
    }

    private String charBefore() {
        InputConnection ic = ic();
        if (ic == null) return "";
        CharSequence s = ic.getTextBeforeCursor(1, 0);
        return s == null ? "" : s.toString();
    }

    private void updateShift() {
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

    private void showSuggestions() {
        if (view == null) return;
        if (page.equals("t9")) {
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
        boolean firstUp = Character.isUpperCase(typed.charAt(0));
        boolean allUp = typed.length() > 1 && typed.equals(typed.toUpperCase(Locale.FRENCH)) && !typed.equals(typed.toLowerCase(Locale.FRENCH));
        if (wordSwiped) {
            // après un swipe : le mot choisi au milieu, les autres autour
            List<String> s = new ArrayList<>();
            if (lastCands != null) for (Dico.Cand c : lastCands) {
                String w = applyCase(c.w, firstUp, allUp);
                if (!s.contains(w)) s.add(w);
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
        float[][] tp = taps.size() == typed.length() ? taps.toArray(new float[0][]) : null;
        // les taps ne correspondent qu'aux lettres (œ etc. décalent) : sinon pas de correction de proximité
        if (tp != null && Dico.norm(typed).length() != tp.length) tp = null;
        List<Dico.Cand> cands = d.suggest(typed, tp, view.centers(), 1.0, 8);
        lastCands = cands;
        String auto = noCorrect ? null : d.autocorrect(typed, cands, p.autocorrect);
        List<String> out = new ArrayList<>();
        String low = typed.toLowerCase(Locale.FRENCH);
        // gauche : ce qui est tapé ; milieu : la correction ou le meilleur ; droite : le suivant
        String mid = auto != null ? auto : (cands.isEmpty() ? null : cands.get(0).w);
        out.add(typed);
        if (mid != null && !mid.equals(low)) out.add(applyCase(mid, firstUp, allUp));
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
        String typed = word.toString();
        String out = typed;
        if (correct && !wordSwiped && !noCorrect && dico() != null) {
            List<Dico.Cand> cands = lastCands;
            if (cands == null) {
                float[][] tp = taps.size() == typed.length() ? taps.toArray(new float[0][]) : null;
                cands = dico().suggest(typed, tp, view.centers(), 1.0, 8);
            }
            String a = dico().autocorrect(typed, cands, p.autocorrect);
            if (a != null) {
                boolean firstUp = Character.isUpperCase(typed.charAt(0));
                boolean allUp = typed.length() > 1 && typed.equals(typed.toUpperCase(Locale.FRENCH)) && !typed.equals(typed.toLowerCase(Locale.FRENCH));
                out = applyCase(a, firstUp, allUp);
            }
        }
        if (ic != null) {
            ic.setComposingText(out, 1);
            ic.finishComposingText();
        }
        if (!out.equals(typed)) { undoTyped = typed; undoCorrected = out; } else undoTyped = null;
        if (!noLearn && dico() != null) dico().used(out, false);
        resetWord();
        return out;
    }

    // ---------------------------------------------------------------- touches

    @Override
    public void onKey(Disposition.Key k, float x, float y) {
        if (dictee != null && dictee.running()) stopDictation();
        if (page.equals("t9")) { t9Key(k); return; }
        int code = k.code;
        switch (code) {
            case Disposition.SHIFT: {
                long now = System.currentTimeMillis();
                if (shift == 0) shift = 1;
                else if (shift == 1 && now - lastShiftTap < 350) shift = 2;
                else shift = 0;
                lastShiftTap = now;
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

    private void letter(String c, float x, float y) {
        InputConnection ic = ic();
        if (ic == null) return;
        undoTyped = null;
        lastWasSpace = false;
        if (noSuggest) {
            ic.commitText(c, 1);
        } else {
            word.append(c);
            taps.add(toUnits(x, y));
            setComposing();
        }
        if (shift == 1) { shift = 0; view.setShift(0); }
        showSuggestions();
    }

    @Override
    public void onText(String s) {
        if (page.equals("t9")) {
            t9Commit(false);
            ic().commitText(s, 1);
            return;
        }
        if (s.length() == 1 && Character.isLetter(s.charAt(0))) {
            String c = shift > 0 ? s.toUpperCase(Locale.FRENCH) : s;
            // lettre accentuée : fait partie du mot, sans position précise
            InputConnection ic = ic();
            if (ic == null) return;
            undoTyped = null;
            if (noSuggest) ic.commitText(c, 1);
            else {
                word.append(c);
                taps.clear(); // les positions ne collent plus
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
            word.append(s);
            taps.clear();
            setComposing();
            showSuggestions();
            return;
        }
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

    private String frenchSpace(char c) {
        if (!p.frenchSpace || "?!:;".indexOf(c) < 0) return "";
        String b = charBefore();
        if (b.isEmpty() || b.equals(" ") || b.equals("\u202F") || b.equals("\u00A0")) return "";
        return "\u202F";
    }

    private void space() {
        InputConnection ic = ic();
        if (ic == null) return;
        long now = System.currentTimeMillis();
        if (word.length() > 0) {
            String w = commitWord(true);
            if (!w.endsWith("'")) ic.commitText(" ", 1);
            lastWasSpace = true;
            lastSpaceAfterWord = true;
            lastSpaceTime = now;
        } else {
            undoTyped = null;
            String before = "";
            CharSequence cs = ic.getTextBeforeCursor(2, 0);
            if (cs != null) before = cs.toString();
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
        if (page.equals("t9")) t9Commit(false);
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
        if (undoTyped != null && word.length() == 0) {
            // annuler la correction automatique : on remet ce qui avait été tapé
            CharSequence before = ic.getTextBeforeCursor(undoCorrected.length() + 1, 0);
            String b = before == null ? "" : before.toString();
            String tail = b.endsWith(" ") ? undoCorrected + " " : undoCorrected;
            if (b.endsWith(tail)) {
                ic.deleteSurroundingText(tail.length(), 0);
                ic.commitText(undoTyped, 1);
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
            CharSequence b = ic.getTextBeforeCursor(2, 0);
            if (b == null || b.length() == 0) {
                sendDownUpKeyEvents(KeyEvent.KEYCODE_DEL);
            } else {
                int n = b.length() == 2 && Character.isSurrogatePair(b.charAt(0), b.charAt(1)) ? 2 : 1;
                ic.deleteSurroundingText(n, 0);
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
        if (i > 0 && b.charAt(i - 1) == '\'') return; // après une élision, on laisse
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

    @Override
    public void onSwipe(float[] pts, int count) {
        if (dictee != null && dictee.running()) stopDictation();
        Dico d = dico();
        if (d == null) { view.message("Dictionnaire en cours de chargement…", 1500); return; }
        float kw = view.keyW(), kh = view.keyH();
        float[] u = new float[2 * count];
        for (int i = 0; i < count; i++) { u[2 * i] = pts[2 * i] / kw; u[2 * i + 1] = pts[2 * i + 1] / kh; }
        List<Dico.Cand> res = swipe.decode(d, u, count, view.centers(), 6);
        if (res.isEmpty()) { view.message("Mot non reconnu", 1000); return; }
        InputConnection ic = ic();
        if (ic == null) return;
        ic.beginBatchEdit();
        if (word.length() > 0) commitWord(true);
        if (p.autoSpace) {
            String b = charBefore();
            if (!b.isEmpty() && !Character.isWhitespace(b.charAt(0)) && "'’-(«\"/\n\u202F\u00A0@#".indexOf(b.charAt(0)) < 0) {
                ic.commitText(" ", 1);
            }
        }
        boolean firstUp = shift > 0, allUp = shift == 2;
        String w = applyCase(res.get(0).w, firstUp, allUp);
        word.setLength(0);
        word.append(w);
        taps.clear();
        wordSwiped = true;
        lastCands = res;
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
            case ' ': {
                InputMethodManager imm = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
                if (imm != null) imm.showInputMethodPicker();
                return true;
            }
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
        InputConnection ic = ic();
        if (ic == null) return;
        if (word.length() > 0) { ic.finishComposingText(); resetWord(); showSuggestions(); }
        int code = delta < 0 ? KeyEvent.KEYCODE_DPAD_LEFT : KeyEvent.KEYCODE_DPAD_RIGHT;
        for (int i = 0; i < Math.abs(delta); i++) sendDownUpKeyEvents(code);
    }

    @Override
    public void onDeleteWords(int n) {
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
        if (page.equals("t9")) {
            if (i < t9c.size()) { t9i = i; t9Show(); t9Commit(true); }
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
        ic.setComposingText(w, 1);
        ic.finishComposingText();
        ic.commitText(" ", 1);
        lastWasSpace = true;
        lastSpaceAfterWord = true;
        lastSpaceTime = System.currentTimeMillis();
        if (!noLearn && dico() != null) dico().used(w, w.equals(typed));
        resetWord();
        undoTyped = null;
        updateShift();
        showSuggestions();
    }

    @Override
    public void onTool(int code) {
        switch (code) {
            case Disposition.SETTINGS: {
                Intent i = new Intent(this, Reglages.class);
                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                startActivity(i);
                break;
            }
            case Disposition.ONEHAND:
                Prefs.sp(this).edit().putBoolean("oneHand", !p.oneHand).apply();
                break;
            case Disposition.T9: {
                boolean on = !page.equals("t9");
                if (!on) t9Commit(false);
                Prefs.sp(this).edit().putBoolean("t9Mode", on).apply();
                if (!page.equals("num")) page = on ? "t9" : "lettres";
                refreshLayout();
                break;
            }
            case ClavierView.PASTE: {
                InputConnection ic = ic();
                if (ic != null) {
                    if (word.length() > 0) commitWord(false);
                    ic.performContextMenuAction(android.R.id.paste);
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
            case -100:
                Prefs.sp(this).edit().putBoolean("oneHandRight", !p.oneHandRight).apply();
                break;
            case -101:
                if (page.equals("t9")) onTool(Disposition.T9);
                else Prefs.sp(this).edit().putBoolean("oneHand", false).apply();
                break;
        }
    }

    // ---------------------------------------------------------------- T9

    private void t9Key(Disposition.Key k) {
        InputConnection ic = ic();
        if (ic == null) return;
        int code = k.code;
        if (code >= '2' && code <= '9') {
            if (noSuggest) { ic.commitText(String.valueOf((char) code), 1); return; }
            t9.append((char) code);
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
                    ic.deleteSurroundingText(1, 0);
                } else {
                    t9Commit(false);
                    punctIdx = 0;
                }
                ic.commitText(String.valueOf(PUNCT.charAt(punctIdx)), 1);
                lastPunct = now;
                updateShift();
                return;
            }
            case ' ':
                if (t9.length() > 0) t9Commit(false);
                ic.commitText(" ", 1);
                updateShift();
                showSuggestions();
                return;
            case Disposition.DEL:
                if (t9.length() > 0) {
                    t9.setLength(t9.length() - 1);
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
                t9Commit(false);
                page = "sym";
                refreshLayout();
                return;
            case Disposition.MIC:
                t9Commit(false);
                startDictation();
        }
    }

    private boolean t9FirstUpper;

    private void t9Show() {
        Dico d = dico();
        if (t9.length() == 1) t9FirstUpper = shift > 0;
        List<String> c = d == null ? new ArrayList<>() : d.t9(t9.toString(), 12);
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
        if (ic != null) ic.setComposingText(w.substring(0, Math.min(w.length(), t9.length())), 1);
        if (shift == 1 && t9.length() == 1) { shift = 0; view.setShift(0); }
        showSuggestions();
    }

    /** whole = écrire le mot complet proposé (même s'il est plus long que les touches). */
    private void t9Commit(boolean whole) {
        if (t9.length() == 0) return;
        InputConnection ic = ic();
        String w = t9c.isEmpty() ? "" : t9c.get(Math.min(t9i, t9c.size() - 1));
        if (!whole && w.length() > t9.length()) w = w.substring(0, t9.length());
        if (ic != null) {
            ic.setComposingText(w, 1);
            ic.finishComposingText();
            if (whole) { ic.commitText(" ", 1); }
        }
        if (!noLearn && dico() != null && w.length() > 0) dico().used(w, false);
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
            Intent i = new Intent(this, Reglages.class);
            i.putExtra("micro", true);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(i);
            return;
        }
        if (!Dictee.available(this)) {
            if (!switchToVoiceIme()) view.message("Aucune reconnaissance vocale sur ce téléphone", 2500);
            return;
        }
        if (word.length() > 0) commitWord(true);
        if (t9.length() > 0) t9Commit(false);
        if (dictee == null) dictee = new Dictee(this, this);
        dictPrefix = "";
        view.setDictation(true, "");
        dictee.start(p.dictLang, p.dictContinuous, p.dictOffline);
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

    private void stopDictation() {
        if (dictee != null) dictee.stop();
        InputConnection ic = ic();
        if (ic != null) ic.finishComposingText();
        if (view != null) view.setDictation(false, "");
    }

    @Override
    public void onStopDictation() { stopDictation(); }

    /** Espace et majuscule à mettre devant le texte dicté. */
    private String dictLead(String text) {
        String b = charBefore();
        String lead = (!b.isEmpty() && !Character.isWhitespace(b.charAt(0)) && "'’-(«\"/".indexOf(b.charAt(0)) < 0) ? " " : "";
        return lead;
    }

    private boolean capsHere() {
        InputConnection ic = ic();
        return p.autoCap && !noAutoCap && info != null && ic != null && ic.getCursorCapsMode(info.inputType) != 0;
    }

    @Override
    public void onPartial(String text) {
        InputConnection ic = ic();
        if (ic == null) return;
        view.setDictation(true, text);
        if (text.isEmpty()) { ic.setComposingText("", 1); return; }
        String t = commands(text);
        String lead = dictLead(t);
        if (capsHere() || lead.isEmpty() && charBefore().isEmpty()) t = cap(t);
        ic.setComposingText(lead + t, 1);
    }

    @Override
    public void onFinal(String text) {
        InputConnection ic = ic();
        if (ic == null) return;
        String t = commands(text).trim();
        if (t.isEmpty()) { ic.setComposingText("", 1); return; }
        ic.setComposingText("", 1);
        String lead = dictLead(t);
        if (t.startsWith(",") || t.startsWith(".") || t.startsWith("?") || t.startsWith("!") || t.startsWith("\n")) lead = "";
        if (capsHere()) t = cap(t);
        ic.commitText(lead + t, 1);
        if (!noLearn && dico() != null) {
            for (String w : t.split("[\\s,.;:!?]+")) if (dico().known(w.toLowerCase(Locale.FRENCH))) dico().used(w, false);
        }
        view.setDictation(dictee != null && dictee.running(), "");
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
        main.post(() -> {
            InputConnection ic = ic();
            if (ic != null) ic.finishComposingText();
            if (view != null) {
                view.setDictation(false, "");
                if (error != null) view.message(error, 3000);
            }
        });
    }
}

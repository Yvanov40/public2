package fr.minilauncher;

import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.os.SystemClock;
import android.text.Editable;
import android.text.InputType;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;

import java.util.ArrayList;
import java.util.List;

/**
 * Clavier du launcher : une vue posée sous les panneaux qui ont un champ de saisie (recherche, nom
 * d'un dossier…). Même verre, mêmes ondes, même traînée que le reste. Il n'existe que dans le
 * launcher : rien à autoriser dans Android, rien n'est enregistré. Dans la recherche, il montre la
 * suite : la touche qui mène à la première appli brille, celles qui ne mènent à rien s'estompent.
 */
@SuppressLint("ViewConstructor")
final class Keys extends View {

    static final int CHAR = 0, SHIFT = 1, BACK = 2, PAGE = 3, SPACE = 4, ENTER = 5, SYSTEM = 6;

    private static final String[] LETTERS = {"azertyuiop", "qsdfghjklm", "wxcvbn'"};
    private static final String[] SIGNS = {"1234567890", "@#€&_-+()/", "*\":;!?="};
    /** Appui long : les variantes, la plus courante d'abord. */
    private static final String[] MORE = {"aàâæ1", "z2", "eéèêë3", "r4", "t5", "yÿ6", "uùûü7", "iîï8", "oôöœ9",
            "p0", "cç", "nñ", "'’\"-", ".,!?:;", "€$£", "-–—", "(<[{", ")>]}"};

    /** Une touche. */
    static final class Key {
        final int type;
        final String text;
        final RectF r = new RectF();
        final String up; // en majuscule
        long downAt, upAt;

        Key(int type, String text) {
            this.type = type;
            this.text = text;
            up = type == CHAR ? Keys.up(text) : text;
        }
    }

    interface Host {
        /** Touche « valider ». */
        void onEnter();

        /** Passer au clavier du téléphone. */
        void onSystem();

        /** La hauteur du clavier a changé : le panneau se replace. */
        void onResize();
    }

    private final Store store;
    private final EditText field;
    private final Host host;
    private final float dp, corner;
    private float rowH, bl, br, bt, bb; // hauteur d'une rangée ; cadre du clavier dans la vue
    private float cell, gap, letter;
    private final int accent;
    private final boolean live, rounded;
    private final List<Key> keys = new ArrayList<>();
    private boolean signs, shift, lock;
    private long shiftAt;

    private int pointer = -1;
    private Key held;
    private float x, y, downX;
    private boolean moved, sliding;   // moved : curseur déplacé sur la barre d'espace
    private String more;              // variantes affichées (appui long)
    private int morePick;
    private final RectF moreBox = new RectF();

    private String likely;            // lettres qui mènent à un résultat ; null = toutes
    private char lead;                // la suite de la première appli ; 0 = aucune
    private long leadAt, guideAt;
    private int leadColor;

    // Jeu de lumière : couleur des touches, combo, étincelles, lettres qui s'envolent.
    static final String[] LIGHTS = {"Couleur de l'appli", "Arc-en-ciel", "Sous les doigts"};
    private final int lights;
    private final boolean show;      // effets de frappe
    private int combo;               // touches enchaînées sans pause
    private long comboAt, missAt, leaveAt;
    private boolean gone;            // fermeture en cours : les touches ne répondent plus
    private float leaveX, leaveY;
    private static final int SPARKS = 72, GHOSTS = 6;
    private final float[][] spark = new float[SPARKS][4]; // x, y, vx, vy (dp/s)
    private final long[] sparkAt = new long[SPARKS];
    private final int[] sparkCol = new int[SPARKS];
    private int sparkHead, ghostHead;
    private final String[] ghost = new String[GHOSTS];
    private final float[][] ghostPos = new float[GHOSTS][4]; // départ, arrivée
    private final long[] ghostAt = new long[GHOSTS];
    private final int[] ghostCol = new int[GHOSTS];
    private final java.util.Random dice = new java.util.Random();
    private final float[] hsv = new float[3];
    private final int[] here = new int[2], there = new int[2];
    private boolean wiped;           // glissé à gauche sur « effacer » : tout est parti

    private final long bornAt = SystemClock.uptimeMillis();
    private final long[] waveAt = new long[5];
    private final float[] waveX = new float[5], waveY = new float[5];
    private int waveHead;

    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG), line = new Paint(Paint.ANTI_ALIAS_FLAG),
            text = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path shape = new Path(), drop = new Path();
    private final RectF r = new RectF();
    private final Glass glass;
    private final Fx.Trail trail = new Fx.Trail();
    private final Paint glint = new Paint();
    private static final Typeface PLAIN = Typeface.create("sans-serif", Typeface.NORMAL),
            MEDIUM = Typeface.create("sans-serif-medium", Typeface.NORMAL),
            BLACK = Typeface.create("sans-serif-black", Typeface.ITALIC);
    private final float speed;       // vitesse des animations, 0 = aucune
    private float heatNow;           // ardeur et couleur, calculées une fois par image
    private int toneNow;

    /** Téléphone qui ne suit pas : effets allégés, jusqu'au prochain démarrage du launcher. */
    private static boolean lite;
    private long drawnAt;            // image précédente, si elle demandait la suivante aussitôt
    private float pace = 12f;        // durée moyenne d'une image, en ms
    private int paced;

    /**
     * Ce qui sort du clavier (goutte, accents, lettres en vol, étincelles) : une vue à part, qui ne
     * se redessine que quand il s'y passe quelque chose. Le reste de l'écran n'a pas à suivre.
     */
    final View over;

    /** rounded : coins arrondis en haut (panneau détaché du clavier). */
    Keys(Context c, EditText field, int tint, boolean rounded, Host host) {
        super(c);
        this.field = field;
        this.host = host;
        this.rounded = rounded;
        store = Store.get(c);
        dp = getResources().getDisplayMetrics().density;
        accent = store.accent();
        leadColor = accent;
        reload(0);
        corner = store.panelRadius() * dp;
        live = PanelFx.enabled(store);
        lights = Math.max(0, Math.min(2, store.num("keysLight", 0)));
        show = store.flag("keysFx", true) && live;
        setElevation(13 * dp); // au-dessus de la carte du milieu : les lettres volent devant elle
        setOutlineProvider(null);
        glass = new Glass(dp);
        glass.reset(tint);
        speed = store.speedFactor();
        swipeOn = store.flag("keysSwipe", true);
        toneNow = glass.color();
        over = new View(c) {
            @Override
            protected void onDraw(Canvas canvas) {
                canvas.translate(0, Keys.this.getTop() + Keys.this.getTranslationY());
                if (drawOver(canvas)) postInvalidateOnAnimation();
            }
        };
        over.setElevation(14 * dp);
        over.setOutlineProvider(null);
        over.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        line.setStyle(Paint.Style.STROKE);
        text.setTextAlign(Paint.Align.CENTER);
        autoShift();
        build();
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
    }

    static boolean enabled(Context c) {
        android.view.accessibility.AccessibilityManager am =
                c.getSystemService(android.view.accessibility.AccessibilityManager.class);
        // Lecteur d'écran actif : le clavier du téléphone sait parler, pas celui-ci.
        android.util.DisplayMetrics m = c.getResources().getDisplayMetrics();
        // Écran trop bas (paysage, demi-écran) : le panneau n'aurait plus de place.
        return m.heightPixels > 540 * m.density && Store.get(c).flag("keysOn", true) && (am == null || !am.isTouchExplorationEnabled());
    }

    // ------------------------------------------------------------ taille et place

    static final int ROW_MIN = 36, ROW_MAX = 70, WIDE_MIN = 600, LIFT_MAX = 120;

    /** Largeur en millièmes de l'écran. */
    static int wide(Store st) {
        return Math.max(WIDE_MIN, Math.min(1000, st.num("keysWide", 920)));
    }

    /** Détaché des bords : coins ronds et un peu d'air autour. */
    private static boolean floats(Store st) {
        return wide(st) < 1000 || st.num("keysLift", 0) > 0;
    }

    /** En dp : rangée, air au-dessus, air en dessous. */
    private static int[] sizes(Context c) {
        Store st = Store.get(c);
        android.util.DisplayMetrics m = c.getResources().getDisplayMetrics();
        int row = Math.max(ROW_MIN, Math.min(ROW_MAX, st.num("keysHeight", 52))), air = floats(st) ? 6 : 0;
        // Surélevé, il laisse toujours près de la moitié de l'écran au panneau.
        int room = (int) (m.heightPixels / m.density * 0.55f) - 4 * row - 16 - 2 * air;
        return new int[]{row, air, air + Math.max(0, Math.min(room, Math.min(LIFT_MAX, st.num("keysLift", 0))))};
    }

    static int height(Context c) {
        int[] s = sizes(c);
        return (int) ((4 * s[0] + 16 + s[1] + s[2]) * c.getResources().getDisplayMetrics().density);
    }

    /** Taille d'origine. */
    static void resetSize(Store st) {
        st.setNum("keysWide", 920);
        st.setNum("keysSide", 500);
        st.setNum("keysHeight", 52);
        st.setNum("keysLift", 0);
        st.setNum("keysGap", 5);
        st.setNum("keysText", 21);
    }

    /** Relit la taille choisie et recalcule le cadre pour une vue de largeur w. */
    private void reload(int w) {
        int[] s = sizes(getContext());
        rowH = s[0] * dp;
        gap = store.num("keysGap", 5);
        letter = store.num("keysText", 21);
        float body = w * wide(store) / 1000f;
        bl = (w - body) * Math.max(0, Math.min(1000, store.num("keysSide", 500))) / 1000f;
        br = bl + body;
        bt = s[1] * dp;
        bb = bt + strip() + 4 * rowH + 16 * dp;
        cell = (body - 10 * dp) / 10f;
    }

    /** Hauteur voulue maintenant : la taille choisie, plus la rangée des mots proposés. */
    int tall() {
        return height(getContext()) + (int) strip();
    }

    private float strip() {
        return alts != null && alts.size() > 1 ? 42 * dp : 0f;
    }

    private boolean edit;          // réglage au doigt : les bords s'étirent, le milieu déplace
    private int grip;              // bords tenus
    private static final int LEFT = 1, RIGHT = 2, TOP = 4, MOVE = 8;
    private float gripX, gripY, startL, startR, startRow, startLift;
    private boolean centered;
    private final RectF okBox = new RectF(), resetBox = new RectF();

    private final Runnable startEdit = this::edit;

    void edit() {
        letGo(false);
        propose(null);
        edit = true;
        grip = 0;
        Haptics.play(this, HapticFeedbackConstants.LONG_PRESS);
        wake();
    }

    private void resized() {
        layout(getWidth());
        host.onResize();
        requestLayout();
        wake();
    }

    private boolean editTouch(MotionEvent e) {
        float px = e.getX(), py = e.getY();
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                grip = 0;
                if (okBox.contains(px, py)) {
                    edit = false;
                    Haptics.play(this, HapticFeedbackConstants.CLOCK_TICK);
                    wave(px, py);
                    wake();
                    return true;
                }
                if (resetBox.contains(px, py)) {
                    resetSize(store);
                    Haptics.play(this, HapticFeedbackConstants.CLOCK_TICK);
                    resized();
                    return true;
                }
                if (px < bl + 34 * dp) grip |= LEFT;
                else if (px > br - 34 * dp) grip |= RIGHT;
                if (py < bt + 34 * dp) grip |= TOP;
                if (grip == 0) grip = MOVE;
                gripX = e.getRawX(); // repère de l'écran : la vue change de hauteur sous le doigt
                gripY = e.getRawY();
                startL = bl;
                startR = br;
                startRow = rowH / dp;
                startLift = sizes(getContext())[2] - sizes(getContext())[1];
                wake();
                return true;
            case MotionEvent.ACTION_MOVE: {
                if (grip == 0) return true;
                float dx = e.getRawX() - gripX, dy = e.getRawY() - gripY, w = getWidth(), min = w * WIDE_MIN / 1000f;
                float l = startL, r = startR;
                if ((grip & LEFT) != 0) l = Math.max(0, Math.min(startR - min, startL + dx));
                if ((grip & RIGHT) != 0) r = Math.min(w, Math.max(startL + min, startR + dx));
                if (grip == MOVE) {
                    float body = r - l;
                    l = Math.max(0, Math.min(w - body, l + dx));
                    boolean mid = body < w - 1 && Math.abs(l + body / 2f - w / 2f) < 7 * dp; // il s'aimante au milieu
                    if (mid) l = (w - body) / 2f;
                    if (mid && !centered) Haptics.play(this, HapticFeedbackConstants.CLOCK_TICK);
                    centered = mid;
                    r = l + body;
                    store.setNum("keysLift", Math.round(Math.max(0, Math.min(LIFT_MAX, startLift - dy / dp))));
                }
                if ((grip & TOP) != 0) {
                    int row = Math.round(Math.max(ROW_MIN, Math.min(ROW_MAX, startRow - dy / 4f / dp)));
                    if (row != store.num("keysHeight", 52)) Haptics.play(this, HapticFeedbackConstants.CLOCK_TICK);
                    store.setNum("keysHeight", row);
                }
                if (grip != TOP) {
                    float body = r - l;
                    if (body > w - 5 * dp) body = w;
                    store.setNum("keysWide", Math.round(body / w * 1000));
                    if (w - body > 1) store.setNum("keysSide", Math.round(Math.min(1f, l / (w - body)) * 1000));
                }
                resized();
                return true;
            }
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                grip = 0;
                wake();
                return true;
            default:
                return true;
        }
    }

    /** Les poignées et les deux boutons, par-dessus les touches estompées. */
    private void drawEdit(Canvas c) {
        float cr = Math.max(corner, 14 * dp), mx = (bl + br) / 2f, my = (bt + bb) / 2f;
        r.set(bl + dp, bt + dp, br - dp, bb - dp);
        fill.setColor(Tools.withAlpha(Sheet.CARD | 0xFF000000, 205));
        c.drawRoundRect(r, cr, cr, fill);
        line.setStrokeWidth(6 * dp);
        line.setColor(Tools.withAlpha(accent, 60));
        c.drawRoundRect(r, cr, cr, line);
        line.setStrokeWidth(2 * dp);
        line.setColor(accent);
        c.drawRoundRect(r, cr, cr, line);
        float[][] hs = {{bl + 9 * dp, my, 0, LEFT}, {br - 9 * dp, my, 0, RIGHT}, {mx, bt + 9 * dp, 1, TOP}};
        for (float[] h : hs) {
            boolean on = (grip & (int) h[3]) != 0;
            float a = (on ? 28 : 21) * dp, b = (on ? 4 : 3) * dp;
            if (h[2] == 0) r.set(h[0] - b, h[1] - a, h[0] + b, h[1] + a);
            else r.set(h[0] - a, h[1] - b, h[0] + a, h[1] + b);
            fill.setColor(on ? 0xFFFFFFFF : accent);
            c.drawRoundRect(r, b, b, fill);
        }
        text.setTypeface(MEDIUM);
        text.setColor(Sheet.TEXT);
        text.setTextSize(20 * dp);
        float h = bb - bt;
        c.drawText(Math.round(wide(store) / 10f) + " %  ×  " + Math.round(rowH / dp) + " dp", mx, bt + h * 0.33f, text);
        text.setColor(Sheet.MUTED);
        text.setTextSize(Math.min(13 * dp, (br - bl) / 24f));
        c.drawText("Étire les bords, glisse au milieu pour déplacer", mx, bt + h * 0.33f + 22 * dp, text);
        float bw = Math.min(118 * dp, (br - bl - 90 * dp) / 2f), by = bt + h * 0.72f;
        resetBox.set(mx - bw - 6 * dp, by - 21 * dp, mx - 6 * dp, by + 21 * dp);
        okBox.set(mx + 6 * dp, by - 21 * dp, mx + bw + 6 * dp, by + 21 * dp);
        fill.setColor(Sheet.FIELD | 0xFF000000);
        c.drawRoundRect(resetBox, 21 * dp, 21 * dp, fill);
        fill.setColor(accent);
        c.drawRoundRect(okBox, 21 * dp, 21 * dp, fill);
        text.setTextSize(Math.min(15 * dp, bw / 6.2f));
        text.setColor(Sheet.TEXT);
        c.drawText("D'origine", resetBox.centerX(), by + 5 * dp, text);
        text.setColor(onColor(accent));
        c.drawText("Terminé", okBox.centerX(), by + 5 * dp, text);
    }

    @Override
    protected void onMeasure(int w, int h) {
        setMeasuredDimension(MeasureSpec.getSize(w), tall());
    }

    // ------------------------------------------------------------ touches

    private void build() {
        keys.clear();
        String[] rows = signs ? SIGNS : LETTERS;
        for (int i = 0; i < 3; i++) {
            if (i == 2 && !signs) keys.add(new Key(SHIFT, "⇧"));
            for (char ch : rows[i].toCharArray()) keys.add(new Key(CHAR, String.valueOf(ch)));
            if (i == 2) keys.add(new Key(BACK, "⌫"));
        }
        keys.add(new Key(PAGE, signs ? "abc" : "123"));
        keys.add(new Key(SYSTEM, "⌨"));
        keys.add(new Key(CHAR, ","));
        keys.add(new Key(SPACE, " "));
        keys.add(new Key(CHAR, "."));
        keys.add(new Key(ENTER, "↵"));
        layout(getWidth());
    }

    @Override
    protected void onSizeChanged(int w, int h, int ow, int oh) {
        layout(w);
    }

    private void layout(int w) {
        if (w == 0) return;
        reload(w);
        float side = bl + 5 * dp, top = bt + strip() + 8 * dp;
        int i = 0;
        for (int row = 0; row < 2; row++) {
            for (int k = 0; k < 10; k++) place(keys.get(i++), side + k * cell, cell, top + row * rowH);
        }
        float px = side;
        if (!signs) { // maj, 7 lettres, effacer
            place(keys.get(i++), px, 1.5f * cell, top + 2 * rowH);
            px += 1.5f * cell;
        }
        float wide = signs ? 8.5f * cell / 7f : cell;
        for (int k = 0; k < 7; k++, px += wide) place(keys.get(i++), px, wide, top + 2 * rowH);
        place(keys.get(i++), px, 1.5f * cell, top + 2 * rowH);
        px = side;
        for (float n : new float[]{1.4f, 1.1f, 1f, 4f, 1f, 1.5f}) {
            place(keys.get(i++), px, n * cell, top + 3 * rowH);
            px += n * cell;
        }
        if (!signs) for (Key k : keys) { // le tracé d'un mot se mesure en largeurs de touche
            int c = k.type == CHAR ? k.text.charAt(0) - 'a' : -1;
            if (c < 0 || c > 25) continue;
            keyX[c] = (k.r.centerX() - bl) / cell;
            keyY[c] = (k.r.centerY() - top) / cell;
        }
    }

    // ------------------------------------------------------------ écriture en glissant

    private final float[] keyX = new float[26], keyY = new float[26];
    private final Swipe brain = new Swipe(keyX, keyY);
    private final boolean swipeOn;
    private boolean query;           // recherche : un mot tracé remplace le précédent
    private boolean swiping;
    private float shiftY;
    private static final int TRACK = 1200;
    private final float[] trackX = new float[TRACK], trackY = new float[TRACK];
    private int track;               // points du tracé en cours ; 0 = le doigt n'est pas parti d'une lettre
    private Key crossed;
    private long swipeEnd, guessAt, swipedAt, altsAt;
    private String guess;            // mot pressenti, affiché au-dessus du doigt
    private int guessTurn;
    private List<String> alts;       // mots proposés, celui du champ compris
    private int chosen, wordAt, wordEnd;
    private static final java.util.concurrent.ExecutorService READER =
            java.util.concurrent.Executors.newSingleThreadExecutor(r -> {
                Thread t = new Thread(r, "glisse");
                t.setDaemon(true);
                return t;
            });

    /** Vocabulaire du panneau, lu hors du fil d'affichage. search : ces mots passent avant tout. */
    void words(java.util.function.Supplier<List<String>> names, boolean search) {
        query = search;
        if (!swipeOn) return;
        READER.execute(() -> {
            brain.own(names.get());
            Swipe.load();
        });
    }

    /** Un mot vient d'être tracé : laisser le temps de le corriger avant d'ouvrir quoi que ce soit. */
    boolean justSwiped() {
        return swipedAt > 0 && SystemClock.uptimeMillis() - swipedAt < 400;
    }

    private void trackPoint(float px, float py) {
        if (track == 0 || track >= TRACK) return;
        if (Math.hypot(px - trackX[track - 1], py - trackY[track - 1]) < 1.5f * dp) return;
        trackX[track] = px;
        trackY[track++] = py;
    }

    /** Le tracé en largeurs de touche, prêt à être lu ailleurs. */
    private float[][] traced() {
        float[][] t = {new float[track], new float[track]};
        float top = bt + strip() + 8 * dp;
        for (int i = 0; i < track; i++) {
            t[0][i] = (trackX[i] - bl) / cell;
            t[1][i] = (trackY[i] - top) / cell;
        }
        return t;
    }

    /** Le doigt a bougé ; true s'il écrit en glissant. */
    private boolean swipeMove(MotionEvent e, int p) {
        if (track == 0 || more != null) return false;
        for (int h = 0; h < e.getHistorySize(); h++) trackPoint(e.getHistoricalX(p, h), e.getHistoricalY(p, h));
        trackPoint(x, y);
        long now = SystemClock.uptimeMillis();
        if (!swiping) {
            if (held == null || held.type != CHAR || Math.hypot(x - trackX[0], y - trackY[0]) < 1.1f * cell) return false;
            swiping = true;
            removeCallbacks(open);
            held.upAt = now;
            crossed = held;
            held = null;
            guess = null;
            guessAt = now;
            guessTurn++;
        }
        Key k = at(x, y);
        if (k != null && k != crossed && k.type == CHAR) { // les touches traversées s'allument
            k.upAt = now;
            crossed = k;
        }
        if (now - guessAt > 110) {
            guessAt = now;
            float[][] t = traced();
            int turn = guessTurn;
            boolean q = query;
            READER.execute(() -> {
                if (turn != guessTurn) return;
                List<Swipe.Guess> g = brain.read(t[0], t[1], t[0].length, 1, q);
                String w = g.isEmpty() ? null : g.get(0).text;
                post(() -> {
                    if (turn != guessTurn || !swiping) return;
                    guess = w;
                    over.invalidate();
                });
            });
        }
        wake();
        return true;
    }

    /** Doigt levé : le mot le plus ressemblant entre dans le champ. */
    private void swipeDone(boolean commit) {
        swiping = false;
        guess = null;
        guessTurn++;
        swipeEnd = SystemClock.uptimeMillis();
        wake();
        if (!commit) return;
        float[][] t = traced();
        List<Swipe.Guess> g = brain.read(t[0], t[1], t[0].length, 4, query);
        if (g.isEmpty()) {
            propose(null);
            miss();
            return;
        }
        List<String> words = new ArrayList<>();
        for (Swipe.Guess w : g) words.add(cased(w));
        Editable text = field.getText();
        String word = words.get(0);
        swipedAt = swipeEnd;
        if (crossed != null) strikeAt = crossed;
        if (show && strikeAt != null) fly(word, strikeAt);
        if (query) {
            String was = text.toString().trim(), whole = was + " " + word;
            if (was.isEmpty() || !brain.follows(whole)) whole = word; // « Google » puis « Maps » se suivent ; sinon, on recommence
            wordAt = whole.length() - word.length();
            wordEnd = whole.length();
            text.replace(0, text.length(), whole);
        } else {
            int a = Math.max(0, Math.min(field.getSelectionStart(), field.getSelectionEnd()));
            int b = Math.max(a, Math.max(field.getSelectionStart(), field.getSelectionEnd()));
            boolean space = a > 0 && "'’(-\"".indexOf(text.charAt(a - 1)) < 0 && !Character.isWhitespace(text.charAt(a - 1));
            wordAt = a + (space ? 1 : 0);
            wordEnd = wordAt + word.length();
            text.replace(a, b, (space ? " " : "") + word);
        }
        field.setSelection(Math.min(text.length(), wordEnd));
        shift = false;
        chosen = 0;
        propose(words);
        Haptics.play(this, HapticFeedbackConstants.KEYBOARD_TAP);
    }

    private String cased(Swipe.Guess w) {
        if (lock) return up(w.text);
        if (shift) return up(w.text.substring(0, 1)) + w.text.substring(1);
        return query ? w.text.toLowerCase(java.util.Locale.FRENCH) : w.text;
    }

    /** Montre (ou range) la rangée des mots proposés. */
    private void propose(List<String> words) {
        float was = strip();
        alts = words;
        altsAt = SystemClock.uptimeMillis();
        if (was != strip()) resized();
        else invalidate();
    }

    /** Le mot tracé est-il toujours là, curseur juste derrière ? */
    private boolean wordStands() {
        return alts != null && wordEnd <= field.length() && field.getSelectionEnd() == wordEnd && field.getSelectionStart() == wordEnd
                && field.getText().toString().substring(wordAt, wordEnd).equals(alts.get(chosen));
    }

    private void pickWord(int i) {
        if (i == chosen || !wordStands()) return;
        chosen = i;
        swipedAt = SystemClock.uptimeMillis();
        int end = wordEnd;
        wordEnd = wordAt + alts.get(i).length();
        field.getText().replace(wordAt, end, alts.get(i));
        field.setSelection(wordEnd);
        altsAt = 0;
        Haptics.play(this, HapticFeedbackConstants.CLOCK_TICK);
        wave(bl + (br - bl) * (i + 0.5f) / alts.size(), bt + strip() / 2f);
        wake();
    }

    private void drawWords(Canvas c, long now) {
        if (strip() == 0f) return;
        float w = (br - bl - 12 * dp) / alts.size(), my = bt + strip() / 2f + 3 * dp;
        for (int i = 0; i < alts.size(); i++) {
            float in = speed == 0f || altsAt == 0 ? 1f : Fx.easeOut((now - altsAt - 45f * i) / (260f * speed));
            float mx = bl + 6 * dp + w * (i + 0.5f), y0 = my + (1f - in) * 16 * dp;
            boolean on = i == chosen;
            r.set(mx - w / 2f + 3 * dp, y0 - 15 * dp, mx + w / 2f - 3 * dp, y0 + 15 * dp);
            fill.setColor(on ? Tools.withAlpha(toneNow, (int) (235 * in)) : Tools.withAlpha(Sheet.FIELD | 0xFF000000, (int) (170 * in)));
            c.drawRoundRect(r, 15 * dp, 15 * dp, fill);
            text.setTypeface(MEDIUM);
            text.setTextSize(15 * dp);
            float tw = text.measureText(alts.get(i)), room = w - 16 * dp;
            if (tw > room) text.setTextSize(15 * dp * Math.max(0.55f, room / tw));
            text.setColor(Tools.withAlpha(on ? onColor(toneNow) : Sheet.TEXT, (int) (255 * in)));
            c.drawText(alts.get(i), mx, y0 + text.getTextSize() * 0.35f, text);
        }
    }

    /** Le tracé : une comète qui suit le doigt et s'éteint quand il se lève. */
    private boolean drawTrack(Canvas c, long now) {
        float fade = swiping ? 1f : speed == 0f ? 0f : 1f - (now - swipeEnd) / 280f;
        if (track < 2 || !swiping && (swipeEnd == 0 || fade <= 0f)) return false;
        int from = Math.max(1, track - (lite ? 45 : 90));
        line.setStrokeCap(Paint.Cap.ROUND);
        for (int pass = lite ? 1 : 0; pass < 2; pass++) {
            for (int i = from; i < track; i++) {
                float k = (i - from + 1f) / (track - from);
                line.setStrokeWidth((pass == 0 ? 15 : 5) * dp * (0.25f + 0.75f * k));
                line.setColor(Tools.withAlpha(pass == 0 ? toneNow : Tools.blend(toneNow, 0xFFFFFFFF, 0.65f * k),
                        (int) ((pass == 0 ? 40 : 230) * k * fade)));
                c.drawLine(trackX[i - 1], trackY[i - 1], trackX[i], trackY[i], line);
            }
        }
        return true;
    }

    /** Le mot pressenti, dans une pastille au-dessus du doigt. */
    private void drawGuess(Canvas c) {
        if (!swiping || guess == null) return;
        text.setTypeface(MEDIUM);
        text.setTextSize(19 * dp);
        float half = text.measureText(guess) / 2f + 16 * dp;
        float mx = Math.max(half + 4 * dp, Math.min(getWidth() - half - 4 * dp, x)), my = y - 62 * dp;
        r.set(mx - half, my - 19 * dp, mx + half, my + 19 * dp);
        fill.setColor(0xF01B1D26);
        c.drawRoundRect(r, 19 * dp, 19 * dp, fill);
        line.setStrokeWidth(1.4f * dp);
        line.setColor(toneNow);
        c.drawRoundRect(r, 19 * dp, 19 * dp, line);
        text.setColor(0xFFF2F3F7);
        c.drawText(guess, mx, my + 6.8f * dp, text);
    }

    private void place(Key k, float l, float w, float t) {
        k.r.set(l, t, l + w, t + rowH);
    }

    /** La touche sous le doigt : celle dont la case contient le point, sans zone morte aux bords. */
    private Key at(float px, float py) {
        // À côté du clavier réduit : rien (mais un doigt qui déborde un peu compte encore).
        if (px < bl - 14 * dp || px > br + 14 * dp || py > bb + 14 * dp) return null;
        px = Math.max(bl + 6 * dp, Math.min(br - 6 * dp, px));
        py = Math.max(bt + strip() + 9 * dp, Math.min(bb - 9 * dp, py));
        for (Key k : keys) if (k.r.contains(px, py)) return k;
        return null;
    }

    private String shown(Key k) {
        return shift || lock ? k.up : k.text;
    }

    private static String up(String s) {
        return s.toUpperCase(java.util.Locale.FRENCH);
    }

    // ------------------------------------------------------------ saisie

    private void type(String s) {
        propose(null);
        Editable t = field.getText();
        int a = field.getSelectionStart(), b = field.getSelectionEnd();
        if (a < 0 || b < 0) a = b = t.length();
        t.replace(Math.min(a, b), Math.max(a, b), s);
        long now = SystemClock.uptimeMillis();
        combo = now - comboAt < 650 ? combo + 1 : 1;
        comboAt = now;
        if (show && strikeAt != null && !s.trim().isEmpty()) fly(s, strikeAt);
        boolean was = shift;
        shift = false;
        if (was || t.length() == 0) autoShift();
    }

    /** La lettre s'envole de sa touche jusqu'au champ ; des étincelles jaillissent de la touche. */
    private void fly(String s, Key k) {
        float kx = k.r.centerX(), ky = k.r.top + 6 * dp;
        heatNow = heat();
        toneNow = glass.color();
        int col = tone(k, SystemClock.uptimeMillis());
        burst(kx, ky, 4 + (int) (8 * heat()), 210, col);
        caret();
        ghost[ghostHead] = s;
        float[] g = ghostPos[ghostHead];
        g[0] = kx;
        g[1] = k.r.top - 24 * dp;
        g[2] = there[0];
        g[3] = there[1];
        ghostCol[ghostHead] = col;
        ghostAt[ghostHead] = SystemClock.uptimeMillis();
        ghostHead = (ghostHead + 1) % GHOSTS;
    }

    /** Place du curseur du champ, dans le repère du clavier (dans {@code there}). */
    private void caret() {
        field.getLocationInWindow(there);
        getLocationInWindow(here);
        android.text.Layout l = field.getLayout();
        float cx = field.getPaddingLeft();
        if (l != null) {
            int at = Math.max(0, Math.min(l.getText().length(), field.getSelectionEnd()));
            cx += l.getPrimaryHorizontal(at) - field.getScrollX();
        }
        there[0] += (int) Math.min(field.getWidth(), cx) - here[0];
        there[1] += field.getHeight() / 2 - here[1];
    }

    private void burst(float bx, float by, int n, float push, int col) {
        if (lite) n = (n + 1) / 2;
        over.invalidate();
        for (int i = 0; i < n; i++) {
            double a = -Math.PI / 2 + (dice.nextFloat() - 0.5f) * 2.4;
            float v = push * (0.45f + 0.75f * dice.nextFloat());
            float[] p = spark[sparkHead];
            p[0] = bx;
            p[1] = by;
            p[2] = (float) Math.cos(a) * v;
            p[3] = (float) Math.sin(a) * v;
            sparkAt[sparkHead] = SystemClock.uptimeMillis();
            sparkCol[sparkHead] = col;
            sparkHead = (sparkHead + 1) % SPARKS;
        }
    }

    /** Ardeur du combo, 0 à 1 : monte en enchaînant les touches, retombe dès qu'on s'arrête. */
    private float heat() {
        if (!show || combo < 4) return 0f;
        float rest = 1f - (SystemClock.uptimeMillis() - comboAt - 650) / 700f;
        return Math.min(1f, (combo - 3) / 9f) * Math.max(0f, Math.min(1f, rest));
    }

    /** Rien trouvé : le clavier secoue la tête en rougissant, avec le message. */
    void miss() {
        if (!show || speed == 0f) return;
        missAt = SystemClock.uptimeMillis();
        combo = 0;
        Haptics.play(this, HapticFeedbackConstants.LONG_PRESS);
        invalidate();
    }

    /** Fermeture : les touches sont aspirées par la dernière touchée. */
    void leave() {
        gone = true;
        if (!show) return;
        leaveAt = SystemClock.uptimeMillis();
        Key k = strikeAt != null ? strikeAt : keys.get(keys.size() - 1);
        leaveX = k.r.centerX();
        leaveY = k.r.centerY();
        invalidate();
    }

    /** Glissé à gauche sur « effacer » : tout le texte part en étincelles. */
    private void wipe() {
        wiped = true;
        removeCallbacks(repeat);
        propose(null);
        if (field.getText().length() == 0) return;
        crumble(field.getText().length());
        field.getText().clear();
        combo = 0;
        autoShift();
        Haptics.play(this, HapticFeedbackConstants.LONG_PRESS);
    }

    /** Le texte effacé tombe en miettes, depuis le curseur jusqu'à {@code n} lettres à gauche. */
    private void crumble(int n) {
        if (!show) return;
        caret();
        n = Math.min(n, 14);
        for (int i = 0; i < n; i++) burst(there[0] - (i + 0.5f) * 9 * dp, there[1], n > 1 ? 4 : 5, 120, glass.color());
    }

    private void erase() {
        Editable t = field.getText();
        if (wordStands()) { // juste après un mot tracé : il part en entier
            int a = wordAt, b = wordEnd;
            if (!query && a > 0 && t.charAt(a - 1) == ' ') a--;
            crumble(b - a);
            propose(null);
            t.delete(a, b);
            autoShift();
            return;
        }
        propose(null);
        combo = 0;
        if (t.length() > 0) crumble(1);
        int a = field.getSelectionStart(), b = field.getSelectionEnd();
        if (a < 0 || b < 0) a = b = t.length();
        if (a != b) t.delete(Math.min(a, b), Math.max(a, b));
        else if (a > 0) t.delete(Character.offsetByCodePoints(t, a, -1), a);
        autoShift();
    }

    /** Majuscule d'office en début de nom, si le champ la demande. */
    private void autoShift() {
        if ((field.getInputType() & InputType.TYPE_TEXT_FLAG_CAP_SENTENCES) != 0) {
            shift = field.getText().length() == 0;
            shiftAt = 0;
        }
    }

    private void moveCursor(int step) {
        int at = Math.max(0, Math.min(field.getText().length(), field.getSelectionEnd() + step));
        if (at == field.getSelectionEnd()) return;
        field.setSelection(at);
        Haptics.play(this, HapticFeedbackConstants.CLOCK_TICK);
    }

    /** La touche est validée. */
    private void fire(Key k) {
        switch (k.type) {
            case CHAR:
                type(shown(k));
                break;
            case SPACE:
                type(" ");
                break;
            case SHIFT: {
                long now = SystemClock.uptimeMillis();
                if (lock) lock = shift = false;
                else if (shift && shiftAt > 0 && now - shiftAt < 350) lock = true; // deux touches vives : verrouillée
                else shift = !shift;
                shiftAt = now;
                break;
            }
            case PAGE:
                signs = !signs;
                build();
                wave(bl + (br - bl) * 0.1f, bt + (bb - bt) * 0.85f);
                break;
            case ENTER:
                host.onEnter();
                break;
            case SYSTEM:
                host.onSystem();
                break;
            default:
                break; // effacer : déjà fait à l'appui
        }
    }

    /**
     * Ce que la recherche attend : {@code letters} mènent à un résultat (null = tout permis),
     * {@code next} est la suite de la première appli (0 = aucune), de couleur {@code color}.
     */
    void guide(String letters, char next, int color) {
        likely = letters;
        if (next != lead) leadAt = SystemClock.uptimeMillis();
        lead = next;
        guideAt = SystemClock.uptimeMillis();
        leadColor = color;
        glass.tint(color);
        invalidate();
    }

    // ------------------------------------------------------------ doigts

    private void wake() {
        invalidate();
        over.invalidate();
    }

    private final Runnable repeat = new Runnable() {
        @Override
        public void run() {
            if (held == null || held.type != BACK || wiped || field.getText().length() == 0) return;
            erase();
            Haptics.play(Keys.this, HapticFeedbackConstants.CLOCK_TICK);
            wave(held.r.centerX(), held.r.centerY());
            postDelayed(this, 55);
        }
    };

    private final Runnable open = this::openMore;

    private void openMore() {
        if (held == null || held.type != CHAR) return;
        for (String m : MORE) {
            if (m.charAt(0) != held.text.charAt(0)) continue;
            more = m.substring(1);
            float w = 40 * dp, total = w * more.length() + 12 * dp;
            float l = Math.max(6 * dp, Math.min(getWidth() - total - 6 * dp, held.r.centerX() - w / 2 - 6 * dp));
            moreBox.set(l, held.r.top - 58 * dp, l + total, held.r.top - 6 * dp);
            pickMore();
            Haptics.play(this, HapticFeedbackConstants.LONG_PRESS);
            wake();
            return;
        }
    }

    private void pickMore() {
        int i = (int) Math.floor((x - moreBox.left - 6 * dp) / (40 * dp));
        i = Math.max(0, Math.min(more.length() - 1, i));
        if (i != morePick) Haptics.play(this, HapticFeedbackConstants.CLOCK_TICK);
        morePick = i;
    }

    private Key strikeAt; // dernière touche frappée

    private void press(Key k) {
        held = strikeAt = k;
        wiped = false;
        k.downAt = SystemClock.uptimeMillis();
        k.upAt = 0;
        removeCallbacks(open);
        removeCallbacks(repeat);
        removeCallbacks(startEdit);
        if (k.type == SYSTEM) postDelayed(startEdit, 420);
        if (k.type == BACK) {
            erase();
            postDelayed(repeat, 380);
        } else if (k.type == CHAR) {
            postDelayed(open, 340);
        }
    }

    private void letGo(boolean commit) {
        removeCallbacks(open);
        removeCallbacks(repeat);
        removeCallbacks(startEdit);
        Key k = held;
        held = null;
        pointer = -1;
        if (swiping) {
            swipeDone(commit);
            return;
        }
        String extra = more;
        more = null;
        if (k == null) return;
        k.upAt = SystemClock.uptimeMillis();
        wake();
        if (!commit || moved) return;
        if (extra != null) type(shift || lock ? up(extra.substring(morePick, morePick + 1))
                : extra.substring(morePick, morePick + 1));
        else fire(k);
    }

    @SuppressLint("ClickableViewAccessibility")
    @Override
    public boolean onTouchEvent(MotionEvent e) {
        if (gone && e.getActionMasked() != MotionEvent.ACTION_CANCEL) return true;
        if (edit) return editTouch(e);
        int i = e.getActionIndex();
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_POINTER_DOWN:
                float row = strip();
                letGo(true); // frappe rapide : le doigt suivant valide la touche précédente
                shiftY = strip() - row; // la rangée des mots vient de changer : la vue bougera, pas le doigt
                // fall through
            case MotionEvent.ACTION_DOWN: {
                x = downX = e.getX(i);
                y = e.getY(i);
                swiping = false;
                y += shiftY;
                shiftY = 0f;
                moved = sliding = false;
                track = 0;
                if (strip() > 0f && y < bt + strip() + 3 * dp && x > bl && x < br) {
                    pickWord(Math.max(0, Math.min(alts.size() - 1, (int) ((x - bl - 6 * dp) / ((br - bl - 12 * dp) / alts.size())))));
                    return true;
                }
                Key k = at(x, y);
                if (k == null) return true;
                pointer = e.getPointerId(i);
                press(k);
                if (swipeOn && !signs && k.type == CHAR && Character.isLetter(k.text.charAt(0))) {
                    trackX[0] = x;
                    trackY[0] = y;
                    track = 1;
                }
                wave(x, y);
                trail.clear();
                Haptics.play(this, HapticFeedbackConstants.CLOCK_TICK);
                wake();
                return true;
            }
            case MotionEvent.ACTION_MOVE: {
                int p = e.findPointerIndex(pointer);
                if (p < 0 || held == null && !swiping) return true;
                x = e.getX(p);
                y = e.getY(p);
                if (swipeMove(e, p)) return true;
                trail.add(x, y);
                if (more != null) {
                    pickMore();
                } else if (held.type == BACK) {
                    if (!wiped && downX - x > 56 * dp) wipe();
                } else if (held.type == SPACE) { // glisser sur la barre d'espace déplace le curseur
                    float step = 13 * dp;
                    if (!moved && Math.abs(x - downX) > 22 * dp) moved = true;
                    if (moved) while (Math.abs(x - downX) >= step) {
                        int s = x > downX ? 1 : -1;
                        moveCursor(s);
                        downX += s * step;
                    }
                } else if (held.type == CHAR) { // le doigt glisse : la touche visée change
                    Key k = at(x, y);
                    if (k != null && k != held && k.type == CHAR
                            && !(x > held.r.left - 5 * dp && x < held.r.right + 5 * dp
                            && y > held.r.top - 7 * dp && y < held.r.bottom + 7 * dp)) {
                        held.upAt = SystemClock.uptimeMillis();
                        sliding = true;
                        press(k);
                        Haptics.play(this, HapticFeedbackConstants.CLOCK_TICK);
                    }
                }
                wake();
                return true;
            }
            case MotionEvent.ACTION_POINTER_UP:
                if (e.getPointerId(i) == pointer) letGo(true);
                return true;
            case MotionEvent.ACTION_UP:
                if (pointer != -1) letGo(true);
                return true;
            case MotionEvent.ACTION_CANCEL:
                letGo(false);
                return true;
            default:
                return true;
        }
    }

    @Override
    protected void onDetachedFromWindow() {
        letGo(false);
        super.onDetachedFromWindow();
    }

    // ------------------------------------------------------------ dessin

    private void wave(float wx, float wy) {
        glass.ripple(wx, wy);
        waveX[waveHead] = wx;
        waveY[waveHead] = wy;
        waveAt[waveHead] = SystemClock.uptimeMillis();
        waveHead = (waveHead + 1) % waveAt.length;
    }

    @Override
    protected void onDraw(Canvas c) {
        int w = getWidth(), h = getHeight();
        long now = SystemClock.uptimeMillis();
        float f = speed;
        boolean anim = f != 0f;
        watch(now);
        heatNow = heat();
        toneNow = glass.color();
        // Le verre du panneau, prolongé sous ses touches.
        boolean free = floats(store);
        float cr = rounded || free ? corner : 0f, low = free ? corner : 0f, bw = br - bl, bh = bb - bt;
        r.set(bl, bt, br, bb);
        shape.reset();
        shape.addRoundRect(r, new float[]{cr, cr, cr, cr, low, low, low, low}, Path.Direction.CW);
        fill.setColor(Sheet.CARD);
        c.drawPath(shape, fill);
        if (live) glass.back(c, shape, bl, bt, bw, bh, 0.75f, f);
        for (Key k : keys) if (k != held) drawKey(c, k, now, f);
        if (held != null) drawKey(c, held, now, f); // par-dessus ses voisines
        drawWords(c, now);
        boolean comet = drawTrack(c, now);
        float sweep = anim ? (now - bornAt - 120) / (750f * f) : 1f;
        if (live && sweep > 0f && sweep < 1f) { // reflet qui balaie le clavier à l'ouverture
            c.save();
            c.clipPath(shape);
            HomeGrid.glint(c, glint, w, h, 1, -0.35f + 1.7f * (1f - (1f - sweep) * (1f - sweep)), 0.55f, false);
            c.restore();
        }
        if (live) {
            float in = 1.2f * dp;
            r.set(bl + in, bt + in, br - in, bb - in);
            shape.reset();
            shape.addRoundRect(r, new float[]{cr, cr, cr, cr, low, low, low, low}, Path.Direction.CW);
            glass.rim(c, shape, (bl + br) / 2f, (bt + bb) / 2f, 0.6f);
        }
        if (edit) drawEdit(c);
        boolean light = trail.draw(c, dp, toneNow, anim && (sliding || moved || more != null || wiped));
        // Pleine cadence pendant une animation ; au repos, les nappes dérivent bien assez lentement.
        if (light || comet || anim && busy(now)) {
            drawnAt = now;
            postInvalidateOnAnimation();
        } else {
            drawnAt = 0;
            if (live && !lite) postInvalidateDelayed(33);
        }
    }

    /** Mesure la cadence réelle ; si le téléphone ne suit pas, les effets s'allègent d'eux-mêmes. */
    private void watch(long now) {
        if (drawnAt == 0 || lite) return;
        pace += (Math.min(60, now - drawnAt) - pace) * 0.08f;
        if (++paced > 40 && pace > 22f) lite = true;
    }

    /** Dessine le calque du dessus ; true s'il faut continuer. */
    private boolean drawOver(Canvas c) {
        long now = SystemClock.uptimeMillis();
        boolean anim = speed != 0f, go = false;
        heatNow = heat();
        toneNow = glass.color();
        drawGuess(c);
        if (more != null) drawMore(c);
        else if (held != null && held.type == CHAR) {
            drawDrop(c, held, now, anim);
            go = anim && now - held.downAt < 130;
        }
        return show && anim && drawSparks(c, now) || go;
    }

    /** Sans les lumières permanentes : ne redessiner que pendant une animation. */
    private boolean busy(long now) {
        if (now - altsAt < 600 && alts != null) return true;
        if (now - bornAt < 900 || lights == 2 && strikeAt != null && now - strikeAt.upAt < 1600) return true;
        if (heatNow > 0f || now - missAt < 440 || leaveAt != 0 || now - guideAt < 460) return true;
        for (long t : waveAt) if (now - t < 760 * speed) return true;
        for (Key k : keys) if (now - k.downAt < 300 || now - k.upAt < 420) return true;
        return false;
    }

    /** Lumière d'une touche : la couleur de l'appli, qui s'ouvre en arc-en-ciel quand le combo monte. */
    private int tone(Key k, long now) {
        int base = toneNow;
        if (missAt != 0 && now - missAt < 420) return 0xFFFF3B4E;
        float h = heatNow;
        if (lights == 0 && h == 0f) return base;
        float at = k.r.centerX() / Math.max(1f, getWidth()) * 300 + k.r.centerY() / Math.max(1f, getHeight()) * 70;
        float spin = speed == 0f || !live ? 0f : now % 7200 / 20f;
        hsv[0] = (at - spin + 720f) % 360f;
        hsv[1] = 0.72f;
        hsv[2] = 1f;
        int rainbow = Color.HSVToColor(hsv);
        return lights == 0 ? Tools.blend(base, rainbow, h) : rainbow;
    }

    private void drawKey(Canvas c, Key k, long now, float f) {
        float kx = k.r.centerX(), ky = k.r.centerY(), scale = 1f, alpha = 1f, heat = 0f;
        if (f != 0f) {
            // Arrivée : les touches montent en vague, du centre vers les bords.
            float d = Math.abs(kx - getWidth() / 2f) / Math.max(1f, getWidth() / 2f) + k.r.top / Math.max(1f, getHeight());
            float t = (now - bornAt - 70 * f - 130 * d * f) / (Fx.OPEN_MS * f);
            if (t < 1f) {
                t = Math.max(0f, t);
                float q = t - 1f, back = 1f + q * q * (2.6f * q + 1.6f);
                scale = 0.5f + 0.5f * back;
                alpha = t;
                ky += 34 * dp * (1f - back);
            }
            // Ondes de frappe : le front de lumière soulève les touches qu'il traverse.
            for (int i = 0; i < waveAt.length; i++) {
                float a = (now - waveAt[i]) / (560f * f);
                if (waveAt[i] == 0 || a >= 1f) continue;
                float dx = kx - waveX[i], dy = ky - waveY[i], dist = (float) Math.hypot(dx, dy);
                float near = Math.max(0f, 1f - Math.abs(dist - Fx.easeOut(a) * 210 * dp) / (46 * dp)) * (1f - a);
                heat = Math.max(heat, 0.55f * near);
                if (dist > 1f) {
                    kx += dx / dist * 5 * dp * near;
                    ky += dy / dist * 5 * dp * near;
                }
            }
        }
        float linger = lights == 2 ? 1500f : 380f; // « Sous les doigts » : la touche garde sa lumière
        float on = k == held ? 1f : f == 0f || k.upAt == 0 ? 0f : Math.max(0f, 1f - (now - k.upAt) / linger);
        if (f != 0f && missAt != 0 && now - missAt < 420) { // « non » de la tête, rangée par rangée
            float m = (now - missAt) / 420f;
            kx += 9 * dp * (1f - m) * (float) Math.sin(m * 19 + k.r.top / Math.max(1f, getHeight()) * 2.2f);
            heat = Math.max(heat, 0.5f * (1f - m));
        }
        if (f != 0f && leaveAt != 0) {
            float d = (float) Math.hypot(kx - leaveX, ky - leaveY) / Math.max(1f, getWidth());
            float out = Math.max(0f, Math.min(1f, ((now - leaveAt) / (Fx.CLOSE_MS * f) - 0.35f * d) / 0.65f));
            out *= out;
            kx += (leaveX - kx) * out * 0.8f;
            ky += (leaveY - ky) * out * 0.8f;
            scale *= 1f - 0.75f * out;
            alpha *= 1f - out;
        }
        if (k == held) scale *= 0.93f;
        else if (on > 0f) scale *= 1f + 0.05f * (float) Math.sin(on * Math.PI);
        scale = Math.max(0.05f, scale);

        boolean strong = k.type == ENTER, special = k.type != CHAR && k.type != SPACE;
        boolean active = k.type == SHIFT && (shift || lock);
        char ch = k.type == CHAR ? k.text.charAt(0) : 0;
        boolean leads = ch != 0 && ch == lead && !signs;
        if (likely != null && ch != 0 && Character.isLetter(ch) && likely.indexOf(ch) < 0) alpha *= 0.38f;

        float hw = (k.r.width() / 2f - gap * 0.52f * dp) * scale, hh = (k.r.height() / 2f - gap * 0.68f * dp) * scale, rad = Math.min(11 * dp, hw);
        int tone = tone(k, now);
        float back = lights == 1 ? 1f : lights == 0 ? heatNow : 0f; // rétroéclairage permanent
        int base = strong || active ? tone : special ? Tools.blend(Sheet.FIELD | 0xFF000000, Sheet.CARD | 0xFF000000, 0.45f)
                : Sheet.FIELD;
        float hot = Math.min(1f, on * 0.75f + heat);
        if (show && !lite && (back > 0f || hot > 0.05f)) { // halo qui déborde entre les touches, comme un clavier éclairé
            float g = Math.max(0.55f * back, hot);
            r.set(kx - hw - 2 * dp, ky - hh - 2.6f * dp, kx + hw + 2 * dp, ky + hh + 2.6f * dp);
            fill.setColor(Tools.withAlpha(tone, (int) (80 * g * alpha)));
            c.drawRoundRect(r, rad + 2.2f * dp, rad + 2.2f * dp, fill);
        }
        r.set(kx - hw, ky - hh, kx + hw, ky + hh);
        fill.setColor(Tools.withAlpha(Tools.blend(base | 0xFF000000, tone, hot), (int) ((strong || active ? 235 : 200) * alpha)));
        c.drawRoundRect(r, rad, rad, fill);
        line.setStrokeWidth(Math.max(1f, 0.8f * dp));
        line.setColor(Tools.withAlpha(Tools.blend(0xFFFFFFFF, tone, Math.max(0.4f * hot, 0.9f * back)),
                (int) ((26 + Math.max(150 * hot, 130 * back)) * alpha)));
        c.drawRoundRect(r, rad, rad, line);
        if (leads) { // la suite de la première appli : un contour à sa couleur, qui bat doucement
            float p = Math.min(1f, (now - leadAt) / 300f), beat = live ? 0.75f + 0.25f * (float) Math.sin(now / 260.0) : 1f;
            line.setStrokeWidth(1.8f * dp);
            line.setColor(Tools.withAlpha(leadColor, (int) (240 * p * beat * alpha)));
            c.drawRoundRect(r, rad, rad, line);
            fill.setColor(Tools.withAlpha(leadColor, (int) (60 * p * beat * alpha)));
            c.drawRoundRect(r, rad, rad, fill);
        }
        int ink = strong || active || hot > 0.55f ? onColor(tone) : special ? Sheet.MUTED : Sheet.TEXT;
        drawLabel(c, k, kx, ky, scale, Tools.withAlpha(ink, (int) (255 * alpha)));
    }

    /** Encre lisible sur une couleur. */
    private static int onColor(int c) {
        return 0.3f * Color.red(c) + 0.59f * Color.green(c) + 0.11f * Color.blue(c) > 130 ? 0xFF111320 : 0xFFFFFFFF;
    }

    private void drawLabel(Canvas c, Key k, float kx, float ky, float scale, int ink) {
        line.setColor(ink);
        line.setStrokeWidth(1.9f * dp);
        line.setStrokeCap(Paint.Cap.ROUND);
        line.setStrokeJoin(Paint.Join.ROUND);
        float u = Math.min(7.5f * dp, cell * 0.22f) * scale;
        drop.reset();
        switch (k.type) { // symboles dessinés : les mêmes sur tous les téléphones
            case SHIFT:
                drop.moveTo(kx, ky - u);
                drop.lineTo(kx + u, ky + u * 0.1f);
                drop.lineTo(kx + u * 0.45f, ky + u * 0.1f);
                drop.lineTo(kx + u * 0.45f, ky + u * 0.8f);
                drop.lineTo(kx - u * 0.45f, ky + u * 0.8f);
                drop.lineTo(kx - u * 0.45f, ky + u * 0.1f);
                drop.lineTo(kx - u, ky + u * 0.1f);
                drop.close();
                c.drawPath(drop, line);
                if (lock) c.drawLine(kx - u * 0.6f, ky + u * 1.3f, kx + u * 0.6f, ky + u * 1.3f, line);
                break;
            case BACK:
                drop.moveTo(kx - u * 1.3f, ky);
                drop.lineTo(kx - u * 0.5f, ky - u * 0.8f);
                drop.lineTo(kx + u * 1.2f, ky - u * 0.8f);
                drop.lineTo(kx + u * 1.2f, ky + u * 0.8f);
                drop.lineTo(kx - u * 0.5f, ky + u * 0.8f);
                drop.close();
                c.drawPath(drop, line);
                c.drawLine(kx, ky - u * 0.3f, kx + u * 0.6f, ky + u * 0.3f, line);
                c.drawLine(kx, ky + u * 0.3f, kx + u * 0.6f, ky - u * 0.3f, line);
                break;
            case ENTER: // une loupe dans la recherche, une coche ailleurs
                if (search()) {
                    c.drawCircle(kx - u * 0.2f, ky - u * 0.2f, u * 0.75f, line);
                    c.drawLine(kx + u * 0.38f, ky + u * 0.38f, kx + u, ky + u, line);
                } else {
                    c.drawLine(kx - u * 0.9f, ky, kx - u * 0.2f, ky + u * 0.7f, line);
                    c.drawLine(kx - u * 0.2f, ky + u * 0.7f, kx + u, ky - u * 0.7f, line);
                }
                break;
            case SYSTEM:
                r.set(kx - u * 1.2f, ky - u * 0.75f, kx + u * 1.2f, ky + u * 0.75f);
                c.drawRoundRect(r, 3 * dp, 3 * dp, line);
                for (int i = -1; i <= 1; i++) c.drawPoint(kx + i * u * 0.6f, ky - u * 0.2f, line);
                c.drawLine(kx - u * 0.5f, ky + u * 0.32f, kx + u * 0.5f, ky + u * 0.32f, line);
                break;
            case SPACE:
                if (heatNow > 0f && combo > 4) { // la barre d'espace compte les touches enchaînées
                    float pop = 1f + 0.35f * Math.max(0f, 1f - (SystemClock.uptimeMillis() - comboAt) / 160f);
                    text.setTypeface(BLACK);
                    text.setTextSize(17 * dp * pop);
                    text.setColor(Tools.withAlpha(tone(k, SystemClock.uptimeMillis()), 255));
                    c.drawText("COMBO ×" + combo, kx, ky + 6 * dp, text);
                    break;
                }
                c.drawLine(kx - 22 * dp, ky + 4 * dp, kx + 22 * dp, ky + 4 * dp, line);
                break;
            default:
                boolean small = k.type == PAGE;
                text.setColor(ink);
                text.setTypeface(small ? MEDIUM : PLAIN);
                float ts = Math.min((small ? letter * 2 / 3f : letter) * dp, Math.min(rowH * 0.6f, cell * (small ? 0.42f : 0.8f)));
                text.setTextSize(ts * scale);
                c.drawText(shown(k), kx, ky + ts * (small ? 0.36f : 0.343f) * scale, text);
                break;
        }
    }

    /** Lettres en vol et étincelles, par-dessus tout (elles sortent du clavier). */
    private boolean drawSparks(Canvas c, long now) {
        boolean any = false;
        text.setTypeface(MEDIUM);
        for (int i = 0; i < GHOSTS; i++) {
            float t = (now - ghostAt[i]) / 300f;
            if (ghostAt[i] == 0) continue;
            any = true;
            float[] g = ghostPos[i];
            if (t >= 1f) { // arrivée : elle éclate dans le champ
                ghostAt[i] = 0;
                burst(g[2], g[3], 5, 110, ghostCol[i]);
                continue;
            }
            for (int tail = lite ? 0 : 5; tail >= 0; tail--) {
                float u = t - tail * 0.045f;
                if (u < 0f) continue;
                float e = u * u * (3f - 2f * u), arc = (float) Math.sin(e * Math.PI) * 26 * dp;
                float gx = g[0] + (g[2] - g[0]) * e + (g[2] < g[0] ? arc : -arc), gy = g[1] + (g[3] - g[1]) * e;
                if (tail > 0) {
                    fill.setColor(Tools.withAlpha(ghostCol[i], 120 - 20 * tail));
                    c.drawCircle(gx, gy, (7 - tail) * dp, fill);
                } else {
                    text.setColor(Tools.withAlpha(Tools.blend(ghostCol[i], 0xFFFFFFFF, 0.55f), (int) (255 * (1f - 0.6f * e))));
                    text.setTextSize((28 - 11 * e) * dp);
                    c.drawText(ghost[i], gx, gy + 7 * dp, text);
                }
            }
        }
        for (int i = 0; i < SPARKS; i++) {
            float s = (now - sparkAt[i]) / 1000f, k = 1f - s / 0.6f;
            if (sparkAt[i] == 0 || k <= 0f) continue;
            any = true;
            float[] p = spark[i];
            float sx = p[0] + p[2] * s * dp, sy = p[1] + (p[3] * s + 340 * s * s) * dp;
            float bx = p[2] * 0.03f * dp, by = (p[3] + 680 * s) * 0.03f * dp;
            line.setStrokeCap(Paint.Cap.ROUND);
            line.setStrokeWidth(2.6f * dp * k);
            line.setColor(Tools.withAlpha(sparkCol[i], (int) (230 * k)));
            c.drawLine(sx, sy, sx - bx, sy - by, line);
            fill.setColor(Tools.withAlpha(0xFFFFFFFF, (int) (220 * k)));
            c.drawCircle(sx, sy, 1.1f * dp * k, fill);
        }
        return any;
    }

    private boolean search() {
        return (field.getImeOptions() & EditorInfo.IME_MASK_ACTION) == EditorInfo.IME_ACTION_GO;
    }

    /** La lettre en grand dans une goutte de verre, au-dessus du doigt. */
    private void drawDrop(Canvas c, Key k, long now, boolean anim) {
        float t = anim ? Math.min(1f, (now - k.downAt) / 130f) : 1f, q = t - 1f;
        float s = 1f + q * q * (2.7f * q + 1.7f);
        float half = 25 * dp * s, cx = Math.max(half + 3 * dp, Math.min(getWidth() - half - 3 * dp, k.r.centerX()));
        float cy = k.r.top - 24 * dp * s;
        int tone = tone(k, now);
        // La goutte tient à sa touche par un col qui s'étire.
        drop.reset();
        drop.moveTo(k.r.centerX() - 12 * dp, k.r.top + 6 * dp);
        drop.quadTo(cx - 9 * dp, k.r.top - 4 * dp, cx - half * 0.85f, cy + half * 0.55f);
        drop.lineTo(cx + half * 0.85f, cy + half * 0.55f);
        drop.quadTo(cx + 9 * dp, k.r.top - 4 * dp, k.r.centerX() + 12 * dp, k.r.top + 6 * dp);
        drop.close();
        fill.setColor(tone);
        c.drawPath(drop, fill);
        c.drawCircle(cx, cy, half, fill);
        line.setStrokeWidth(1.2f * dp);
        line.setColor(0x66FFFFFF);
        c.drawCircle(cx, cy, half - dp, line);
        text.setColor(onColor(tone));
        text.setTypeface(MEDIUM);
        text.setTextSize(28 * dp * s);
        c.drawText(shown(k), cx, cy + 10 * dp * s, text);
    }

    private void drawMore(Canvas c) {
        int tone = glass.color();
        fill.setColor(0xF01B1D26);
        c.drawRoundRect(moreBox, 18 * dp, 18 * dp, fill);
        line.setStrokeWidth(1.2f * dp);
        line.setColor(Tools.withAlpha(tone, 200));
        c.drawRoundRect(moreBox, 18 * dp, 18 * dp, line);
        text.setTypeface(MEDIUM);
        for (int i = 0; i < more.length(); i++) {
            float mx = moreBox.left + 6 * dp + (i + 0.5f) * 40 * dp, my = moreBox.centerY();
            boolean on = i == morePick;
            if (on) {
                fill.setColor(tone);
                c.drawCircle(mx, my, 20 * dp, fill);
            }
            text.setColor(on ? onColor(tone) : 0xFFF2F3F7);
            text.setTextSize((on ? 25 : 21) * dp);
            String m = more.substring(i, i + 1);
            c.drawText(shift || lock ? up(m) : m, mx, my + 8 * dp, text);
        }
    }
}

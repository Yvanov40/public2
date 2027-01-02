package app.clavier;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.media.AudioManager;
import android.os.SystemClock;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.view.MotionEvent;
import android.view.View;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** La vue du clavier : barre du haut + touches, dessin, animations et gestes. */
public final class ClavierView extends View {

    public static final int PASTE = -15, SWITCH_IME = -16, PANEL = -17, FORME = -18, SIDE = -100, EXIT_ONEHAND = -101;

    public interface Listener {
        void onKey(Disposition.Key k, float x, float y);
        void onText(String s);
        void onSwipe(float[] pts, int count);
        /** Mot deviné pendant le geste (ou null). */
        String onSwipeLive(float[] pts, int count);
        boolean onLongPress(Disposition.Key k);
        void onCursor(int delta);
        void onDeleteWords(int n);
        void onSuggestion(int i);
        void onTool(int code);
        void onStopDictation();
        /** Avant « tout effacer ». Vrai s'il y a du texte à effacer. */
        default boolean onEffacerDebut() { return false; }
        /** Glissé vers le haut depuis effacer : on vide tout le champ. */
        default void onEffacerTout() { }
    }

    private Listener listener;
    private Disposition disp;
    private Prefs prefs;
    private Palette pal;
    private String palId = "";
    private final float dp;

    private final Paint pFill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pText = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pIcon = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pBg = new Paint(), pBord = new Paint(Paint.ANTI_ALIAS_FLAG);
    /** Appelé à chaque touche et pendant le glissé (la lumière du micro réagit). */
    Runnable pulse;
    private final Paint pAccent = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF rf = new RectF();
    private final Path ribbon = new Path();
    private final Typeface tfNormal = Typeface.create("sans-serif", Typeface.NORMAL);
    private final Typeface tfMedium = Typeface.create("sans-serif-medium", Typeface.NORMAL);

    // géométrie (cible) et zone réellement dessinée (animée)
    private float stripH, rowH, areaX, areaW, drawX, drawW, keyW = 1, keyH = 1;
    private int shift;
    private String enterIcon = Icones.ENTREE, spaceLabel = "Français";

    // barre du haut
    private List<String> sugg = new ArrayList<>();
    private int suggBold = -1;
    private final String[] slotText = new String[3];
    private final long[] slotTime = new long[3];
    private int pressedSlot = -1;
    private String stripMsg;
    private long stripMsgUntil, toolsTime;
    private boolean badge;
    private String live;
    private long liveTime;
    private static final int[] TOOLS = {PANEL, FORME, Disposition.ONEHAND, Disposition.T9, PASTE, Disposition.MIC};
    private static final String[] TOOL_I = {Icones.REGLAGES, Icones.VOLANT, Icones.UNE_MAIN, Icones.T9, Icones.COLLER, Icones.MICRO};

    // gestes
    private static final int M_NONE = 0, M_PRESS = 1, M_SWIPE = 2, M_POPUP = 3, M_CURSOR = 4, M_DELW = 5, M_STRIP = 6, M_DONE = 7, M_PANEL = 8, M_DELALL = 9;
    private int mode, activeId = -1;
    private Disposition.Key downKey;
    private float downX, downY, cursorRef;
    private boolean repeating;
    private long effDebut;                // début du glissé « Tout effacer »
    private boolean effArme, effPossible; // relâcher effacera tout ; il y a du texte
    private float[] trail = new float[512];
    private int trailN;
    private String[] popAlts;
    private float popX, popY, popCell, popShift;
    private boolean popRev, popChoisi; // un choix a été fait en glissant
    private long appuiPrevu;           // heure à laquelle l'appui long doit se déclencher
    private long finFrappe = -10000;   // dernière lettre frappée
    private float etendue;             // plus grande distance au point de départ
    private boolean curseurParti;      // le glissé sur espace a déjà déplacé le curseur
    private boolean enFrappe;          // la touche suit de près une lettre : on tape vite
    private int popSel;
    private long popTime;
    private int delWords;
    private long lastLive;

    // animations
    private long lastFrame;
    private long pageTime = -10000;
    private float pageX, pageY;
    private boolean areaMoving;
    private float shiftAnim;
    /** Trace dessinée : garde ses points après la fin du geste, le temps de s'effacer. */
    private float[] tx = new float[256], ty = new float[256];
    private long[] tt = new long[256];
    private int tn;
    private static final int TRAIL_LIFE = 420;
    private Disposition.Key bubble;
    private long bubbleTime, bubbleEnd;

    // dictée
    private boolean dictating;
    private float rms, level;
    private long dictTime;
    private String dictText = "";

    private final Vibrator vib;
    private final AudioManager audio;

    private final Runnable longPress = this::onLongPressTimer;
    private final Runnable repeat = new Runnable() {
        @Override public void run() {
            if (mode == M_PRESS && downKey != null && downKey.code == Disposition.DEL) {
                listener.onKey(downKey, downX, downY);
                postDelayed(this, 45);
            }
        }
    };

    public ClavierView(Context c) {
        super(c);
        dp = c.getResources().getDisplayMetrics().density;
        vib = (Vibrator) c.getSystemService(Context.VIBRATOR_SERVICE);
        audio = (AudioManager) c.getSystemService(Context.AUDIO_SERVICE);
        pText.setTextAlign(Paint.Align.CENTER);
        pBord.setStyle(Paint.Style.STROKE);
        pBord.setStrokeWidth(dp);
    }

    public void setListener(Listener l) { listener = l; }

    public void configure(Prefs p, Disposition d) {
        boolean newPage = disp != null && !disp.name.equals(d.name);
        boolean first = disp == null;
        prefs = p;
        disp = d;
        String id = Couleurs.signature(getContext(), p.theme);
        if (pal == null || !id.equals(palId)) { pal = Palette.of(getContext(), p.theme); palId = id; }
        mode = mode == M_STRIP || mode == M_PANEL ? M_NONE : mode;
        if (downKey != null) reset(); // la touche appartient à l'ancienne page
        bubble = null;
        rangs = d.rows;
        requestLayout();
        layoutKeys();
        if (first || !animer()) { drawX = areaX; drawW = areaW; }
        if (newPage) { pageTime = now(); }
        shaders();
        invalidate();
    }

    public Disposition disposition() { return disp; }
    public Palette palette() { return pal; }
    public float stripHeight() { return stripH; }

    public void setShift(int s) { if (s != shift) { shift = s; invalidate(); } }
    public void setEnterIcon(String s) { enterIcon = s; invalidate(); }
    public void setSpaceLabel(String s) { spaceLabel = s; invalidate(); }
    /** Pastille sur l'icône des réglages : une mise à jour attend. */
    public void setBadge(boolean b) { if (b != badge) { badge = b; invalidate(); } }

    public void setSuggestions(List<String> s, int bold) {
        boolean wasEmpty = sugg.isEmpty();
        sugg = s == null ? new ArrayList<>() : s;
        suggBold = bold;
        live = null;
        long n = now();
        if (sugg.isEmpty() && !wasEmpty) toolsTime = n;
        for (int slot = 0; slot < 3; slot++) {
            int i = slotToIndex(slot);
            String t = i < 0 ? null : sugg.get(i);
            if (t != null && !t.equals(slotText[slot])) slotTime[slot] = n;
            slotText[slot] = t;
        }
        invalidate();
    }

    public void message(String m, int ms) {
        stripMsg = m;
        stripMsgUntil = now() + ms;
        invalidate();
        postDelayed(this::invalidate, ms + 20);
    }

    public void setDictation(boolean on, String text) {
        if (on && !dictating) { dictTime = now(); level = 0; }
        dictating = on;
        dictText = text == null ? "" : text;
        invalidate();
    }

    /** Un doigt est posé sur le clavier. */
    boolean touchee() { return activeId != -1; }

    public void setRms(float r) { rms = r; }

    // ---------------------------------------------------------------- géométrie

    private static long now() { return SystemClock.uptimeMillis(); }

    private boolean animer() { return prefs != null && prefs.anim && ValueAnimator.areAnimatorsEnabled(); }

    // ---- clavier volant (voir Cadre) : la vue n'a pas de fond, et ses touches laissent voir derrière
    private boolean volant;
    private float voile;
    private int largeurVue;
    void volant(boolean oui, float transparence) {
        volant = oui;
        voile = oui ? transparence : 0;
        if (voile == 0) pText.clearShadowLayer();
    }

    private boolean mini() { return prefs != null && prefs.forme.equals("mini") && !volant; }

    private boolean reduced() { return !volant && (prefs.oneHand || disp.name.equals("t9")); }

    private float rowPx() { return rowH * (disp != null && disp.rowUnits == 4 ? 1.12f : 1f); }

    private void sizes() {
        stripH = 46 * dp;
        rowH = (prefs == null ? 54 : prefs.keyHeight) * dp;
        if (prefs == null || disp == null) return;
        if (volant) { // proportions d'une touche, quelle que soit la largeur choisie
            stripH = (bandeEnHaut ? Gifs.HAUT : 36) * dp;
            boolean quatre = disp.rowUnits == 4;
            rowH = Math.max(30 * dp, Math.min((quatre ? 46 : 54) * dp, largeurVue / (quatre ? 4f : 10f) * (quatre ? 0.62f : 1.2f)));
            return;
        }
        if (mini() && !paysage()) {
            stripH = (bandeEnHaut ? Gifs.HAUT : 31) * dp;
            rowH = Math.min(rowH, 34 * dp);
            return;
        }
        if (!paysage()) return;
        // écran couché : une part fixe de la hauteur, et la barre du haut passe à côté des touches
        boolean large = prefs.paysage.equals("large") && !reduced() && disp.rowUnits == 10;
        stripH = (bandeEnHaut ? Gifs.HAUT : large ? 38 : 5) * dp;
        float h = getResources().getDisplayMetrics().heightPixels * (mini() ? Math.min(36, prefs.paysageHaut) : prefs.paysageHaut) / 100f - stripH - marge() * dp;
        if (bandeEnHaut) h += 30 * dp;
        rowH = Math.min(rowH, Math.max(28 * dp, h / disp.rows.size() / (disp.rowUnits == 4 ? 1.12f : 1)));
    }

    private int marge() { return volant ? 2 : (pal != null && pal.verre ? 11 : 4) + (prefs == null ? 0 : prefs.bottomPad); }

    // ---- écran couché (téléphone)

    List<List<Disposition.Key>> rangs = new ArrayList<>(); // comme disp.rows, avec la barre d'espace coupée en deux
    private boolean cote;              // les propositions sont à côté des touches
    private float coupe;               // vide entre les deux moitiés, 0 si le clavier est d'un seul tenant
    private float[] bords = new float[0]; // pour chaque rangée, où commence le vide
    private float bx0, bx1;            // place des propositions

    /** La recherche de GIF occupe la barre du haut : elle doit exister même écran couché. */
    private boolean bandeEnHaut;
    void bandeEnHaut(boolean oui) { bandeEnHaut = oui; }

    private boolean paysage() { return !volant && couche(getContext()); }

    /** Téléphone couché (les tablettes ont assez de hauteur). */
    static boolean couche(Context x) {
        android.content.res.Configuration c = x.getResources().getConfiguration();
        return c.screenWidthDp > c.screenHeightDp && c.screenHeightDp < 600;
    }

    private int rang(float y) {
        int i = 0;
        while (i < rangs.size() - 1 && y >= rangs.get(i).get(0).y + rangs.get(i).get(0).h) i++;
        return i;
    }

    /** Position sur le même clavier d'un seul tenant : la frappe et le swipe ne voient pas le vide du milieu. */
    private float logique(float x, float y) {
        if (coupe == 0) return x;
        float b = bords[rang(y)];
        return x <= b ? x : x >= b + coupe ? x - coupe : b;
    }

    private float[] logique(float[] pts, int n) {
        if (coupe == 0) return pts;
        float[] r = pts.clone();
        for (int i = 0; i < n; i++) r[2 * i] = logique(pts[2 * i], pts[2 * i + 1]);
        return r;
    }

    private boolean dansBande(float x, float y) {
        if (cote) return x >= bx0 && x < bx1;
        // un geste sur la rangée du haut part parfois un peu trop haut
        return y < stripH - (sugg.isEmpty() ? 0 : 5 * dp);
    }

    /** Une moitié de clavier sous chaque pouce. */
    private void couper(float unit) {
        rangs = new ArrayList<>();
        bords = new float[disp.rows.size()];
        for (int i = 0; i < bords.length; i++) {
            List<Disposition.Key> r = new ArrayList<>();
            float u = 0, bord = -1;
            for (Disposition.Key k : disp.rows.get(i)) {
                if (k.code == ' ' && u < 5 && u + k.units > 6) {
                    for (int j = 0; j < 2; j++) {
                        Disposition.Key m = new Disposition.Key(k.label, k.code, k.units / 2);
                        m.special = k.special;
                        m.text = k.text;
                        m.alts = k.alts;
                        r.add(m);
                    }
                    bord = u + k.units / 2;
                } else {
                    r.add(k);
                    if (bord < 0 && u + k.units > 4.9f) bord = u + k.units;
                }
                u += k.units;
            }
            bords[i] = areaX + bord * unit;
            rangs.add(r);
        }
    }

    @Override
    protected void onMeasure(int wSpec, int hSpec) {
        largeurVue = MeasureSpec.getSize(wSpec);
        sizes();
        int rows = disp == null ? 4 : disp.rows.size();
        int h = (int) (stripH + rows * rowPx() + marge() * dp);
        setMeasuredDimension(MeasureSpec.getSize(wSpec), h);
    }

    @Override
    protected void onSizeChanged(int w, int h, int ow, int oh) {
        layoutKeys();
        if (ow != w) { drawX = areaX; drawW = areaW; }
        shaders();
        // un mot commencé au bord n'est pas un « retour »
        if (android.os.Build.VERSION.SDK_INT >= 29) setSystemGestureExclusionRects(java.util.Collections.singletonList(new android.graphics.Rect(0, 0, w, h)));
    }

    private void shaders() {
        if (getHeight() == 0 || pal == null) return;
        pBg.setShader(new LinearGradient(0, 0, 0, getHeight(), pal.bg1, pal.bg2, Shader.TileMode.CLAMP));
    }

    private void layoutKeys() {
        if (disp == null || getWidth() == 0) return;
        largeurVue = getWidth();
        sizes();
        float side = (pal != null && pal.verre ? 9 : 3) * dp, full = getWidth() - 2 * side;
        areaW = full * (volant ? 100 : reduced() ? prefs.oneHandWidth : prefs.largeur) / 100f;
        areaX = side + (!reduced() ? (full - areaW) / 2 : prefs.oneHandRight ? full - areaW : 0);
        float rh = rowPx(), unit = areaW / disp.rowUnits, y = stripH;
        rangs = disp.rows;
        coupe = 0;
        cote = false;
        if (paysage() && (stripH < 30 * dp || bandeEnHaut)) {
            boolean quatre = disp.rowUnits == 4;
            float u = Math.min((full - 170 * dp) / 10, 60 * dp);
            if (!reduced() && !quatre && !bandeEnHaut && prefs.paysage.equals("deux") && u > 38 * dp) {
                unit = u;
                areaX = side;
                areaW = full;
                coupe = full - 10 * unit;
                couper(unit);
                bx0 = areaX + 5.5f * unit + 7 * dp;
                bx1 = areaX + 5 * unit + coupe - 7 * dp;
            } else {
                areaW = Math.min(areaW, Math.min(full - 180 * dp, (quatre ? 4 * 88 : 10 * 48) * dp));
                unit = areaW / disp.rowUnits;
                boolean droite = reduced() ? prefs.oneHandRight : false;
                areaX = side + (!reduced() ? (full - areaW) / 2 : droite ? full - areaW : 0);
                // assez de place à gauche d'un clavier centré ? sinon il se décale
                if (!reduced() && !bandeEnHaut) areaX = Math.max(areaX, side + 150 * dp);
                float colonne = reduced() ? 58 * dp : 0, large = 280 * dp;
                if (!reduced() || droite) { bx1 = areaX - 9 * dp; bx0 = Math.max(side + colonne, bx1 - large); }
                else { bx0 = areaX + areaW + 9 * dp; bx1 = Math.min(side + full - colonne, bx0 + large); }
            }
            cote = !bandeEnHaut;
        }
        int ir = 0;
        for (List<Disposition.Key> row : rangs) {
            float sum = 0;
            for (Disposition.Key k : row) sum += k.units;
            float x = areaX + (disp.rowUnits - sum) / 2 * unit;
            for (Disposition.Key k : row) {
                if (coupe > 0 && x < bords[ir] + coupe && x > bords[ir] - 0.1f * unit) x = bords[ir] + coupe;
                k.x = x; k.y = y; k.w = k.units * unit; k.h = rh;
                x += k.w;
            }
            y += rh;
            ir++;
        }
        keyW = unit;
        keyH = rh;
    }

    public float keyW() { return keyW; }
    public float keyH() { return keyH; }

    /** Centres des lettres a-z en unités de touche. */
    public float[][] centers() {
        float[][] c = new float[26][2];
        for (float[] x : c) { x[0] = Float.NaN; x[1] = Float.NaN; }
        if (disp == null) return c;
        float ux = uniteX(), uy = uniteY();
        for (List<Disposition.Key> row : rangs)
            for (Disposition.Key k : row)
                if (k.code >= 'a' && k.code <= 'z' && k.label.length() == 1) {
                    c[k.code - 'a'][0] = logique(k.cx(), k.cy()) / ux;
                    c[k.code - 'a'][1] = k.cy() / uy;
                } else if (disp.name.equals("t9") && k.code >= '2' && k.code <= '9') {
                    for (int i = 0; i < 26; i++) if (Dico.T9.charAt(i) == k.code) { c[i][0] = k.cx() / ux; c[i][1] = k.cy() / uy; }
                }
        return c;
    }

    /** Unité des tracés : une touche du clavier complet, même en T9 (la précision du doigt ne dépend pas de la taille des touches). */
    /** Milieu des touches, dans la même unité que centers(). */
    float milieu() { return keyW == 0 ? 5 : (areaX + (areaW - coupe) / 2) / keyW; }

    /** Décalage habituel des doigts : les zones de touche le suivent, sans que rien ne bouge à l'écran. */
    Doigt doigt;
    private float corrX, corrY;

    private void corriger(float x) {
        boolean oui = doigt != null && prefs.doigt && disp.letters && disp.rowUnits == 10 && keyW > 0;
        corrX = oui ? doigt.x(x / keyW, milieu()) * keyW : 0;
        corrY = oui ? doigt.y(x / keyW, milieu()) * keyH : 0;
    }

    public float uniteX() { return disp != null && disp.rowUnits == 4 ? (paysage() || volant ? areaW / 7.8f : (getWidth() - 6 * dp) / 10) : keyW; }
    public float uniteY() { return disp != null && disp.rowUnits == 4 ? rowH : keyH; }

    private static boolean spacer(Disposition.Key k) { return k.code == 0; }

    private Disposition.Key keyAt(float x, float y) {
        if (disp == null) return null;
        List<Disposition.Key> target = rangs.get(rangs.size() - 1);
        for (List<Disposition.Key> row : rangs) if (y < row.get(0).y + row.get(0).h) { target = row; break; }
        Disposition.Key best = null;
        float bd = Float.MAX_VALUE;
        for (Disposition.Key k : target) {
            if (spacer(k)) continue;
            float dx = x < k.x ? k.x - x : Math.max(0, x - k.x - k.w);
            if (dx < bd) { bd = dx; best = k; }
        }
        return best;
    }

    // ---------------------------------------------------------------- courbes

    private static float clamp(float t) { return Math.max(0, Math.min(1, t)); }
    private static float easeOut(float t) { t = 1 - clamp(t); return 1 - t * t * t; }
    /** Arrive un peu trop loin puis revient (effet ressort). */
    private static float spring(float t) { t = clamp(t) - 1; return 1 + 2.4f * t * t * t + 1.4f * t * t; }

    // ---------------------------------------------------------------- dessin

    @Override
    protected void onDraw(Canvas c) {
        if (disp == null || pal == null) return;
        long n = now();
        float dt = lastFrame == 0 ? 16 : Math.min(50, n - lastFrame);
        lastFrame = n;
        boolean anim = animer();
        boolean more = false;

        if (!pal.verre && !volant) c.drawPaint(pBg); // la vitre est derrière la vue

        // glissement du mode une main
        if (anim && (Math.abs(drawX - areaX) > 0.5f || Math.abs(drawW - areaW) > 0.5f)) {
            float k = 1 - (float) Math.exp(-dt / 55f);
            drawX += (areaX - drawX) * k;
            drawW += (areaW - drawW) * k;
            areaMoving = true;
            more = true;
        } else { drawX = areaX; drawW = areaW; areaMoving = false; }

        float shiftTo = shift > 0 ? 1 : 0;
        if (anim && Math.abs(shiftAnim - shiftTo) > 0.01f) { shiftAnim += (shiftTo - shiftAnim) * (1 - (float) Math.exp(-dt / 40f)); more = true; }
        else shiftAnim = shiftTo;

        float page = anim ? (n - pageTime) / 230f : 2;
        if (page < 1.6f) more = true;

        pAccent.setShader(new LinearGradient(drawX, stripH, drawX + drawW, getHeight(), pal.accent, pal.accent2, Shader.TileMode.CLAMP));
        for (List<Disposition.Key> row : rangs)
            for (Disposition.Key k : row) {
                if (spacer(k)) continue;
                boolean down = k == downKey && (mode == M_PRESS || mode == M_POPUP || mode == M_CURSOR || mode == M_DELW || mode == M_DELALL || mode == M_DONE);
                if (down) k.press = 1;
                else if (k.press > 0) { k.press = anim ? k.press - dt / 190f : 0; if (k.press < 0) k.press = 0; else more = true; }
                if (k.glow > 0) { k.glow = anim ? k.glow - dt / 380f : 0; if (k.glow < 0) k.glow = 0; else more = true; }
                drawKey(c, k, page);
            }

        if (reduced()) drawPanel(c);
        if (dictating) {
            level += (clamp((rms + 2) / 11f) - level) * (1 - (float) Math.exp(-dt / 70f));
            more = true;
        }
        more |= drawStrip(c, n, anim);
        if (dictating) drawMicro(c, n, cote ? getHeight() * 0.875f : stripH / 2 + dp, anim);
        more |= drawTrail(c, n);
        more |= drawBubble(c, n, anim);
        if (mode == M_POPUP) more |= drawPopup(c, n, anim);
        if (mode == M_DELALL && downKey != null) { drawEfface(c, n); more |= n - effDebut < 130; }

        if (more) postInvalidateOnAnimation(); else lastFrame = 0;
    }

    private float dx(float x) { return areaMoving ? drawX + (x - areaX) / areaW * drawW : x; }

    private final Paint pRelief = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final android.graphics.Matrix bombe = new android.graphics.Matrix();
    private final LinearGradient[] RELIEF = {
            new LinearGradient(0, 0, 0, 1, new int[]{0x3DFFFFFF, 0x12FFFFFF, 0x00FFFFFF, 0x59000000}, new float[]{0, 0.45f, 0.5f, 1}, Shader.TileMode.CLAMP),
            new LinearGradient(0, 0, 0, 1, new int[]{0xFFFFFFFF, 0x66FFFFFF, 0x00FFFFFF, 0x1C000000}, new float[]{0, 0.4f, 0.55f, 1}, Shader.TileMode.CLAMP)};

    private void drawKey(Canvas c, Disposition.Key k, float page) {
        float scale = 1, a = 1;
        if (page < 1.6f) {
            // changement de page : vague depuis la touche appuyée
            float d = (float) Math.hypot(k.cx() - pageX, k.cy() - pageY) / Math.max(1, getWidth());
            float t = page - d * 0.55f;
            scale = 0.72f + 0.28f * spring(t);
            a = clamp(t * 2.2f);
            if (a <= 0) return;
        }
        float press = k.press * k.press;
        scale *= 1 - 0.07f * press;
        float l = dx(k.x), r = dx(k.x + k.w), cx = (l + r) / 2, cy = k.cy();
        float gx = 2.6f * dp, gy = 4 * dp;
        float hw = ((r - l) / 2 - gx) * scale, hh = (k.h / 2 - gy) * scale;
        if (pal.rond) hh = Math.min(hh, (keyW / 2 - gx) * 1.15f * scale);
        rf.set(cx - hw, cy - hh, cx + hw, cy + hh);
        float rad = pal.rond ? Math.min(hh, hw) : Math.min(prefs.radius * (pal.verre ? 1.7f : 1) * dp, Math.min(hh, hw));
        boolean primary = k.code == Disposition.ENTER || (k.code == Disposition.SHIFT && shift == 2);
        int base = k.special ? pal.keySpecial : pal.key;
        boolean solid = prefs.borders || k.special || k.code == ' ' || press > 0.02f || k.glow > 0.02f;

        if (primary) {
            pAccent.setAlpha((int) (255 * a));
            c.drawRoundRect(rf, rad, rad, pAccent);
            if (press > 0) { pFill.setColor(Palette.alpha(0x44FFFFFF, press * a)); c.drawRoundRect(rf, rad, rad, pFill); }
        } else if (solid) {
            int col = Palette.mix(base, pal.keyPressed, press);
            if (k.code == Disposition.SHIFT) col = Palette.mix(col, pal.accent, 0.22f * shiftAnim);
            if (k.glow > 0) col = Palette.mix(col, pal.accent, 0.5f * k.glow);
            float s = prefs.borders ? 1 : (k.special || k.code == ' ' ? 0.75f : Math.max(press, k.glow));
            if (prefs.borders && press < 0.9f && voile == 0) {
                pFill.setColor(Palette.alpha(pal.shadow, a * (1 - press)));
                rf.offset(0, 1.6f * dp);
                c.drawRoundRect(rf, rad, rad, pFill);
                rf.offset(0, -1.6f * dp);
            }
            if (pal.verre) s *= 0.66f + 0.2f * Math.max(press, k.glow);
            s *= 1 - 0.65f * voile * (1 - Math.max(press, k.glow));
            pFill.setColor(Palette.alpha(col, a * s));
            c.drawRoundRect(rf, rad, rad, pFill);
            if (pal.relief) { // reflet en haut, ombre en bas
                bombe.setScale(1, 2 * hh);
                bombe.postTranslate(0, cy - hh);
                RELIEF[pal.dark ? 0 : 1].setLocalMatrix(bombe);
                pRelief.setShader(RELIEF[pal.dark ? 0 : 1]);
                pRelief.setAlpha((int) (255 * a * s * (1 - 0.8f * press)));
                c.drawRoundRect(rf, rad, rad, pRelief);
                pBord.setColor(Palette.alpha(pal.dark ? 0xFFFFFFFF : 0xFF000000, a * s * 0.1f));
                c.drawRoundRect(rf, rad, rad, pBord);
            }
            if (pal.contour) {
                pBord.setColor(Palette.alpha(pal.text, a * (0.34f + 0.5f * Math.max(press, k.glow))));
                c.drawRoundRect(rf, rad, rad, pBord);
            }
            if (pal.verre) { // arête de verre
                pBord.setColor(Palette.alpha(0xFFFFFFFF, a * (0.13f + 0.45f * Math.max(press, k.glow))));
                c.drawRoundRect(rf, rad, rad, pBord);
            }
        }
        c.save();
        c.scale(scale, scale, cx, cy);
        drawLabel(c, k, cx, cy, l, r, a);
        c.restore();
    }

    private void text(Canvas c, String s, float x, float cy, float size, int color, Typeface tf) {
        pText.setTypeface(tf);
        pText.setTextSize(size);
        pText.setColor(color);
        if (voile > 0) pText.setShadowLayer(3 * dp, 0, 0, Palette.alpha(Palette.contraste(color | 0xFF000000, 0xFF000000) > 4.6 ? 0xFF000000 : 0xFFFFFFFF, 0.8f * (color >>> 24) / 255f)); // lisible sur n'importe quoi
        c.drawText(s, x, cy - (pText.descent() + pText.ascent()) / 2, pText);
    }

    private String icon(Disposition.Key k) {
        switch (k.code) {
            case Disposition.SHIFT: return shift == 2 ? Icones.MAJ_BLOQ : Icones.MAJ;
            case Disposition.DEL: return Icones.EFFACER;
            case Disposition.ENTER: return enterIcon;
            case Disposition.MIC: return Icones.MICRO;
            case Disposition.EMOJI: return Icones.SMILEY;
            case Disposition.T9_NEXT: return Icones.CYCLE;
            case ' ': return disp.rowUnits == 4 ? Icones.ESPACE : null;
            default: return null;
        }
    }

    private void drawLabel(Canvas c, Disposition.Key k, float cx, float cy, float l, float r, float a) {
        int txt = Palette.alpha(k.special || !prefs.borders && k.code != ' ' ? pal.surFond : pal.text, a), dim = Palette.alpha(pal.dim, a);
        Typeface letter = prefs.bold ? tfMedium : tfNormal;
        float gros = paysage() || rowH < 46 * dp ? 1.22f : 1; // touches plus basses : lettres plus grandes en proportion
        float u = Math.min(k.h, keyW * (disp.rowUnits == 4 ? 0.9f : 1.5f));
        String ic = icon(k);
        if (ic != null) {
            int col = txt;
            if (k.code == Disposition.ENTER || k.code == Disposition.SHIFT && shift == 2) col = Palette.alpha(pal.onAccent, a);
            else if (k.code == Disposition.SHIFT) col = Palette.mix(txt, Palette.alpha(pal.accent, a), shiftAnim);
            float size = Math.min(u * 0.44f, 26 * dp);
            if (k.code == Disposition.SHIFT) size *= 1 + 0.12f * (float) Math.sin(shiftAnim * Math.PI);
            Icones.draw(c, ic, cx, cy, size, col, k.code == Disposition.SHIFT && shift > 0, pIcon);
            return;
        }
        if (k.code == ' ') {
            if (pal.verre && spaceLabel.length() > 0) {
                float hw = Math.min((r - l) * 0.2f, 30 * dp);
                pill(c, cx, cy + k.h * 0.1f, hw, 1.2f * dp, txt);
                return;
            }
            text(c, spaceLabel, cx, cy, u * 0.24f, dim, tfNormal);
            // repères : la barre se glisse
            if (prefs.spaceCursor && r - l > 90 * dp) {
                Icones.draw(c, Icones.GAUCHE, l + 15 * dp, cy, 11 * dp, Palette.alpha(dim, 0.55f), false, pIcon);
                Icones.draw(c, Icones.DROITE, r - 15 * dp, cy, 11 * dp, Palette.alpha(dim, 0.55f), false, pIcon);
            }
            return;
        }
        String s = k.label;
        boolean caps = shift > 0;
        if (disp.name.equals("t9") && k.hint != null) {
            if (caps && k.code != Disposition.T9_PUNCT) s = s.toUpperCase(Locale.FRENCH);
            text(c, s, cx, cy + k.h * 0.10f, u * 0.32f * gros, txt, letter);
            text(c, k.hint, cx, cy - k.h * 0.25f, u * 0.19f * gros, dim, tfMedium);
            return;
        }
        if (k.isLetter() && s.length() == 1) {
            text(c, caps ? s.toUpperCase(Locale.FRENCH) : s, cx, cy, u * 0.43f * gros, txt, letter);
        } else if (s.length() > 1) {
            text(c, s, cx, cy, u * 0.27f * gros, txt, tfMedium);
            if (k.code == Disposition.SYM) Icones.draw(c, Icones.REGLAGES, r - (pal.rond ? 7 : 11.5f) * dp, k.y + Math.min((pal.rond ? 8 : 12.5f) * dp, k.h * 0.27f), 9.5f * dp, dim, false, pIcon);
        } else text(c, s, cx, cy, u * 0.41f * gros, txt, letter);
        if (k.hint != null) text(c, k.hint, r - (pal.rond ? 5 : 8.5f) * dp, k.y + Math.min((pal.rond ? 8.5f : 12.5f) * dp, k.h * 0.27f), Math.min(u * 0.19f * gros * 1.1f, 11 * dp), dim, tfNormal);
    }

    /** Position (0, 1, 2) → indice de la suggestion, -1 si vide. */
    private int slotToIndex(int slot) {
        if (slot > 2) return -1; // le micro
        int n = Math.min(3, sugg.size());
        if (n == 1) return slot == 1 ? 0 : -1;
        if (n == 2) return slot == 1 ? 0 : (slot == 2 ? 1 : -1);
        return slot < n ? slot : -1;
    }

    /** Place des propositions : le micro reste toujours à droite. */
    private float suggW() { return getWidth() - 46 * dp; }

    private int slotAt(float x) { return x >= suggW() ? 3 : Math.max(0, Math.min(2, (int) (x / (suggW() / 3)))); }

    /** Texte centré sur plusieurs lignes ; s'il est trop long, on garde la fin. */
    private void paragraphe(Canvas c, String s, float cx, float cy, float max, int lignes, float size, int color) {
        pText.setTypeface(tfMedium);
        pText.setTextSize(size);
        List<String> l = new ArrayList<>();
        for (String m : s.split(" ")) {
            int d = l.size() - 1;
            if (d >= 0 && pText.measureText(l.get(d) + " " + m) <= max) l.set(d, l.get(d) + " " + m);
            else l.add(ellipsize(m, max, false));
        }
        if (l.size() > lignes) {
            l = l.subList(l.size() - lignes, l.size());
            l.set(0, ellipsize("…" + l.get(0), max, false));
        }
        for (int i = 0; i < l.size(); i++) text(c, l.get(i), cx, cy + (i - (l.size() - 1) / 2f) * size * 1.3f, size, color, tfMedium);
    }

    /** Écran couché : outils sur deux rangées, propositions empilées avec le micro dessous. */
    private int caseBande(float x, float y) {
        if (!cote) return sugg.isEmpty() ? Math.max(0, Math.min(TOOLS.length - 1, (int) (x / (getWidth() / (float) TOOLS.length)))) : slotAt(x);
        float H = getHeight(), t = Math.max(0, Math.min(0.999f, (x - bx0) / (bx1 - bx0)));
        if (sugg.isEmpty()) return y < H / 2 ? (int) (t * 3) : 3 + (int) (t * 3);
        return Math.max(0, Math.min(3, (int) (y / H * 4)));
    }

    private boolean drawCote(Canvas c, long n, boolean anim) {
        float w = bx1 - bx0, cx = (bx0 + bx1) / 2, H = getHeight(), cy = H / 2;
        boolean more = false;
        String msg = mode == M_DELW ? delWords == 0 ? "Relâchez pour annuler" : "Effacer " + delWords + (delWords > 1 ? " mots" : " mot")
                : n < stripMsgUntil ? stripMsg : null;
        if (msg != null) {
            paragraphe(c, msg, cx, dictating ? H * 0.4f : cy, w - 12 * dp, dictating ? 3 : 5, 15 * dp, pal.surFond);
            return false;
        }
        if (live != null) {
            float t = anim ? (n - liveTime) / 130f : 1, s = 0.9f + 0.1f * spring(t);
            pText.setTypeface(tfMedium);
            pText.setTextSize(21 * dp);
            float size = 21 * dp * Math.min(1, (w - 30 * dp) / pText.measureText(live));
            pText.setTextSize(size);
            pill(c, cx, cy, (pText.measureText(live) / 2 + 15 * dp) * s, 20 * dp * s, Palette.alpha(pal.accent, 0.20f));
            text(c, live, cx, cy, size * s, pal.surFond, tfMedium);
            return t < 1;
        }
        if (sugg.isEmpty()) {
            if (dictating) {
                drawOndes(c, n, H * 0.14f, cx - 9 * dp);
                paragraphe(c, dictText.isEmpty() ? "Je vous écoute… vous pouvez taper" : dictText, cx, H * 0.47f, w - 12 * dp, 3, 14.5f * dp, dictText.isEmpty() ? pal.dim : pal.surFond);
                return false;
            }
            for (int i = 0; i < TOOLS.length; i++) {
                float t = anim ? (n - toolsTime - i * 18) / 200f : 1;
                if (t < 1) more = true;
                int nb = 3;
                outil(c, i, bx0 + w * ((i < 3 ? i : i - 3) + 0.5f) / nb, i < 3 ? H * 0.28f : H * 0.72f, t);
            }
            return more;
        }
        float h = H / 4;
        if (!dictating) {
            if (pressedSlot == 3) pill(c, cx, h * 3.5f, 24 * dp, 16 * dp, Palette.alpha(pal.accent, 0.14f));
            Icones.draw(c, Icones.MICRO, cx, h * 3.5f, 20 * dp, pal.dim, false, pIcon);
        }
        for (int slot = 0; slot < 3; slot++) {
            int i = slotToIndex(slot);
            if (i < 0) continue;
            float t = anim ? (n - slotTime[slot]) / 150f : 1, e = easeOut(t), y = h * (slot + 0.5f);
            if (t < 1) more = true;
            boolean b = i == suggBold;
            pText.setTypeface(b ? tfMedium : tfNormal);
            pText.setTextSize(18 * dp);
            // un mot long rétrécit un peu avant d'être coupé
            float size = 18 * dp * Math.max(0.75f, Math.min(1, (w - 22 * dp) / pText.measureText(sugg.get(i))));
            pText.setTextSize(size);
            String s = ellipsize(sugg.get(i), w - 22 * dp, false);
            float hw = Math.min(w / 2, pText.measureText(s) / 2 + 16 * dp), hh = Math.min(18 * dp, h / 2 - dp);
            if (b) pill(c, cx, y, hw * (0.92f + 0.08f * e), hh, Palette.alpha(pal.accent, pressedSlot == slot ? 0.38f : 0.20f));
            else if (pressedSlot == slot) pill(c, cx, y, w / 2, hh, Palette.alpha(pal.dim, 0.22f));
            text(c, s, cx, y + (1 - e) * 4 * dp, size, Palette.alpha(b ? pal.surFond : pal.dim, 0.35f + 0.65f * e), b ? tfMedium : tfNormal);
        }
        return more;
    }

    /** Demi-hauteur des pastilles de la barre du haut. */
    private float demi() { return Math.min(16 * dp, stripH / 2 - dp); }

    private void outil(Canvas c, int i, float x, float cy, float t) {
        boolean on = TOOLS[i] == Disposition.ONEHAND && prefs.oneHand && !volant || TOOLS[i] == FORME && !prefs.forme.equals("normal") || TOOLS[i] == Disposition.T9 && disp.name.equals("t9");
        float s = 0.7f + 0.3f * spring(t);
        if (on || pressedSlot == i) pill(c, x, cy, Math.min(24 * dp, getWidth() / 13f), cote ? 16 * dp : demi(), Palette.alpha(pal.accent, on ? 0.24f : 0.14f));
        Icones.draw(c, TOOL_I[i], x, cy, 21 * dp * s, Palette.alpha(on ? pal.accent : pal.dim, clamp(t * 1.5f)), false, pIcon);
        if (i == 0 && badge) {
            pFill.setColor(pal.bg1);
            c.drawCircle(x + 10 * dp, cy - 8 * dp, 5.5f * dp, pFill);
            pFill.setColor(pal.accent2);
            c.drawCircle(x + 10 * dp, cy - 8 * dp, 3.8f * dp, pFill);
        }
    }

    private boolean drawStrip(Canvas c, long n, boolean anim) {
        if (cote) return drawCote(c, n, anim);
        float W = getWidth(), cy = stripH / 2 + dp;
        boolean more = false;
        String msg = null, ic = null;
        if (mode == M_DELW) {
            msg = delWords == 0 ? "Relâchez pour annuler" : "Effacer " + delWords + (delWords > 1 ? " mots" : " mot");
            ic = Icones.EFFACER;
        } else if (n < stripMsgUntil && stripMsg != null) msg = stripMsg;
        else if (dictating && live == null && sugg.isEmpty()) {
            drawOndes(c, n, cy, 13 * dp);
            pText.setTypeface(tfMedium);
            pText.setTextSize(15 * dp);
            String m = ellipsize(dictText.isEmpty() ? "Je vous écoute… vous pouvez taper" : dictText, W - 100 * dp, true);
            text(c, m, W / 2 - 6 * dp, cy, 15 * dp, dictText.isEmpty() ? pal.dim : pal.surFond, tfMedium);
            return false;
        }
        if (msg != null) {
            pText.setTypeface(tfMedium);
            pText.setTextSize(15 * dp);
            String m = ellipsize(msg, W - 70 * dp, true);
            float tw = pText.measureText(m);
            text(c, m, W / 2 + (ic != null ? 12 * dp : 0), cy, 15 * dp, pal.surFond, tfMedium);
            if (ic != null) Icones.draw(c, ic, W / 2 - tw / 2 - 8 * dp, cy, 19 * dp, pal.accent, false, pIcon);
            return false;
        }
        if (live != null) {
            // mot deviné pendant le geste
            float t = anim ? (n - liveTime) / 130f : 1;
            if (t < 1) more = true;
            pText.setTypeface(tfMedium);
            pText.setTextSize(18 * dp);
            float tw = Math.min(W - 40 * dp, pText.measureText(live));
            float s = 0.9f + 0.1f * spring(t);
            pill(c, W / 2, cy, (tw / 2 + 18 * dp) * s, Math.min(17 * dp, demi()) * s, Palette.alpha(pal.accent, 0.20f));
            text(c, live, W / 2, cy, 18 * dp * s, pal.surFond, tfMedium);
            return more;
        }
        if (sugg.isEmpty()) {
            float cw = W / TOOLS.length;
            for (int i = 0; i < TOOLS.length; i++) {
                float t = anim ? (n - toolsTime - i * 18) / 200f : 1;
                if (t < 1) more = true;
                outil(c, i, cw * i + cw / 2, cy, t);
            }
            return more;
        }
        float cw = suggW() / 3;
        if (pressedSlot == 3 && !dictating) pill(c, W - 25 * dp, cy, 19 * dp, demi(), Palette.alpha(pal.accent, 0.14f));
        if (!dictating) Icones.draw(c, Icones.MICRO, W - 25 * dp, cy, 20 * dp, pal.dim, false, pIcon);
        for (int slot = 0; slot < 3; slot++) {
            int i = slotToIndex(slot);
            if (i < 0) continue;
            float t = anim ? (n - slotTime[slot]) / 150f : 1;
            if (t < 1) more = true;
            float e = easeOut(t), x = cw * slot + cw / 2;
            boolean b = i == suggBold;
            pText.setTypeface(b ? tfMedium : tfNormal);
            // clavier étroit : le mot rétrécit avant d'être coupé
            float marge = cw < 90 * dp ? 10 * dp : 26 * dp, size = 16.5f * dp;
            pText.setTextSize(size);
            size *= Math.max(0.74f, Math.min(1, (cw - marge) / pText.measureText(sugg.get(i))));
            pText.setTextSize(size);
            String s = ellipsize(sugg.get(i), cw - marge, false);
            float tw = pText.measureText(s);
            if (b) pill(c, x, cy, Math.min(cw / 2 - 3 * dp, tw / 2 + 14 * dp) * (0.92f + 0.08f * e), demi(), Palette.alpha(pal.accent, pressedSlot == slot ? 0.38f : 0.20f));
            else if (pressedSlot == slot) pill(c, x, cy, cw / 2 - 3 * dp, demi(), Palette.alpha(pal.dim, 0.22f));
            text(c, s, x, cy + (1 - e) * 5 * dp, size, Palette.alpha(b ? pal.surFond : pal.dim, 0.35f + 0.65f * e), b ? tfMedium : tfNormal);
        }
        return more;
    }

    private void pill(Canvas c, float cx, float cy, float hw, float hh, int color) {
        pFill.setColor(color);
        rf.set(cx - hw, cy - hh, cx + hw, cy + hh);
        c.drawRoundRect(rf, hh, hh, pFill);
    }

    /** Raccourcit au début (dictée : on garde la fin) ou à la fin. */
    private String ellipsize(String s, float max, boolean keepEnd) {
        if (pText.measureText(s) <= max) return s;
        while (s.length() > 1 && pText.measureText(s + "…") > max) s = keepEnd ? s.substring(1) : s.substring(0, s.length() - 1);
        return keepEnd ? "…" + s : s + "…";
    }

    private float[] panelBox() {
        if (cote) return prefs.oneHandRight ? new float[]{0, 58 * dp} : new float[]{getWidth() - 58 * dp, getWidth()};
        float left = prefs.oneHandRight ? 0 : areaX + areaW, right = prefs.oneHandRight ? areaX : getWidth();
        return new float[]{left, right};
    }

    private void drawPanel(Canvas c) {
        float[] b = panelBox();
        float w = b[1] - b[0];
        if (w < 26 * dp) return;
        float cx = (b[0] + b[1]) / 2, top = stripH, h = getHeight() - top;
        float r = Math.min(w * 0.36f, 21 * dp);
        for (int i = 0; i < 2; i++) {
            float y = top + h * (i == 0 ? 0.32f : 0.68f);
            pFill.setColor(Palette.alpha(pal.keySpecial, 0.85f));
            c.drawCircle(cx, y, r, pFill);
            Icones.draw(c, i == 1 ? Icones.AGRANDIR : (prefs.oneHandRight ? Icones.GAUCHE : Icones.DROITE), cx, y, r * 1.0f, pal.dim, false, pIcon);
        }
    }

    // ---- trace du swipe

    private void trailPoint(float x, float y) {
        if (!prefs.trail) return;
        if (tn > 0) {
            float ddx = x - tx[tn - 1], ddy = y - ty[tn - 1];
            if (ddx * ddx + ddy * ddy < 9 * dp * dp / 4) return;
            // léger lissage : la trace suit le doigt sans trembler
            x = tx[tn - 1] + ddx * 0.8f;
            y = ty[tn - 1] + ddy * 0.8f;
        }
        if (tn == tx.length) {
            tx = java.util.Arrays.copyOf(tx, tn * 2);
            ty = java.util.Arrays.copyOf(ty, tn * 2);
            tt = java.util.Arrays.copyOf(tt, tn * 2);
        }
        tx[tn] = x; ty[tn] = y; tt[tn] = now();
        tn++;
    }

    private boolean drawTrail(Canvas c, long n) {
        if (tn == 0) return false;
        int life = animer() ? TRAIL_LIFE : (mode == M_SWIPE ? 1 << 20 : 0);
        int s = 0;
        while (s < tn && n - tt[s] > life) s++;
        if (s >= tn - 1) { if (mode != M_SWIPE) tn = 0; return mode == M_SWIPE; }
        pFill.setShader(new LinearGradient(tx[s], ty[s], tx[tn - 1] + 1, ty[tn - 1] + 1, pal.accent2, pal.accent, Shader.TileMode.CLAMP));
        float fade = mode == M_SWIPE ? 1 : clamp(1 - (n - tt[tn - 1]) / (float) Math.max(1, life));
        for (int pass = 0; pass < 2; pass++) {
            buildRibbon(s, n, life, pass == 0 ? 10 * dp : 3.4f * dp);
            pFill.setAlpha((int) ((pass == 0 ? 55 : 215) * fade));
            c.drawPath(ribbon, pFill);
        }
        pFill.setShader(null);
        pFill.setAlpha(255);
        if (mode == M_SWIPE) {
            pFill.setColor(Palette.alpha(pal.accent, 0.30f));
            c.drawCircle(tx[tn - 1], ty[tn - 1], 13 * dp, pFill);
            pFill.setColor(pal.accent);
            c.drawCircle(tx[tn - 1], ty[tn - 1], 5.5f * dp, pFill);
        }
        return true;
    }

    /** Ruban effilé le long de la trace (un seul contour : pas de « perles » en transparence). */
    private void buildRibbon(int s, long n, int life, float half) {
        ribbon.rewind();
        int m = tn - s;
        float[] lx = new float[m], ly = new float[m], rx = new float[m], ry = new float[m];
        for (int i = 0; i < m; i++) {
            int k = s + i, a = Math.max(s, k - 1), b = Math.min(tn - 1, k + 1);
            float vx = tx[b] - tx[a], vy = ty[b] - ty[a];
            float len = (float) Math.max(0.001, Math.hypot(vx, vy));
            float t = clamp(1 - (n - tt[k]) / (float) life);
            float w = half * (0.12f + 0.88f * t) * Math.min(1, (i + 1) / 4f);
            lx[i] = tx[k] - vy / len * w; ly[i] = ty[k] + vx / len * w;
            rx[i] = tx[k] + vy / len * w; ry[i] = ty[k] - vx / len * w;
        }
        ribbon.moveTo(lx[0], ly[0]);
        for (int i = 1; i < m; i++) ribbon.quadTo(lx[i - 1], ly[i - 1], (lx[i - 1] + lx[i]) / 2, (ly[i - 1] + ly[i]) / 2);
        ribbon.lineTo(lx[m - 1], ly[m - 1]);
        ribbon.lineTo(rx[m - 1], ry[m - 1]);
        for (int i = m - 2; i >= 0; i--) ribbon.quadTo(rx[i + 1], ry[i + 1], (rx[i + 1] + rx[i]) / 2, (ry[i + 1] + ry[i]) / 2);
        ribbon.close();
    }

    // ---- bulle de la touche

    private boolean drawBubble(Canvas c, long n, boolean anim) {
        Disposition.Key k = bubble;
        if (k == null || !prefs.preview || cote && k.y < k.h * 0.5f) return false; // rien au-dessus : elle serait sous le doigt
        boolean held = mode == M_PRESS && k == downKey;
        // reste visible un instant : une frappe rapide se voit quand même
        float out = held ? 0 : (n - Math.max(bubbleEnd, bubbleTime + 60)) / (anim ? 110f : 40f);
        if (out >= 1) { bubble = null; return false; }
        out = clamp(out);
        float in = anim ? spring((n - bubbleTime) / 120f) : 1;
        float s = (0.55f + 0.45f * in) * (1 - 0.15f * out), a = 1 - out;
        float w = Math.max(k.w * 1.2f, 40 * dp) * s, h = k.h * 1.02f * s;
        float cx = Math.max(w / 2 + dp, Math.min(getWidth() - w / 2 - dp, k.cx()));
        float bottom = Math.max(k.y + 2 * dp, k.h * 1.02f + dp);
        rf.set(cx - w / 2, bottom - h, cx + w / 2, bottom);
        float r = Math.min(h / 2, (prefs.radius + 4) * dp);
        shadow(c, r, a);
        pFill.setColor(Palette.alpha(Palette.mix(pal.keyPressed, pal.accent, 0.12f), a));
        c.drawRoundRect(rf, r, r, pFill);
        String l = shift > 0 && k.isLetter() ? k.label.toUpperCase(Locale.FRENCH) : k.label;
        text(c, l, cx, bottom - h / 2, h * 0.52f, Palette.alpha(pal.text, a), tfMedium);
        return !held || in < 1 || n - bubbleTime < 130;
    }

    /** Au-dessus de la touche effacer, pendant le glissé vers le haut. */
    private void drawEfface(Canvas c, long n) {
        float a = clamp((n - effDebut) / 120f), w = 150 * dp, h = 40 * dp;
        float bottom = Math.max(downKey.y - 5 * dp, h + 2 * dp), y = bottom - h;
        float x = Math.max(6 * dp, Math.min(getWidth() - w - 6 * dp, downKey.cx() - w / 2));
        if (cote && downKey.y < h) x = downKey.x > w + 10 * dp ? downKey.x - w - 8 * dp : downKey.x + downKey.w + 8 * dp;
        rf.set(x, y, x + w, bottom);
        shadow(c, 14 * dp, a);
        pFill.setColor(Palette.alpha(effArme ? 0xFFD93B45 : Palette.mix(pal.key, pal.keyPressed, 0.25f), a));
        c.drawRoundRect(rf, 14 * dp, 14 * dp, pFill);
        text(c, effArme ? "Tout effacer" : "Annuler", x + w / 2, y + h / 2, 15 * dp, Palette.alpha(effArme ? 0xFFFFFFFF : pal.text, a), tfMedium);
    }

    /** Ombre douce sous rf. */
    private void shadow(Canvas c, float r, float a) {
        for (int i = 3; i >= 1; i--) {
            pFill.setColor(Palette.alpha(0x1C000000, a));
            float d = i * 1.7f * dp;
            c.drawRoundRect(rf.left - d, rf.top - d + 2 * dp, rf.right + d, rf.bottom + d + 2 * dp, r + d, r + d, pFill);
        }
    }

    private boolean drawPopup(Canvas c, long n, boolean anim) {
        if (popAlts == null) return false;
        float t = anim ? (n - popTime) / 150f : 1, s = 0.7f + 0.3f * spring(t);
        float h = keyH * 0.98f, r = Math.min(h / 2, (prefs.radius + 5) * dp), total = popCell * popAlts.length;
        c.save();
        c.scale(s, s, downKey == null ? popX : downKey.cx(), popY + h);
        rf.set(popX, popY, popX + total, popY + h);
        shadow(c, r, clamp(t * 2));
        pFill.setColor(Palette.mix(pal.key, pal.accent, pal.dark ? 0.08f : 0.03f));
        c.drawRoundRect(rf, r, r, pFill);
        for (int i = 0; i < popAlts.length; i++) {
            float x = popX + (popRev ? popAlts.length - 1 - i : i) * popCell;
            boolean sel = i == popSel;
            if (sel) {
                pAccent.setAlpha(255);
                rf.set(x + 3 * dp, popY + 3 * dp, x + popCell - 3 * dp, popY + h - 3 * dp);
                c.drawRoundRect(rf, r - 3 * dp, r - 3 * dp, pAccent);
            }
            String l = popAlts[i];
            if (shift > 0 && l.length() == 1 && Character.isLetter(l.charAt(0)) && !l.equals("ß")) l = l.toUpperCase(Locale.FRENCH);
            text(c, l, x + popCell / 2, popY + h / 2, h * (sel ? 0.46f : 0.40f), sel ? pal.onAccent : pal.text, tfMedium);
        }
        c.restore();
        return t < 1;
    }

    /** Dictée en cours : micro allumé à droite, il bat avec la voix. Les touches restent libres. */
    private void drawMicro(Canvas c, long n, float cy, boolean anim) {
        float cx = cote ? (bx0 + bx1) / 2 : getWidth() - 25 * dp, r = (cote ? 14 * dp : Math.min(14 * dp, stripH / 2 - 4 * dp)) * (anim ? spring((n - dictTime) / 300f) : 1);
        for (int i = 2; i >= 1; i--) {
            pFill.setColor(Palette.alpha(pal.accent, 0.18f));
            c.drawCircle(cx, cy, r + i * (1 + 3 * level) * dp, pFill);
        }
        pFill.setColor(pal.accent);
        c.drawCircle(cx, cy, r, pFill);
        Icones.draw(c, Icones.MICRO, cx, cy, 17 * dp, pal.onAccent, false, pIcon);
    }

    /** Petites barres sonores à gauche. */
    private void drawOndes(Canvas c, long n, float cy, float x0) {
        float t = n / 1000f;
        for (int i = 0; i < 4; i++) {
            float wave = 0.5f + 0.5f * (float) Math.sin(t * 7.5f - i * 1.1f) * (float) Math.sin(t * 3.1f + i * 0.7f);
            float hh = (2 + (2 + 11 * level) * wave) * dp, x = x0 + 6 * i * dp;
            pFill.setColor(Palette.mix(pal.accent, pal.accent2, i / 3f));
            c.drawRoundRect(x - 1.5f * dp, cy - hh, x + 1.5f * dp, cy + hh, 1.5f * dp, 1.5f * dp, pFill);
        }
    }

    // ---------------------------------------------------------------- gestes

    private void feedback() {
        if (pulse != null) pulse.run();
        if (prefs.vibrate > 0 && vib != null) {
            try {
                vib.vibrate(VibrationEffect.createOneShot(prefs.vibrate, VibrationEffect.DEFAULT_AMPLITUDE));
            } catch (Exception ignored) {
                // pas de vibreur
            }
        }
        if (prefs.sound && audio != null) audio.playSoundEffect(AudioManager.FX_KEYPRESS_STANDARD, 0.4f);
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        if (disp == null || listener == null) return true;
        int action = e.getActionMasked(), idx = e.getActionIndex();
        switch (action) {
            case MotionEvent.ACTION_DOWN:
            case MotionEvent.ACTION_POINTER_DOWN:
                if (action == MotionEvent.ACTION_DOWN) { attenteId = -1; if (activeId != -1) { cancelTimers(); reset(); } }
                if (activeId != -1) {
                    if (mode == M_SWIPE && attenteId == -1 && !dansBande(e.getX(idx), e.getY(idx)) && e.getY(idx) >= (cote ? 0 : stripH) && !frappeGlissee()) {
                        // l'autre pouce commence déjà : son geste est gardé, un simple contact est ignoré
                        attenteId = e.getPointerId(idx);
                        attente.clear();
                        attente.add(new float[]{e.getX(idx), e.getY(idx)});
                        return true;
                    }
                    // l'autre pouce tape déjà : ce que faisait le premier n'était qu'une touche un peu longue ou un peu glissée
                    if (mode == M_POPUP) {
                        int n = popSel;
                        String s = popChoisi && n >= 0 ? popAlts[n] : null;
                        boolean rien = popChoisi && n < 0;
                        Disposition.Key k = downKey;
                        float x = downX - corrX, y = downY - corrY;
                        cancelTimers();
                        reset();
                        if (s != null) listener.onText(s); else if (!rien) frapper(k, x, y);
                        start(e.getPointerId(idx), e.getX(idx), e.getY(idx));
                        return true;
                    }
                    if (mode == M_PRESS && repeating || mode == M_CURSOR) {
                        Disposition.Key k = mode == M_CURSOR && !curseurParti ? downKey : null;
                        float x = downX - corrX, y = downY - corrY;
                        cancelTimers();
                        reset();
                        if (k != null) frapper(k, x, y);
                        start(e.getPointerId(idx), e.getX(idx), e.getY(idx));
                        return true;
                    }
                    if (mode != M_PRESS && !(mode == M_SWIPE && frappeGlissee())) { // geste en cours : doigt de trop ignoré
                        if (journal != null) journal.accept("doigt de trop mode " + mode + " en " + lieu(e.getX(idx), e.getY(idx)));
                        return true;
                    }
                    // frappe rapide à deux pouces : on valide la touche précédente tout de suite
                    cancelTimers();
                    Disposition.Key k = downKey;
                    float x = downX - corrX, y = downY - corrY;
                    reset();
                    live = null;
                    frapper(k, x, y);
                }
                start(e.getPointerId(idx), e.getX(idx), e.getY(idx));
                break;
            case MotionEvent.ACTION_MOVE: {
                int a = attenteId == -1 ? -1 : e.findPointerIndex(attenteId);
                if (a >= 0) {
                    for (int h = 0; h < e.getHistorySize(); h++) attente.add(new float[]{e.getHistoricalX(a, h), e.getHistoricalY(a, h)});
                    attente.add(new float[]{e.getX(a), e.getY(a)});
                    float[] o = attente.get(0);
                    if (Math.hypot(e.getX(a) - o[0], e.getY(a) - o[1]) > 1.2f * keyW) {
                        // vrai second geste : le premier mot est fini
                        int q = e.findPointerIndex(activeId);
                        if (q >= 0) up(e.getX(q), e.getY(q));
                        relais();
                        break;
                    }
                }
                int p = e.findPointerIndex(activeId);
                if (p < 0) break;
                // points intermédiaires pour un tracé fluide
                for (int h = 0; h < e.getHistorySize(); h++) move(e.getHistoricalX(p, h), e.getHistoricalY(p, h));
                move(e.getX(p), e.getY(p));
                if (mode == M_SWIPE && pulse != null) pulse.run();
                liveWord();
                break;
            }
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_POINTER_UP:
                if (e.getPointerId(idx) == attenteId) attenteId = -1;
                else if (e.getPointerId(idx) == activeId) {
                    up(e.getX(idx), e.getY(idx));
                    if (attenteId != -1) relais();
                }
                break;
            case MotionEvent.ACTION_CANCEL:
                if (journal != null) journal.accept("annulé par le téléphone mode " + mode + " en " + lieu(downX, downY) + ", " + trailN + " points");
                cancelTimers();
                attenteId = -1;
                reset();
                live = null;
                invalidate();
                break;
        }
        return true;
    }

    /** Entraînement seulement : dit pourquoi un geste n'a pas compté. */
    java.util.function.Consumer<String> journal;

    private String lieu(float x, float y) { return Math.round(100 * x / getWidth()) + "%," + Math.round(100 * y / getHeight()) + "%"; }

    private int attenteId = -1;
    private final ArrayList<float[]> attente = new ArrayList<>();

    /** Le second doigt prend la suite, avec tout ce qu'il a déjà tracé. */
    private void relais() {
        int id = attenteId;
        attenteId = -1;
        float[] o = attente.get(0);
        start(id, o[0], o[1]);
        for (int i = 1; i < attente.size() && mode != M_NONE; i++) move(attente.get(i)[0], attente.get(i)[1]);
    }

    private void frapper(Disposition.Key k, float x, float y) {
        if (k.isLetter() || t9Letters(k)) finFrappe = now();
        listener.onKey(k, logique(x, y), y);
    }

    /** Le doigt a dérapé sur sa touche sans aller jusqu'à la suivante : c'est une frappe, pas un mot glissé. */
    private boolean frappeGlissee() {
        return etendue < (disp.rowUnits == 4 ? enFrappe ? 0.8f : 0.6f : enFrappe ? 0.95f : 0.7f) * keyW;
    }

    private void cancelTimers() {
        removeCallbacks(longPress);
        removeCallbacks(repeat);
    }

    private void start(int id, float x, float y) {
        activeId = id;
        downX = x;
        downY = y;
        trailN = 0;
        repeating = false;
        etendue = 0;
        enFrappe = now() - finFrappe < 350;
        invalidate();
        if (dansBande(x, y)) {
            mode = M_STRIP;
            pressedSlot = caseBande(x, y);
            return;
        }
        if (reduced() && (cote ? x >= panelBox()[0] && x < panelBox()[1] : x < areaX - 2 * dp || x > areaX + areaW + 2 * dp)) { mode = M_PANEL; return; }
        corriger(logique(x, y));
        downKey = keyAt(x - corrX, y - corrY);
        if (downKey == null) { mode = M_NONE; return; }
        mode = M_PRESS;
        pageX = x;
        pageY = y;
        if (!downKey.special && downKey.code != ' ' && disp.rowUnits == 10) { bubble = downKey; bubbleTime = now(); bubbleEnd = 0; }
        feedback();
        addTrail(x, y);
        // en pleine frappe, une touche tenue un peu trop n'est pas un appui long
        long delai = downKey.code == Disposition.DEL ? 380 : enFrappe ? Math.round(prefs.longPress * 1.35) : prefs.longPress;
        appuiPrevu = now() + delai;
        postDelayed(longPress, delai);
    }

    private boolean t9Letters(Disposition.Key k) { return disp.name.equals("t9") && k.code >= '2' && k.code <= '9'; }

    private boolean canSwipe() {
        return prefs.swipe && disp.letters && (disp.rowUnits == 10 && downKey.isLetter() || t9Letters(downKey));
    }

    private void move(float x, float y) {
        float ddx = x - downX, d = (float) Math.hypot(ddx, y - downY);
        etendue = Math.max(etendue, d);
        switch (mode) {
            case M_PRESS:
                if (downKey.code == Disposition.DEL && prefs.effaceHaut && downY - y > 0.7f * keyH && downY - y > 1.2f * Math.abs(ddx)) {
                    if (!repeating) effPossible = listener.onEffacerDebut();
                    cancelTimers();
                    mode = effPossible ? M_DELALL : M_DONE;
                    effArme = effPossible;
                    effDebut = now();
                    if (effPossible) feedback();
                    invalidate();
                    return;
                }
                if (repeating) return;
                addTrail(x, y);
                if (downKey.code == ' ' && prefs.spaceCursor && Math.abs(ddx) > (enFrappe ? 1f : 0.6f) * keyW) {
                    cancelTimers();
                    mode = M_CURSOR;
                    cursorRef = downX + Math.signum(ddx) * (enFrappe ? 0.7f : 0.3f) * keyW;
                    curseurParti = false;
                    move(x, y);
                } else if (downKey.code == Disposition.DEL && prefs.delSwipe && ddx < -0.8f * keyW) {
                    cancelTimers();
                    mode = M_DELW;
                    move(x, y);
                } else if (d > (disp.rowUnits == 4 ? 0.42f : 0.55f) * keyW && canSwipe()) {
                    cancelTimers();
                    mode = M_SWIPE;
                    bubbleEnd = now();
                    tn = 0;
                    for (int i = 0; i < trailN; i++) trailPoint(trail[2 * i], trail[2 * i + 1]);
                    downKey.glow = 1;
                }
                invalidate();
                break;
            case M_SWIPE: {
                addTrail(x, y);
                trailPoint(x, y);
                Disposition.Key k = y < stripH && !cote ? null : keyAt(x, y);
                if (k != null && (k.isLetter() || t9Letters(k))) k.glow = Math.max(k.glow, 1 - 0.8f * clamp((float) Math.hypot((x - k.cx()) / k.w, (y - k.cy()) / k.h) * 1.6f));
                invalidate();
                break;
            }
            case M_POPUP: {
                int s = (int) Math.floor((x + popShift - popX) / popCell);
                s = Math.max(0, Math.min(popAlts.length - 1, s));
                if (popRev) s = popAlts.length - 1 - s;
                if (y > downY + keyH * 1.5f) s = -1; // glisser vers le bas = annuler
                if (s != popSel) { popSel = s; popChoisi = true; invalidate(); }
                break;
            }
            case M_CURSOR: {
                float step = 0.42f * keyW;
                int steps = (int) ((x - cursorRef) / step);
                if (steps != 0) {
                    listener.onCursor(steps);
                    curseurParti = true;
                    cursorRef += steps * step;
                }
                break;
            }
            case M_DELALL: {
                boolean arme = downY - y > 0.45f * keyH; // redescendre annule
                if (arme != effArme) { effArme = arme; feedback(); invalidate(); }
                break;
            }
            case M_DELW: {
                int n = Math.max(1, 1 + (int) ((-ddx - 0.8f * keyW) / (0.9f * keyW)));
                if (ddx > -0.5f * keyW) n = 0;
                if (n != delWords) { delWords = n; feedback(); invalidate(); }
                break;
            }
        }
    }

    /** Devine le mot pendant le geste (au plus ~14 fois par seconde). */
    private void liveWord() {
        if (mode != M_SWIPE || !prefs.live || trailN < 6) return;
        long n = now();
        if (n - lastLive < 70) return;
        lastLive = n;
        String w = listener.onSwipeLive(logique(trail, trailN), trailN);
        if (w != null && !w.equals(live)) { live = w; liveTime = n; invalidate(); }
    }

    private void addTrail(float x, float y) {
        if (trailN > 0) {
            float lx = trail[2 * trailN - 2], ly = trail[2 * trailN - 1];
            if (Math.abs(x - lx) + Math.abs(y - ly) < 2 * dp) return;
        }
        if (2 * trailN + 2 > trail.length) trail = java.util.Arrays.copyOf(trail, trail.length * 2);
        trail[2 * trailN] = x;
        trail[2 * trailN + 1] = y;
        trailN++;
    }

    private void up(float x, float y) {
        cancelTimers();
        int m = mode;
        Disposition.Key k = downKey;
        float x0 = downX, y0 = downY;
        float[] pts = null;
        if (m == M_SWIPE) {
            addTrail(x, y);
            pts = java.util.Arrays.copyOf(trail, 2 * trailN);
        }
        int n = trailN;
        boolean derape = m == M_SWIPE && frappeGlissee();
        String[] alts = popAlts;
        int sel = popSel, dw = delWords;
        boolean rep = repeating, tout = effArme;
        reset();
        live = null;
        invalidate();
        switch (m) {
            case M_PRESS:
                if (!rep && k != null) frapper(k, x0 - corrX, y0 - corrY);
                break;
            case M_SWIPE:
                if (n >= 3 && !derape) listener.onSwipe(logique(pts, n), n);
                else if (k != null) frapper(k, x0 - corrX, y0 - corrY);
                break;
            case M_CURSOR:
                if (!curseurParti && k != null) frapper(k, x0 - corrX, y0 - corrY); // à peine glissé : c'est une espace
                break;
            case M_POPUP:
                if (journal != null) journal.accept("appui long en " + lieu(x0, y0));
                if (alts != null && sel >= 0) listener.onText(alts[sel]);
                break;
            case M_DELALL:
                if (tout) listener.onEffacerTout();
                break;
            case M_DELW:
                if (dw > 0) listener.onDeleteWords(dw);
                break;
            case M_STRIP:
                if (journal != null) journal.accept("parti de la barre du haut en " + lieu(x0, y0));
                if (cote ? caseBande(x, y) == caseBande(x0, y0) && x > bx0 - 10 * dp && x < bx1 + 10 * dp : y < stripH + 12 * dp && Math.abs(x - x0) < 40 * dp) stripTap(x0, y0);
                break;
            case M_PANEL:
                listener.onTool(y0 < (stripH + getHeight()) / 2f ? SIDE : EXIT_ONEHAND);
                break;
        }
    }

    private void stripTap(float x, float y) {
        int i = caseBande(x, y);
        if (dictating && (sugg.isEmpty() || i == 3)) { listener.onStopDictation(); return; }
        if (sugg.isEmpty()) {
            pageX = x;
            pageY = cote ? y : 0;
            listener.onTool(TOOLS[i]);
            return;
        }
        if (i == 3) { listener.onTool(Disposition.MIC); return; }
        i = slotToIndex(i);
        if (i >= 0) listener.onSuggestion(i);
    }

    private void reset() {
        if (bubble != null && bubbleEnd == 0) bubbleEnd = now();
        mode = M_NONE;
        activeId = -1;
        downKey = null;
        popAlts = null;
        popSel = -1;
        delWords = 0;
        trailN = 0;
        pressedSlot = -1;
        repeating = false;
        effArme = false;
    }

    private void onLongPressTimer() {
        if (mode != M_PRESS || downKey == null) return;
        if (now() - appuiPrevu > 24) {
            // le téléphone était occupé : le doigt est peut-être déjà levé, on laisse passer ce qui attend
            appuiPrevu = now() + 30;
            postDelayed(longPress, 30);
            return;
        }
        Disposition.Key k = downKey;
        if (k.code == Disposition.DEL) {
            repeating = true;
            effPossible = prefs.effaceHaut && listener.onEffacerDebut();
            invalidate();
            listener.onKey(k, downX, downY);
            postDelayed(repeat, 60);
            return;
        }
        if (k.alts == null || k.alts.length == 0) {
            if (listener.onLongPress(k)) {
                if (downKey == k) mode = M_DONE;
                feedback();
                invalidate();
            }
            return;
        }
        // le premier choix est toujours sous le doigt ; près du bord droit, la rangée s'ouvre vers la gauche
        popAlts = k.alts;
        int n = popAlts.length;
        popCell = Math.min(Math.max(keyW, 36 * dp), (getWidth() - 8 * dp) / n);
        float total = popCell * n, min = 4 * dp, max = getWidth() - total - 4 * dp;
        float right = k.cx() - popCell / 2, left = k.cx() + popCell / 2 - total;
        popRev = right > max && left >= min;
        popX = Math.max(min, Math.min(max, popRev ? left : right));
        popShift = popX + (popRev ? n - 0.5f : 0.5f) * popCell - downX;
        popY = Math.max(2 * dp, k.y - keyH * 0.98f);
        if (cote && k.y < keyH * 0.5f) { // rangée du haut : à côté du doigt, vers le milieu
            popRev = k.cx() > getWidth() / 2f;
            float ecart = Math.max(k.w / 2, 30 * dp) + 4 * dp;
            popX = Math.max(min, Math.min(max, popRev ? k.cx() - ecart - total : k.cx() + ecart));
            popShift = popX + (popRev ? n - 0.5f : 0.5f) * popCell - downX;
        }
        popSel = 0;
        popChoisi = false;
        popTime = now();
        bubble = null;
        mode = M_POPUP;
        feedback();
        invalidate();
    }

    @Override
    protected void onDetachedFromWindow() {
        super.onDetachedFromWindow();
        cancelTimers();
        reset();
    }
}

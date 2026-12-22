package fr.minilauncher;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;
import android.os.SystemClock;
import android.text.TextPaint;
import android.text.TextUtils;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * L'alphabet vertical sur les bords de l'accueil, comme l'index des Contacts.
 *
 * On pose le doigt sur un bord et on le fait glisser de haut en bas : la lettre sous le
 * doigt s'allume et ses applis apparaissent à côté, en direct. On glisse vers l'intérieur
 * jusqu'à l'appli et on lâche. Si on lâche sur l'alphabet, les applis restent affichées et
 * on peut les toucher. En haut : ★ les favoris.
 */
final class AlphaStripView extends View {

    interface Listener {
        void onStripLaunch(AppRepository.AppEntry app, Rect screenBounds);

        void onStripAppMenu(AppRepository.AppEntry app, String group);

        void onStripClosed();

        /** L'alphabet vient de s'ouvrir (l'accueil derrière peut reculer). */
        default void onStripOpened() {
        }
    }

    static final int LEFT = 1, RIGHT = 2;
    private static final String[] LETTERS = {
            "A", "B", "C", "D", "E", "F", "G", "H", "I", "J", "K", "L", "M",
            "N", "O", "P", "Q", "R", "S", "T", "U", "V", "W", "X", "Y", "Z", "#"};

    private static final int PHASE_IDLE = 0;    // rien d'ouvert
    private static final int PHASE_LETTERS = 1; // le doigt parcourt l'alphabet
    private static final int PHASE_APPS = 2;    // le doigt est parti vers les applis
    private static final int PHASE_STICKY = 3;  // doigt levé, les applis restent affichées
    private static final long LONG_PRESS_MS = 550;

    /** Une entrée de l'alphabet : ★, une lettre, # ou un groupe. */
    private static final class Entry {
        final String label;
        final int color; // 0 = lettre ordinaire
        final boolean group;
        final List<AppRepository.AppEntry> apps = new ArrayList<>();

        Entry(String label, int color, boolean group) {
            this.label = label;
            this.color = color;
            this.group = group;
        }

        String shortLabel() {
            return group && label.length() > 2 ? label.substring(0, 2) : label;
        }
    }

    private static final class Cell {
        float x, y;
        float glow; // 0…1 : survol, animé
        long pingAt; // arrivée du doigt (onde)
        AppRepository.AppEntry app;
    }

    private final float dp;
    private final Store store;
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint ring = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint edge = new Paint(Paint.ANTI_ALIAS_FLAG); // liseré clair, effet verre
    private final Paint veil = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final android.graphics.RectF card = new android.graphics.RectF();
    private float bubbleY = Float.NaN, bubbleV;
    private android.graphics.Shader veilShader;
    private float veilX, veilY;
    private final List<Cell> leaving = new ArrayList<>();
    private int leavingSide;
    private long leavingAt, rippleAt = -1;
    private final Map<String, Integer> usageCounts = new HashMap<>();
    private final TextPaint text = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final TextPaint label = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final Rect tmp = new Rect();
    private final RectF rect = new RectF();
    private final Rect safe = new Rect();

    private Listener listener;
    private List<AppRepository.AppEntry> allApps = new ArrayList<>();
    private final List<Entry> entries = new ArrayList<>();

    private int phase = PHASE_IDLE;
    private int side = LEFT;
    private int current = -1;        // entrée sélectionnée
    private float fingerY;
    private float touchX, touchY; // doigt, dans le panneau des applis (aimant)
    private float startX;
    private final List<Cell> cells = new ArrayList<>();
    private int hoverCell = -1;
    private float panelCenterY;
    private float anim = 1f;         // apparition du panneau
    private long animStart;
    private boolean moved;
    private float downX, downY;
    private int accent;
    private boolean haptics;

    private FolderWheelView.LiftListener liftListener;
    private float holdX, holdY, lastX, lastY;
    /** Appui long déclenché : le reste du geste est ignoré jusqu'au lever du doigt. */
    private boolean consumed;

    void setLiftListener(FolderWheelView.LiftListener l) {
        liftListener = l;
    }

    private final Runnable longPress = () -> {
        if (hoverCell < 0 || hoverCell >= cells.size() || listener == null) return;
        Cell c = cells.get(hoverCell);
        if (c.app == null) return;
        haptic(HapticFeedbackConstants.LONG_PRESS);
        AppRepository.AppEntry app = c.app;
        if (liftListener != null) {
            // L'appli se soulève : l'accueil prend le relais (dépôt, ou menu si on lâche sur place).
            close();
            liftListener.onLift(app, null, lastX, lastY);
        } else {
            consumed = true;
            Entry e = current >= 0 ? entries.get(current) : null;
            listener.onStripAppMenu(app, e != null && e.group ? e.label : null);
        }
    };

    private void holdOn(float x, float y) {
        removeCallbacks(longPress);
        holdX = x;
        holdY = y;
        if (hoverCell >= 0) postDelayed(longPress, LONG_PRESS_MS);
    }

    AlphaStripView(Context context) {
        super(context);
        dp = getResources().getDisplayMetrics().density;
        store = Store.get(context);
        text.setTextAlign(Paint.Align.CENTER);
        ModuleFx.register(this); // la lumière de l'accueil passe aussi sur l'alphabet
        text.setFakeBoldText(true);
        ring.setStyle(Paint.Style.STROKE);
        ring.setStrokeWidth(2.5f * dp);
        label.setColor(Color.WHITE);
        label.setTextAlign(Paint.Align.CENTER);
        label.setTextSize(11 * getResources().getDisplayMetrics().scaledDensity);
        label.setShadowLayer(3 * dp, 0, dp, 0xCC000000);
        label.setTypeface(android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL));
        edge.setStyle(Paint.Style.STROKE);
        edge.setStrokeWidth(Math.max(1f, dp * 0.8f));
        edge.setColor(Color.WHITE);
        setHapticFeedbackEnabled(true);
    }

    /** L'appli la plus utilisée de l'entrée (lettre ou ★), ou null s'il n'y a pas d'historique. */
    private AppRepository.AppEntry preferred(int index) {
        if (index < 0 || index >= entries.size()) return null;
        AppRepository.AppEntry best = null;
        int bestCount = 0;
        for (AppRepository.AppEntry e : entries.get(index).apps) {
            Integer n0 = usageCounts.get(Store.key(e.component));
            int n = n0 == null ? 0 : n0;
            if (n > bestCount) {
                bestCount = n;
                best = e;
            }
        }
        return best;
    }

    void setListener(Listener l) {
        listener = l;
    }

    void setSafe(Rect r) {
        safe.set(r);
        invalidate();
    }

    void setApps(List<AppRepository.AppEntry> apps) {
        allApps = new ArrayList<>(apps);
        refresh();
    }

    boolean isActive() {
        return phase != PHASE_IDLE;
    }

    /** Côtés où l'alphabet est actif (LEFT, RIGHT, ou les deux). */
    int sides() {
        if (!store.alphaOn()) return 0;
        int s = store.alphaSide();
        return s == 1 ? LEFT : s == 2 ? RIGHT : LEFT | RIGHT;
    }

    /** Relit les applis, favoris, groupes et réglages. */
    void refresh() {
        accent = store.accent();
        usageCounts.clear();
        for (Map.Entry<String, Integer> u : store.usage()) usageCounts.put(u.getKey(), u.getValue());
        haptics = store.haptic();
        String currentLabel = current >= 0 && current < entries.size() ? entries.get(current).label : null;
        entries.clear();
        Map<String, AppRepository.AppEntry> byKey = new HashMap<>();
        for (AppRepository.AppEntry e : allApps) byKey.put(Store.key(e.component), e);

        // ★ favoris : épinglés, puis les plus utilisés
        Entry fav = new Entry("★", 0xFFFFE07A, false);
        for (String k : store.pinned()) {
            AppRepository.AppEntry e = byKey.get(k);
            if (e != null) fav.apps.add(e);
        }
        if (store.autoFavorites()) {
            for (Map.Entry<String, Integer> u : store.usage()) {
                if (fav.apps.size() >= Math.max(8, store.maxFav()) || u.getValue() < 2) break;
                AppRepository.AppEntry e = byKey.get(u.getKey());
                if (e != null && !fav.apps.contains(e)) fav.apps.add(e);
            }
        }
        if (!fav.apps.isEmpty()) entries.add(fav);

        Map<String, Entry> letters = new HashMap<>();
        for (String l : LETTERS) {
            Entry en = new Entry(l, 0, false);
            entries.add(en);
            letters.put(l, en);
        }
        for (AppRepository.AppEntry e : allApps) {
            Entry en = letters.get(e.letter);
            if (en != null) en.apps.add(e);
        }
        current = -1;
        if (currentLabel != null) {
            for (int i = 0; i < entries.size(); i++) if (entries.get(i).label.equals(currentLabel)) current = i;
        }
        if (phase != PHASE_IDLE) {
            if (current < 0) close();
            else layoutPanel();
        }
        invalidate();
    }

    void close() {
        removeCallbacks(longPress);
        boolean was = phase != PHASE_IDLE;
        // Fermeture : les applis repartent vers l'alphabet en s'effaçant.
        if (was && !cells.isEmpty() && store.speedFactor() != 0f) {
            leaving.clear();
            leaving.addAll(cells);
            leavingSide = side;
            leavingAt = SystemClock.uptimeMillis();
        }
        phase = PHASE_IDLE;
        bubbleY = Float.NaN; // la prochaine bulle part de sa lettre
        current = -1;
        cells.clear();
        hoverCell = -1;
        invalidate();
        if (was && listener != null) listener.onStripClosed();
    }

    /** Démarre l'alphabet sur un côté (le DOWN suivra). */
    void begin(int side) {
        this.side = side;
    }

    private void haptic(int type) {
        if (haptics) Haptics.play(this, type);
    }

    // ------------------------------------------------------------ géométrie

    private float usableTop() {
        return Math.max(safe.top, 24 * dp) + 16 * dp;
    }

    private float usableBottom() {
        return getHeight() - Math.max(safe.bottom, 16 * dp) - 16 * dp;
    }

    /** Haut de l'alphabet : hauteur et position réglables. */
    private float top() {
        float u0 = usableTop(), u1 = usableBottom(), u = u1 - u0;
        float h = u * Math.max(20, Math.min(100, store.stripHeight())) / 100f;
        float c = u0 + u * store.stripPos() / 100f;
        return Math.max(u0, Math.min(u1 - h, c - h / 2f));
    }

    private float bottom() {
        float u = usableBottom() - usableTop();
        return top() + u * Math.max(20, Math.min(100, store.stripHeight())) / 100f;
    }

    /** Le doigt est-il à hauteur de l'alphabet (avec une petite marge) ? */
    boolean containsY(float y) {
        return y >= top() - 28 * dp && y <= bottom() + 28 * dp;
    }

    /** Grossissement d'une lettre selon sa distance au doigt (effet loupe). */
    private float zoomAt(float y) {
        int z = store.zoom();
        if (z == 0 || phase != PHASE_LETTERS) return 1f;
        float amp = z == 1 ? 0.8f : z == 3 ? 2.4f : 1.5f;
        float sigma = 30 * dp;
        float d = (y - fingerY) / sigma;
        return 1f + amp * (float) Math.exp(-d * d);
    }

    private float entryY(int i) {
        int n = entries.size();
        if (n <= 1) return (top() + bottom()) / 2f;
        return top() + (bottom() - top()) * i / (n - 1f);
    }

    private int entryAt(float y) {
        int n = entries.size();
        if (n == 0) return -1;
        float t = (y - top()) / Math.max(1f, bottom() - top());
        return Math.max(0, Math.min(n - 1, Math.round(t * (n - 1))));
    }

    /** Abscisse du centre de l'alphabet pour un côté. */
    private float stripX(int s) {
        return s == LEFT ? safe.left + 14 * dp : getWidth() - safe.right - 14 * dp;
    }

    /** Distance du doigt vers l'intérieur de l'écran, depuis son point de départ. */
    private float inward(float x) {
        return side == LEFT ? x - startX : startX - x;
    }

    /** Range les applis de l'entrée courante à côté de l'alphabet, centrées sur la lettre. */
    private void layoutPanel() {
        cells.clear();
        hoverCell = -1;
        if (current < 0) return;
        List<AppRepository.AppEntry> apps = new ArrayList<>(entries.get(current).apps);
        AppRepository.AppEntry pref = preferred(current);
        if (pref != null) {
            apps.remove(pref);
            apps.add(0, pref); // l'appli préférée en premier, à côté de la lettre
        }
        int n = apps.size();
        if (n == 0) return;
        float cellW = 74 * dp, cellH = 80 * dp;
        float edgeGap = (store.zoom() >= 2 ? 78 : 64) * dp;
        float startPanel = Math.max(edgeGap, (side == LEFT ? startX - stripX(LEFT) : stripX(RIGHT) - startX) + 36 * dp);
        float avail = getWidth() - safe.left - safe.right - startPanel - 8 * dp;
        int maxCols = Math.max(1, (int) (avail / cellW));
        int maxRows = Math.max(1, (int) ((usableBottom() - usableTop()) / cellH));
        int rows = Math.min(n, Math.min(maxRows, 5));
        int cols = (n + rows - 1) / rows;
        if (cols > maxCols) {
            cols = maxCols;
            rows = Math.min(maxRows, (n + cols - 1) / cols);
        }
        int count = Math.min(n, rows * cols);
        float h = rows * cellH;
        panelCenterY = Math.max(usableTop() + h / 2f, Math.min(usableBottom() - h / 2f, fingerY));
        float y0 = panelCenterY - h / 2f + cellH / 2f;
        for (int i = 0; i < count; i++) {
            int c = i / rows, r = i % rows;
            Cell cell = new Cell();
            float dx = startPanel + cellW / 2f + c * cellW;
            cell.x = side == LEFT ? stripX(LEFT) + dx : stripX(RIGHT) - dx;
            cell.y = y0 + r * cellH;
            cell.app = apps.get(i);
            cells.add(cell);
        }
        animStart = SystemClock.uptimeMillis();
    }

    private int cellAt(float x, float y) {
        int best = -1;
        double bestD = 42 * dp;
        for (int i = 0; i < cells.size(); i++) {
            Cell c = cells.get(i);
            double d = Math.hypot(x - c.x, y - c.y);
            if (d < bestD) {
                bestD = d;
                best = i;
            }
        }
        return best;
    }

    private boolean inStripZone(float x) {
        float band = getWidth() * store.band() / 100f;
        return (side == LEFT && x < band) || (side == RIGHT && x > getWidth() - band);
    }

    // ------------------------------------------------------------ toucher

    /** Les touchers n'arrivent que par {@link #handleTouch}, jamais par le parent. */
    @Override
    public boolean onTouchEvent(MotionEvent e) {
        return false;
    }

    /** Appelé par l'écran d'accueil pour chaque événement du geste qu'il confie à l'alphabet. */
    boolean handleTouch(MotionEvent e) {
        float x = e.getX(), y = e.getY();
        lastX = x;
        lastY = y;
        if (consumed) {
            // Après un appui long (menu ou appli soulevée), plus rien ne se passe derrière.
            int a = e.getActionMasked();
            if (a == MotionEvent.ACTION_UP || a == MotionEvent.ACTION_CANCEL) consumed = false;
            return true;
        }
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                downX = x;
                downY = y;
                moved = false;
                if (phase == PHASE_STICKY) {
                    int hit = cellAt(x, y);
                    if (hit >= 0) {
                        hoverCell = hit;
                        holdOn(x, y);
                        invalidate();
                        return true;
                    }
                    if (inStripZone(x)) {
                        startLetters(x, y);
                        return true;
                    }
                    close();
                    return true;
                }
                startLetters(x, y);
                return true;

            case MotionEvent.ACTION_MOVE:
                if (phase != PHASE_IDLE) trail.add(x, y);
                if (!moved && Math.hypot(x - downX, y - downY) > 8 * dp) {
                    moved = true;
                    if (Math.hypot(x - holdX, y - holdY) > 12 * dp) removeCallbacks(longPress);
                }
                if (phase == PHASE_LETTERS) {
                    fingerY = y;
                    int i = entryAt(y);
                    if (i != current) {
                        current = i;
                        if (!entries.get(i).apps.isEmpty()) haptic(HapticFeedbackConstants.CLOCK_TICK);
                        layoutPanel();
                    }
                    if (inward(x) > 44 * dp && !cells.isEmpty()) {
                        phase = PHASE_APPS;
                        hoverCell = cellAt(x, y);
                        touchX = x;
                        touchY = y;
                        if (hoverCell >= 0) cells.get(hoverCell).pingAt = SystemClock.uptimeMillis();
                    }
                    invalidate();
                } else if (phase == PHASE_APPS || phase == PHASE_STICKY) {
                    if (phase == PHASE_APPS && inward(x) < 20 * dp) {
                        phase = PHASE_LETTERS;
                        hoverCell = -1;
                    } else {
                        int h = cellAt(x, y);
                        if (h != hoverCell) {
                            hoverCell = h;
                            if (h >= 0) {
                                haptic(HapticFeedbackConstants.CLOCK_TICK);
                                cells.get(h).pingAt = SystemClock.uptimeMillis(); // l'onde de survol
                            }
                        }
                        touchX = x;
                        touchY = y;
                        // Un doigt qui glisse ne soulève jamais d'appli : seul l'appui long
                        // commencé directement sur l'appli (panneau resté ouvert) le fait.
                        if (Math.hypot(x - holdX, y - holdY) > 12 * dp) removeCallbacks(longPress);
                    }
                    invalidate();
                }
                return true;

            case MotionEvent.ACTION_UP:
                removeCallbacks(longPress);
                if (phase == PHASE_APPS || phase == PHASE_STICKY) {
                    int hit = cellAt(x, y);
                    if (hit >= 0) {
                        launch(cells.get(hit));
                        return true;
                    }
                    phase = cells.isEmpty() ? PHASE_IDLE : PHASE_STICKY;
                    hoverCell = -1;
                    if (phase == PHASE_IDLE) close();
                    invalidate();
                } else if (phase == PHASE_LETTERS) {
                    // Doigt levé sur la lettre : son appli préférée s'ouvre (si elle en a une) ;
                    // sinon les applis restent pour un toucher.
                    AppRepository.AppEntry pref = store.alphaLearn() && current >= 0 ? preferred(current) : null;
                    if (pref != null && !cells.isEmpty()) {
                        launch(cells.get(0));
                        return true;
                    }
                    if (cells.isEmpty()) close();
                    else phase = PHASE_STICKY;
                    invalidate();
                }
                return true;

            case MotionEvent.ACTION_CANCEL:
                removeCallbacks(longPress);
                close();
                return true;
        }
        return true;
    }

    private float rippleY;

    private void startLetters(float x, float y) {
        if (phase == PHASE_IDLE && listener != null) listener.onStripOpened();
        if (phase == PHASE_IDLE && store.speedFactor() != 0f) {
            rippleAt = openedAt = SystemClock.uptimeMillis();
            rippleY = y;
        }
        leaving.clear();
        phase = PHASE_LETTERS;
        startX = x;
        fingerY = y;
        current = entryAt(y);
        if (current >= 0 && !entries.get(current).apps.isEmpty()) haptic(HapticFeedbackConstants.CLOCK_TICK);
        layoutPanel();
        invalidate();
    }

    private void launch(Cell c) {
        if (c.app == null || listener == null) return;
        int[] loc = new int[2];
        getLocationOnScreen(loc);
        int half = (int) (24 * dp);
        int sx = (int) c.x + loc[0], sy = (int) (c.y - 8 * dp) + loc[1];
        if (android.os.Build.VERSION.SDK_INT >= 30) haptic(HapticFeedbackConstants.CONFIRM);
        listener.onStripLaunch(c.app, new Rect(sx - half, sy - half, sx + half, sy + half));
        Cell launched = c;
        close();
        leavingLaunched = launched; // elle grossit vers l'utilisateur au lieu de repartir
    }

    private Cell leavingLaunched;

    // ------------------------------------------------------------ dessin

    @Override
    protected void onDraw(Canvas canvas) {
        boolean active = phase != PHASE_IDLE;
        if (active) {
            // Assombrissement en halo, plus léger près de la lettre touchée.
            float dim = store.dimPercent() / 100f * 0.8f;
            if (dim > 0f) {
                float ox = stripX(side), oy = current >= 0 ? entryY(current) : getHeight() / 2f;
                float reach = (float) Math.hypot(getWidth(), getHeight()) * 0.8f;
                // Dégradé recréé seulement quand la lettre change de hauteur.
                if (veilShader == null || Math.abs(oy - veilY) > 1f || ox != veilX) {
                    veilX = ox;
                    veilY = oy;
                    veilShader = new android.graphics.RadialGradient(ox, oy, Math.max(1f, reach),
                            new int[]{0xA8000000, 0xFF000000}, new float[]{0.1f, 1f},
                            android.graphics.Shader.TileMode.CLAMP);
                }
                veil.setShader(veilShader);
                veil.setAlpha((int) (255 * Math.min(1f, dim * 1.15f)));
                canvas.drawPaint(veil);
            }
        } else {
            drawLeaving(canvas);
            if (!store.alphaVisible() || !store.alphaOn()) {
                drawTrail(canvas);
                return;
            }
        }
        int s = sides();
        if ((s & LEFT) != 0 && (!active || side == LEFT)) drawStrip(canvas, LEFT, active);
        if ((s & RIGHT) != 0 && (!active || side == RIGHT)) drawStrip(canvas, RIGHT, active);
        if (active) {
            float f = store.speedFactor();
            float wt = f == 0f ? 1f : Math.min(1f, (SystemClock.uptimeMillis() - openedAt) / (Fx.OPEN_MS * f));
            if (wt < 1f) { // la même onde que les dossiers, depuis la lettre touchée
                Fx.wave(canvas, dp, stripX(side), rippleY, (float) Math.hypot(getWidth(), getHeight()) * 0.5f
                        * Fx.easeOut(wt), wt, accent, openedAt);
                postInvalidateOnAnimation();
            }
            shine.begin(canvas, store, getWidth(), getHeight(), openedAt, 1f);
            drawPanel(canvas);
            if (shine.end(canvas, 1f)) postInvalidateOnAnimation();
        }
        drawTrail(canvas);
    }

    private final Fx.Trail trail = new Fx.Trail();
    private final Fx.Shine shine = new Fx.Shine();
    private long openedAt; // premier contact : onde d'ouverture et éclat

    private Glass living;
    private long glassFor = -1;
    private int glassLetter = -1, glassCell = -1;
    private final android.graphics.Path glassShape = new android.graphics.Path();

    /** Le verre vivant de la recherche dans la carte : une onde par lettre, la couleur de l'appli visée. */
    private void drawGlass(Canvas canvas, Entry e, float ease) {
        if (living == null) living = new Glass(dp);
        int base = e.group ? e.color : accent;
        if (glassFor != openedAt) {
            glassFor = openedAt;
            glassLetter = glassCell = -1;
            living.reset(base);
        }
        boolean on = hoverCell >= 0 && hoverCell < cells.size();
        living.tint(on ? Glass.tone(cells.get(hoverCell).app, base) : base);
        if (current != glassLetter) living.ripple(stripX(side), entryY(current)); // la frappe d'une lettre
        else if (on && hoverCell != glassCell) living.ripple(cells.get(hoverCell).x, cells.get(hoverCell).y - 8 * dp);
        glassLetter = current;
        glassCell = hoverCell;
        glassShape.reset();
        glassShape.addRoundRect(card, 24 * dp, 24 * dp, android.graphics.Path.Direction.CW);
        living.back(canvas, glassShape, card.left, card.top, card.width(), card.height(), 0.8f * ease, store.speedFactor());
        living.rim(canvas, glassShape, card.centerX(), card.centerY(), 0.8f * ease);
        postInvalidateOnAnimation();
    }

    private void drawTrail(Canvas canvas) {
        if (trail.draw(canvas, dp, accent, store.speedFactor() != 0f)) postInvalidateOnAnimation();
    }

    /** Les applis d'une lettre qui repartent vers le bord après la fermeture. */
    private void drawLeaving(Canvas canvas) {
        if (leaving.isEmpty()) return;
        float t = (SystemClock.uptimeMillis() - leavingAt) / (Fx.CLOSE_MS * Math.max(0.1f, store.speedFactor()));
        if (t >= 1f) {
            leaving.clear();
            leavingLaunched = null;
            return;
        }
        float e = 1f - t;
        canvas.drawColor(Color.argb((int) (255 * store.dimPercent() / 100f * 0.8f * e * e), 0, 0, 0));
        float half = 23 * dp;
        for (Cell c : leaving) {
            boolean picked = c == leavingLaunched;
            float x = c.x, y = c.y - 8 * dp, hh = half;
            if (picked) {
                hh *= Fx.chosen(t);
            } else if (leavingLaunched != null) { // les autres s'envolent autour de l'appli lancée
                x = Fx.fly(x, leavingLaunched.x, t);
                y = Fx.fly(y, leavingLaunched.y - 8 * dp, t);
                hh *= Fx.others(t);
            } else { // rien de lancé : elles rentrent dans l'alphabet
                x += (leavingSide == LEFT ? -1 : 1) * t * 46 * dp;
                hh *= 1f - 0.35f * t;
            }
            Drawable icon = c.app.icon;
            if (icon == null) continue;
            icon.setBounds((int) (x - hh), (int) (y - hh), (int) (x + hh), (int) (y + hh));
            icon.setAlpha((int) (255 * e));
            icon.draw(canvas);
            icon.setAlpha(255);
        }
        postInvalidateOnAnimation();
    }

    private final RectF glass = new RectF();
    private int dropFor = -1;
    private long dropAt;

    private void drawStrip(Canvas canvas, int s, boolean active) {
        // Verre vivant : la bande et ses lettres reçoivent la lumière de l'accueil (reflet qui
        // suit l'inclinaison, éclat du retour, anneau du toucher), dans un petit calque.
        float x0 = stripX(s);
        glass.set(x0 - 40 * dp, top() - 16 * dp, x0 + 40 * dp, bottom() + 16 * dp);
        boolean light = ModuleFx.lit(this);
        int layer = light ? canvas.saveLayer(glass, null) : -1;
        drawStripContent(canvas, s, active);
        if (light) {
            if (ModuleFx.drawLight(this, canvas, true)) postInvalidateOnAnimation();
            canvas.restoreToCount(layer);
        }
    }

    private void drawStripContent(Canvas canvas, int s, boolean active) {
        float x0 = stripX(s);
        int bgAlpha = (int) (255 * store.stripAlpha() / 100f * (active ? 1f : 0.45f));
        if (bgAlpha > 0) {
            rect.set(x0 - 13 * dp, top() - 12 * dp, x0 + 13 * dp, bottom() + 12 * dp);
            // Verre : la teinte de la bande, plus claire en haut, un liseré lumineux.
            int bg = 0xFF000000 | store.stripBg();
            fill.setShader(new android.graphics.LinearGradient(rect.left, rect.top, rect.right, rect.top,
                    new int[]{Tools.blend(bg, Color.WHITE, 0.10f), bg, Tools.blend(bg, Color.WHITE, 0.04f)},
                    new float[]{0f, 0.55f, 1f}, android.graphics.Shader.TileMode.CLAMP));
            fill.setAlpha(bgAlpha);
            canvas.drawRoundRect(rect, 13 * dp, 13 * dp, fill);
            fill.setShader(null);
            edge.setAlpha(active ? 60 : 28);
            canvas.drawRoundRect(rect, 13 * dp, 13 * dp, edge);
        }
        float size = Math.min(12 * dp, (bottom() - top()) / Math.max(1, entries.size()) * 0.72f);
        int fg = store.stripFg();
        float inwardSign = s == LEFT ? 1f : -1f;
        for (int i = 0; i < entries.size(); i++) {
            Entry e = entries.get(i);
            float y = entryY(i);
            // Effet loupe : les lettres proches du doigt grossissent et s'écartent du bord.
            float z = active ? zoomAt(y) : 1f;
            // Vague au premier contact : elle part de la lettre touchée et court le long de l'alphabet.
            if (active && rippleAt >= 0) {
                float rt = (SystemClock.uptimeMillis() - rippleAt) / 520f;
                if (rt < 1f) {
                    float front = rt * (bottom() - top()) * 1.1f;
                    float d = Math.abs(Math.abs(y - rippleY) - front);
                    float w = Math.max(0f, 1f - d / (40 * dp));
                    z *= 1f + 0.45f * w * (1f - rt);
                    postInvalidateOnAnimation();
                } else rippleAt = -1;
            }
            float x = x0 + inwardSign * (z - 1f) * 16 * dp;
            boolean sel = active && i == current;
            boolean empty = e.apps.isEmpty();
            if (e.group) {
                fill.setColor(e.color);
                fill.setAlpha(active ? 255 : 150);
                canvas.drawCircle(x, y, size * 0.75f * z, fill);
                if (sel) {
                    fill.setColor(Color.WHITE);
                    fill.setAlpha(255);
                    canvas.drawCircle(x, y, size * 0.35f * z, fill);
                }
                continue;
            }
            if (sel && !empty) drawDrop(canvas, i, x, y, size * 1.15f * z);
            text.setTextSize(size * z);
            text.setShadowLayer(active ? 0 : 3 * dp, 0, dp, 0xAA000000);
            int base = e.color != 0 ? e.color : fg;
            text.setColor(sel && !empty ? Color.WHITE : base);
            text.setAlpha(empty ? (active ? 70 : 45) : (active ? 255 : 150));
            drawCentered(canvas, e.label, x, y, text);
            if (!empty && Badges.count(getContext(), e.apps) > 0) {
                // Un point à côté de la lettre : une de ses applis a une notification.
                Badges.dot(getContext(), canvas, x + inwardSign * size * 0.75f * z, y - size * 0.45f * z,
                        Math.max(2.2f * dp, size * 0.18f * z));
            }

        }
    }

    /**
     * La lettre survolée sous une goutte d'eau : bulle teintée d'accent, bord lumineux, reflet en
     * haut, lumière concentrée en bas. Elle gonfle et tremble en arrivant sur une nouvelle lettre.
     */
    private void drawDrop(Canvas c, int i, float x, float y, float r) {
        long now = SystemClock.uptimeMillis();
        if (i != dropFor) {
            dropFor = i;
            dropAt = now;
        }
        float t = Math.min(1f, (now - dropAt) / 380f);
        if (t < 1f && store.speedFactor() != 0f) {
            float wob = (float) Math.sin(t * Math.PI * 3) * (1f - t);
            c.save();
            c.scale(1f + 0.18f * wob, 1f - 0.14f * wob, x, y);
            postInvalidateOnAnimation();
        } else {
            c.save();
        }
        fill.setShader(new android.graphics.RadialGradient(x, y + r * 0.15f, r,
                new int[]{Tools.withAlpha(accent, 70), Tools.withAlpha(accent, 150), Tools.withAlpha(accent, 235)},
                new float[]{0f, 0.7f, 1f}, android.graphics.Shader.TileMode.CLAMP));
        fill.setAlpha(255);
        c.drawCircle(x, y, r, fill);
        // Lumière concentrée au fond de la goutte (caustique).
        fill.setShader(new android.graphics.RadialGradient(x, y + r * 0.62f, r * 0.55f,
                0x88FFFFFF, 0x00FFFFFF, android.graphics.Shader.TileMode.CLAMP));
        c.drawCircle(x, y + r * 0.62f, r * 0.55f, fill);
        fill.setShader(null);
        // Bord lumineux et reflet en haut à gauche.
        edge.setAlpha(150);
        c.drawCircle(x, y, r, edge);
        fill.setColor(Color.WHITE);
        fill.setAlpha(190);
        c.drawOval(x - r * 0.62f, y - r * 0.78f, x - r * 0.05f, y - r * 0.42f, fill);
        fill.setAlpha(255);
        c.restore();
    }

    private void drawPanel(Canvas canvas) {
        if (current < 0) return;
        Entry e = entries.get(current);
        float t = Math.min(1f, (SystemClock.uptimeMillis() - animStart) / Math.max(1f, Fx.OPEN_MS * store.speedFactor()));
        if (store.speedFactor() == 0f) t = 1f;

        // La bulle de la lettre, comme dans les Contacts.
        if (phase == PHASE_LETTERS && store.zoom() == 0) {
            float bx = side == LEFT ? stripX(LEFT) + 40 * dp : stripX(RIGHT) - 40 * dp;
            // La bulle suit la lettre avec un ressort, au lieu de sauter.
            float target = entryY(current);
            if (Float.isNaN(bubbleY) || store.speedFactor() == 0f) bubbleY = target;
            bubbleV += (target - bubbleY) * 0.28f;
            bubbleV *= 0.62f;
            bubbleY += bubbleV;
            if (Math.abs(target - bubbleY) > 0.5f || Math.abs(bubbleV) > 0.5f) postInvalidateOnAnimation();
            float by = bubbleY;
            fill.setColor(e.group ? e.color : accent);
            fill.setAlpha(60);
            canvas.drawCircle(bx, by, 28 * dp, fill); // halo
            fill.setAlpha(255);
            canvas.drawCircle(bx, by, 22 * dp, fill);
            edge.setAlpha(90);
            canvas.drawCircle(bx, by, 22 * dp, edge);
            text.setShadowLayer(0, 0, 0, 0);
            text.setColor(0xFF111320);
            text.setTextSize((e.group ? 13 : 22) * dp);
            drawCentered(canvas, e.shortLabel(), bx, by, text);
        }

        float half = 23 * dp;
        // Carte en verre derrière les applis de la lettre, comme l'anneau des dossiers.
        if (!cells.isEmpty()) {
            float l = Float.MAX_VALUE, tp = Float.MAX_VALUE, r = -Float.MAX_VALUE, b = -Float.MAX_VALUE;
            for (Cell c : cells) {
                l = Math.min(l, c.x);
                r = Math.max(r, c.x);
                tp = Math.min(tp, c.y);
                b = Math.max(b, c.y);
            }
            float ease = Fx.easeOut(t);
            card.set(l - 38 * dp, tp - 42 * dp, r + 38 * dp, b + 44 * dp);
            // La carte sort de la lettre touchée : elle part de son point et s'ouvre.
            if (ease < 1f && current >= 0) {
                float ox = stripX(side), oy = entryY(current);
                float sk = 0.15f + 0.85f * ease;
                card.set(ox + (card.left - ox) * sk, oy + (card.top - oy) * sk,
                        ox + (card.right - ox) * sk, oy + (card.bottom - oy) * sk);
            }
            fill.setColor(0xFF000000 | store.folderBg());
            fill.setAlpha((int) (255 * store.folderBgAlpha() / 100f * ease));
            canvas.drawRoundRect(card, 24 * dp, 24 * dp, fill);
            edge.setAlpha((int) (46 * ease));
            canvas.drawRoundRect(card, 24 * dp, 24 * dp, edge);
            if (PanelFx.enabled(store)) drawGlass(canvas, e, ease);
        }
        boolean moving = false;
        for (int i = 0; i < cells.size(); i++) {
            Cell c = cells.get(i);
            float k = Math.max(0f, Math.min(1f, t * 1.5f - 0.5f * i / Math.max(1, cells.size())));
            if (k <= 0f) continue;
            // Les icônes glissent depuis l'alphabet, l'une après l'autre, avec un petit rebond.
            float kk = 1f - (1f - k) * (1f - k);
            float cx0 = c.x + (side == LEFT ? -1 : 1) * (1f - kk) * 34 * dp
                    + (k < 1f ? (side == LEFT ? 1 : -1) * 4 * dp * (float) Math.sin(k * Math.PI) : 0f);
            int alpha = (int) (255 * k);
            float iy = c.y - 8 * dp;
            boolean h = i == hoverCell;
            // Survol progressif : l'icône grossit et son halo apparaît en douceur.
            float target = h ? 1f : 0f;
            if (Math.abs(target - c.glow) > 0.01f) {
                c.glow += (target - c.glow) * 0.32f;
                moving = true;
            } else c.glow = target;
            float hh = half * (1f + 0.16f * c.glow) * (0.7f + 0.3f * k);
            // Aimant : l'appli survolée est attirée vers le doigt (comme dans les cercles).
            if (c.glow > 0.01f && phase == PHASE_APPS) {
                cx0 += (touchX - cx0) * 0.2f * c.glow;
                iy += (touchY - iy) * 0.2f * c.glow;
            }
            // Appli visée : halo, onde et orbite, les mêmes partout.
            float ping = Fx.ping(c.pingAt);
            if (c.glow > 0.01f || ping < 1f) {
                Fx.hover(canvas, dp, cx0, iy, hh, accent, c.glow, ping, 10 * dp, store.speedFactor() != 0f);
                if (store.speedFactor() != 0f) moving = true;
            }
            if (h) {
                // rien de plus : le halo suffit
            } else if (i == 0 && phase == PHASE_LETTERS && store.alphaLearn() && preferred(current) != null) {
                // Anneau : c'est elle qui s'ouvre si on lâche le doigt sur la lettre.
                ring.setColor(accent);
                ring.setAlpha(alpha);
                canvas.drawCircle(cx0, iy, hh + 6 * dp, ring);
            }
            Drawable icon = c.app.icon;
            if (icon != null) {
                icon.setBounds((int) (cx0 - hh), (int) (iy - hh), (int) (cx0 + hh), (int) (iy + hh));
                icon.setAlpha(alpha);
                icon.draw(canvas);
                icon.setAlpha(255);
            } else {
                fill.setColor(0x33FFFFFF);
                canvas.drawCircle(cx0, iy, hh, fill);
            }
            Badges.draw(getContext(), canvas, cx0, iy, hh, Badges.count(getContext(), c.app));
            if (Badges.isNew(getContext(), c.app)) {
                Badges.fresh(getContext(), canvas, cx0, iy, hh, c.app, store.speedFactor() != 0f);
                moving = true;
            }

            label.setAlpha(alpha);
            CharSequence name = TextUtils.ellipsize(c.app.label, label, 70 * dp, TextUtils.TruncateAt.END);
            canvas.drawText(name, 0, name.length(), cx0, c.y + 32 * dp, label);
        }
        if (t < 1f || moving) postInvalidateOnAnimation();
    }

    private void drawCentered(Canvas canvas, String s, float x, float y, Paint paint) {
        paint.getTextBounds(s, 0, s.length(), tmp);
        canvas.drawText(s, x, y + tmp.height() / 2f - tmp.bottom, paint);
    }
}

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
import java.util.List;

/**
 * Un dossier de l'accueil ouvert en cercle : ses applis se déploient autour de l'icône.
 * Doigt posé → glisser jusqu'à l'appli → lâcher. Un simple toucher laisse le cercle ouvert.
 * Près d'un bord, le cercle devient un éventail (un ou plusieurs arcs).
 */
final class FolderWheelView extends View {

    interface Listener {
        void onFolderLaunch(AppRepository.AppEntry app, Rect screenBounds);

        void onFolderAppMenu(AppRepository.AppEntry app, String folder);

        void onFolderClosed();

        /** Un cercle vient de s'ouvrir (l'accueil derrière peut reculer). */
        default void onFolderOpened() {
        }
    }

    private static final long LONG_PRESS_MS = 550;

    /** Styles d'ouverture d'un dossier. */
    static final int CIRCLE = 0, COLUMN = 1, GRID = 2, LIST = 3;
    static final String[] STYLES = {"Cercle", "Colonne (glisser vertical)", "Grille de tuiles", "Liste"};

    private int style = CIRCLE;
    private boolean showName = true;
    private final android.graphics.RectF panel = new android.graphics.RectF();
    private boolean panelUp;
    private final TextPaint rowText = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final Paint edge = new Paint(Paint.ANTI_ALIAS_FLAG);  // liseré clair, effet verre
    private final Paint veil = new Paint(Paint.ANTI_ALIAS_FLAG);  // assombrissement en halo
    private final Paint glintPaint = new Paint();
    private final android.graphics.Path liquid = new android.graphics.Path();
    private final Paint liquidPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private static float tiltX, tiltY;
    private static java.lang.ref.WeakReference<FolderWheelView> live;

    /** Inclinaison lissée du téléphone (−1..1) : le reflet glisse sur le cercle ouvert. */
    static float tiltX() {
        return tiltX;
    }

    static float tiltY() {
        return tiltY;
    }

    static void setTilt(float x, float y) {
        if (Math.abs(x - tiltX) < 0.004f && Math.abs(y - tiltY) < 0.004f) return;
        tiltX = x;
        tiltY = y;
        FolderWheelView w = live == null ? null : live.get();
        if (w != null && w.open) w.invalidate();
    }
    private boolean glowMoving;
    private android.graphics.Shader veilShader;
    private float veilX, veilY;
    private android.graphics.SweepGradient sheenShader;
    private float sheenX = -1, sheenY = -1;
    private final android.graphics.Matrix sheenMatrix = new android.graphics.Matrix();
    private final Paint sheenPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint shadow = new Paint(Paint.ANTI_ALIAS_FLAG);

    void setStyle(int s) {
        style = Math.max(0, Math.min(3, s));
    }

    void setShowName(boolean show) {
        showName = show;
    }

    private static final class Spot {
        float x, y;
        float l, t, r, b; // case touchable (styles en panneau)
        float glow;       // 0…1 : survol, animé
        float mag;        // 0…1 : effet loupe, animé
        long pingAt;      // moment où le doigt est arrivé dessus (onde)
        AppRepository.AppEntry app;
    }

    private final float dp;
    private final Store store;
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint band = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final TextPaint text = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final TextPaint small = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final RectF oval = new RectF();
    private final Rect safe = new Rect();
    private final List<Spot> spots = new ArrayList<>();
    private final List<float[]> arcs = new ArrayList<>(); // {rayon, début, balayage}

    private Listener listener;
    private String folder;
    private boolean realFolder = true;
    private float iconFactor = 1f; // taille des icônes propre au dossier (Personnaliser)

    /** Taille des icônes du cercle : réglage général × réglage du dossier. */
    private float iconPxBase() {
        return store.folderIcon() * dp * iconFactor;
    }

    /** Facteur de taille d'icônes du dossier qui va s'ouvrir (1 = normal). */
    void setIconFactor(float f) {
        iconFactor = f;
    }
    private int color;
    private float cx, cy;
    private boolean open, sticky, moved, tracking;
    private int hover = -1;
    private float downX, downY;
    private long openedAt;

    /** Appli soulevée (maintenue) dans un vrai dossier : l'accueil prend le relais du glisser. */
    interface LiftListener {
        void onLift(AppRepository.AppEntry app, String folder, float x, float y);
    }

    private LiftListener liftListener;
    private float holdX, holdY, lastX, lastY;

    void setLiftListener(LiftListener l) {
        liftListener = l;
    }

    /** Ouvre un sous-dossier à la place du dossier affiché (même centre). */
    interface SubOpener {
        void openSub(AppRepository.AppEntry entry, float x, float y);
    }

    private SubOpener subOpener;

    void setSubOpener(SubOpener o) {
        subOpener = o;
    }

    /** Un niveau ouvert (dossier parent gardé en fond quand un sous-dossier s'ouvre). */
    private static final class Level {
        String folder;
        int color, style;
        float cx, cy, iconFactor;
        boolean showName, realFolder, panelUp, compact;
        final List<Spot> spots = new ArrayList<>();
        final List<float[]> arcs = new ArrayList<>();
        final RectF panel = new RectF();
    }

    private final java.util.ArrayDeque<Level> parents = new java.util.ArrayDeque<>();
    private Level outgoing;          // sous-dossier qu'on vient de quitter (s'efface)
    private Level closing;           // cercle qui se referme (animation)
    private long closingAt;
    private long outgoingAt, dimAt;
    private boolean leftCenter;      // le doigt a quitté le centre du sous-dossier
    private boolean pendingCenter;

    private Level snap() {
        Level l = new Level();
        l.folder = folder;
        l.color = color;
        l.style = style;
        l.cx = cx;
        l.cy = cy;
        l.iconFactor = iconFactor;
        l.showName = showName;
        l.realFolder = realFolder;
        l.panelUp = panelUp;
        l.compact = compact;
        l.spots.addAll(spots);
        l.arcs.addAll(arcs);
        l.panel.set(panel);
        return l;
    }

    private void apply(Level l) {
        folder = l.folder;
        color = l.color;
        style = l.style;
        cx = l.cx;
        cy = l.cy;
        iconFactor = l.iconFactor;
        showName = l.showName;
        realFolder = l.realFolder;
        panelUp = l.panelUp;
        compact = l.compact;
        spots.clear();
        spots.addAll(l.spots);
        arcs.clear();
        arcs.addAll(l.arcs);
        panel.set(l.panel);
    }

    /** Ouvre le sous-dossier de la case s, le dossier actuel reste en fond. */
    /** Raccourcis ouverts depuis une appli : id → raccourci. */
    private final java.util.Map<String, android.content.pm.ShortcutInfo> shortcutMap = new java.util.HashMap<>();

    /** Rester sur une appli pendant un glissé : ses raccourcis s'ouvrent en cercle autour d'elle. */
    private final Runnable shortcutDwell = () -> {
        if (!open || !tracking || hover < 0 || hover >= spots.size()) return;
        Spot s = spots.get(hover);
        if (Store.isNested(s.app.component) || Store.isShortcut(s.app.component)) return;
        java.util.List<android.content.pm.ShortcutInfo> list = Shortcuts.of(getContext(), s.app.component);
        if (list.isEmpty()) return;
        java.util.List<AppRepository.AppEntry> entries = new ArrayList<>();
        for (android.content.pm.ShortcutInfo info : list) {
            String id = s.app.component.getPackageName() + "/" + info.getId();
            shortcutMap.put(id, info);
            android.graphics.drawable.Drawable ic = Shortcuts.icon(getContext(), info);
            entries.add(new AppRepository.AppEntry(Shortcuts.label(info).toString(),
                    new android.content.ComponentName(Store.SHORTCUT_PKG, id), null, ic != null ? ic : s.app.icon));
        }
        haptic(HapticFeedbackConstants.VIRTUAL_KEY);
        Level parent = snap();
        open(s.app.label, Store.get(getContext()).accent(), entries, s.x, s.y, false);
        parents.push(parent);
        outgoing = null;
        leftCenter = false;
        tracking = true;
        moved = true;
    };

    private void enterSub(Spot s) {
        Level parent = snap();
        subOpener.openSub(s.app, s.x, s.y); // centré sur le sous-dossier (ou la lettre)
        parents.push(parent);
        outgoing = null;
        leftCenter = false;
    }

    /** Retour au dossier parent ; le sous-dossier se replie et s'efface. */
    private void back() {
        if (parents.isEmpty()) return;
        removeCallbacks(subDwell);
        removeCallbacks(shortcutDwell);
        removeCallbacks(centerDwell);
        outgoing = snap();
        outgoingAt = SystemClock.uptimeMillis();
        apply(parents.pop());
        openedAt = 0; // déjà déployé
        hover = -1;
        haptic(HapticFeedbackConstants.CLOCK_TICK);
        invalidate();
    }

    /** Le point est-il dans la zone du sous-dossier ouvert (anneau ou panneau) ? */
    private boolean insideCurrent(float x, float y) {
        float d = (float) Math.hypot(x - cx, y - cy);
        if (d < 44 * dp) return true;
        if (style != CIRCLE) {
            RectF p = new RectF(panel);
            p.inset(-12 * dp, -12 * dp);
            return p.contains(x, y);
        }
        float outer = 0;
        for (float[] arc : arcs) outer = Math.max(outer, arc[0]);
        return d < outer + iconPxBase() / 2f + 18 * dp;
    }

    /** Case du dossier parent (en fond) sous le doigt, ou -1. */
    private int parentSpotAt(float x, float y) {
        if (parents.isEmpty() || insideCurrent(x, y)) return -1;
        Level cur = snap();
        apply(parents.peek());
        int h = spotAt(x, y);
        // La case du sous-dossier ouvert ne compte pas : le doigt vient de là.
        if (h >= 0 && Store.isNested(spots.get(h).app.component) && spots.get(h).app.label.equals(cur.folder)) h = -1;
        apply(cur);
        return h;
    }

    /** Doigt revenu au centre du sous-dossier et resté là : retour au parent. */
    private final Runnable centerDwell = () -> {
        pendingCenter = false;
        back();
    };

    private static int tint(int base, int c, float t) {
        return Color.rgb((int) (Color.red(base) + (Color.red(c) - Color.red(base)) * t),
                (int) (Color.green(base) + (Color.green(c) - Color.green(base)) * t),
                (int) (Color.blue(base) + (Color.blue(c) - Color.blue(base)) * t));
    }

    private static boolean isSub(Spot s) {
        return s != null && Store.isNested(s.app.component);
    }

    /** Glisser et rester un instant sur un sous-dossier l'ouvre, le doigt continue dedans. */
    private final Runnable subDwell = () -> {
        if (!open || !tracking || hover < 0 || hover >= spots.size()) return;
        Spot s = spots.get(hover);
        if (!isSub(s) || subOpener == null) return;
        haptic(HapticFeedbackConstants.VIRTUAL_KEY);
        enterSub(s);
        tracking = true;
        moved = true;
    };

    /** Taille (px) de l'icône du dossier d'où part le cercle (0 : pas de morphing). */
    private float morphFrom, closingMorph;
    private boolean morphBack; // fermeture : le morphing joue à l'envers

    void setMorphFrom(float iconPx) {
        morphFrom = iconPx;
    }

    float centerX() {
        return cx;
    }

    float centerY() {
        return cy;
    }

    void makeSticky() {
        sticky = true;
        hover = -1;
        invalidate();
    }

    private final Runnable longPress = () -> {
        if (hover < 0 || listener == null || !tracking) return;
        tracking = false;
        haptic(HapticFeedbackConstants.LONG_PRESS);
        AppRepository.AppEntry app = spots.get(hover).app;
        if (Store.isLetter(app.component) || Store.isShortcut(app.component)
                || Contacts.isContact(app.component) || Contacts.isAction(app.component)) return; // pas de menu
        if (Store.isSub(app.component) && !(realFolder && liftListener != null)) {
            listener.onFolderAppMenu(app, folder); // menu du sous-dossier
            return;
        }
        if (realFolder && liftListener != null) {
            String f = folder;
            close();
            liftListener.onLift(app, f, lastX, lastY);
        } else {
            listener.onFolderAppMenu(app, realFolder ? folder : null);
        }
    };

    FolderWheelView(Context context) {
        super(context);
        live = new java.lang.ref.WeakReference<>(this);
        dp = getResources().getDisplayMetrics().density;
        store = Store.get(context);
        band.setStyle(Paint.Style.STROKE);
        band.setStrokeCap(Paint.Cap.ROUND);
        text.setColor(Color.WHITE);
        text.setTextAlign(Paint.Align.CENTER);
        text.setTextSize(13.5f * getResources().getDisplayMetrics().scaledDensity);
        text.setTypeface(android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL));
        small.setTypeface(android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL));
        small.setShadowLayer(3 * dp, 0, dp * 0.5f, 0x99000000);
        edge.setStyle(Paint.Style.STROKE);
        edge.setStrokeWidth(Math.max(1f, dp * 0.8f));
        small.setColor(Color.WHITE);
        small.setTextAlign(Paint.Align.CENTER);
        small.setTextSize(10 * getResources().getDisplayMetrics().scaledDensity);
        rowText.setColor(Color.WHITE);
        rowText.setTextSize(14 * getResources().getDisplayMetrics().scaledDensity);
        setHapticFeedbackEnabled(true);
    }

    void setListener(Listener l) {
        listener = l;
    }

    void setSafe(Rect r) {
        safe.set(r);
    }

    boolean isOpen() {
        return open;
    }

    /** L'utilisateur a-t-il bougé le doigt depuis l'ouverture ? */
    boolean hasMoved() {
        return moved;
    }

    /** Les touchers n'arrivent que par {@link #handleTouch}. */
    @Override
    public boolean onTouchEvent(MotionEvent e) {
        return false;
    }

    /** Ouvre le dossier autour du point (x, y) de la vue. */
    void open(String folder, int color, List<AppRepository.AppEntry> apps, float x, float y) {
        open(folder, color, apps, x, y, true);
    }

    /** {@code realFolder} = false pour les applis récentes (pas de « Retirer du dossier »). */
    void open(String folder, int color, List<AppRepository.AppEntry> apps, float x, float y, boolean realFolder) {
        if (!realFolder) {
            iconFactor = 1f;
            style = CIRCLE;
            showName = true;
        }
        compact = false;
        boolean opening = !open;
        if (!open) {
            parents.clear();
            outgoing = null;
            closing = null;
            burst = -1;
            haptic(HapticFeedbackConstants.VIRTUAL_KEY); // le cercle s'ouvre : une touche légère
            dimAt = SystemClock.uptimeMillis();
        }
        this.realFolder = realFolder;
        this.folder = folder;
        this.color = color;
        cx = x;
        cy = y;
        open = true;
        sticky = false;
        hover = -1;
        openedAt = SystemClock.uptimeMillis();
        layout(apps);
        invalidate();
        // Après la mise en place : le centre est connu (l'onde de choc part de là).
        if (opening && listener != null) listener.onFolderOpened();
    }

    /** Applis liées d'une appli : même affichage qu'un dossier, dans le style choisi. */
    /** Lettres de la bulle : petites pastilles serrées, sur deux anneaux au plus. */
    private boolean compact;

    void openCompact(String title, int color, List<AppRepository.AppEntry> apps, float x, float y) {
        open(title, color, apps, x, y, false);
        compact = true;
        layout(apps);
        invalidate();
    }

    /**
     * Cherche la plus grande taille de pastille qui fait tenir toutes les lettres sur deux
     * anneaux (en éventail près d'un bord), puis les place : l'anneau intérieur d'abord.
     */
    private void layoutCompact(List<AppRepository.AppEntry> apps) {
        int n = apps.size();
        float base = store.folderIcon() * dp;
        float icon = 22 * dp;
        for (float s = 40 * dp; s >= 22 * dp; s -= 1 * dp) {
            int cap = 0;
            for (int ring = 0; ring < 2; ring++) {
                float r = 26 * dp + 10 * dp + s / 2f + ring * (s + 8 * dp);
                float[] arc = visibleArc(r);
                if (arc == null) continue;
                double len = Math.toRadians(arc[1]) * r;
                cap += arc[1] >= 360f ? (int) (len / (s + 5 * dp)) : (int) (len / (s + 5 * dp)) + 1;
            }
            if (cap >= n) {
                icon = s;
                break;
            }
        }
        iconFactor = icon / Math.max(1f, base);
        int placed = 0;
        for (int ring = 0; ring < 6 && placed < n; ring++) {
            float r = 26 * dp + 10 * dp + icon / 2f + ring * (icon + 8 * dp);
            float[] arc = visibleArc(r);
            if (arc == null) continue;
            double len = Math.toRadians(arc[1]) * r;
            boolean full = arc[1] >= 360f;
            int cap = full ? (int) (len / (icon + 5 * dp)) : (int) (len / (icon + 5 * dp)) + 1;
            // Deux anneaux : le premier plein, le second prend le reste.
            int take = Math.min(n - placed, Math.max(0, cap));
            if (take <= 0) continue;
            float da = full ? 360f / take : (take > 1 ? arc[1] / (take - 1) : 0f);
            float first = full ? -90f : (take > 1 ? arc[0] : arc[0] + arc[1] / 2f);
            for (int i = 0; i < take; i++) {
                double a = Math.toRadians(first + i * da);
                Spot s = new Spot();
                s.x = cx + (float) (r * Math.cos(a));
                s.y = cy + (float) (r * Math.sin(a));
                s.app = apps.get(placed + i);
                spots.add(s);
            }
            arcs.add(full ? new float[]{r, 0f, 360f} : new float[]{r, first, da * (take - 1)});
            placed += take;
        }
    }

    void openLinked(String title, int color, List<AppRepository.AppEntry> apps, float x, float y, int s) {
        open(title, color, apps, x, y, false);
        setStyle(s);
        layout(apps);
        invalidate();
    }

    void close() {
        closingMorph = parents.isEmpty() ? morphFrom : 0f; // le retour dans l'icône du dossier
        morphFrom = 0;
        removeCallbacks(longPress);
        removeCallbacks(subDwell);
        removeCallbacks(shortcutDwell);
        removeCallbacks(centerDwell);
        parents.clear();
        outgoing = null;
        boolean was = open;
        // Fermeture : le cercle se replie en tourbillon vers son centre et s'efface.
        if (was && store.speedFactor() != 0f && !spots.isEmpty()) {
            closing = snap();
            closingAt = SystemClock.uptimeMillis();
        }
        open = false;
        sticky = false;
        tracking = false;
        spots.clear();
        invalidate();
        if (was && listener != null) listener.onFolderClosed();
    }

    private void haptic(int type) {
        Haptics.play(this, type);
    }

    // ------------------------------------------------------------ mise en page

    private void layout(List<AppRepository.AppEntry> apps) {
        spots.clear();
        arcs.clear();
        int n = apps.size();
        if (n == 0) return;
        if (style != CIRCLE) {
            layoutPanel(apps);
            return;
        }
        if (compact) {
            layoutCompact(apps);
            return;
        }
        float scale = store.folderRadius() / 100f;
        float icon = iconPxBase();
        boolean labels = store.folderLabels();
        float spacing = Math.max(icon + 14 * dp, labels ? 70 * dp : 0);
        float step = icon + (labels ? 38 : 22) * dp;
        // Deux anneaux au plus : s'il manque de place, les icônes rapetissent jusqu'à tout faire tenir.
        if (store.flag("twoRings", true) && ringsCap(icon, spacing, step, scale) < n) {
            float s = icon;
            while (s > 24 * dp) {
                s -= dp;
                float sp = s + (labels ? 22 : 10) * dp, st = s + (labels ? 34 : 18) * dp;
                if (ringsCap(s, sp, st, scale) >= n) break;
            }
            iconFactor *= s / icon;
            icon = s;
            spacing = icon + (labels ? 22 : 10) * dp;
            step = icon + (labels ? 34 : 18) * dp;
        }
        int placed = 0;
        float r = Math.max(60 * dp, 88 * dp * scale) + (icon - 46 * dp) / 2f;
        for (int guard = 0; placed < n && guard < 10; guard++, r += step) {
            float[] arc = visibleArc(r);
            if (arc == null) continue;
            double len = Math.toRadians(arc[1]) * r;
            int cap = arc[1] >= 360f ? (int) (len / spacing) : (int) (len / spacing) + 1;
            int take = Math.min(n - placed, Math.max(0, cap));
            if (take <= 0) continue;
            boolean full = arc[1] >= 360f;
            float da = full ? 360f / take : (take > 1 ? arc[1] / (take - 1) : 0f);
            float first = full ? -90f : (take > 1 ? arc[0] : arc[0] + arc[1] / 2f);
            for (int i = 0; i < take; i++) {
                double a = Math.toRadians(first + i * da);
                Spot s = new Spot();
                s.x = cx + (float) (r * Math.cos(a));
                s.y = cy + (float) (r * Math.sin(a));
                s.app = apps.get(placed + i);
                spots.add(s);
            }
            arcs.add(full ? new float[]{r, 0f, 360f} : new float[]{r, first, da * (take - 1)});
            placed += take;
        }
    }

    /** Nombre d'icônes que contiennent les deux premiers anneaux visibles. */
    private int ringsCap(float icon, float spacing, float step, float scale) {
        int cap = 0, rings = 0;
        float r = Math.max(60 * dp, 88 * dp * scale) + (icon - 46 * dp) / 2f;
        for (int guard = 0; rings < 2 && guard < 10; guard++, r += step) {
            float[] arc = visibleArc(r);
            if (arc == null) continue;
            double len = Math.toRadians(arc[1]) * r;
            int c = arc[1] >= 360f ? (int) (len / spacing) : (int) (len / spacing) + 1;
            if (c <= 0) continue;
            cap += c;
            rings++;
        }
        return cap;
    }

    /**
     * Colonne, grille ou liste : un panneau collé au dossier, au-dessus ou en dessous selon la
     * place. La première appli est la plus proche du dossier (le doigt part de là).
     */
    private void layoutPanel(List<AppRepository.AppEntry> apps) {
        int n = apps.size();
        float icon = iconPxBase();
        boolean labels = style != COLUMN || store.folderLabels();
        float left = safe.left + 12 * dp, right = getWidth() - safe.right - 12 * dp;
        float top = Math.max(safe.top, 24 * dp) + 12 * dp, bottom = getHeight() - Math.max(safe.bottom, 16 * dp) - 12 * dp;
        float gap = 38 * dp, pad = 10 * dp;
        float above = cy - gap - top, below = bottom - (cy + gap);
        panelUp = above >= below;
        float avail = Math.max(icon, panelUp ? above : below);
        float cellW, cellH;
        if (style == LIST) {
            cellW = Math.min(250 * dp, right - left - 2 * pad);
            cellH = Math.max(icon, 34 * dp) + 14 * dp;
        } else if (style == GRID) {
            cellW = Math.max(icon + 24 * dp, 78 * dp);
            cellH = icon + 36 * dp;
        } else {
            cellW = icon + 18 * dp;
            cellH = icon + (labels ? 32 : 14) * dp;
        }
        int maxCols = Math.max(1, (int) ((right - left - 2 * pad) / cellW));
        int rowsFit = Math.max(1, (int) ((avail - 2 * pad) / cellH));
        int cols, rows;
        if (style == GRID) {
            cols = Math.min(maxCols, Math.max(Math.min(4, n), (n + rowsFit - 1) / rowsFit));
            rows = (n + cols - 1) / cols;
        } else {
            rows = Math.min(n, rowsFit);
            cols = Math.min(maxCols, (n + rows - 1) / rows);
        }
        rows = Math.min(rows, rowsFit);
        int count = Math.min(n, rows * cols);
        float pw = cols * cellW + 2 * pad, ph = rows * cellH + 2 * pad;
        float px = Math.max(left, Math.min(right - pw, cx - pw / 2f));
        float py = panelUp ? cy - gap - ph : cy + gap;
        py = Math.max(top, Math.min(bottom - ph, py));
        panel.set(px, py, px + pw, py + ph);
        for (int i = 0; i < count; i++) {
            int c, r;
            if (style == GRID) {
                c = i % cols;
                r = i / cols;
            } else {
                c = i / rows;
                r = i % rows;
            }
            if (panelUp) r = rows - 1 - r; // la première appli au plus près du dossier
            Spot s = new Spot();
            s.l = px + pad + c * cellW;
            s.t = py + pad + r * cellH;
            s.r = s.l + cellW;
            s.b = s.t + cellH;
            if (style == LIST) {
                s.x = s.l + 10 * dp + icon / 2f;
                s.y = (s.t + s.b) / 2f;
            } else {
                s.x = (s.l + s.r) / 2f;
                s.y = (s.t + s.b) / 2f - (labels ? 9 * dp : 0);
            }
            s.app = apps.get(i);
            spots.add(s);
        }
    }

    /** Plus grande portion du cercle de rayon r qui tient dans l'écran : {début, balayage}. */
    private float[] visibleArc(float r) {
        float m = 34 * dp;
        float left = safe.left + m, top = Math.max(safe.top, 24 * dp) + m;
        float right = getWidth() - safe.right - m, bottom = getHeight() - Math.max(safe.bottom, 16 * dp) - m;
        boolean[] ok = new boolean[360];
        int count = 0;
        for (int a = 0; a < 360; a++) {
            double t = Math.toRadians(a);
            float x = cx + (float) (r * Math.cos(t)), y = cy + (float) (r * Math.sin(t));
            ok[a] = x >= left && x <= right && y >= top && y <= bottom;
            if (ok[a]) count++;
        }
        if (count == 360) return new float[]{-90f, 360f};
        if (count == 0) return null;
        int bestStart = 0, bestLen = 0;
        for (int a = 0; a < 360; a++) {
            if (!ok[a] || ok[(a + 359) % 360]) continue;
            int len = 0;
            while (len < 360 && ok[(a + len) % 360]) len++;
            if (len > bestLen) {
                bestLen = len;
                bestStart = a;
            }
        }
        if (bestLen > 4) return new float[]{bestStart + 1, bestLen - 3};
        return new float[]{bestStart, Math.max(0, bestLen - 1)};
    }

    private int spotAt(float x, float y) {
        if (style != CIRCLE) {
            for (int i = 0; i < spots.size(); i++) {
                Spot s = spots.get(i);
                if (x >= s.l && x < s.r && y >= s.t && y < s.b) return i;
            }
        }
        int best = -1;
        // Zone de toucher généreuse : on prend l'icône la plus proche, même un peu à côté.
        double bestD = Math.max(36 * dp, iconPxBase() * 0.95f);
        for (int i = 0; i < spots.size(); i++) {
            double d = Math.hypot(x - spots.get(i).x, y - spots.get(i).y);
            if (d < bestD) {
                bestD = d;
                best = i;
            }
        }
        return best;
    }

    // ------------------------------------------------------------ toucher

    boolean handleTouch(MotionEvent e) {
        if (!open) return true;
        float x = e.getX(), y = e.getY();
        lastX = x;
        lastY = y;
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                tracking = true;
                prevX = curX = x;
                prevY = curY = y;
                prevT = curT = e.getEventTime();
                downX = x;
                downY = y;
                moved = false;
                if (sticky) {
                    hover = spotAt(x, y);
                    if (hover < 0) {
                        int ph = parentSpotAt(x, y);
                        if (ph >= 0) { // toucher une appli du dossier parent, en fond
                            back();
                            hover = ph;
                        }
                    }
                    holdX = x;
                    holdY = y;
                    if (hover >= 0) postDelayed(longPress, LONG_PRESS_MS);
                    else if (Math.hypot(x - cx, y - cy) > 34 * dp) close();
                    invalidate();
                }
                return true;

            case MotionEvent.ACTION_MOVE:
                if (!tracking) return true;
                if (e.getEventTime() - curT > 8) { // deux positions récentes : la vitesse du doigt
                    prevX = curX;
                    prevY = curY;
                    prevT = curT;
                    curX = x;
                    curY = y;
                    curT = e.getEventTime();
                }
                if (!moved && Math.hypot(x - downX, y - downY) > 10 * dp) moved = true;
                int h = spotAt(x, y);
                if (!parents.isEmpty()) {
                    float dc = (float) Math.hypot(x - cx, y - cy);
                    if (dc > 44 * dp) leftCenter = true;
                    if (h < 0) {
                        int ph = parentSpotAt(x, y);
                        if (ph >= 0) { // revenu sur le dossier parent dans le même glissé
                            back();
                            h = spotAt(x, y);
                        } else if (leftCenter && dc < 30 * dp) {
                            if (!pendingCenter) {
                                pendingCenter = true;
                                postDelayed(centerDwell, 350);
                            }
                        } else if (pendingCenter) {
                            pendingCenter = false;
                            removeCallbacks(centerDwell);
                        }
                    }
                }
                if (h != hover) {
                    hover = h;
                    if (h >= 0) {
                        haptic(HapticFeedbackConstants.CLOCK_TICK);
                        spots.get(h).pingAt = SystemClock.uptimeMillis(); // l'onde de survol part
                    }
                    removeCallbacks(subDwell);
        removeCallbacks(shortcutDwell);
                    // Une lettre s'ouvre presque tout de suite ; un sous-dossier après un instant.
                    removeCallbacks(shortcutDwell);
                    if (h >= 0 && isSub(spots.get(h))) {
                        postDelayed(subDwell, Store.isLetter(spots.get(h).app.component) ? 220 : 450);
                    } else if (h >= 0 && store.flag("wheelShortcuts", true)) {
                        postDelayed(shortcutDwell, 750);
                    }
                    invalidate();
                }
                // Un doigt qui glisse ne soulève jamais d'appli : seul l'appui long commencé
                // directement sur l'appli (cercle resté ouvert) le fait. Au lâcher, l'appli s'ouvre.
                if (Math.hypot(x - holdX, y - holdY) > 12 * dp) removeCallbacks(longPress);
                trail[trailHead][0] = x;
                trail[trailHead][1] = y;
                trail[trailHead][2] = SystemClock.uptimeMillis();
                trailHead = (trailHead + 1) % trail.length;
                invalidate(); // l'effet loupe suit le doigt
                return true;

            case MotionEvent.ACTION_UP:
                removeCallbacks(longPress);
                removeCallbacks(subDwell);
        removeCallbacks(shortcutDwell);
                removeCallbacks(centerDwell);
                pendingCenter = false;
                if (!tracking) return true;
                tracking = false;
                int hit = spotAt(x, y);
                if (hit < 0 && moved && style == CIRCLE) hit = flingTarget(x, y, e.getEventTime());
                if (hit >= 0 && (moved || sticky)) {
                    launch(spots.get(hit));
                } else if (sticky && !moved && hit < 0 && Math.hypot(x - cx, y - cy) <= 34 * dp) {
                    if (!parents.isEmpty()) back(); // centre d'un sous-dossier : retour au parent
                    else close(); // toucher le centre referme
                } else {
                    sticky = true; // le cercle reste ouvert pour un toucher
                    hover = -1;
                    invalidate();
                }
                return true;

            case MotionEvent.ACTION_CANCEL:
                removeCallbacks(longPress);
                tracking = false;
                close();
                return true;
        }
        return true;
    }

    private void launch(Spot s) {
        if (isSub(s) && subOpener != null) {
            enterSub(s);
            makeSticky(); // ouvert d'un toucher ou d'un lâcher : il attend le choix
            return;
        }
        if (listener == null) return;
        int[] loc = new int[2];
        getLocationOnScreen(loc);
        int half = (int) (24 * dp);
        int sx = (int) s.x + loc[0], sy = (int) s.y + loc[1];
        if (Store.isShortcut(s.app.component)) {
            // Raccourci : il s'ouvre directement (nouveau message, itinéraire…).
            android.content.pm.ShortcutInfo info = shortcutMap.get(s.app.component.getClassName());
            if (info != null) {
                if (android.os.Build.VERSION.SDK_INT >= 30) haptic(HapticFeedbackConstants.CONFIRM);
                Shortcuts.start(getContext(), info, new Rect(sx - half, sy - half, sx + half, sy + half));
            }
            int idx = spots.indexOf(s);
            close();
            if (closing != null) burst = idx;
            return;
        }
        if (android.os.Build.VERSION.SDK_INT >= 30) haptic(HapticFeedbackConstants.CONFIRM);
        if (realFolder && folder != null) store.setText("lastIn_" + folder, Store.key(s.app.component));
        listener.onFolderLaunch(s.app, new Rect(sx - half, sy - half, sx + half, sy + half));
        int idx = spots.indexOf(s);
        close();
        // Lancement : l'icône choisie grossit et s'efface, les autres s'envolent vers l'extérieur.
        if (closing != null) burst = idx;
    }

    private int burst = -1;  // icône lancée pendant la fermeture (-1 : repli normal)
    private float burstE = 1f; // avancement de l'éclat (1 → 0)

    // ------------------------------------------------------------ dessin

    @Override
    protected void onDraw(Canvas canvas) {
        if (!open) {
            drawClosing(canvas);
            return;
        }
        closing = null;
        float f = store.speedFactor();
        long now = SystemClock.uptimeMillis();
        float t = f == 0f ? 1f : Math.min(1f, (now - openedAt) / (280f * f));
        // Courbe « ressort » : part vite, dépasse un peu, se pose.
        // Part très vite (impression de vitesse), se pose en douceur.
        float ease = t >= 1f ? 1f : (float) (1 - Math.pow(1 - t, 4));
        float td = f == 0f ? 1f : Math.min(1f, (now - dimAt) / (200f * f));
        // Assombrissement en halo : un peu plus clair autour du dossier, plus dense au loin.
        float dim = store.dimPercent() / 100f * (1f - (1f - td) * (1f - td));
        if (dim > 0f) {
            float reach = (float) Math.hypot(getWidth(), getHeight()) * 0.75f;
            float ox = parents.isEmpty() ? cx : parents.peekLast().cx, oy = parents.isEmpty() ? cy : parents.peekLast().cy;
            // Le dégradé n'est recréé que si le centre change ; l'intensité passe par l'opacité.
            if (veilShader == null || ox != veilX || oy != veilY) {
                veilX = ox;
                veilY = oy;
                veilShader = new android.graphics.RadialGradient(ox, oy, Math.max(1f, reach),
                        new int[]{0xC7000000, 0xFF000000}, new float[]{0.15f, 1f}, android.graphics.Shader.TileMode.CLAMP);
            }
            veil.setShader(veilShader);
            veil.setAlpha((int) (255 * Math.min(1f, dim * 1.12f)));
            canvas.drawPaint(veil);
        }
        glowMoving = false;
        boolean animating = t < 1f || td < 1f;

        // Retour : le sous-dossier se replie vers son centre et s'efface, le parent revient.
        float back = 1f;
        if (outgoing != null) {
            back = f == 0f ? 1f : Math.min(1f, (now - outgoingAt) / (180f * f));
            if (back >= 1f) outgoing = null;
            else animating = true;
        }

        // Dossier parent en fond, estompé (on peut y revenir en glissant dessus).
        if (!parents.isEmpty()) {
            Level cur = snap();
            int hv = hover;
            hover = -1;
            // Travelling : le parent grossit un peu autour du sous-dossier, comme si on entrait dedans.
            canvas.save();
            float zoom = 1f + 0.06f * ease;
            canvas.scale(zoom, zoom, cur.cx, cur.cy);
            apply(parents.peek());
            drawLevel(canvas, 1f, 1f - 0.72f * ease, false);
            canvas.restore();
            apply(cur);
            hover = hv;
        }
        if (outgoing != null) {
            Level cur = snap();
            int hv = hover;
            hover = -1;
            apply(outgoing);
            float e = 1f - back;
            drawLevel(canvas, 0.5f + 0.5f * e, e, false);
            apply(cur);
            hover = hv;
        }
        // Onde qui part du centre à l'ouverture.
        if (t < 1f && parents.isEmpty()) {
            float wr = (float) Math.hypot(getWidth(), getHeight()) * 0.5f * ease;
            edge.setColor(store.accent());
            edge.setAlpha((int) (90 * (1f - t)));
            edge.setStrokeWidth(3 * dp * (1f - t) + dp);
            canvas.drawCircle(cx, cy, wr, edge);
            edge.setStrokeWidth(Math.max(1f, dp * 0.8f));
            // Étincelles emportées par l'onde, chacune à sa vitesse.
            fill.setColor(store.accent());
            for (int i = 0; i < 18; i++) {
                double seed = Math.sin(i * 12.9898 + openedAt * 0.001) * 43758.5453;
                float rnd = (float) (seed - Math.floor(seed));
                double ang = i * Math.PI * 2 / 18 + rnd * 0.6;
                float pr = wr * (0.45f + 0.5f * rnd);
                fill.setAlpha((int) (220 * (1f - t) * (1f - t)));
                canvas.drawCircle(cx + (float) Math.cos(ang) * pr, cy + (float) Math.sin(ang) * pr,
                        (1.5f + 2f * rnd) * dp * (1f - t * 0.7f), fill);
            }
        }
        // Ouverture liquide : l'icône du dossier fond en goutte qui s'étale en tremblant jusqu'à
        // l'anneau, puis s'efface quand les icônes arrivent.
        if (parents.isEmpty() && f != 0f && store.flag("liquidOpen", true)) {
            float lt = (now - openedAt) / (420f * f);
            if (lt < 1f && style == CIRCLE && !arcs.isEmpty()) {
                float outer = 0;
                for (float[] arc : arcs) outer = Math.max(outer, arc[0]);
                float start = Math.max(18 * dp, morphFrom * 0.5f);
                float grow = 1f - (float) Math.pow(1f - Math.min(1f, lt * 1.6f), 3);
                float rad = start + (outer + band.getStrokeWidth() * 0.5f - start) * grow;
                float wob = (1f - lt) * 0.09f;
                liquid.reset();
                int n = 48;
                for (int i = 0; i <= n; i++) {
                    double ang = i * Math.PI * 2 / n;
                    float rr = rad * (1f + wob * (float) (Math.sin(ang * 3 + lt * 14) * 0.6 + Math.sin(ang * 5 - lt * 19) * 0.4));
                    float px = cx + (float) Math.cos(ang) * rr, py = cy + (float) Math.sin(ang) * rr;
                    if (i == 0) liquid.moveTo(px, py);
                    else liquid.lineTo(px, py);
                }
                liquid.close();
                int base = tint(store.folderBg() | 0xFF000000, color, 0.35f);
                liquidPaint.setShader(new android.graphics.RadialGradient(cx - rad * 0.3f, cy - rad * 0.35f, rad * 1.4f,
                        new int[]{Tools.blend(base, Color.WHITE, 0.25f), base, Tools.blend(base, Color.BLACK, 0.3f)},
                        new float[]{0f, 0.55f, 1f}, android.graphics.Shader.TileMode.CLAMP));
                liquidPaint.setAlpha((int) (235 * (1f - lt) * (1f - lt)));
                canvas.drawPath(liquid, liquidPaint);
                animating = true;
            }
        }

        // Reflets (comme sur l'accueil) : un éclat balaie le cercle à l'ouverture, puis la bande
        // suit l'inclinaison du téléphone. Ils ne se posent que sur le cercle et ses icônes.
        int gm = store.num("glint", 1);
        float sw = gm == 0 || f == 0f ? 2f : Math.max(0f, (now - openedAt - 120) / (750f * f));
        float shown = gm == 0 ? 0f : Math.min(1f, (float) Math.hypot(tiltX, tiltY) * 2.2f);
        boolean glintLayer = sw < 1f || shown > 0.02f;
        int sc = glintLayer ? canvas.saveLayer(0, 0, getWidth(), getHeight(), null) : -1;
        drawLevel(canvas, ease, outgoing != null ? 0.28f + 0.72f * back : 1f, true);
        if (glintLayer) {
            if (shown > 0.02f) {
                HomeGrid.glint(canvas, glintPaint, getWidth(), getHeight(), gm,
                        0.5f + tiltX * 0.75f + tiltY * 0.55f, shown * 0.85f);
            }
            if (sw < 1f) {
                float k = 1f - (1f - sw) * (1f - sw);
                HomeGrid.glint(canvas, glintPaint, getWidth(), getHeight(), gm, -0.35f + 1.7f * k, 0.8f);
                animating = true;
            }
            canvas.restoreToCount(sc);
        }
        drawTrail(canvas);
        if (animating || glowMoving) postInvalidateOnAnimation();
    }

    /** Le cercle qui vient de se fermer : il se replie en tourbillon et le voile s'en va. */
    private void drawClosing(Canvas canvas) {
        if (closing == null) return;
        float f = store.speedFactor();
        float t = Math.min(1f, (SystemClock.uptimeMillis() - closingAt) / (170f * Math.max(0.1f, f)));
        if (t >= 1f) {
            closing = null;
            burst = -1;
            closingMorph = 0f;
            return;
        }
        float e = 1f - t * t; // reste visible au début, part vite à la fin
        float dim = store.dimPercent() / 100f * e;
        canvas.drawColor(Color.argb((int) (255 * dim), 0, 0, 0));
        Level cur = snap();
        int hv = hover;
        hover = -1;
        apply(closing);
        if (burst >= 0) {
            burstE = e;
            drawLevel(canvas, 1f, e, false);
            burstE = 1f;
        } else if (closingMorph > 0f) {
            // Retour : les 4 premières rentrent à leur place dans l'icône du dossier.
            morphFrom = closingMorph;
            morphBack = true;
            drawLevel(canvas, e, Math.min(1f, e * 1.6f), false);
            morphBack = false;
            morphFrom = 0f;
        } else {
            closingSpin = (1f - e) * 0.6f;
            drawLevel(canvas, 0.35f + 0.65f * e, e, false);
            closingSpin = 0f;
        }
        apply(cur);
        hover = hv;
        postInvalidateOnAnimation();
    }

    private float closingSpin; // rotation (radians) du repli
    private float prevX, prevY, curX, curY;
    private long prevT, curT;

    /**
     * Pichenette : le doigt part vite vers une appli et se lève avant de l'atteindre. On suit
     * la direction du geste et on prend l'appli la plus proche de cette trajectoire, devant.
     */
    private int flingTarget(float x, float y, long t) {
        float dt = Math.max(1, t - prevT);
        float vx = (x - prevX) / dt, vy = (y - prevY) / dt;
        float speed = (float) Math.hypot(vx, vy);
        if (speed < 1.1f || t - curT > 80) return -1; // geste trop lent, ou doigt arrêté avant de lever
        if (Math.hypot(downX - cx, downY - cy) > 80 * dp) return -1; // seulement un geste parti du centre
        float ux = vx / speed, uy = vy / speed;
        int best = -1;
        float bestD = Float.MAX_VALUE, reach = iconPxBase() * 0.9f + 12 * dp;
        for (int i = 0; i < spots.size(); i++) {
            Spot s = spots.get(i);
            float ax = s.x - x, ay = s.y - y;
            float along = ax * ux + ay * uy;               // devant le doigt
            if (along <= 0 || along > 260 * dp) continue;
            float perp = Math.abs(ax * uy - ay * ux);      // écart à la trajectoire
            if (perp > reach) continue;
            float score = perp * 2f + along * 0.25f;
            if (score < bestD) {
                bestD = score;
                best = i;
            }
        }
        return best;
    }
    private String lastTitle;
    private long titleAt;

    /** Dessine le niveau courant : déploiement {@code ease}, opacité {@code a}. */
    private String lastKey; // dernière appli ouverte depuis le dossier affiché
    /** Traînée lumineuse du doigt : {x, y, heure} (anneau circulaire). */
    private final float[][] trail = new float[18][3];
    private int trailHead;

    private void drawTrail(Canvas canvas) {
        if (!tracking || store.speedFactor() == 0f) return;
        long now = SystemClock.uptimeMillis();
        int accent = store.accent();
        boolean any = false;
        for (int i = 0; i < trail.length; i++) {
            float[] t = trail[i];
            float age = (now - t[2]) / 380f;
            if (t[2] == 0 || age >= 1f) continue;
            any = true;
            float k = 1f - age;
            shadow.setColor(accent);
            shadow.setAlpha((int) (90 * k * k));
            canvas.drawCircle(t[0], t[1], (10 + 6 * k) * dp * k, shadow);
            shadow.setColor(Color.WHITE);
            shadow.setAlpha((int) (200 * k * k));
            canvas.drawCircle(t[0], t[1], 2.2f * dp * k, shadow);
        }
        if (any) glowMoving = true;
    }

    private void drawLevel(Canvas canvas, float ease, float a, boolean full) {
        if (full) lastKey = realFolder && folder != null ? store.text("lastIn_" + folder) : null;
        boolean labels = store.folderLabels();
        float iconPx = iconPxBase();
        // L'anneau prend une légère teinte de la couleur du dossier.
        int tinted = tint(0xFF000000 | store.folderBg(), color, 0.16f);
        band.setColor(tinted);
        band.setAlpha((int) (255 * store.folderBgAlpha() / 100f * ease * a));
        band.setStrokeWidth(iconPx + (compact ? 8 : labels ? 34 : 16) * dp);
        if (style != CIRCLE && !spots.isEmpty()) {
            fill.setColor(tinted);
            fill.setAlpha((int) (255 * store.folderBgAlpha() / 100f * ease * a));
            float rr = 22 * dp;
            canvas.drawRoundRect(panel, rr, rr, fill);
            edge.setColor(Color.WHITE);
            edge.setAlpha((int) (46 * ease * a));
            canvas.drawRoundRect(panel, rr, rr, edge);
        }
        for (float[] arc : arcs) {
            float r = arc[0] * (0.5f + 0.5f * ease);
            float hw = band.getStrokeWidth() / 2f;
            edge.setColor(Color.WHITE);
            if (arc[2] >= 360f && ease < 1f) {
                // L'anneau se dessine en tournant depuis le haut.
                oval.set(cx - r, cy - r, cx + r, cy + r);
                canvas.drawArc(oval, -90f + closingSpin * 57.3f, 360f * ease, false, band);
            } else if (arc[2] >= 360f) {
                canvas.drawCircle(cx, cy, r, band);
                edge.setAlpha((int) (46 * ease * a));
                canvas.drawCircle(cx, cy, r + hw, edge);
                edge.setAlpha((int) (20 * ease * a));
                if (r - hw > 4 * dp) canvas.drawCircle(cx, cy, r - hw, edge);
            } else {
                oval.set(cx - r, cy - r, cx + r, cy + r);
                canvas.drawArc(oval, arc[1], arc[2], false, band);
                edge.setAlpha((int) (46 * ease * a));
                oval.set(cx - r - hw, cy - r - hw, cx + r + hw, cy + r + hw);
                canvas.drawArc(oval, arc[1], arc[2], false, edge);
            }
        }

        // Reflet : une lueur fait lentement le tour de l'anneau tant que le cercle est ouvert.
        if (full && ease >= 1f && style == CIRCLE && !arcs.isEmpty() && store.speedFactor() != 0f) {
            float rot = (SystemClock.uptimeMillis() % 6000) / 6000f * 360f;
            if (sheenShader == null || sheenX != cx || sheenY != cy) {
                sheenX = cx;
                sheenY = cy;
                sheenShader = new android.graphics.SweepGradient(cx, cy,
                        new int[]{0x00FFFFFF, 0x00FFFFFF, 0x22FFFFFF, 0x00FFFFFF, 0x00FFFFFF},
                        new float[]{0f, 0.38f, 0.5f, 0.62f, 1f});
            }
            sheenMatrix.setRotate(rot, cx, cy);
            sheenShader.setLocalMatrix(sheenMatrix);
            Paint sp = sheenPaint;
            sp.setStyle(Paint.Style.STROKE);
            sp.setStrokeWidth(band.getStrokeWidth());
            sp.setShader(sheenShader);
            sp.setAlpha((int) (255 * a));
            for (float[] arc : arcs) {
                oval.set(cx - arc[0], cy - arc[0], cx + arc[0], cy + arc[0]);
                if (arc[2] >= 360f) canvas.drawCircle(cx, cy, arc[0], sp);
                else canvas.drawArc(oval, arc[1], arc[2], false, sp);
            }
            glowMoving = true;
        }

        float half = iconPx / 2f;
        // Léger rebond en fin de déploiement.
        float spring = ease < 1f ? ease + 0.09f * (float) Math.sin(ease * Math.PI) : 1f;
        for (int i = 0; i < spots.size(); i++) {
            Spot s = spots.get(i);
            float k = Math.max(0f, Math.min(1f, ease * 1.4f - 0.4f * i / Math.max(1, spots.size())));
            boolean morphing = morphFrom > 0 && i < 4 && (full || morphBack) && parents.isEmpty() && ease < 1f;
            if (morphing) k = 1f; // visibles dès le départ : elles sortent du dossier
            if (k <= 0f) continue;
            float ks = Math.min(1.06f, k * spring / Math.max(0.0001f, ease));
            // Entrée en tourbillon : chaque icône arrive en tournant autour du centre.
            float dx0 = s.x - cx, dy0 = s.y - cy;
            float swirl = (1f - Math.min(1f, ks)) * -0.55f + closingSpin;
            float cs = (float) Math.cos(swirl), sn = (float) Math.sin(swirl);
            float rr = 0.35f + 0.65f * ks;
            float x = cx + (dx0 * cs - dy0 * sn) * rr, y = cy + (dx0 * sn + dy0 * cs) * rr;
            // Morphing : les 4 premières applis partent de leur place dans l'icône du dossier.
            float morph = 0f;
            if (morphing) {
                float q = morphFrom * 0.23f;
                float sx0 = cx + (i % 2 == 0 ? -q : q), sy0 = cy + (i < 2 ? -q : q);
                float mt = (float) (1 - Math.pow(1 - Math.min(1f, ease * 1.05f), 3));
                x = sx0 + (s.x - sx0) * mt;
                y = sy0 + (s.y - sy0) * mt;
                morph = 1f - mt;
            }
            // Cercle resté ouvert : les icônes flottent doucement, chacune à son rythme.
            if (full && sticky && !tracking && ease >= 1f && store.speedFactor() != 0f) {
                double ph = SystemClock.uptimeMillis() / 900.0 + i * 1.7;
                x += (float) Math.cos(ph * 0.8) * 1.2f * dp;
                y += (float) Math.sin(ph) * 1.8f * dp;
                glowMoving = true;
            }
            // Survol progressif : l'icône grossit et son halo apparaît en douceur.
            float target = full && i == hover ? 1f : 0f;
            if (Math.abs(target - s.glow) > 0.01f) {
                s.glow += (target - s.glow) * 0.32f;
                glowMoving = true;
            } else s.glow = target;
            float gl = full ? s.glow : 0f;
            // Effet loupe : les icônes proches du doigt grossissent, comme un dock.
            float mag = 0f;
            if (full && tracking && style == CIRCLE) {
                float d = (float) Math.hypot(lastX - s.x, lastY - s.y);
                float reach = Math.max(70 * dp, iconPx * 1.9f);
                if (d < reach) mag = (1f - d / reach) * (1f - d / reach);
            }
            if (Math.abs(mag - s.mag) > 0.01f) {
                s.mag += (mag - s.mag) * 0.35f;
                glowMoving = true;
            } else s.mag = mag;
            float hh = half * (1f + 0.12f * gl + 0.22f * s.mag) * (0.6f + 0.4f * k);
            if (morph > 0f) {
                // Taille de départ : la mini-icône du dossier, puis la taille du cercle.
                float mini = morphFrom * 0.21f;
                hh = mini + (half - mini) * (1f - morph);
            }
            // Récentes : plus l'appli est ancienne, plus elle est petite et pâle.
            float age = "Récentes".equals(folder) && !realFolder && spots.size() > 1 ? i / (float) (spots.size() - 1) : 0f;
            hh *= 1f - 0.22f * age;
            // Aimant : l'appli survolée est attirée vers le doigt.
            if (gl > 0.01f && full && tracking) {
                x += (lastX - x) * 0.22f * gl;
                y += (lastY - y) * 0.22f * gl;
            }
            // Les voisines s'écartent du doigt pour laisser de la place à l'icône agrandie.
            if (s.mag > 0.01f && full) {
                float ddx = x - lastX, ddy = y - lastY, d = (float) Math.hypot(ddx, ddy);
                if (d > 1f) {
                    float push = 16 * dp * s.mag * (1f - s.mag) * 2.2f;
                    x += ddx / d * push;
                    y += ddy / d * push;
                }
            }
            // Onde de survol : un anneau jaillit de l'icône quand le doigt arrive dessus.
            if (full && s.pingAt > 0 && store.speedFactor() != 0f) {
                float pt = (SystemClock.uptimeMillis() - s.pingAt) / 300f;
                if (pt < 1f) {
                    edge.setColor(store.accent());
                    edge.setAlpha((int) (200 * (1f - pt) * a));
                    edge.setStrokeWidth(2.5f * dp * (1f - pt) + 0.5f * dp);
                    canvas.drawCircle(x, y, hh + (6 + 22 * pt) * dp, edge);
                    edge.setStrokeWidth(Math.max(1f, dp * 0.8f));
                    glowMoving = true;
                } else s.pingAt = 0;
            }
            if (burst >= 0 && closing != null && !full) {
                float out = 1f - burstE;
                if (i == burst) {
                    hh *= 1f + 0.7f * out;            // l'appli lancée grossit vers l'utilisateur
                } else {
                    x = cx + (x - cx) * (1f + 0.8f * out); // les autres s'envolent
                    y = cy + (y - cy) * (1f + 0.8f * out);
                    hh *= 1f - 0.3f * out;
                }
            }
            if (gl > 0.01f) {
                fill.setColor(store.accent());
                if (style == LIST || style == GRID) {
                    fill.setAlpha((int) (105 * gl * a));
                    oval.set(s.l + 3 * dp, s.t + 3 * dp, s.r - 3 * dp, s.b - 3 * dp);
                    canvas.drawRoundRect(oval, 14 * dp, 14 * dp, fill);
                } else {
                    fill.setAlpha((int) (45 * gl * a));
                    canvas.drawCircle(x, y, hh + 13 * dp * gl, fill);
                    fill.setAlpha((int) (120 * gl * a));
                    canvas.drawCircle(x, y, hh + 6 * dp, fill);
                    // Anneau en orbite : deux arcs lumineux qui tournent autour de l'icône.
                    float orb = (SystemClock.uptimeMillis() % 1600) / 1600f * 360f;
                    edge.setColor(Color.WHITE);
                    edge.setAlpha((int) (190 * gl * a));
                    edge.setStrokeWidth(2 * dp);
                    edge.setStrokeCap(Paint.Cap.ROUND);
                    oval.set(x - hh - 10 * dp, y - hh - 10 * dp, x + hh + 10 * dp, y + hh + 10 * dp);
                    canvas.drawArc(oval, orb, 70f, false, edge);
                    canvas.drawArc(oval, orb + 180f, 70f, false, edge);
                    edge.setStrokeWidth(Math.max(1f, dp * 0.8f));
                    edge.setStrokeCap(Paint.Cap.BUTT);
                    glowMoving = true;
                }
            }
            Drawable icon = s.app.icon;
            if (icon != null && full) {
                // Ombre portée douce sous l'icône : elle flotte au-dessus de l'anneau.
                shadow.setColor(Color.BLACK);
                shadow.setAlpha((int) (60 * k * a));
                oval.set(x - hh * 0.82f, y + hh * 0.62f, x + hh * 0.82f, y + hh * 1.08f);
                canvas.drawOval(oval, shadow);
            }
            if (icon != null) {
                icon.setBounds((int) (x - hh), (int) (y - hh), (int) (x + hh), (int) (y + hh));
                icon.setAlpha((int) (255 * k * a * (1f - 0.35f * age)));
                icon.draw(canvas);
                icon.setAlpha(255);
            }
            if (full && realFolder && lastKey != null && lastKey.equals(Store.key(s.app.component))) {
                // Repère : la dernière appli ouverte depuis ce dossier.
                float dx = x - hh * 0.78f, dy = y + hh * 0.78f;
                shadow.setColor(0xE614161C);
                shadow.setAlpha((int) (230 * k * a));
                canvas.drawCircle(dx, dy, 5.5f * dp, shadow);
                shadow.setColor(store.accent());
                shadow.setAlpha((int) (255 * k * a));
                canvas.drawCircle(dx, dy, 3.6f * dp, shadow);
            }
            if (full) {
                Badges.draw(getContext(), canvas, x, y, hh, Badges.count(getContext(), s.app));
                if (Badges.isNew(getContext(), s.app)) {
                    Badges.fresh(getContext(), canvas, x, y, hh, s.app, store.speedFactor() != 0f);
                    glowMoving = true;
                }
            }

            if (style == LIST) {
                rowText.setAlpha((int) (255 * k * a));
                float tx = x + hh + 12 * dp;
                CharSequence nm = TextUtils.ellipsize(s.app.label, rowText, s.r - tx - 10 * dp, TextUtils.TruncateAt.END);
                canvas.drawText(nm, 0, nm.length(), tx, y + 5 * dp, rowText);
            } else if ((labels || style == GRID) && !Store.isLetter(s.app.component)) {
                small.setAlpha((int) (255 * k * a));
                float w = style == GRID ? (s.r - s.l - 6 * dp) : 64 * dp;
                CharSequence nm = TextUtils.ellipsize(s.app.label, small, w, TextUtils.TruncateAt.END);
                // Petite pastille sombre derrière le nom : lisible sur n'importe quel fond.
                float lw = small.measureText(nm, 0, nm.length());
                float ly = y + hh + 14 * dp;
                shadow.setColor(Color.BLACK);
                shadow.setAlpha((int) (110 * k * a));
                oval.set(x - lw / 2 - 5 * dp, ly - 10 * dp, x + lw / 2 + 5 * dp, ly + 3.5f * dp);
                canvas.drawRoundRect(oval, 7 * dp, 7 * dp, shadow);
                canvas.drawText(nm, 0, nm.length(), x, ly, small);
            }
        }
        rowText.setAlpha(255);
        small.setAlpha(255);

        // Centre : la pastille du dossier, avec le nom de l'appli survolée ou du dossier.
        float cr = 26 * dp * (0.6f + 0.4f * Math.min(1.05f, spring));
        fill.setColor(color);
        fill.setAlpha((int) (70 * a));
        canvas.drawCircle(cx, cy, cr + 5 * dp, fill); // halo de la couleur du dossier
        fill.setAlpha((int) (255 * a));
        canvas.drawCircle(cx, cy, cr, fill);
        // Relief : un reflet clair en haut à gauche, une ombre en bas à droite.
        shadow.setColor(Color.WHITE);
        shadow.setAlpha((int) (60 * a));
        oval.set(cx - cr * 0.7f, cy - cr * 0.85f, cx + cr * 0.25f, cy - cr * 0.15f);
        canvas.drawOval(oval, shadow);
        shadow.setColor(Color.BLACK);
        shadow.setAlpha((int) (40 * a));
        canvas.drawArc(cx - cr, cy - cr, cx + cr, cy + cr, 20f, 120f, false, shadow);
        edge.setColor(Color.WHITE);
        edge.setAlpha((int) (90 * a));
        canvas.drawCircle(cx, cy, cr, edge);
        if (!full) return;
        // Dans la pastille : l'initiale du dossier, ou la flèche de retour d'un sous-dossier.
        String mark = !parents.isEmpty() ? "‹" : folder == null || folder.isEmpty() ? "" : folder.substring(0, 1).toUpperCase();
        boolean lightDisc = Color.luminance(color) > 0.55f;
        float ts = text.getTextSize();
        text.setTextSize(ts * 1.35f);
        text.setColor(lightDisc ? 0xFF15171C : Color.WHITE);
        text.setAlpha((int) (235 * a));
        canvas.drawText(mark, cx - (parents.isEmpty() ? 0 : dp), cy + text.getTextSize() * 0.35f, text);
        text.setTextSize(ts);
        text.setColor(Color.WHITE);
        text.setAlpha(255);
        // Grille et liste montrent déjà les noms ; nom du dossier seulement s'il est affiché.
        // Lettres de la bulle : pas d'étiquette, elle cacherait l'anneau intérieur.
        boolean hoverName = hover >= 0 && (style == CIRCLE || style == COLUMN) && !compact;
        String title = hoverName ? spots.get(hover).app.label : showName && !compact ? folder : null;
        if (title == null) return;
        CharSequence s = TextUtils.ellipsize(title, text, 220 * dp, TextUtils.TruncateAt.END);
        // Nouvelle étiquette : elle rebondit (grossit un peu puis se pose).
        if (!title.equals(lastTitle)) {
            lastTitle = title;
            titleAt = SystemClock.uptimeMillis();
        }
        float pt = Math.min(1f, (SystemClock.uptimeMillis() - titleAt) / 260f);
        float pop = store.speedFactor() == 0f ? 1f : 1f + 0.14f * (float) Math.sin(pt * Math.PI) * (1f - pt * 0.3f);
        if (pt < 1f) glowMoving = true;
        float tw = text.measureText(s, 0, s.length());
        float ty = cy - 40 * dp;
        if (style != CIRCLE) ty = panelUp ? cy + 52 * dp : cy - 40 * dp;
        else if (ty < Math.max(safe.top, 24 * dp) + 30 * dp) ty = cy + 52 * dp;
        fill.setColor(0xF01B1D26);
        fill.setAlpha((int) (0xF0 * a));
        canvas.save();
        canvas.scale(pop, pop, cx, ty - 5 * dp);
        oval.set(cx - tw / 2 - 14 * dp, ty - 20 * dp, cx + tw / 2 + 14 * dp, ty + 9 * dp);
        canvas.drawRoundRect(oval, 15 * dp, 15 * dp, fill);
        edge.setColor(Color.WHITE);
        edge.setAlpha((int) (40 * a));
        canvas.drawRoundRect(oval, 15 * dp, 15 * dp, edge);
        text.setAlpha((int) (255 * a));
        canvas.drawText(s, 0, s.length(), cx, ty, text);
        text.setAlpha(255);
        canvas.restore();
    }
}

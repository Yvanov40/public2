package fr.minilauncher;

import android.content.Context;
import android.graphics.Rect;
import android.os.Build;
import android.os.SystemClock;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.WindowInsets;
import android.widget.FrameLayout;

import java.util.ArrayList;
import java.util.List;

/**
 * L'écran d'accueil et ses gestes.
 *
 * - Bords : l'alphabet vertical (glisser de haut en bas, puis vers l'appli).
 * - Gestes réglables : double tap dans le vide, glisser vers le haut, vers le bas (moitié
 *   gauche / droite), vers la gauche, vers la droite.
 * - Dossier : poser le doigt l'ouvre en cercle ; glisser jusqu'à l'appli et lâcher.
 *   Maintenir sans bouger : déplacer le dossier (ou son menu si on lâche sur place).
 * - Applis posées : toucher = ouvrir ; appui long = déplacer (ou menu si on ne bouge pas).
 *   Lâcher une appli sur une autre crée un dossier ; sur un dossier, elle y entre.
 * - Widgets : reçoivent les touchers normalement ; appui long = déplacer ou menu.
 * - Appui long sur une zone vide : le menu de l'accueil.
 */
final class HomeView extends FrameLayout {

    interface Host {
        /** Un geste réglable : voir {@link Actions#GESTURES}. */
        void onGesture(String gesture);

        void onHomeLongPress();

        void onLaunchHomeApp(AppRepository.AppEntry app, Rect bounds);

        void onHomeItemMenu(Store.HomeItem item);

        /** Applis récentes, de la plus récente à la plus ancienne. */
        List<AppRepository.AppEntry> recentApps();

        /** Un tracé (lettre dessinée) : {x, y, temps} par point. */
        void onDrawing(List<float[]> points);

        /**
         * Appli sortie d'un dossier et lâchée en (x, y) de la grille. {@code moved} = faux si le
         * doigt n'a pas bougé (menu de l'appli au lieu d'un dépôt).
         */
        void onFolderAppDrop(AppRepository.AppEntry app, String folder, float x, float y, boolean moved);

        /** Appui long sur une appli de l'alphabet ou d'un dossier : son menu, tout de suite. */
        void onLiftMenu(AppRepository.AppEntry app, String folder);

        /** La bulle contacts a besoin de l'autorisation « Contacts ». */
        default void onNeedContacts() {
        }

        /** Toucher simple dans le vide de l'accueil. */
        default void onEmptyTap() {
        }

        /** Doigt posé dans le vide de l'accueil (l'aurore y répond). */
        default void onEmptyTouch(float x, float y) {
        }

        /** Barre de recherche touchée (voice : appui long, recherche vocale). */
        default void onSearchPill(boolean voice) {
        }

        /** Revenir à l'appli d'avant (glisser sur la barre de recherche). */
        default void onGesturePrevious() {
        }
    }

    private static final long LONG_PRESS_MS = 500;

    private final HomeGrid grid;
    private final AlphaStripView strip;
    private final FolderWheelView folderWheel;
    private final Host host;
    private final float dp, slop;
    private final Rect insets = new Rect();

    private boolean stripForwarding;  // le geste en cours est transmis à l'alphabet
    private boolean folderForwarding; // le geste en cours est transmis au dossier ouvert
    private boolean decided;          // le geste en cours a déjà été interprété
    private boolean toChildren;       // le geste va au widget touché
    private boolean draggingItem;     // un élément de l'accueil est en cours de déplacement
    private boolean dragMoved;
    private Store.HomeItem touchedItem;
    private float downX, downY;
    private long downTime;
    private boolean brightOn, brightActive;          // geste à deux doigts : luminosité
    private float brightMid, brightStart, brightPos;
    private int brightMax;
    private long brightShownAt;
    private SearchPill pill;
    private boolean pillForwarding, hasPillHold = true, pillSwiped;
    private float pillX, pillY;
    private final Runnable pillHold = () -> {
        hasPillHold = false; // l'appui long a déjà agi : le lâcher ne fait rien
        Haptics.play(this, HapticFeedbackConstants.LONG_PRESS);
        host().onSearchPill(true);
    };

    void setPill(SearchPill p) {
        pill = p;
        addView(p, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));
    }

    private ArcView arc;
    private boolean arcForwarding;

    void setArc(ArcView a) {
        arc = a;
        addView(a, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));
    }

    private MosaicView mosaic;
    private boolean mosaicForwarding;

    void setMosaic(MosaicView m) {
        mosaic = m;
        addView(m, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));
    }

    private SphereView sphere;
    private boolean sphereForwarding;

    /** Case libre de la grille la plus proche (repère de l'accueil), pour poser une bulle. */
    float[] snapBubble(float x, float y) {
        float[] p = grid.snapSpot(x - grid.getLeft(), y - grid.getTop());
        if (p == null) return null;
        return new float[]{p[0] + grid.getLeft(), p[1] + grid.getTop()};
    }

    void setSphere(SphereView s) {
        sphere = s;
        s.setSnapper(this::snapBubble);
        addView(s, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));
    }

    private boolean pendingSwipe;                  // geste en cours, interprété au lever du doigt
    private final List<float[]> trail = new ArrayList<>();
    private final android.graphics.Paint ink = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
    private final android.graphics.Paint fxPaint = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG); // effets (réutilisé)
    private final android.graphics.Path inkPath = new android.graphics.Path();

    private final Runnable homeMenu = () -> {
        // Appui long dans le vide : menu de l'accueil.
        holdAt = -1;
        if (decided || touchedItem != null) return;
        decided = true;
        releasePress();
        Haptics.play(this, HapticFeedbackConstants.LONG_PRESS);
        host().onHomeLongPress();
    };

    // Appli soulevée d'un dossier, qui suit le doigt.
    private AppRepository.AppEntry ghostApp;
    private String ghostFolder;
    private float ghostX, ghostY, ghostStartX, ghostStartY;
    private boolean ghostMoved;

    private void onLift(AppRepository.AppEntry app, String folder, float x, float y) {
        ghostApp = app;
        ghostFolder = folder;
        ghostX = ghostStartX = x;
        ghostY = ghostStartY = y;
        ghostMoved = false;
        folderForwarding = false;
        stripForwarding = false;
        host().onLiftMenu(app, folder); // le menu tout de suite ; un glissé le fermera
    }

    /** Placement d'une appli venue de la recherche : l'icône flotte, le doigt suivant la pose. */
    private boolean placing;

    void startPlacement(AppRepository.AppEntry app) {
        ghostApp = app;
        ghostFolder = null;
        ghostMoved = true;
        placing = true;
        ghostX = getWidth() / 2f;
        ghostY = getHeight() * 0.55f;
        grid.setExternalDrag(true);
        aimGhost();
        invalidate();
    }

    void cancelPlacement() {
        if (!placing) return;
        placing = false;
        ghostApp = null;
        grid.setExternalDrag(false);
        invalidate();
    }

    /** On vise avec l'icône, dessinée au-dessus du doigt. */
    private void aimGhost() {
        grid.aimExternal(ghostApp, ghostX - gl(), ghostY - 46 * dp - gt());
    }

    private boolean placeTouch(MotionEvent e) {
        float x = e.getX(), y = e.getY();
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
            case MotionEvent.ACTION_MOVE:
                ghostX = x;
                ghostY = y;
                aimGhost();
                invalidate();
                return true;
            case MotionEvent.ACTION_UP: {
                AppRepository.AppEntry app = ghostApp;
                placing = false;
                ghostApp = null;
                grid.setExternalDrag(false);
                invalidate();
                // On vise avec l'icône, dessinée au-dessus du doigt.
                host.onFolderAppDrop(app, null, x - gl(), y - 46 * dp - gt(), true);
                return true;
            }
            case MotionEvent.ACTION_CANCEL:
                cancelPlacement();
                return true;
        }
        return true;
    }

    private boolean ghostTouch(MotionEvent e) {
        float x = e.getX(), y = e.getY();
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_MOVE:
                ghostX = x;
                ghostY = y;
                if (!ghostMoved && Math.hypot(x - ghostStartX, y - ghostStartY) > slop * 1.5f) {
                    ghostMoved = true;
                    Sheet.dismissAll();
                    if (Store.get(getContext()).homeLocked()) {
                        android.widget.Toast.makeText(getContext(), "Accueil verrouillé",
                                android.widget.Toast.LENGTH_SHORT).show();
                    } else {
                        grid.setExternalDrag(true);
                    }
                }
                aimGhost();
                invalidate();
                return true;
            case MotionEvent.ACTION_UP: {
                AppRepository.AppEntry app = ghostApp;
                String folder = ghostFolder;
                boolean moved = ghostMoved;
                ghostApp = null;
                grid.setExternalDrag(false);
                invalidate();
                // Lâché sur place : le menu, déjà ouvert, reste. Sinon, dépôt (si l'accueil
                // n'est pas verrouillé) ; on vise avec l'icône, dessinée au-dessus du doigt.
                if (moved && !Store.get(getContext()).homeLocked()) {
                    host.onFolderAppDrop(app, folder, x - gl(), y - 46 * dp - gt(), true);
                }
                return true;
            }
            case MotionEvent.ACTION_CANCEL:
                ghostApp = null;
                grid.setExternalDrag(false);
                invalidate();
                return true;
        }
        return true;
    }

    private long lastTapTime;
    private float lastTapX, lastTapY;
    private View clockView;
    private Runnable onClockTap;

    private final Runnable longPress = () -> {
        if (decided && !folderForwarding && !mosaicForwarding) return;
        if (mosaicForwarding) {
            // Mosaïque maintenue sans bouger : elle se referme et sa case se soulève.
            if (mosaic.hasMoved()) return;
            mosaicForwarding = false;
            mosaic.dismiss();
        }
        if (folderForwarding) {
            // Dossier maintenu sans bouger : on le déplace au lieu de l'ouvrir.
            if (folderWheel().hasMoved()) return;
            folderForwarding = false;
            folderWheel().close();
        }
        decided = true;
        releasePress();
        Haptics.play(this, HapticFeedbackConstants.LONG_PRESS);
        if (touchedItem != null) {
            if (toChildren) {
                MotionEvent cancel = MotionEvent.obtain(downTime, SystemClock.uptimeMillis(),
                        MotionEvent.ACTION_CANCEL, downX, downY, 0);
                super.dispatchTouchEvent(cancel);
                cancel.recycle();
                toChildren = false;
            }
            // Le menu s'ouvre tout de suite ; si le doigt glisse ensuite, il se ferme et
            // l'élément part en glisser-déposer.
            pendingItemDrag = true;
            grid().lift(touchedItem);
            host().onHomeItemMenu(touchedItem);
        } else {
            host().onHomeLongPress();
        }
    };

    // Redimensionnement : poignée tenue, ou toucher à côté qui termine (et ne fait rien d'autre).
    private MiniView dial; // molette tenue
    private int resizeHandle = -1;
    private boolean resizeConsume;

    private boolean resizeTouch(MotionEvent e) {
        float x = e.getX() - gl(), y = e.getY() - gt();
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                resizeHandle = grid.handleAt(x, y);
                if (resizeHandle < 0) {
                    grid.endResize();
                    resizeConsume = true;
                }
                return true;
            case MotionEvent.ACTION_MOVE:
                if (resizeHandle >= 0) grid.dragHandle(resizeHandle, x, y);
                return true;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                if (resizeHandle >= 0) grid.applyResize();
                resizeHandle = -1;
                resizeConsume = false;
                return true;
        }
        return true;
    }

    /** Appui long sur un élément de l'accueil, menu ouvert : on attend un glissé éventuel. */
    private boolean pendingItemDrag;

    private boolean pendingTouch(MotionEvent e) {
        float x = e.getX(), y = e.getY();
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_MOVE:
                if (Math.hypot(x - downX, y - downY) > slop * 1.5f) {
                    pendingItemDrag = false;
                    if (Store.get(getContext()).homeLocked()) {
                        android.widget.Toast.makeText(getContext(), "Accueil verrouillé",
                                android.widget.Toast.LENGTH_SHORT).show();
                        decided = true;
                        return true;
                    }
                    Sheet.dismissAll();
                    draggingItem = true;
                    dragMoved = true;
                    grid.startDrag(touchedItem, downX, downY);
                    grid.moveDrag(x, y);
                }
                return true;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                grid.settle();
                pendingItemDrag = false; // lâché sur place : le menu reste ouvert
                return true;
        }
        return true;
    }

    HomeView(Context context, HomeGrid grid, AlphaStripView strip, FolderWheelView folderWheel, Host host) {
        super(context);
        this.grid = grid;
        this.strip = strip;
        this.folderWheel = folderWheel;
        this.host = host;
        dp = getResources().getDisplayMetrics().density;
        slop = ViewConfiguration.get(context).getScaledTouchSlop() * 1.5f;
        addView(grid, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));
        addView(strip, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));
        addView(folderWheel, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));
        folderWheel.setLiftListener(this::onLift);
        folderWheel.setSubOpener((entry, x, y) -> {
            if (Contacts.isContact(entry.component)) {
                folderWheel.open(entry.label, Store.get(getContext()).accent(),
                        Contacts.actions(getContext(), entry), x, y, false);
            } else if (Store.isLetter(entry.component)) openLetterAt(entry.label, x, y);
            else openFolderAt(entry.label, x, y);
        });
        strip.setLiftListener(this::onLift);
        ink.setStyle(android.graphics.Paint.Style.STROKE);
        ink.setStrokeCap(android.graphics.Paint.Cap.ROUND);
        ink.setStrokeJoin(android.graphics.Paint.Join.ROUND);
        ink.setStrokeWidth(6 * dp);
        setWillNotDraw(false);
    }

    /** Le tracé du doigt, par-dessus tout (retour visuel des lettres dessinées). */
    @Override
    protected void dispatchDraw(android.graphics.Canvas canvas) {
        super.dispatchDraw(canvas);
        drawHold(canvas);
        drawRipple(canvas);
        drawBrightness(canvas);
        if (arranging) {
            moduleLabel(canvas, dp, "Disposer les modules · toucher le vide pour finir", getWidth() / 2f,
                    Math.max(40 * dp, getPaddingTop() + 40 * dp), Store.get(getContext()).accent());
        }
        if (ghostApp != null && ghostMoved && ghostApp.icon != null && !Store.get(getContext()).homeLocked()) {
            // L'appli soulevée, un peu au-dessus du doigt pour rester visible.
            float half = 30 * dp, gx = ghostX, gy = ghostY - 46 * dp;
            ink.setStyle(android.graphics.Paint.Style.FILL);
            ink.setColor(0x55000000);
            canvas.drawCircle(gx, gy + 4 * dp, half + 4 * dp, ink);
            ink.setStyle(android.graphics.Paint.Style.STROKE);
            ghostApp.icon.setBounds((int) (gx - half), (int) (gy - half), (int) (gx + half), (int) (gy + half));
            ghostApp.icon.draw(canvas);
        }
        if (!pendingSwipe || trail.size() < 2) return;
        inkPath.reset();
        inkPath.moveTo(trail.get(0)[0], trail.get(0)[1]);
        for (int i = 1; i < trail.size(); i++) inkPath.lineTo(trail.get(i)[0], trail.get(i)[1]);
        int accent = Store.get(getContext()).accent();
        // Tracé lumineux : un halo large et flou, puis le trait, qui s'affine vers la queue.
        ink.setColor((accent & 0x00FFFFFF) | 0x55000000);
        ink.setStrokeWidth(18 * dp);
        ink.setMaskFilter(new android.graphics.BlurMaskFilter(9 * dp, android.graphics.BlurMaskFilter.Blur.NORMAL));
        canvas.drawPath(inkPath, ink);
        ink.setMaskFilter(null);
        int n = trail.size();
        for (int i = 1; i < n; i++) {
            float k = i / (float) n; // 0 queue, 1 tête
            ink.setStrokeWidth((2f + 5f * k) * dp);
            ink.setColor(blendInk(0xFFFFFFFF, accent, 1f - k));
            ink.setAlpha((int) (90 + 165 * k));
            canvas.drawLine(trail.get(i - 1)[0], trail.get(i - 1)[1], trail.get(i)[0], trail.get(i)[1], ink);
        }
        ink.setStrokeWidth(6 * dp);
        // Petite lueur au bout du doigt.
        float[] head = trail.get(n - 1);
        ink.setStyle(android.graphics.Paint.Style.FILL);
        ink.setColor(0xFFFFFFFF);
        ink.setAlpha(230);
        canvas.drawCircle(head[0], head[1], 4.5f * dp, ink);
        ink.setStyle(android.graphics.Paint.Style.STROKE);
    }

    private static int blendInk(int a, int b, float t) {
        return android.graphics.Color.rgb(
                (int) (android.graphics.Color.red(a) + (android.graphics.Color.red(b) - android.graphics.Color.red(a)) * t),
                (int) (android.graphics.Color.green(a) + (android.graphics.Color.green(b) - android.graphics.Color.green(a)) * t),
                (int) (android.graphics.Color.blue(a) + (android.graphics.Color.blue(b) - android.graphics.Color.blue(a)) * t));
    }

    // ------------------------------------------------------------ disposer les modules

    /** Mode « Disposer les modules » : chaque module montre son nom et se déplace d'un doigt. */
    static boolean arranging;
    private View dragModule;

    void setArranging(boolean on) {
        arranging = on;
        dragModule = null;
        for (View v : new View[]{sphere, people, mosaic, arc}) if (v != null) v.invalidate();
        invalidate();
    }

    /**
     * Effets de survol communs à tous les modules : onde qui jaillit (pingT de 0 à 1, < 0 :
     * aucune) et anneau en orbite autour de l'appli visée.
     */
    /** Nom d'un module, dans une pastille sous lui (mode « Disposer les modules »). */
    static void moduleLabel(android.graphics.Canvas c, float dp, String label, float cx, float top, int accent) {
        android.graphics.Paint p = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        p.setTextSize(12 * dp);
        p.setTypeface(android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL));
        p.setTextAlign(android.graphics.Paint.Align.CENTER);
        float w = p.measureText(label);
        p.setColor(0xF01B1D26);
        c.drawRoundRect(cx - w / 2 - 10 * dp, top, cx + w / 2 + 10 * dp, top + 24 * dp, 12 * dp, 12 * dp, p);
        p.setStyle(android.graphics.Paint.Style.STROKE);
        p.setStrokeWidth(dp);
        p.setColor(accent);
        c.drawRoundRect(cx - w / 2 - 10 * dp, top, cx + w / 2 + 10 * dp, top + 24 * dp, 12 * dp, 12 * dp, p);
        p.setStyle(android.graphics.Paint.Style.FILL);
        p.setColor(0xFFFFFFFF);
        c.drawText(label, cx, top + 16.5f * dp, p);
    }

    private boolean arrangeTouch(MotionEvent e) {
        float x = e.getX(), y = e.getY();
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                dragModule = null;
                if (sphere != null && sphere.enabled() && sphere.hitBubble(x, y)) dragModule = sphere;
                else if (people != null && people.enabled() && people.hitBubble(x, y)) dragModule = people;
                else if (mosaic != null && mosaic.enabled() && mosaic.hit(x, y)) dragModule = mosaic;
                else if (arc != null && arc.enabled() && arc.hit(x, y)) {
                    arc.switchSide(); // l'arc change de coin
                    return true;
                }
                if (dragModule == null) {
                    setArranging(false); // toucher le vide : terminé
                    return true;
                }
                if (dragModule instanceof SphereView) ((SphereView) dragModule).startMove();
                else Haptics.play(this, HapticFeedbackConstants.LONG_PRESS);
                return true;
            case MotionEvent.ACTION_MOVE:
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                if (dragModule instanceof SphereView) ((SphereView) dragModule).moveTouch(e);
                else if (dragModule instanceof MosaicView) ((MosaicView) dragModule).moveTo(x, y,
                        e.getActionMasked() != MotionEvent.ACTION_MOVE);
                if (e.getActionMasked() != MotionEvent.ACTION_MOVE) dragModule = null;
                return true;
        }
        return true;
    }

    /**
     * Mode « Modifier l'accueil » : toucher un « − » retire l'élément ; poser le doigt sur un
     * élément le déplace tout de suite ; toucher le vide termine.
     */
    private boolean editTouch(MotionEvent e) {
        float x = e.getX(), y = e.getY();
        if (e.getActionMasked() != MotionEvent.ACTION_DOWN) return true;
        Store.HomeItem del = grid.removeBadgeAt(x - gl(), y - gt());
        if (del != null) {
            Haptics.play(this, HapticFeedbackConstants.VIRTUAL_KEY);
            grid.removeItem(del);
            return true;
        }
        Store.HomeItem it = grid.itemAt(x - gl(), y - gt());
        if (it == null) {
            grid.setEditing(false);
            return true;
        }
        downX = x;
        downY = y;
        touchedItem = it;
        draggingItem = true;
        dragMoved = false;
        grid.stopJiggle(it);
        grid.startDrag(it, x, y);
        return true;
    }

    /** Position de la grille à l'écran, déplacements compris (profondeur, accueil abaissé). */
    private float gl() {
        return grid.getLeft() + grid.getTranslationX();
    }

    private float gt() {
        return grid.getTop() + grid.getTranslationY();
    }

    private HomeGrid grid() {
        return grid;
    }

    private FolderWheelView folderWheel() {
        return folderWheel;
    }

    private Host host() {
        return host;
    }

    private void releasePress() {
        grid.release();
    }

    void setClock(View clock, Runnable onTap) {
        clockView = clock;
        onClockTap = onTap;
    }

    void stripClosed() {
        // Le geste en cours reste confié à l'alphabet jusqu'au lever du doigt.
        invalidate();
    }

    void folderClosed() {
        grid.refold();
        invalidate();
    }

    private float bandWidth() {
        return getWidth() * Store.get(getContext()).band() / 100f;
    }

    /** Côté de l'alphabet sous x (0 s'il n'y est pas actif). */
    private int alphaSide(float x) {
        int side = x < getWidth() / 2f ? AlphaStripView.LEFT : AlphaStripView.RIGHT;
        return (strip.sides() & side) != 0 ? side : 0;
    }

    private boolean onClock(float x, float y) {
        return clockView != null && clockView.getVisibility() == View.VISIBLE
                && x >= clockView.getLeft() && x < clockView.getRight()
                && y >= clockView.getTop() && y < clockView.getBottom();
    }

    @Override
    public WindowInsets onApplyWindowInsets(WindowInsets in) {
        insets.set(in.getSystemWindowInsetLeft(), in.getSystemWindowInsetTop(),
                in.getSystemWindowInsetRight(), in.getSystemWindowInsetBottom());
        grid.setSafe(insets);
        strip.setSafe(insets);
        folderWheel.setSafe(insets);
        if (sphere != null) sphere.setSafe(insets);
        if (mosaic != null) mosaic.setSafe(insets);
        if (people != null) people.setSafe(insets);
        if (arc != null) arc.setSafe(insets);
        if (pill != null) pill.setSafe(insets);
        return super.onApplyWindowInsets(in);
    }

    @Override
    protected void onLayout(boolean changed, int l, int t, int r, int b) {
        super.onLayout(changed, l, t, r, b);
        // Sur les téléphones à gestes, le bord de l'écran sert au « retour » : on en réserve
        // une partie (Android limite à 200 dp par côté) pour pouvoir partir du bord.
        if (Build.VERSION.SDK_INT >= 29) {
            int h = b - t, w = r - l;
            int half = (int) (100 * dp), mid = h / 2, edge = (int) (32 * dp);
            List<Rect> rects = new ArrayList<>();
            rects.add(new Rect(0, mid - half, edge, mid + half));
            rects.add(new Rect(w - edge, mid - half, w, mid + half));
            setSystemGestureExclusionRects(rects);
        }
    }

    @Override
    public boolean dispatchTouchEvent(MotionEvent e) {
        int action = e.getActionMasked();
        if (placing) return placeTouch(e);
        if (ghostApp != null) return ghostTouch(e);
        if (grid.isResizing() || resizeConsume) return resizeTouch(e);
        if (pendingItemDrag) return pendingTouch(e);
        if (arranging) return arrangeTouch(e);
        if (grid.isEditing() && !draggingItem) return editTouch(e);
        // Barre de recherche : toucher = recherche au clavier, appui long = recherche vocale.
        if (pill != null && (pillForwarding || (action == MotionEvent.ACTION_DOWN && !folderWheel.isOpen()
                && pill.hit(e.getX(), e.getY())))) {
            if (action == MotionEvent.ACTION_DOWN) {
                pillForwarding = true;
                pillX = e.getX();
                pillY = e.getY();
                pillSwiped = false;
                pill.press(true);
                postDelayed(pillHold, 450);
            } else if (action == MotionEvent.ACTION_MOVE) {
                float dx = e.getX() - pillX, dy = e.getY() - pillY;
                if (!pillSwiped && hasPillHold && -dy > 36 * dp && -dy > Math.abs(dx)) {
                    // Glisser vers le haut : la roue des récentes s'ouvre au-dessus de la barre,
                    // et le doigt continue dedans.
                    removeCallbacks(pillHold);
                    pill.press(false);
                    pillForwarding = false;
                    downTime = e.getDownTime();
                    openRecents(pillX, pillY - 120 * dp, e);
                    return true;
                }
                if (!pillSwiped && hasPillHold && Math.abs(dx) > 56 * dp && Math.abs(dx) > Math.abs(dy) * 1.5f) {
                    pillSwiped = true; // glisser sur le côté : l'appli d'avant, au lâcher
                    removeCallbacks(pillHold);
                    Haptics.play(this, HapticFeedbackConstants.CLOCK_TICK);
                }
            } else if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
                pillForwarding = false;
                pill.press(false);
                boolean wasHeld = !hasPillHold;
                removeCallbacks(pillHold);
                boolean tap = Math.hypot(e.getX() - pillX, e.getY() - pillY) < 14 * dp;
                if (action == MotionEvent.ACTION_UP && pillSwiped) host.onGesturePrevious();
                else if (action == MotionEvent.ACTION_UP && !wasHeld && tap) host.onSearchPill(false);
                hasPillHold = true;
            }
            return true;
        }
        // Arc du pouce : appui dans le coin, tout le geste lui revient jusqu'au lever du doigt.
        if (arc != null && (arcForwarding || (action == MotionEvent.ACTION_DOWN && !folderWheel.isOpen()
                && (arc.isOpen() || arc.hit(e.getX(), e.getY()))))) {
            if (action == MotionEvent.ACTION_DOWN) arcForwarding = true;
            boolean r = arc.handleTouch(e);
            if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) arcForwarding = false;
            return r;
        }
        // Mosaïque : appui sur la case, tout le geste lui revient jusqu'au lever du doigt.
        // (ouverte et restée affichée après un simple toucher : le toucher suivant lui revient aussi)
        if (mosaic != null && (mosaicForwarding || (action == MotionEvent.ACTION_DOWN && mosaic.isOpen()))) {
            if (action == MotionEvent.ACTION_DOWN) mosaicForwarding = true;
            boolean r = mosaic.handleTouch(e);
            if (action == MotionEvent.ACTION_MOVE && mosaic.hasMoved()) removeCallbacks(longPress);
            if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
                mosaicForwarding = false;
                removeCallbacks(longPress);
            }
            return r;
        }
        // Bulles : déplacement en cours, ou appui qui ouvre leur cercle.
        if (sphere != null && sphereForwarding) {
            if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) sphereForwarding = false;
            return heldBubble.moveTouch(e);
        }
        if (sphere != null && action == MotionEvent.ACTION_DOWN && !folderWheel.isOpen()
                && sphere.hitBubble(e.getX(), e.getY())) {
            openLetters(e);
            return true;
        }
        if (people != null && action == MotionEvent.ACTION_DOWN && !folderWheel.isOpen()
                && people.hitBubble(e.getX(), e.getY())) {
            openPeople(e);
            return true;
        }
        // Deux doigts qui glissent ensemble vers le haut ou le bas : luminosité du téléphone.
        if (brightOn || (action == MotionEvent.ACTION_POINTER_DOWN && e.getPointerCount() == 2
                && !folderWheel.isOpen() && !draggingItem && !stripForwarding && !toChildren && dial == null
                && !strip.isActive() && !mosaicForwarding && !arcForwarding && Store.get(getContext()).flag("twoFingerBright", true))) {
            return brightTouch(e);
        }

        // Un dossier ouvert ou l'alphabet affiché garde la main sur les gestes suivants.
        if (folderForwarding || (folderWheel.isOpen() && action == MotionEvent.ACTION_DOWN)) {
            if (action == MotionEvent.ACTION_DOWN) folderForwarding = true;
            boolean r = folderWheel.handleTouch(e);
            if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
                folderForwarding = false;
                removeCallbacks(longPress);
                removeCallbacks(bubbleHold);
            }
            if (action == MotionEvent.ACTION_MOVE && folderWheel.hasMoved()) removeCallbacks(bubbleHold);
            if (action == MotionEvent.ACTION_MOVE && folderWheel.hasMoved()) removeCallbacks(longPress);
            return r;
        }
        if (draggingItem) return dragTouch(e);
        if (dial != null) { // la molette d'un widget suit le doigt
            if (action == MotionEvent.ACTION_MOVE) dial.drag(e.getX() - gl() - dial.getLeft(), e.getY() - gt() - dial.getTop());
            if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
                dial.drop();
                dial = null;
            }
            return true;
        }
        if (stripForwarding || (strip.isActive() && action == MotionEvent.ACTION_DOWN)) {
            stripForwarding = action != MotionEvent.ACTION_UP && action != MotionEvent.ACTION_CANCEL;
            return strip.handleTouch(e);
        }

        float x = e.getX(), y = e.getY();
        switch (action) {
            case MotionEvent.ACTION_DOWN: {
                downX = x;
                downY = y;
                downTime = e.getDownTime();
                decided = false;
                draggingItem = false;
                touchedItem = grid.itemAt(x - gl(), y - gt());
                toChildren = touchedItem != null && touchedItem.widget;
                boolean inBand = x < bandWidth() || x > getWidth() - bandWidth();

                if (touchedItem != null && Store.isBubble(touchedItem.key)) {
                    // Bulle : comme un dossier, son cercle s'ouvre tout de suite sous le doigt ;
                    // maintenue sans bouger, elle se soulève pour être déplacée.
                    float[] c = grid.centerOf(touchedItem);
                    if (c != null && Store.BUBBLE_MOSAIC.equals(touchedItem.key) && mosaic != null) {
                        // Mosaïque : elle naît de sa case et s'étend à tout l'écran.
                        if (mosaic.openAt(x, y, c[0] + gl(), c[1] + gt())) {
                            mosaicForwarding = true;
                            postDelayed(longPress, LONG_PRESS_MS);
                            return true;
                        }
                    } else if (c != null && openBubble(touchedItem.key, c[0] + gl(), c[1] + gt(), e)) {
                        grid.unfold(touchedItem);
                        postDelayed(longPress, LONG_PRESS_MS);
                        return true;
                    }
                }
                if (touchedItem != null && touchedItem.folder != null && !grid.folderDirect(touchedItem)) {
                    // Dossier : il s'ouvre en cercle tout de suite, sous le doigt.
                    float[] c = grid.centerOf(touchedItem);
                    if (c != null) {
                        folderWheel.setIconFactor(grid.folderIconFactor(touchedItem.folder));
                        folderWheel.setStyle(grid.folderOpenStyle(touchedItem.folder));
                        folderWheel.setShowName(grid.folderShowName(touchedItem.folder));
                        grid.unfold(touchedItem);
                        folderWheel.setMorphFrom(grid.folderIconPx(touchedItem));
                        folderWheel.open(touchedItem.folder, grid.folderColor(touchedItem.folder),
                                grid.folderApps(touchedItem.folder), c[0] + gl(), c[1] + gt());
                        folderForwarding = true;
                        folderWheel.handleTouch(e);
                        postDelayed(longPress, LONG_PRESS_MS);
                        return true;
                    }
                }
                if (touchedItem == null && inBand && !onClock(x, y) && alphaSide(x) != 0 && strip.containsY(y)) {
                    decided = true;
                    stripForwarding = true;
                    strip.begin(alphaSide(x));
                    return strip.handleTouch(e);
                }
                if (toChildren) super.dispatchTouchEvent(e);
                if (touchedItem != null) grid.press(touchedItem);
                pendingSwipe = false;
                trail.clear();
                trail.add(new float[]{x, y, e.getEventTime()});
                if (touchedItem == null && !onClock(x, y)) {
                    host.onEmptyTouch(x, y);
                    // Vide : appui long = menu de l'accueil.
                    postDelayed(homeMenu, LONG_PRESS_MS);
                    holdAt = android.os.SystemClock.uptimeMillis(); // l'anneau d'attente se remplit
                    invalidate();
                } else {
                    postDelayed(longPress, LONG_PRESS_MS);
                }
                return true;
            }

            case MotionEvent.ACTION_MOVE: {
                float dx = x - downX, dy = y - downY;
                boolean far = Math.hypot(dx, dy) >= slop;
                if (toChildren) {
                    if (far) removeCallbacks(longPress);
                    return super.dispatchTouchEvent(e);
                }
                if (pendingSwipe) {
                    trail.add(new float[]{x, y, e.getEventTime()});
                    invalidate();
                    return true;
                }
                if (decided || !far) return true;
                grid.release();
                decided = true;
                removeCallbacks(longPress);
                removeCallbacks(homeMenu);
                lastTapTime = 0;
                MiniView mini = grid.miniOf(touchedItem);
                if (mini != null && mini.grab(downX - gl() - mini.getLeft(), downY - gt() - mini.getTop())) {
                    dial = mini;
                    dial.drag(x - gl() - mini.getLeft(), y - gt() - mini.getTop());
                    return true;
                }
                if (touchedItem != null && touchedItem.folder == null && openLinked(e)) return true;
                if (touchedItem == null && dy < 0 && -dy > 1.3f * Math.abs(dx)
                        && Actions.actionFor(getContext(), "gUp") == Actions.RECENTS) {
                    // Un seul geste : la roue des récentes s'ouvre là où le doigt est parti,
                    // on continue jusqu'à l'appli et on lâche.
                    openRecents(downX, downY, e);
                    return true;
                }
                if (!Store.get(getContext()).drawOn()) {
                    // Sans lettres dessinées : le geste part tout de suite, sans attendre le lever.
                    trail.clear();
                    trail.add(new float[]{downX, downY, downTime});
                    trail.add(new float[]{x, y, e.getEventTime()});
                    pendingSwipe = true;
                    finishSwipe();
                    return true;
                }
                // Ligne droite (geste) ou tracé (lettre dessinée) : on le saura au lever du doigt.
                pendingSwipe = true;
                trail.add(new float[]{x, y, e.getEventTime()});
                invalidate();
                return true;
            }

            case MotionEvent.ACTION_UP:
                removeCallbacks(longPress);
                removeCallbacks(homeMenu);
                grid.release();
                if (pendingSwipe) {
                    trail.add(new float[]{x, y, e.getEventTime()});
                    finishSwipe();
                    decided = true;
                    return true;
                }
                if (toChildren) {
                    toChildren = false;
                    return super.dispatchTouchEvent(e);
                }
                if (!decided) {
                    if (touchedItem == null && onClock(downX, downY) && onClockTap != null) {
                        onClockTap.run();
                    } else if (touchedItem != null && touchedItem.folder != null) {
                        // Dossier à icônes directes : la mini-icône touchée s'ouvre ; ailleurs (ou
                        // sur « +n »), le cercle du dossier s'ouvre et reste affiché.
                        AppRepository.AppEntry app = grid.folderAppAt(touchedItem, downX - gl(), downY - gt());
                        if (app != null) {
                            host.onLaunchHomeApp(app, grid.screenBoundsOf(touchedItem));
                        } else {
                            float[] c = grid.centerOf(touchedItem);
                            if (c != null) {
                                folderWheel.setIconFactor(grid.folderIconFactor(touchedItem.folder));
                        folderWheel.setStyle(grid.folderOpenStyle(touchedItem.folder));
                        folderWheel.setShowName(grid.folderShowName(touchedItem.folder));
                        grid.unfold(touchedItem);
                        folderWheel.setMorphFrom(grid.folderIconPx(touchedItem));
                        folderWheel.open(touchedItem.folder, grid.folderColor(touchedItem.folder),
                                        grid.folderApps(touchedItem.folder), c[0] + gl(), c[1] + gt());
                                MotionEvent down = MotionEvent.obtain(downTime, downTime, MotionEvent.ACTION_DOWN,
                                        c[0] + gl(), c[1] + gt(), 0);
                                folderWheel.handleTouch(down);
                                down.setAction(MotionEvent.ACTION_UP);
                                folderWheel.handleTouch(down); // simple toucher : le cercle reste ouvert
                                down.recycle();
                            }
                        }
                    } else if (grid.miniOf(touchedItem) != null) {
                        MiniView mini = grid.miniOf(touchedItem);
                        if (getContext() instanceof android.app.Activity) {
                            mini.tap((android.app.Activity) getContext(), downX - gl() - mini.getLeft(), downY - gt() - mini.getTop());
                        }
                    } else if (touchedItem != null) {
                        AppRepository.AppEntry app = grid.appOf(touchedItem);
                        if (app != null) host.onLaunchHomeApp(app, grid.screenBoundsOf(touchedItem));
                    } else {
                        // Toucher dans le vide : un second toucher rapide au même endroit = double tap.
                        long now = e.getEventTime();
                        if (now - lastTapTime < 320 && Math.hypot(x - lastTapX, y - lastTapY) < 60 * dp) {
                            lastTapTime = 0;
                            host.onGesture("gDouble");
                        } else {
                            lastTapTime = now;
                            lastTapX = x;
                            lastTapY = y;
                            host.onEmptyTap();
                        }
                    }
                }
                decided = true;
                return true;

            case MotionEvent.ACTION_CANCEL:
                removeCallbacks(longPress);
                removeCallbacks(homeMenu);
                grid.release();
                pendingSwipe = false;
                trail.clear();
                invalidate();
                if (toChildren) {
                    toChildren = false;
                    return super.dispatchTouchEvent(e);
                }
                decided = true;
                return true;
        }
        if (toChildren) return super.dispatchTouchEvent(e);
        return true;
    }

    /**
     * Fin d'un glissé : une ligne à peu près droite déclenche le geste de sa direction ; un
     * tracé sinueux est une lettre dessinée.
     */
    private void finishSwipe() {
        pendingSwipe = false;
        List<float[]> pts = new ArrayList<>(trail);
        trail.clear();
        invalidate();
        if (pts.size() < 2) return;
        float[] a = pts.get(0), b = pts.get(pts.size() - 1);
        float dx = b[0] - a[0], dy = b[1] - a[1];
        double chord = Math.hypot(dx, dy), length = 0;
        for (int i = 1; i < pts.size(); i++) {
            length += Math.hypot(pts.get(i)[0] - pts.get(i - 1)[0], pts.get(i)[1] - pts.get(i - 1)[1]);
        }
        boolean drawing = Store.get(getContext()).drawOn() && length > 90 * dp && length > 1.3 * chord;
        if (drawing && touchedItem == null) {
            host.onDrawing(pts);
            return;
        }
        if (dy > 0 && dy > 1.3f * Math.abs(dx)) {
            host.onGesture(a[0] > getWidth() / 2f ? "gDownRight" : "gDownLeft");
        } else if (dy < 0 && -dy > 1.3f * Math.abs(dx)) {
            host.onGesture("gUp");
        } else if (Math.abs(dx) > 1.3f * Math.abs(dy)) {
            host.onGesture(dx < 0 ? "gLeft" : "gRight");
        }
    }

    // ------------------------------------------------------------ anneau d'appui long

    private long holdAt = -1;

    /** Appui long dans le vide : un anneau se remplit sous le doigt jusqu'au menu. */
    private void drawHold(android.graphics.Canvas c) {
        if (holdAt < 0) return;
        if (decided || pendingSwipe || touchedItem != null || Store.get(getContext()).speedFactor() == 0f) {
            holdAt = -1;
            return;
        }
        long since = android.os.SystemClock.uptimeMillis() - holdAt;
        if (since < 120) { // un simple toucher ne montre rien
            postInvalidateOnAnimation();
            return;
        }
        float p = Math.min(1f, (since - 120) / (float) (LONG_PRESS_MS - 120));
        android.graphics.Paint pt = fxPaint;
        pt.reset();
        pt.setAntiAlias(true);
        int accent = Store.get(getContext()).accent();
        float r = 34 * dp;
        pt.setColor(accent);
        pt.setAlpha((int) (40 * p));
        c.drawCircle(downX, downY, r * (0.6f + 0.4f * p), pt);
        pt.setStyle(android.graphics.Paint.Style.STROKE);
        pt.setStrokeWidth(3 * dp);
        pt.setStrokeCap(android.graphics.Paint.Cap.ROUND);
        pt.setAlpha((int) (220 * Math.min(1f, p * 2)));
        android.graphics.RectF o = new android.graphics.RectF(downX - r, downY - r, downX + r, downY + r);
        c.drawArc(o, -90, 360 * p, false, pt);
        if (p < 1f) postInvalidateOnAnimation();
        else holdAt = -1;
    }

    // ------------------------------------------------------------ onde au lancement

    private float rippleX, rippleY;
    private long rippleAt = -1;

    /** Une onde part de l'icône touchée au moment où l'appli s'ouvre. */
    void ripple(float x, float y) {
        if (Store.get(getContext()).speedFactor() == 0f) return;
        rippleX = x;
        rippleY = y;
        rippleAt = android.os.SystemClock.uptimeMillis();
        invalidate();
    }

    private void drawRipple(android.graphics.Canvas c) {
        if (rippleAt < 0) return;
        float t = (android.os.SystemClock.uptimeMillis() - rippleAt) / 420f;
        if (t >= 1f) {
            rippleAt = -1;
            return;
        }
        float e = 1f - (1f - t) * (1f - t) * (1f - t);
        android.graphics.Paint p = fxPaint;
        p.reset();
        p.setAntiAlias(true);
        int accent = Store.get(getContext()).accent();
        p.setStyle(android.graphics.Paint.Style.FILL);
        p.setColor(accent);
        p.setAlpha((int) (70 * (1f - t)));
        c.drawCircle(rippleX, rippleY, 30 * dp + 90 * dp * e, p);
        p.setStyle(android.graphics.Paint.Style.STROKE);
        p.setStrokeWidth(2.5f * dp * (1f - t) + 0.5f * dp);
        p.setAlpha((int) (200 * (1f - t)));
        c.drawCircle(rippleX, rippleY, 30 * dp + 140 * dp * e, p);
        postInvalidateOnAnimation();
    }

    // ------------------------------------------------------------ luminosité à deux doigts

    private boolean brightTouch(MotionEvent e) {
        int action = e.getActionMasked();
        if (action == MotionEvent.ACTION_POINTER_DOWN && !brightOn) {
            // Le geste à un doigt en cours est abandonné.
            brightOn = true;
            brightActive = false;
            removeCallbacks(longPress);
            removeCallbacks(homeMenu);
            grid.release();
            pendingSwipe = false;
            trail.clear();
            decided = true;
            brightMid = (e.getY(0) + e.getY(1)) / 2f;
            return true;
        }
        if (action == MotionEvent.ACTION_MOVE && e.getPointerCount() >= 2) {
            float mid = (e.getY(0) + e.getY(1)) / 2f;
            if (!brightActive) {
                if (Math.abs(mid - brightMid) < 22 * dp) return true;
                if (!Brightness.allowed(getContext())) {
                    brightOn = false;
                    android.widget.Toast.makeText(getContext(), "Autorise « Modifier les paramètres système » "
                            + "pour régler la luminosité à deux doigts", android.widget.Toast.LENGTH_LONG).show();
                    try {
                        getContext().startActivity(new android.content.Intent(
                                android.provider.Settings.ACTION_MANAGE_WRITE_SETTINGS,
                                android.net.Uri.parse("package:" + getContext().getPackageName()))
                                .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK));
                    } catch (RuntimeException ignored) {
                    }
                    return true;
                }
                brightActive = true;
                brightMid = mid;
                brightMax = Brightness.max(getContext());
                brightStart = Brightness.get(getContext());
                brightPos = brightStart;
                Haptics.play(this, HapticFeedbackConstants.CLOCK_TICK);
            }
            // Vers le haut : plus clair ; vers le bas : plus sombre.
            float p = Math.max(0f, Math.min(1f, brightStart - (mid - brightMid) / (getHeight() * 0.55f)));
            if (Math.abs(p - brightPos) > 0.004f) {
                if ((p == 0f || p == 1f) && p != brightPos) Haptics.play(this, HapticFeedbackConstants.CLOCK_TICK);
                brightPos = p;
                Brightness.set(getContext(), p, brightMax);
            }
            brightShownAt = android.os.SystemClock.uptimeMillis();
            invalidate();
            return true;
        }
        if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
            brightOn = false;
            brightShownAt = android.os.SystemClock.uptimeMillis();
            invalidate();
        }
        return true;
    }

    /** Jauge discrète à droite, le temps du réglage (puis elle s'efface). */
    private void drawBrightness(android.graphics.Canvas c) {
        long since = android.os.SystemClock.uptimeMillis() - brightShownAt;
        if (!brightActive) return;
        if (!brightOn && since > 700) {
            brightActive = false;
            return;
        }
        float a = brightOn ? 1f : 1f - since / 700f;
        float w = 44 * dp, h = Math.min(getHeight() * 0.42f, 300 * dp);
        float x = getWidth() - w - 22 * dp, y = (getHeight() - h) / 2f;
        android.graphics.Paint p = fxPaint;
        p.reset();
        p.setAntiAlias(true);
        p.setColor(0xCC15171C);
        p.setAlpha((int) (0xCC * a));
        c.drawRoundRect(x, y, x + w, y + h, w / 2, w / 2, p);
        c.save();
        android.graphics.Path clip = new android.graphics.Path();
        clip.addRoundRect(new android.graphics.RectF(x, y, x + w, y + h), w / 2, w / 2,
                android.graphics.Path.Direction.CW);
        c.clipPath(clip);
        p.setColor(0xFFF2F3F7);
        p.setAlpha((int) (235 * a));
        c.drawRect(x, y + h * (1f - brightPos), x + w, y + h, p);
        c.restore();
        // Petit soleil en bas de la jauge.
        float sx = x + w / 2, sy = y + h - w / 2;
        p.setColor(brightPos > 0.12f ? 0xFF15171C : 0xFFF2F3F7);
        p.setAlpha((int) (255 * a));
        c.drawCircle(sx, sy, 4.5f * dp, p);
        p.setStrokeWidth(1.8f * dp);
        p.setStrokeCap(android.graphics.Paint.Cap.ROUND);
        for (int i = 0; i < 8; i++) {
            double ang = Math.PI / 4 * i;
            c.drawLine(sx + 7 * dp * (float) Math.cos(ang), sy + 7 * dp * (float) Math.sin(ang),
                    sx + 10 * dp * (float) Math.cos(ang), sy + 10 * dp * (float) Math.sin(ang), p);
        }
        if (!brightOn) postInvalidateOnAnimation();
    }

    /** Ouvre un dossier (ou sous-dossier) avec ses réglages, centré en (x, y). */
    /** Applis d'une lettre de la bulle, autour de la lettre (comme un sous-dossier). */
    void openLetterAt(String letter, float x, float y) {
        folderWheel.open(letter, Store.get(getContext()).accent(), sphere.appsOf(letter), x, y, false);
    }

    /** Ouvre le cercle d'une bulle de la grille en (x, y) ; false si elle n'a rien à montrer. */
    private boolean openBubble(String key, float x, float y, MotionEvent e) {
        int accent = Store.get(getContext()).accent();
        if (Store.BUBBLE_PEOPLE.equals(key)) {
            if (!Contacts.allowed(getContext())) {
                host.onNeedContacts();
                return false;
            }
            List<AppRepository.AppEntry> list = Contacts.favorites(getContext());
            if (list.isEmpty()) {
                android.widget.Toast.makeText(getContext(), "Mets des contacts en favoris (étoile) dans l'appli "
                        + "Contacts : ils apparaîtront ici", android.widget.Toast.LENGTH_LONG).show();
                return false;
            }
            folderWheel.open("Favoris", accent, list, x, y, false);
        } else {
            List<AppRepository.AppEntry> letters = sphere.letters();
            if (letters.isEmpty()) return false;
            folderWheel.openCompact("Alphabet", accent, letters, x, y);
        }
        folderForwarding = true;
        folderWheel.handleTouch(e);
        return true;
    }

    /** Bulle alphabet touchée : les lettres en cercle autour d'elle ; le doigt continue dedans. */
    private void openLetters(MotionEvent e) {
        heldBubble = sphere;
        List<AppRepository.AppEntry> letters = sphere.letters();
        if (letters.isEmpty()) return;
        sphere.pop();
        folderWheel.openCompact("Alphabet", Store.get(getContext()).accent(), letters, sphere.bubbleX(), sphere.bubbleY());
        folderForwarding = true;
        folderWheel.handleTouch(e);
        postDelayed(bubbleHold, 550);
    }

    /** Bulle maintenue sans bouger : le cercle se referme, la bulle suit le doigt. */
    private SphereView people, heldBubble;

    private final Runnable bubbleHold = () -> {
        SphereView held = this.heldBubble;
        if (!folderForwarding || folderWheel().hasMoved() || held == null) return;
        folderWheel().close();
        folderForwarding = false;
        sphereForwarding = true;
        held.startMove();
    };

    void setPeople(SphereView p) {
        people = p;
        p.setSnapper(this::snapBubble);
        addView(p, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));
    }

    /** Bulle contacts touchée : les contacts favoris en cercle ; le doigt continue dedans. */
    private void openPeople(MotionEvent e) {
        heldBubble = people;
        if (!Contacts.allowed(getContext())) {
            host.onNeedContacts();
            return;
        }
        List<AppRepository.AppEntry> list = Contacts.favorites(getContext());
        if (list.isEmpty()) {
            android.widget.Toast.makeText(getContext(), "Mets des contacts en favoris (étoile) dans l'appli "
                    + "Contacts : ils apparaîtront ici", android.widget.Toast.LENGTH_LONG).show();
            return;
        }
        people.pop();
        folderWheel.open("Favoris", Store.get(getContext()).accent(), list, people.bubbleX(), people.bubbleY(), false);
        folderForwarding = true;
        folderWheel.handleTouch(e);
        postDelayed(bubbleHold, 550);
    }

    void openFolderAt(String name, float x, float y) {
        folderWheel.setIconFactor(grid.folderIconFactor(name));
        folderWheel.setStyle(grid.folderOpenStyle(name));
        folderWheel.setShowName(grid.folderShowName(name));
        folderWheel.open(name, grid.folderColor(name), grid.folderApps(name), x, y);
    }

    /** Sous-dossier touché sur un dossier à icônes directes : il s'ouvre et attend un toucher. */
    void openFolderSticky(String name, float x, float y) {
        openFolderAt(name, x, y);
        folderWheel.makeSticky();
    }

    /**
     * Appui puis glissé sur une appli qui a des applis liées : elles s'ouvrent comme un dossier
     * autour de l'icône, et le geste continue jusqu'à l'appli choisie.
     */
    private boolean openLinked(MotionEvent current) {
        AppRepository.AppEntry app = grid.appOf(touchedItem);
        if (app == null) return false;
        String key = Store.key(app.component);
        List<AppRepository.AppEntry> linked = Menus.linkedEntries(getContext(), key);
        float[] c = grid.centerOf(touchedItem);
        if (linked.isEmpty() || c == null) return false;
        Store store = Store.get(getContext());
        folderWheel.openLinked(app.label, store.accent(), linked, c[0] + gl(), c[1] + gt(),
                store.linkedStyle(key));
        folderForwarding = true;
        MotionEvent down = MotionEvent.obtain(downTime, SystemClock.uptimeMillis(),
                MotionEvent.ACTION_DOWN, downX, downY, 0);
        folderWheel.handleTouch(down);
        down.recycle();
        folderWheel.handleTouch(current);
        return true;
    }

    /**
     * Ouvre la roue des applis récentes autour de (x, y). Si {@code current} n'est pas nul, le
     * geste en cours continue dans la roue.
     */
    void openRecents(float x, float y, MotionEvent current) {
        List<AppRepository.AppEntry> apps = host.recentApps();
        if (apps.isEmpty()) {
            android.widget.Toast.makeText(getContext(), "Aucune appli récente pour l'instant",
                    android.widget.Toast.LENGTH_SHORT).show();
            return;
        }
        folderWheel.open("Récentes", Store.get(getContext()).accent(), apps, x, y, false);
        if (current == null) return;
        folderForwarding = true;
        MotionEvent down = MotionEvent.obtain(downTime, SystemClock.uptimeMillis(),
                MotionEvent.ACTION_DOWN, x, y, 0);
        folderWheel.handleTouch(down);
        down.recycle();
        folderWheel.handleTouch(current);
    }

    /** Déplacement d'une appli, d'un dossier ou d'un widget. */
    private boolean dragTouch(MotionEvent e) {
        float x = e.getX(), y = e.getY();
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_MOVE:
                if (Math.hypot(x - downX, y - downY) >= slop) dragMoved = true;
                grid.moveDrag(x, y);
                return true;
            case MotionEvent.ACTION_UP:
                draggingItem = false;
                grid.endDrag(x - gl(), y - gt());
                return true;
            case MotionEvent.ACTION_CANCEL:
                draggingItem = false;
                grid.endDrag(-1, -1);
                return true;
        }
        return true;
    }
}

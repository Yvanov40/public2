package fr.minilauncher;

import android.appwidget.AppWidgetHost;
import android.appwidget.AppWidgetHostView;
import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProviderInfo;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.drawable.Drawable;
import android.os.Build;
import android.os.Bundle;
import android.text.TextPaint;
import android.text.TextUtils;
import android.util.SizeF;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;

import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Set;
import java.util.List;
import java.util.Map;

/**
 * La grille de l'écran d'accueil : 4 colonnes sous l'horloge, avec des applis et des widgets.
 * Placement automatique à la première case libre ; déplacement par glisser-déposer.
 */
final class HomeGrid extends FrameLayout {

    private int cols = 4;
    /** Textes de l'accueil en foncé (fond d'écran clair). Réglé par HomeActivity. */
    static boolean darkText;
    private float topOffset = -1; // bas de l'horloge (-1 : pas encore connu)

    private final float dp;
    private final Store store;
    private final AppWidgetHost widgetHost;
    private final AppWidgetManager widgetManager;
    private final Map<Integer, AppWidgetHostView> widgetViews = new HashMap<>();
    private final Map<String, MiniView> miniViews = new HashMap<>(); // widgets du launcher
    private final Map<View, Store.HomeItem> viewItems = new HashMap<>();
    private final Rect safe = new Rect();

    private List<Store.HomeItem> items = Collections.emptyList();
    private Map<String, AppRepository.AppEntry> apps = new HashMap<>();
    private boolean appsLoaded;
    private List<AppRepository.AppEntry> lastList;

    private float left, top, cellW, cellH;
    private int rows;

    // Glisser-déposer
    private Store.HomeItem dragItem;
    private View dragView;
    private float dragStartX, dragStartY;

    HomeGrid(Context context, AppWidgetHost host) {
        super(context);
        dp = getResources().getDisplayMetrics().density;
        store = Store.get(context);
        widgetHost = host;
        widgetManager = AppWidgetManager.getInstance(context);
        setClipChildren(false);
    }

    void setSafe(Rect r) {
        if (!safe.equals(r)) {
            safe.set(r);
            rebuild();
        }
    }

    void setApps(List<AppRepository.AppEntry> list) {
        if (list == lastList) {
            // Même liste, icônes en cours de chargement : un simple rafraîchissement suffit.
            for (int i = 0; i < getChildCount(); i++) getChildAt(i).invalidate();
            return;
        }
        lastList = list;
        Map<String, AppRepository.AppEntry> map = new HashMap<>();
        for (AppRepository.AppEntry e : list) map.put(Store.key(e.component), e);
        apps = map;
        appsLoaded = !list.isEmpty();
        rebuild();
    }

    /** Relit les éléments enregistrés (après un ajout depuis un menu, par exemple). */
    void reload() {
        items = store.homeItems();
        rebuild();
    }

    int rows() {
        return rows;
    }

    int cols() {
        return cols;
    }

    /** Le haut de la grille : juste sous l'horloge (ou en haut si elle est masquée). */
    void setTopOffset(float y) {
        if (Math.abs(y - topOffset) > 1) {
            topOffset = y;
            rebuild();
        }
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        post(this::rebuild);
    }

    private boolean computeGrid() {
        int w = getWidth(), h = getHeight();
        if (w == 0 || h == 0) return false;
        cols = Math.max(2, Math.min(7, store.cols()));
        float pad = 10 * dp;
        left = safe.left + pad;
        cellW = (w - safe.left - safe.right - 2 * pad) / cols;
        top = Math.max(safe.top + 8 * dp, topOffset >= 0 ? topOffset : safe.top + 150 * dp);
        float bottom = h - Math.max(safe.bottom, 16 * dp) - 8 * dp;
        int wanted = store.rowsSetting();
        float iconCell = (store.iconSize() + (store.labels() ? 40 : 20)) * dp;
        if (store.labels()) iconCell += labelExtra(store, getResources().getDisplayMetrics().scaledDensity);
        if (wanted > 0) {
            rows = wanted;
            cellH = (bottom - top) / rows;
        } else {
            cellH = Math.max(iconCell, 90 * dp);
            rows = Math.max(1, (int) ((bottom - top) / cellH));
        }
        return true;
    }

    void rebuild() {
        if (!computeGrid()) return;
        if (dragItem != null) return; // pas pendant un déplacement
        // Les widgets déjà affichés restent en place (pas de rechargement) ; le reste est recréé.
        for (int i = getChildCount() - 1; i >= 0; i--) {
            if (!stays(getChildAt(i))) removeViewAt(i);
        }
        viewItems.clear();
        boolean changed = false;

        // Nettoyage : applis désinstallées, widgets disparus.
        for (int i = items.size() - 1; i >= 0; i--) {
            Store.HomeItem it = items.get(i);
            if (it.widget) {
                if (widgetManager.getAppWidgetInfo(it.widgetId) == null) {
                    widgetHost.deleteAppWidgetId(it.widgetId);
                    widgetViews.remove(it.widgetId);
                    items.remove(i);
                    changed = true;
                }
            } else if (it.folder != null) {
                if (Store.find(store.groups(), it.folder) == null) {
                    items.remove(i);
                    changed = true;
                }
            } else if (Minis.is(it.key)) {
                if (!Minis.known(it.key)) {
                    items.remove(i);
                    changed = true;
                }
            } else if (Store.isBubble(it.key)) {
                if (!store.flag(Store.bubbleFlag(it.key), true)) {
                    items.remove(i);
                    changed = true;
                }
            } else if (appsLoaded && !apps.containsKey(it.key)) {
                items.remove(i);
                changed = true;
            }
        }
        // Les bulles sont des éléments de la grille, comme les dossiers : on les y ajoute (près de
        // leur ancienne place flottante) si elles sont activées et pas encore posées.
        for (String bk : new String[]{Store.BUBBLE_ALPHA, Store.BUBBLE_PEOPLE, Store.BUBBLE_MOSAIC}) {
            if (!store.flag(Store.bubbleFlag(bk), true)) continue;
            boolean has = false;
            for (Store.HomeItem o : items) if (bk.equals(o.key) && o.folder == null && !o.widget) has = true;
            if (has) continue;
            Store.HomeItem b = new Store.HomeItem();
            b.key = bk;
            boolean ppl = Store.BUBBLE_PEOPLE.equals(bk), mos = Store.BUBBLE_MOSAIC.equals(bk);
            float fx = (mos ? store.num("mosaicX", 180) : store.num(ppl ? "peopleBx" : "sphereBx", ppl ? 500 : 820)) / 1000f * getWidth();
            float fy = (mos ? store.num("mosaicY", 780) : store.num(ppl ? "peopleBy" : "sphereBy", ppl ? 690 : 780)) / 1000f * getHeight();
            int c = (int) Math.floor((fx - left) / cellW), r = (int) Math.floor((fy - top) / cellH);
            if (fits(c, r, 1, 1, null)) {
                b.col = c;
                b.row = r;
            }
            items.add(b);
            changed = true;
        }
        // Placement des nouveaux et de ceux qui ne tiennent plus (écran plus petit).
        for (Store.HomeItem it : items) {
            it.w = Math.max(1, Math.min(cols, it.w));
            it.h = Math.max(1, Math.min(rows, it.h));
            if (it.col < 0 || it.row < 0 || it.col + it.w > cols || it.row + it.h > rows || !fits(it.col, it.row, it.w, it.h, it)) {
                int[] free = findFree(it.w, it.h, it);
                if (free == null) {
                    it.col = -1;
                    continue;
                }
                it.col = free[0];
                it.row = free[1];
                changed = true;
            }
        }
        if (changed) store.setHomeItems(items);

        Set<View> kept = new HashSet<>();
        for (Store.HomeItem it : items) {
            if (it.col < 0) continue;
            View v = it.widget ? widgetView(it) : it.folder != null ? folderView(it) : appView(it);
            if (v == null) continue;
            LayoutParams lp = new LayoutParams((int) (it.w * cellW), (int) (it.h * cellH));
            lp.leftMargin = (int) (left + it.col * cellW);
            lp.topMargin = (int) (top + it.row * cellH);
            if (v.getParent() == this) {
                v.setLayoutParams(lp);
            } else {
                if (v.getParent() != null) ((ViewGroup) v.getParent()).removeView(v);
                addView(v, lp);
            }
            kept.add(v);
            viewItems.put(v, it);
            // Transparence réglable (Réglages > Accueil > Grille).
            v.setAlpha((it.widget || Minis.is(it.key) ? store.widgetAlpha() : store.iconAlpha()) / 100f);
            if (it.widget) {
                styleWidget(v);
                sizeWidget((AppWidgetHostView) v, it);
            }
        }
        for (int i = getChildCount() - 1; i >= 0; i--) {
            if (!kept.contains(getChildAt(i))) removeViewAt(i);
        }
        if (editing) startJiggle(); // les nouvelles vues frétillent aussi
    }

    // ------------------------------------------------------------ modifier l'accueil

    private boolean editing;
    private final Map<View, android.animation.ObjectAnimator> jiggles = new HashMap<>();
    private final Paint badgePaint = new Paint(Paint.ANTI_ALIAS_FLAG);

    boolean isEditing() {
        return editing;
    }

    /** Mode « Modifier l'accueil » : tout frétille, chaque appli et widget a son « − ». */
    void setEditing(boolean on) {
        editing = on;
        if (on) startJiggle();
        else {
            for (android.animation.ObjectAnimator a : jiggles.values()) a.cancel();
            jiggles.clear();
            for (int i = 0; i < getChildCount(); i++) getChildAt(i).animate().rotation(0f).setDuration(150).start();
        }
        invalidate();
    }

    private void startJiggle() {
        java.util.Random rnd = new java.util.Random();
        for (View v : viewItems.keySet()) {
            if (jiggles.containsKey(v) || v == dragView) continue;
            float amp = panel(viewItems.get(v)) ? 0.8f : 2.2f;
            android.animation.ObjectAnimator a = android.animation.ObjectAnimator.ofFloat(v, View.ROTATION,
                    -amp, amp);
            a.setDuration(120 + rnd.nextInt(40));
            a.setRepeatMode(android.animation.ValueAnimator.REVERSE);
            a.setRepeatCount(android.animation.ValueAnimator.INFINITE);
            a.setStartDelay(rnd.nextInt(120));
            a.start();
            jiggles.put(v, a);
        }
        // Les vues disparues ne frétillent plus.
        jiggles.keySet().removeIf(v -> {
            if (viewItems.containsKey(v)) return false;
            jiggles.get(v).cancel();
            return true;
        });
    }

    /** Arrête le frétillement de l'élément qu'on déplace. */
    void stopJiggle(Store.HomeItem it) {
        View v = viewOf(it);
        android.animation.ObjectAnimator a = v == null ? null : jiggles.remove(v);
        if (a != null) a.cancel();
    }

    /** Position (grille) du « − » d'un élément, ou null pour un dossier. */
    private float[] badgeOf(View v, Store.HomeItem it) {
        if (it.folder != null) return null;
        float r = 11 * dp;
        float iconHalf = store.iconSize() * dp / 2f;
        float cx = panel(it) ? v.getLeft() + 12 * dp : v.getLeft() + v.getWidth() / 2f - iconHalf + 2 * dp;
        float cy = panel(it) ? v.getTop() + 12 * dp : v.getTop() + Math.max(4 * dp, (v.getHeight()
                - (2 * iconHalf + (store.labels() ? 22 * dp : 0))) / 2f) + 2 * dp;
        return new float[]{cx, cy, r};
    }

    /** L'élément dont le « − » est sous (x, y), en coordonnées de la grille. */
    Store.HomeItem removeBadgeAt(float x, float y) {
        if (!editing) return null;
        for (Map.Entry<View, Store.HomeItem> e : viewItems.entrySet()) {
            float[] b = badgeOf(e.getKey(), e.getValue());
            if (b != null && Math.hypot(x - b[0], y - b[1]) < b[2] + 8 * dp) return e.getValue();
        }
        return null;
    }

    /** Retire un élément de l'accueil (appli ou widget). */
    void removeItem(Store.HomeItem it) {
        items = store.homeItems();
        Store.HomeItem m = same(it);
        if (m != null) items.remove(m);
        store.setHomeItems(items);
        rebuild();
    }

    private void drawBadges(Canvas canvas) {
        if (!editing) return;
        for (Map.Entry<View, Store.HomeItem> e : viewItems.entrySet()) {
            View v = e.getKey();
            if (v == dragView) continue;
            float[] b = badgeOf(v, e.getValue());
            if (b == null) continue;
            canvas.save();
            canvas.rotate(v.getRotation(), v.getLeft() + v.getWidth() / 2f, v.getTop() + v.getHeight() / 2f);
            badgePaint.setStyle(Paint.Style.FILL);
            badgePaint.setColor(0xF02A2D36);
            canvas.drawCircle(b[0], b[1], b[2], badgePaint);
            badgePaint.setStyle(Paint.Style.STROKE);
            badgePaint.setStrokeWidth(dp);
            badgePaint.setColor(0x55FFFFFF);
            canvas.drawCircle(b[0], b[1], b[2], badgePaint);
            badgePaint.setStrokeWidth(2.2f * dp);
            badgePaint.setStrokeCap(Paint.Cap.ROUND);
            badgePaint.setColor(Color.WHITE);
            canvas.drawLine(b[0] - b[2] * 0.45f, b[1], b[0] + b[2] * 0.45f, b[1], badgePaint);
            canvas.restore();
        }
        postInvalidateOnAnimation();
    }

    /** Vue gardée d'un rafraîchissement à l'autre : elle a son propre état. */
    private static boolean stays(View v) {
        return v instanceof AppWidgetHostView || v instanceof MiniView;
    }

    /** Un widget, d'Android ou du launcher. */
    private static boolean panel(Store.HomeItem it) {
        return it.widget || Minis.is(it.key);
    }

    /** Le widget du launcher de cet élément, ou null. */
    MiniView miniOf(Store.HomeItem it) {
        return it == null || it.widget || it.folder != null || !Minis.is(it.key) ? null : miniViews.get(it.key);
    }

    /** Pose un widget du launcher à la première place libre ; false s'il n'y en a pas. */
    boolean addMini(String type, int w, int h) {
        items = store.homeItems();
        computeGrid();
        w = Math.min(cols, w);
        h = Math.min(Math.max(1, rows), h);
        int[] free = findFree(w, h, null);
        // Pas la place voulue : on essaie plus petit, il pourra être agrandi ensuite.
        while (free == null && (w > 2 || h > 1)) {
            if (h > 1 && h >= w) h--;
            else if (w > 2) w--;
            else h--;
            free = findFree(w, h, null);
        }
        if (free == null) return false;
        Store.HomeItem it = new Store.HomeItem();
        it.key = Minis.fresh(store, type);
        it.w = w;
        it.h = h;
        it.col = free[0];
        it.row = free[1];
        items.add(it);
        store.setHomeItems(items);
        rebuild();
        post(() -> land(itemInCell(left + (it.col + 0.5f) * cellW, top + (it.row + 0.5f) * cellH)));
        return true;
    }

    private View appView(Store.HomeItem it) {
        if (Minis.is(it.key)) {
            MiniView v = miniViews.get(it.key);
            if (v == null) miniViews.put(it.key, v = MiniMore.make(getContext(), it.key, false));
            return v;
        }
        if (Store.isBubble(it.key)) {
            int kind = Store.BUBBLE_PEOPLE.equals(it.key) ? 1 : Store.BUBBLE_MOSAIC.equals(it.key) ? 2 : 0;
            return new BubbleIconView(getContext(), kind, store);
        }
        AppRepository.AppEntry app = apps.get(it.key);
        if (app == null) return null;
        return new AppIconView(getContext(), app, store.iconSize(), store.labels());
    }

    private View folderView(Store.HomeItem it) {
        Store.Group g = Store.find(store.groups(), it.folder);
        if (g == null) return null;
        return new FolderIconView(getContext(), g, folderApps(g.name), store, it.w > 1 || it.h > 1);
    }

    /** Les applis d'un dossier, dans l'ordre alphabétique. */
    List<AppRepository.AppEntry> folderApps(String name) {
        Map<String, AppRepository.AppEntry> byKey = new HashMap<>();
        for (AppRepository.AppEntry e : sortedApps()) byKey.put(Store.key(e.component), e);
        return folderApps(store.groups(), name, byKey, 0);
    }

    private List<AppRepository.AppEntry> folderApps(List<Store.Group> gs, String name,
                                                    Map<String, AppRepository.AppEntry> byKey, int depth) {
        List<AppRepository.AppEntry> out = new java.util.ArrayList<>();
        Store.Group g = Store.find(gs, name);
        if (g == null) return out;
        // L'ordre choisi par l'utilisateur (Organiser) : place dans le cercle et applis visibles.
        for (String k : g.apps) {
            AppRepository.AppEntry e = byKey.get(k);
            if (e == null && depth < 4) {
                android.content.ComponentName cn = android.content.ComponentName.unflattenFromString(k);
                if (Store.isSub(cn)) e = subEntry(gs, cn.getClassName(), byKey, depth + 1);
            }
            if (e != null) out.add(e);
        }
        if (g.byUsage && out.size() > 1) {
            // Ordre automatique : les plus utilisées d'abord (au plus près du doigt) ; à égalité,
            // l'ordre choisi à la main.
            Map<String, Integer> use = new HashMap<>();
            for (Map.Entry<String, Integer> u : store.usage()) use.put(u.getKey(), u.getValue());
            List<AppRepository.AppEntry> manual = new java.util.ArrayList<>(out);
            out.sort((a, b) -> {
                int c = Integer.compare(use.getOrDefault(Store.key(b.component), 0),
                        use.getOrDefault(Store.key(a.component), 0));
                return c != 0 ? c : Integer.compare(manual.indexOf(a), manual.indexOf(b));
            });
        }
        return out;
    }

    /** Un sous-dossier vu comme une appli : son nom et une icône de dossier miniature. */
    private AppRepository.AppEntry subEntry(List<Store.Group> gs, String name,
                                            Map<String, AppRepository.AppEntry> byKey, int depth) {
        Store.Group g = Store.find(gs, name);
        if (g == null) return null;
        List<AppRepository.AppEntry> inner = folderApps(gs, name, byKey, depth);
        return new AppRepository.AppEntry(name, Store.subComponent(name), null,
                new FolderDrawable(g, inner, store));
    }

    /**
     * Toutes les applis, plus les dossiers qu'on peut ranger dans {@code into} (pas lui-même,
     * ni un dossier qui le contient déjà).
     */
    List<AppRepository.AppEntry> appsWithFolders(String into) {
        List<AppRepository.AppEntry> out = new java.util.ArrayList<>();
        List<Store.Group> gs = store.groups();
        Map<String, AppRepository.AppEntry> byKey = new HashMap<>();
        for (AppRepository.AppEntry e : sortedApps()) byKey.put(Store.key(e.component), e);
        for (Store.Group g : gs) {
            if (g.name.equals(into) || store.folderContains(g.name, into)) continue;
            AppRepository.AppEntry e = subEntry(gs, g.name, byKey, 1);
            if (e != null) out.add(e);
        }
        out.addAll(sortedApps());
        return out;
    }

    /** Icône d'un sous-dossier : même style que l'icône du dossier sur l'accueil. */
    static final class FolderDrawable extends android.graphics.drawable.Drawable {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint text = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final List<android.graphics.drawable.Drawable> icons = new java.util.ArrayList<>();
        private final Store.Group g;
        private final int count, tileAlpha;
        private final boolean border;

        FolderDrawable(Store.Group g, List<AppRepository.AppEntry> apps, Store store) {
            this.g = g;
            count = apps.size();
            tileAlpha = (int) (255 * store.folderTile() / 100f);
            border = store.folderBorder();
            text.setTextAlign(Paint.Align.CENTER);
            text.setTypeface(android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.BOLD));
            for (int i = 0; i < Math.min(4, apps.size()); i++) {
                if (apps.get(i).icon != null) icons.add(Sheet.copy(apps.get(i).icon));
            }
        }

        private void drawText(Canvas c, String s, float x, float y, float size) {
            text.setColor(0xFF111320);
            text.setTextSize(size);
            Rect tb = new Rect();
            text.getTextBounds(s, 0, s.length(), tb);
            c.drawText(s, x, y + tb.height() / 2f - tb.bottom, text);
        }

        @Override
        public void draw(Canvas c) {
            Rect b = getBounds();
            float w = b.width(), half = w / 2f, cx = b.exactCenterX(), cy = b.exactCenterY();
            android.graphics.RectF r = new android.graphics.RectF(b);
            float corner = g.shape == 1 ? half : half * 0.45f;
            if (g.style == 3) {
                // Invisible : un contour discret pour le retrouver dans le cercle.
                paint.setStyle(Paint.Style.STROKE);
                paint.setStrokeWidth(Math.max(2f, w * 0.03f));
                paint.setColor(0x80FFFFFF);
                paint.setPathEffect(new android.graphics.DashPathEffect(new float[]{w * 0.08f, w * 0.07f}, 0));
                r.inset(w * 0.04f, w * 0.04f);
                c.drawRoundRect(r, corner, corner, paint);
                paint.setPathEffect(null);
                paint.setStyle(Paint.Style.FILL);
                return;
            }
            paint.setStyle(Paint.Style.FILL);
            if (g.style == 2) {
                paint.setColor(g.color);
                c.drawRoundRect(r, corner, corner, paint);
                drawText(c, g.name.isEmpty() ? "?" : g.name.substring(0, 1).toUpperCase(), cx, cy, half * 0.95f);
                return;
            }
            paint.setColor(tileTint(g.color)); // fond teinté de la couleur du dossier
            paint.setAlpha(Math.max(tileAlpha, 120)); // reste visible sur le fond du cercle
            c.drawRoundRect(r, corner, corner, paint);
            if (border) {
                paint.setColor(g.color);
                paint.setStyle(Paint.Style.STROKE);
                paint.setStrokeWidth(Math.max(2f, w * 0.04f));
                android.graphics.RectF rb = new android.graphics.RectF(r);
                rb.inset(w * 0.02f, w * 0.02f);
                c.drawRoundRect(rb, corner, corner, paint);
                paint.setStyle(Paint.Style.FILL);
            }
            if (g.style == 1) {
                if (!icons.isEmpty()) {
                    float m = half * 0.72f;
                    icons.get(0).setBounds((int) (cx - m), (int) (cy - m), (int) (cx + m), (int) (cy + m));
                    icons.get(0).draw(c);
                }
                float br = half * 0.36f, bx = cx + half - br * 0.6f, by = cy - half + br * 0.6f;
                paint.setColor(g.color);
                c.drawCircle(bx, by, br, paint);
                drawText(c, String.valueOf(count), bx, by, br * 1.1f);
                return;
            }
            float mini = half * 0.38f, gap = half * 0.08f;
            for (int i = 0; i < icons.size(); i++) {
                float mx = cx + (i % 2 == 0 ? -1 : 1) * (mini + gap / 2);
                float my = cy + (i < 2 ? -1 : 1) * (mini + gap / 2);
                icons.get(i).setBounds((int) (mx - mini), (int) (my - mini), (int) (mx + mini), (int) (my + mini));
                icons.get(i).draw(c);
            }
        }

        @Override
        public void setAlpha(int alpha) {
        }

        @Override
        public void setColorFilter(android.graphics.ColorFilter cf) {
        }

        @Override
        public int getOpacity() {
            return android.graphics.PixelFormat.TRANSLUCENT;
        }

        @Override
        public int getIntrinsicWidth() {
            return 192;
        }

        @Override
        public int getIntrinsicHeight() {
            return 192;
        }
    }

    /** Nombre d'applis visibles sur l'icône du dossier (grille ou mini-icônes), 0 si aucune. */
    int folderVisibleCount(Store.HomeItem it) {
        for (Map.Entry<View, Store.HomeItem> e : viewItems.entrySet()) {
            if (e.getValue() == it && e.getKey() instanceof FolderIconView) {
                return ((FolderIconView) e.getKey()).visibleCount();
            }
        }
        return 0;
    }

    /** Toutes les applis, dans l'ordre alphabétique. */
    List<AppRepository.AppEntry> sortedApps() {
        return lastList == null ? new java.util.ArrayList<>() : lastList;
    }

    /** Dossier en mode « icônes directes » ? */
    boolean folderDirect(Store.HomeItem it) {
        if (it == null || it.folder == null) return false;
        Store.Group g = Store.find(store.groups(), it.folder);
        return g != null && g.direct && g.style != 3;
    }

    /**
     * Appli touchée dans un dossier à icônes directes (x, y en coordonnées de la grille), ou
     * null si le toucher n'est pas sur une mini-icône (ou sur « +n »).
     */
    AppRepository.AppEntry folderAppAt(Store.HomeItem it, float x, float y) {
        for (Map.Entry<View, Store.HomeItem> e : viewItems.entrySet()) {
            if (e.getValue() != it || !(e.getKey() instanceof FolderIconView)) continue;
            View v = e.getKey();
            int i = ((FolderIconView) v).appIndexAt(x - v.getLeft(), y - v.getTop());
            List<AppRepository.AppEntry> apps = folderApps(it.folder);
            return i >= 0 && i < apps.size() ? apps.get(i) : null;
        }
        return null;
    }

    /** Facteur de taille des icônes d'un dossier (Personnaliser > Taille des icônes). */
    float folderIconFactor(String name) {
        Store.Group g = Store.find(store.groups(), name);
        float[] factors = {0.55f, 0.75f, 1f, 1.3f, 1.6f};
        return g == null ? 1f : factors[Math.max(0, Math.min(4, g.iconSize))];
    }

    int folderOpenStyle(String name) {
        Store.Group g = Store.find(store.groups(), name);
        return g == null ? 0 : g.openStyle;
    }

    boolean folderShowName(String name) {
        Store.Group g = Store.find(store.groups(), name);
        return g == null || g.showName;
    }

    int folderColor(String name) {
        Store.Group g = Store.find(store.groups(), name);
        return g == null ? 0xFF8FA6FF : g.color;
    }

    private AppWidgetHostView widgetView(Store.HomeItem it) {
        AppWidgetHostView v = widgetViews.get(it.widgetId);
        if (v != null) return v;
        AppWidgetProviderInfo info = widgetManager.getAppWidgetInfo(it.widgetId);
        if (info == null) return null;
        v = widgetHost.createView(getContext().getApplicationContext(), it.widgetId, info);
        v.setAppWidget(it.widgetId, info);
        widgetViews.put(it.widgetId, v);
        return v;
    }

    /** Habillage commun des widgets : marge, coins arrondis, fond en verre facultatif. */
    private void styleWidget(View v) {
        int pad = (int) (store.widgetPad() * dp);
        float radius = store.widgetRadius() * dp;
        int bgStyle = store.widgetBg();
        if (bgStyle == 0) {
            v.setBackground(null);
        } else {
            android.graphics.drawable.GradientDrawable g = new android.graphics.drawable.GradientDrawable();
            g.setColor(bgStyle == 1 ? 0x66101218 : 0x40FFFFFF);
            g.setCornerRadius(radius);
            g.setStroke(Math.max(1, (int) (dp * 0.8f)), 0x2EFFFFFF);
            v.setBackground(new android.graphics.drawable.InsetDrawable(g, pad));
        }
        v.setPadding(pad, pad, pad, pad);
        if (radius <= 0) {
            v.setClipToOutline(false);
            return;
        }
        v.setOutlineProvider(new android.view.ViewOutlineProvider() {
            @Override
            public void getOutline(View view, android.graphics.Outline o) {
                o.setRoundRect(pad, pad, view.getWidth() - pad, view.getHeight() - pad, radius);
            }
        });
        v.setClipToOutline(true);
        v.invalidateOutline();
    }

    @SuppressWarnings("deprecation")
    private void sizeWidget(AppWidgetHostView v, Store.HomeItem it) {
        int wDp = (int) (it.w * cellW / dp) - 2 * store.widgetPad();
        int hDp = (int) (it.h * cellH / dp) - 2 * store.widgetPad();
        if (Build.VERSION.SDK_INT >= 31) {
            v.updateAppWidgetSize(new Bundle(), Collections.singletonList(new SizeF(wDp, hDp)));
        } else {
            v.updateAppWidgetSize(null, wDp, hDp, wDp, hDp);
        }
    }

    // ------------------------------------------------------------ cases

    /** Nombre de cases nécessaires pour un widget. */
    int[] spanFor(AppWidgetProviderInfo info) {
        computeGrid();
        int w = 0, h = 0;
        if (Build.VERSION.SDK_INT >= 31) {
            w = info.targetCellWidth;
            h = info.targetCellHeight;
        }
        if (w <= 0) w = (int) Math.ceil(info.minWidth / Math.max(1f, cellW));
        if (h <= 0) h = (int) Math.ceil(info.minHeight / Math.max(1f, cellH));
        return new int[]{Math.max(1, Math.min(cols, w)), Math.max(1, Math.min(Math.max(1, rows), h))};
    }

    boolean fits(int col, int row, int w, int h, Store.HomeItem exclude) {
        if (col < 0 || row < 0 || col + w > cols || row + h > rows) return false;
        for (Store.HomeItem o : items) {
            if (o == exclude || o.col < 0) continue;
            if (col < o.col + o.w && o.col < col + w && row < o.row + o.h && o.row < row + h) return false;
        }
        return true;
    }

    /**
     * Case libre la plus proche de (x, y) (repère de la grille) : centre de l'icône qu'un dossier y
     * aurait {x, y}, ou null s'il n'y en a pas.
     */
    float[] snapSpot(float x, float y) {
        if (cellW <= 0 || cellH <= 0) return null;
        float half = store.iconSize() * dp / 2f;
        float block = 2 * half + (store.labels() ? 22 * dp + labelExtra(store, getResources().getDisplayMetrics().scaledDensity) : 0);
        float best = Float.MAX_VALUE;
        float[] out = null;
        for (int r = 0; r < rows; r++) {
            for (int c = 0; c < cols; c++) {
                if (!fits(c, r, 1, 1, null)) continue;
                float cx = left + (c + 0.5f) * cellW;
                float cy = top + r * cellH + Math.max(4 * dp, (cellH - block) / 2f) + half;
                float d = (cx - x) * (cx - x) + (cy - y) * (cy - y);
                if (d < best) {
                    best = d;
                    out = new float[]{cx, cy};
                }
            }
        }
        return out;
    }

    int[] findFree(int w, int h, Store.HomeItem exclude) {
        for (int r = 0; r + h <= rows; r++) {
            for (int c = 0; c + w <= cols; c++) {
                if (fits(c, r, w, h, exclude)) return new int[]{c, r};
            }
        }
        return null;
    }

    /** Ajoute un widget à la première place libre. Renvoie false s'il n'y a pas de place. */
    boolean addWidget(int widgetId, int w, int h) {
        items = store.homeItems();
        computeGrid();
        int[] free = findFree(w, h, null);
        if (free == null) return false;
        Store.HomeItem it = new Store.HomeItem();
        it.widget = true;
        it.widgetId = widgetId;
        it.w = w;
        it.h = h;
        it.col = free[0];
        it.row = free[1];
        items.add(it);
        store.setHomeItems(items);
        rebuild();
        return true;
    }

    void remove(Store.HomeItem it) {
        items = store.homeItems();
        Store.HomeItem match = same(it);
        if (match != null) items.remove(match);
        if (it.widget) {
            widgetHost.deleteAppWidgetId(it.widgetId);
            widgetViews.remove(it.widgetId);
        }
        store.setHomeItems(items);
        rebuild();
    }

    /** Change la taille ; déplace l'élément si la nouvelle taille ne tient pas sur place. */
    boolean resize(Store.HomeItem it, int w, int h) {
        items = store.homeItems();
        Store.HomeItem match = same(it);
        if (match == null) return false;
        if (fits(match.col, match.row, w, h, match)) {
            match.w = w;
            match.h = h;
        } else {
            int[] free = findFree(w, h, match);
            if (free == null) return false;
            match.col = free[0];
            match.row = free[1];
            match.w = w;
            match.h = h;
        }
        store.setHomeItems(items);
        rebuild();
        return true;
    }

    private Store.HomeItem same(Store.HomeItem it) {
        for (Store.HomeItem o : items) {
            if (o.widget != it.widget) continue;
            if (it.widget ? o.widgetId == it.widgetId
                    : it.folder != null ? it.folder.equals(o.folder)
                    : o.folder == null && it.key != null && it.key.equals(o.key)) return o;
        }
        return null;
    }

    // ------------------------------------------------------------ toucher

    /** L'élément sous le doigt (coordonnées de la grille), ou null. */
    Store.HomeItem itemAt(float x, float y) {
        for (Map.Entry<View, Store.HomeItem> e : viewItems.entrySet()) {
            View v = e.getKey();
            if (x >= v.getLeft() && x < v.getRight() && y >= v.getTop() && y < v.getBottom()) return e.getValue();
        }
        return null;
    }

    AppRepository.AppEntry appOf(Store.HomeItem it) {
        return it.widget ? null : apps.get(it.key);
    }

    Rect screenBoundsOf(Store.HomeItem it) {
        for (Map.Entry<View, Store.HomeItem> e : viewItems.entrySet()) {
            if (e.getValue() == it) {
                int[] loc = new int[2];
                e.getKey().getLocationOnScreen(loc);
                return new Rect(loc[0], loc[1], loc[0] + e.getKey().getWidth(), loc[1] + e.getKey().getHeight());
            }
        }
        return null;
    }

    void startDrag(Store.HomeItem it, float x, float y) {
        for (Map.Entry<View, Store.HomeItem> e : viewItems.entrySet()) {
            if (e.getValue() == it) {
                dragView = e.getKey();
                dragItem = it;
                dragView.animate().cancel(); // elle finissait peut-être de se poser
                dragView.setTranslationX(0f);
                dragView.setTranslationY(0f);
                dragStartX = x;
                dragStartY = y;
                lastDragX = x;
                tilt = 0f;
                dragView.bringToFront();
                lifted = null;
                if (dragView == unfolded) unfolded = null;
                dragView.setTranslationZ(10 * dp);
                dragView.animate().scaleX(1.08f).scaleY(1.08f).alpha(0.85f).setDuration(120).start();
                invalidateIcons(); // dossiers invisibles : leur contour apparaît
                return;
            }
        }
    }

    private float lastDragX, tilt;

    void moveDrag(float x, float y) {
        if (dragView == null) return;
        dragView.setTranslationX(x - dragStartX);
        dragView.setTranslationY(y - dragStartY);
        // L'élément penche dans le sens du mouvement, comme tenu du bout des doigts.
        float vx = x - lastDragX;
        lastDragX = x;
        tilt += (Math.max(-14f, Math.min(14f, vx * 0.9f)) - tilt) * 0.25f;
        if (store.speedFactor() != 0f) dragView.setRotation(tilt);
        aimDrag(x - getLeft() - getTranslationX(), y - getTop() - getTranslationY());
    }

    // ------------------------------------------------------------ lumière du déplacement

    private final DragLight light = new DragLight();
    private View swollen; // dossier ou appli qui s'apprête à avaler l'élément
    private long landAt;
    private float landX, landY;

    /** Où l'élément tenu se poserait : les mêmes règles que endDrag. */
    private void aimDrag(float fx, float fy) {
        View into = null;
        if (!dragItem.widget) {
            for (Map.Entry<View, Store.HomeItem> e : viewItems.entrySet()) {
                View v = e.getKey();
                Store.HomeItem o = e.getValue();
                if (o == dragItem || o.widget || Store.isFixed(dragItem.key) || Store.isFixed(o.key)) continue;
                if (dragItem.folder != null && o.folder == null) continue;
                if (fx >= v.getLeft() && fx < v.getRight() && fy >= v.getTop() && fy < v.getBottom()) into = v;
            }
        }
        int col = Math.round((dragView.getLeft() + dragView.getTranslationX() - left) / cellW);
        int row = Math.round((dragView.getTop() + dragView.getTranslationY() - top) / cellH);
        col = clampCol(col, dragItem.w);
        row = clampRow(row, dragItem.h);
        aim(fx, fy, into, col, row, dragItem.w, dragItem.h, dragItem);
    }

    /** Appli venue d'un dossier ou de la recherche : les mêmes règles que dropApp et dropFolder. */
    void aimExternal(AppRepository.AppEntry app, float x, float y) {
        if (!externalDrag || app == null || cellW <= 0) return;
        boolean sub = Store.isSub(app.component);
        Store.HomeItem existing = null;
        for (Store.HomeItem o : items) {
            if (sub ? app.label.equals(o.folder) : !o.widget && o.folder == null && Store.key(app.component).equals(o.key)) existing = o;
        }
        for (Map.Entry<View, Store.HomeItem> e : viewItems.entrySet()) {
            View v = e.getKey();
            if (x < v.getLeft() || x >= v.getRight() || y < v.getTop() || y >= v.getBottom()) continue;
            Store.HomeItem o = e.getValue();
            boolean ok = sub ? o.folder != null : !o.widget && !Store.isFixed(o.key);
            aim(x, y, ok ? v : null, o.col, o.row, o.w, o.h, ok ? o : null);
            return;
        }
        int w = sub && existing != null ? existing.w : 1, h = sub && existing != null ? existing.h : 1;
        aim(x, y, null, (int) Math.floor((x - left) / cellW), (int) Math.floor((y - top) / cellH), w, h, existing);
    }

    private void aim(float x, float y, View into, int col, int row, int w, int h, Store.HomeItem self) {
        int state = into != null ? DragLight.INTO : fits(col, row, w, h, self) || (self != null && self == dragItem && makeRoom(col, row, self) != null) ? DragLight.FREE : DragLight.TAKEN;
        col = Math.max(0, Math.min(cols - w, col));
        row = Math.max(0, Math.min(rows - h, row));
        float in = 4 * dp, l = left + col * cellW, t = top + row * cellH;
        boolean changed = into != null
                ? light.aim(x, y, into.getLeft() + in, into.getTop() + in, into.getRight() - in, into.getBottom() - in, state)
                : light.aim(x, y, l + in, t + in, l + w * cellW - in, t + h * cellH - in, state);
        if (changed) Haptics.play(this, android.view.HapticFeedbackConstants.CLOCK_TICK);
        if (into != swollen) {
            swell(swollen, 1f);
            swell(into, 1.12f);
            swollen = into;
        }
        invalidate();
    }

    // Tirer un peu trop loin vise quand même la case du bord.
    private int clampCol(int col, int w) {
        return Math.max(0, Math.min(cols - w, col));
    }

    private int clampRow(int row, int h) {
        return Math.max(0, Math.min(rows - h, row));
    }

    private List<Store.HomeItem> blockers(int col, int row, Store.HomeItem it) {
        List<Store.HomeItem> out = new java.util.ArrayList<>();
        for (Store.HomeItem o : items) {
            if (o == it || o.col < 0) continue;
            if (col < o.col + o.w && o.col < col + it.w && row < o.row + o.h && o.row < row + it.h) out.add(o);
        }
        return out;
    }

    /**
     * Pousse ce qui gêne vers les cases libres les plus proches : nouvelle case de chaque élément
     * déplacé, ou null si c'est impossible. Un petit élément ne pousse jamais un plus grand.
     */
    private Map<Store.HomeItem, int[]> makeRoom(int col, int row, Store.HomeItem it) {
        List<Store.HomeItem> out = blockers(col, row, it);
        for (Store.HomeItem o : out) if (o.w * o.h > it.w * it.h || it.w * it.h == 1) return null;
        out.sort((a, b) -> b.w * b.h - a.w * a.h); // les plus grands d'abord
        boolean[][] used = new boolean[cols][rows];
        for (Store.HomeItem o : items) if (o != it && o.col >= 0 && !out.contains(o)) mark(used, o.col, o.row, o.w, o.h);
        mark(used, col, row, it.w, it.h);
        Map<Store.HomeItem, int[]> to = new HashMap<>();
        for (Store.HomeItem o : out) {
            int[] best = null;
            int near = Integer.MAX_VALUE;
            for (int r = 0; r + o.h <= rows; r++) {
                for (int c = 0; c + o.w <= cols; c++) {
                    int d = (c - o.col) * (c - o.col) + (r - o.row) * (r - o.row);
                    if (d >= near || !empty(used, c, r, o.w, o.h)) continue;
                    near = d;
                    best = new int[]{c, r};
                }
            }
            if (best == null) return null;
            mark(used, best[0], best[1], o.w, o.h);
            to.put(o, best);
        }
        return to;
    }

    private void mark(boolean[][] used, int col, int row, int w, int h) {
        for (int c = Math.max(0, col); c < Math.min(cols, col + w); c++) {
            for (int r = Math.max(0, row); r < Math.min(rows, row + h); r++) used[c][r] = true;
        }
    }

    private static boolean empty(boolean[][] used, int col, int row, int w, int h) {
        for (int c = col; c < col + w; c++) for (int r = row; r < row + h; r++) if (used[c][r]) return false;
        return true;
    }

    private String nameOf(Store.HomeItem o) {
        if (o.folder != null) return "le dossier « " + o.folder + " »";
        if (o.widget) {
            AppWidgetProviderInfo info = widgetManager.getAppWidgetInfo(o.widgetId);
            return info == null ? "un widget" : "le widget « " + info.loadLabel(getContext().getPackageManager()) + " »";
        }
        if (Minis.is(o.key)) return "le widget « " + Minis.name(o.key) + " »";
        if (Store.BUBBLE_ALPHA.equals(o.key)) return "la bulle Alphabet";
        if (Store.BUBBLE_PEOPLE.equals(o.key)) return "la bulle Contacts";
        if (Store.BUBBLE_MOSAIC.equals(o.key)) return "la bulle Mosaïque";
        AppRepository.AppEntry e = apps.get(o.key);
        return e == null ? "une appli" : "« " + e.label + " »";
    }

    private String namesOf(java.util.Collection<Store.HomeItem> list) {
        List<String> n = new java.util.ArrayList<>();
        for (Store.HomeItem o : list) n.add(nameOf(o));
        return android.text.TextUtils.join(", ", n);
    }

    private void swell(View v, float to) {
        if (v == null || store.speedFactor() == 0f) return;
        v.animate().scaleX(to).scaleY(to).setDuration(200)
                .setInterpolator(new android.view.animation.OvershootInterpolator(2.4f)).start();
    }

    private void stopLight() {
        light.stop();
        swell(swollen, 1f);
        swollen = null;
        invalidate();
    }

    /** L'élément se pose : une onde part de sa case et bouscule ses voisines. */
    private void land(Store.HomeItem it) {
        if (it == null || it.col < 0 || store.speedFactor() == 0f) return;
        landX = left + (it.col + it.w / 2f) * cellW;
        landY = top + (it.row + it.h / 2f) * cellH;
        landAt = android.os.SystemClock.uptimeMillis();
        if (glintMode() != 0) { // la lumière allume les icônes au passage
            flashX = landX;
            flashY = landY;
            flashStart = landAt;
        }
        float reach = 2.3f * Math.max(cellW, cellH);
        for (Map.Entry<View, Store.HomeItem> e : viewItems.entrySet()) {
            Store.HomeItem o = e.getValue();
            if (o == it || panel(o) || o.col < 0) continue;
            float dx = left + (o.col + o.w / 2f) * cellW - landX, dy = top + (o.row + o.h / 2f) * cellH - landY;
            float d = (float) Math.hypot(dx, dy);
            if (d < 1f || d > reach) continue;
            float push = 9 * dp * (1f - d / reach);
            View v = e.getKey();
            v.animate().translationX(dx / d * push).translationY(dy / d * push).setStartDelay((long) (70 * d / reach))
                    .setDuration(90).withEndAction(() -> v.animate().translationX(0f).translationY(0f).setStartDelay(0)
                            .setDuration(340).setInterpolator(new android.view.animation.OvershootInterpolator(2.2f)).start())
                    .start();
        }
        invalidate();
    }

    /**
     * Dépose l'élément. Une appli lâchée sur une autre appli crée un dossier ; sur un dossier,
     * elle y entre. Sinon : la case la plus proche, si elle est libre.
     */
    void endDrag(float fx, float fy) {
        stopLight();
        if (dragView == null) return;
        Store.HomeItem it = dragItem;
        Store.HomeItem target = null;
        if (!it.widget) {
            for (Map.Entry<View, Store.HomeItem> e : viewItems.entrySet()) {
                View v = e.getKey();
                Store.HomeItem o = e.getValue();
                if (o == it || o.widget) continue;
                if (Store.isFixed(it.key) || Store.isFixed(o.key)) continue; // bulles et widgets ne se mélangent pas
                if (it.folder != null && o.folder == null) continue; // un dossier ne va que dans un dossier
                if (fx >= v.getLeft() && fx < v.getRight() && fy >= v.getTop() && fy < v.getBottom()) target = o;
            }
        }
        if (target != null && it.folder != null) {
            resetDragView();
            if (!store.nestFolder(it.folder, target.folder)) {
                android.widget.Toast.makeText(getContext(), "Ce dossier contient déjà « " + target.folder + " »",
                        android.widget.Toast.LENGTH_SHORT).show();
            }
            items = store.homeItems();
            rebuild();
            return;
        }
        if (target != null) {
            // L'appli s'engouffre dans le dossier (ou dans l'appli visée), qui l'avale avec un rebond.
            View into = viewOf(target);
            if (into != null && store.speedFactor() != 0f && dragView.getTag(R_FLYING) == null) {
                View v = dragView;
                v.setTag(R_FLYING, Boolean.TRUE);
                float tx = into.getLeft() + into.getWidth() / 2f - (v.getLeft() + v.getWidth() / 2f);
                float ty = into.getTop() + into.getHeight() / 2f - (v.getTop() + v.getHeight() / 2f);
                Store.HomeItem dropped = it, onto = target;
                v.animate().cancel();
                v.animate().translationX(tx).translationY(ty).scaleX(0.25f).scaleY(0.25f).alpha(0f)
                        .rotation(0f).setDuration(200).setInterpolator(new android.view.animation.AccelerateInterpolator(1.4f))
                        .withEndAction(() -> {
                            v.setTag(R_FLYING, null);
                            if (dragView == v) finishDropInto(dropped, onto);
                            View gulp = viewOf(onto) != null ? viewOf(onto) : null;
                            for (Map.Entry<View, Store.HomeItem> e : viewItems.entrySet()) {
                                Store.HomeItem o = e.getValue();
                                if (onto.folder != null ? onto.folder.equals(o.folder)
                                        : (o.folder != null && o.col == onto.col && o.row == onto.row)) gulp = e.getKey();
                            }
                            if (gulp != null) {
                                gulp.setScaleX(1.18f);
                                gulp.setScaleY(1.18f);
                                gulp.animate().scaleX(1f).scaleY(1f).setDuration(320)
                                        .setInterpolator(new android.view.animation.OvershootInterpolator(2.6f)).start();
                            }
                        }).start();
                return;
            }
            finishDropInto(it, target);
            return;
        }
        float nx = dragView.getLeft() + dragView.getTranslationX();
        float ny = dragView.getTop() + dragView.getTranslationY();
        int col = Math.round((nx - left) / cellW), row = Math.round((ny - top) / cellH);
        boolean cancelled = fx == -1 && fy == -1; // geste interrompu
        col = clampCol(col, it.w);
        row = clampRow(row, it.h);
        resetDragView();
        Map<Store.HomeItem, int[]> from = new HashMap<>();
        if (!cancelled) {
            Map<Store.HomeItem, int[]> room = makeRoom(col, row, it);
            if (room != null) {
                for (Map.Entry<Store.HomeItem, int[]> e : room.entrySet()) {
                    Store.HomeItem o = e.getKey();
                    from.put(o, new int[]{o.col, o.row});
                    o.col = e.getValue()[0];
                    o.row = e.getValue()[1];
                }
                it.col = col;
                it.row = row;
                store.setHomeItems(items);
                // Ce qui gênait est peut-être invisible (dossier sans icône…) : on dit ce qui a bougé.
                if (!room.isEmpty()) say("Décalé pour faire de la place : " + namesOf(room.keySet()));
            } else {
                say("Pas de place ici, c'est pris par " + namesOf(blockers(col, row, it)));
            }
        }
        rebuild();
        if (store.speedFactor() != 0f) {
            for (Map.Entry<Store.HomeItem, int[]> e : from.entrySet()) { // les éléments poussés glissent
                View o = viewOf(e.getKey());
                if (o == null) continue;
                o.setTranslationX((e.getValue()[0] - e.getKey().col) * cellW);
                o.setTranslationY((e.getValue()[1] - e.getKey().row) * cellH);
                o.animate().translationX(0f).translationY(0f).setStartDelay(0).setDuration(320)
                        .setInterpolator(new android.view.animation.OvershootInterpolator(1.1f)).start();
            }
        }
        View v = viewOf(it);
        if (v == null || store.speedFactor() == 0f) return;
        // Elle glisse de là où on l'a lâchée jusqu'à sa case.
        v.setTranslationX(nx - (left + it.col * cellW));
        v.setTranslationY(ny - (top + it.row * cellH));
        v.animate().translationX(0f).translationY(0f).setDuration(260)
                .setInterpolator(new android.view.animation.OvershootInterpolator(1.4f)).start();
        if (from.isEmpty()) land(it); // sinon l'onde couperait le glissement des éléments poussés
    }

    private void say(String t) {
        android.widget.Toast.makeText(getContext(), t, android.widget.Toast.LENGTH_LONG).show();
    }

    private static final int R_FLYING = 0x7f0b1001; // repère : l'élément est en train de s'engouffrer

    /** Dépôt sur un dossier (il y entre) ou sur une appli (un dossier se crée avec les deux). */
    private void finishDropInto(Store.HomeItem it, Store.HomeItem target) {
        resetDragView();
        if (target.folder != null) {
            store.addToFolder(target.folder, it.key);
        } else {
            List<String> both = new java.util.ArrayList<>();
            both.add(target.key);
            both.add(it.key);
            String name = store.freeFolderName("Dossier");
            int col = target.col, row = target.row;
            items.remove(target);
            store.setHomeItems(items);
            store.createFolder(name, both, col, row);
            items = store.homeItems();
        }
        // L'appli déposée quitte l'accueil : elle est dans le dossier.
        items = store.homeItems();
        Store.HomeItem match = same(it);
        if (match != null) items.remove(match);
        store.setHomeItems(items);
        rebuild();
    }

    private void resetDragView() {
        dragView.animate().cancel();
        dragView.setRotation(0f);
        dragView.setTranslationZ(0f);
        dragView.setScaleX(1f);
        dragView.setScaleY(1f);
        dragView.setAlpha(1f);
        dragView.setTranslationX(0);
        dragView.setTranslationY(0);
        dragView = null;
        dragItem = null;
    }

    /** Centre d'un élément, en coordonnées de la grille. */
    float[] centerOf(Store.HomeItem it) {
        for (Map.Entry<View, Store.HomeItem> e : viewItems.entrySet()) {
            if (e.getValue() == it) {
                View v = e.getKey();
                float iconCy = v.getTop() + v.getHeight() / 2f - (store.labels() ? 10 * dp : 0);
                return new float[]{(v.getLeft() + v.getRight()) / 2f, iconCy};
            }
        }
        return null;
    }

    /** Redessine les icônes (pastilles de notification). */
    /**
     * Retour sur l'accueil : les icônes et widgets reviennent en vague, du haut vers le bas,
     * en glissant légèrement et avec un petit rebond.
     */
    private float launchX, launchY;
    private long launchAt = -1;

    /** Où l'on a ouvert une appli (repère de la grille), si c'était il y a moins de 15 min. */
    float[] launchPoint() {
        if (launchAt < 0 || android.os.SystemClock.uptimeMillis() - launchAt > 15 * 60_000) return null;
        return new float[]{launchX, launchY};
    }

    void animateIn() {
        float f = store.speedFactor();
        float[] from = launchPoint();
        launchAt = -1;
        if (f == 0f) {
            for (View v : viewItems.keySet()) {
                v.setTranslationX(0);
                v.setTranslationY(0);
                v.setScaleX(1);
                v.setScaleY(1);
            }
            return;
        }
        android.view.animation.Interpolator spring = new android.view.animation.OvershootInterpolator(1.6f);
        if (from != null) {
            // Retour : la vague part de l'appli qu'on quitte, les voisines sont repoussées
            // vers l'extérieur puis reviennent à leur place, les plus proches d'abord.
            for (Map.Entry<View, Store.HomeItem> e : viewItems.entrySet()) {
                View v = e.getKey();
                if (v == dragView) continue;
                float dx = v.getLeft() + v.getWidth() / 2f - from[0], dy = v.getTop() + v.getHeight() / 2f - from[1];
                float d = (float) Math.hypot(dx, dy);
                long delay = (long) (d / dp * 0.55f * f);
                v.animate().cancel();
                float push = d < 1 ? 0 : 18 * dp;
                v.setTranslationX(d < 1 ? 0 : dx / d * push);
                v.setTranslationY(d < 1 ? 0 : dy / d * push);
                v.setScaleX(d < 1 ? 1.12f : 0.86f);
                v.setScaleY(d < 1 ? 1.12f : 0.86f);
                v.animate().scaleX(1f).scaleY(1f).translationX(0f).translationY(0f).setStartDelay(delay)
                        .setDuration((long) (380 * f)).setInterpolator(spring).withLayer().start();
            }
            return;
        }
        for (Map.Entry<View, Store.HomeItem> e : viewItems.entrySet()) {
            View v = e.getKey();
            Store.HomeItem it = e.getValue();
            if (v == dragView) continue;
            long delay = (long) ((it.row * 34 + it.col * 14) * f);
            v.animate().cancel();
            v.setScaleX(0.86f);
            v.setScaleY(0.86f);
            v.setTranslationY(26 * dp);
            v.setTranslationX(0);
            v.animate().scaleX(1f).scaleY(1f).translationY(0f).setStartDelay(delay)
                    .setDuration((long) (340 * f)).setInterpolator(spring).withLayer().start();
        }
    }

    /** Les icônes de ces applis (ou des dossiers qui les contiennent) frétillent un instant. */
    void wiggle(java.util.Set<String> pkgs) {
        if (pkgs.isEmpty() || store.speedFactor() == 0f || !store.badges()) return;
        for (Map.Entry<View, Store.HomeItem> e : viewItems.entrySet()) {
            Store.HomeItem it = e.getValue();
            boolean hit = false;
            if (it.folder != null) {
                for (AppRepository.AppEntry a : folderApps(it.folder)) {
                    if (pkgs.contains(a.component.getPackageName())) hit = true;
                }
            } else if (!it.widget && it.key != null) {
                android.content.ComponentName cn = android.content.ComponentName.unflattenFromString(it.key);
                hit = cn != null && pkgs.contains(cn.getPackageName());
            }
            if (!hit) continue;
            View v = e.getKey();
            android.animation.ObjectAnimator shake = android.animation.ObjectAnimator.ofFloat(v, View.ROTATION,
                    0f, -9f, 8f, -6f, 4f, -2f, 0f);
            shake.setDuration(520);
            shake.start();
        }
    }

    /** Lancement depuis l'accueil : l'icône bondit, comme dans un dock. */
    void hop(AppRepository.AppEntry app) {
        if (store.speedFactor() == 0f || app == null) return;
        String key = Store.key(app.component);
        for (Map.Entry<View, Store.HomeItem> e : viewItems.entrySet()) {
            Store.HomeItem it = e.getValue();
            if (it.widget || it.folder != null || !key.equals(it.key)) continue;
            View v = e.getKey();
            android.animation.ObjectAnimator up = android.animation.ObjectAnimator.ofFloat(v, View.TRANSLATION_Y,
                    0f, -16 * dp, 0f, -5 * dp, 0f);
            up.setDuration(520);
            up.start();
            // Gravité : les voisines sont aspirées vers l'appli qu'on ouvre.
            launchX = v.getLeft() + v.getWidth() / 2f;
            launchY = v.getTop() + v.getHeight() / 2f;
            launchAt = android.os.SystemClock.uptimeMillis();
            float reach = 260 * dp;
            for (View o : viewItems.keySet()) {
                if (o == v) continue;
                float dx = launchX - (o.getLeft() + o.getWidth() / 2f), dy = launchY - (o.getTop() + o.getHeight() / 2f);
                float d = (float) Math.hypot(dx, dy);
                if (d < 1 || d > reach) continue;
                float pull = (1f - d / reach) * 22 * dp;
                o.animate().cancel();
                o.animate().translationX(dx / d * pull).translationY(dy / d * pull)
                        .scaleX(1f - 0.1f * (1f - d / reach)).scaleY(1f - 0.1f * (1f - d / reach))
                        .setStartDelay(0).setDuration(230)
                        .setInterpolator(new android.view.animation.AccelerateInterpolator(1.5f)).start();
            }
            return;
        }
    }

    /** Fond des icônes de dossier : sombre, avec une touche de la couleur du dossier. */
    static int tileTint(int c) {
        float t = 0.2f;
        return Color.rgb((int) (0x1B + (Color.red(c) - 0x1B) * t), (int) (0x1D + (Color.green(c) - 0x1D) * t),
                (int) (0x26 + (Color.blue(c) - 0x26) * t));
    }

    private View unfolded, lifted;

    private Store.HomeItem itemInCell(float x, float y) {
        int c = (int) Math.floor((x - left) / cellW), r = (int) Math.floor((y - top) / cellH);
        for (Store.HomeItem o : items) {
            if (o.col >= 0 && c >= o.col && c < o.col + o.w && r >= o.row && r < o.row + o.h) return o;
        }
        return null;
    }

    private View viewOf(Store.HomeItem it) {
        for (Map.Entry<View, Store.HomeItem> e : viewItems.entrySet()) if (e.getValue() == it) return e.getKey();
        return null;
    }

    /** Taille à l'écran de l'icône d'un dossier (pour le morphing vers le cercle), 0 si grand dossier. */
    float folderIconPx(Store.HomeItem it) {
        if (it == null || it.w > 1 || it.h > 1) return 0f;
        Store.Group g = Store.find(store.groups(), it.folder);
        if (g == null || g.style != 0) return 0f; // seulement l'icône en grille de 4
        return store.iconSize() * dp;
    }

    /** Le cercle sort du dossier : son icône s'efface en rétrécissant. */
    void unfold(Store.HomeItem it) {
        refold();
        View v = viewOf(it);
        if (v == null || store.speedFactor() == 0f) return;
        unfolded = v;
        v.animate().cancel();
        v.animate().scaleX(0.55f).scaleY(0.55f).alpha(0f).setDuration(170).start();
    }

    /** Le cercle s'est refermé : l'icône du dossier revient avec un petit rebond. */
    void refold() {
        if (unfolded == null) return;
        View v = unfolded;
        unfolded = null;
        if (v == dragView) return;
        v.animate().cancel();
        v.animate().scaleX(1f).scaleY(1f).alpha(store.iconAlpha() / 100f).setStartDelay(60).setDuration(320)
                .setInterpolator(new android.view.animation.OvershootInterpolator(2f)).start();
    }

    /** Appui long : l'icône se soulève (plus grande, ombre portée) pendant que le menu s'ouvre. */
    void lift(Store.HomeItem it) {
        View v = viewOf(it);
        if (v == null || it.widget || store.speedFactor() == 0f) return;
        lifted = v;
        v.animate().cancel();
        v.setTranslationZ(0f);
        float up = Minis.is(it.key) ? 1.04f : 1.14f;
        v.animate().scaleX(up).scaleY(up).translationZ(14 * dp).setDuration(180)
                .setInterpolator(new android.view.animation.OvershootInterpolator(1.8f)).start();
    }

    /** Doigt levé (menu ouvert) : l'icône se repose. */
    void settle() {
        if (lifted == null) return;
        View v = lifted;
        lifted = null;
        if (v == dragView) return;
        v.animate().scaleX(1f).scaleY(1f).translationZ(0f).setDuration(260)
                .setInterpolator(new android.view.animation.OvershootInterpolator(1.4f)).start();
    }

    private View pressedView;

    /** Retour tactile : l'icône touchée se resserre légèrement, puis reprend sa taille. */
    void press(Store.HomeItem it) {
        release();
        if (it == null || it.widget || store.speedFactor() == 0f) return;
        for (Map.Entry<View, Store.HomeItem> e : viewItems.entrySet()) {
            if (e.getValue() == it) {
                pressedView = e.getKey();
                if (snowCaps.containsKey(pressedView)) dropSnow(pressedView); // la neige tombe sous le doigt
                // Gelée : l'icône s'écrase sous le doigt (plus large que haute).
                boolean mini = Minis.is(it.key); // grande surface : elle s'enfonce à peine
                pressedView.animate().scaleX(mini ? 0.98f : 0.95f).scaleY(mini ? 0.97f : 0.84f).setDuration(90).start();
                return;
            }
        }
    }

    void release() {
        if (pressedView == null) return;
        View v = pressedView;
        pressedView = null;
        if (v == dragView) return; // le déplacement gère sa propre taille
        boolean mini = v instanceof MiniView;
        // Rebond de gelée : elle s'étire en hauteur, puis se pose.
        android.animation.PropertyValuesHolder sx = android.animation.PropertyValuesHolder.ofFloat(View.SCALE_X,
                v.getScaleX(), mini ? 1.01f : 0.9f, mini ? 0.996f : 1.05f, mini ? 1f : 0.98f, 1f);
        android.animation.PropertyValuesHolder sy = android.animation.PropertyValuesHolder.ofFloat(View.SCALE_Y,
                v.getScaleY(), mini ? 1.015f : 1.12f, mini ? 0.996f : 0.95f, mini ? 1f : 1.02f, 1f);
        android.animation.ObjectAnimator jelly = android.animation.ObjectAnimator.ofPropertyValuesHolder(v, sx, sy);
        jelly.setDuration(420);
        jelly.start();
    }

    void invalidateIcons() {
        for (int i = 0; i < getChildCount(); i++) {
            View c = getChildAt(i);
            if (!stays(c)) c.invalidate();
        }
    }

    boolean isDragging() {
        return dragView != null || externalDrag;
    }

    private boolean externalDrag;

    // ------------------------------------------------------------ redimensionner en étirant

    private Store.HomeItem resizeItem;
    private int resizeW, resizeH;
    private boolean resizeOk = true;

    /** Affiche le cadre et ses poignées autour de l'élément. */
    void startResize(Store.HomeItem it) {
        items = store.homeItems();
        resizeItem = same(it);
        if (resizeItem == null) return;
        resizeW = resizeItem.w;
        resizeH = resizeItem.h;
        resizeOk = true;
        invalidate();
    }

    boolean isResizing() {
        return resizeItem != null;
    }

    void endResize() {
        if (resizeItem == null) return;
        resizeItem = null;
        rebuild();
        invalidate();
    }

    private float[] frame() {
        float l = left + resizeItem.col * cellW, t = top + resizeItem.row * cellH;
        return new float[]{l, t, l + resizeW * cellW, t + resizeH * cellH};
    }

    /** Poignée sous (x, y) : 0 bord droit, 1 bord bas, 2 coin ; -1 aucune. */
    int handleAt(float x, float y) {
        if (resizeItem == null) return -1;
        float[] f = frame();
        float[][] hs = {{f[2], (f[1] + f[3]) / 2}, {(f[0] + f[2]) / 2, f[3]}, {f[2], f[3]}};
        int best = -1;
        double bestD = 34 * dp;
        for (int i = 0; i < 3; i++) {
            double d = Math.hypot(x - hs[i][0], y - hs[i][1]);
            if (d < bestD) {
                bestD = d;
                best = i;
            }
        }
        return best;
    }

    void dragHandle(int h, float x, float y) {
        if (resizeItem == null) return;
        float l = left + resizeItem.col * cellW, t = top + resizeItem.row * cellH;
        if (h == 0 || h == 2) {
            resizeW = Math.max(1, Math.min(cols - resizeItem.col, Math.round((x - l) / cellW)));
        }
        if (h == 1 || h == 2) {
            resizeH = Math.max(1, Math.min(rows - resizeItem.row, Math.round((y - t) / cellH)));
        }
        resizeOk = fits(resizeItem.col, resizeItem.row, resizeW, resizeH, resizeItem);
        invalidate();
    }

    /** Applique la taille visée si elle tient ; le cadre reste affiché pour d'autres réglages. */
    void applyResize() {
        if (resizeItem == null) return;
        if (resizeOk && (resizeW != resizeItem.w || resizeH != resizeItem.h)) {
            resizeItem.w = resizeW;
            resizeItem.h = resizeH;
            store.setHomeItems(items);
            Store.HomeItem keep = resizeItem;
            resizeItem = null;
            rebuild();
            items = store.homeItems();
            resizeItem = same(keep);
        } else {
            resizeW = resizeItem.w;
            resizeH = resizeItem.h;
            resizeOk = true;
        }
        invalidate();
    }

    private void drawResize(Canvas canvas) {
        float[] f = frame();
        int accent = store.accent();
        int color = resizeOk ? accent : 0xFFFF6B6B;
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        android.graphics.RectF r = new android.graphics.RectF(f[0] + 3 * dp, f[1] + 3 * dp, f[2] - 3 * dp, f[3] - 3 * dp);
        p.setColor((color & 0x00FFFFFF) | 0x22000000);
        canvas.drawRoundRect(r, 18 * dp, 18 * dp, p);
        p.setStyle(Paint.Style.STROKE);
        // Halo doux autour du cadre, puis le trait net.
        p.setStrokeWidth(8 * dp);
        p.setColor((color & 0x00FFFFFF) | 0x33000000);
        canvas.drawRoundRect(r, 18 * dp, 18 * dp, p);
        p.setStrokeWidth(2.2f * dp);
        p.setColor(color);
        canvas.drawRoundRect(r, 18 * dp, 18 * dp, p);
        float[][] hs = {{f[2] - 3 * dp, (f[1] + f[3]) / 2}, {(f[0] + f[2]) / 2, f[3] - 3 * dp}, {f[2] - 3 * dp, f[3] - 3 * dp}};
        for (float[] h : hs) {
            // Poignée : halo, disque blanc, point de la couleur du cadre.
            p.setStyle(Paint.Style.FILL);
            p.setColor((color & 0x00FFFFFF) | 0x40000000);
            canvas.drawCircle(h[0], h[1], 15 * dp, p);
            p.setColor(Color.WHITE);
            canvas.drawCircle(h[0], h[1], 10 * dp, p);
            p.setColor(color);
            canvas.drawCircle(h[0], h[1], 4 * dp, p);
        }
        String s = resizeW + " × " + resizeH;
        Paint tp = new Paint(Paint.ANTI_ALIAS_FLAG);
        tp.setTextAlign(Paint.Align.CENTER);
        tp.setTextSize(16 * dp);
        tp.setFakeBoldText(true);
        float cx = (f[0] + f[2]) / 2, cy = (f[1] + f[3]) / 2;
        p.setStyle(Paint.Style.FILL);
        p.setColor(0xE01B1D26);
        canvas.drawRoundRect(cx - 34 * dp, cy - 16 * dp, cx + 34 * dp, cy + 16 * dp, 16 * dp, 16 * dp, p);
        tp.setColor(color);
        canvas.drawText(s, cx, cy + 6 * dp, tp);
    }

    /** Une appli sortie d'un dossier est en cours de glisser : on montre la grille. */
    void setExternalDrag(boolean on) {
        externalDrag = on;
        if (!on) stopLight();
        invalidateIcons();
        invalidate();
    }

    /**
     * Dépose une appli venue d'un dossier au point (x, y) de la grille :
     * sur un dossier → elle y passe ; sur une appli → nouveau dossier avec les deux ;
     * sur une case vide → posée sur l'accueil. Elle quitte son dossier d'origine.
     * Renvoie un message à afficher, ou null si tout s'est bien passé.
     */
    /** Un sous-dossier sorti de son dossier : sur une case vide de l'accueil, ou dans un autre dossier. */
    String dropFolder(String name, String fromFolder, float x, float y) {
        items = store.homeItems();
        computeGrid();
        Store.HomeItem target = null;
        for (Map.Entry<View, Store.HomeItem> e : viewItems.entrySet()) {
            View v = e.getKey();
            if (x >= v.getLeft() && x < v.getRight() && y >= v.getTop() && y < v.getBottom()) target = e.getValue();
        }
        if (target != null) {
            Store.HomeItem t = same(target);
            if (t == null || t.folder == null) return "Dépose-le dans une case vide ou sur un dossier";
            if (t.folder.equals(fromFolder) || t.folder.equals(name)) return null;
            if (store.folderContains(name, t.folder)) return "« " + name + " » contient déjà ce dossier";
            store.addToFolder(t.folder, Store.subKey(name));
        } else {
            int col = (int) Math.floor((x - left) / cellW), row = (int) Math.floor((y - top) / cellH);
            Store.HomeItem existing = null;
            for (Store.HomeItem o : items) if (name.equals(o.folder)) existing = o;
            if (!fits(col, row, existing == null ? 1 : existing.w, existing == null ? 1 : existing.h, existing)) {
                return "Pas de place à cet endroit";
            }
            if (existing == null) {
                existing = new Store.HomeItem();
                existing.folder = name;
                items.add(existing);
            }
            existing.col = col;
            existing.row = row;
            store.setHomeItems(items);
        }
        List<Store.Group> gs = store.groups();
        Store.Group from = Store.find(gs, fromFolder);
        if (from != null && from.apps.remove(Store.subKey(name))) store.setGroups(gs);
        float lx = x, ly = y;
        post(() -> land(itemInCell(lx, ly)));
        items = store.homeItems();
        rebuild();
        return null;
    }

    String dropApp(String key, String fromFolder, float x, float y) {
        items = store.homeItems();
        computeGrid();
        Store.HomeItem target = null;
        for (Map.Entry<View, Store.HomeItem> e : viewItems.entrySet()) {
            View v = e.getKey();
            if (x >= v.getLeft() && x < v.getRight() && y >= v.getTop() && y < v.getBottom()) target = e.getValue();
        }
        if (target != null) {
            Store.HomeItem t = same(target);
            if (t == null || panel(t)) return "Impossible de déposer sur un widget";
            if (Store.isBubble(t.key)) return "Dépose-la à côté de la bulle";
            if (t.folder != null) {
                if (t.folder.equals(fromFolder)) return null; // même dossier : rien à faire
                store.addToFolder(t.folder, key);
            } else {
                if (key.equals(t.key)) return null;
                int col = t.col, row = t.row;
                items.remove(t);
                store.setHomeItems(items);
                List<String> both = new java.util.ArrayList<>();
                both.add(t.key);
                both.add(key);
                store.createFolder(store.freeFolderName("Dossier"), both, col, row);
            }
        } else {
            int col = (int) Math.floor((x - left) / cellW), row = (int) Math.floor((y - top) / cellH);
            // Si l'appli est déjà sur l'accueil, elle déménage dans la case visée.
            Store.HomeItem existing = null;
            for (Store.HomeItem o : items) if (!o.widget && o.folder == null && key.equals(o.key)) existing = o;
            if (!fits(col, row, 1, 1, existing)) return "Pas de place à cet endroit";
            if (existing == null) {
                existing = new Store.HomeItem();
                existing.key = key;
                items.add(existing);
            }
            existing.col = col;
            existing.row = row;
            existing.w = 1;
            existing.h = 1;
            store.setHomeItems(items);
        }
        // Elle quitte son dossier d'origine.
        List<Store.Group> gs = store.groups();
        Store.Group from = Store.find(gs, fromFolder);
        if (from != null && from.apps.remove(key)) store.setGroups(gs);
        float lx = x, ly = y;
        post(() -> land(itemInCell(lx, ly))); // après le rafraîchissement de l'accueil
        items = store.homeItems();
        rebuild();
        return null;
    }

    // ------------------------------------------------------------ reflets

    /** Reflets : 0 aucun, 1 brillant, 2 holographique. */
    private int glintMode = -1;
    private float glintX, glintY, glintShown;
    private long sweepStart = -1;
    private final Paint glintPaint = new Paint();
    private static final long SWEEP = 1100, FLASH = 650;
    private long flashStart = -1;
    private float flashX, flashY;

    /** Toucher le vide : les icônes autour du doigt s'éclairent un instant (coordonnées parent). */
    void flashAt(float x, float y) {
        if (glintMode() == 0 || Store.get(getContext()).speedFactor() == 0f) return;
        flashX = x - getLeft() - getTranslationX();
        flashY = y - getTop() - getTranslationY();
        flashStart = android.os.SystemClock.uptimeMillis();
        invalidate();
    }

    int glintMode() {
        if (glintMode < 0) glintMode = Store.get(getContext()).num("glint", 1);
        return glintMode;
    }

    void reloadGlint() {
        glintMode = -1;
        invalidate();
    }

    /** Inclinaison du téléphone (−1..1, relative à la tenue) : le reflet glisse sur les icônes. */
    void setGlint(float x, float y) {
        if (glintMode() == 0) return;
        float shown = Math.min(1f, (float) Math.hypot(x, y) * 2.2f);
        if (Math.abs(x - glintX) < 0.004f && Math.abs(y - glintY) < 0.004f
                && Math.abs(shown - glintShown) < 0.01f) return;
        glintX = x;
        glintY = y;
        glintShown = shown;
        invalidate();
    }

    private float tilt3dX, tilt3dY;

    // ------------------------------------------------------------ neige sur les icônes

    private final Map<View, Float> snowCaps = new HashMap<>();
    private final java.util.List<float[]> snowChunks = new java.util.ArrayList<>(); // x, y, vx, vy, r
    private final Paint snowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private long chunksAt;

    /** Haut de l'icône d'une case 1×1 (repère de la grille), ou NaN si pas d'icône à cet endroit. */
    private float iconTop(View v, Store.HomeItem it) {
        if (panel(it) || it.w > 1 || it.h > 1) return Float.NaN;
        float half = store.iconSize() * dp / 2f;
        float block = 2 * half + (store.labels() ? 22 * dp + labelExtra(store, getResources().getDisplayMetrics().scaledDensity) : 0);
        return v.getTop() + Math.max(4 * dp, (v.getHeight() - block) / 2f);
    }

    /**
     * Un flocon passe de y0 à y1 en x (repère du parent) : s'il touche le haut d'une icône, il s'y
     * pose et la couche de neige grossit un peu. Renvoie true si le flocon s'est posé.
     */
    boolean landSnow(float x, float y0, float y1) {
        if (dragView != null || editing) return false;
        float ox = getLeft() + getTranslationX(), oy = getTop() + getTranslationY();
        x -= ox;
        y0 -= oy;
        y1 -= oy;
        float half = store.iconSize() * dp / 2f;
        for (Map.Entry<View, Store.HomeItem> e : viewItems.entrySet()) {
            View v = e.getKey();
            float cx = v.getLeft() + v.getWidth() / 2f;
            if (Math.abs(x - cx) > half * 0.9f) continue;
            float top = iconTop(v, e.getValue());
            if (Float.isNaN(top)) continue;
            Float cap = snowCaps.get(v);
            float c = cap == null ? 0f : cap;
            float surface = top - c;
            if (y0 <= surface && y1 >= surface) {
                snowCaps.put(v, Math.min(7 * dp, c + 0.05f * dp));
                invalidate();
                return true;
            }
        }
        return false;
    }

    /** Fait tomber la neige d'une icône (null : de toutes), en petits morceaux. */
    void dropSnow(View only) {
        java.util.Random r = new java.util.Random();
        float half = store.iconSize() * dp / 2f;
        for (Map.Entry<View, Float> e : new java.util.ArrayList<>(snowCaps.entrySet())) {
            View v = e.getKey();
            if (only != null && v != only) continue;
            Store.HomeItem it = viewItems.get(v);
            float c = e.getValue();
            snowCaps.remove(v);
            if (it == null || c < dp) continue;
            float top = iconTop(v, it), cx = v.getLeft() + v.getWidth() / 2f;
            int n = (int) (4 + c / dp * 2);
            for (int i = 0; i < n; i++) {
                snowChunks.add(new float[]{cx + (r.nextFloat() * 2 - 1) * half * 0.8f, top - r.nextFloat() * c,
                        (r.nextFloat() * 2 - 1) * 60 * dp, -r.nextFloat() * 120 * dp, (1.2f + r.nextFloat() * 2.2f) * dp});
            }
        }
        chunksAt = android.os.SystemClock.uptimeMillis();
        invalidate();
    }

    void meltSnow() {
        if (snowCaps.isEmpty()) return;
        snowCaps.clear();
        invalidate();
    }

    private void drawSnow(Canvas c) {
        if (snowCaps.isEmpty() && snowChunks.isEmpty()) return;
        float half = store.iconSize() * dp / 2f;
        snowPaint.setColor(0xFFF7FBFF);
        snowPaint.setShadowLayer(2 * dp, 0, dp, 0x40306090);
        if (dragView == null && !editing) {
            for (Map.Entry<View, Float> e : snowCaps.entrySet()) {
                View v = e.getKey();
                Store.HomeItem it = viewItems.get(v);
                float cap = e.getValue();
                if (it == null || cap < 0.6f * dp || v.getAlpha() < 0.5f) continue;
                float top = iconTop(v, it) + v.getTranslationY(), cx = v.getLeft() + v.getWidth() / 2f + v.getTranslationX();
                float w = half * 0.92f;
                // Une couche bombée qui déborde un peu, avec deux petites bosses.
                c.drawRoundRect(cx - w, top - cap, cx + w, top + Math.min(cap, 3 * dp), cap, cap, snowPaint);
                c.drawCircle(cx - w * 0.35f, top - cap * 0.75f, cap * 0.7f, snowPaint);
                c.drawCircle(cx + w * 0.3f, top - cap * 0.6f, cap * 0.55f, snowPaint);
            }
        }
        if (!snowChunks.isEmpty()) {
            long now = android.os.SystemClock.uptimeMillis();
            float dt = Math.min(0.05f, (now - chunksAt) / 1000f);
            chunksAt = now;
            for (int i = snowChunks.size() - 1; i >= 0; i--) {
                float[] p = snowChunks.get(i);
                p[3] += 900 * dp * dt;
                p[0] += p[2] * dt;
                p[1] += p[3] * dt;
                if (p[1] > getHeight() + 10 * dp) {
                    snowChunks.remove(i);
                    continue;
                }
                c.drawCircle(p[0], p[1], p[4], snowPaint);
            }
            postInvalidateOnAnimation();
        }
        snowPaint.clearShadowLayer();
    }

    /**
     * Relief 3D : chaque icône pivote un peu sur elle-même avec l'inclinaison, comme une tuile
     * posée sur l'écran (les widgets, plus grands, pivotent moins). Revient à plat au repos.
     */
    void tilt3d(float x, float y) {
        if (!Store.get(getContext()).flag("icons3d", true)) x = y = 0;
        if (Math.abs(x - tilt3dX) < 0.003f && Math.abs(y - tilt3dY) < 0.003f) return;
        tilt3dX = x;
        tilt3dY = y;
        if (dragView != null || editing || resizeItem != null) return;
        float cam = 12000 * getResources().getDisplayMetrics().density;
        for (int i = 0; i < getChildCount(); i++) {
            View v = getChildAt(i);
            Store.HomeItem it = viewItems.get(v);
            if (it == null) continue;
            float k = 14f / Math.max(1, Math.max(it.w, it.h));
            v.setCameraDistance(cam);
            v.setRotationY(x * k);
            v.setRotationX(-y * k);
        }
    }

    /** Secouer le téléphone : les icônes sautent et rebondissent en gelée, en cascade. */
    void shake() {
        if (dragView != null || editing || Store.get(getContext()).speedFactor() == 0f) return;
        float dp = getResources().getDisplayMetrics().density;
        java.util.Random r = new java.util.Random();
        for (int i = 0; i < getChildCount(); i++) {
            View v = getChildAt(i);
            if (viewItems.get(v) == null) continue;
            v.animate().cancel();
            v.setRotation((r.nextFloat() - 0.5f) * 26f);
            v.setTranslationY(-(6 + r.nextFloat() * 16) * dp);
            v.setTranslationX((r.nextFloat() - 0.5f) * 14 * dp);
            float s = 1.06f + r.nextFloat() * 0.1f;
            v.setScaleX(s);
            v.setScaleY(2.1f - s); // écrasée d'un côté, étirée de l'autre : effet gelée
            v.animate().rotation(0).translationX(0).translationY(0).scaleX(1f).scaleY(1f)
                    .setStartDelay((long) (r.nextFloat() * 120)).setDuration(700)
                    .setInterpolator(new android.view.animation.OvershootInterpolator(3.5f)).start();
        }
        dropSnow(null); // la neige posée sur les icônes dégringole
        sweep();
    }

    /** Un éclat de lumière balaie l'accueil en diagonale (retour sur l'accueil). */
    void sweep() {
        if (glintMode() == 0 || Store.get(getContext()).speedFactor() == 0f) return;
        sweepStart = android.os.SystemClock.uptimeMillis();
        invalidate();
    }

    private void drawGlint(Canvas c, float pos, float strength) {
        glint(c, glintPaint, getWidth(), getHeight(), glintMode(), pos, strength);
    }

    /** Bande de reflet (brillante ou holographique) posée sur ce qui est déjà dessiné du calque. */
    static void glint(Canvas c, Paint glintPaint, int w, int h, int mode, float pos, float strength) {
        glint(c, glintPaint, w, h, mode, pos, strength, true);
    }

    /** atop : ne se pose que sur ce qui est déjà dessiné (dans un calque) ; sinon, en clair. */
    static void glint(Canvas c, Paint glintPaint, int w, int h, int mode, float pos, float strength, boolean atop) {
        float diag = (float) Math.hypot(w, h);
        // Axe du reflet : diagonale haut-gauche → bas-droite ; la bande est perpendiculaire.
        float ux = w / diag, uy = h / diag;
        float cx = pos * w, cy = pos * h, band = diag * 0.22f;
        int[] colors;
        float[] stops;
        int a = (int) (255 * strength);
        if (mode == 2) {
            colors = new int[]{0, Color.argb(a * 60 / 255, 80, 220, 255), Color.argb(a * 75 / 255, 255, 90, 220),
                    Color.argb(a * 110 / 255, 255, 255, 255), Color.argb(a * 70 / 255, 255, 230, 90),
                    Color.argb(a * 55 / 255, 120, 255, 170), 0};
            stops = new float[]{0f, 0.2f, 0.38f, 0.5f, 0.62f, 0.8f, 1f};
        } else {
            colors = new int[]{0, Color.argb(a * 40 / 255, 255, 255, 255), Color.argb(a * 120 / 255, 255, 255, 255),
                    Color.argb(a * 40 / 255, 255, 255, 255), 0};
            stops = new float[]{0f, 0.3f, 0.5f, 0.7f, 1f};
        }
        glintPaint.setShader(new android.graphics.LinearGradient(cx - ux * band, cy - uy * band,
                cx + ux * band, cy + uy * band, colors, stops, android.graphics.Shader.TileMode.CLAMP));
        glintPaint.setXfermode(atop ? new android.graphics.PorterDuffXfermode(android.graphics.PorterDuff.Mode.SRC_ATOP) : null);
        c.drawRect(0, 0, w, h, glintPaint);
    }

    @Override
    protected void dispatchDraw(Canvas canvas) {
        float sweepPos = -1f;
        if (sweepStart >= 0) {
            long t = android.os.SystemClock.uptimeMillis() - sweepStart;
            if (t > SWEEP) sweepStart = -1;
            else {
                float k = t / (float) SWEEP;
                sweepPos = -0.35f + 1.7f * (1f - (1f - k) * (1f - k));
            }
        }
        // Déplacement : la grille s'éclaire autour du doigt, sous les icônes.
        if (dragView != null || externalDrag || resizeItem != null) {
            light.under(canvas, dp, left, top, cellW, cellH, cols, rows, store.accent());
        }
        boolean calm = dragView == null && !editing && resizeItem == null && !externalDrag && glintMode() != 0;
        float flash = -1f;
        if (flashStart >= 0) {
            long t = android.os.SystemClock.uptimeMillis() - flashStart;
            if (t > FLASH) flashStart = -1;
            else flash = t / (float) FLASH;
        }
        if (calm && (sweepPos > -1f || glintShown > 0.02f || flash >= 0f)) {
            // Le reflet ne se pose que sur ce qui est dessiné (icônes, noms, widgets).
            int sc = canvas.saveLayer(0, 0, getWidth(), getHeight(), null);
            super.dispatchDraw(canvas);
            if (glintShown > 0.02f) {
                drawGlint(canvas, 0.5f + glintX * 0.75f + glintY * 0.55f, glintShown);
            }
            if (sweepPos > -1f) {
                drawGlint(canvas, sweepPos, 0.9f);
                postInvalidateOnAnimation();
            }
            if (flash >= 0f) {
                // Un anneau de lumière part du doigt et allume les icônes qu'il traverse.
                float dp = getResources().getDisplayMetrics().density;
                float rad = 40 * dp + flash * 260 * dp;
                int a = (int) (150 * (1f - flash) * (1f - flash));
                int tint = glintMode() == 2 ? Color.rgb(200, 170, 255) : Color.WHITE;
                glintPaint.setShader(new android.graphics.RadialGradient(flashX, flashY, rad,
                        new int[]{(tint & 0xFFFFFF) | (a / 3 << 24), (tint & 0xFFFFFF) | (a << 24), 0},
                        new float[]{0f, 0.82f, 1f}, android.graphics.Shader.TileMode.CLAMP));
                glintPaint.setXfermode(new android.graphics.PorterDuffXfermode(android.graphics.PorterDuff.Mode.SRC_ATOP));
                canvas.drawCircle(flashX, flashY, rad, glintPaint);
                postInvalidateOnAnimation();
            }
            canvas.restoreToCount(sc);
        } else {
            super.dispatchDraw(canvas);
        }
        drawSnow(canvas);
        drawBadges(canvas);
        if (resizeItem != null) drawResize(canvas);
        boolean anim = store.speedFactor() != 0f;
        if (landAt > 0) {
            float t = (android.os.SystemClock.uptimeMillis() - landAt) / 480f;
            if (t >= 1f) landAt = 0;
            else {
                Fx.wave(canvas, dp, landX, landY, 24 * dp + 130 * dp * Fx.easeOut(t), t, store.accent(), landAt);
                postInvalidateOnAnimation();
            }
        }
        if (dragView != null || externalDrag) {
            light.over(canvas, dp, store.accent(), anim);
            if (anim) postInvalidateOnAnimation();
        }
    }

    /** Place en plus sous l'icône quand le nom est plus grand que la normale ou sur deux lignes. */
    static float labelExtra(Store s, float scaledDensity) {
        return Math.max(0, s.labelSize() - 12) * scaledDensity * 1.2f
                + (s.labelTwoLines() ? s.labelSize() * scaledDensity * 1.15f : 0);
    }

    /** Le nom sous une icône : une ligne coupée par « … », ou deux lignes coupées à un espace. */
    static void drawLabel(Canvas canvas, TextPaint paint, String text, float cx, float y, float maxW, boolean two) {
        if (!two || paint.measureText(text) <= maxW) {
            CharSequence s = TextUtils.ellipsize(text, paint, maxW, TextUtils.TruncateAt.END);
            canvas.drawText(s, 0, s.length(), cx, y, paint);
            return;
        }
        int fit = paint.breakText(text, true, maxW, null);
        int cut = text.lastIndexOf(' ', fit);
        if (cut <= 0) cut = fit;
        String first = text.substring(0, cut).trim();
        CharSequence rest = TextUtils.ellipsize(text.substring(cut).trim(), paint, maxW, TextUtils.TruncateAt.END);
        canvas.drawText(first, cx, y, paint);
        canvas.drawText(rest, 0, rest.length(), cx, y + paint.getTextSize() * 1.15f, paint);
    }

    /**
     * Icône de dossier, selon sa personnalisation : grille des 4 premières applis, première
     * appli avec le nombre, ou initiale ; carré arrondi ou rond ; bordure de sa couleur.
     */
    private static final class FolderIconView extends View {
        private final Store.Group g;
        private final List<AppRepository.AppEntry> apps;
        private final int iconDp;
        private final boolean showLabel, border;
        private final int tileAlpha;
        private final float dp;
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final TextPaint label = new TextPaint(Paint.ANTI_ALIAS_FLAG);
        private final TextPaint big = new TextPaint(Paint.ANTI_ALIAS_FLAG);
        private final android.graphics.RectF r = new android.graphics.RectF();
        private final Rect tb = new Rect();
        private float labelExtra;
        private boolean twoLines;

        private final boolean large;
        /** Mini-icônes dessinées : {gauche, haut, droite, bas, index} (index -2 = « +n »). */
        private final List<float[]> spots = new java.util.ArrayList<>();

        FolderIconView(Context c, Store.Group g, List<AppRepository.AppEntry> apps, Store store, boolean large) {
            super(c);
            this.g = g;
            this.apps = apps;
            this.large = large;
            iconDp = store.iconSize();
            showLabel = store.labels();
            border = store.folderBorder();
            tileAlpha = (int) (255 * store.folderTile() / 100f);
            dp = getResources().getDisplayMetrics().density;
            label.setColor(darkText ? 0xFF15171C : Color.WHITE);
            label.setTextAlign(Paint.Align.CENTER);
            Store st = Store.get(c);
            label.setTextSize(st.labelSize() * getResources().getDisplayMetrics().scaledDensity);
            label.setTypeface(Store.labelTypeface(st.labelFont()));
            labelExtra = labelExtra(st, getResources().getDisplayMetrics().scaledDensity);
            twoLines = st.labelTwoLines();
            label.setShadowLayer(3 * dp, 0, dp, darkText ? 0x88FFFFFF : 0xCC000000);
            big.setTextAlign(Paint.Align.CENTER);
            big.setFakeBoldText(true);
        }

        @Override
        protected void onDraw(Canvas canvas) {
            float half = iconDp * dp / 2f;
            float block = 2 * half + (showLabel ? 22 * dp + labelExtra : 0);
            float cx = getWidth() / 2f, iy = Math.max(4 * dp, (getHeight() - block) / 2f) + half;
            float corner = g.shape == 1 ? half : half * 0.45f;
            r.set(cx - half, iy - half, cx + half, iy + half);
            spots.clear();

            if (g.style != 3 && (large || g.direct)) {
                drawPanel(canvas);
                return;
            }
            if (g.style == 3) {
                // Invisible : rien n'est dessiné, la case reste un dossier. Contour discret
                // seulement pendant un déplacement, pour le retrouver.
                if (getParent() instanceof HomeGrid && ((HomeGrid) getParent()).isDragging()) {
                    paint.setStyle(Paint.Style.STROKE);
                    paint.setStrokeWidth(1.5f * dp);
                    paint.setColor(0x80FFFFFF);
                    paint.setPathEffect(new android.graphics.DashPathEffect(new float[]{6 * dp, 5 * dp}, 0));
                    canvas.drawRoundRect(r, corner, corner, paint);
                    paint.setPathEffect(null);
                    paint.setStyle(Paint.Style.FILL);
                }
                return;
            }
            if (g.style == 2) {
                // Initiale sur une pastille de la couleur du dossier.
                paint.setStyle(Paint.Style.FILL);
                paint.setColor(g.color);
                canvas.drawRoundRect(r, corner, corner, paint);
                big.setColor(0xFF111320);
                big.setTextSize(half * 0.95f);
                String s = g.name.isEmpty() ? "?" : g.name.substring(0, 1).toUpperCase();
                big.getTextBounds(s, 0, s.length(), tb);
                canvas.drawText(s, cx, iy + tb.height() / 2f - tb.bottom, big);
            } else {
                paint.setStyle(Paint.Style.FILL);
                paint.setColor(tileTint(g.color)); // fond teinté de la couleur du dossier
                paint.setAlpha(tileAlpha);
                canvas.drawRoundRect(r, corner, corner, paint);
                if (border) {
                    paint.setColor(g.color);
                    paint.setStyle(Paint.Style.STROKE);
                    paint.setStrokeWidth(2 * dp);
                    canvas.drawRoundRect(r, corner, corner, paint);
                    paint.setStyle(Paint.Style.FILL);
                } else if (tileAlpha > 0) {
                    // Liseré clair, comme l'anneau du dossier ouvert.
                    paint.setColor(0x30FFFFFF);
                    paint.setStyle(Paint.Style.STROKE);
                    paint.setStrokeWidth(Math.max(1f, 0.8f * dp));
                    canvas.drawRoundRect(r, corner, corner, paint);
                    paint.setStyle(Paint.Style.FILL);
                }
                if (g.style == 1) {
                    // Première appli en grand, nombre d'applis en pastille.
                    if (!apps.isEmpty() && apps.get(0).icon != null) {
                        float m = half * 0.72f;
                        Drawable d = apps.get(0).icon;
                        d.setBounds((int) (cx - m), (int) (iy - m), (int) (cx + m), (int) (iy + m));
                        d.draw(canvas);
                    }
                    float br = half * 0.36f;
                    float bx = cx + half - br * 0.6f, by = iy - half + br * 0.6f;
                    paint.setColor(g.color);
                    canvas.drawCircle(bx, by, br, paint);
                    big.setColor(0xFF111320);
                    big.setTextSize(br * 1.1f);
                    String n = String.valueOf(apps.size());
                    big.getTextBounds(n, 0, n.length(), tb);
                    canvas.drawText(n, bx, by + tb.height() / 2f - tb.bottom, big);
                } else {
                    float mini = half * 0.42f, gap = half * 0.08f;
                    for (int i = 0; i < Math.min(4, apps.size()); i++) {
                        Drawable d = apps.get(i).icon;
                        if (d == null) continue;
                        float mx = cx + (i % 2 == 0 ? -1 : 1) * (mini + gap / 2);
                        float my = iy + (i < 2 ? -1 : 1) * (mini + gap / 2);
                        d.setBounds((int) (mx - mini), (int) (my - mini), (int) (mx + mini), (int) (my + mini));
                        d.draw(canvas);
                    }
                }
            }
            Badges.draw(getContext(), canvas, cx, iy, half, Badges.count(getContext(), apps));
            if (!showLabel || !g.showName) return;
            drawLabel(canvas, label, g.name, cx, iy + half + 6 * dp + label.getTextSize(), getWidth() - 8 * dp, twoLines);
        }

        /**
         * Grand dossier ou icônes directes : un panneau arrondi avec la grille de ses applis
         * (« +n » si elles ne tiennent pas toutes), et le nom dessous.
         */
        private void drawPanel(Canvas canvas) {
            float pad = 6 * dp, labelH = showLabel ? 22 * dp : 0;
            android.graphics.RectF box = new android.graphics.RectF(pad, pad, getWidth() - pad, getHeight() - pad - labelH);
            float corner = g.shape == 1 ? Math.min(box.width(), box.height()) / 2f : 18 * dp;
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(tileTint(g.color)); // fond teinté de la couleur du dossier
            paint.setAlpha(tileAlpha);
            canvas.drawRoundRect(box, corner, corner, paint);
            if (border) {
                paint.setColor(g.color);
                paint.setStyle(Paint.Style.STROKE);
                paint.setStrokeWidth(2 * dp);
                canvas.drawRoundRect(box, corner, corner, paint);
                paint.setStyle(Paint.Style.FILL);
            } else if (tileAlpha > 0) {
                paint.setColor(0x30FFFFFF);
                paint.setStyle(Paint.Style.STROKE);
                paint.setStrokeWidth(Math.max(1f, 0.8f * dp));
                canvas.drawRoundRect(box, corner, corner, paint);
                paint.setStyle(Paint.Style.FILL);
            }
            float inner = 8 * dp, gap = 6 * dp;
            float bw = box.width() - 2 * inner, bh = box.height() - 2 * inner;
            float[] factors = {0.55f, 0.75f, 1f, 1.3f, 1.6f};
            float factor = factors[Math.max(0, Math.min(4, g.iconSize))];
            float t = Math.max(14 * dp, Math.min(Math.min(bw, bh), 40 * dp * factor));
            int cols = Math.max(1, (int) ((bw + gap) / (t + gap)));
            int rows = Math.max(1, (int) ((bh + gap) / (t + gap)));
            int cap = cols * rows;
            int shown = apps.size() > cap ? cap - 1 : apps.size();
            float gw = cols * t + (cols - 1) * gap, gh = rows * t + (rows - 1) * gap;
            float x0 = box.left + (box.width() - gw) / 2f, y0 = box.top + (box.height() - gh) / 2f;
            for (int i = 0; i < Math.min(cap, apps.size() > cap ? cap : apps.size()); i++) {
                float l = x0 + (i % cols) * (t + gap), tp = y0 + (i / cols) * (t + gap);
                if (i < shown) {
                    Drawable d = apps.get(i).icon;
                    if (d != null) {
                        d.setBounds((int) l, (int) tp, (int) (l + t), (int) (tp + t));
                        d.draw(canvas);
                    }
                    spots.add(new float[]{l, tp, l + t, tp + t, i});
                } else {
                    paint.setColor(0x33FFFFFF);
                    canvas.drawCircle(l + t / 2, tp + t / 2, t / 2, paint);
                    big.setColor(Color.WHITE);
                    big.setTextSize(t * 0.38f);
                    String more = "+" + (apps.size() - shown);
                    big.getTextBounds(more, 0, more.length(), tb);
                    canvas.drawText(more, l + t / 2, tp + t / 2 + tb.height() / 2f - tb.bottom, big);
                    spots.add(new float[]{l, tp, l + t, tp + t, -2});
                }
            }
            Badges.draw(getContext(), canvas, box.right - 10 * dp, box.top + 10 * dp, 12 * dp,
                    Badges.count(getContext(), apps));
            if (!showLabel || !g.showName) return;
            CharSequence s = TextUtils.ellipsize(g.name, label, getWidth() - 8 * dp, TextUtils.TruncateAt.END);
            canvas.drawText(s, 0, s.length(), getWidth() / 2f, box.bottom + 17 * dp, label);
        }

        /** Mini-icône sous (x, y) (coordonnées de la vue) : index de l'appli, -2 pour « +n », -1 sinon. */
        /** Applis dessinées sur l'icône : mini-icônes du panneau, ou les 4 de la grille compacte. */
        int visibleCount() {
            int n = 0;
            for (float[] sp : spots) if (sp[4] >= 0) n++;
            if (n == 0 && g.style == 0) n = Math.min(4, apps.size());
            if (n == 0 && g.style == 1) n = Math.min(1, apps.size());
            return n;
        }

        int appIndexAt(float x, float y) {
            for (float[] sp : spots) {
                float m = 4 * dp;
                if (x >= sp[0] - m && x <= sp[2] + m && y >= sp[1] - m && y <= sp[3] + m) return (int) sp[4];
            }
            return -1;
        }
    }

    // (méthodes de FolderIconView plus bas)

    /**
     * Bulle Alphabet ou Contacts posée sur la grille : une icône habillée comme les dossiers
     * (forme, fond, opacité et contour du premier dossier), son dessin au milieu, son nom dessous.
     */
    private static final class BubbleIconView extends View {
        private final int kind; // 0 alphabet, 1 contacts, 2 mosaïque
        private final Store store;
        private final float dp;
        private android.graphics.Bitmap thumb; // mosaïque : toutes les applis en miniature
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final TextPaint label = new TextPaint(Paint.ANTI_ALIAS_FLAG);
        private final android.graphics.RectF r = new android.graphics.RectF();
        private final float labelExtra;

        BubbleIconView(Context c, int kind, Store store) {
            super(c);
            this.kind = kind;
            this.store = store;
            dp = getResources().getDisplayMetrics().density;
            label.setColor(darkText ? 0xFF15171C : Color.WHITE);
            label.setTextAlign(Paint.Align.CENTER);
            label.setTextSize(store.labelSize() * getResources().getDisplayMetrics().scaledDensity);
            label.setTypeface(Store.labelTypeface(store.labelFont()));
            label.setShadowLayer(3 * dp, 0, dp, darkText ? 0x88FFFFFF : 0xCC000000);
            labelExtra = labelExtra(store, getResources().getDisplayMetrics().scaledDensity);
        }

        @Override
        protected void onDraw(Canvas canvas) {
            boolean showLabel = store.labels();
            float half = store.iconSize() * dp / 2f;
            float block = 2 * half + (showLabel ? 22 * dp + labelExtra : 0);
            float cx = getWidth() / 2f, iy = Math.max(4 * dp, (getHeight() - block) / 2f) + half;
            java.util.List<Store.Group> gs = store.groups();
            Store.Group look = gs.isEmpty() ? null : gs.get(0);
            int accent = store.accent();
            int color = look != null ? look.color : accent;
            float corner = look != null && look.shape == 1 ? half : half * 0.45f;
            r.set(cx - half, iy - half, cx + half, iy + half);
            int tileAlpha = (int) (255 * store.folderTile() / 100f);
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(tileTint(color));
            paint.setAlpha(tileAlpha);
            canvas.drawRoundRect(r, corner, corner, paint);
            paint.setStyle(Paint.Style.STROKE);
            if (store.folderBorder()) {
                paint.setColor(color);
                paint.setStrokeWidth(2 * dp);
                canvas.drawRoundRect(r, corner, corner, paint);
            } else if (tileAlpha > 0) {
                paint.setColor(0x30FFFFFF);
                paint.setStrokeWidth(Math.max(1f, 0.8f * dp));
                canvas.drawRoundRect(r, corner, corner, paint);
            }
            if (kind == 2) {
                drawThumb(canvas, r, corner, look != null && look.shape == 1);
            } else {
                SphereView.drawGlyph(canvas, dp, cx, iy, half, kind == 1, accent, 0.45f);
            }
            if (showLabel) {
                drawLabel(canvas, label, kind == 1 ? "Contacts" : kind == 2 ? "Mosaïque" : "Alphabet", cx, iy + half + 6 * dp + label.getTextSize(),
                        getWidth() - 8 * dp, store.labelTwoLines());
            }
        }

        /** Les applis en miniature, découpées à la forme du dossier (dessinées une seule fois). */
        private void drawThumb(Canvas canvas, android.graphics.RectF box, float corner, boolean round) {
            int s = Math.max(1, (int) box.width());
            if (thumb == null || thumb.getWidth() != s) {
                List<AppRepository.AppEntry> all = AppRepository.get(getContext()).cached();
                thumb = android.graphics.Bitmap.createBitmap(s, s, android.graphics.Bitmap.Config.ARGB_8888);
                Canvas tc = new Canvas(thumb);
                int n = Math.max(1, all.size()), cols = (int) Math.ceil(Math.sqrt(n));
                float pad = s * (round ? 0.16f : 0.08f), cell = (s - 2 * pad) / cols;
                for (int i = 0; i < all.size(); i++) {
                    Drawable d = all.get(i).icon;
                    if (d == null) continue;
                    float x = pad + (i % cols) * cell, y = pad + (i / cols) * cell, g = cell * 0.06f;
                    Drawable copy = Sheet.copy(d);
                    copy.setBounds((int) (x + g), (int) (y + g), (int) (x + cell - g), (int) (y + cell - g));
                    copy.draw(tc);
                }
            }
            canvas.save();
            android.graphics.Path clip = new android.graphics.Path();
            clip.addRoundRect(box, corner, corner, android.graphics.Path.Direction.CW);
            canvas.clipPath(clip);
            canvas.drawBitmap(thumb, box.left, box.top, null);
            canvas.restore();
        }
    }

    /** Icône d'appli avec son nom. */
    private static final Map<String, Integer> DOMINANT = new HashMap<>();

    /** Couleur dominante d'une icône (moyenne des pixels colorés), gardée en mémoire. */
    static int dominant(AppRepository.AppEntry app) {
        String k = app.component.flattenToString();
        Integer c = DOMINANT.get(k);
        if (c != null) return c;
        int col = 0xFFFFFFFF;
        try {
            android.graphics.Bitmap b = android.graphics.Bitmap.createBitmap(24, 24, android.graphics.Bitmap.Config.ARGB_8888);
            Drawable d = Sheet.copy(app.icon);
            d.setBounds(0, 0, 24, 24);
            d.draw(new Canvas(b));
            float r = 0, g = 0, bl = 0, wsum = 0;
            float[] hsv = new float[3];
            for (int y = 0; y < 24; y++) {
                for (int x = 0; x < 24; x++) {
                    int p = b.getPixel(x, y);
                    if (Color.alpha(p) < 128) continue;
                    Color.colorToHSV(p, hsv);
                    float w = 0.05f + hsv[1] * hsv[2];
                    r += Color.red(p) * w;
                    g += Color.green(p) * w;
                    bl += Color.blue(p) * w;
                    wsum += w;
                }
            }
            b.recycle();
            if (wsum > 0) {
                col = Color.rgb((int) (r / wsum), (int) (g / wsum), (int) (bl / wsum));
                Color.colorToHSV(col, hsv);
                hsv[1] = Math.min(1f, hsv[1] * 1.3f + 0.1f);
                hsv[2] = Math.max(0.75f, hsv[2]);
                col = Color.HSVToColor(hsv);
            }
        } catch (RuntimeException ignored) {
        }
        DOMINANT.put(k, col);
        return col;
    }

    private static final class AppIconView extends View {
        private final Paint glow = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final AppRepository.AppEntry app;
        private final TextPaint label = new TextPaint(Paint.ANTI_ALIAS_FLAG);
        private final float dp;
        private final int iconDp;
        private final boolean showLabel;
        private float labelExtra;
        private boolean twoLines;

        AppIconView(Context c, AppRepository.AppEntry app, int iconDp, boolean showLabel) {
            super(c);
            this.app = app;
            this.iconDp = iconDp;
            this.showLabel = showLabel;
            dp = getResources().getDisplayMetrics().density;
            label.setColor(darkText ? 0xFF15171C : Color.WHITE);
            label.setTextAlign(Paint.Align.CENTER);
            Store st = Store.get(c);
            label.setTextSize(st.labelSize() * getResources().getDisplayMetrics().scaledDensity);
            label.setTypeface(Store.labelTypeface(st.labelFont()));
            labelExtra = labelExtra(st, getResources().getDisplayMetrics().scaledDensity);
            twoLines = st.labelTwoLines();
            label.setShadowLayer(3 * dp, 0, dp, darkText ? 0x88FFFFFF : 0xCC000000);
        }

        @Override
        protected void onDraw(Canvas canvas) {
            float half = iconDp * dp / 2f;
            float block = 2 * half + (showLabel ? 22 * dp + labelExtra : 0);
            float cx = getWidth() / 2f, iy = Math.max(4 * dp, (getHeight() - block) / 2f) + half;
            Drawable icon = app.icon;
            int count = Badges.count(getContext(), app);
            Store st = Store.get(getContext());
            if (count > 0 && st.badges() && st.flag("badgeGlow", true) && st.speedFactor() != 0f) {
                // Halo de la couleur de l'appli qui pulse doucement tant qu'il y a une notification.
                int col = dominant(app);
                float pulse = 0.5f + 0.5f * (float) Math.sin(android.os.SystemClock.uptimeMillis() / 520.0);
                float rad = half * (1.32f + 0.12f * pulse);
                int a = (int) (70 + 90 * pulse);
                glow.setShader(new android.graphics.RadialGradient(cx, iy, rad,
                        new int[]{Tools.withAlpha(col, a), Tools.withAlpha(col, a / 2), 0},
                        new float[]{0.55f, 0.78f, 1f}, android.graphics.Shader.TileMode.CLAMP));
                canvas.drawCircle(cx, iy, rad, glow);
                postInvalidateDelayed(40);
            }
            if (icon != null) {
                icon.setBounds((int) (cx - half), (int) (iy - half), (int) (cx + half), (int) (iy + half));
                icon.draw(canvas);
            }
            Badges.draw(getContext(), canvas, cx, iy, half, count);
            Badges.fresh(getContext(), canvas, cx, iy, half, app, false);
            if (!showLabel) return;
            drawLabel(canvas, label, app.label, cx, iy + half + 6 * dp + label.getTextSize(), getWidth() - 8 * dp, twoLines);
        }
    }
}

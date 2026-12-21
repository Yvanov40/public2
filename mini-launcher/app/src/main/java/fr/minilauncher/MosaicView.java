package fr.minilauncher;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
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
 * Mosaïque : une petite case sous le pouce qui contient toutes les applis en miniature.
 * Appuyer et maintenir : comme un dossier, elle naît du doigt et s'étend en cercle à tout
 * l'écran ; une loupe grossit les applis autour
 * du doigt et une bulle au-dessus du pouce montre l'appli visée ; lâcher l'ouvre. Toujours
 * le même ordre (alphabétique) : la main apprend où sont les applis. Glisser la case tout de
 * suite (sans attendre) la déplace. Doigt amené au bord de l'écran : lâcher annule.
 */
final class MosaicView extends View implements ModuleFx.Module {

    private final float dp;
    private final Store store;
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint line = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final TextPaint text = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final Rect safe = new Rect();
    private final RectF r = new RectF();

    private List<AppRepository.AppEntry> apps = new ArrayList<>();
    private int cols, rows;
    private Bitmap thumb;            // la case, dessinée une fois
    private int thumbCount = -1;

    private boolean open, moving, decided, pressed;
    private long openedAt, closedAt, downAt, hoverAt;
    private float downX, downY, fx, fy;
    private final RectF grid = new RectF();      // la mosaïque agrandie
    private final RectF panel = new RectF();     // le fond plein écran de la mosaïque ouverte
    private final android.graphics.Path clip = new android.graphics.Path();
    private float ox, oy;                        // centre du cercle d'ouverture / de fermeture
    private int gCols = 1, gRows = 1;            // grille plein écran
    private float gCell = 1f;
    private boolean outside;                     // doigt au bord de l'écran : lâcher annule
    private int hover = -1, launched = -1;
    private Runnable onOpen, onClose;

    MosaicView(Context c) {
        super(c);
        dp = getResources().getDisplayMetrics().density;
        store = Store.get(c);
        text.setTextAlign(Paint.Align.CENTER);
        text.setColor(Color.WHITE);
        text.setTextSize(14 * getResources().getDisplayMetrics().scaledDensity);
        text.setTypeface(android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL));
        line.setStyle(Paint.Style.STROKE);
        ModuleFx.register(this);
    }

    @Override
    public boolean shape(RectF out) {
        if (!enabled() || getWidth() == 0 || open || moving || pressed
                || SystemClock.uptimeMillis() - closedAt < 260) return false;
        tileRect(out);
        return true;
    }

    @Override
    public float corner(RectF s) {
        return tileCorner(s);
    }

    @Override
    public void draw(Canvas c) {
        ModuleFx.draw(this, c, super::draw);
    }

    void setSafe(Rect s) {
        safe.set(s);
    }

    void setFocus(Runnable open, Runnable close) {
        onOpen = open;
        onClose = close;
    }

    /** La liste des applis ou leurs icônes ont changé : la case sera redessinée. */
    void refresh() {
        thumb = null;
        invalidate();
    }

    boolean enabled() {
        return store.flag("mosaicOn", true);
    }

    boolean busy() {
        return open || moving || pressed;
    }

    // ------------------------------------------------------------ la case

    /** Taille de la case (réglable : pincer à deux doigts, ou Réglages > Modules). */
    private float side() {
        return Math.max(44, Math.min(160, store.num("mosaicSize", 64))) * dp;
    }

    /** Force de la loupe (Réglages > Modules), 1 = normale. */
    private float zoomK() {
        return Math.max(60, Math.min(250, store.num("mosaicZoom", 160))) / 100f;
    }

    private float tileX() {
        float m = side() / 2f + 8 * dp;
        return Math.max(m, Math.min(getWidth() - m, store.num("mosaicX", 180) / 1000f * getWidth()));
    }

    private float tileY() {
        float m = side() / 2f + 8 * dp;
        return Math.max(safe.top + m, Math.min(getHeight() - safe.bottom - m,
                store.num("mosaicY", 780) / 1000f * getHeight()));
    }

    private void tileRect(RectF out) {
        float x = tileX(), y = tileY(), h = side() / 2f;
        out.set(x - h, y - h, x + h, y + h);
    }

    boolean hit(float x, float y) {
        if (!enabled() || getWidth() == 0 || getAlpha() < 0.5f) return false;
        tileRect(r);
        r.inset(-8 * dp, -8 * dp);
        return r.contains(x, y);
    }

    private void loadApps() {
        apps = new ArrayList<>(AppRepository.get(getContext()).cached());
        int n = Math.max(1, apps.size());
        cols = (int) Math.ceil(Math.sqrt(n));
        rows = (int) Math.ceil(n / (float) cols);
    }

    /** La case en miniature : fond de verre et toutes les icônes, dessinée une seule fois. */
    private Bitmap thumb() {
        int n = AppRepository.get(getContext()).cached().size();
        if (thumb != null && n == thumbCount) return thumb;
        loadApps();
        thumbCount = n;
        int s = (int) side();
        Bitmap b = Bitmap.createBitmap(s, s, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(b);
        float pad = 6 * dp, cell = (s - 2 * pad) / (float) Math.max(cols, rows);
        for (int i = 0; i < apps.size(); i++) {
            Drawable d = apps.get(i).icon;
            if (d == null) continue;
            int col = i % cols, row = i / cols;
            float x = pad + col * cell, y = pad + row * cell, g = cell * 0.08f;
            Drawable copy = Sheet.copy(d);
            copy.setBounds((int) (x + g), (int) (y + g), (int) (x + cell - g), (int) (y + cell - g));
            copy.draw(c);
        }
        thumb = b;
        return b;
    }

    @Override
    protected void onDraw(Canvas c) {
        if (!enabled()) return;
        long now = SystemClock.uptimeMillis();
        float f = store.speedFactor();
        float t = open ? (f == 0f ? 1f : Math.min(1f, (now - openedAt) / (340f * f)))
                : (f == 0f ? 0f : Math.max(0f, 1f - (now - closedAt) / (230f * f)));
        if (t <= 0f) {
            drawTile(c);
            return;
        }
        float e = open ? 1f - (1f - t) * (1f - t) * (1f - t) : t * t;
        int accent = store.accent();
        c.drawColor(Color.argb((int) (255 * store.dimPercent() / 100f * e), 0, 0, 0));

        // Comme un dossier : la mosaïque naît du point touché et s'étend en cercle à tout l'écran
        // (à la fermeture, le cercle se referme dans la case).
        float maxR = 0f;
        for (float[] k : new float[][]{{0, 0}, {getWidth(), 0}, {0, getHeight()}, {getWidth(), getHeight()}}) {
            maxR = Math.max(maxR, (float) Math.hypot(k[0] - ox, k[1] - oy));
        }
        // Appli lancée : pas de repli en cercle, l'appli grossit et les autres s'envolent (éclat).
        boolean burst = !open && launched >= 0;
        float rad = burst ? maxR : maxR * e;
        float fade = burst ? e : 1f;
        // Reflets comme dans les dossiers : un éclat balaie la mosaïque à l'ouverture, puis la
        // bande suit l'inclinaison du téléphone (calque : ne se pose que sur la mosaïque).
        int gm = store.num("glint", 1);
        float sw = gm == 0 || f == 0f || !open ? 2f : Math.max(0f, (now - openedAt - 140) / (750f * f));
        float gx = FolderWheelView.tiltX(), gy = FolderWheelView.tiltY();
        float shown = gm == 0 ? 0f : Math.min(1f, (float) Math.hypot(gx, gy) * 2.2f) * e;
        boolean glintLayer = sw < 1f || shown > 0.02f;
        int layer = glintLayer ? c.saveLayer(0, 0, getWidth(), getHeight(), null) : -1;
        c.save();
        clip.reset();
        clip.addCircle(ox, oy, Math.max(1f, rad), android.graphics.Path.Direction.CW);
        c.clipPath(clip);
        fill.setShader(new RadialGradient(ox, oy, Math.max(1f, maxR),
                new int[]{0xF22E3240, 0xF2161820}, null, Shader.TileMode.CLAMP));
        fill.setAlpha((int) (255 * Math.min(1f, e * 1.6f) * fade));
        float pr = 30 * dp;
        c.drawRoundRect(panel, pr, pr, fill);
        fill.setShader(null);
        line.setColor(outside ? 0xFFFF6B6B : Color.WHITE);
        line.setAlpha(outside ? 200 : (int) (46 * e));
        line.setStrokeWidth(Math.max(1f, (outside ? 2f : 0.8f) * dp));
        c.drawRoundRect(panel, pr, pr, line);
        c.restore();
        if (e < 1f && f != 0f && !burst) { // le front lumineux de l'ouverture
            line.setColor(accent);
            line.setAlpha((int) (170 * (1f - e)));
            line.setStrokeWidth(3 * dp);
            c.drawCircle(ox, oy, rad, line);
        }

        float cell = gCell;
        float zk = zoomK();
        float lens = cell * (2.2f + 0.6f * zk);
        // Loupe : plus les cases sont grandes, moins elle grossit (les icônes restent raisonnables).
        float amp = 1.25f * zk * Math.min(1f, 46 * dp / Math.max(1f, cell));
        boolean fish = open && e > 0.9f && hover >= 0 && !moving;
        // Les icônes apparaissent quand le front du cercle les atteint (une vague depuis le doigt).
        for (int i = 0; i < apps.size(); i++) {
            if (fish && i == hover) continue; // dessinée à la fin, par-dessus
            float bx = cellX(i), by = cellY(i);
            float dist = (float) Math.hypot(bx - ox, by - oy);
            float p = Math.max(0f, Math.min(1f, (rad - dist) / (cell * 2.5f)));
            if (p <= 0f) continue;
            float pop = backOut(p);
            float x = ox + (bx - ox) * (0.8f + 0.2f * p), y = oy + (by - oy) * (0.8f + 0.2f * p);
            float scale = pop;
            if (fish) {
                float dx = bx - fx, dy = by - fy, d = (float) Math.hypot(dx, dy);
                float m = (float) Math.exp(-(d * d) / (lens * lens));
                scale = 1f + amp * m;
                x = fx + dx * (1f + 0.7f * amp * m);
                y = fy + dy * (1f + 0.7f * amp * m);
            }
            float half = cell * 0.40f * scale;
            int alpha = (int) (255 * Math.min(1f, p * 1.5f));
            if (burst) {
                float out = 1f - e;
                if (launched == i) {
                    half = cell * 0.40f * (1f + 1.2f * out); // l'appli lancée grossit vers l'utilisateur
                } else {
                    float lx = cellX(launched), ly = cellY(launched);
                    x = lx + (bx - lx) * (1f + 0.8f * out); // les autres s'envolent
                    y = ly + (by - ly) * (1f + 0.8f * out);
                    half *= 1f - 0.3f * out;
                    alpha = (int) (alpha * e);
                }
            }
            drawIcon(c, apps.get(i).icon, x, y, half, alpha);
        }
        if (glintLayer) {
            if (shown > 0.02f) {
                HomeGrid.glint(c, glintPaint, getWidth(), getHeight(), gm, 0.5f + gx * 0.75f + gy * 0.55f, shown * 0.85f);
            }
            if (sw < 1f) {
                float k = 1f - (1f - sw) * (1f - sw);
                HomeGrid.glint(c, glintPaint, getWidth(), getHeight(), gm, -0.35f + 1.7f * k, 0.8f);
                postInvalidateOnAnimation();
            }
            c.restoreToCount(layer);
        }
        // Repères : la lettre de chaque nouveau groupe, en petit, au coin de sa première appli.
        if (e > 0.9f) {
            Paint lp = new Paint(Paint.ANTI_ALIAS_FLAG);
            lp.setTextSize(Math.max(9 * dp, Math.min(13 * dp, cell * 0.28f)));
            lp.setTypeface(android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.BOLD));
            lp.setTextAlign(Paint.Align.CENTER);
            String prev = null;
            for (int i = 0; i < apps.size(); i++) {
                String l = apps.get(i).letter;
                if (l.equals(prev)) continue;
                prev = l;
                float bx = cellX(i) - cell * 0.32f, by = cellY(i) - cell * 0.30f;
                if (fish && Math.hypot(bx - fx, by - fy) < lens * 1.2f) continue; // pas sous la loupe
                lp.setColor(0xE614161C);
                c.drawCircle(bx, by, lp.getTextSize() * 0.75f, lp);
                lp.setColor(accent);
                c.drawText(l, bx, by + lp.getTextSize() * 0.36f, lp);
            }
        }
        if (fish && hover < apps.size()) {
            float x = cellX(hover), y = cellY(hover);
            float half = cell * 0.40f * (1f + amp);
            fill.setColor(accent);
            fill.setAlpha(110);
            c.drawCircle(x, y, half + 6 * dp, fill);
            drawIcon(c, apps.get(hover).icon, x, y, half, 255);
            if (store.speedFactor() != 0f) {
                HomeView.hoverFx(c, dp, x, y, half, accent, (now - hoverAt) / 300f, true);
                postInvalidateOnAnimation();
            }
        }

        // Bulle au-dessus du pouce : l'appli visée en grand et son nom.
        if (fish && hover >= 0 && hover < apps.size()) {
            AppRepository.AppEntry a = apps.get(hover);
            float pt = Math.min(1f, (now - hoverAt) / 160f);
            float bx = Math.max(56 * dp, Math.min(getWidth() - 56 * dp, fx));
            float by = Math.max(safe.top + 70 * dp, fy - 118 * dp);
            float br = 40 * dp * (0.85f + 0.15f * pt);
            fill.setColor(0xF21B1D26);
            c.drawCircle(bx, by, br, fill);
            line.setColor(accent);
            line.setAlpha(200);
            line.setStrokeWidth(2 * dp);
            c.drawCircle(bx, by, br, line);
            Drawable d = a.icon;
            if (d != null) {
                float h = br * 0.66f;
                d.setBounds((int) (bx - h), (int) (by - h), (int) (bx + h), (int) (by + h));
                d.draw(c);
            }
            CharSequence nm = TextUtils.ellipsize(a.label, text, 200 * dp, TextUtils.TruncateAt.END);
            float tw = text.measureText(nm, 0, nm.length());
            float ty = by + br + 24 * dp;
            fill.setColor(0xF21B1D26);
            r.set(bx - tw / 2 - 12 * dp, ty - 19 * dp, bx + tw / 2 + 12 * dp, ty + 8 * dp);
            c.drawRoundRect(r, 14 * dp, 14 * dp, fill);
            c.drawText(nm, 0, nm.length(), bx, ty, text);
            if (pt < 1f) postInvalidateOnAnimation();
        }
        // Doigt au bord de l'écran : lâcher annule.
        if (open && outside) {
            String msg = "Lâcher pour annuler";
            float tw = text.measureText(msg);
            float bx = Math.max(tw / 2 + 24 * dp, Math.min(getWidth() - tw / 2 - 24 * dp, fx));
            float ty = Math.max(safe.top + 60 * dp, Math.min(getHeight() - safe.bottom - 40 * dp, fy - 70 * dp));
            fill.setColor(0xF2301C20);
            r.set(bx - tw / 2 - 14 * dp, ty - 20 * dp, bx + tw / 2 + 14 * dp, ty + 9 * dp);
            c.drawRoundRect(r, 15 * dp, 15 * dp, fill);
            c.drawText(msg, bx, ty, text);
        }
        drawTrail(c, accent);
        if (t < 1f || !open) postInvalidateOnAnimation();
        if (!open && t <= 0f) launched = -1;
    }

    /** Traînée lumineuse du doigt, comme dans les dossiers : {x, y, heure} (anneau circulaire). */
    private final float[][] trail = new float[18][3];
    private int trailHead;
    private final Paint trailPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint glintPaint = new Paint();

    private void drawTrail(Canvas c, int accent) {
        if (store.speedFactor() == 0f) return;
        long now = SystemClock.uptimeMillis();
        boolean any = false;
        for (float[] t : trail) {
            float age = (now - t[2]) / 380f;
            if (t[2] == 0 || age >= 1f) continue;
            any = true;
            float k = 1f - age;
            trailPaint.setColor(accent);
            trailPaint.setAlpha((int) (90 * k * k));
            c.drawCircle(t[0], t[1], (10 + 6 * k) * dp * k, trailPaint);
            trailPaint.setColor(Color.WHITE);
            trailPaint.setAlpha((int) (200 * k * k));
            c.drawCircle(t[0], t[1], 2.2f * dp * k, trailPaint);
        }
        if (any) postInvalidateOnAnimation();
    }

    private static float backOut(float p) {
        float s = 1.6f, q = p - 1f;
        return 1f + q * q * ((s + 1f) * q + s);
    }

    private float cellX(int i) {
        return grid.left + (i % gCols + 0.5f) * gCell;
    }

    private float cellY(int i) {
        return grid.top + (i / gCols + 0.5f) * gCell;
    }

    private static void drawIcon(Canvas c, Drawable d, float x, float y, float half, int alpha) {
        if (d == null) return;
        d.setBounds((int) (x - half), (int) (y - half), (int) (x + half), (int) (y + half));
        d.setAlpha(alpha);
        d.draw(c);
        d.setAlpha(255);
    }

    /** La case sur l'accueil : verre sombre, toutes les applis en miniature, liseré d'accent. */
    /** Déplacement direct (mode « Disposer les modules »). */
    void moveTo(float x, float y, boolean done) {
        moving = !done;
        store.setNum("mosaicX", (int) (x / getWidth() * 1000));
        store.setNum("mosaicY", (int) (y / getHeight() * 1000));
        invalidate();
    }

    /** Le dossier dont la case reprend l'apparence (le premier de l'accueil), ou null. */
    private Store.Group look() {
        java.util.List<Store.Group> gs = store.groups();
        return gs.isEmpty() ? null : gs.get(0);
    }

    private float tileCorner(RectF rr) {
        Store.Group g = look();
        float half = Math.min(rr.width(), rr.height()) / 2f;
        return g != null && g.shape == 1 ? half : half * 0.45f;
    }

    /**
     * La case sur l'accueil, habillée comme les dossiers : même forme (ronde ou carrée arrondie),
     * même fond teinté et même opacité, même contour ; dedans, toutes les applis en miniature.
     */
    private void drawTile(Canvas c) {
        if (HomeView.arranging) {
            HomeView.moduleLabel(c, dp, "Mosaïque", tileX(), tileY() + side() / 2f + 10 * dp,
                    store.accent());
        }
        tileRect(r);
        float k = moving ? 1.1f : pressed ? 0.94f : 1f;
        float cx = r.centerX(), cy = r.centerY();
        r.set(cx - r.width() / 2 * k, cy - r.height() / 2 * k, cx + r.width() / 2 * k, cy + r.height() / 2 * k);
        Store.Group g = look();
        int color = g != null ? g.color : store.accent();
        float corner = tileCorner(r);
        int tileAlpha = (int) (255 * store.folderTile() / 100f);
        fill.setStyle(Paint.Style.FILL);
        fill.setColor(HomeGrid.tileTint(color));
        fill.setAlpha(tileAlpha);
        c.drawRoundRect(r, corner, corner, fill);
        // Les miniatures, dans la forme du dossier (un peu en retrait du bord).
        Bitmap b = thumb();
        c.save();
        clip.reset();
        RectF in = new RectF(r);
        in.inset(3 * dp, 3 * dp);
        float ic = Math.max(0f, corner - 3 * dp);
        clip.addRoundRect(in, ic, ic, android.graphics.Path.Direction.CW);
        c.clipPath(clip);
        RectF img = new RectF(r);
        if (g != null && g.shape == 1) img.inset(r.width() * 0.12f, r.height() * 0.12f); // tient dans le rond
        c.drawBitmap(b, null, img, null);
        c.restore();
        if (store.folderBorder()) {
            line.setColor(color);
            line.setAlpha(255);
            line.setStrokeWidth(2 * dp);
            c.drawRoundRect(r, corner, corner, line);
        } else if (tileAlpha > 0) {
            line.setColor(0x30FFFFFF);
            line.setStrokeWidth(Math.max(1f, 0.8f * dp));
            c.drawRoundRect(r, corner, corner, line);
        }
    }

    // ------------------------------------------------------------ toucher

    private final Runnable zoom = () -> {
        if (!pressed || decided) return;
        decided = true;
        openMosaic();
    };

    private void openMosaic() {
        loadApps();
        if (apps.isEmpty()) return;
        // Plein écran : la grille qui donne les plus grandes cases.
        panel.set(8 * dp, safe.top + 8 * dp, getWidth() - 8 * dp, getHeight() - safe.bottom - 8 * dp);
        float w = panel.width() - 16 * dp, h = panel.height() - 16 * dp;
        int n = apps.size();
        gCell = 0f;
        for (int cc = 1; cc <= n; cc++) {
            int rr = (int) Math.ceil(n / (float) cc);
            float cell = Math.min(w / cc, h / rr);
            if (cell > gCell) {
                gCell = cell;
                gCols = cc;
                gRows = rr;
            }
        }
        float gw = gCols * gCell, gh = gRows * gCell;
        grid.set(panel.centerX() - gw / 2, panel.centerY() - gh / 2, panel.centerX() + gw / 2, panel.centerY() + gh / 2);
        ox = downX;
        oy = downY;
        outside = false;
        open = true;
        openedAt = SystemClock.uptimeMillis();
        hover = -1;
        haptic(HapticFeedbackConstants.VIRTUAL_KEY);
        if (onOpen != null) onOpen.run();
        pick(fx, fy);
        invalidate();
    }

    private void close(boolean launchedSomething) {
        if (!open) return;
        open = false;
        closedAt = SystemClock.uptimeMillis();
        outside = false;
        if (launchedSomething) {
            ox = fx; // se referme sur l'appli lancée
            oy = fy;
        } else {
            launched = -1;
            ox = tileX(); // se referme dans la case
            oy = tileY();
        }
        if (onClose != null) onClose.run();
        invalidate();
    }

    /** Doigt au bord (ou hors) de l'écran : rien n'est visé, lâcher annule. */
    private boolean atEdge(float x, float y) {
        float m = 6 * dp;
        return x <= m || y <= m || x >= getWidth() - m || y >= getHeight() - m;
    }

    private void pick(float x, float y) {
        boolean out = atEdge(x, y);
        if (out != outside) {
            outside = out;
            haptic(out ? HapticFeedbackConstants.LONG_PRESS : HapticFeedbackConstants.CLOCK_TICK);
        }
        int h = -1;
        if (!out) {
            int col = (int) Math.floor((x - grid.left) / gCell), row = (int) Math.floor((y - grid.top) / gCell);
            if (col >= 0 && col < gCols && row >= 0 && row < gRows) {
                int i = row * gCols + col;
                if (i < apps.size()) h = i;
            }
        }
        if (h != hover) {
            hover = h;
            hoverAt = SystemClock.uptimeMillis();
            if (h >= 0) haptic(HapticFeedbackConstants.CLOCK_TICK);
        }
    }

    private void haptic(int type) {
        Haptics.play(this, type);
    }

    private boolean resizing;
    private float spread0, size0;

    private static float spread(MotionEvent e) {
        if (e.getPointerCount() < 2) return 0f;
        return (float) Math.hypot(e.getX(0) - e.getX(1), e.getY(0) - e.getY(1));
    }

    /** Un dossier ou l'alphabet s'ouvre : la case s'efface derrière (et revient ensuite). */
    void recede(boolean away) {
        if (open || busy()) return;
        float f = store.speedFactor();
        animate().alpha(away ? 0f : 1f).scaleX(1f).setDuration((long) ((away ? 140 : 260) * Math.max(0.01f, f))).start();
    }

    boolean handleTouch(MotionEvent e) {
        float x = e.getX(), y = e.getY();
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_POINTER_DOWN:
                if (e.getPointerCount() == 2 && !open) {
                    // Deux doigts sur la case : la déplacer et la redimensionner (pincer / écarter).
                    removeCallbacks(zoom);
                    decided = true;
                    moving = true;
                    resizing = true;
                    spread0 = spread(e);
                    size0 = side() / dp;
                    haptic(HapticFeedbackConstants.VIRTUAL_KEY);
                    invalidate();
                }
                return true;
            case MotionEvent.ACTION_DOWN:
                resizing = false;
                downX = fx = x;
                downY = fy = y;
                downAt = SystemClock.uptimeMillis();
                pressed = true;
                decided = false;
                moving = false;
                // Un court instant pour savoir si on veut déplacer la case (glissé immédiat).
                postDelayed(zoom, 140);
                invalidate();
                return true;
            case MotionEvent.ACTION_MOVE:
                fx = x;
                fy = y;
                if (!decided && Math.hypot(x - downX, y - downY) > 10 * dp) {
                    decided = true;
                    moving = true; // glissé tout de suite : la case se déplace
                    removeCallbacks(zoom);
                }
                if (moving) {
                    float mx = x, my = y;
                    if (resizing && e.getPointerCount() >= 2 && spread0 > 0) {
                        mx = (e.getX(0) + e.getX(1)) / 2f;
                        my = (e.getY(0) + e.getY(1)) / 2f;
                        int size = Math.round(Math.max(44, Math.min(160, size0 * spread(e) / spread0)));
                        store.setNum("mosaicSize", size);
                        thumb = null; // redessinée à la nouvelle taille
                    }
                    store.setNum("mosaicX", (int) (mx / getWidth() * 1000));
                    store.setNum("mosaicY", (int) (my / getHeight() * 1000));
                } else if (open) {
                    pick(x, y);
                    trail[trailHead][0] = x;
                    trail[trailHead][1] = y;
                    trail[trailHead][2] = SystemClock.uptimeMillis();
                    trailHead = (trailHead + 1) % trail.length;
                }
                invalidate();
                return true;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                removeCallbacks(zoom);
                pressed = false;
                if (moving) {
                    moving = false;
                    resizing = false;
                    thumb = null;
                    invalidate();
                    return true;
                }
                if (open && e.getActionMasked() == MotionEvent.ACTION_UP && !outside && !atEdge(x, y)
                        && hover >= 0 && hover < apps.size()) {
                    launch(hover);
                } else {
                    close(false);
                }
                invalidate();
                return true;
        }
        return true;
    }

    private void launch(int i) {
        AppRepository.AppEntry a = apps.get(i);
        int[] loc = new int[2];
        getLocationOnScreen(loc);
        int h = (int) (28 * dp);
        Rect b = new Rect((int) fx - h + loc[0], (int) fy - h + loc[1], (int) fx + h + loc[0], (int) fy + h + loc[1]);
        if (android.os.Build.VERSION.SDK_INT >= 30) haptic(HapticFeedbackConstants.CONFIRM);
        launched = i;
        Launcher.launch(getContext(), a, b, this);
        close(true);
    }
}

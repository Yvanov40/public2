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
 * Appuyer et maintenir : elle s'agrandit depuis le doigt, une loupe grossit les applis autour
 * du doigt et une bulle au-dessus du pouce montre l'appli visée ; lâcher l'ouvre. Toujours
 * le même ordre (alphabétique) : la main apprend où sont les applis. Glisser la case tout de
 * suite (sans attendre) la déplace.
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
    private final RectF from = new RectF();      // la case, point de départ de l'agrandissement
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
        return 16 * dp;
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
        float t = open ? (f == 0f ? 1f : Math.min(1f, (now - openedAt) / (260f * f)))
                : (f == 0f ? 0f : Math.max(0f, 1f - (now - closedAt) / (200f * f)));
        if (t <= 0f) {
            drawTile(c);
            return;
        }
        float e = open ? 1f - (1f - t) * (1f - t) * (1f - t) : t * t;
        c.drawColor(Color.argb((int) (255 * store.dimPercent() / 100f * e), 0, 0, 0));
        // La mosaïque s'agrandit depuis la case (et y retourne à la fermeture).
        RectF g = new RectF(from.left + (grid.left - from.left) * e, from.top + (grid.top - from.top) * e,
                from.right + (grid.right - from.right) * e, from.bottom + (grid.bottom - from.bottom) * e);
        fill.setShader(new RadialGradient(g.centerX(), g.top, g.width(),
                new int[]{0xF02A2E3A, 0xF015171E}, null, Shader.TileMode.CLAMP));
        fill.setAlpha((int) (255 * Math.min(1f, e * 1.4f)));
        float rad = 26 * dp * e + 14 * dp * (1 - e);
        c.drawRoundRect(g, rad, rad, fill);
        fill.setShader(null);
        line.setColor(Color.WHITE);
        line.setAlpha((int) (46 * e));
        line.setStrokeWidth(Math.max(1f, 0.8f * dp));
        c.drawRoundRect(g, rad, rad, line);

        float pad = 10 * dp * e + 6 * dp * (1 - e);
        float cell = (g.width() - 2 * pad) / Math.max(cols, rows);
        float zk = zoomK();
        float lens = cell * (2.2f + 0.6f * zk);
        boolean fish = open && e > 0.9f && hover >= 0 && !moving;
        int accent = store.accent();
        // Les icônes ; avec la loupe, celles autour du doigt grossissent et s'écartent.
        int alpha = (int) (255 * Math.min(1f, e * 1.3f));
        for (int i = 0; i < apps.size(); i++) {
            if (fish && i == hover) continue; // dessinée à la fin, par-dessus
            int col = i % cols, row = i / cols;
            float bx = g.left + pad + (col + 0.5f) * cell, by = g.top + pad + (row + 0.5f) * cell;
            float x = bx, y = by, scale = 1f;
            if (fish) {
                float dx = bx - fx, dy = by - fy, d = (float) Math.hypot(dx, dy);
                float m = (float) Math.exp(-(d * d) / (lens * lens));
                scale = 1f + 1.25f * zk * m;
                x = fx + dx * (1f + 0.9f * zk * m);
                y = fy + dy * (1f + 0.9f * zk * m);
            }
            float half = cell * 0.43f * scale;
            if (launched == i && !open) half *= 1f + 0.8f * (1f - e); // l'appli lancée grossit
            drawIcon(c, apps.get(i).icon, x, y, half, alpha);
        }
        // Repères : la lettre de chaque nouveau groupe, en petit, au coin de sa première appli.
        if (e > 0.9f) {
            Paint lp = new Paint(Paint.ANTI_ALIAS_FLAG);
            lp.setTextSize(Math.max(9 * dp, cell * 0.32f));
            lp.setTypeface(android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.BOLD));
            lp.setTextAlign(Paint.Align.CENTER);
            String prev = null;
            for (int i = 0; i < apps.size(); i++) {
                String l = apps.get(i).letter;
                if (l.equals(prev)) continue;
                prev = l;
                int col = i % cols, row = i / cols;
                float bx = g.left + pad + col * cell + cell * 0.18f, by = g.top + pad + row * cell + cell * 0.2f;
                if (fish && Math.hypot(bx - fx, by - fy) < lens * 1.2f) continue; // pas sous la loupe
                lp.setColor(0xE614161C);
                c.drawCircle(bx, by, lp.getTextSize() * 0.75f, lp);
                lp.setColor(accent);
                c.drawText(l, bx, by + lp.getTextSize() * 0.36f, lp);
            }
        }
        if (fish && hover < apps.size()) {
            int col = hover % cols, row = hover / cols;
            float x = g.left + pad + (col + 0.5f) * cell, y = g.top + pad + (row + 0.5f) * cell;
            float half = cell * 0.43f * (1f + 1.25f * zk);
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
        if (t < 1f || !open) postInvalidateOnAnimation();
        if (!open && t <= 0f) launched = -1;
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

    private void drawTile(Canvas c) {
        if (HomeView.arranging) {
            HomeView.moduleLabel(c, dp, "Mosaïque", tileX(), tileY() + side() / 2f + 10 * dp,
                    store.accent());
        }
        tileRect(r);
        float k = moving ? 1.1f : pressed ? 0.94f : 1f;
        float cx = r.centerX(), cy = r.centerY();
        r.set(cx - r.width() / 2 * k, cy - r.height() / 2 * k, cx + r.width() / 2 * k, cy + r.height() / 2 * k);
        fill.setColor(0x33000000);
        c.drawRoundRect(r.left, r.top + 2 * dp, r.right, r.bottom + 2 * dp, 18 * dp, 18 * dp, fill);
        fill.setShader(new RadialGradient(r.left + r.width() * 0.3f, r.top, r.width() * 1.3f,
                new int[]{0xE62C303C, 0xE6161820}, null, Shader.TileMode.CLAMP));
        c.drawRoundRect(r, 16 * dp, 16 * dp, fill);
        fill.setShader(null);
        Bitmap b = thumb();
        c.drawBitmap(b, null, r, null);
        line.setColor(store.accent());
        line.setAlpha(170);
        line.setStrokeWidth(1.4f * dp);
        c.drawRoundRect(r, 16 * dp, 16 * dp, line);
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
        tileRect(from);
        // Plus le zoom est fort, plus la mosaïque agrandie occupe l'écran.
        float s = Math.min(getWidth() - 16 * dp, (getHeight() - safe.top - safe.bottom) * (0.55f + 0.12f * zoomK()));
        // L'endroit touché dans la case reste sous le doigt dans la mosaïque agrandie.
        float relX = (downX - from.left) / from.width(), relY = (downY - from.top) / from.height();
        float left = downX - relX * s, top = downY - relY * s;
        left = Math.max(12 * dp, Math.min(getWidth() - 12 * dp - s, left));
        top = Math.max(safe.top + 12 * dp, Math.min(getHeight() - safe.bottom - 12 * dp - s, top));
        grid.set(left, top, left + s, top + s);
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
        if (!launchedSomething) launched = -1;
        if (onClose != null) onClose.run();
        invalidate();
    }

    private void pick(float x, float y) {
        float pad = 10 * dp, cell = (grid.width() - 2 * pad) / Math.max(cols, rows);
        int col = (int) Math.floor((x - grid.left - pad) / cell), row = (int) Math.floor((y - grid.top - pad) / cell);
        int h = -1;
        if (col >= 0 && col < cols && row >= 0 && row < rows) {
            int i = row * cols + col;
            if (i < apps.size()) h = i;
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
                if (open && e.getActionMasked() == MotionEvent.ACTION_UP && hover >= 0 && hover < apps.size()) {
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

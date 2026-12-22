package fr.minilauncher;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.RadialGradient;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.drawable.Drawable;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * Bulle alphabet : une bulle posée sur l'accueil. Appuyer dessus ouvre les lettres en cercle,
 * comme un dossier ; glisser sur une lettre ouvre ses applis autour d'elle, comme un
 * sous-dossier ; lâcher sur l'appli l'ouvre. Maintenir la bulle sans bouger : la déplacer.
 */
final class SphereView extends View implements ModuleFx.Module {

    private final float dp;
    private final Store store;
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint line = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint text = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF oval = new RectF();
    private final Rect safe = new Rect();
    private boolean moving;
    private long popAt;
    /** Donne la case libre de la grille la plus proche (repère de l'accueil), ou null. */
    interface Snapper {
        float[] snap(float x, float y);
    }

    private Snapper snapper;
    private float glideX, glideY; // décalage restant de la glissade vers la case
    private long glideAt;

    void setSnapper(Snapper s) {
        snapper = s;
    }

    /** Appui sur la bulle : elle s'enfonce puis rebondit. */
    void pop() {
        popAt = android.os.SystemClock.uptimeMillis();
        ModuleFx.drop(this);
        invalidate();
    }
    /** Applis de chaque lettre, préparées à l'ouverture. */
    private final Map<String, List<AppRepository.AppEntry>> byLetter = new HashMap<>();

    /** Bulle contacts (même bulle, autre contenu) : ses propres réglages et son dessin. */
    private final boolean people;
    private final String kOn, kX, kY;

    SphereView(Context c) {
        this(c, false);
    }

    SphereView(Context c, boolean people) {
        super(c);
        this.people = people;
        kOn = people ? "peopleOn" : "sphereOn";
        kX = people ? "peopleBx" : "sphereBx";
        kY = people ? "peopleBy" : "sphereBy";
        dp = getResources().getDisplayMetrics().density;
        store = Store.get(c);
        text.setTextAlign(Paint.Align.CENTER);
        text.setTypeface(android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.BOLD));
        line.setStyle(Paint.Style.STROKE);
        ModuleFx.register(this);
    }

    @Override
    public boolean shape(RectF out) {
        return false; // la bulle est sur la grille
    }

    @Override
    public float corner(RectF s) {
        java.util.List<Store.Group> gs = store.groups();
        boolean round = gs.isEmpty() || gs.get(0).shape == 1;
        return round ? s.width() / 2f : s.width() / 2f * 0.45f;
    }

    @Override
    public void draw(Canvas c) {
        ModuleFx.draw(this, c, super::draw);
    }

    void setSafe(Rect r) {
        safe.set(r);
    }

    boolean enabled() {
        return store.flag(kOn, true);
    }

    boolean isMoving() {
        return moving;
    }

    // ------------------------------------------------------------ position

    /** Même taille qu'une icône de dossier. */
    float radius() {
        return Math.max(20, store.iconSize()) * dp / 2f;
    }

    private float glide() {
        if (glideAt == 0) return 0f;
        float t = (android.os.SystemClock.uptimeMillis() - glideAt) / (240f * Math.max(0.01f, store.speedFactor()));
        if (t >= 1f || store.speedFactor() == 0f) {
            glideAt = 0;
            return 0f;
        }
        return (1f - t) * (1f - t) * (1f - t);
    }

    private float baseX() {
        float m = radius() + 8 * dp;
        float f = store.num(kX, people ? 500 : 820) / 1000f;
        return Math.max(m, Math.min(getWidth() - m, f * getWidth()));
    }

    float bubbleX() {
        return baseX() + glideX * glide();
    }

    private float baseY() {
        float m = radius() + 8 * dp;
        float f = store.num(kY, people ? 690 : 780) / 1000f;
        return Math.max(safe.top + m, Math.min(getHeight() - safe.bottom - m, f * getHeight()));
    }

    float bubbleY() {
        return baseY() + glideY * glide();
    }

    /** Un dossier ou l'alphabet s'ouvre : la bulle s'efface derrière (et revient ensuite). */
    void recede(boolean away) {
        if (moving) return;
        float f = store.speedFactor();
        animate().alpha(away ? 0f : 1f).setDuration((long) ((away ? 140 : 260) * Math.max(0.01f, f))).start();
    }

    /** Posée sur la grille (comme un dossier) : la vue flottante ne se touche plus. */
    boolean hitBubble(float x, float y) {
        return false;
    }

    /** Bulle maintenue : elle suit le doigt jusqu'au lâcher. */
    void startMove() {
        moving = true;
        Haptics.play(this, HapticFeedbackConstants.LONG_PRESS);
        invalidate();
    }

    boolean moveTouch(MotionEvent e) {
        if (e.getActionMasked() == MotionEvent.ACTION_MOVE) {
            store.setNum(kX, (int) (e.getX() / getWidth() * 1000));
            store.setNum(kY, (int) (e.getY() / getHeight() * 1000));
        } else if (e.getActionMasked() == MotionEvent.ACTION_UP || e.getActionMasked() == MotionEvent.ACTION_CANCEL) {
            moving = false;
            // Comme un dossier : elle se range dans la case libre la plus proche de la grille.
            float[] p = snapper != null ? snapper.snap(e.getX(), e.getY()) : null;
            if (p != null) {
                float fromX = baseX(), fromY = baseY();
                store.setNum(kX, Math.round(p[0] / getWidth() * 1000));
                store.setNum(kY, Math.round(p[1] / getHeight() * 1000));
                glideX = fromX - baseX();
                glideY = fromY - baseY();
                glideAt = android.os.SystemClock.uptimeMillis();
            }
            pop(); // posée : elle rebondit
        }
        invalidate();
        return true;
    }

    // ------------------------------------------------------------ lettres

    /** Une « appli » par lettre, avec une pastille dessinée ; l'ordre A…Z puis #. */
    List<AppRepository.AppEntry> letters() {
        byLetter.clear();
        Map<String, List<AppRepository.AppEntry>> sorted = new TreeMap<>((a, b) -> {
            if (a.equals(b)) return 0;
            if (a.equals("#")) return 1;
            if (b.equals("#")) return -1;
            return a.compareTo(b);
        });
        for (AppRepository.AppEntry e : AppRepository.get(getContext()).cached()) {
            List<AppRepository.AppEntry> l = sorted.get(e.letter);
            if (l == null) sorted.put(e.letter, l = new ArrayList<>());
            l.add(e);
        }
        Map<String, Integer> usage = new HashMap<>();
        for (Map.Entry<String, Integer> u : store.usage()) usage.put(u.getKey(), u.getValue());
        List<AppRepository.AppEntry> out = new ArrayList<>();
        int accent = store.accent();
        for (Map.Entry<String, List<AppRepository.AppEntry>> m : sorted.entrySet()) {
            // Les plus utilisées d'abord : ce sont les plus proches de la lettre.
            m.getValue().sort((a, b) -> Integer.compare(usage.getOrDefault(Store.key(b.component), 0),
                    usage.getOrDefault(Store.key(a.component), 0)));
            byLetter.put(m.getKey(), m.getValue());
            out.add(new AppRepository.AppEntry(m.getKey(), Store.letterComponent(m.getKey()), null,
                    new LetterIcon(m.getKey(), accent)));
        }
        return out;
    }

    List<AppRepository.AppEntry> appsOf(String letter) {
        List<AppRepository.AppEntry> l = byLetter.get(letter);
        return l == null ? new ArrayList<>() : l;
    }

    /** Pastille d'une lettre dans le cercle : verre sombre, lettre en couleur d'accent. */
    private static final class LetterIcon extends Drawable {
        private final String letter;
        private final int accent;
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint t = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Rect tb = new Rect();
        private int alpha = 255;

        LetterIcon(String letter, int accent) {
            this.letter = letter;
            this.accent = accent;
            t.setTextAlign(Paint.Align.CENTER);
            t.setTypeface(android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.BOLD));
        }

        @Override
        public void draw(Canvas c) {
            Rect b = getBounds();
            float r = Math.min(b.width(), b.height()) / 2f, cx = b.exactCenterX(), cy = b.exactCenterY();
            p.setStyle(Paint.Style.FILL);
            p.setShader(new RadialGradient(cx - r * 0.3f, cy - r * 0.35f, r * 1.5f,
                    new int[]{0xFF2C303C, 0xFF15171E}, null, Shader.TileMode.CLAMP));
            p.setAlpha(alpha);
            c.drawCircle(cx, cy, r * 0.92f, p);
            p.setShader(null);
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(Math.max(1f, r * 0.06f));
            p.setColor((accent & 0x00FFFFFF) | 0x99000000);
            p.setAlpha(alpha * 0x99 / 255);
            c.drawCircle(cx, cy, r * 0.92f, p);
            t.setColor(accent);
            t.setAlpha(alpha);
            t.setTextSize(r * 1.05f);
            t.getTextBounds(letter, 0, letter.length(), tb);
            c.drawText(letter, cx, cy + tb.height() / 2f - tb.bottom, t);
        }

        @Override
        public void setAlpha(int a) {
            alpha = a;
        }

        @Override
        public void setColorFilter(ColorFilter cf) {
        }

        @Override
        public int getOpacity() {
            return PixelFormat.TRANSLUCENT;
        }
    }

    // ------------------------------------------------------------ dessin

    /**
     * La bulle n'est plus dessinée en flottant : elle est posée sur la grille comme un dossier
     * (HomeGrid), et cette vue ne sert plus qu'à préparer ses lettres.
     */
    @Override
    protected void onDraw(Canvas c) {
    }

    /** Le dessin de la bulle : un globe A–Z, ou une silhouette avec un cœur (contacts). */
    static void drawGlyph(Canvas c, float dp, float x, float y, float r, boolean people, int accent, float spin) {
        Paint line = new Paint(Paint.ANTI_ALIAS_FLAG);
        line.setStyle(Paint.Style.STROKE);
        line.setStrokeWidth(1.4f * dp);
        line.setColor(Color.WHITE);
        line.setAlpha(200);
        Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
        RectF oval = new RectF();
        float g = r * 0.5f;
        if (people) {
            c.drawCircle(x, y - g * 0.38f, g * 0.38f, line);
            oval.set(x - g * 0.78f, y + g * 0.12f, x + g * 0.78f, y + g * 1.3f);
            c.drawArc(oval, 180f, 180f, false, line);
            fill.setColor(accent);
            float hx = x + g * 0.78f, hy = y - g * 0.72f, hr = g * 0.2f;
            c.drawCircle(hx - hr * 0.55f, hy, hr * 0.6f, fill);
            c.drawCircle(hx + hr * 0.55f, hy, hr * 0.6f, fill);
            android.graphics.Path heart = new android.graphics.Path();
            heart.moveTo(hx - hr * 1.1f, hy + hr * 0.1f);
            heart.lineTo(hx, hy + hr * 1.3f);
            heart.lineTo(hx + hr * 1.1f, hy + hr * 0.1f);
            heart.close();
            c.drawPath(heart, fill);
            return;
        }
        c.drawCircle(x, y, g, line);
        oval.set(x - g * Math.abs(spin), y - g, x + g * Math.abs(spin), y + g);
        c.drawOval(oval, line);
        c.drawLine(x - g, y, x + g, y, line);
        Paint text = new Paint(Paint.ANTI_ALIAS_FLAG);
        text.setTextAlign(Paint.Align.CENTER);
        text.setTypeface(android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.BOLD));
        text.setTextSize(Math.max(8 * dp, r * 0.34f));
        text.setColor(accent);
        text.setAlpha(230);
        c.drawText("A", x - g * 0.9f, y - g * 0.75f, text);
        c.drawText("Z", x + g * 0.95f, y + g * 1.15f, text);
    }
}

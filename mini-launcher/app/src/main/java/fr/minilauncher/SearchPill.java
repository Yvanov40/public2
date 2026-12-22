package fr.minilauncher;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.os.SystemClock;
import android.view.HapticFeedbackConstants;
import android.view.View;

/**
 * Barre de recherche (module) : une pilule de verre en bas de l'accueil. Toucher : la
 * recherche d'applis au clavier ; appui long : la recherche vocale.
 */
final class SearchPill extends View implements ModuleFx.Module {

    private final Store store;
    private final float dp;
    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint t = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Rect safe = new Rect();
    private final RectF r = new RectF();
    private boolean pressed;
    private long pressAt;

    SearchPill(Context c) {
        super(c);
        store = Store.get(c);
        dp = getResources().getDisplayMetrics().density;
        t.setTextSize(15 * getResources().getDisplayMetrics().scaledDensity);
        t.setTypeface(android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL));
        ModuleFx.register(this);
    }

    @Override
    public boolean shape(RectF out) {
        if (!enabled() || getWidth() == 0 || pressed) return false;
        rect(out);
        return true;
    }

    @Override
    public float corner(RectF s) {
        return s.height() / 2f;
    }

    @Override
    public void draw(Canvas c) {
        ModuleFx.draw(this, c, super::draw);
    }

    boolean enabled() {
        return store.flag("pillOn", true);
    }

    void setSafe(Rect s) {
        safe.set(s);
        invalidate();
    }

    void recede(boolean away) {
        animate().alpha(away ? 0f : 1f).setDuration(away ? 140 : 260).start();
    }

    private void rect(RectF out) {
        float w = Math.min(getWidth() * 0.62f, 300 * dp), h = 46 * dp;
        float cy = getHeight() - Math.max(safe.bottom, 12 * dp) - 18 * dp - h / 2f;
        out.set(getWidth() / 2f - w / 2f, cy - h / 2f, getWidth() / 2f + w / 2f, cy + h / 2f);
    }

    boolean hit(float x, float y) {
        if (!enabled() || getWidth() == 0 || getAlpha() < 0.5f) return false;
        rect(r);
        r.inset(-6 * dp, -8 * dp);
        return r.contains(x, y);
    }

    /** Retour sur l'accueil : la lumière fait un tour, l'invite s'écrit, la loupe tressaille. */
    void wake() {
        if (!PanelFx.enabled(store)) return;
        wakeAt = SystemClock.uptimeMillis();
        invalidate();
    }

    private long wakeAt;
    private final Fx.Comet comet = new Fx.Comet();
    private final android.graphics.Path rim = new android.graphics.Path();

    void press(boolean down) {
        pressed = down;
        pressAt = SystemClock.uptimeMillis();
        if (down) {
            Haptics.play(this, HapticFeedbackConstants.CLOCK_TICK);
            ModuleFx.drop(this); // la neige tombe sous le doigt
        }
        invalidate();
    }

    @Override
    protected void onDraw(Canvas c) {
        if (!enabled()) return;
        rect(r);
        float k = Math.min(1f, (SystemClock.uptimeMillis() - pressAt) / 120f);
        float s = pressed ? 1f - 0.05f * k : 0.95f + 0.05f * k;
        if (k < 1f) postInvalidateOnAnimation();
        c.save();
        c.scale(s, s, r.centerX(), r.centerY());
        int accent = store.accent();
        float rad = r.height() / 2f;
        // Ombre, verre sombre, reflet en haut, liseré d'accent.
        p.setShader(null);
        p.setStyle(Paint.Style.FILL);
        p.setColor(0x40000000);
        c.drawRoundRect(r.left, r.top + 3 * dp, r.right, r.bottom + 3 * dp, rad, rad, p);
        p.setShader(new LinearGradient(0, r.top, 0, r.bottom, 0xE62E323E, 0xE6171920, Shader.TileMode.CLAMP));
        c.drawRoundRect(r, rad, rad, p);
        p.setShader(null);
        p.setColor(0x14FFFFFF);
        c.drawRoundRect(r.left + 6 * dp, r.top + 3 * dp, r.right - 6 * dp, r.centerY(), rad, rad, p);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(1.2f * dp);
        p.setColor((accent & 0x00FFFFFF) | 0x99000000);
        c.drawRoundRect(r, rad, rad, p);
        float w = wakeAt == 0 ? 1f : Math.min(1f, (SystemClock.uptimeMillis() - wakeAt) / 1500f);
        if (w < 1f) {
            rim.reset();
            rim.addRoundRect(r, rad, rad, android.graphics.Path.Direction.CW);
            comet.draw(c, rim, r.centerX(), r.centerY(), 200f + 400f * Fx.easeOut(w), 1.6f * dp, accent,
                    (float) Math.sin(Math.PI * w));
            p.setStyle(Paint.Style.STROKE);
            postInvalidateOnAnimation();
        }
        // Loupe dessinée, texte, micro à droite.
        float lx = r.left + 24 * dp, ly = r.centerY();
        p.setColor(accent);
        p.setStrokeWidth(2 * dp);
        p.setStrokeCap(Paint.Cap.ROUND);
        float lt = Math.min(1f, w * 3f), ls = 1f + 0.25f * (1f - lt);
        c.save();
        c.rotate(-22f * (float) Math.cos(lt * Math.PI * 2.5) * (1f - lt), lx, ly);
        c.scale(ls, ls, lx, ly);
        c.drawCircle(lx - 1.5f * dp, ly - 1.5f * dp, 6.5f * dp, p);
        c.drawLine(lx + 3.5f * dp, ly + 3.5f * dp, lx + 7.5f * dp, ly + 7.5f * dp, p);
        c.restore();
        t.setColor(0xCCFFFFFF);
        String hint = "Rechercher";
        c.drawText(hint.substring(0, Math.min(hint.length(), (int) (w * 1500f / 45f))), lx + 18 * dp, ly + 5 * dp, t);
        float mx = r.right - 24 * dp;
        p.setColor(0xAAFFFFFF);
        c.drawRoundRect(mx - 3.5f * dp, ly - 8 * dp, mx + 3.5f * dp, ly + 2.5f * dp, 3.5f * dp, 3.5f * dp, p);
        c.drawArc(mx - 7 * dp, ly - 6 * dp, mx + 7 * dp, ly + 6 * dp, 20f, 140f, false, p);
        c.drawLine(mx, ly + 6 * dp, mx, ly + 9.5f * dp, p);
        p.setStyle(Paint.Style.FILL);
        c.restore();
    }
}

package fr.minilauncher;

import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;

/**
 * Pictogrammes dessinés au trait (menus, réglages) : le rendu ne dépend plus des polices du
 * téléphone. La clé est l'ancien symbole de texte ; un symbole inconnu reste en texte.
 */
final class Picto extends Drawable {

    private static final String KNOWN = "☾ ＋ ▦ ▭ ◩ 🔒 🔓 ⏻ ⚙ ↓ ★ ☆ ↩ i ✕ ⇅ ◐ ⤢ ✎ ▣ ⌕ ⌂ ◫ ☝ ● A";

    static boolean has(String key) {
        if (key == null || key.isEmpty()) return false;
        for (String k : KNOWN.split(" ")) if (k.equals(key)) return true;
        return false;
    }

    /** Couleur propre à chaque action (repère visuel), sinon la couleur d'accent. */
    static int colorFor(String key, int accent) {
        switch (key) {
            case "＋": case "⇅": return 0xFF7EE0A1;
            case "▦": case "★": case "☆": case "▣": return 0xFFFFE07A;
            case "▭": case "i": case "⤢": return 0xFF6FD3FF;
            case "◩": return 0xFFFF8FA3;
            case "🔒": case "🔓": case "↩": case "✎": return 0xFFFFB86B;
            case "⏻": case "◐": return 0xFFC9A7FF;
            case "⚙": return 0xFFBFC4CC;
            case "☾": return 0xFFFFB45C;
            case "↓": return 0xFF8FA6FF;
            default: return accent;
        }
    }

    private final String key;
    private final Paint line = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();
    private final RectF r = new RectF();

    Picto(String key, int color) {
        this.key = key;
        line.setStyle(Paint.Style.STROKE);
        line.setStrokeCap(Paint.Cap.ROUND);
        line.setStrokeJoin(Paint.Join.ROUND);
        line.setStrokeWidth(2f);
        line.setColor(color);
        fill.setStyle(Paint.Style.FILL);
        fill.setColor(color);
    }

    private void poly(Canvas c, boolean close, float... p) {
        path.reset();
        path.moveTo(p[0], p[1]);
        for (int i = 2; i + 1 < p.length; i += 2) path.lineTo(p[i], p[i + 1]);
        if (close) path.close();
        c.drawPath(path, line);
    }

    private void box(Canvas c, float l, float t, float rr, float b, float radius) {
        r.set(l, t, rr, b);
        c.drawRoundRect(r, radius, radius, line);
    }

    @Override
    public void draw(Canvas c) {
        Rect b = getBounds();
        float s = Math.min(b.width(), b.height()) / 24f;
        c.save();
        c.translate(b.left + (b.width() - 24 * s) / 2f, b.top + (b.height() - 24 * s) / 2f);
        c.scale(s, s);
        switch (key) {
            case "☾": { // croissant de lune et une petite étoile
                path.reset();
                path.addCircle(11, 12.5f, 7.5f, Path.Direction.CW);
                Path cut = new Path();
                cut.addCircle(15, 9.5f, 6.2f, Path.Direction.CW);
                path.op(cut, Path.Op.DIFFERENCE);
                c.drawPath(path, fill);
                c.drawCircle(18.5f, 16.5f, 1.2f, fill);
                break;
            }
            case "＋":
                c.drawLine(12, 5, 12, 19, line);
                c.drawLine(5, 12, 19, 12, line);
                break;
            case "▦":
                box(c, 4, 4, 10, 10, 1.6f);
                box(c, 14, 4, 20, 10, 1.6f);
                box(c, 4, 14, 10, 20, 1.6f);
                box(c, 14, 14, 20, 20, 1.6f);
                break;
            case "▭":
                box(c, 3, 6.5f, 21, 17.5f, 3.2f);
                c.drawLine(7, 12, 13, 12, line);
                break;
            case "◩":
                box(c, 3, 5, 21, 19, 3.2f);
                poly(c, false, 5.5f, 16, 10, 11.5f, 13, 14.5f, 15.5f, 12, 18.5f, 15);
                c.drawCircle(16.3f, 8.8f, 1.3f, fill);
                break;
            case "🔒":
            case "🔓":
                box(c, 5, 11, 19, 20, 2.6f);
                r.set(8, 4, 16, 12);
                c.drawArc(r, 180, 180, false, line);
                c.drawLine(8, 8, 8, 11, line);
                if (key.equals("🔒")) c.drawLine(16, 8, 16, 11, line);
                c.drawCircle(12, 15.5f, 1.2f, fill);
                break;
            case "⏻":
                r.set(5, 5.5f, 19, 19.5f);
                c.drawArc(r, -55, 290, false, line);
                c.drawLine(12, 3.5f, 12, 11, line);
                break;
            case "⚙":
                c.drawCircle(12, 12, 2.8f, line);
                c.drawCircle(12, 12, 6.6f, line);
                for (int i = 0; i < 8; i++) {
                    double a = Math.PI / 4 * i;
                    c.drawLine(12 + 6.6f * (float) Math.cos(a), 12 + 6.6f * (float) Math.sin(a),
                            12 + 9.2f * (float) Math.cos(a), 12 + 9.2f * (float) Math.sin(a), line);
                }
                break;
            case "↓":
                c.drawLine(12, 4, 12, 15, line);
                poly(c, false, 7, 10.5f, 12, 15.5f, 17, 10.5f);
                c.drawLine(5, 20, 19, 20, line);
                break;
            case "★":
            case "☆": {
                path.reset();
                for (int i = 0; i < 10; i++) {
                    double a = -Math.PI / 2 + Math.PI / 5 * i;
                    float rad = i % 2 == 0 ? 8.6f : 3.7f;
                    float x = 12 + rad * (float) Math.cos(a), y = 12.6f + rad * (float) Math.sin(a);
                    if (i == 0) path.moveTo(x, y);
                    else path.lineTo(x, y);
                }
                path.close();
                if (key.equals("★")) c.drawPath(path, fill);
                c.drawPath(path, line);
                break;
            }
            case "↩":
                poly(c, false, 9.5f, 7, 4.5f, 12, 9.5f, 17);
                poly(c, false, 4.5f, 12, 15, 12);
                r.set(11, 12, 19.5f, 20);
                c.drawArc(r, -90, 120, false, line);
                break;
            case "i":
                c.drawCircle(12, 12, 8.6f, line);
                c.drawCircle(12, 8.1f, 1.2f, fill);
                c.drawLine(12, 11.4f, 12, 16.6f, line);
                break;
            case "✕":
                c.drawLine(6.5f, 6.5f, 17.5f, 17.5f, line);
                c.drawLine(17.5f, 6.5f, 6.5f, 17.5f, line);
                break;
            case "⇅":
                c.drawLine(8, 5, 8, 19, line);
                poly(c, false, 4.8f, 8.2f, 8, 5, 11.2f, 8.2f);
                c.drawLine(16, 5, 16, 19, line);
                poly(c, false, 12.8f, 15.8f, 16, 19, 19.2f, 15.8f);
                break;
            case "◐":
                c.drawCircle(12, 12, 8.4f, line);
                r.set(3.6f, 3.6f, 20.4f, 20.4f);
                c.drawArc(r, 90, 180, true, fill);
                break;
            case "⤢":
                c.drawLine(6.5f, 17.5f, 17.5f, 6.5f, line);
                poly(c, false, 11.5f, 6, 18, 6, 18, 12.5f);
                poly(c, false, 6, 11.5f, 6, 18, 12.5f, 18);
                break;
            case "✎":
                poly(c, true, 5, 19, 6, 15, 15.5f, 5.5f, 18.5f, 8.5f, 9, 18);
                c.drawLine(13.5f, 7.5f, 16.5f, 10.5f, line);
                break;
            case "▣":
                box(c, 3.5f, 3.5f, 20.5f, 20.5f, 4.2f);
                box(c, 8.5f, 8.5f, 15.5f, 15.5f, 2f);
                break;
            case "⌕":
                c.drawCircle(10.6f, 10.6f, 6.1f, line);
                c.drawLine(15.2f, 15.2f, 20, 20, line);
                break;
            case "⌂":
                poly(c, false, 3.8f, 11.5f, 12, 4, 20.2f, 11.5f);
                poly(c, false, 6, 10, 6, 20, 18, 20, 18, 10);
                break;
            case "◫":
                box(c, 3, 5, 10.5f, 19, 2.2f);
                box(c, 13.5f, 5, 21, 19, 2.2f);
                break;
            case "☝":
                c.drawCircle(12, 9.5f, 2.6f, fill);
                c.drawCircle(12, 9.5f, 6.2f, line);
                c.drawLine(12, 15.7f, 12, 21, line);
                break;
            case "●":
                box(c, 4, 7.5f, 16.5f, 20, 3.6f);
                c.drawCircle(17.2f, 6.8f, 3.4f, fill);
                break;
            case "A":
                poly(c, false, 6, 19.5f, 12, 4.5f, 18, 19.5f);
                c.drawLine(8.4f, 14, 15.6f, 14, line);
                break;
            default:
                break;
        }
        c.restore();
    }

    @Override
    public void setAlpha(int alpha) {
        line.setAlpha(alpha);
        fill.setAlpha(alpha);
    }

    @Override
    public void setColorFilter(ColorFilter cf) {
        line.setColorFilter(cf);
        fill.setColorFilter(cf);
    }

    @Override
    public int getOpacity() {
        return PixelFormat.TRANSLUCENT;
    }
}

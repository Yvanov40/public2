package fr.minilauncher;

import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.os.SystemClock;
import android.text.Editable;
import android.text.InputType;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;

import java.util.ArrayList;
import java.util.List;

/**
 * Clavier du launcher : une vue posée sous les panneaux qui ont un champ de saisie (recherche, nom
 * d'un dossier…). Même verre, mêmes ondes, même traînée que le reste. Il n'existe que dans le
 * launcher : rien à autoriser dans Android, rien n'est enregistré. Dans la recherche, il montre la
 * suite : la touche qui mène à la première appli brille, celles qui ne mènent à rien s'estompent.
 */
@SuppressLint("ViewConstructor")
final class Keys extends View {

    static final int CHAR = 0, SHIFT = 1, BACK = 2, PAGE = 3, SPACE = 4, ENTER = 5, SYSTEM = 6;

    private static final String[] LETTERS = {"azertyuiop", "qsdfghjklm", "wxcvbn'"};
    private static final String[] SIGNS = {"1234567890", "@#€&_-+()/", "*\":;!?="};
    /** Appui long : les variantes, la plus courante d'abord. */
    private static final String[] MORE = {"aàâæ1", "z2", "eéèêë3", "r4", "t5", "yÿ6", "uùûü7", "iîï8", "oôöœ9",
            "p0", "cç", "nñ", "'’\"-", ".,!?:;", "€$£", "-–—", "(<[{", ")>]}"};

    /** Une touche. */
    static final class Key {
        final int type;
        final String text;
        final RectF r = new RectF();
        long downAt, upAt;

        Key(int type, String text) {
            this.type = type;
            this.text = text;
        }
    }

    interface Host {
        /** Touche « valider ». */
        void onEnter();

        /** Passer au clavier du téléphone. */
        void onSystem();
    }

    private final Store store;
    private final EditText field;
    private final Host host;
    private final float dp, rowH, corner;
    private final int accent;
    private final boolean live, rounded;
    private final List<Key> keys = new ArrayList<>();
    private boolean signs, shift, lock;
    private long shiftAt;

    private int pointer = -1;
    private Key held;
    private float x, y, downX;
    private boolean moved, sliding;   // moved : curseur déplacé sur la barre d'espace
    private String more;              // variantes affichées (appui long)
    private int morePick;
    private final RectF moreBox = new RectF();

    private String likely;            // lettres qui mènent à un résultat ; null = toutes
    private char lead;                // la suite de la première appli ; 0 = aucune
    private long leadAt;
    private int leadColor;

    private final long bornAt = SystemClock.uptimeMillis();
    private final long[] waveAt = new long[5];
    private final float[] waveX = new float[5], waveY = new float[5];
    private int waveHead;

    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG), line = new Paint(Paint.ANTI_ALIAS_FLAG),
            text = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path shape = new Path(), drop = new Path();
    private final RectF r = new RectF();
    private final Glass glass;
    private final Fx.Trail trail = new Fx.Trail();
    private final Fx.Shine shine = new Fx.Shine();

    /** rounded : coins arrondis en haut (panneau détaché du clavier). */
    Keys(Context c, EditText field, int tint, boolean rounded, Host host) {
        super(c);
        this.field = field;
        this.host = host;
        this.rounded = rounded;
        store = Store.get(c);
        dp = getResources().getDisplayMetrics().density;
        accent = store.accent();
        leadColor = accent;
        rowH = store.num("keysHeight", 52) * dp;
        corner = store.panelRadius() * dp;
        live = PanelFx.enabled(store);
        glass = new Glass(dp);
        glass.reset(tint);
        line.setStyle(Paint.Style.STROKE);
        text.setTextAlign(Paint.Align.CENTER);
        autoShift();
        build();
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
    }

    static boolean enabled(Context c) {
        android.view.accessibility.AccessibilityManager am =
                c.getSystemService(android.view.accessibility.AccessibilityManager.class);
        // Lecteur d'écran actif : le clavier du téléphone sait parler, pas celui-ci.
        android.util.DisplayMetrics m = c.getResources().getDisplayMetrics();
        // Écran trop bas (paysage, demi-écran) : le panneau n'aurait plus de place.
        return m.heightPixels > 540 * m.density && Store.get(c).flag("keysOn", true) && (am == null || !am.isTouchExplorationEnabled());
    }

    static int height(Context c) {
        float dp = c.getResources().getDisplayMetrics().density;
        return (int) ((4 * Store.get(c).num("keysHeight", 52) + 16) * dp);
    }

    @Override
    protected void onMeasure(int w, int h) {
        setMeasuredDimension(MeasureSpec.getSize(w), height(getContext()));
    }

    // ------------------------------------------------------------ touches

    private void build() {
        keys.clear();
        String[] rows = signs ? SIGNS : LETTERS;
        for (int i = 0; i < 3; i++) {
            if (i == 2 && !signs) keys.add(new Key(SHIFT, "⇧"));
            for (char ch : rows[i].toCharArray()) keys.add(new Key(CHAR, String.valueOf(ch)));
            if (i == 2) keys.add(new Key(BACK, "⌫"));
        }
        keys.add(new Key(PAGE, signs ? "abc" : "123"));
        keys.add(new Key(SYSTEM, "⌨"));
        keys.add(new Key(CHAR, ","));
        keys.add(new Key(SPACE, " "));
        keys.add(new Key(CHAR, "."));
        keys.add(new Key(ENTER, "↵"));
        layout(getWidth());
    }

    @Override
    protected void onSizeChanged(int w, int h, int ow, int oh) {
        layout(w);
    }

    private void layout(int w) {
        if (w == 0) return;
        float side = 5 * dp, cell = (w - 2 * side) / 10f, top = 8 * dp;
        int i = 0;
        for (int row = 0; row < 2; row++) {
            for (int k = 0; k < 10; k++) place(keys.get(i++), side + k * cell, cell, top + row * rowH);
        }
        float px = side;
        if (!signs) { // maj, 7 lettres, effacer
            place(keys.get(i++), px, 1.5f * cell, top + 2 * rowH);
            px += 1.5f * cell;
        }
        float wide = signs ? 8.5f * cell / 7f : cell;
        for (int k = 0; k < 7; k++, px += wide) place(keys.get(i++), px, wide, top + 2 * rowH);
        place(keys.get(i++), px, 1.5f * cell, top + 2 * rowH);
        px = side;
        for (float n : new float[]{1.4f, 1.1f, 1f, 4f, 1f, 1.5f}) {
            place(keys.get(i++), px, n * cell, top + 3 * rowH);
            px += n * cell;
        }
    }

    private void place(Key k, float l, float w, float t) {
        k.r.set(l, t, l + w, t + rowH);
    }

    /** La touche sous le doigt : celle dont la case contient le point, sans zone morte aux bords. */
    private Key at(float px, float py) {
        px = Math.max(6 * dp, Math.min(getWidth() - 6 * dp, px));
        py = Math.max(9 * dp, Math.min(getHeight() - 9 * dp, py));
        for (Key k : keys) if (k.r.contains(px, py)) return k;
        return null;
    }

    private String shown(Key k) {
        return k.type == CHAR && (shift || lock) ? up(k.text) : k.text;
    }

    private static String up(String s) {
        return s.toUpperCase(java.util.Locale.FRENCH);
    }

    // ------------------------------------------------------------ saisie

    private void type(String s) {
        Editable t = field.getText();
        int a = field.getSelectionStart(), b = field.getSelectionEnd();
        if (a < 0 || b < 0) a = b = t.length();
        t.replace(Math.min(a, b), Math.max(a, b), s);
        boolean was = shift;
        shift = false;
        if (was || t.length() == 0) autoShift();
    }

    private void erase() {
        Editable t = field.getText();
        int a = field.getSelectionStart(), b = field.getSelectionEnd();
        if (a < 0 || b < 0) a = b = t.length();
        if (a != b) t.delete(Math.min(a, b), Math.max(a, b));
        else if (a > 0) t.delete(Character.offsetByCodePoints(t, a, -1), a);
        autoShift();
    }

    /** Majuscule d'office en début de nom, si le champ la demande. */
    private void autoShift() {
        if ((field.getInputType() & InputType.TYPE_TEXT_FLAG_CAP_SENTENCES) != 0) {
            shift = field.getText().length() == 0;
            shiftAt = 0;
        }
    }

    private void moveCursor(int step) {
        int at = Math.max(0, Math.min(field.getText().length(), field.getSelectionEnd() + step));
        if (at == field.getSelectionEnd()) return;
        field.setSelection(at);
        Haptics.play(this, HapticFeedbackConstants.CLOCK_TICK);
    }

    /** La touche est validée. */
    private void fire(Key k) {
        switch (k.type) {
            case CHAR:
                type(shown(k));
                break;
            case SPACE:
                type(" ");
                break;
            case SHIFT: {
                long now = SystemClock.uptimeMillis();
                if (lock) lock = shift = false;
                else if (shift && shiftAt > 0 && now - shiftAt < 350) lock = true; // deux touches vives : verrouillée
                else shift = !shift;
                shiftAt = now;
                break;
            }
            case PAGE:
                signs = !signs;
                build();
                wave(getWidth() * 0.1f, getHeight() * 0.85f);
                break;
            case ENTER:
                host.onEnter();
                break;
            case SYSTEM:
                host.onSystem();
                break;
            default:
                break; // effacer : déjà fait à l'appui
        }
    }

    /**
     * Ce que la recherche attend : {@code letters} mènent à un résultat (null = tout permis),
     * {@code next} est la suite de la première appli (0 = aucune), de couleur {@code color}.
     */
    void guide(String letters, char next, int color) {
        likely = letters;
        if (next != lead) leadAt = SystemClock.uptimeMillis();
        lead = next;
        leadColor = color;
        glass.tint(color);
        invalidate();
    }

    // ------------------------------------------------------------ doigts

    private final Runnable repeat = new Runnable() {
        @Override
        public void run() {
            if (held == null || held.type != BACK || field.getText().length() == 0) return;
            erase();
            Haptics.play(Keys.this, HapticFeedbackConstants.CLOCK_TICK);
            wave(held.r.centerX(), held.r.centerY());
            postDelayed(this, 55);
        }
    };

    private final Runnable open = this::openMore;

    private void openMore() {
        if (held == null || held.type != CHAR) return;
        for (String m : MORE) {
            if (m.charAt(0) != held.text.charAt(0)) continue;
            more = m.substring(1);
            float w = 40 * dp, total = w * more.length() + 12 * dp;
            float l = Math.max(6 * dp, Math.min(getWidth() - total - 6 * dp, held.r.centerX() - w / 2 - 6 * dp));
            moreBox.set(l, held.r.top - 58 * dp, l + total, held.r.top - 6 * dp);
            pickMore();
            Haptics.play(this, HapticFeedbackConstants.LONG_PRESS);
            invalidate();
            return;
        }
    }

    private void pickMore() {
        int i = (int) Math.floor((x - moreBox.left - 6 * dp) / (40 * dp));
        i = Math.max(0, Math.min(more.length() - 1, i));
        if (i != morePick) Haptics.play(this, HapticFeedbackConstants.CLOCK_TICK);
        morePick = i;
    }

    private void press(Key k) {
        held = k;
        k.downAt = SystemClock.uptimeMillis();
        k.upAt = 0;
        removeCallbacks(open);
        removeCallbacks(repeat);
        if (k.type == BACK) {
            erase();
            postDelayed(repeat, 380);
        } else if (k.type == CHAR) {
            postDelayed(open, 340);
        }
    }

    private void letGo(boolean commit) {
        removeCallbacks(open);
        removeCallbacks(repeat);
        Key k = held;
        held = null;
        pointer = -1;
        String extra = more;
        more = null;
        if (k == null) return;
        k.upAt = SystemClock.uptimeMillis();
        invalidate();
        if (!commit || moved) return;
        if (extra != null) type(shift || lock ? up(extra.substring(morePick, morePick + 1))
                : extra.substring(morePick, morePick + 1));
        else fire(k);
    }

    @SuppressLint("ClickableViewAccessibility")
    @Override
    public boolean onTouchEvent(MotionEvent e) {
        int i = e.getActionIndex();
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_POINTER_DOWN:
                letGo(true); // frappe rapide : le doigt suivant valide la touche précédente
                // fall through
            case MotionEvent.ACTION_DOWN: {
                x = downX = e.getX(i);
                y = e.getY(i);
                moved = sliding = false;
                Key k = at(x, y);
                if (k == null) return true;
                pointer = e.getPointerId(i);
                press(k);
                wave(x, y);
                trail.clear();
                Haptics.play(this, HapticFeedbackConstants.CLOCK_TICK);
                invalidate();
                return true;
            }
            case MotionEvent.ACTION_MOVE: {
                int p = e.findPointerIndex(pointer);
                if (p < 0 || held == null) return true;
                x = e.getX(p);
                y = e.getY(p);
                trail.add(x, y);
                if (more != null) {
                    pickMore();
                } else if (held.type == SPACE) { // glisser sur la barre d'espace déplace le curseur
                    float step = 13 * dp;
                    if (!moved && Math.abs(x - downX) > 22 * dp) moved = true;
                    if (moved) while (Math.abs(x - downX) >= step) {
                        int s = x > downX ? 1 : -1;
                        moveCursor(s);
                        downX += s * step;
                    }
                } else if (held.type == CHAR) { // le doigt glisse : la touche visée change
                    Key k = at(x, y);
                    if (k != null && k != held && k.type == CHAR
                            && !(x > held.r.left - 5 * dp && x < held.r.right + 5 * dp
                            && y > held.r.top - 7 * dp && y < held.r.bottom + 7 * dp)) {
                        held.upAt = SystemClock.uptimeMillis();
                        sliding = true;
                        press(k);
                        Haptics.play(this, HapticFeedbackConstants.CLOCK_TICK);
                    }
                }
                invalidate();
                return true;
            }
            case MotionEvent.ACTION_POINTER_UP:
                if (e.getPointerId(i) == pointer) letGo(true);
                return true;
            case MotionEvent.ACTION_UP:
                if (pointer != -1) letGo(true);
                return true;
            case MotionEvent.ACTION_CANCEL:
                letGo(false);
                return true;
            default:
                return true;
        }
    }

    @Override
    protected void onDetachedFromWindow() {
        letGo(false);
        super.onDetachedFromWindow();
    }

    // ------------------------------------------------------------ dessin

    private void wave(float wx, float wy) {
        glass.ripple(wx, wy);
        waveX[waveHead] = wx;
        waveY[waveHead] = wy;
        waveAt[waveHead] = SystemClock.uptimeMillis();
        waveHead = (waveHead + 1) % waveAt.length;
    }

    @Override
    protected void onDraw(Canvas c) {
        int w = getWidth(), h = getHeight();
        long now = SystemClock.uptimeMillis();
        float f = store.speedFactor();
        boolean anim = f != 0f;
        // Le verre du panneau, prolongé sous ses touches.
        float cr = rounded ? corner : 0f;
        r.set(0, 0, w, h);
        shape.reset();
        shape.addRoundRect(r, new float[]{cr, cr, cr, cr, 0, 0, 0, 0}, Path.Direction.CW);
        fill.setColor(Sheet.CARD);
        c.drawPath(shape, fill);
        shine.begin(c, store, w, h, bornAt, 0.6f);
        if (live) glass.back(c, shape, 0, 0, w, h, 0.75f, f);
        for (Key k : keys) if (k != held) drawKey(c, k, now, f);
        if (held != null) drawKey(c, held, now, f); // par-dessus ses voisines
        shine.end(c, 0.7f);
        if (live) {
            float in = 1.2f * dp;
            r.set(in, in, w - in, h - in);
            shape.reset();
            shape.addRoundRect(r, new float[]{cr, cr, cr, cr, 0, 0, 0, 0}, Path.Direction.CW);
            glass.rim(c, shape, w / 2f, h / 2f, 0.6f);
        }
        boolean light = trail.draw(c, dp, glass.color(), anim && (sliding || moved || more != null));
        if (more != null) drawMore(c);
        else if (held != null && held.type == CHAR) drawDrop(c, held, now, anim);
        if (live || light || anim && busy(now)) postInvalidateOnAnimation();
    }

    /** Sans les lumières permanentes : ne redessiner que pendant une animation. */
    private boolean busy(long now) {
        if (now - bornAt < 900) return true;
        for (long t : waveAt) if (now - t < 600) return true;
        for (Key k : keys) if (now - k.downAt < 300 || now - k.upAt < 420) return true;
        return now - leadAt < 400;
    }

    private void drawKey(Canvas c, Key k, long now, float f) {
        float kx = k.r.centerX(), ky = k.r.centerY(), scale = 1f, alpha = 1f, heat = 0f;
        if (f != 0f) {
            // Arrivée : les touches montent en vague, du centre vers les bords.
            float d = Math.abs(kx - getWidth() / 2f) / Math.max(1f, getWidth() / 2f) + k.r.top / Math.max(1f, getHeight());
            float t = (now - bornAt - 70 * f - 130 * d * f) / (Fx.OPEN_MS * f);
            if (t < 1f) {
                t = Math.max(0f, t);
                float q = t - 1f, back = 1f + q * q * (2.6f * q + 1.6f);
                scale = 0.5f + 0.5f * back;
                alpha = t;
                ky += 34 * dp * (1f - back);
            }
            // Ondes de frappe : le front de lumière soulève les touches qu'il traverse.
            for (int i = 0; i < waveAt.length; i++) {
                float a = (now - waveAt[i]) / (560f * f);
                if (waveAt[i] == 0 || a >= 1f) continue;
                float dx = kx - waveX[i], dy = ky - waveY[i], dist = (float) Math.hypot(dx, dy);
                float near = Math.max(0f, 1f - Math.abs(dist - Fx.easeOut(a) * 210 * dp) / (46 * dp)) * (1f - a);
                heat = Math.max(heat, 0.55f * near);
                if (dist > 1f) {
                    kx += dx / dist * 5 * dp * near;
                    ky += dy / dist * 5 * dp * near;
                }
            }
        }
        float on = k == held ? 1f : f == 0f || k.upAt == 0 ? 0f : Math.max(0f, 1f - (now - k.upAt) / 380f);
        if (k == held) scale *= 0.93f;
        else if (on > 0f) scale *= 1f + 0.05f * (float) Math.sin(on * Math.PI);

        boolean strong = k.type == ENTER, special = k.type != CHAR && k.type != SPACE;
        boolean active = k.type == SHIFT && (shift || lock);
        char ch = k.type == CHAR ? k.text.charAt(0) : 0;
        boolean leads = ch != 0 && ch == lead && !signs;
        if (likely != null && ch != 0 && Character.isLetter(ch) && likely.indexOf(ch) < 0) alpha *= 0.38f;

        float hw = (k.r.width() / 2f - 2.6f * dp) * scale, hh = (k.r.height() / 2f - 3.4f * dp) * scale, rad = 11 * dp;
        int tone = glass.color();
        int base = strong || active ? tone : special ? Tools.blend(Sheet.FIELD | 0xFF000000, Sheet.CARD | 0xFF000000, 0.45f)
                : Sheet.FIELD;
        float hot = Math.min(1f, on * 0.75f + heat);
        r.set(kx - hw, ky - hh, kx + hw, ky + hh);
        fill.setColor(Tools.withAlpha(Tools.blend(base | 0xFF000000, tone, hot), (int) ((strong || active ? 235 : 200) * alpha)));
        c.drawRoundRect(r, rad, rad, fill);
        line.setStrokeWidth(Math.max(1f, 0.8f * dp));
        line.setColor(Tools.withAlpha(Tools.blend(0xFFFFFFFF, tone, 0.4f * hot), (int) ((26 + 150 * hot) * alpha)));
        c.drawRoundRect(r, rad, rad, line);
        if (leads) { // la suite de la première appli : un contour à sa couleur, qui bat doucement
            float p = Math.min(1f, (now - leadAt) / 300f), beat = live ? 0.75f + 0.25f * (float) Math.sin(now / 260.0) : 1f;
            line.setStrokeWidth(1.8f * dp);
            line.setColor(Tools.withAlpha(leadColor, (int) (240 * p * beat * alpha)));
            c.drawRoundRect(r, rad, rad, line);
            fill.setColor(Tools.withAlpha(leadColor, (int) (60 * p * beat * alpha)));
            c.drawRoundRect(r, rad, rad, fill);
        }
        int ink = strong || active || hot > 0.55f ? onColor(tone) : special ? Sheet.MUTED : Sheet.TEXT;
        drawLabel(c, k, kx, ky, scale, Tools.withAlpha(ink, (int) (255 * alpha)));
    }

    /** Encre lisible sur une couleur. */
    private static int onColor(int c) {
        return 0.3f * Color.red(c) + 0.59f * Color.green(c) + 0.11f * Color.blue(c) > 130 ? 0xFF111320 : 0xFFFFFFFF;
    }

    private void drawLabel(Canvas c, Key k, float kx, float ky, float scale, int ink) {
        line.setColor(ink);
        line.setStrokeWidth(1.9f * dp);
        line.setStrokeCap(Paint.Cap.ROUND);
        line.setStrokeJoin(Paint.Join.ROUND);
        float u = 7.5f * dp * scale;
        drop.reset();
        switch (k.type) { // symboles dessinés : les mêmes sur tous les téléphones
            case SHIFT:
                drop.moveTo(kx, ky - u);
                drop.lineTo(kx + u, ky + u * 0.1f);
                drop.lineTo(kx + u * 0.45f, ky + u * 0.1f);
                drop.lineTo(kx + u * 0.45f, ky + u * 0.8f);
                drop.lineTo(kx - u * 0.45f, ky + u * 0.8f);
                drop.lineTo(kx - u * 0.45f, ky + u * 0.1f);
                drop.lineTo(kx - u, ky + u * 0.1f);
                drop.close();
                c.drawPath(drop, line);
                if (lock) c.drawLine(kx - u * 0.6f, ky + u * 1.3f, kx + u * 0.6f, ky + u * 1.3f, line);
                break;
            case BACK:
                drop.moveTo(kx - u * 1.3f, ky);
                drop.lineTo(kx - u * 0.5f, ky - u * 0.8f);
                drop.lineTo(kx + u * 1.2f, ky - u * 0.8f);
                drop.lineTo(kx + u * 1.2f, ky + u * 0.8f);
                drop.lineTo(kx - u * 0.5f, ky + u * 0.8f);
                drop.close();
                c.drawPath(drop, line);
                c.drawLine(kx, ky - u * 0.3f, kx + u * 0.6f, ky + u * 0.3f, line);
                c.drawLine(kx, ky + u * 0.3f, kx + u * 0.6f, ky - u * 0.3f, line);
                break;
            case ENTER: // une loupe dans la recherche, une coche ailleurs
                if (search()) {
                    c.drawCircle(kx - u * 0.2f, ky - u * 0.2f, u * 0.75f, line);
                    c.drawLine(kx + u * 0.38f, ky + u * 0.38f, kx + u, ky + u, line);
                } else {
                    c.drawLine(kx - u * 0.9f, ky, kx - u * 0.2f, ky + u * 0.7f, line);
                    c.drawLine(kx - u * 0.2f, ky + u * 0.7f, kx + u, ky - u * 0.7f, line);
                }
                break;
            case SYSTEM:
                r.set(kx - u * 1.2f, ky - u * 0.75f, kx + u * 1.2f, ky + u * 0.75f);
                c.drawRoundRect(r, 3 * dp, 3 * dp, line);
                for (int i = -1; i <= 1; i++) c.drawPoint(kx + i * u * 0.6f, ky - u * 0.2f, line);
                c.drawLine(kx - u * 0.5f, ky + u * 0.32f, kx + u * 0.5f, ky + u * 0.32f, line);
                break;
            case SPACE:
                c.drawLine(kx - 22 * dp, ky + 4 * dp, kx + 22 * dp, ky + 4 * dp, line);
                break;
            default:
                boolean small = k.type == PAGE;
                text.setColor(ink);
                text.setTypeface(Typeface.create(small ? "sans-serif-medium" : "sans-serif", Typeface.NORMAL));
                text.setTextSize((small ? 14 : 21) * dp * scale);
                c.drawText(shown(k), kx, ky + (small ? 5 : 7.2f) * dp * scale, text);
                break;
        }
    }

    private boolean search() {
        return (field.getImeOptions() & EditorInfo.IME_MASK_ACTION) == EditorInfo.IME_ACTION_GO;
    }

    /** La lettre en grand dans une goutte de verre, au-dessus du doigt. */
    private void drawDrop(Canvas c, Key k, long now, boolean anim) {
        float t = anim ? Math.min(1f, (now - k.downAt) / 130f) : 1f, q = t - 1f;
        float s = 1f + q * q * (2.7f * q + 1.7f);
        float half = 25 * dp * s, cx = Math.max(half + 3 * dp, Math.min(getWidth() - half - 3 * dp, k.r.centerX()));
        float cy = k.r.top - 24 * dp * s;
        int tone = glass.color();
        // La goutte tient à sa touche par un col qui s'étire.
        drop.reset();
        drop.moveTo(k.r.centerX() - 12 * dp, k.r.top + 6 * dp);
        drop.quadTo(cx - 9 * dp, k.r.top - 4 * dp, cx - half * 0.85f, cy + half * 0.55f);
        drop.lineTo(cx + half * 0.85f, cy + half * 0.55f);
        drop.quadTo(cx + 9 * dp, k.r.top - 4 * dp, k.r.centerX() + 12 * dp, k.r.top + 6 * dp);
        drop.close();
        fill.setColor(tone);
        c.drawPath(drop, fill);
        c.drawCircle(cx, cy, half, fill);
        line.setStrokeWidth(1.2f * dp);
        line.setColor(0x66FFFFFF);
        c.drawCircle(cx, cy, half - dp, line);
        text.setColor(onColor(tone));
        text.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        text.setTextSize(28 * dp * s);
        c.drawText(shown(k), cx, cy + 10 * dp * s, text);
    }

    private void drawMore(Canvas c) {
        int tone = glass.color();
        fill.setColor(0xF01B1D26);
        c.drawRoundRect(moreBox, 18 * dp, 18 * dp, fill);
        line.setStrokeWidth(1.2f * dp);
        line.setColor(Tools.withAlpha(tone, 200));
        c.drawRoundRect(moreBox, 18 * dp, 18 * dp, line);
        text.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        for (int i = 0; i < more.length(); i++) {
            float mx = moreBox.left + 6 * dp + (i + 0.5f) * 40 * dp, my = moreBox.centerY();
            boolean on = i == morePick;
            if (on) {
                fill.setColor(tone);
                c.drawCircle(mx, my, 20 * dp, fill);
            }
            text.setColor(on ? onColor(tone) : 0xFFF2F3F7);
            text.setTextSize((on ? 25 : 21) * dp);
            String m = more.substring(i, i + 1);
            c.drawText(shift || lock ? up(m) : m, mx, my + 8 * dp, text);
        }
    }
}

package app.clavier;

import android.content.Context;
import android.content.res.Configuration;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.media.AudioManager;
import android.os.Build;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.view.MotionEvent;
import android.view.View;

import java.util.ArrayList;
import java.util.List;

/** La vue du clavier : barre de suggestions + touches, dessin et gestes. */
public final class ClavierView extends View {

    public static final int PASTE = -15, SWITCH_IME = -16, EMOJI = -17;

    public interface Listener {
        void onKey(Disposition.Key k, float x, float y);
        void onText(String s);
        void onSwipe(float[] pts, int count);
        boolean onLongPress(Disposition.Key k);
        void onCursor(int delta);
        void onDeleteWords(int n);
        void onSuggestion(int i);
        void onTool(int code);
        void onStopDictation();
    }

    private Listener listener;
    private Disposition disp;
    private Prefs prefs;
    private final float dp;

    // couleurs
    private int cBg, cKey, cKeySpecial, cKeyPressed, cText, cTextDim, cAccent, cStrip, cTrail, cShadow;
    private final Paint pKey = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pText = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pTrail = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF rf = new RectF();
    private final Path path = new Path();

    // géométrie
    private float stripH, rowH, areaX, areaW, keyW = 1, keyH = 1;
    private int shift;
    private String enterLabel = "⏎", spaceLabel = "Français";

    // barre du haut
    private List<String> sugg = new ArrayList<>();
    private int suggBold = -1;
    private String stripMsg;
    private long stripMsgUntil;
    private static final int[] TOOLS = {Disposition.SETTINGS, Disposition.ONEHAND, Disposition.T9, PASTE, SWITCH_IME};
    private static final String[] TOOL_L = {"⚙", "✋", "T9", "📋", "🌐"};

    // gestes
    private static final int M_NONE = 0, M_PRESS = 1, M_SWIPE = 2, M_POPUP = 3, M_CURSOR = 4, M_DELW = 5, M_STRIP = 6, M_DONE = 7, M_PANEL = 8;
    private int mode, activeId = -1;
    private Disposition.Key downKey;
    private float downX, downY, cursorRef;
    private boolean repeating;
    private float[] trail = new float[512];
    private int trailN;
    private String[] popAlts;
    private float popX, popY, popCell;
    private int popSel;
    private int delWords;

    // dictée
    private boolean dictating;
    private float rms;
    private String dictText = "";

    private Vibrator vib;
    private AudioManager audio;

    private final Runnable longPress = this::onLongPressTimer;
    private final Runnable repeat = new Runnable() {
        @Override public void run() {
            if (mode == M_PRESS && downKey != null && downKey.code == Disposition.DEL) {
                listener.onKey(downKey, downX, downY);
                postDelayed(this, 45);
            }
        }
    };

    public ClavierView(Context c) {
        super(c);
        dp = c.getResources().getDisplayMetrics().density;
        vib = (Vibrator) c.getSystemService(Context.VIBRATOR_SERVICE);
        audio = (AudioManager) c.getSystemService(Context.AUDIO_SERVICE);
        pTrail.setStyle(Paint.Style.STROKE);
        pTrail.setStrokeCap(Paint.Cap.ROUND);
        pTrail.setStrokeJoin(Paint.Join.ROUND);
        pText.setTextAlign(Paint.Align.CENTER);
    }

    public void setListener(Listener l) { listener = l; }

    public void configure(Prefs p, Disposition d) {
        prefs = p;
        disp = d;
        applyTheme();
        requestLayout();
        layoutKeys();
        invalidate();
    }

    public Disposition disposition() { return disp; }

    public void setShift(int s) { if (s != shift) { shift = s; invalidate(); } }
    public void setEnterLabel(String s) { enterLabel = s; invalidate(); }
    public void setSpaceLabel(String s) { spaceLabel = s; invalidate(); }

    public void setSuggestions(List<String> s, int bold) {
        sugg = s == null ? new ArrayList<>() : s;
        suggBold = bold;
        invalidate();
    }

    public void message(String m, int ms) {
        stripMsg = m;
        stripMsgUntil = System.currentTimeMillis() + ms;
        invalidate();
        postDelayed(this::invalidate, ms + 20);
    }

    public void setDictation(boolean on, String text) {
        dictating = on;
        dictText = text == null ? "" : text;
        invalidate();
    }

    public void setRms(float r) { rms = r; if (dictating) invalidate(); }

    // ---------------------------------------------------------------- thème

    private void applyTheme() {
        String t = prefs.theme;
        if (t.equals("auto")) {
            int night = getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK;
            t = night == Configuration.UI_MODE_NIGHT_YES ? "sombre" : "clair";
        }
        switch (t) {
            case "clair":
                cBg = 0xFFE4E7EC; cKey = 0xFFFFFFFF; cKeySpecial = 0xFFC9CED6; cKeyPressed = 0xFFB4BBC6;
                cText = 0xFF1B1F24; cTextDim = 0xFF6B7280; cAccent = 0xFF2563EB; cStrip = 0xFFE4E7EC; cShadow = 0x33000000;
                break;
            case "noir":
                cBg = 0xFF000000; cKey = 0xFF161616; cKeySpecial = 0xFF0C0C0C; cKeyPressed = 0xFF333333;
                cText = 0xFFEDEDED; cTextDim = 0xFF8A8A8A; cAccent = 0xFF60A5FA; cStrip = 0xFF000000; cShadow = 0x00000000;
                break;
            default:
                cBg = 0xFF1E2127; cKey = 0xFF3A3F47; cKeySpecial = 0xFF2B2F36; cKeyPressed = 0xFF575E69;
                cText = 0xFFF2F4F7; cTextDim = 0xFF9AA3AF; cAccent = 0xFF60A5FA; cStrip = 0xFF1E2127; cShadow = 0x55000000;
        }
        cTrail = (cAccent & 0x00FFFFFF) | 0xCC000000;
    }

    // ---------------------------------------------------------------- géométrie

    @Override
    protected void onMeasure(int wSpec, int hSpec) {
        int w = MeasureSpec.getSize(wSpec);
        stripH = 42 * dp;
        rowH = (prefs == null ? 54 : prefs.keyHeight) * dp;
        int rows = disp == null ? 4 : disp.rows.size();
        float extra = disp != null && disp.rowUnits == 4 ? rowH * 0.15f * rows : 0; // T9 et pavé : touches plus hautes
        int h = (int) (stripH + rows * rowH + extra + (prefs == null ? 0 : prefs.bottomPad) * dp);
        setMeasuredDimension(w, h);
    }

    @Override
    protected void onSizeChanged(int w, int h, int ow, int oh) {
        layoutKeys();
    }

    private void layoutKeys() {
        if (disp == null || getWidth() == 0) return;
        float W = getWidth();
        boolean one = prefs.oneHand || disp.name.equals("t9");
        areaW = one ? W * prefs.oneHandWidth / 100f : W;
        areaX = one && prefs.oneHandRight ? W - areaW : 0;
        if (!one) areaX = 0;
        float rh = rowH * (disp.rowUnits == 4 ? 1.15f : 1f);
        float unit = areaW / disp.rowUnits;
        float y = stripH;
        for (List<Disposition.Key> row : disp.rows) {
            float sum = 0;
            for (Disposition.Key k : row) sum += k.units;
            float x = areaX + (disp.rowUnits - sum) / 2 * unit;
            for (Disposition.Key k : row) {
                k.x = x; k.y = y; k.w = k.units * unit; k.h = rh;
                x += k.w;
            }
            y += rh;
        }
        keyW = unit;
        keyH = rh;
    }

    public float keyW() { return keyW; }
    public float keyH() { return keyH; }

    /** Centres des lettres a-z en unités de touche. */
    public float[][] centers() {
        float[][] c = new float[26][2];
        for (float[] x : c) { x[0] = Float.NaN; x[1] = Float.NaN; }
        if (disp == null) return c;
        for (List<Disposition.Key> row : disp.rows)
            for (Disposition.Key k : row) {
                if (k.code >= 'a' && k.code <= 'z' && k.label.length() == 1) {
                    c[k.code - 'a'][0] = k.cx() / keyW;
                    c[k.code - 'a'][1] = k.cy() / keyH;
                }
            }
        return c;
    }

    private Disposition.Key keyAt(float x, float y) {
        if (disp == null) return null;
        Disposition.Key best = null;
        float bd = Float.MAX_VALUE;
        int nr = disp.rows.size();
        List<Disposition.Key> target = disp.rows.get(nr - 1);
        for (int ri = 0; ri < nr; ri++) {
            List<Disposition.Key> row = disp.rows.get(ri);
            if (row.isEmpty()) continue;
            Disposition.Key f = row.get(0);
            if (y < f.y + f.h) { target = row; break; }
        }
        {
            List<Disposition.Key> row = target;
            for (Disposition.Key k : row) {
                if (k.code == 0 && k.label.isEmpty()) continue;
                float dx = x < k.x ? k.x - x : (x > k.x + k.w ? x - k.x - k.w : 0);
                if (dx < bd) { bd = dx; best = k; }
            }
        }
        return best;
    }

    // ---------------------------------------------------------------- dessin

    @Override
    protected void onDraw(Canvas c) {
        if (disp == null) return;
        c.drawColor(cBg);
        drawStrip(c);
        float r = 7 * dp, g = 3 * dp;
        boolean caps = shift > 0;
        for (List<Disposition.Key> row : disp.rows) {
            for (Disposition.Key k : row) {
                if (k.code == 0 && k.label.isEmpty()) continue;
                boolean pressed = (mode == M_PRESS || mode == M_POPUP || mode == M_CURSOR || mode == M_DELW) && k == downKey;
                int col = pressed ? cKeyPressed : (k.special ? cKeySpecial : cKey);
                if (k.code == Disposition.SHIFT && shift == 2) col = cAccent;
                if (k.code == Disposition.ENTER) col = pressed ? cKeyPressed : cAccent;
                rf.set(k.x + g, k.y + g, k.x + k.w - g, k.y + k.h - g);
                if (cShadow != 0) {
                    pKey.setColor(cShadow);
                    rf.offset(0, 1.2f * dp);
                    c.drawRoundRect(rf, r, r, pKey);
                    rf.offset(0, -1.2f * dp);
                }
                pKey.setColor(col);
                c.drawRoundRect(rf, r, r, pKey);
                drawLabel(c, k, caps);
            }
        }
        if (prefs.oneHand || disp.name.equals("t9")) drawPanel(c);
        if (mode == M_SWIPE && prefs.trail && trailN > 1) drawTrail(c);
        if (mode == M_PRESS && prefs.preview && downKey != null && !downKey.special && downKey.code != ' ' && disp.rowUnits == 10) drawPreview(c, downKey, caps);
        if (mode == M_POPUP) drawPopup(c);
        if (dictating) drawDictation(c);
    }

    private void drawLabel(Canvas c, Disposition.Key k, boolean caps) {
        String l = k.label;
        int color = k.code == Disposition.ENTER || (k.code == Disposition.SHIFT && shift == 2) ? 0xFFFFFFFF : cText;
        float size;
        if (k.code == Disposition.ENTER) { l = enterLabel; size = enterLabel.length() > 2 ? 0.27f : 0.40f; }
        else if (k.code == ' ') {
            l = disp.rowUnits == 4 ? "␣" : spaceLabel;
            size = disp.rowUnits == 4 ? 0.42f : 0.26f;
            if (disp.rowUnits != 4) color = cTextDim;
        } else if (k.code == Disposition.SHIFT) { l = shift == 2 ? "⇪" : "⇧"; size = 0.46f; if (shift == 1) color = cAccent; }
        else if (k.isLetter() && l.length() == 1) { if (caps) l = l.toUpperCase(); size = 0.44f; }
        else if (l.length() > 3) size = 0.27f;
        else if (l.length() > 1) size = disp.rowUnits == 4 ? 0.34f : 0.30f;
        else size = 0.42f;
        pText.setColor(color);
        pText.setTextSize(k.h * size);
        pText.setTypeface(k.special ? Typeface.DEFAULT : Typeface.DEFAULT);
        float y = k.cy() - (pText.descent() + pText.ascent()) / 2;
        if (disp.rowUnits == 4 && k.hint != null && k.code != ' ') {
            // T9 : chiffre en gros, lettres dessous
            pText.setTextSize(k.h * 0.22f);
            pText.setColor(cTextDim);
            c.drawText(k.hint, k.cx(), k.y + k.h * 0.30f, pText);
            pText.setTextSize(k.h * 0.36f);
            pText.setColor(color);
            String s = caps && k.code != Disposition.T9_PUNCT ? l.toUpperCase() : l;
            c.drawText(s, k.cx(), k.y + k.h * 0.70f, pText);
            return;
        }
        c.drawText(l, k.cx(), y, pText);
        if (k.hint != null && prefs.digitHints) {
            pText.setTextSize(k.h * 0.20f);
            pText.setColor(cTextDim);
            c.drawText(k.hint, k.x + k.w - 9 * dp, k.y + 15 * dp, pText);
        }
    }

    private void drawStrip(Canvas c) {
        pKey.setColor(cStrip);
        c.drawRect(0, 0, getWidth(), stripH, pKey);
        float W = getWidth();
        String msg = null;
        if (mode == M_DELW) msg = "⌫  " + delWords + (delWords > 1 ? " mots" : " mot");
        else if (dictating) msg = dictText.isEmpty() ? "🎤 Parlez… (touchez pour arrêter)" : "🎤 " + dictText;
        else if (stripMsg != null && System.currentTimeMillis() < stripMsgUntil) msg = stripMsg;
        float ty = stripH / 2;
        if (msg != null) {
            pText.setTextSize(15 * dp);
            pText.setColor(cText);
            pText.setTypeface(Typeface.DEFAULT);
            String m = ellipsize(msg, W - 24 * dp);
            c.drawText(m, W / 2, ty - (pText.descent() + pText.ascent()) / 2, pText);
            return;
        }
        if (sugg.isEmpty()) {
            float cw = W / TOOLS.length;
            for (int i = 0; i < TOOLS.length; i++) {
                boolean on = (TOOLS[i] == Disposition.ONEHAND && prefs.oneHand) || (TOOLS[i] == Disposition.T9 && disp.name.equals("t9"));
                pText.setTextSize((TOOL_L[i].equals("T9") ? 15 : 18) * dp);
                pText.setTypeface(Typeface.DEFAULT_BOLD);
                pText.setColor(on ? cAccent : cTextDim);
                c.drawText(TOOL_L[i], cw * i + cw / 2, ty - (pText.descent() + pText.ascent()) / 2, pText);
            }
            return;
        }
        int n = Math.min(3, sugg.size());
        float cw = W / 3;
        for (int i = 0; i < n; i++) {
            int slot = n == 1 ? 1 : (n == 2 ? i * 2 : i);
            if (n == 2) slot = i == 0 ? 1 : 2;
            String s = sugg.get(i);
            boolean bold = i == suggBold;
            pText.setTypeface(bold ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
            pText.setTextSize(16.5f * dp);
            pText.setColor(bold ? cText : cTextDim);
            String e = ellipsize(s, cw - 10 * dp);
            c.drawText(e, cw * slot + cw / 2, ty - (pText.descent() + pText.ascent()) / 2, pText);
            if (slot > 0) {
                pKey.setColor(cTextDim & 0x40FFFFFF);
                c.drawRect(cw * slot, stripH * 0.28f, cw * slot + dp, stripH * 0.72f, pKey);
            }
        }
    }

    /** Position (0, 1, 2) de la suggestion i dans la barre. */
    private int slotToIndex(int slot) {
        int n = Math.min(3, sugg.size());
        for (int i = 0; i < n; i++) {
            int s = n == 1 ? 1 : (n == 2 ? (i == 0 ? 1 : 2) : i);
            if (s == slot) return i;
        }
        return -1;
    }

    private String ellipsize(String s, float max) {
        if (pText.measureText(s) <= max) return s;
        while (s.length() > 1 && pText.measureText(s + "…") > max) s = s.substring(1);
        return "…" + s;
    }

    private void drawPanel(Canvas c) {
        float W = getWidth();
        float px = prefs.oneHandRight ? 0 : areaX + areaW;
        float pw = W - areaW;
        if (pw < 10 * dp) return;
        float top = stripH, bottom = getHeight();
        float mid = (top + bottom) / 2;
        pText.setColor(cTextDim);
        pText.setTypeface(Typeface.DEFAULT);
        pText.setTextSize(Math.min(pw * 0.5f, 26 * dp));
        c.drawText(prefs.oneHandRight ? "◀" : "▶", px + pw / 2, (top + mid) / 2 + pText.getTextSize() / 3, pText);
        c.drawText("⤢", px + pw / 2, (mid + bottom) / 2 + pText.getTextSize() / 3, pText);
    }

    private void drawTrail(Canvas c) {
        int start = Math.max(0, trailN - 90);
        float base = 7 * dp;
        for (int i = start + 1; i < trailN; i++) {
            float t = (float) (i - start) / (trailN - start);
            pTrail.setColor(cTrail);
            pTrail.setAlpha((int) (40 + 180 * t));
            pTrail.setStrokeWidth(base * (0.35f + 0.65f * t));
            c.drawLine(trail[2 * i - 2], trail[2 * i - 1], trail[2 * i], trail[2 * i + 1], pTrail);
        }
    }

    private void drawPreview(Canvas c, Disposition.Key k, boolean caps) {
        float w = k.w * 1.25f, h = k.h * 1.15f;
        float x = k.cx() - w / 2, y = k.y - h - 2 * dp;
        if (y < 0) y = 0;
        x = Math.max(0, Math.min(getWidth() - w, x));
        rf.set(x, y, x + w, y + h);
        pKey.setColor(cKeyPressed);
        c.drawRoundRect(rf, 9 * dp, 9 * dp, pKey);
        String l = caps && k.isLetter() ? k.label.toUpperCase() : k.label;
        pText.setColor(cText);
        pText.setTypeface(Typeface.DEFAULT);
        pText.setTextSize(h * 0.55f);
        c.drawText(l, x + w / 2, y + h / 2 - (pText.descent() + pText.ascent()) / 2, pText);
    }

    private void drawPopup(Canvas c) {
        if (popAlts == null) return;
        float h = keyH * 0.95f;
        rf.set(popX, popY, popX + popCell * popAlts.length, popY + h);
        pKey.setColor(cShadow == 0 ? 0xFF222222 : cShadow);
        RectF sh = new RectF(rf);
        sh.offset(0, 2 * dp);
        c.drawRoundRect(sh, 9 * dp, 9 * dp, pKey);
        pKey.setColor(cKeySpecial == 0xFF0C0C0C ? 0xFF262626 : cKey);
        c.drawRoundRect(rf, 9 * dp, 9 * dp, pKey);
        for (int i = 0; i < popAlts.length; i++) {
            float x = popX + i * popCell;
            if (i == popSel) {
                pKey.setColor(cAccent);
                rf.set(x + 2 * dp, popY + 2 * dp, x + popCell - 2 * dp, popY + h - 2 * dp);
                c.drawRoundRect(rf, 7 * dp, 7 * dp, pKey);
            }
            String s = popAlts[i];
            if (shift > 0 && s.length() == 1 && Character.isLetter(s.charAt(0))) s = s.toUpperCase();
            pText.setColor(i == popSel ? 0xFFFFFFFF : cText);
            pText.setTypeface(Typeface.DEFAULT);
            pText.setTextSize(h * 0.45f);
            c.drawText(s, x + popCell / 2, popY + h / 2 - (pText.descent() + pText.ascent()) / 2, pText);
        }
    }

    private void drawDictation(Canvas c) {
        pKey.setColor((cBg & 0x00FFFFFF) | 0xE6000000);
        c.drawRect(0, stripH, getWidth(), getHeight(), pKey);
        float cx = getWidth() / 2f, cy = (stripH + getHeight()) / 2f;
        float lvl = Math.max(0, Math.min(1, (rms + 2) / 12f));
        float r0 = 34 * dp;
        pKey.setColor((cAccent & 0x00FFFFFF) | 0x44000000);
        c.drawCircle(cx, cy, r0 + 30 * dp * lvl, pKey);
        pKey.setColor(cAccent);
        c.drawCircle(cx, cy, r0, pKey);
        pText.setColor(0xFFFFFFFF);
        pText.setTextSize(28 * dp);
        c.drawText("🎤", cx, cy - (pText.descent() + pText.ascent()) / 2, pText);
        pText.setColor(cTextDim);
        pText.setTextSize(13 * dp);
        c.drawText("Touchez pour arrêter", cx, getHeight() - 14 * dp, pText);
    }

    // ---------------------------------------------------------------- gestes

    private void feedback() {
        if (prefs.vibrate > 0 && vib != null) {
            try {
                if (Build.VERSION.SDK_INT >= 26) vib.vibrate(VibrationEffect.createOneShot(prefs.vibrate, VibrationEffect.DEFAULT_AMPLITUDE));
            } catch (Exception ignored) {
            }
        }
        if (prefs.sound && audio != null) audio.playSoundEffect(AudioManager.FX_KEYPRESS_STANDARD, 0.4f);
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        if (disp == null || listener == null) return true;
        int action = e.getActionMasked();
        int idx = e.getActionIndex();
        if (dictating) {
            if (action == MotionEvent.ACTION_UP) {
                // la barre du haut reste utilisable pendant la dictée pour arrêter aussi
                listener.onStopDictation();
            }
            return true;
        }
        switch (action) {
            case MotionEvent.ACTION_DOWN:
            case MotionEvent.ACTION_POINTER_DOWN: {
                if (activeId != -1) {
                    if (mode == M_PRESS && !repeating) {
                        // frappe rapide à deux pouces : on valide la touche précédente tout de suite
                        removeCallbacks(longPress);
                        Disposition.Key k = downKey;
                        float x = downX, y = downY;
                        reset();
                        listener.onKey(k, x, y);
                    } else {
                        return true; // geste en cours : on ignore le second doigt
                    }
                }
                start(e.getPointerId(idx), e.getX(idx), e.getY(idx));
                break;
            }
            case MotionEvent.ACTION_MOVE: {
                int p = e.findPointerIndex(activeId);
                if (p < 0) break;
                // points historiques pour un tracé fluide
                for (int h = 0; h < e.getHistorySize(); h++) move(e.getHistoricalX(p, h), e.getHistoricalY(p, h));
                move(e.getX(p), e.getY(p));
                break;
            }
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_POINTER_UP: {
                if (e.getPointerId(idx) == activeId) up(e.getX(idx), e.getY(idx));
                break;
            }
            case MotionEvent.ACTION_CANCEL:
                reset();
                invalidate();
                break;
        }
        return true;
    }

    private void start(int id, float x, float y) {
        activeId = id;
        downX = x;
        downY = y;
        trailN = 0;
        repeating = false;
        if (y < stripH) { mode = M_STRIP; return; }
        boolean one = prefs.oneHand || disp.name.equals("t9");
        if (one && (x < areaX || x > areaX + areaW)) { mode = M_PANEL; return; }
        downKey = keyAt(x, y);
        if (downKey == null) { mode = M_NONE; return; }
        mode = M_PRESS;
        feedback();
        addTrail(x, y);
        boolean needLong = downKey.alts != null || downKey.code == ' ' || downKey.code == Disposition.SHIFT
                || downKey.code == Disposition.DEL || downKey.code == Disposition.MIC || downKey.code == Disposition.ENTER;
        if (needLong) postDelayed(longPress, downKey.code == Disposition.DEL ? 380 : prefs.longPress);
        invalidate();
    }

    private void move(float x, float y) {
        float dx = x - downX, dy = y - downY;
        float d = (float) Math.hypot(dx, dy);
        switch (mode) {
            case M_PRESS:
                if (repeating) return;
                if (downKey.code == ' ' && prefs.spaceCursor && Math.abs(dx) > 0.6f * keyW) {
                    removeCallbacks(longPress);
                    mode = M_CURSOR;
                    cursorRef = downX + Math.signum(dx) * 0.3f * keyW;
                    move(x, y);
                } else if (downKey.code == Disposition.DEL && prefs.delSwipe && dx < -0.8f * keyW) {
                    removeCallbacks(longPress);
                    mode = M_DELW;
                    move(x, y);
                } else if (prefs.swipe && disp.letters && disp.rowUnits == 10 && (downKey.isLetter() || downKey.code == '\'') && d > 0.55f * keyW) {
                    removeCallbacks(longPress);
                    mode = M_SWIPE;
                    addTrail(x, y);
                }
                addTrail(x, y);
                invalidate();
                break;
            case M_SWIPE:
                addTrail(x, y);
                invalidate();
                break;
            case M_POPUP: {
                int s = (int) Math.floor((x - popX) / popCell);
                s = Math.max(0, Math.min(popAlts.length - 1, s));
                if (y < popY - keyH * 1.2f || y > downY + keyH * 1.5f) s = -1;
                if (s != popSel) { popSel = s; invalidate(); }
                break;
            }
            case M_CURSOR: {
                float step = 0.42f * keyW;
                int steps = (int) ((x - cursorRef) / step);
                if (steps != 0) {
                    listener.onCursor(steps);
                    cursorRef += steps * step;
                }
                break;
            }
            case M_DELW: {
                int n = Math.max(1, 1 + (int) ((-dx - 0.8f * keyW) / (0.9f * keyW)));
                if (dx > -0.5f * keyW) n = 0;
                if (n != delWords) { delWords = n; invalidate(); }
                break;
            }
        }
    }

    private void addTrail(float x, float y) {
        if (trailN > 0) {
            float lx = trail[2 * trailN - 2], ly = trail[2 * trailN - 1];
            if (Math.abs(x - lx) + Math.abs(y - ly) < 2 * dp) return;
        }
        if (2 * trailN + 2 > trail.length) {
            float[] t = new float[trail.length * 2];
            System.arraycopy(trail, 0, t, 0, trail.length);
            trail = t;
        }
        trail[2 * trailN] = x;
        trail[2 * trailN + 1] = y;
        trailN++;
    }

    private void up(float x, float y) {
        removeCallbacks(longPress);
        removeCallbacks(repeat);
        int m = mode;
        Disposition.Key k = downKey;
        float dx = downX, dy = downY;
        float[] pts = null;
        int n = trailN;
        if (m == M_SWIPE) {
            addTrail(x, y);
            n = trailN;
            pts = new float[2 * n];
            System.arraycopy(trail, 0, pts, 0, 2 * n);
        }
        String[] alts = popAlts;
        int sel = popSel;
        int dw = delWords;
        reset();
        invalidate();
        switch (m) {
            case M_PRESS:
                if (!repeating && k != null) listener.onKey(k, dx, dy);
                break;
            case M_SWIPE:
                if (n >= 3) listener.onSwipe(pts, n);
                else if (k != null) listener.onKey(k, dx, dy);
                break;
            case M_POPUP:
                if (alts != null && sel >= 0) {
                    if (alts[sel].equals("⚙")) listener.onTool(Disposition.SETTINGS);
                    else listener.onText(alts[sel]);
                }
                break;
            case M_DELW:
                if (dw > 0) listener.onDeleteWords(dw);
                break;
            case M_STRIP:
                if (y < stripH + 10 * dp && Math.abs(x - dx) < 40 * dp) stripTap(x);
                break;
            case M_PANEL: {
                float mid = (stripH + getHeight()) / 2f;
                if (dy < mid) listener.onTool(-100); // changer de côté
                else listener.onTool(-101);          // quitter le mode une main
                break;
            }
        }
    }

    private void stripTap(float x) {
        float W = getWidth();
        if (sugg.isEmpty()) {
            int i = (int) (x / (W / TOOLS.length));
            if (i >= 0 && i < TOOLS.length) listener.onTool(TOOLS[i]);
            return;
        }
        int slot = (int) (x / (W / 3));
        int i = slotToIndex(Math.max(0, Math.min(2, slot)));
        if (i >= 0) listener.onSuggestion(i);
    }

    private void reset() {
        mode = M_NONE;
        activeId = -1;
        downKey = null;
        popAlts = null;
        popSel = -1;
        delWords = 0;
        trailN = 0;
    }

    private void onLongPressTimer() {
        if (mode != M_PRESS || downKey == null) return;
        Disposition.Key k = downKey;
        if (k.code == Disposition.DEL) {
            repeating = true;
            listener.onKey(k, downX, downY);
            postDelayed(repeat, 60);
            return;
        }
        if (k.code == ' ' || k.code == Disposition.SHIFT || k.code == Disposition.ENTER || (k.code == Disposition.MIC && (k.alts == null))) {
            if (listener.onLongPress(k)) { mode = M_DONE; feedback(); invalidate(); }
            return;
        }
        if (k.alts == null || k.alts.length == 0) return;
        if (k.alts.length == 1 && k.alts[0].equals("⚙")) {
            mode = M_DONE;
            feedback();
            listener.onTool(Disposition.SETTINGS);
            return;
        }
        popAlts = k.alts;
        popCell = Math.max(keyW * 0.95f, 34 * dp);
        float total = popCell * popAlts.length;
        popX = Math.max(2 * dp, Math.min(getWidth() - total - 2 * dp, k.cx() - popCell / 2));
        popY = Math.max(0, k.y - keyH * 1.0f);
        popSel = (int) Math.floor((downX - popX) / popCell);
        popSel = Math.max(0, Math.min(popAlts.length - 1, popSel));
        mode = M_POPUP;
        feedback();
        invalidate();
    }
}

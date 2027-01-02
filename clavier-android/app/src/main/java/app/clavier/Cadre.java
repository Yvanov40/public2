package app.clavier;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Outline;
import android.graphics.Paint;
import android.graphics.drawable.GradientDrawable;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewOutlineProvider;
import android.widget.FrameLayout;

/** Contient le clavier et ses panneaux. Volant, il a une poignée dessous : la tirer le déplace, son coin droit change la taille. */
final class Cadre extends FrameLayout {
    interface Actions {
        /** Le doigt est levé : place (0 à 1 dans l'espace libre) et largeur en dp à retenir. */
        void range(float fx, float fy, int largeur);
        void poser();
    }

    static final int POIGNEE = 30, MIN = 210, HAUT = 28; // dp ; HAUT : sous la barre d'état

    private final float dp = getResources().getDisplayMetrics().density;
    private final Paint pinceau = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Actions actions;
    private Palette pal;
    boolean volant;
    private float fx = 0.5f, fy = 1, rayon;
    private int largeur = 330;
    private boolean panneau;      // un panneau est ouvert : il lui faut un peu de place
    private int geste;            // 0 rien, 1 déplacer, 2 taille, 3 bouton « remettre en bas »
    private float x0, y0, gx, gy; // doigt et cadre au début du geste
    private int l0;
    private boolean lacher;       // lâché ici, il se remet en bas

    Cadre(Context c, Actions a) {
        super(c);
        actions = a;
        setWillNotDraw(false);
        setOutlineProvider(new ViewOutlineProvider() {
            @Override public void getOutline(View v, Outline o) { o.setRoundRect(0, 0, v.getWidth(), v.getHeight(), rayon); o.setAlpha(0); }
        });
    }

    void fixe() {
        if (!volant) return;
        volant = false;
        geste = 0;
        setBackground(null);
        setClipToOutline(false);
        setPadding(0, 0, 0, 0);
        setLayoutParams(new FrameLayout.LayoutParams(-1, -2));
    }

    void volant(Palette p, float transparence, float fx, float fy, int largeur) {
        pal = p;
        if (geste == 0) { this.fx = fx; this.fy = fy; this.largeur = largeur; }
        int a = Math.round(255 * (1 - transparence)) << 24;
        rayon = (p.verre ? Vitre.RAYON : 14) * dp;
        GradientDrawable g = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, new int[]{a | p.bg1 & 0xFFFFFF, a | p.bg2 & 0xFFFFFF});
        g.setCornerRadius(rayon);
        g.setStroke(Math.round(dp), Palette.alpha(p.surFond, 0.22f));
        setBackground(g);
        setClipToOutline(true);
        setPadding(0, 0, 0, Math.round(POIGNEE * dp));
        volant = true;
        setLayoutParams(new FrameLayout.LayoutParams(-1, -2));
    }

    void panneau(boolean ouvert, int hauteur) {
        panneau = ouvert;
        setMinimumHeight(volant && ouvert ? Math.round(330 * dp) : hauteur);
        requestLayout();
    }

    @Override
    protected void onMeasure(int w, int h) {
        if (volant) {
            int place = MeasureSpec.getSize(w);
            w = MeasureSpec.makeMeasureSpec(Math.min(place, Math.round(Math.max(largeur, panneau ? 320 : MIN) * dp)), MeasureSpec.EXACTLY);
        }
        super.onMeasure(w, h);
    }

    /** Appelé par le conteneur, qui occupe tout l'écran : où mettre le clavier. */
    void placer(int W, int H) {
        int libreX = Math.max(0, W - getMeasuredWidth()), haut = Math.round(HAUT * dp), libreY = Math.max(0, H - getMeasuredHeight() - haut);
        int x = Math.round(fx * libreX), y = Math.min(Math.max(0, H - getMeasuredHeight()), haut + Math.round(fy * libreY));
        layout(x, y, x + getMeasuredWidth(), y + getMeasuredHeight());
    }

    @Override
    protected void onDraw(Canvas c) {
        super.onDraw(c);
        if (!volant || pal == null) return;
        float cy = getHeight() - POIGNEE * dp / 2, w = getWidth();
        pinceau.setColor(lacher || geste == 1 ? pal.accent : Palette.alpha(pal.surFond, 0.6f));
        pinceau.setStyle(Paint.Style.FILL);
        float l = (lacher ? 34 : 24) * dp;
        c.drawRoundRect(w / 2 - l, cy - 2.5f * dp, w / 2 + l, cy + 2.5f * dp, 3 * dp, 3 * dp, pinceau);
        Icones.draw(c, Icones.POSER, 26 * dp, cy, 19 * dp, geste == 3 ? pal.accent : pal.surFond, false, pinceau);
        Icones.draw(c, Icones.COIN, w - 26 * dp, cy, 19 * dp, geste == 2 ? pal.accent : pal.surFond, false, pinceau);
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        if (!volant) return super.onTouchEvent(e);
        View parent = (View) getParent();
        float dx = e.getRawX() - x0, dy = e.getRawY() - y0;
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                if (e.getY() < getHeight() - getPaddingBottom()) return true; // entre deux touches d'un panneau
                x0 = e.getRawX();
                y0 = e.getRawY();
                gx = getLeft();
                gy = getTop();
                l0 = Math.round(getWidth() / dp);
                geste = e.getX() < 52 * dp ? 3 : e.getX() > getWidth() - 52 * dp ? 2 : 1;
                break;
            case MotionEvent.ACTION_MOVE: {
                if (geste == 3 && Math.hypot(dx, dy) > 12 * dp) geste = 1;
                int haut = Math.round(HAUT * dp);
                if (geste == 1) {
                    float X = parent.getWidth() - getWidth(), Y = hauteurLibre(parent) - getHeight() - haut;
                    fx = X <= 0 ? 0.5f : Math.max(0, Math.min(1, (gx + dx) / X));
                    float y = gy + dy - haut;
                    fy = Y <= 0 ? 1 : Math.max(0, Math.min(1, y / Y));
                    lacher = y > Y + 45 * dp; // tiré nettement plus bas que le bas de l'écran
                } else if (geste == 2) {
                    largeur = Math.max(MIN, Math.min(Math.round(parent.getWidth() / dp), Math.round(l0 + dx / dp)));
                    float X = parent.getWidth() - largeur * dp; // le bord gauche ne bouge pas
                    fx = X <= 0 ? 0.5f : Math.max(0, Math.min(1, gx / X));
                }
                requestLayout();
                break;
            }
            case MotionEvent.ACTION_UP: {
                int g = geste;
                boolean p = lacher;
                geste = 0;
                lacher = false;
                requestLayout();
                if (g == 3 || p) actions.poser();
                else if (g != 0) actions.range(fx, fy, largeur);
                break;
            }
            case MotionEvent.ACTION_CANCEL:
                geste = 0;
                lacher = false;
                break;
        }
        invalidate();
        return true;
    }

    private static int hauteurLibre(View parent) { return parent.getHeight() - parent.getPaddingBottom(); }
}

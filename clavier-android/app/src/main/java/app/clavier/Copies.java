package app.clavier;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Outline;
import android.graphics.drawable.GradientDrawable;
import android.text.TextUtils;
import android.util.LruCache;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.view.animation.DecelerateInterpolator;
import android.widget.BaseAdapter;
import android.widget.FrameLayout;
import android.widget.GridView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.io.File;
import java.util.List;

/** L'historique du presse-papiers, à la place des touches : on touche un élément pour le coller. */
final class Copies extends FrameLayout {

    interface Actions {
        void coller(Presse.Element e);
        void fermer();
    }

    private static final LruCache<String, Bitmap> VIGNETTES = new LruCache<String, Bitmap>(8 << 20) {
        @Override protected int sizeOf(String k, Bitmap b) { return b.getByteCount(); }
    };

    private final Presse presse;
    private final Palette p;
    private final Ui ui;
    private final Actions actions;
    private final TextView vide;
    private List<Presse.Element> liste;

    Copies(Context c, Palette p, Prefs f, Presse presse, Actions a) {
        super(c);
        this.p = p;
        this.presse = presse;
        actions = a;
        ui = new Ui(c, p);
        liste = presse.liste();
        setBackground(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, new int[]{p.bg1, p.bg2}));
        setClickable(true);

        LinearLayout col = ui.col();
        addView(col, new LayoutParams(-1, -1));
        LinearLayout haut = ui.row();
        haut.setPadding(ui.px(8), ui.px(5), ui.px(8), ui.px(3));
        haut.addView(ui.iconButton(Icones.GAUCHE, "Revenir au clavier", v -> actions.fermer()), Ui.lp(ui.px(46), ui.px(38), 0));
        TextView titre = ui.text("Presse-papiers", 15.5f, p.text, true);
        titre.setPadding(ui.px(12), 0, 0, 0);
        haut.addView(titre, Ui.lp(0, -2, 1));
        TextView[] vider = new TextView[1];
        // deux appuis : on n'efface pas tout par erreur
        vider[0] = ui.button("Tout effacer", false, v -> {
            if (!"Confirmer".contentEquals(vider[0].getText())) {
                vider[0].setText("Confirmer");
                vider[0].postDelayed(() -> vider[0].setText("Tout effacer"), 2500);
            } else {
                vider[0].setText("Tout effacer");
                presse.vider();
            }
        });
        vider[0].setTextSize(13);
        vider[0].setMinHeight(0);
        vider[0].setPadding(ui.px(14), 0, ui.px(14), 0);
        haut.addView(vider[0], Ui.lp(-2, ui.px(38), 0));
        col.addView(haut);

        FrameLayout milieu = new FrameLayout(c);
        GridView g = new GridView(c);
        g.setNumColumns(ClavierView.couche(c) ? 4 : 2);
        g.setHorizontalSpacing(ui.px(7));
        g.setVerticalSpacing(ui.px(7));
        g.setVerticalScrollBarEnabled(false);
        g.setSelector(new android.graphics.drawable.ColorDrawable(0));
        g.setPadding(ui.px(8), ui.px(4), ui.px(8), ui.px(8));
        g.setClipToPadding(false);
        g.setAdapter(contenu);
        milieu.addView(g, new LayoutParams(-1, -1));
        vide = ui.text("Rien pour l'instant.\nCe que vous copiez apparaîtra ici.", 14.5f, p.dim, false);
        vide.setGravity(Gravity.CENTER);
        milieu.addView(vide, new LayoutParams(-1, -1));
        col.addView(milieu, Ui.lp(-1, 0, 1));

        actualiser();
        if (f.anim) {
            setAlpha(0);
            setTranslationY(ui.px(40));
            animate().alpha(1).translationY(0).setDuration(200).setInterpolator(new DecelerateInterpolator(2f));
        }
    }

    void actualiser() {
        liste = presse.liste();
        vide.setVisibility(liste.isEmpty() ? VISIBLE : GONE);
        contenu.notifyDataSetChanged();
    }

    private View carte(Presse.Element e) {
        FrameLayout f = new FrameLayout(getContext());
        f.setLayoutParams(new GridView.LayoutParams(-1, ui.px(84)));
        f.setBackground(ui.ripple(ui.round(e.epingle ? Palette.mix(p.key, p.accent, 0.22f) : p.key, 13), 13));
        f.setOnClickListener(v -> actions.coller(e));
        if (e.image()) {
            f.setContentDescription("Image copiée");
            ImageView i = new ImageView(getContext());
            i.setScaleType(ImageView.ScaleType.CENTER_CROP);
            i.setOutlineProvider(new ViewOutlineProvider() {
                @Override public void getOutline(View v, Outline o) { o.setRoundRect(0, 0, v.getWidth(), v.getHeight(), ui.px(10)); }
            });
            i.setClipToOutline(true);
            LayoutParams l = new LayoutParams(-1, -1);
            l.setMargins(ui.px(4), ui.px(4), ui.px(42), ui.px(4));
            f.addView(i, l);
            vignette(i, presse.image(e));
        } else {
            String s = e.texte.length() > 300 ? e.texte.substring(0, 300) : e.texte;
            TextView t = ui.text(s.trim(), 13.5f, p.text, false);
            t.setMaxLines(4);
            t.setEllipsize(TextUtils.TruncateAt.END);
            t.setGravity(Gravity.CENTER_VERTICAL);
            LayoutParams l = new LayoutParams(-1, -1);
            l.setMargins(ui.px(11), ui.px(5), ui.px(42), ui.px(5));
            f.addView(t, l);
        }
        f.addView(bouton(Icones.EPINGLE, e.epingle ? "Désépingler" : "Épingler", e.epingle ? p.accent : p.dim, () -> presse.epingler(e)), new LayoutParams(ui.px(40), ui.px(42), Gravity.TOP | Gravity.END));
        f.addView(bouton(Icones.FERMER, "Supprimer", p.dim, () -> presse.supprimer(e)), new LayoutParams(ui.px(40), ui.px(42), Gravity.BOTTOM | Gravity.END));
        return f;
    }

    private View bouton(String icone, String nom, int couleur, Runnable r) {
        View v = new Ui.IconView(getContext(), icone, couleur, 17 * ui.dp);
        v.setContentDescription(nom);
        v.setOnClickListener(x -> r.run());
        return v;
    }

    private static void vignette(ImageView v, File f) {
        Bitmap b = VIGNETTES.get(f.getName());
        if (b != null) { v.setImageBitmap(b); return; }
        new Thread(() -> {
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inJustDecodeBounds = true;
            BitmapFactory.decodeFile(f.getPath(), o);
            o.inSampleSize = 1;
            while (Math.min(o.outWidth, o.outHeight) / (o.inSampleSize * 2) >= 200) o.inSampleSize *= 2;
            o.inJustDecodeBounds = false;
            Bitmap x = BitmapFactory.decodeFile(f.getPath(), o);
            if (x == null) return;
            VIGNETTES.put(f.getName(), x);
            // pas v.post : perdu si la carte n'est pas encore affichée
            new android.os.Handler(android.os.Looper.getMainLooper()).post(() -> v.setImageBitmap(x));
        }, "vignette").start();
    }

    private final BaseAdapter contenu = new BaseAdapter() {
        @Override public int getCount() { return liste.size(); }
        @Override public Object getItem(int i) { return liste.get(i); }
        @Override public long getItemId(int i) { return i; }
        @Override public View getView(int i, View v, ViewGroup g) { return carte(liste.get(i)); }
    };
}

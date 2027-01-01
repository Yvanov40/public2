package app.clavier;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Paint;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.animation.DecelerateInterpolator;
import android.widget.BaseAdapter;
import android.widget.FrameLayout;
import android.widget.GridView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** Les smileys, à la place des touches : les derniers utilisés d'abord, puis par famille. */
final class Emojis extends FrameLayout {

    interface Actions {
        void ecrire(String e);
        void effacer();
        void gifs();
        void fermer();
    }

    private static final String[] ONGLETS = {"🕘", "😀", "👋", "🐻", "🍔", "🚗", "⚽", "💡", "❤️", "🏁"};
    private static final String[] NOMS = {"Récents", "Smileys", "Gestes et personnes", "Nature", "Repas", "Voyages", "Loisirs", "Objets", "Symboles", "Drapeaux"};
    private static final String COURANTS = "😂 ❤️ 😊 👍 😍 🙏 😘 😅 😉 🤣 😁 🎉 🥰 😭 👏 🔥 💪 😎 🤔 🙄 😢 😱 🤗 😴 👌 ✨ 🥳 💋 🤷 🤦 😡 👀";
    private static final int MAX = 40;
    private static List<List<String>> familles;

    private final SharedPreferences sp;
    private final List<String> recents = new ArrayList<>();
    private final GridView grille;
    private final TextView[] onglets = new TextView[ONGLETS.length];
    private final Palette p;
    private final float dp;
    private List<String> liste = new ArrayList<>();
    private int onglet = -1;

    Emojis(Context c, Palette p, Prefs f, Actions a) {
        super(c);
        this.p = p;
        dp = getResources().getDisplayMetrics().density;
        sp = c.getSharedPreferences("emojis", Context.MODE_PRIVATE);
        Ui ui = new Ui(c, p);
        setBackground(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, new int[]{p.bg1, p.bg2}));
        setClickable(true);
        for (String e : (sp.getString("recents", "") + " " + COURANTS).split(" ")) if (!e.isEmpty() && !recents.contains(e) && recents.size() < MAX) recents.add(e);

        LinearLayout col = ui.col();
        addView(col, new LayoutParams(-1, -1));
        LinearLayout haut = ui.row();
        haut.setPadding(ui.px(6), ui.px(4), ui.px(6), 0);
        for (int i = 0; i < ONGLETS.length; i++) {
            TextView t = signe(c, ONGLETS[i], 17);
            int k = i;
            t.setContentDescription(NOMS[i]);
            t.setOnClickListener(v -> montrer(k));
            onglets[i] = t;
            haut.addView(t, Ui.lp(0, ui.px(40), 1));
        }
        col.addView(haut);

        grille = new GridView(c);
        grille.setNumColumns(GridView.AUTO_FIT);
        grille.setColumnWidth(ui.px(43));
        grille.setStretchMode(GridView.STRETCH_COLUMN_WIDTH);
        grille.setVerticalScrollBarEnabled(false);
        grille.setSelector(new android.graphics.drawable.ColorDrawable(0));
        grille.setPadding(ui.px(8), ui.px(2), ui.px(8), ui.px(2));
        grille.setAdapter(contenu);
        grille.setOnItemClickListener((l, v, i, id) -> {
            String e = liste.get(i);
            v.setScaleX(0.7f);
            v.setScaleY(0.7f);
            v.animate().scaleX(1).scaleY(1).setDuration(f.anim ? 180 : 0);
            retenir(e);
            a.ecrire(e);
        });
        col.addView(grille, Ui.lp(-1, 0, 1));

        LinearLayout bas = ui.row();
        bas.setPadding(ui.px(8), ui.px(2), ui.px(8), ui.px(8));
        TextView abc = ui.button("ABC", false, v -> a.fermer());
        bas.addView(abc, Ui.lp(ui.px(84), ui.px(42), 0));
        bas.addView(new View(c), Ui.lp(0, 1, 1));
        TextView gif = ui.button("GIF", true, v -> a.gifs());
        bas.addView(gif, Ui.lp(ui.px(84), ui.px(42), 0));
        bas.addView(new View(c), Ui.lp(0, 1, 1));
        View del = ui.iconButton(Icones.EFFACER, "Effacer", v -> { });
        Runnable[] encore = new Runnable[1];
        encore[0] = () -> { a.effacer(); del.postDelayed(encore[0], 70); };
        del.setOnTouchListener((v, e) -> {
            if (e.getActionMasked() == MotionEvent.ACTION_DOWN) { v.setPressed(true); a.effacer(); v.postDelayed(encore[0], 400); }
            else if (e.getActionMasked() == MotionEvent.ACTION_UP || e.getActionMasked() == MotionEvent.ACTION_CANCEL) { v.setPressed(false); v.removeCallbacks(encore[0]); }
            return true;
        });
        bas.addView(del, Ui.lp(ui.px(64), ui.px(42), 0));
        col.addView(bas);

        montrer(0);
        if (f.anim) {
            setAlpha(0);
            setTranslationY(ui.px(40));
            animate().alpha(1).translationY(0).setDuration(200).setInterpolator(new DecelerateInterpolator(2f));
        }
    }

    private static TextView signe(Context c, String s, float taille) {
        TextView t = new TextView(c);
        t.setText(s);
        t.setTextSize(taille);
        t.setTextColor(0xFF000000); // opaque : sinon les smileys sont pâles
        t.setGravity(Gravity.CENTER);
        t.setIncludeFontPadding(false);
        return t;
    }

    private void retenir(String e) {
        recents.remove(e);
        recents.add(0, e);
        while (recents.size() > MAX) recents.remove(recents.size() - 1);
        sp.edit().putString("recents", String.join(" ", recents)).apply();
    }

    void montrer(int k) {
        if (k == onglet) { grille.smoothScrollToPosition(0); return; }
        onglet = k;
        // copie : l'ordre des récents ne bouge pas sous le doigt
        liste = k == 0 ? new ArrayList<>(recents) : familles(getContext()).get(k - 1);
        contenu.notifyDataSetChanged();
        grille.setSelection(0);
        for (int i = 0; i < onglets.length; i++) {
            GradientDrawable d = new GradientDrawable();
            d.setCornerRadius(14 * dp);
            d.setColor(i == k ? Palette.alpha(p.accent, 0.26f) : 0);
            onglets[i].setBackground(d);
            onglets[i].setAlpha(i == k ? 1 : 0.65f);
        }
    }

    /** Seulement ceux que ce téléphone sait dessiner. */
    private static List<List<String>> familles(Context c) {
        if (familles != null) return familles;
        List<List<String>> r = new ArrayList<>();
        Paint q = new Paint();
        try (BufferedReader b = new BufferedReader(new InputStreamReader(c.getAssets().open("emojis.txt"), StandardCharsets.UTF_8))) {
            for (String l; (l = b.readLine()) != null; ) {
                List<String> g = new ArrayList<>();
                for (String e : l.split(" ")) if (q.hasGlyph(e)) g.add(e);
                r.add(g.isEmpty() ? Arrays.asList(l.split(" ")) : g);
            }
        } catch (java.io.IOException e) {
            // liste incomplète : les onglets manquants restent vides
        }
        while (r.size() < ONGLETS.length - 1) r.add(new ArrayList<>());
        return familles = r;
    }

    private final BaseAdapter contenu = new BaseAdapter() {
        @Override public int getCount() { return liste.size(); }
        @Override public Object getItem(int i) { return liste.get(i); }
        @Override public long getItemId(int i) { return i; }
        @Override public View getView(int i, View v, ViewGroup g) {
            TextView t = (TextView) v;
            if (t == null) {
                t = signe(getContext(), "", 27);
                t.setLayoutParams(new GridView.LayoutParams(-1, Math.round(46 * dp)));
            }
            t.setText(liste.get(i));
            return t;
        }
    };

    /** Longueur du dernier signe d'un texte : un smiley composé (famille, drapeau, teinte) s'efface d'un coup. */
    static int dernier(CharSequence s) {
        int i = s.length();
        if (i == 0) return 0;
        int c = Character.codePointBefore(s, i);
        i -= Character.charCount(c);
        if (drapeau(c)) {
            int n = 0;
            for (int j = i; j > 0 && drapeau(Character.codePointBefore(s, j)); j -= 2) n++;
            return s.length() - (n % 2 == 1 ? i - 2 : i);
        }
        while (i > 0) {
            boolean suite = c == 0xFE0F || c == 0x20E3 || c >= 0x1F3FB && c <= 0x1F3FF || c >= 0xE0020 && c <= 0xE007F || c == 0x200D;
            int av = Character.codePointBefore(s, i);
            if (!suite && av != 0x200D) break;
            c = av;
            i -= Character.charCount(c);
        }
        return s.length() - i;
    }

    private static boolean drapeau(int c) { return c >= 0x1F1E6 && c <= 0x1F1FF; }
}

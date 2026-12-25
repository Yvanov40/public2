package fr.minilauncher;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.os.Bundle;
import android.provider.Settings;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.Window;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

/**
 * Réglages, en cartes : une carte par thème, une ligne par réglage (nom à gauche, valeur à
 * droite), les explications en petit sous la carte.
 */
public final class SettingsActivity extends Activity {

    // Palette des réglages : sombre par défaut, claire au choix (voir applyPalette).
    private static int BG = 0xFF0F1015;
    private static int CARD = 0xFF1A1C23;
    private static int DIVIDER = 0xFF272A34;
    private static int TEXT = 0xFFF2F3F7;
    private static int MUTED = 0xFF8C92A3;
    private static int STROKE = 0x1AFFFFFF;  // liseré des cartes
    private static int RIPPLE = 0x22FFFFFF;
    private static int PILL = 0xFF1F212A;    // pastille « Réglages »
    private static int OFF = 0xFF3A3D48;     // interrupteur éteint, fond des curseurs
    private static int SUBTLE = 0xFF5C6273;  // chevrons, pied de page
    private boolean light;

    /** Ambiances : {couleur d'accent (0 = suit le fond d'écran), fond des dossiers et de l'alphabet}. */
    private static final String[] AMBIANCE_NAMES = {"Automatique (fond d'écran)", "Nuit bleue", "Forêt",
            "Crépuscule", "Ambre", "Lavande", "Noir et blanc"};
    private static final int[][] AMBIANCES = {{0, 0x1B1D26}, {0xFF8FA6FF, 0x182040}, {0xFF7EE0A1, 0x183424},
            {0xFFFF8FA3, 0x3A1420}, {0xFFFFB86B, 0x2A1E12}, {0xFFC9A7FF, 0x241A38}, {0xFFFFFFFF, 0x000000}};

    static final String[] SETTINGS_THEMES = {"Sombre", "Clair", "Comme le téléphone"};

    private void applyPalette() {
        int mode = store.num("settingsTheme", 0);
        light = mode == 1 || (mode == 2 && (getResources().getConfiguration().uiMode
                & android.content.res.Configuration.UI_MODE_NIGHT_MASK)
                != android.content.res.Configuration.UI_MODE_NIGHT_YES);
        BG = light ? 0xFFF1F2F6 : 0xFF0F1015;
        CARD = light ? 0xFFFFFFFF : 0xFF1A1C23;
        DIVIDER = light ? 0xFFE6E8EE : 0xFF272A34;
        TEXT = light ? 0xFF15171C : 0xFFF2F3F7;
        MUTED = light ? 0xFF687083 : 0xFF8C92A3;
        STROKE = light ? 0x14000000 : 0x1AFFFFFF;
        RIPPLE = light ? 0x18000000 : 0x22FFFFFF;
        PILL = light ? 0xFFFFFFFF : 0xFF1F212A;
        OFF = light ? 0xFFC9CDD6 : 0xFF3A3D48;
        SUBTLE = light ? 0xFF9AA1B1 : 0xFF5C6273;
    }

    /** Sur fond clair, les couleurs pastel sont foncées pour rester lisibles. */
    private int ink(int color) {
        return light ? blend(color | 0xFF000000, 0xFF000000, 0.42f) : color;
    }
    private static final int DANGER = 0xFFFF8F8F;

    private static final int[] ACCENTS = {
            0xFF8FA6FF, 0xFF6FD3FF, 0xFF7EE0A1, 0xFFB3E36B,
            0xFFFFE07A, 0xFFFFB86B, 0xFFFF8FA3, 0xFFC9A7FF, 0xFFFFFFFF};
    private static final String[] ACCENT_NAMES = {
            "Bleu", "Turquoise", "Vert", "Anis", "Jaune", "Orange", "Rose", "Violet", "Blanc"};

    private static final String[] ZONE_NAMES = {"Sombre", "Noir", "Gris", "Blanc", "Bleu nuit", "Vert forêt", "Bordeaux"};
    private static final int[] ZONE_COLORS = {0x1B1D26, 0x000000, 0x505560, 0xF2F2F2, 0x182040, 0x183424, 0x3A1420};
    private static final String[] LETTER_NAMES = {"Blanc", "Noir", "Gris clair", "Bleu", "Jaune", "Rose"};
    private static final int[] LETTER_COLORS = {0xFFFFFFFF, 0xFF111111, 0xFFBFC4CC, 0xFF8FA6FF, 0xFFFFE07A, 0xFFFF8FA3};

    private Store store;
    private float dp;
    private int accent;
    private LinearLayout page;     // la colonne de toute la page
    private LinearLayout card;     // la carte en cours
    private LinearLayout footer;   // les explications sous la carte en cours
    private LinearLayout badgeApp;
    private LinearLayout usageAccess;

    @Override
    protected void onResume() {
        super.onResume();
        refreshStatus();
    }

    /** Libellés d'état (accès accordés ou non), à jour au retour des écrans d'autorisation. */
    private void refreshStatus() {
        if (badgeApp != null) {
            TextView t = (TextView) ((LinearLayout) badgeApp.getChildAt(0)).getChildAt(0);
            t.setText(Badges.accessGranted(this) ? "Accès aux notifications : activé ✓"
                    : "Autoriser l'accès aux notifications");
        }
        // Retour de l'écran d'autorisation : le libellé suit l'état réel.
        if (usageAccess != null) {
            TextView t = (TextView) ((LinearLayout) usageAccess.getChildAt(0)).getChildAt(0);
            t.setText(Recents.hasUsageAccess(this) ? "Accès aux données d'utilisation : activé ✓"
                    : "Autoriser l'accès aux données d'utilisation");
        }
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        store = Store.get(this);
        AppRepository.get(this).refresh(apps -> {
        }); // pour le choix d'une appli dans les gestes
        dp = getResources().getDisplayMetrics().density;
        Store.updateAutoAccent(this);
        applyPalette();
        accent = ink(store.accent());

        Window w = getWindow();
        w.setStatusBarColor(BG);
        w.setNavigationBarColor(BG);
        w.setBackgroundDrawable(new ColorDrawable(BG));
        if (light) {
            w.getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR
                    | (android.os.Build.VERSION.SDK_INT >= 26 ? View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR : 0));
        }

        int open = savedInstanceState == null ? -1 : savedInstanceState.getInt("page", -1);
        String wanted = getIntent().getStringExtra(EXTRA_PAGE);
        if (savedInstanceState == null && wanted != null) {
            Tile[] ts = tiles();
            for (int i = 0; i < ts.length; i++) if (ts[i].title.equals(wanted)) open = i;
        }
        if (open >= 0 && open < tiles().length) showPage(open);
        else showHome();
    }

    // ------------------------------------------------------------ tuiles

    private static final class Tile {
        final String icon, title, summary;
        final Runnable build;

        Tile(String icon, String title, String summary, Runnable build) {
            this.icon = icon;
            this.title = title;
            this.summary = summary;
            this.build = build;
        }
    }

    private int currentPage = -1;

    /** Page à ouvrir directement (titre de sa tuile), ex. « Mise à jour » depuis l'accueil. */
    static final String EXTRA_PAGE = "page_title";

    private Tile[] tiles() {
        return new Tile[]{
                new Tile("◫", "Modules", "Activer ou couper chaque fonction", this::pageModules),
                new Tile("⌂", "Accueil", "Grille, horloge, garder actif", this::pageAccueil),
                new Tile("A", "Alphabet", "Bords, loupe, couleurs", this::pageAlphabet),
                new Tile("☝", "Gestes", "Double tap, glissés, volets", this::pageGestes),
                new Tile("★", "Favoris et dossiers", "Favoris, cercle des dossiers", this::pageFavoris),
                new Tile("●", "Pastilles", "Notifications sur les icônes", this::pagePastilles),
                new Tile("◐", "Apparence", "Lisibilité, couleur, effets", this::pageApparence),
                new Tile("⌕", "Panneaux et recherche", "Thème, position, grille", this::pagePanneaux),
                new Tile("↓", "Mise à jour", "Télécharger et installer la dernière version", this::pageMiseAJour),
        };
    }

    @Override
    protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        out.putInt("page", currentPage);
    }

    @Override
    public void onBackPressed() {
        if (currentPage >= 0) showHome();
        else super.onBackPressed();
    }

    private void newPage() {
        badgeApp = null;
        usageAccess = null;
        page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setPadding(px(16), px(28), px(16), px(32));
    }

    /** Couleur propre à chaque tuile (repère visuel), reprise en tête de sa page. */
    private static final int[] TILE_COLORS = {0xFF8FA6FF, 0xFF7EE0A1, 0xFFFFB86B, 0xFFC9A7FF, 0xFFFFE07A,
            0xFFFF8FA3, 0xFF6FD3FF, 0xFFB3E36B, 0xFFBFC4CC};

    private int tileColor(int index) {
        return ink(TILE_COLORS[index % TILE_COLORS.length]);
    }

    private int shownPage = -2; // dernière page affichée (pour n'animer que les changements)

    /** {@code glow} : couleur de la lueur en haut de l'écran. */
    private void showContent(int glow) {
        ScrollView scroll = new ScrollView(this);
        GradientDrawable light = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{(glow & 0x00FFFFFF) | 0x2E000000, (glow & 0x00FFFFFF) | 0x0A000000, 0x00000000});
        light.setGradientType(GradientDrawable.LINEAR_GRADIENT);
        android.graphics.drawable.LayerDrawable bg = new android.graphics.drawable.LayerDrawable(
                new android.graphics.drawable.Drawable[]{new ColorDrawable(BG), light});
        bg.setLayerHeight(1, px(360));
        bg.setLayerGravity(1, Gravity.TOP);
        float f = store.speedFactor();
        boolean live = PanelFx.enabled(store);
        boolean changed = shownPage != currentPage;
        boolean born = changed && live && currentPage >= 0 && shownPage != -2 && !Float.isNaN(touchX);
        float ox = touchX, oy = touchY;
        touchX = Float.NaN;
        scroll.setBackground(live ? new LiveGlow(scroll, BG, glow, dp, f, born ? ox : Float.NaN, oy) : bg);
        scroll.setFillViewport(true);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.addView(page);
        setContentView(scroll);

        // Changement de page : l'ensemble glisse, puis les cartes arrivent en cascade.
        int dir = shownPage == -2 ? 0 : currentPage >= 0 ? 1 : -1;
        shownPage = currentPage;
        if (!changed || f == 0f) return;
        android.view.animation.Interpolator ease = new android.view.animation.DecelerateInterpolator(1.8f);
        if (live) lightCards();
        if (born) {
            // La page s'ouvre en cercle depuis la tuile touchée, comme un dossier.
            View p = page;
            p.getViewTreeObserver().addOnPreDrawListener(new android.view.ViewTreeObserver.OnPreDrawListener() {
                @Override
                public boolean onPreDraw() {
                    p.getViewTreeObserver().removeOnPreDrawListener(this);
                    if (!p.isAttachedToWindow()) return true;
                    android.animation.Animator a = android.view.ViewAnimationUtils.createCircularReveal(p, (int) ox,
                            (int) oy, px(30), (float) Math.hypot(scroll.getWidth(), scroll.getHeight()));
                    a.setDuration((long) (420 * f));
                    a.setInterpolator(ease);
                    a.start();
                    return true;
                }
            });
        } else {
            page.setTranslationX(dir * px(36));
            page.setAlpha(0f);
            page.animate().translationX(0f).alpha(1f).setDuration((long) (240 * f)).setInterpolator(ease).start();
        }
        int n = Math.min(page.getChildCount(), 14);
        for (int i = 0; i < n; i++) {
            View v = page.getChildAt(i);
            v.setTranslationY(px(14));
            v.animate().translationY(0f).setStartDelay((long) (18 * i * f)).setDuration((long) (260 * f))
                    .setInterpolator(ease).start();
        }
    }

    /** Dernier toucher sur une tuile, dans la fenêtre : la page en naît. */
    private float touchX = Float.NaN, touchY;

    /** À l'arrivée, une lumière fait le tour de chaque carte, l'une après l'autre. */
    private void lightCards() {
        int n = 0;
        for (int i = 0; i < page.getChildCount(); i++) {
            View v = page.getChildAt(i);
            if (v.getForeground() instanceof Fx.EdgeLight) ((Fx.EdgeLight) v.getForeground()).play(120 + 90L * n++);
            else if (v instanceof LinearLayout) {
                for (int j = 0; j < ((LinearLayout) v).getChildCount(); j++) {
                    android.graphics.drawable.Drawable d = ((LinearLayout) v).getChildAt(j).getForeground();
                    if (d instanceof Fx.EdgeLight) ((Fx.EdgeLight) d).play(120 + 90L * n++);
                }
            }
        }
    }

    /** L'écran principal : une grille de tuiles, deux par ligne. */
    private void showHome() {
        currentPage = -1;
        newPage();
        header();
        Tile[] ts = tiles();
        LinearLayout row = null;
        for (int i = 0; i < ts.length; i++) {
            if (i % 2 == 0) {
                row = new LinearLayout(this);
                row.setOrientation(LinearLayout.HORIZONTAL);
                LinearLayout.LayoutParams rl = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT);
                rl.topMargin = px(12);
                page.addView(row, rl);
            }
            int index = i;
            View tile = tile(ts[i], tileColor(i), v -> showPage(index));
            LinearLayout.LayoutParams tl = new LinearLayout.LayoutParams(0, px(132), 1f);
            if (i % 2 == 0) tl.rightMargin = px(6);
            else tl.leftMargin = px(6);
            row.addView(tile, tl);
        }
        if (ts.length % 2 == 1 && row != null) {
            LinearLayout.LayoutParams tl = new LinearLayout.LayoutParams(0, px(132), 1f);
            tl.leftMargin = px(6);
            row.addView(new View(this), tl);
        }
        versionFooter();
        showContent(accent);
    }

    /** Pastille ronde colorée avec un symbole (tuiles, tête de page). */
    private TextView glyph(String symbol, int color, int sizeDp) {
        boolean drawn = Picto.has(symbol);
        TextView icon = text(drawn ? "" : symbol, sizeDp * 0.46f, color);
        icon.setGravity(Gravity.CENTER);
        icon.setIncludeFontPadding(false);
        icon.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        GradientDrawable ib = new GradientDrawable();
        ib.setShape(GradientDrawable.OVAL);
        ib.setColor((color & 0x00FFFFFF) | 0x2B000000);
        ib.setStroke(Math.max(1, px(1)), (color & 0x00FFFFFF) | 0x40000000);
        if (drawn) {
            android.graphics.drawable.LayerDrawable both = new android.graphics.drawable.LayerDrawable(
                    new android.graphics.drawable.Drawable[]{ib, new Picto(symbol, color)});
            int in = px(sizeDp * 0.25f);
            both.setLayerInset(1, in, in, in, in);
            icon.setBackground(both);
        } else {
            icon.setBackground(ib);
        }
        icon.setLayoutParams(new LinearLayout.LayoutParams(px(sizeDp), px(sizeDp)));
        return icon;
    }

    /** L'élément se resserre sous le doigt et reprend sa taille au lâcher. */
    @android.annotation.SuppressLint("ClickableViewAccessibility")
    private void pressScale(View v) {
        v.setOnTouchListener((view, e) -> {
            int a = e.getActionMasked();
            if (a == android.view.MotionEvent.ACTION_DOWN) {
                view.animate().scaleX(0.96f).scaleY(0.96f).setDuration(90).start();
            } else if (a == android.view.MotionEvent.ACTION_UP || a == android.view.MotionEvent.ACTION_CANCEL) {
                view.animate().scaleX(1f).scaleY(1f).setDuration(180)
                        .setInterpolator(new android.view.animation.OvershootInterpolator(2f)).start();
            }
            return false;
        });
    }

    private View tile(Tile t, int color, View.OnClickListener l) {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setPadding(px(16), px(16), px(14), px(14));
        GradientDrawable bg = new GradientDrawable();
        // Carte légèrement teintée de la couleur de la tuile, liseré clair.
        bg.setOrientation(GradientDrawable.Orientation.TL_BR);
        bg.setColors(new int[]{blend(CARD, color, 0.13f), CARD});
        bg.setCornerRadius(px(22));
        bg.setStroke(Math.max(1, px(0.8f)), STROKE);
        GradientDrawable mask = new GradientDrawable();
        mask.setColor(Color.WHITE);
        mask.setCornerRadius(px(22));
        c.setBackground(new RippleDrawable(ColorStateList.valueOf(RIPPLE), bg, mask));
        c.setOnClickListener(v -> {
            int[] at = new int[2], in = new int[2];
            v.getLocationInWindow(at);
            findViewById(android.R.id.content).getLocationInWindow(in);
            touchX = at[0] - in[0] + v.getWidth() / 2f;
            touchY = at[1] - in[1] + v.getHeight() / 2f;
            l.onClick(v);
        });
        pressScale(c);
        c.setForeground(new Fx.EdgeLight(c, dp, px(22), color));

        c.addView(glyph(t.icon, color, 44));

        View spacer = new View(this);
        c.addView(spacer, new LinearLayout.LayoutParams(1, 0, 1f));

        TextView title = text(t.title, 16, TEXT);
        title.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        title.setSingleLine(true);
        title.setEllipsize(TextUtils.TruncateAt.END);
        c.addView(title);
        TextView sum = text(t.summary, 12, MUTED);
        sum.setMaxLines(2);
        sum.setEllipsize(TextUtils.TruncateAt.END);
        sum.setPadding(0, px(2), 0, 0);
        c.addView(sum);
        return c;
    }

    /** Mélange deux couleurs opaques ({@code t} = part de la seconde). */
    private static int blend(int a, int b, float t) {
        int r = (int) (Color.red(a) + (Color.red(b) - Color.red(a)) * t);
        int g = (int) (Color.green(a) + (Color.green(b) - Color.green(a)) * t);
        int bl = (int) (Color.blue(a) + (Color.blue(b) - Color.blue(a)) * t);
        return Color.rgb(r, g, bl);
    }

    /** Une page : le retour vers les tuiles, le titre, puis les cartes du thème. */
    private void showPage(int index) {
        Tile t = tiles()[index];
        currentPage = index;
        newPage();
        int color = tileColor(index);
        // Retour : une pastille « ‹ Réglages ».
        TextView back = text("‹   Réglages", 15, TEXT);
        back.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        back.setPadding(px(16), px(9), px(18), px(9));
        GradientDrawable bb = new GradientDrawable();
        bb.setColor(PILL);
        bb.setCornerRadius(px(20));
        bb.setStroke(Math.max(1, px(0.8f)), STROKE);
        GradientDrawable bm = new GradientDrawable();
        bm.setColor(Color.WHITE);
        bm.setCornerRadius(px(20));
        back.setBackground(new RippleDrawable(ColorStateList.valueOf(RIPPLE), bb, bm));
        back.setOnClickListener(v -> showHome());
        pressScale(back);
        page.addView(back, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));
        // Titre de la page, avec la pastille de sa tuile.
        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.setPadding(px(4), px(18), 0, px(2));
        TextView g = glyph(t.icon, color, 46);
        ((LinearLayout.LayoutParams) g.getLayoutParams()).rightMargin = px(14);
        head.addView(g);
        LinearLayout titles = new LinearLayout(this);
        titles.setOrientation(LinearLayout.VERTICAL);
        TextView title = text(t.title, 26, TEXT);
        title.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        title.setIncludeFontPadding(false);
        titles.addView(title);
        TextView sum = text(t.summary, 13, MUTED);
        sum.setPadding(0, px(3), 0, 0);
        titles.addView(sum);
        head.addView(titles, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        page.addView(head);
        t.build.run();
        showContent(color);
        refreshStatus();
    }

    // ------------------------------------------------------------ pages

    private void pageModules() {
        section("Pour aller vite");
        toggle("Lettres dessinées", "Dessiner une lettre dans le vide ouvre son appli", store.drawOn(),
                on -> store.setFlag(Store.DRAW_ON, on));
        toggle("Lettres qui apprennent", "Lâcher sur une lettre de l'alphabet ouvre son appli préférée",
                store.alphaLearn(), on -> store.setFlag(Store.ALPHA_LEARN, on));
        toggle("Alphabet sur les bords", "L'index A–Z des deux côtés de l'écran", store.alphaOn(),
                on -> store.setFlag(Store.ALPHA_ON, on));
        toggle("Barre de recherche", "En bas de l'accueil : toucher = recherche, appui long = voix",
                store.flag("pillOn", true), on -> store.setFlag("pillOn", on));
        toggle("Bulle contacts", "Tes contacts favoris en cercle : Appeler, SMS, WhatsApp d'un glissé",
                store.flag("peopleOn", true), on -> store.setFlag("peopleOn", on));
        toggle("Arc du pouce", "Dans le coin bas : favoris en arc et molette de toutes les applis",
                store.flag("arcOn", true), on -> store.setFlag("arcOn", on));
        choice("Arc du pouce : coin", new String[]{"En bas à droite", "En bas à gauche"},
                store.num("arcSide", 0), i -> store.setNum("arcSide", i));
        toggle("Mosaïque", "Une case de la grille avec toutes les applis : toucher pour l'ouvrir en plein écran",
                store.flag("mosaicOn", true), on -> store.setFlag("mosaicOn", on));
        slider("Mosaïque : force du zoom", 60, 250, store.num("mosaicZoom", 160), "%d %%",
                v -> store.setNum("mosaicZoom", v));
        toggle("Bulle alphabet", "Une bulle sur l'accueil : les lettres en cercle, comme un dossier",
                store.flag("sphereOn", true), on -> store.setFlag("sphereOn", on));
        note("Lettres dessinées coupées : les glissés partent tout de suite, sans attendre le lever "
                + "du doigt. Appui long dans le vide : menu de l'accueil. Bulle alphabet : appuyer sur la "
                + "bulle, glisser sur une lettre (ses applis s'ouvrent autour), puis jusqu'à l'appli et "
                + "lâcher ; maintenir la bulle sans bouger pour la déplacer. Mosaïque : maintenir la case, "
                + "glisser jusqu'à l'appli (une bulle au-dessus du pouce la montre) et lâcher ; la "
                + "glisser tout de suite, sans attendre, pour la déplacer ; deux doigts dessus pour la "
                + "déplacer et la redimensionner (pincer / écarter).");
        section("Autres");
        toggle("Pastilles de notification", "Réglages dans la tuile Pastilles", store.badges(),
                on -> store.setFlag(Store.BADGES, on));
        toggle("Garder le launcher actif", "Évite le redémarrage après « tout fermer »", store.keepAlive(), on -> {
            store.setFlag(Store.KEEP_ALIVE, on);
            KeepAliveService.sync(this);
        });
        note("Les gestes (double tap, glissés) se règlent un par un dans la tuile Gestes ; « Rien » "
                + "désactive un geste.");
    }

    private void pageAccueil() {
        // ---------------------------------------------------------- accueil
        section("Écran d'accueil");
        action("Définir comme écran d'accueil", "Choisir Mini Launcher par défaut", v -> {
            try {
                startActivity(new Intent(Settings.ACTION_HOME_SETTINGS));
            } catch (ActivityNotFoundException e) {
                startActivity(new Intent(Settings.ACTION_SETTINGS));
            }
        });
        toggle("Garder le launcher actif", "Évite qu'il redémarre quand on ferme toutes les applis",
                store.keepAlive(), on -> {
                    store.setFlag(Store.KEEP_ALIVE, on);
                    if (on && android.os.Build.VERSION.SDK_INT >= 33) {
                        requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"}, 2);
                    }
                    KeepAliveService.sync(this);
                });
        note("Appui long sur une zone vide de l'accueil : ajouter une appli, un dossier, un widget, "
                + "changer le fond d'écran. « Garder le launcher actif » ajoute une notification "
                + "discrète, imposée par Android. Aide aussi : Paramètres > Applis > Mini Launcher > "
                + "Démarrage automatique, et Économiseur de batterie > Aucune restriction.");

        // ---------------------------------------------------------- horloge
        section("Horloge");
        toggle("Afficher l'horloge", null, store.clock(), on -> store.setFlag(Store.CLOCK, on));
        choice("Style", CLOCK_STYLES, store.clockStyle(), i -> store.setNum("clockStyle", i));
        choice("Encre", ClockInk.NAMES, store.num("clockInk", 0), i -> store.setNum("clockInk", i));
        clockAppRow();
        slider("Taille", 30, 110, store.clockSize(), "%d", v -> store.setNum(Store.CLOCK_SIZE, v));
        choice("Position", new String[]{"À gauche", "Au centre", "À droite"}, store.clockAlign(),
                i -> store.setNum(Store.CLOCK_ALIGN, i));
        toggle("Afficher la date", null, store.clockDate(), on -> store.setFlag(Store.CLOCK_DATE, on));
        note("Masque l'horloge pour mettre un widget horloge à la place.");

        // -------------------------------------------------------- accessoires
        section("Accessoires");
        action("Mètre", "Règle à l'échelle réelle de l'écran", v -> startActivity(
                new Intent(this, Tools.class).putExtra(Tools.EXTRA_TOOL, Tools.RULER)));
        action("Lampe torche", "Intensité réglable en glissant (Android 13+, selon le téléphone)",
                v -> Torch.show(this, false));
        action("Niveau à bulle", "À plat ou sur la tranche", v -> startActivity(
                new Intent(this, Tools.class).putExtra(Tools.EXTRA_TOOL, Tools.LEVEL)));
        note("Aussi dans le menu de l'accueil et comme action de geste. Le mètre se calibre avec une "
                + "carte bancaire (bouton en bas) si la mesure n'est pas juste.");

        // ---------------------------------------------------------- veilleuse
        section("Veilleuse");
        action("Allumer la veilleuse", "Lumière douce qui garde l'écran allumé", v ->
                NightLight.start(this));
        toggle("Épingler l'écran", "L'enfant ne peut ni sortir ni ouvrir d'appli (Android demande "
                + "une confirmation)", store.flag("nightPin", false), on -> store.setFlag("nightPin", on));
        note("Aussi dans le menu de l'accueil (tuile Veilleuse) et comme action de geste. Dans la "
                + "veilleuse, rien ne s'affiche : glisser ↕ règle l'intensité, ↔ change la couleur, pincer "
                + "ou écarter deux doigts règle la minuterie (vibrations : 1 = 15 min, 2 = 30 min, 3 = 1 h, "
                + "4 = 2 h ; une longue = sans fin). Tourner deux doigts vers la droite allume l'effet bougie, "
                + "vers la gauche l'éteint. Pour quitter : toucher deux fois la lumière, ou maintenir le doigt 1 s. "
                + "L'épinglage se quitte en maintenant Retour et Applis récentes ; il faut d'abord "
                + "l'autoriser : Paramètres > Sécurité > Épinglage d'application.");

        // ---------------------------------------------------------- grille
        section("Grille");
        slider("Colonnes", 3, 6, store.cols(), "%d", v -> store.setNum(Store.COLS, v));
        slider("Lignes", 0, 9, store.rowsSetting(), "%d", v -> store.setNum(Store.ROWS, v));
        slider("Taille des icônes", 36, 72, store.iconSize(), "%d dp", v -> store.setNum(Store.ICON, v));
        toggle("Nom des applis", null, store.labels(), on -> store.setFlag(Store.LABELS, on));
        slider("Opacité des icônes", 10, 100, store.iconAlpha(), "%d %%", v -> store.setNum(Store.ICON_ALPHA, v));
        slider("Opacité des widgets", 10, 100, store.widgetAlpha(), "%d %%", v -> store.setNum(Store.WIDGET_ALPHA, v));

        // ---------------------------------------------------------- widgets
        section("Widgets");
        slider("Coins arrondis", 0, 32, store.widgetRadius(), "%d dp", v -> store.setNum("widgetRadius", v));
        slider("Marge autour", 0, 16, store.widgetPad(), "%d dp", v -> store.setNum("widgetPad", v));
        choice("Fond", new String[]{"Aucun", "Verre sombre", "Verre clair"}, store.widgetBg(),
                i -> store.setNum("widgetBg", i));
        note("Tous les widgets prennent les mêmes coins et la même marge, pour un accueil régulier. "
                + "Le fond en verre va bien aux widgets transparents (horloge, météo en texte).");
        note("Lignes à 0 : automatique, selon la taille de l'écran.");
    }

    private void pageAlphabet() {
        // ---------------------------------------------------------- alphabet
        section("Alphabet sur les bords");
        choice("Côté", new String[]{"Les deux", "Gauche", "Droite"}, store.alphaSide(),
                i -> store.setNum(Store.SIDE, i));
        toggle("Toujours visible", "Sinon, seulement au toucher", store.alphaVisible(),
                on -> store.setFlag(Store.ALPHA_VISIBLE, on));
        slider("Hauteur", 25, 100, store.stripHeight(), "%d %%", v -> store.setNum(Store.STRIP_H, v));
        slider("Position verticale", 0, 100, store.stripPos(), "%d %%", v -> store.setNum(Store.STRIP_POS, v));
        choice("Effet loupe", new String[]{"Aucun", "Léger", "Normal", "Fort"}, store.zoom(),
                i -> store.setNum(Store.ZOOM, i));
        colorChoice("Couleur de la zone", ZONE_NAMES, ZONE_COLORS, store.stripBg(),
                c -> store.setNum(Store.STRIP_BG, c));
        slider("Opacité de la zone", 0, 100, store.stripAlpha(), "%d %%", v -> store.setNum(Store.STRIP_ALPHA, v));
        colorChoice("Couleur des lettres", LETTER_NAMES, LETTER_COLORS, store.stripFg(),
                c -> store.setNum(Store.STRIP_FG, c));
        slider("Zone tactile", 8, 40, store.band(), "%d %%", v -> store.setNum(Store.BAND, v));
        note("Poser le doigt sur un bord et le glisser de haut en bas : les applis de la lettre "
                + "apparaissent à côté. Glisser vers l'intérieur jusqu'à l'appli et lâcher. "
                + "En haut ★ les favoris.");
    }

    private void pageGestes() {
        // ---------------------------------------------------------- gestes
        section("Gestes");
        for (int i = 0; i < Actions.GESTURES.length; i++) gestureChoice(i);
        usageAccess = row("", "Applis récentes : toutes celles utilisées, pas seulement celles ouvertes "
                + "depuis le launcher", accent);
        usageAccess.addView(chevron());
        clickable(usageAccess, v -> {
            Intent i = new Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS);
            try {
                if (android.os.Build.VERSION.SDK_INT >= 29) i.setData(android.net.Uri.parse("package:" + getPackageName()));
                startActivity(i);
            } catch (ActivityNotFoundException e) {
                startActivity(new Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS));
            }
        });
        addRow(usageAccess);
        note("Les gestes marchent dans les zones vides du milieu de l'écran. Glisser vers le haut "
                + "ouvre les applis récentes en roue : continuer jusqu'à l'appli et lâcher.");

        section("Lettres dessinées");
        drawingRows();
        note("Dessiner une lettre (ou n'importe quel tracé) dans le vide de l'accueil ouvre l'appli "
                + "associée. Un tracé inconnu demande à quelle appli l'associer ; le refaire 2 ou 3 "
                + "fois améliore la reconnaissance. Les lignes droites restent des gestes.");

        section("Luminosité");
        toggle("Deux doigts : luminosité", "Sur l'accueil, glisser deux doigts vers le haut ou le bas règle "
                + "la luminosité du téléphone", store.flag("twoFingerBright", true),
                on -> store.setFlag("twoFingerBright", on));
        note("Il faut le droit « Modifier les paramètres système » (demandé au premier essai). Régler "
                + "ainsi coupe la luminosité automatique.");

        section("Centre de contrôle");
        choice("Méthode d'ouverture", Shade.METHODS, store.ccMethod(), i -> store.setNum(Store.CC_METHOD, i));
        action("Essayer", null, v -> {
            if (store.ccMethod() == Shade.DISABLED) {
                Toast.makeText(this, "Désactivé : glisse depuis la barre d'état, en haut à droite",
                        Toast.LENGTH_LONG).show();
            } else if (!Shade.open(this, true)) {
                Toast.makeText(this, "Le téléphone refuse cet appel", Toast.LENGTH_SHORT).show();
            }
        });
        note("S'il s'ouvre à moitié, essaie les autres méthodes et garde celle qui marche. Sur "
                + "HyperOS, le style « ancienne version » du centre de contrôle aide aussi.");

        section("Entourer pour chercher");
        action("Ajouter la tuile aux réglages rapides", "Pour le lancer depuis n'importe quelle appli", v -> {
            if (android.os.Build.VERSION.SDK_INT >= 33) {
                android.app.StatusBarManager sb = getSystemService(android.app.StatusBarManager.class);
                try {
                    sb.requestAddTileService(new android.content.ComponentName(this, CircleTile.class),
                            "Entourer pour chercher",
                            android.graphics.drawable.Icon.createWithResource(this, R.drawable.ic_circle_search),
                            getMainExecutor(), r -> {
                            });
                    return;
                } catch (RuntimeException ignored) {
                }
            }
            Toast.makeText(this, "Ouvre le volet des réglages rapides, touche le crayon et ajoute la tuile "
                    + "« Entourer pour chercher »", Toast.LENGTH_LONG).show();
        });
        action("Essayer maintenant", "Capture cet écran : entoure quelque chose", v -> CircleTile.begin(this));
        note("Mini Launcher refait la fonction : la tuile capture l'écran (Android demande ton accord "
                + "à chaque fois, touche « Commencer »), tu entoures ce que tu cherches du doigt, et la "
                + "zone s'ouvre dans Google Lens. Un simple toucher sans entourer referme. Pas besoin "
                + "de l'assistant.");

        section("Verrouillage");
        danger("Retirer le droit de verrouillage", "À faire avant de désinstaller l'appli", v -> {
            Actions.removeLock(this);
            Toast.makeText(this, "Droit de verrouillage retiré", Toast.LENGTH_SHORT).show();
        });
        note("« Verrouiller l'écran » utilise le droit administrateur de l'appareil, limité au "
                + "verrouillage. Ensuite, certains téléphones demandent le code au lieu de l'empreinte.");
    }

    private void pageFavoris() {
        // ---------------------------------------------------------- favoris
        section("Favoris ★");
        toggle("Compléter automatiquement", "Avec les applis les plus utilisées", store.autoFavorites(),
                on -> store.setFlag("autoFav", on));
        slider("Nombre de favoris", 0, 8, store.maxFav(), "%d", v -> store.setNum(Store.MAXFAV, v));
        note("Appui long sur une appli : l'épingler en favori, l'ajouter à un dossier ou la poser "
                + "sur l'accueil.");

        // ---------------------------------------------------------- dossiers
        section("Dossiers");
        toggle("Raccourcis en cercle", "Rester sur une appli d'un cercle ouvre ses raccourcis autour d'elle",
                store.flag("wheelShortcuts", true), on -> store.setFlag("wheelShortcuts", on));
        toggle("Deux anneaux au plus", "Les icônes du cercle rapetissent pour tout faire tenir sur deux anneaux",
                store.flag("twoRings", true), on -> store.setFlag("twoRings", on));
        colorChoice("Fond du cercle", ZONE_NAMES, ZONE_COLORS, store.folderBg(), c -> store.setNum(Store.F_BG, c));
        slider("Opacité du cercle", 0, 100, store.folderBgAlpha(), "%d %%", v -> store.setNum(Store.F_BG_ALPHA, v));
        slider("Taille des icônes", 34, 64, store.folderIcon(), "%d dp", v -> store.setNum(Store.F_ICON, v));
        slider("Taille du cercle", 70, 140, store.folderRadius(), "%d %%", v -> store.setNum(Store.F_RADIUS, v));
        toggle("Noms dans le cercle", null, store.folderLabels(), on -> store.setFlag(Store.F_LABELS, on));
        toggle("Bordure de couleur", "Sur l'icône du dossier", store.folderBorder(),
                on -> store.setFlag(Store.F_BORDER, on));
        slider("Opacité de l'icône", 0, 100, store.folderTile(), "%d %%", v -> store.setNum(Store.F_TILE_ALPHA, v));
        note("Lâcher une appli sur une autre crée un dossier. Pour un dossier précis (couleur, "
                + "style, forme) : le maintenir puis lâcher sur place > Personnaliser.");
    }

    private void pagePastilles() {
        // ---------------------------------------------------------- pastilles
        section("Pastilles de notification");
        badgeApp = row("", "Pour savoir quelles applis ont des notifications", accent);
        badgeApp.addView(chevron());
        clickable(badgeApp, v -> {
            try {
                startActivity(new Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS));
            } catch (ActivityNotFoundException e) {
                startActivity(new Intent(Settings.ACTION_SETTINGS));
            }
            Toast.makeText(this, "Active « Mini Launcher »", Toast.LENGTH_LONG).show();
        });
        addRow(badgeApp);
        toggle("Afficher les pastilles", null, store.badges(), on -> store.setFlag(Store.BADGES, on));
        choice("Style", new String[]{"Point", "Nombre"}, store.badgeStyle(), i -> store.setNum(Store.BADGE_STYLE, i));
        int[] badgeSwatches = Badges.COLORS.clone();
        badgeSwatches[badgeSwatches.length - 1] = accent;
        colorChoice("Couleur", Badges.COLOR_NAMES, badgeSwatches,
                store.badgeColor() == 0 ? accent : store.badgeColor(),
                c -> store.setNum(Store.BADGE_COLOR, c == accent ? 0 : (0xFF000000 | c)));
        note("L'accès aux notifications sert seulement à compter les notifications de chaque appli ; "
                + "leur contenu n'est ni lu ni gardé. S'il est grisé : Paramètres > Applis > Mini "
                + "Launcher > ⋮ > « Autoriser les paramètres restreints ». Avec cet accès, Play Protect "
                + "bloque l'installation des mises à jour : couper son analyse le temps de l'installation.");
    }

    private void pageApparence() {
        // ---------------------------------------------------------- thèmes
        section("Thème");
        card.addView(Themes.row(this, () -> showPage(currentPage)));
        note("Un thème règle d'un coup la couleur d'accent, les reflets, l'horloge, le ciel, l'aurore, "
                + "les effets de saison, les cercles, l'alphabet et les panneaux. Tout reste modifiable "
                + "ensuite, réglage par réglage.");

        // ---------------------------------------------------------- lisibilité
        section("Lisibilité");
        choice("Icônes de la barre d'état", new String[]{"Automatique", "Claires", "Foncées"}, store.barIcons(),
                i -> store.setNum(Store.BAR_ICONS, i));
        choice("Touches du bas", new String[]{"Comme la barre d'état", "Toujours claires"}, store.navKeys(),
                i -> store.setNum(Store.NAV_KEYS, i));
        choice("Texte de l'accueil", new String[]{"Automatique", "Blanc", "Noir"}, store.homeText(),
                i -> store.setNum(Store.HOME_TEXT, i));
        toggle("Voile sombre en haut", "Garde les icônes claires lisibles sur tout fond", store.topScrim(),
                on -> store.setFlag(Store.TOP_SCRIM, on));
        note("Automatique : foncé sur un fond d'écran clair, blanc sur un fond sombre. Le texte de "
                + "l'accueil comprend l'horloge et le nom des applis. Si un bandeau clair apparaît "
                + "derrière les touches du bas, choisis « Toujours claires » pour elles.");

        // ---------------------------------------------------------- icônes
        section("Icônes");
        Runnable restyle = () -> AppRepository.get(this).restyle(apps -> {
        });
        choice("Forme", Icons.SHAPES, store.iconShape(), i -> {
            store.setNum("iconShape", i);
            restyle.run();
        });
        choice("Couleurs", Icons.COLORS, store.iconColors(), i -> {
            store.setNum("iconColors", i);
            restyle.run();
        });
        java.util.List<String[]> packs = Icons.packs(this);
        String[] packNames = new String[packs.size() + 1];
        packNames[0] = "Aucun";
        int packIndex = 0;
        for (int i = 0; i < packs.size(); i++) {
            packNames[i + 1] = packs.get(i)[1];
            if (packs.get(i)[0].equals(store.iconPack())) packIndex = i + 1;
        }
        choice("Pack d'icônes", packNames, packIndex, i -> {
            store.setText("iconPack", i == 0 ? null : packs.get(i - 1)[0]);
            restyle.run();
        });
        note("La forme met toutes les icônes dans le même gabarit ; les anciennes icônes sont posées sur "
                + "une plaque claire. « Teintées » utilise le dessin à thème de l'appli quand elle en a un. "
                + "Un pack d'icônes s'installe depuis le Play Store, puis se choisit ici ; les applis qu'il "
                + "ne connaît pas gardent leur icône. Le changement se voit au retour sur l'accueil.");

        // ---------------------------------------------------------- noms
        section("Noms des applis");
        choice("Police", Store.LABEL_FONTS, store.labelFont(), i -> store.setNum("labelFont", i));
        slider("Taille", 9, 16, store.labelSize(), "%d", v -> store.setNum("labelSize", v));
        toggle("Sur deux lignes", "Les noms longs passent à la ligne au lieu d'être coupés",
                store.labelTwoLines(), on -> store.setFlag("labelTwoLines", on));

        // ---------------------------------------------------------- fond d'écran
        section("Fond d'écran");
        slider("Assombrir le fond", 0, 80, store.wallDim(), "%d %%", v -> store.setNum("wallDim", v));
        toggle("Voile sombre en bas", "Dégradé qui détache les icônes du bas de l'écran",
                store.bottomScrim(), on -> store.setFlag("bottomScrim", on));

        // ---------------------------------------------------------- ambiances
        section("Ambiance");
        action("Appliquer une ambiance", "Couleur d'accent, dossiers et alphabet assortis, en un toucher",
                v -> Menus.choose(this, "Ambiance", AMBIANCE_NAMES, -1, i -> {
                    store.setNum(Store.ACCENT, AMBIANCES[i][0]);
                    store.setNum(Store.F_BG, AMBIANCES[i][1]);
                    store.setNum(Store.STRIP_BG, AMBIANCES[i][1]);
                    store.setNum(Store.STRIP_FG, 0xFFFFFFFF);
                    restyle.run();
                    recreate();
                }));
        choice("Thème des réglages", SETTINGS_THEMES, store.num("settingsTheme", 0), i -> {
            store.setNum("settingsTheme", i);
            recreate();
        });

        // ---------------------------------------------------------- fond en 3D
        section("Fond d'écran en 3D");
        choice("Effet", Relief.NAMES, store.num("relief", 1), i -> {
            store.setNum("relief", i);
            if (i >= 2 && !Relief.hasPhoto(this)) pickRelief();
        });
        slider("Force du relief", 30, 200, store.num("reliefForce", 100), "%d %%", v -> store.setNum("reliefForce", v));
        action("Choisir la photo", "Un sujet bien détaché du fond donne le plus de relief", v -> pickRelief());
        action("Mettre aussi la photo en fond du téléphone", "Remplace le fond actuel : la même image reste "
                + "visible quand une appli s'ouvre", v -> {
            if (!Relief.hasPhoto(this)) {
                Toast.makeText(this, "Choisis d'abord une photo", Toast.LENGTH_SHORT).show();
                return;
            }
            Relief.toSystem(this, ok -> Toast.makeText(this, ok ? "Fond du téléphone changé"
                    : "Le téléphone a refusé le changement", Toast.LENGTH_SHORT).show());
        });
        note("Incline le téléphone : le proche glisse devant le lointain. Les lumières flottent sur ton fond "
                + "actuel. La photo reste sur le téléphone.");

        // ---------------------------------------------------------- effets
        section("Effets");
        accentChoice();
        slider("Assombrissement", 0, 90, store.dimPercent(), "%d %%", v -> store.setNum(Store.DIM, v));
        choice("Animations", new String[]{"Aucune", "Normales", "Rapides", "Lentes"}, store.speed(),
                i -> store.setNum(Store.SPEED, i));
        toggle("Vibrations", null, store.haptic(), on -> store.setFlag(Store.HAPTIC, on));
        toggle("Vibrations fines", "Micro-tics, montée, clic net, choc sourd (Android 11+, selon le téléphone)",
                store.flag("richHaptics", true), on -> {
                    store.setFlag("richHaptics", on);
                    Haptics.reset();
                });
        choice("Ouverture des applis", new String[]{"Agrandissement depuis l'icône", "Révélation depuis l'icône"},
                store.launchAnim(), i -> store.setNum("launchAnim", i));
        toggle("Aurore", "Lueurs colorées qui ondulent lentement derrière les icônes",
                store.flag("aurora", true), on -> store.setFlag("aurora", on));
        slider("Intensité de l'aurore", 10, 100, store.num("auroraLevel", 45), "%d %%",
                v -> store.setNum("auroraLevel", v));
        toggle("Ciel vivant", "Remplace le fond d'écran par un ciel qui suit l'heure : aube, jour, "
                + "couchant, nuit étoilée avec la lune et des étoiles filantes", Sky.enabled(this),
                on -> store.setFlag("sky", on));
        choice("Effets de saison", Season.NAMES, store.num("season", 0), i -> store.setNum("season", i));
        note("Neige en hiver, pétales au printemps, lucioles l'été, feuilles en automne. Le vent suit "
                + "l'inclinaison du téléphone ; toucher le vide souffle les flocons autour du doigt.");
        toggle("Aurore au rythme de la musique", "L'aurore pulse sur les basses de la musique jouée par "
                + "le téléphone (Android demande l'accès à l'audio ; rien n'est enregistré)",
                store.flag("musicAurora", false), on -> {
                    store.setFlag("musicAurora", on);
                    if (on && checkSelfPermission(android.Manifest.permission.RECORD_AUDIO)
                            != android.content.pm.PackageManager.PERMISSION_GRANTED) {
                        requestPermissions(new String[]{android.Manifest.permission.RECORD_AUDIO}, 91);
                    }
                });
        toggle("Veille nocturne", "De 22 h à 6 h, l'accueil s'assombrit doucement et les icônes "
                + "respirent lentement", store.flag("nightMode", true), on -> store.setFlag("nightMode", on));
        toggle("Bords lumineux", "Une notification arrive sur l'accueil : la lumière fait le tour de "
                + "l'écran, de la couleur de l'appli", store.flag("edgeLight", true), on -> store.setFlag("edgeLight", on));
        toggle("Lumière au déverrouillage", "En déverrouillant sur l'accueil, la lumière fait le tour de "
                + "l'écran", store.flag("unlockLight", true), on -> store.setFlag("unlockLight", on));
        toggle("Halo des notifications", "Un halo de la couleur de l'appli pulse autour de son icône "
                + "tant qu'il y a une notification", store.flag("badgeGlow", true), on -> store.setFlag("badgeGlow", on));
        toggle("Dossiers en goutte liquide", "Le dossier fond en goutte qui s'étale jusqu'au cercle",
                store.flag("liquidOpen", true), on -> store.setFlag("liquidOpen", on));
        toggle("Animation de charge", "Un liquide lumineux monte jusqu'au niveau de la batterie quand "
                + "on branche le chargeur", store.flag("chargeFx", true), on -> store.setFlag("chargeFx", on));
        toggle("Onde de choc", "Un cercle qui s'ouvre fait onduler l'accueil derrière (Android 13+)",
                store.flag("shockwave", true), on -> store.setFlag("shockwave", on));
        toggle("Profondeur de champ", "Quand un cercle s'ouvre, l'accueil recule et devient flou",
                store.flag("depthOfField", true), on -> store.setFlag("depthOfField", on));
        toggle("Effet de profondeur", "Incliner le téléphone : les icônes flottent au-dessus du fond",
                store.flag("depth", true), on -> store.setFlag("depth", on));
        toggle("Icônes en relief 3D", "Incliner le téléphone : chaque icône pivote comme une tuile",
                store.flag("icons3d", true), on -> store.setFlag("icons3d", on));
        toggle("Secouer pour faire rebondir", "Une secousse du téléphone fait sauter les icônes en gelée",
                store.flag("shakeFx", true), on -> store.setFlag("shakeFx", on));
        choice("Reflets sur les icônes", new String[]{"Aucun", "Brillant", "Holographique"},
                store.num("glint", 1), i -> store.setNum("glint", i));
        note("Le reflet glisse sur les icônes quand on incline le téléphone, et un éclat les balaie "
                + "au retour sur l'accueil.");
        toggle("Flou derrière les panneaux", "Menus et recherche façon verre dépoli (Android 12+, "
                + "si le téléphone l'autorise)", store.blur(), on -> store.setFlag("blur", on));
    }

    private static final int PICK_RELIEF = 92;

    private void pickRelief() {
        Intent i = android.os.Build.VERSION.SDK_INT >= 33 ? new Intent(android.provider.MediaStore.ACTION_PICK_IMAGES)
                : new Intent(Intent.ACTION_GET_CONTENT).addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("image/*");
        try {
            startActivityForResult(i, PICK_RELIEF);
        } catch (ActivityNotFoundException e) {
            Toast.makeText(this, "Aucune galerie trouvée", Toast.LENGTH_SHORT).show();
        }
    }

    @Override
    protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (request != PICK_RELIEF || result != RESULT_OK || data == null || data.getData() == null) return;
        Toast.makeText(this, "Calcul du relief…", Toast.LENGTH_SHORT).show();
        Relief.importPhoto(this, data.getData(), ok -> {
            if (ok && store.num("relief", 1) < 2) store.setNum("relief", 2);
            Toast.makeText(this, ok ? "Photo en relief prête sur l'accueil" : "Cette image n'a pas pu être lue",
                    Toast.LENGTH_SHORT).show();
            if (ok && !isDestroyed()) recreate();
        });
    }

    private void pagePanneaux() {
        // ---------------------------------------------------------- panneaux
        section("Panneaux et recherche");
        choice("Thème des panneaux", Sheet.THEMES, store.panelTheme(), i -> store.setNum(Store.PANEL_THEME, i));
        slider("Opacité", 50, 100, store.panelAlpha(), "%d %%", v -> store.setNum(Store.PANEL_ALPHA, v));
        slider("Arrondi des coins", 8, 36, store.panelRadius(), "%d dp", v -> store.setNum(Store.PANEL_RADIUS, v));
        choice("Recherche : position", new String[]{"En bas", "En haut", "Au milieu"}, store.searchPos(),
                i -> store.setNum(Store.SEARCH_POS, i));
        toggle("Contacts dans la recherche", "Sous les applis : toucher ouvre la fiche, avec Appeler et SMS",
                store.searchContacts(), on -> store.setFlag("searchContacts", on));
        toggle("Une seule appli trouvée : l'ouvrir", "Après une courte pause dans la frappe",
                store.searchAutoOpen(), on -> store.setFlag(Store.SEARCH_AUTO, on));
        choice("Recherche : affichage", new String[]{"Liste", "Grille d'icônes"}, store.searchGrid() ? 1 : 0,
                i -> store.setFlag(Store.SEARCH_GRID, i == 1));
        toggle("Panneaux vivants", "Lumières de la recherche, des menus, dossiers, alphabet, mosaïque, arc et réglages",
                store.flag("searchFx", true), on -> store.setFlag("searchFx", on));
        note("Les panneaux : recherche, menus d'appui long, choix d'applis, de couleurs, de widgets. "
                + "Le bouton Accueil ou Retour les ferme.");
        section("Clavier du launcher");
        toggle("Clavier du launcher", "Dans la recherche et les panneaux : le même verre, les mêmes lumières",
                store.flag("keysOn", true), on -> store.setFlag("keysOn", on));
        toggle("Écrire en glissant", "Trace le mot de lettre en lettre sans lever le doigt : applis, contacts et mots français",
                store.flag("keysSwipe", true), on -> store.setFlag("keysSwipe", on));
        choice("Lumière des touches", Keys.LIGHTS, store.num("keysLight", 0), i -> store.setNum("keysLight", i));
        toggle("Effets de frappe", "Lettres qui s'envolent, étincelles, combo quand tu tapes vite",
                store.flag("keysFx", true), on -> store.setFlag("keysFx", on));
        action("Régler la taille au doigt", "Étire les bords du clavier, déplace-le, essaie-le", v -> tryKeys());
        slider("Largeur", Keys.WIDE_MIN / 10, 100, Keys.wide(store) / 10, "%d %%", v -> store.setNum("keysWide", v * 10));
        slider("Hauteur des touches", Keys.ROW_MIN, Keys.ROW_MAX, store.num("keysHeight", 52), "%d dp", v -> store.setNum("keysHeight", v));
        slider("Hauteur au-dessus du bas", 0, Keys.LIFT_MAX, store.num("keysLift", 0), "%d dp", v -> store.setNum("keysLift", v));
        slider("Espace entre les touches", 1, 10, store.num("keysGap", 5), "%d dp", v -> store.setNum("keysGap", v));
        slider("Taille des lettres", 14, 28, store.num("keysText", 21), "%d dp", v -> store.setNum("keysText", v));
        int side = store.num("keysSide", 500);
        choice("Côté (clavier réduit)", new String[]{"À gauche", "Au milieu", "À droite"}, side < 250 ? 0 : side > 750 ? 2 : 1,
                i -> store.setNum("keysSide", i * 500));
        note("Dans la recherche, maintiens la touche ⌨ pour régler la taille directement. "
                + "Il ne sert que dans le launcher et n'enregistre rien. Appui long sur une lettre : accents et "
                + "chiffres. Glisser sur la barre d'espace déplace le curseur, glisser à gauche depuis « effacer » "
                + "vide le champ. La touche ⌨ passe au clavier du "
                + "téléphone (emoji, dictée).");
    }

    private ScrollView pageScroll() {
        android.view.ViewParent p = page == null ? null : page.getParent();
        while (p != null && !(p instanceof ScrollView)) p = p.getParent();
        return (ScrollView) p;
    }

    /** Un champ d'essai, avec le clavier prêt à être étiré. */
    private void tryKeys() {
        if (!Keys.enabled(this)) {
            android.widget.Toast.makeText(this, "Active d'abord le clavier du launcher", android.widget.Toast.LENGTH_SHORT).show();
            return;
        }
        Sheet s = new Sheet(this, "Taille du clavier");
        s.addSearch("Essaie-le ici");
        s.closed = () -> { // les curseurs de la page reprennent la taille réglée au doigt
            if (isFinishing() || currentPage < 0) return;
            int at = pageScroll() == null ? 0 : pageScroll().getScrollY();
            showPage(currentPage);
            ScrollView now = pageScroll();
            if (now != null) now.post(() -> now.scrollTo(0, at));
        };
        s.show();
        s.typeNow();
        if (s.keys != null) s.keys.edit();
    }

    // ------------------------------------------------------------ structure

    private int px(float v) {
        return (int) (v * dp);
    }

    static final String[] CLOCK_STYLES = {"Classique", "Fine (grands chiffres légers)", "Grasse",
            "Empilée (heures sur minutes)", "Date en tête", "Carte (fond arrondi)", "Numérique",
            "Une ligne (heure · date)"};

    /** « Au toucher » : l'horloge du téléphone par défaut, ou une appli au choix. */
    private void clockAppRow() {
        String key = store.clockApp();
        String name = "Horloge (par défaut)";
        if (key != null) {
            for (AppRepository.AppEntry e : AppRepository.get(this).cached()) {
                if (Store.key(e.component).equals(key)) name = e.label;
            }
        }
        LinearLayout r = row("Au toucher, ouvrir", null, TEXT);
        r.addView(valueText(name));
        clickable(r, v -> Menus.choose(this, "Toucher l'horloge ouvre", new String[]{"Horloge (par défaut)",
                "Choisir une appli…"}, key == null ? 0 : 1, i -> {
            if (i == 0) {
                store.setText("clockApp", null);
                showPage(currentPage);
            } else {
                Menus.pickApp(this, "Appli ouverte par l'horloge", AppRepository.get(this).cached(), app -> {
                    store.setText("clockApp", Store.key(app.component));
                    showPage(currentPage);
                });
            }
        }));
        addRow(r);
    }

    private void pageMiseAJour() {
        section("Mise à jour");
        String local = Store.version(this);
        LinearLayout r = row("Version installée : " + local, "Recherche de la dernière version…", accent);
        TextView sub = (TextView) ((LinearLayout) r.getChildAt(0)).getChildAt(1);
        TextView title = (TextView) ((LinearLayout) r.getChildAt(0)).getChildAt(0);
        Updater.Info[] found = {null};
        boolean[] busy = {true};
        Runnable check = () -> {
            busy[0] = true;
            sub.setText("Recherche de la dernière version…");
            Updater.check((info, error) -> {
                busy[0] = false;
                found[0] = null;
                if (info == null) {
                    sub.setText(error + " · toucher pour réessayer");
                } else if (Updater.newer(info.version, local)) {
                    found[0] = info;
                    title.setText("Installer la version " + info.version);
                    sub.setText("Version installée : " + local + " · " + (info.size / 1024) + " Ko · toucher pour installer");
                } else {
                    title.setText("Version installée : " + local);
                    sub.setText("C'est la dernière (" + info.version + ") · toucher pour revérifier");
                }
            });
        };
        clickable(r, v -> {
            if (busy[0]) return;
            Updater.Info info = found[0];
            if (info == null) {
                check.run();
                return;
            }
            if (!Updater.canInstall(this)) {
                Toast.makeText(this, "Autorise « Installer des applis inconnues », puis reviens toucher Installer",
                        Toast.LENGTH_LONG).show();
                Updater.askInstallPermission(this);
                return;
            }
            busy[0] = true;
            sub.setText("Téléchargement… 0 %");
            Updater.install(this, info, new Updater.Progress() {
                @Override
                public void update(int percent) {
                    sub.setText(percent >= 100 ? "Installation…" : "Téléchargement… " + percent + " %");
                }

                @Override
                public void failed(String error) {
                    busy[0] = false;
                    sub.setText("Échec : " + error + " · toucher pour réessayer");
                }
            });
        });
        addRow(r);
        note("La nouvelle version est téléchargée depuis GitHub et installée par Android, qui "
                + "demande une confirmation. La première fois, autorise « Installer des applis "
                + "inconnues » pour Mini Launcher. Si l'installation est bloquée, désactive l'analyse "
                + "Play Protect le temps de la mise à jour. Le launcher redémarre ensuite tout seul.");
        check.run();
    }

    private void header() {
        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.setPadding(px(4), px(10), 0, px(10));
        android.widget.ImageView logo = new android.widget.ImageView(this);
        logo.setImageDrawable(getApplicationInfo().loadIcon(getPackageManager()));
        LinearLayout.LayoutParams ll = new LinearLayout.LayoutParams(px(58), px(58));
        ll.rightMargin = px(16);
        head.addView(logo, ll);
        LinearLayout titles = new LinearLayout(this);
        titles.setOrientation(LinearLayout.VERTICAL);
        TextView title = text("Mini Launcher", 28, TEXT);
        title.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        title.setIncludeFontPadding(false);
        titles.addView(title);
        // Version dans une petite pastille de la couleur d'accent.
        TextView sub = text("Réglages  ·  version " + Store.version(this), 12.5f, accent);
        sub.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        sub.setPadding(px(10), px(4), px(10), px(4));
        GradientDrawable chip = new GradientDrawable();
        chip.setColor((accent & 0x00FFFFFF) | 0x24000000);
        chip.setCornerRadius(px(12));
        sub.setBackground(chip);
        LinearLayout.LayoutParams sl = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        sl.topMargin = px(7);
        titles.addView(sub, sl);
        head.addView(titles, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        page.addView(head);
    }

    private void section(String name) {
        TextView t = text(name.toUpperCase(), 12, accent);
        t.setLetterSpacing(0.1f);
        t.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        t.setPadding(px(14), px(24), 0, px(9));
        page.addView(t);

        card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(CARD);
        bg.setCornerRadius(px(22));
        bg.setStroke(Math.max(1, px(0.8f)), STROKE);
        card.setBackground(bg);
        card.setClipToOutline(true);
        card.setForeground(new Fx.EdgeLight(card, dp, px(22), currentPage >= 0 ? tileColor(currentPage) : accent));
        page.addView(card);

        footer = new LinearLayout(this);
        footer.setOrientation(LinearLayout.VERTICAL);
        page.addView(footer);
    }

    private void note(String s) {
        TextView t = text(s, 13, MUTED);
        t.setLineSpacing(0, 1.15f);
        t.setPadding(px(14), px(8), px(14), 0);
        footer.addView(t);
    }

    private void addRow(View row) {
        if (card.getChildCount() > 0) {
            View line = new View(this);
            line.setBackgroundColor(DIVIDER);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, Math.max(1, px(0.7f)));
            lp.leftMargin = px(18);
            card.addView(line, lp);
        }
        card.addView(row);
    }

    private TextView text(String s, float sp, int color) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        t.setTextColor(color);
        return t;
    }

    /** Une ligne : titre (et sous-titre) à gauche, un élément à droite. */
    private LinearLayout row(String title, String subtitle, int titleColor) {
        LinearLayout r = new LinearLayout(this);
        r.setOrientation(LinearLayout.HORIZONTAL);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setMinimumHeight(px(58));
        r.setPadding(px(18), px(12), px(16), px(12));
        LinearLayout left = new LinearLayout(this);
        left.setOrientation(LinearLayout.VERTICAL);
        left.addView(text(title, 16, titleColor));
        if (subtitle != null) {
            TextView sub = text(subtitle, 13, MUTED);
            sub.setPadding(0, px(2), 0, 0);
            left.addView(sub);
        }
        r.addView(left, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        return r;
    }

    private void clickable(View v, View.OnClickListener l) {
        GradientDrawable mask = new GradientDrawable();
        mask.setColor(Color.WHITE);
        v.setBackground(new RippleDrawable(ColorStateList.valueOf(RIPPLE), null, mask));
        v.setOnClickListener(l);
    }

    private TextView valueText(String s) {
        TextView t = text(s, 14, accent);
        t.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        t.setSingleLine(true);
        t.setEllipsize(TextUtils.TruncateAt.END);
        t.setMaxWidth(px(170));
        t.setPadding(px(11), px(5), px(11), px(5));
        t.setBackground(chipBg());
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.leftMargin = px(10);
        t.setLayoutParams(lp);
        return t;
    }

    /** Fond des valeurs : pastille de la couleur d'accent, très légère. */
    private GradientDrawable chipBg() {
        GradientDrawable g = new GradientDrawable();
        g.setColor((accent & 0x00FFFFFF) | 0x1F000000);
        g.setCornerRadius(px(12));
        return g;
    }

    private TextView chevron() {
        TextView t = text("›", 22, SUBTLE);
        t.setPadding(px(8), 0, 0, px(2));
        return t;
    }

    // ------------------------------------------------------------ types de lignes

    interface Toggle {
        void set(boolean on);
    }

    interface IntSetter {
        void set(int v);
    }

    private void action(String title, String subtitle, View.OnClickListener l) {
        LinearLayout r = row(title, subtitle, accent);
        r.addView(chevron());
        clickable(r, l);
        addRow(r);
    }

    private void danger(String title, String subtitle, View.OnClickListener l) {
        LinearLayout r = row(title, subtitle, DANGER);
        clickable(r, l);
        addRow(r);
    }

    private void toggle(String title, String subtitle, boolean value, Toggle onChange) {
        LinearLayout r = row(title, subtitle, TEXT);
        Switch s = new Switch(this);
        s.setChecked(value);
        // Interrupteur en pilule : piste pleine de la couleur d'accent, bouton blanc.
        GradientDrawable knob = new GradientDrawable();
        knob.setShape(GradientDrawable.OVAL);
        knob.setColor(Color.WHITE);
        knob.setSize(px(22), px(22));
        s.setThumbDrawable(new android.graphics.drawable.InsetDrawable(knob, px(3)));
        GradientDrawable trackOn = new GradientDrawable();
        trackOn.setColor(accent);
        trackOn.setCornerRadius(px(14));
        GradientDrawable trackOff = new GradientDrawable();
        trackOff.setColor(OFF);
        trackOff.setCornerRadius(px(14));
        android.graphics.drawable.StateListDrawable track = new android.graphics.drawable.StateListDrawable();
        track.addState(new int[]{android.R.attr.state_checked}, trackOn);
        track.addState(new int[]{}, trackOff);
        s.setTrackDrawable(track);
        s.setThumbTintList(null);
        s.setTrackTintList(null);
        s.setSwitchMinWidth(px(50));
        LinearLayout mine = card;
        s.setOnCheckedChangeListener((b, on) -> {
            onChange.set(on);
            // Réglage allumé : la lumière fait le tour de sa carte.
            if (on && PanelFx.enabled(store)) ((Fx.EdgeLight) mine.getForeground()).play(0);
        });
        r.addView(s);
        clickable(r, v -> s.toggle());
        addRow(r);
    }

    private void slider(String title, int min, int max, int value, String format, IntSetter onChange) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(0, px(12), 0, px(8));
        LinearLayout top = new LinearLayout(this);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setPadding(px(18), 0, px(18), 0);
        top.addView(text(title, 16, TEXT), new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        top.setGravity(Gravity.CENTER_VERTICAL);
        TextView val = text(String.format(format, value), 14, accent);
        val.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        val.setPadding(px(11), px(4), px(11), px(4));
        val.setBackground(chipBg());
        top.addView(val);
        box.addView(top);
        SeekBar bar = new SeekBar(this);
        bar.setMax(max - min);
        bar.setProgress(Math.max(0, Math.min(max - min, value - min)));
        bar.setProgressTintList(ColorStateList.valueOf(accent));
        bar.setThumbTintList(ColorStateList.valueOf(accent));
        bar.setProgressBackgroundTintList(ColorStateList.valueOf(OFF));
        bar.setPadding(px(18), px(10), px(18), px(4));
        bar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar s, int p, boolean fromUser) {
                val.setText(String.format(format, p + min));
                if (fromUser) onChange.set(p + min);
            }

            @Override
            public void onStartTrackingTouch(SeekBar s) {
            }

            @Override
            public void onStopTrackingTouch(SeekBar s) {
            }
        });
        box.addView(bar);
        addRow(box);
    }

    private void choice(String title, String[] options, int index, IntSetter onChange) {
        LinearLayout r = row(title, null, TEXT);
        TextView val = valueText(options[Math.max(0, Math.min(options.length - 1, index))]);
        r.addView(val);
        r.addView(chevron());
        int[] cur = {index};
        clickable(r, v -> Menus.choose(this, title, options, cur[0], which -> {
            cur[0] = which;
            onChange.set(which);
            val.setText(options[which]);
        }));
        addRow(r);
    }

    private void gestureChoice(int index) {
        String key = Actions.GESTURES[index];
        String title = Actions.GESTURE_NAMES[index];
        LinearLayout r = row(title, null, TEXT);
        TextView val = valueText("");
        r.addView(val);
        r.addView(chevron());
        Runnable update = () -> {
            int action = Actions.actionFor(this, key);
            String t = Actions.NAMES[action];
            if (action == Actions.OPEN_APP) t = appName(store.text(key + "App"));
            if (action == Actions.NONE) t = "—";
            val.setText(t);
            val.setTextColor(action == Actions.NONE ? MUTED : accent);
        };
        update.run();
        clickable(r, v -> Menus.choose(this, title, Actions.NAMES, Actions.actionFor(this, key), which -> {
            if (which == Actions.OPEN_APP) {
                Menus.pickApp(this, "Appli à ouvrir", AppRepository.get(this).cached(), app -> {
                    store.setText(key + "App", Store.key(app.component));
                    store.setNum(key, Actions.OPEN_APP);
                    update.run();
                });
            } else {
                store.setNum(key, which);
                update.run();
                if (which == Actions.LOCK && !Actions.lockAllowed(this)) Actions.lock(this);
            }
        }));
        addRow(r);
    }

    private void drawingRows() {
        java.util.List<Object[]> list = Drawings.entries(this);
        if (list.isEmpty()) {
            LinearLayout r = row("Aucun tracé appris", "Dessine sur l'accueil pour en ajouter", MUTED);
            addRow(r);
            return;
        }
        for (Object[] e : list) {
            String key = (String) e[0];
            int n = (Integer) e[1];
            LinearLayout r = row(appName(key), n + (n > 1 ? " tracés appris" : " tracé appris"), TEXT);
            if (e[2] != null) {
                android.widget.ImageView preview = new android.widget.ImageView(this);
                int size = px(40);
                preview.setImageBitmap(((android.gesture.Gesture) e[2]).toBitmap(size, size, px(4), accent));
                r.addView(preview, new LinearLayout.LayoutParams(size, size));
            }
            clickable(r, v -> Sheet.list(this, appName(key), new String[]{"Oublier ses tracés"}, which -> {
                Drawings.forget(this, key);
                showPage(currentPage);
            }));
            addRow(r);
        }
    }

    private String appName(String key) {
        if (key == null) return "(à choisir)";
        for (AppRepository.AppEntry e : AppRepository.get(this).cached()) {
            if (Store.key(e.component).equals(key)) return e.label;
        }
        return "(introuvable)";
    }

    private View swatch(int color) {
        View dot = new View(this);
        GradientDrawable g = new GradientDrawable();
        g.setShape(GradientDrawable.OVAL);
        g.setColor(color);
        g.setStroke(px(1), 0x33FFFFFF);
        dot.setBackground(g);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(px(22), px(22));
        lp.leftMargin = px(10);
        dot.setLayoutParams(lp);
        return dot;
    }

    private void colorChoice(String title, String[] names, int[] colors, int current, IntSetter onChange) {
        LinearLayout r = row(title, null, TEXT);
        View dot = swatch(0xFF000000 | current);
        r.addView(dot);
        r.addView(chevron());
        int[] cur = {current};
        clickable(r, v -> Sheet.colors(this, title, names, colors, cur[0], which -> {
            cur[0] = colors[which];
            onChange.set(colors[which]);
            ((GradientDrawable) dot.getBackground()).setColor(0xFF000000 | colors[which]);
        }));
        addRow(r);
    }

    private void accentChoice() {
        LinearLayout r = row("Couleur d'accent", store.accentAuto() ? "Automatique : suit le fond d'écran"
                : "Lettres, survol, réglages", TEXT);
        View dot = swatch(store.accent());
        r.addView(dot);
        r.addView(chevron());
        // En tête de liste : la couleur tirée du fond d'écran (elle le suit toute seule).
        String[] names = new String[ACCENT_NAMES.length + 1];
        int[] colors = new int[ACCENTS.length + 1];
        names[0] = "Automatique (fond d'écran)";
        colors[0] = Store.autoAccentColor();
        System.arraycopy(ACCENT_NAMES, 0, names, 1, ACCENT_NAMES.length);
        System.arraycopy(ACCENTS, 0, colors, 1, ACCENTS.length);
        clickable(r, v -> Sheet.colors(this, "Couleur d'accent", names, colors,
                store.accentAuto() ? colors[0] : store.accent(), which -> {
                    store.setNum(Store.ACCENT, which == 0 ? 0 : ACCENTS[which - 1]);
                    AppRepository.get(this).restyle(apps -> {
                    }); // les icônes teintées suivent
                    recreate(); // toute la page reprend la nouvelle couleur
                }));
        addRow(r);
    }

    private void versionFooter() {
        String v = "";
        try {
            PackageInfo p = getPackageManager().getPackageInfo(getPackageName(), 0);
            v = " " + p.versionName;
        } catch (Exception ignored) {
        }
        TextView t = text("Mini Launcher" + v, 12, SUBTLE);
        t.setGravity(Gravity.CENTER);
        t.setPadding(0, px(28), 0, px(8));
        page.addView(t, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));
    }
}

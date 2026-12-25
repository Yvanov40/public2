package fr.minilauncher;

import android.content.ComponentName;
import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Tout ce que l'appli mémorise : favoris épinglés, dossiers, usage, accueil, réglages. */
final class Store {

    static final int[] GROUP_COLORS = {
            0xFFFFB86B, 0xFF7EE0A1, 0xFFFF8FA3, 0xFFC9A7FF,
            0xFF6FD3FF, 0xFFFFE07A, 0xFFB3E36B, 0xFFFF9E7A};

    static final class Group {
        String name;
        int color;
        int style;  // icône : 0 grille de 4, 1 première appli, 2 initiale
        int shape;  // 0 carré arrondi, 1 rond
        boolean direct; // icônes directes : toucher une mini-icône ouvre son appli
        int openStyle; // 0 cercle, 1 colonne, 2 grille, 3 liste
        boolean showName = true;
        boolean byUsage; // ordre automatique : les plus utilisées d'abord
        int iconSize = 2; // taille des icônes dans le dossier : 0 très petites … 4 très grandes
        final List<String> apps = new ArrayList<>();

        Group(String name, int color) {
            this.name = name;
            this.color = color;
        }
    }

    private static Store instance;

    static synchronized Store get(Context context) {
        if (instance == null) {
            instance = new Store(context.getApplicationContext());
            updateAutoAccent(context); // après : elle relit Store
        }
        return instance;
    }

    private final SharedPreferences prefs;

    private Store(Context context) {
        prefs = context.getSharedPreferences("roue", Context.MODE_PRIVATE);
    }

    static String key(ComponentName cn) {
        return cn.flattenToString();
    }

    /** Un sous-dossier est rangé dans son dossier parent comme une fausse appli de ce paquet. */
    static final String SUB_PKG = "fr.minilauncher.dossier";

    static ComponentName subComponent(String folder) {
        return new ComponentName(SUB_PKG, folder);
    }

    static String subKey(String folder) {
        return key(subComponent(folder));
    }

    /** Bulles posées sur la grille comme des dossiers (clé d'élément d'accueil). */
    static final String BUBBLE_ALPHA = "bubble:alpha", BUBBLE_PEOPLE = "bubble:people",
            BUBBLE_MOSAIC = "bubble:mosaic";

    static boolean isBubble(String key) {
        return BUBBLE_ALPHA.equals(key) || BUBBLE_PEOPLE.equals(key) || BUBBLE_MOSAIC.equals(key);
    }

    /** Ni appli ni dossier : une bulle ou un widget du launcher, qui ne se range dans rien. */
    static boolean isFixed(String key) {
        return isBubble(key) || Minis.is(key);
    }

    /** Le réglage qui affiche la bulle. */
    static String bubbleFlag(String key) {
        return BUBBLE_PEOPLE.equals(key) ? "peopleOn" : BUBBLE_MOSAIC.equals(key) ? "mosaicOn" : "sphereOn";
    }

    /** Lettre de la bulle alphabet, rangée dans le cercle comme un sous-dossier. */
    static final String LETTER_PKG = "fr.minilauncher.lettre";

    static ComponentName letterComponent(String letter) {
        return new ComponentName(LETTER_PKG, letter);
    }

    static boolean isLetter(ComponentName cn) {
        return cn != null && LETTER_PKG.equals(cn.getPackageName());
    }

    /** Raccourci d'appli affiché dans un cercle (son id dans la classe du composant). */
    static final String SHORTCUT_PKG = "fr.minilauncher.raccourci";

    static boolean isShortcut(ComponentName cn) {
        return cn != null && SHORTCUT_PKG.equals(cn.getPackageName());
    }

    /** Sous-dossier ou lettre : un élément du cercle qui en ouvre un autre. */
    static boolean isNested(ComponentName cn) {
        return isSub(cn) || isLetter(cn) || Contacts.isContact(cn);
    }

    static boolean isSub(ComponentName cn) {
        return cn != null && SUB_PKG.equals(cn.getPackageName());
    }

    /** Le dossier {@code outer} contient-il {@code inner}, directement ou plus profond ? */
    boolean folderContains(String outer, String inner) {
        List<Group> gs = groups();
        java.util.ArrayDeque<String> todo = new java.util.ArrayDeque<>();
        java.util.Set<String> seen = new java.util.HashSet<>();
        todo.add(outer);
        while (!todo.isEmpty()) {
            Group g = find(gs, todo.poll());
            if (g == null || !seen.add(g.name)) continue;
            for (String k : g.apps) {
                ComponentName cn = ComponentName.unflattenFromString(k);
                if (!isSub(cn)) continue;
                if (cn.getClassName().equals(inner)) return true;
                todo.add(cn.getClassName());
            }
        }
        return false;
    }

    /** Nouveau dossier rangé dans {@code parent} (pas sur l'accueil). */
    void createSubFolder(String parent, String name) {
        List<Group> gs = groups();
        if (find(gs, name) == null) gs.add(new Group(name, GROUP_COLORS[gs.size() % GROUP_COLORS.length]));
        Group p = find(gs, parent);
        if (p != null && !p.apps.contains(subKey(name))) p.apps.add(subKey(name));
        setGroups(gs);
    }

    /** Un dossier de l'accueil va dans un autre dossier. */
    boolean nestFolder(String folder, String into) {
        if (folder.equals(into) || folderContains(folder, into)) return false;
        addToFolder(into, subKey(folder));
        List<HomeItem> items = homeItems();
        for (int i = items.size() - 1; i >= 0; i--) if (folder.equals(items.get(i).folder)) items.remove(i);
        setHomeItems(items);
        return true;
    }

    // ------------------------------------------------------------ réglages

    boolean autoFavorites() {
        return prefs.getBoolean("autoFav", true);
    }




    void setFlag(String name, boolean value) {
        prefs.edit().putBoolean(name, value).apply();
    }

    boolean flag(String name, boolean def) {
        return prefs.getBoolean(name, def);
    }

    /** « 3.9 (build 20) » : la version installée, à vérifier après une mise à jour. */
    static String version(android.content.Context c) {
        try {
            android.content.pm.PackageInfo p = c.getPackageManager().getPackageInfo(c.getPackageName(), 0);
            long code = android.os.Build.VERSION.SDK_INT >= 28 ? p.getLongVersionCode() : p.versionCode;
            return p.versionName + " (build " + code + ")";
        } catch (Exception e) {
            return "?";
        }
    }

    /** Applis liées à une appli (mini-dossier dans son menu, ex. Répondeur sous Téléphone). */
    List<String> linked(String key) {
        List<String> out = new ArrayList<>();
        String v = text("linked_" + key);
        if (v == null || v.isEmpty()) return out;
        for (String k : v.split("\n")) if (!k.isEmpty()) out.add(k);
        return out;
    }

    void setLinked(String key, List<String> keys) {
        setText("linked_" + key, keys.isEmpty() ? null : android.text.TextUtils.join("\n", keys));
    }

    int linkedStyle(String key) {
        return num("linkedStyle_" + key, 0);
    }

    String text(String name) {
        return prefs.getString(name, null);
    }

    void setText(String name, String value) {
        prefs.edit().putString(name, value).apply();
    }

    int num(String name, int def) {
        return prefs.getInt(name, def);
    }

    void setNum(String name, int value) {
        prefs.edit().putInt(name, value).apply();
    }

    // Réglages de personnalisation (valeurs par défaut au même endroit).
    static final String CLOCK = "clock", CLOCK_SIZE = "clockSize", CLOCK_ALIGN = "clockAlign",
            CLOCK_DATE = "clockDate", COLS = "cols", ROWS = "rows", ICON = "iconSize",
            LABELS = "labels", BAND = "band", ACCENT = "accent", DIM = "dim", SPEED = "speed",
            HAPTIC = "haptic", MAXFAV = "maxFav",
            SIDE = "alphaSide", ALPHA_VISIBLE = "alphaVisible",
            STRIP_H = "stripHeight", STRIP_POS = "stripPos", ZOOM = "zoom",
            STRIP_BG = "stripBg", STRIP_ALPHA = "stripAlpha", STRIP_FG = "stripFg";

    static final String F_BG = "folderBg", F_BG_ALPHA = "folderBgAlpha", F_ICON = "folderIcon",
            F_RADIUS = "folderRadius", F_LABELS = "folderLabels", F_BORDER = "folderBorder",
            F_TILE_ALPHA = "folderTile";

    int folderBg() { return num(F_BG, 0x1B1D26); }           // fond du cercle (RVB)
    int folderBgAlpha() { return num(F_BG_ALPHA, 92); }      // %
    int folderIcon() { return num(F_ICON, 46); }             // dp
    int folderRadius() { return num(F_RADIUS, 100); }        // %
    boolean folderLabels() { return flag(F_LABELS, false); }
    boolean folderBorder() { return flag(F_BORDER, true); }
    int folderTile() { return num(F_TILE_ALPHA, 80); }       // opacité du fond de l'icône, %

    static final String CC_METHOD = "ccMethod";
    static final String BAR_ICONS = "barIcons", HOME_TEXT = "homeText", TOP_SCRIM = "topScrim";

    int barIcons() { return num(BAR_ICONS, 0); }             // 0 auto, 1 claires, 2 foncées
    int homeText() { return num(HOME_TEXT, 0); }             // 0 auto, 1 blanc, 2 noir
    boolean topScrim() { return flag(TOP_SCRIM, false); }    // voile sombre en haut
    static final String BADGES = "badges", BADGE_STYLE = "badgeStyle", BADGE_COLOR = "badgeColor";

    boolean badges() { return flag(BADGES, true); }
    int badgeStyle() { return num(BADGE_STYLE, 1); }         // 0 point, 1 nombre
    int badgeColor() { return num(BADGE_COLOR, 0xFFFF5A5F); } // 0 = couleur d'accent
    static final String PANEL_THEME = "panelTheme", PANEL_ALPHA = "panelAlpha", PANEL_RADIUS = "panelRadius",
            SEARCH_TOP = "searchTop", SEARCH_GRID = "searchGrid";
    int panelTheme() { return num(PANEL_THEME, 0); }         // voir Sheet.THEMES
    int panelAlpha() { return num(PANEL_ALPHA, 100); }       // %
    int panelRadius() { return num(PANEL_RADIUS, 26); }      // dp
    boolean searchTop() { return flag(SEARCH_TOP, true); }
    static final String SEARCH_POS = "searchPos";
    int searchPos() { return num(SEARCH_POS, Sheet.CENTER); }  // Sheet.BOTTOM / TOP / CENTER
    static final String SEARCH_AUTO = "searchAuto";
    boolean searchAutoOpen() { return flag(SEARCH_AUTO, true); } // une seule appli trouvée : ouverte
    boolean searchContacts() { return flag("searchContacts", true); } // contacts dans la recherche
    boolean searchGrid() { return flag(SEARCH_GRID, true); }
    static final String ALPHA_LEARN = "alphaLearn";
    static final String DRAW_ON = "drawOn", ALPHA_ON = "alphaOn";
    boolean drawOn() { return flag(DRAW_ON, true); }         // module Lettres dessinées
    boolean alphaOn() { return flag(ALPHA_ON, true); }       // module Alphabet sur les bords
    boolean alphaLearn() { return flag(ALPHA_LEARN, true); }  // lâcher sur une lettre = appli préférée
    int usageOf(String key) {
        for (Map.Entry<String, Integer> u : usage()) if (u.getKey().equals(key)) return u.getValue();
        return 0;
    }
    static final String ICON_ALPHA = "iconAlpha", WIDGET_ALPHA = "widgetAlpha";
    int iconAlpha() { return num(ICON_ALPHA, 100); }         // % : applis et dossiers de l'accueil
    int widgetAlpha() { return num(WIDGET_ALPHA, 100); }     // % : widgets de l'accueil
    static final String HOME_LOCKED = "homeLocked";
    boolean homeLocked() { return flag(HOME_LOCKED, false); } // disposition figée : rien ne bouge
    static final String KEEP_ALIVE = "keepAlive";
    boolean keepAlive() { return flag(KEEP_ALIVE, true); }
    static final String NAV_KEYS = "navKeys";
    int navKeys() { return num(NAV_KEYS, 0); }               // 0 comme la barre d'état, 1 toujours claires

    int ccMethod() { return num(CC_METHOD, 0); }             // voir Shade.METHODS

    int stripHeight() { return num(STRIP_H, 55); }           // % de la hauteur utile
    int stripPos() { return num(STRIP_POS, 55); }            // centre, % de la hauteur utile
    int zoom() { return num(ZOOM, 2); }                      // 0 aucun, 1 léger, 2 normal, 3 fort
    int stripBg() { return num(STRIP_BG, 0x1B1D26); }        // couleur RVB de la zone
    int stripAlpha() { return num(STRIP_ALPHA, 88); }        // opacité de la zone, %
    int stripFg() { return num(STRIP_FG, 0xFFFFFFFF); }      // couleur des lettres

    int alphaSide() { return num(SIDE, 0); }                 // 0 les deux, 1 gauche, 2 droite
    boolean alphaVisible() { return flag(ALPHA_VISIBLE, true); }

    boolean clock() { return flag(CLOCK, true); }
    int clockSize() { return num(CLOCK_SIZE, 60); }          // sp
    int clockAlign() { return num(CLOCK_ALIGN, 0); }         // 0 gauche, 1 centre, 2 droite
    boolean clockDate() { return flag(CLOCK_DATE, true); }
    int clockStyle() { return num("clockStyle", 0); }
    /** Appli ouverte en touchant l'horloge (null : l'horloge du téléphone). */
    String clockApp() { return text("clockApp"); }
    int cols() { return num(COLS, 4); }
    int rowsSetting() { return num(ROWS, 0); }               // 0 = automatique
    int iconSize() { return num(ICON, 52); }                 // dp
    boolean labels() { return flag(LABELS, true); }
    int band() { return num(BAND, 18); }                     // % de la largeur
    /** 0 enregistré = automatique : la couleur d'accent suit le fond d'écran. */
    int accent() {
        int v = num(ACCENT, 0xFF8FA6FF);
        return v == 0 ? autoAccent : v;
    }
    boolean accentAuto() { return num(ACCENT, 0xFF8FA6FF) == 0; }
    private static int autoAccent = 0xFF8FA6FF;
    static int autoAccentColor() { return autoAccent; }

    /** Relit la couleur du système (Android 12+ : palette tirée du fond d'écran). */
    static void updateAutoAccent(Context c) {
        if (Relief.covers(c)) { // la photo en relief remplace le fond du téléphone
            autoAccent = get(c).num("reliefTone", autoAccent);
            return;
        }
        try {
            if (android.os.Build.VERSION.SDK_INT >= 31) {
                autoAccent = c.getColor(android.R.color.system_accent1_200);
            } else if (android.os.Build.VERSION.SDK_INT >= 27) {
                android.app.WallpaperColors w = android.app.WallpaperManager.getInstance(c)
                        .getWallpaperColors(android.app.WallpaperManager.FLAG_SYSTEM);
                if (w != null) {
                    float[] hsv = new float[3];
                    android.graphics.Color.colorToHSV(w.getPrimaryColor().toArgb(), hsv);
                    hsv[1] = Math.max(0.35f, Math.min(0.6f, hsv[1]));
                    hsv[2] = 1f;
                    autoAccent = android.graphics.Color.HSVToColor(hsv);
                }
            }
        } catch (RuntimeException ignored) {
        }
    }

    // Habillage des icônes (voir Icons).
    int iconShape() { return num("iconShape", 0); }
    int iconColors() { return num("iconColors", 0); }
    String iconPack() { return text("iconPack"); }
    // Noms des applis sur l'accueil.
    int labelSize() { return num("labelSize", 12); }          // sp
    int labelFont() { return num("labelFont", 0); }           // voir LABEL_FONTS
    boolean labelTwoLines() { return flag("labelTwoLines", false); }
    static final String[] LABEL_FONTS = {"Normale", "Moyenne", "Grasse", "Fine", "Condensée", "Avec empattements"};
    static android.graphics.Typeface labelTypeface(int i) {
        switch (i) {
            case 1: return android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL);
            case 2: return android.graphics.Typeface.create("sans-serif", android.graphics.Typeface.BOLD);
            case 3: return android.graphics.Typeface.create("sans-serif-light", android.graphics.Typeface.NORMAL);
            case 4: return android.graphics.Typeface.create("sans-serif-condensed", android.graphics.Typeface.NORMAL);
            case 5: return android.graphics.Typeface.create("serif", android.graphics.Typeface.NORMAL);
            default: return android.graphics.Typeface.create("sans-serif", android.graphics.Typeface.NORMAL);
        }
    }
    // Fond d'écran.
    int wallDim() { return num("wallDim", 0); }               // % d'assombrissement de tout le fond
    boolean bottomScrim() { return flag("bottomScrim", false); }
    int launchAnim() { return num("launchAnim", 0); }         // 0 agrandissement, 1 révélation
    int dimPercent() { return num(DIM, 65); }
    int speed() { return num(SPEED, 1); }                    // 0 aucune, 1 normale, 2 rapide, 3 lente
    boolean haptic() { return flag(HAPTIC, true); }
    int maxFav() { return num(MAXFAV, 8); }

    /** Multiplicateur de durée des animations. */
    boolean blur() { return flag("blur", true); }
    int widgetRadius() { return num("widgetRadius", 18); }   // dp : coins arrondis des widgets
    int widgetPad() { return num("widgetPad", 4); }          // dp : marge autour de chaque widget
    int widgetBg() { return num("widgetBg", 0); }            // 0 aucun, 1 verre sombre, 2 verre clair            // flou du fond derrière les panneaux

    float speedFactor() {
        switch (speed()) {
            case 0: return 0f;
            case 2: return 0.6f;
            case 3: return 1.6f;
            default: return 1f;
        }
    }

    // ------------------------------------------------------------ favoris

    List<String> pinned() {
        List<String> out = new ArrayList<>();
        try {
            JSONArray a = new JSONArray(prefs.getString("pinned", "[]"));
            for (int i = 0; i < a.length(); i++) out.add(a.getString(i));
        } catch (JSONException ignored) {
        }
        return out;
    }

    boolean isPinned(String key) {
        return pinned().contains(key);
    }

    void togglePin(String key) {
        List<String> list = pinned();
        if (!list.remove(key)) list.add(key);
        prefs.edit().putString("pinned", new JSONArray(list).toString()).apply();
    }

    // ------------------------------------------------------------ usage

    /** Nombre de lancements par appli, du plus utilisé au moins utilisé. */
    List<Map.Entry<String, Integer>> usage() {
        Map<String, Integer> map = new LinkedHashMap<>();
        try {
            JSONObject o = new JSONObject(prefs.getString("counts", "{}"));
            for (Iterator<String> it = o.keys(); it.hasNext(); ) {
                String k = it.next();
                map.put(k, o.getInt(k));
            }
        } catch (JSONException ignored) {
        }
        List<Map.Entry<String, Integer>> list = new ArrayList<>(map.entrySet());
        list.sort((a, b) -> Integer.compare(b.getValue(), a.getValue()));
        return list;
    }

    void recordLaunch(String key) {
        Badges.launched(key);
        try {
            JSONObject o = new JSONObject(prefs.getString("counts", "{}"));
            o.put(key, o.optInt(key, 0) + 1);
            prefs.edit().putString("counts", o.toString()).putString("last", key).apply();
        } catch (JSONException ignored) {
        }
        // Historique des lancements, du plus récent au plus ancien (pour les applis récentes).
        try {
            JSONArray old = new JSONArray(prefs.getString("recent", "[]"));
            JSONArray now = new JSONArray();
            JSONObject first = new JSONObject();
            first.put("k", key);
            first.put("t", System.currentTimeMillis());
            now.put(first);
            for (int i = 0; i < old.length() && now.length() < 20; i++) {
                JSONObject e = old.getJSONObject(i);
                if (!key.equals(e.optString("k"))) now.put(e);
            }
            prefs.edit().putString("recent", now.toString()).apply();
        } catch (JSONException ignored) {
        }
    }

    /** Applis lancées depuis le launcher : {clé, heure}, de la plus récente à la plus ancienne. */
    List<Object[]> recentLaunches() {
        List<Object[]> out = new ArrayList<>();
        try {
            JSONArray a = new JSONArray(prefs.getString("recent", "[]"));
            for (int i = 0; i < a.length(); i++) {
                JSONObject e = a.getJSONObject(i);
                out.add(new Object[]{e.getString("k"), e.getLong("t")});
            }
        } catch (JSONException ignored) {
        }
        return out;
    }

    String last() {
        return prefs.getString("last", null);
    }

    // ------------------------------------------------------------ groupes

    List<Group> groups() {
        List<Group> out = new ArrayList<>();
        try {
            JSONArray a = new JSONArray(prefs.getString("groups", "[]"));
            for (int i = 0; i < a.length(); i++) {
                JSONObject o = a.getJSONObject(i);
                Group g = new Group(o.getString("name"), o.getInt("color"));
                g.style = o.optInt("style", 0);
                g.shape = o.optInt("shape", 0);
                g.direct = o.optBoolean("direct", false);
                g.iconSize = o.optInt("iconSize", 2);
                g.openStyle = o.optInt("openStyle", 0);
                g.showName = o.optBoolean("showName", true);
                g.byUsage = o.optBoolean("byUsage", false);
                JSONArray apps = o.getJSONArray("apps");
                for (int j = 0; j < apps.length(); j++) g.apps.add(apps.getString(j));
                out.add(g);
            }
        } catch (JSONException ignored) {
        }
        return out;
    }

    void setGroups(List<Group> groups) {
        JSONArray a = new JSONArray();
        try {
            for (Group g : groups) {
                JSONObject o = new JSONObject();
                o.put("name", g.name);
                o.put("color", g.color);
                o.put("style", g.style);
                o.put("shape", g.shape);
                o.put("direct", g.direct);
                o.put("iconSize", g.iconSize);
                o.put("openStyle", g.openStyle);
                o.put("showName", g.showName);
                o.put("byUsage", g.byUsage);
                o.put("apps", new JSONArray(g.apps));
                a.put(o);
            }
        } catch (JSONException ignored) {
        }
        String next = a.toString();
        remember(next.equals(prefs.getString("groups", "[]")));
        prefs.edit().putString("groups", next).apply();
    }

    // ------------------------------------------------------------ annuler

    private long undoAt;
    private String undoHome, undoGroups;
    static Runnable onLayoutChanged; // l'accueil propose « Annuler »

    /**
     * Avant un changement de l'accueil ou des dossiers : on garde l'état d'avant (une seule fois
     * par opération : les écritures rapprochées comptent pour une).
     */
    private void remember(boolean same) {
        if (same || restoring) return;
        long now = android.os.SystemClock.uptimeMillis();
        if (now - undoAt > 900) {
            undoHome = prefs.getString("home", "[]");
            undoGroups = prefs.getString("groups", "[]");
        }
        undoAt = now;
        if (onLayoutChanged != null) onLayoutChanged.run();
    }

    private boolean restoring;

    boolean canUndo() {
        return undoHome != null;
    }

    /** Remet l'accueil et les dossiers comme avant le dernier changement. */
    void undo() {
        if (undoHome == null) return;
        restoring = true;
        prefs.edit().putString("home", undoHome).putString("groups", undoGroups).commit();
        restoring = false;
        undoHome = null;
        undoGroups = null;
    }

    // ------------------------------------------------------------ écran d'accueil

    /** Une appli ou un widget posé sur l'écran d'accueil. col < 0 : à placer. */
    static final class HomeItem {
        boolean widget;
        String folder;   // dossier : nom du groupe
        String key;      // appli : composant
        int widgetId;    // widget : identifiant Android
        int col = -1, row = -1, w = 1, h = 1;
    }

    List<HomeItem> homeItems() {
        List<HomeItem> out = new ArrayList<>();
        try {
            JSONArray a = new JSONArray(prefs.getString("home", "[]"));
            for (int i = 0; i < a.length(); i++) {
                JSONObject o = a.getJSONObject(i);
                HomeItem it = new HomeItem();
                it.widget = o.optBoolean("widget");
                it.folder = o.has("folder") ? o.getString("folder") : null;
                it.key = o.optString("key", null);
                it.widgetId = o.optInt("id", -1);
                it.col = o.optInt("col", -1);
                it.row = o.optInt("row", -1);
                it.w = o.optInt("w", 1);
                it.h = o.optInt("h", 1);
                out.add(it);
            }
        } catch (JSONException ignored) {
        }
        return out;
    }

    void setHomeItems(List<HomeItem> items) {
        JSONArray a = new JSONArray();
        try {
            for (HomeItem it : items) {
                JSONObject o = new JSONObject();
                o.put("widget", it.widget);
                if (it.folder != null) o.put("folder", it.folder);
                if (it.key != null) o.put("key", it.key);
                o.put("id", it.widgetId);
                o.put("col", it.col);
                o.put("row", it.row);
                o.put("w", it.w);
                o.put("h", it.h);
                a.put(o);
            }
        } catch (JSONException ignored) {
        }
        String next = a.toString();
        remember(next.equals(prefs.getString("home", "[]")));
        prefs.edit().putString("home", next).apply();
    }

    boolean isOnHome(String key) {
        for (HomeItem it : homeItems()) if (!it.widget && it.folder == null && key.equals(it.key)) return true;
        return false;
    }

    /** Ajoute une appli à l'accueil (placée à la première case libre) ou l'en retire. */
    void toggleHomeApp(String key) {
        List<HomeItem> items = homeItems();
        for (HomeItem it : items) {
            if (!it.widget && it.folder == null && key.equals(it.key)) {
                items.remove(it);
                setHomeItems(items);
                return;
            }
        }
        HomeItem it = new HomeItem();
        it.key = key;
        items.add(it);
        setHomeItems(items);
    }

    // ------------------------------------------------------------ dossiers (= groupes)

    /** Nom libre : « Dossier », « Dossier 2 », … */
    String freeFolderName(String base) {
        List<Group> gs = groups();
        if (find(gs, base) == null) return base;
        for (int i = 2; ; i++) if (find(gs, base + " " + i) == null) return base + " " + i;
    }

    /** Crée un dossier avec ces applis et le pose sur l'accueil (à la première place libre). */
    void createFolder(String name, List<String> apps, int col, int row) {
        List<Group> gs = groups();
        Group g = find(gs, name);
        if (g == null) {
            g = new Group(name, GROUP_COLORS[gs.size() % GROUP_COLORS.length]);
            gs.add(g);
        }
        for (String k : apps) if (!g.apps.contains(k)) g.apps.add(k);
        setGroups(gs);
        List<HomeItem> items = homeItems();
        for (HomeItem it : items) if (name.equals(it.folder)) return;
        HomeItem it = new HomeItem();
        it.folder = name;
        it.col = col;
        it.row = row;
        items.add(it);
        setHomeItems(items);
    }

    /** Personnalisation d'un dossier ; -1 = inchangé. */
    void setFolderIconSize(String name, int size) {
        List<Group> gs = groups();
        Group g = find(gs, name);
        if (g == null) return;
        g.iconSize = size;
        setGroups(gs);
    }

    void setFolderOpenStyle(String name, int style) {
        List<Group> gs = groups();
        Group g = find(gs, name);
        if (g == null) return;
        g.openStyle = style;
        setGroups(gs);
    }

    void setFolderByUsage(String name, boolean on) {
        List<Group> gs = groups();
        Group g = find(gs, name);
        if (g == null) return;
        g.byUsage = on;
        setGroups(gs);
    }

    void setFolderShowName(String name, boolean show) {
        List<Group> gs = groups();
        Group g = find(gs, name);
        if (g == null) return;
        g.showName = show;
        setGroups(gs);
    }

    void setFolderDirect(String name, boolean direct) {
        List<Group> gs = groups();
        Group g = find(gs, name);
        if (g == null) return;
        g.direct = direct;
        setGroups(gs);
    }

    void customizeFolder(String name, int color, int style, int shape) {
        List<Group> gs = groups();
        Group g = find(gs, name);
        if (g == null) return;
        if (color != -1) g.color = color;
        if (style != -1) g.style = style;
        if (shape != -1) g.shape = shape;
        setGroups(gs);
    }

    void addToFolder(String name, String key) {
        List<Group> gs = groups();
        Group g = find(gs, name);
        if (g != null && !g.apps.contains(key)) {
            g.apps.add(key);
            setGroups(gs);
        }
    }

    /** Nouvelles applis du dossier : celles qui restent gardent leur place, les autres vont à la fin. */
    void setFolderApps(String name, List<String> apps) {
        List<Group> gs = groups();
        Group g = find(gs, name);
        if (g == null) return;
        List<String> ordered = new ArrayList<>();
        for (String k : g.apps) if (apps.contains(k)) ordered.add(k);
        for (String k : apps) if (!ordered.contains(k)) ordered.add(k);
        g.apps.clear();
        g.apps.addAll(ordered);
        setGroups(gs);
    }

    /** Déplace l'appli {@code key} à la position {@code to} dans le dossier. */
    void moveInFolder(String name, String key, int to) {
        List<Group> gs = groups();
        Group g = find(gs, name);
        if (g == null || !g.apps.remove(key)) return;
        g.apps.add(Math.max(0, Math.min(g.apps.size(), to)), key);
        setGroups(gs);
    }

    void renameFolder(String from, String to) {
        List<Group> gs = groups();
        Group g = find(gs, from);
        if (g == null || find(gs, to) != null) return;
        g.name = to;
        for (Group o : gs) {
            int i = o.apps.indexOf(subKey(from));
            if (i >= 0) o.apps.set(i, subKey(to));
        }
        setGroups(gs);
        List<HomeItem> items = homeItems();
        for (HomeItem it : items) if (from.equals(it.folder)) it.folder = to;
        setHomeItems(items);
    }

    void deleteFolder(String name) {
        List<Group> gs = groups();
        Group g = find(gs, name);
        if (g != null) gs.remove(g);
        for (Group o : gs) o.apps.remove(subKey(name));
        setGroups(gs);
        List<HomeItem> items = homeItems();
        for (int i = items.size() - 1; i >= 0; i--) if (name.equals(items.get(i).folder)) items.remove(i);
        setHomeItems(items);
    }

    /** Les dossiers n'existent que sur l'accueil : ceux qui n'y sont pas sont supprimés. */
    void pruneFolders() {
        java.util.Set<String> onHome = new java.util.HashSet<>();
        for (HomeItem it : homeItems()) if (it.folder != null) onHome.add(it.folder);
        List<Group> gs = groups();
        // Les sous-dossiers d'un dossier gardé sont gardés aussi.
        java.util.ArrayDeque<String> todo = new java.util.ArrayDeque<>(onHome);
        while (!todo.isEmpty()) {
            Group g = find(gs, todo.poll());
            if (g == null) continue;
            for (String k : g.apps) {
                ComponentName cn = ComponentName.unflattenFromString(k);
                if (isSub(cn) && onHome.add(cn.getClassName())) todo.add(cn.getClassName());
            }
        }
        boolean changed = gs.removeIf(g -> !onHome.contains(g.name));
        if (changed) setGroups(gs);
    }

    boolean isFolderOnHome(String name) {
        for (HomeItem it : homeItems()) if (name.equals(it.folder)) return true;
        return false;
    }

    void toggleFolderOnHome(String name) {
        List<HomeItem> items = homeItems();
        for (HomeItem it : items) {
            if (name.equals(it.folder)) {
                items.remove(it);
                setHomeItems(items);
                return;
            }
        }
        HomeItem it = new HomeItem();
        it.folder = name;
        items.add(it);
        setHomeItems(items);
    }

    static Group find(List<Group> groups, String name) {
        for (Group g : groups) if (g.name.equals(name)) return g;
        return null;
    }
}

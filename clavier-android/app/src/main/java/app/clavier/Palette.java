package app.clavier;

import android.content.Context;
import android.content.res.Configuration;
import android.graphics.Color;
import android.os.Build;

/** Couleurs d'un thème. Utilisées par le clavier, son panneau et l'écran de réglages. */
public final class Palette implements Cloneable {

    public static final String[] IDS = {"auto", "verre", "verrenoir", "verreblanc", "encre", "papier", "graphite", "perle", "contour", "esquisse", "piano", "domino", "machine", "galet", "onyx", "porcelaine", "ornoir", "ivoire", "clair", "sombre", "noir", "aurore", "ocean", "foret", "braise", "peche"};
    public static final String[] NOMS = {"Auto", "Verre", "Verre noir", "Verre blanc", "Encre", "Papier", "Graphite", "Perle", "Contour", "Esquisse", "Piano", "Domino", "Machine", "Galet", "Onyx", "Porcelaine", "Or noir", "Ivoire", "Clair", "Sombre", "Noir", "Aurore", "Océan", "Forêt", "Braise", "Pêche"};

    public int bg1, bg2;          // fond : dégradé du haut vers le bas
    public int key, keySpecial, keyPressed, shadow;
    public int text, dim;
    public int surFond;           // lettres hors des touches de lettres : barre du haut, touches spéciales
    public int accent, accent2;   // dégradé d'accent (entrée, trace du swipe)
    public int onAccent;
    public boolean dark;
    /** Lumière autour du clavier quand le micro écoute ; teintes de la plaque du thème Verre à gauche et à droite. */
    public int micro = 0xFFFF6B5E, teinteG = 0xFF7FA5A5, teinteD = 0xFF958CBE, plaque = 0xFF282932;
    public boolean contour;       // touches dessinées au trait
    public boolean bicolore;      // lettres d'une couleur sur les touches, d'une autre sur le fond (Piano, Domino)
    public boolean rond, relief;  // touches rondes ; touches bombées, avec un reflet
    private Palette origine;
    public boolean verre;         // vitre translucide, floutée par Android (voir Vitre)

    private Palette(boolean dark, int bg1, int bg2, int key, int special, int pressed, int text, int dim, int accent, int accent2, int onAccent) {
        this.dark = dark;
        this.bg1 = bg1; this.bg2 = bg2;
        this.key = key; this.keySpecial = special; this.keyPressed = pressed;
        this.text = surFond = text; this.dim = dim;
        this.accent = accent; this.accent2 = accent2; this.onAccent = onAccent;
        this.shadow = dark ? 0x40000000 : 0x24101828;
    }

    /** Pour les panneaux et les réglages : une seule couleur de texte, lisible partout. */
    Palette uni() {
        if (!bicolore) return this;
        try {
            Palette p = (Palette) clone();
            p.origine = this;
            p.bicolore = false;
            p.text = surFond;
            p.key = keySpecial;
            return p;
        } catch (CloneNotSupportedException e) {
            return this;
        }
    }

    /** Les vraies couleurs du clavier. */
    Palette vraie() { return origine == null ? this : origine; }

    public static boolean night(Context c) {
        return (c.getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES;
    }

    /** Le thème, avec les couleurs choisies par l'utilisateur. */
    public static Palette of(Context c, String id) {
        Palette p = base(c, id);
        android.content.SharedPreferences sp = Prefs.sp(c);
        if (Couleurs.modifie(sp, id)) p.teindre(Couleurs.choisie(sp, id, "fond"), Couleurs.choisie(sp, id, "touches"),
                Couleurs.choisie(sp, id, "lettres"), Couleurs.choisie(sp, id, "accent"), Couleurs.choisie(sp, id, "micro"));
        return p;
    }

    /** Applique les couleurs choisies ; celles qui ne le sont pas s'accordent aux autres. */
    private void teindre(Integer fond, Integer touches, Integer lettres, Integer acc, Integer mic) {
        if (acc != null) {
            accent = acc;
            accent2 = mix(acc, clair(acc) ? 0xFF000000 : 0xFFFFFFFF, 0.12f); // dégradé léger : la couleur reste celle choisie
            onAccent = lisible(acc);
        }
        if (fond != null) {
            dark = !clair(fond);
            bg1 = fond;
            bg2 = plaque = mix(fond, 0xFF000000, dark ? 0.25f : 0.06f);
            teinteG = teinteD = mix(fond, 0xFFFFFFFF, 0.4f);
            if (!verre && !contour) shadow = dark ? 0x40000000 : 0x24101828;
            if (touches == null && !bicolore) {
                key = mix(fond, 0xFFFFFFFF, dark ? 0.14f : 0.75f);
                keySpecial = dark ? mix(fond, 0xFFFFFFFF, 0.06f) : mix(fond, 0xFF000000, 0.08f);
            }
        }
        if (touches != null) {
            key = touches;
            if (!bicolore) keySpecial = mix(touches, bg2, 0.4f);
        }
        if (fond != null || touches != null) keyPressed = mix(key, accent, 0.4f);
        // sans choix, des lettres qui se lisent sur les nouvelles touches et le nouveau fond
        if (lettres != null) text = lettres;
        else if (bicolore) {
            if (contraste(text, key) < 4.5) text = lisible(key);
        } else if (contraste(text, key) < 4.5 || contraste(text, bg1) < 4.5) {
            int a = 0xFFFFFFFF, b = 0xFF161B26;
            text = Math.min(contraste(a, key), contraste(a, bg1)) >= Math.min(contraste(b, key), contraste(b, bg1)) ? a : b;
        }
        if (!bicolore) surFond = text;
        else if (fond != null) {
            keySpecial = mix(fond, clair(fond) ? 0xFF000000 : 0xFFFFFFFF, 0.1f);
            surFond = lisible(fond);
        }
        if (bicolore) { if (fond != null || touches != null) dim = entre(key, bg1); }
        else if (fond != null || touches != null || lettres != null) dim = mix(text, bg1, verre ? 0.12f : 0.35f);
        if (mic != null) micro = mic;
    }

    static double contraste(int a, int b) {
        double x = Color.luminance(a), y = Color.luminance(b);
        return (Math.max(x, y) + 0.05) / (Math.min(x, y) + 0.05);
    }

    /** Un gris qui se voit sur les deux. */
    private static int entre(int a, int b) {
        int r = 0xFF808086;
        for (int g = 0; g < 256; g += 5) {
            int x = 0xFF000000 | g << 16 | g << 8 | g;
            if (Math.min(contraste(x, a), contraste(x, b)) > Math.min(contraste(r, a), contraste(r, b))) r = x;
        }
        return r;
    }

    private static boolean clair(int c) { return contraste(c, 0xFF000000) > contraste(c, 0xFFFFFFFF); }

    private static int lisible(int fond) { return clair(fond) ? 0xFF14161D : 0xFFFFFFFF; }

    private static Palette vitre(Palette v, int plaque, int gauche, int droite) {
        v.verre = true;
        v.shadow = 0;
        v.plaque = plaque;
        v.teinteG = gauche;
        v.teinteD = droite;
        return v;
    }

    private Palette trait() { contour = true; shadow = 0; return this; }

    private Palette rond() { rond = true; return this; }

    private Palette relief() { relief = true; return this; }

    private Palette deux(int surFond) { bicolore = true; this.surFond = surFond; return this; }

    private Palette lumiere(int c) { micro = c; return this; }

    private static Palette base(Context c, String id) {
        switch (id) {
            case "verre": {
                Palette v = new Palette(true, 0xFF3A3C49, 0xFF2A2B35, 0xFF33353F, 0xFF2E3039, 0xFF8089AC, 0xFFFFFFFF, 0xFFF0F2F9, 0xFFB4BFE6, 0xFFC6CFF2, 0xFF14161D);
                v.verre = true;
                v.shadow = 0;
                return v;
            }
            // noir et blanc : l'accent et la lumière du micro aussi
            case "verrenoir":  return vitre(new Palette(true, 0xFF17171A, 0xFF0A0A0C, 0xFF0C0C0E, 0xFF000000, 0xFF77777E, 0xFFFFFFFF, 0xFFE4E4E8, 0xFFFFFFFF, 0xFFD6D6DB, 0xFF111113), 0xFF000000, 0xFF4A4A50, 0xFF303036).lumiere(0xFFFFFFFF);
            case "verreblanc": return vitre(new Palette(false, 0xFFFAFAFC, 0xFFEDEDF1, 0xFFFFFFFF, 0xFFE1E1E7, 0xFFB4B4BD, 0xFF101012, 0xFF2E2E33, 0xFF18181B, 0xFF3C3C42, 0xFFFFFFFF), 0xFFE9E9EE, 0xFFFFFFFF, 0xFFD2D2DA).lumiere(0xFF18181B);
            case "encre":      return new Palette(true, 0xFF000000, 0xFF000000, 0xFF161617, 0xFF0B0B0C, 0xFF4A4A4E, 0xFFFFFFFF, 0xFF98989E, 0xFFFFFFFF, 0xFFDADADE, 0xFF000000).lumiere(0xFFFFFFFF);
            case "papier":     return new Palette(false, 0xFFFFFFFF, 0xFFFAFAFA, 0xFFF0F0F1, 0xFFE2E2E4, 0xFFBDBDC2, 0xFF000000, 0xFF66666B, 0xFF000000, 0xFF2C2C30, 0xFFFFFFFF).lumiere(0xFF000000);
            case "graphite":   return new Palette(true, 0xFF2B2B2E, 0xFF1A1A1C, 0xFF414145, 0xFF333336, 0xFF6C6C72, 0xFFF7F7F8, 0xFFABABB1, 0xFFE8E8EB, 0xFFB9B9BF, 0xFF1A1A1C).lumiere(0xFFF2F2F4);
            case "perle":      return new Palette(false, 0xFFE9E9EC, 0xFFDADADF, 0xFFFFFFFF, 0xFFC9C9CF, 0xFFB0B0B8, 0xFF1C1C1F, 0xFF5D5D64, 0xFF3A3A3F, 0xFF66666D, 0xFFFFFFFF).lumiere(0xFF3A3A3F);
            case "contour":    return new Palette(true, 0xFF000000, 0xFF000000, 0xFF000000, 0xFF101011, 0xFF3C3C40, 0xFFFFFFFF, 0xFF9C9CA2, 0xFFFFFFFF, 0xFFE2E2E6, 0xFF000000).trait().lumiere(0xFFFFFFFF);
            case "esquisse":   return new Palette(false, 0xFFFFFFFF, 0xFFFFFFFF, 0xFFFFFFFF, 0xFFF1F1F2, 0xFFCFCFD4, 0xFF000000, 0xFF66666B, 0xFF000000, 0xFF2C2C30, 0xFFFFFFFF).trait().lumiere(0xFF000000);
            case "piano":      return new Palette(true, 0xFF0A0A0B, 0xFF000000, 0xFFFAFAF8, 0xFF1F1F21, 0xFFB9B9BD, 0xFF0A0A0B, 0xFF7C7C82, 0xFFC42B3A, 0xFF9E1F2C, 0xFFFFFFFF).deux(0xFFFAFAF8).lumiere(0xFFE04050);
            case "domino":     return new Palette(false, 0xFFFFFFFF, 0xFFF1F1F3, 0xFF141415, 0xFFE3E3E6, 0xFF5E5E64, 0xFFFFFFFF, 0xFF7C7C82, 0xFF77777E, 0xFF5C5C63, 0xFFFFFFFF).deux(0xFF141415).lumiere(0xFF141415);
            case "machine":    return new Palette(true, 0xFF232325, 0xFF121213, 0xFF050506, 0xFF0C0C0D, 0xFF55555B, 0xFFF4F4F1, 0xFFA3A3A8, 0xFFE9E9E6, 0xFFBDBDBE, 0xFF0C0C0D).trait().rond().lumiere(0xFFFFFFFF);
            case "galet":      return new Palette(false, 0xFFF1F1F0, 0xFFE3E3E2, 0xFFFFFFFF, 0xFFD5D5D5, 0xFFBCBCBE, 0xFF1A1A1B, 0xFF66666A, 0xFF1F1F21, 0xFF45454A, 0xFFFFFFFF).rond().lumiere(0xFF1F1F21);
            case "onyx":       return new Palette(true, 0xFF141416, 0xFF040405, 0xFF242428, 0xFF161619, 0xFF5B5B62, 0xFFFFFFFF, 0xFFA2A2A9, 0xFFF2F2F5, 0xFFB5B5BD, 0xFF0A0A0B).relief().lumiere(0xFFFFFFFF);
            case "porcelaine": return new Palette(false, 0xFFEDEDF0, 0xFFD9D9DF, 0xFFF8F8FA, 0xFFD3D3DA, 0xFFB5B5BE, 0xFF17171A, 0xFF5E5E66, 0xFF2D2D32, 0xFF55555C, 0xFFFFFFFF).relief().lumiere(0xFF2D2D32);
            case "ornoir":     return new Palette(true, 0xFF0D0C0B, 0xFF040404, 0xFF1C1A18, 0xFF121110, 0xFF5A4C2E, 0xFFF6EFDF, 0xFFA99C80, 0xFFDDBB70, 0xFFB48E48, 0xFF17120A).lumiere(0xFFE3BF70);
            case "ivoire":     return new Palette(false, 0xFFF6F1E7, 0xFFEAE2D3, 0xFFFFFEFA, 0xFFE0D6C4, 0xFFCDBFA6, 0xFF1D1A15, 0xFF6B6456, 0xFF1D1A15, 0xFF453E33, 0xFFFBF6EC).lumiere(0xFF1D1A15);
            case "clair":  return new Palette(false, 0xFFEEF1F6, 0xFFE3E7EF, 0xFFFFFFFF, 0xFFD3D9E4, 0xFFC5D3F2, 0xFF161B26, 0xFF5D6677, 0xFF3563E9, 0xFF7A5AF0, 0xFFFFFFFF);
            case "sombre": return new Palette(true, 0xFF1D2028, 0xFF15171D, 0xFF323743, 0xFF242832, 0xFF4B5468, 0xFFF3F5FA, 0xFF9DA6B8, 0xFF7FA8FF, 0xFFB79BFF, 0xFF0E1526);
            case "noir":   return new Palette(true, 0xFF000000, 0xFF000000, 0xFF1A1B1F, 0xFF0F1013, 0xFF383B44, 0xFFF1F1F4, 0xFF90939D, 0xFF7FD1C4, 0xFF7FA8FF, 0xFF04211D);
            case "aurore": return new Palette(true, 0xFF2A1F4A, 0xFF132B3F, 0xFF43396B, 0xFF2E2A52, 0xFF6656A0, 0xFFF7F3FF, 0xFFB3A9D6, 0xFF7CF0C8, 0xFFC08BFF, 0xFF0B2A22);
            case "ocean":  return new Palette(true, 0xFF0B2B45, 0xFF081B30, 0xFF1C4766, 0xFF12334E, 0xFF2F6D96, 0xFFEFF9FF, 0xFF93B9D2, 0xFF5BD5F5, 0xFF6E9BFF, 0xFF04202B);
            case "foret":  return new Palette(true, 0xFF17302A, 0xFF0F201E, 0xFF2A4D43, 0xFF1D3932, 0xFF437565, 0xFFF1FAF4, 0xFF9DBFB0, 0xFFB5E36B, 0xFF5AD1A0, 0xFF1A2806);
            case "braise": return new Palette(true, 0xFF35191F, 0xFF1D1118, 0xFF552D33, 0xFF3D2027, 0xFF83434A, 0xFFFFF4F0, 0xFFD0A5A3, 0xFFFF9466, 0xFFFF5F8F, 0xFF321005);
            case "peche":  return new Palette(false, 0xFFFFEDE4, 0xFFFBDDDD, 0xFFFFFFFF, 0xFFF5CDC6, 0xFFFFC4B0, 0xFF3A1D22, 0xFF8A5F62, 0xFFD9486A, 0xFFF08A4B, 0xFFFFFFFF);
            default:
        }
        boolean n = night(c);
        if (Build.VERSION.SDK_INT >= 31) {
            // couleurs du fond d'écran (Material You)
            try {
                return n
                        ? new Palette(true, sys(c, android.R.color.system_neutral1_900), sys(c, android.R.color.system_neutral1_900),
                        sys(c, android.R.color.system_neutral2_700), sys(c, android.R.color.system_neutral2_800), sys(c, android.R.color.system_accent2_600),
                        sys(c, android.R.color.system_neutral1_50), sys(c, android.R.color.system_neutral2_300),
                        sys(c, android.R.color.system_accent1_200), sys(c, android.R.color.system_accent3_200), sys(c, android.R.color.system_accent1_800))
                        : new Palette(false, sys(c, android.R.color.system_neutral1_50), sys(c, android.R.color.system_neutral2_100),
                        sys(c, android.R.color.system_neutral1_0), sys(c, android.R.color.system_accent2_100), sys(c, android.R.color.system_accent1_200),
                        sys(c, android.R.color.system_neutral1_900), sys(c, android.R.color.system_neutral2_600),
                        sys(c, android.R.color.system_accent1_600), sys(c, android.R.color.system_accent3_500), 0xFFFFFFFF);
            } catch (Exception ignored) {
                // couleurs dynamiques absentes : thème fixe
            }
        }
        return base(c, n ? "sombre" : "clair");
    }

    private static int sys(Context c, int id) { return c.getColor(id); }

    /** Mélange de deux couleurs, t de 0 à 1. */
    public static int mix(int a, int b, float t) {
        t = Math.max(0, Math.min(1, t));
        return Color.argb((int) (Color.alpha(a) + (Color.alpha(b) - Color.alpha(a)) * t),
                (int) (Color.red(a) + (Color.red(b) - Color.red(a)) * t),
                (int) (Color.green(a) + (Color.green(b) - Color.green(a)) * t),
                (int) (Color.blue(a) + (Color.blue(b) - Color.blue(a)) * t));
    }

    /** Même couleur, opacité multipliée par t. */
    public static int alpha(int c, float t) {
        return (c & 0x00FFFFFF) | ((int) (Color.alpha(c) * Math.max(0, Math.min(1, t))) << 24);
    }
}

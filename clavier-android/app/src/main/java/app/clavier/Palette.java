package app.clavier;

import android.content.Context;
import android.content.res.Configuration;
import android.graphics.Color;
import android.os.Build;

/** Couleurs d'un thème. Utilisées par le clavier, son panneau et l'écran de réglages. */
public final class Palette {

    public static final String[] IDS = {"auto", "verre", "clair", "sombre", "noir", "aurore", "ocean", "foret", "braise", "peche"};
    public static final String[] NOMS = {"Auto", "Verre", "Clair", "Sombre", "Noir", "Aurore", "Océan", "Forêt", "Braise", "Pêche"};

    public int bg1, bg2;          // fond : dégradé du haut vers le bas
    public int key, keySpecial, keyPressed, shadow;
    public int text, dim;
    public int accent, accent2;   // dégradé d'accent (entrée, trace du swipe)
    public int onAccent;
    public boolean dark;
    public boolean verre;         // vitre translucide, floutée par Android (voir Vitre)

    private Palette(boolean dark, int bg1, int bg2, int key, int special, int pressed, int text, int dim, int accent, int accent2, int onAccent) {
        this.dark = dark;
        this.bg1 = bg1; this.bg2 = bg2;
        this.key = key; this.keySpecial = special; this.keyPressed = pressed;
        this.text = text; this.dim = dim;
        this.accent = accent; this.accent2 = accent2; this.onAccent = onAccent;
        this.shadow = dark ? 0x40000000 : 0x24101828;
    }

    public static boolean night(Context c) {
        return (c.getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES;
    }

    public static Palette of(Context c, String id) {
        switch (id) {
            case "verre": {
                Palette v = new Palette(true, 0xFF3A3C49, 0xFF2A2B35, 0xFF33353F, 0xFF2E3039, 0xFF8089AC, 0xFFFFFFFF, 0xFFD9DDEA, 0xFFB4BFE6, 0xFFC6CFF2, 0xFF14161D);
                v.verre = true;
                v.shadow = 0;
                return v;
            }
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
        return of(c, n ? "sombre" : "clair");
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

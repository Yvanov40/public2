package fr.minilauncher;

import android.content.ContentResolver;
import android.content.Context;
import android.content.res.Resources;
import android.provider.Settings;

/**
 * Luminosité de l'écran du téléphone (réglage système). Il faut le droit « Modifier les
 * paramètres système ». La position 0…1 suit l'œil (courbe), pas la valeur brute.
 */
final class Brightness {

    private Brightness() {
    }

    static boolean allowed(Context c) {
        return Settings.System.canWrite(c);
    }

    /** Valeur maximale du réglage (255 en général, plus sur certains Xiaomi). */
    static int max(Context c) {
        int max = 255;
        try {
            int id = Resources.getSystem().getIdentifier("config_screenBrightnessSettingMaximum", "integer", "android");
            if (id != 0) max = Math.max(max, Resources.getSystem().getInteger(id));
        } catch (RuntimeException ignored) {
        }
        try {
            int cur = Settings.System.getInt(c.getContentResolver(), Settings.System.SCREEN_BRIGHTNESS);
            while (cur > max) max = max * 2 + 1; // valeur actuelle plus haute : l'échelle est plus grande
        } catch (Settings.SettingNotFoundException | RuntimeException ignored) {
        }
        return max;
    }

    /** Position actuelle, de 0 à 1. */
    static float get(Context c) {
        try {
            int cur = Settings.System.getInt(c.getContentResolver(), Settings.System.SCREEN_BRIGHTNESS);
            return (float) Math.pow(Math.max(0, cur) / (double) max(c), 1 / 2.2);
        } catch (Settings.SettingNotFoundException | RuntimeException e) {
            return 0.5f;
        }
    }

    /** Règle la position (0…1) ; la luminosité automatique est coupée pour que le choix tienne. */
    static void set(Context c, float pos, int max) {
        ContentResolver cr = c.getContentResolver();
        float p = Math.max(0f, Math.min(1f, pos));
        int value = Math.max(1, Math.round((float) Math.pow(p, 2.2) * max));
        try {
            Settings.System.putInt(cr, Settings.System.SCREEN_BRIGHTNESS_MODE,
                    Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL);
            Settings.System.putInt(cr, Settings.System.SCREEN_BRIGHTNESS, value);
        } catch (RuntimeException ignored) {
        }
    }
}

package fr.minilauncher;

import android.content.Context;
import android.os.Build;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.view.HapticFeedbackConstants;
import android.view.View;

/**
 * Palette tactile : sur Android 11+ (si le moteur du téléphone le permet), des vibrations
 * composées et fines au lieu des vibrations standard. Survol : micro-tic ; ouverture : montée ;
 * lancement : clic net ; appui long : choc sourd ; fermeture : descente.
 */
final class Haptics {

    private static Boolean rich;

    private Haptics() {
    }

    private static boolean rich(Context c) {
        if (rich != null) return rich;
        rich = false;
        if (Build.VERSION.SDK_INT >= 30 && Store.get(c).flag("richHaptics", true)) {
            Vibrator v = c.getSystemService(Vibrator.class);
            if (v != null && v.hasVibrator()) {
                rich = v.areAllPrimitivesSupported(VibrationEffect.Composition.PRIMITIVE_LOW_TICK,
                        VibrationEffect.Composition.PRIMITIVE_CLICK, VibrationEffect.Composition.PRIMITIVE_QUICK_RISE,
                        VibrationEffect.Composition.PRIMITIVE_THUD);
            }
        }
        return rich;
    }

    /** Le réglage a changé : on refera le test. */
    static void reset() {
        rich = null;
    }

    /** Joue le retour tactile du type demandé (constantes de HapticFeedbackConstants). */
    static void play(View view, int type) {
        Context c = view.getContext();
        if (!Store.get(c).haptic()) return;
        if (!rich(c)) {
            view.performHapticFeedback(type);
            return;
        }
        try {
            VibrationEffect.Composition comp = VibrationEffect.startComposition();
            switch (type) {
                case HapticFeedbackConstants.CLOCK_TICK: // survol d'une appli, cran
                    comp.addPrimitive(VibrationEffect.Composition.PRIMITIVE_LOW_TICK, 0.55f);
                    break;
                case HapticFeedbackConstants.VIRTUAL_KEY: // ouverture d'un cercle
                    comp.addPrimitive(VibrationEffect.Composition.PRIMITIVE_QUICK_RISE, 0.45f);
                    break;
                case HapticFeedbackConstants.LONG_PRESS: // appui long, déplacement
                    comp.addPrimitive(VibrationEffect.Composition.PRIMITIVE_THUD, 0.7f);
                    break;
                default: // lancement d'une appli (CONFIRM) et le reste
                    comp.addPrimitive(VibrationEffect.Composition.PRIMITIVE_CLICK, 0.9f);
                    comp.addPrimitive(VibrationEffect.Composition.PRIMITIVE_LOW_TICK, 0.4f, 40);
                    break;
            }
            c.getSystemService(Vibrator.class).vibrate(comp.compose());
        } catch (RuntimeException e) {
            view.performHapticFeedback(type);
        }
    }
}

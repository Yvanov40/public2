package fr.minilauncher;

import android.app.Activity;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.service.quicksettings.TileService;
import android.widget.Toast;

/**
 * Tuile des réglages rapides « Entourer pour chercher » : disponible dans n'importe quelle
 * appli. Le volet se referme, puis Android est prié d'ouvrir sa recherche sur l'écran.
 */
public final class CircleTile extends TileService {

    /** Portes d'entrée possibles ; laquelle marche dépend du téléphone (Réglages > Gestes). */
    static final String[] METHODS = {
            "Assistant, comme l'appui long sur Home",
            "Assistant, comme la barre de navigation",
            "Assistant, comme un geste",
            "Assistant simple",
            "Recherche du système (appui long Home)",
            "Recherche du système (barre de navigation)",
            "Recherche du système (action système)"};

    /** Lance la méthode choisie. Renvoie la raison du refus, ou null si Android accepte. */
    static String why(Activity a) {
        int method = Store.get(a).num("circleMethod", 0);
        try {
            if (method <= 3) {
                // L'assistant analyse l'écran affiché ; le « type d'appel » lui dit quoi ouvrir.
                Bundle args = new Bundle();
                int[] types = {5, 7, 1};
                if (method < 3) args.putInt("invocation_type", types[method]);
                return a.showAssist(args) ? null : "l'assistant ne répond pas";
            }
            Object m = a.getSystemService("contextual_search");
            if (m == null) return "service absent";
            int[] entry = {2, 1, 9};
            m.getClass().getMethod("startContextualSearch", int.class).invoke(m, entry[method - 4]);
            return null;
        } catch (Throwable t) {
            Throwable cause = t.getCause() != null ? t.getCause() : t;
            return cause.getClass().getSimpleName() + (cause.getMessage() != null ? " : " + cause.getMessage() : "");
        }
    }

    @Override
    @SuppressWarnings("deprecation")
    public void onClick() {
        Intent i = new Intent(this, Relay.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        try {
            if (android.os.Build.VERSION.SDK_INT >= 34) {
                // Android 14+ : l'appli doit autoriser elle-même ce lancement depuis le volet.
                android.app.ActivityOptions o = android.app.ActivityOptions.makeBasic();
                o.setPendingIntentCreatorBackgroundActivityStartMode(
                        android.app.ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED);
                startActivityAndCollapse(PendingIntent.getActivity(this, 0, i,
                        PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT, o.toBundle()));
            } else {
                startActivityAndCollapse(i);
            }
        } catch (RuntimeException e) {
            Toast.makeText(this, "Tuile : lancement refusé (" + e.getClass().getSimpleName() + ")",
                    Toast.LENGTH_LONG).show();
        }
    }

    /**
     * Écran transparent d'un instant : il laisse le volet se refermer, lance la recherche sur ce
     * qui est affiché dessous, puis disparaît.
     */
    public static final class Relay extends Activity {
        private boolean called, covered;

        private void leave() {
            if (isFinishing()) return;
            finish();
            overridePendingTransition(0, 0);
        }

        @Override
        protected void onStop() {
            super.onStop();
            leave(); // la recherche est passée devant en plein écran : on s'efface
        }

        /** L'assistant passe devant (on perd la main), puis se referme (on la retrouve) : fini. */
        @Override
        public void onWindowFocusChanged(boolean hasFocus) {
            super.onWindowFocusChanged(hasFocus);
            if (!called) return;
            if (!hasFocus) covered = true;
            else if (covered) leave();
        }

        /** Rien ne s'est ouvert : un toucher referme l'écran transparent. */
        @Override
        public boolean onTouchEvent(android.view.MotionEvent e) {
            if (called) leave();
            return true;
        }

        @Override
        protected void onCreate(Bundle state) {
            super.onCreate(state);
            overridePendingTransition(0, 0);
            Handler h = new Handler(Looper.getMainLooper());
            // Le temps que le volet se referme, puis l'appel. L'écran transparent reste tant que
            // l'assistant est affiché : le fermer trop tôt le refermerait aussi.
            h.postDelayed(() -> {
                String why = why(this);
                called = true;
                if (why != null) {
                    Toast.makeText(this, "Entourer pour chercher refusé : " + why, Toast.LENGTH_LONG).show();
                    leave();
                    return;
                }
                // Si rien n'est passé devant au bout de 3 s, on ne reste pas en travers.
                h.postDelayed(() -> {
                    if (!covered) leave();
                }, 3000);
            }, 600);
        }
    }
}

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

    /** Demande à Android d'ouvrir « Entourer pour chercher ». false s'il refuse. */
    static boolean start(Context c) {
        try {
            Object m = c.getSystemService("contextual_search");
            if (m == null) return false;
            m.getClass().getMethod("startContextualSearch", int.class).invoke(m, 2);
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    @Override
    @SuppressWarnings("deprecation")
    public void onClick() {
        Intent i = new Intent(this, Relay.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        try {
            if (android.os.Build.VERSION.SDK_INT >= 34) {
                startActivityAndCollapse(PendingIntent.getActivity(this, 0, i,
                        PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT));
            } else {
                startActivityAndCollapse(i);
            }
        } catch (RuntimeException e) {
            Toast.makeText(this, "Impossible de lancer la recherche", Toast.LENGTH_SHORT).show();
        }
    }

    /**
     * Écran transparent d'un instant : il laisse le volet se refermer, lance la recherche sur ce
     * qui est affiché dessous, puis disparaît.
     */
    public static final class Relay extends Activity {
        @Override
        protected void onCreate(Bundle state) {
            super.onCreate(state);
            overridePendingTransition(0, 0);
            Handler h = new Handler(Looper.getMainLooper());
            h.postDelayed(() -> {
                if (!start(this)) {
                    Toast.makeText(this, "Android refuse « Entourer pour chercher »", Toast.LENGTH_LONG).show();
                }
                h.postDelayed(() -> {
                    finish();
                    overridePendingTransition(0, 0);
                }, 250);
            }, 450);
        }
    }
}

package fr.notes;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInstaller;
import android.widget.Toast;

/** Réponse de l'installeur d'Android pendant une mise à jour. */
public class MiseAJourRetour extends BroadcastReceiver {
    @Override
    @SuppressWarnings("deprecation")
    public void onReceive(Context c, Intent i) {
        int statut = i.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE);
        switch (statut) {
            case PackageInstaller.STATUS_PENDING_USER_ACTION: {
                // Android demande une confirmation : on affiche sa fenêtre
                Intent confirmer = i.getParcelableExtra(Intent.EXTRA_INTENT);
                if (confirmer != null) { confirmer.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK); c.startActivity(confirmer); }
                break;
            }
            case PackageInstaller.STATUS_SUCCESS:
                break; // l'appli redémarre sur la nouvelle version
            case PackageInstaller.STATUS_FAILURE_ABORTED:
                Toast.makeText(c, "Mise à jour annulée", Toast.LENGTH_SHORT).show();
                break;
            case PackageInstaller.STATUS_FAILURE_CONFLICT:
            case PackageInstaller.STATUS_FAILURE_INCOMPATIBLE:
                Toast.makeText(c, "Cette version n'a pas la même signature : sauvegarde tes notes (menu ⋯), désinstalle Notes, installe la nouvelle version puis restaure la sauvegarde.", Toast.LENGTH_LONG).show();
                break;
            default:
                String msg = i.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE);
                Toast.makeText(c, "Échec de la mise à jour" + (msg != null ? " : " + msg : ""), Toast.LENGTH_LONG).show();
        }
    }
}

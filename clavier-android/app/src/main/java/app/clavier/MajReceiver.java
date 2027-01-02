package app.clavier;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInstaller;

/** Suite de l'installation d'une mise à jour, donnée par Android. */
public final class MajReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context c, Intent i) {
        if (!MiseAJour.ACTION.equals(i.getAction())) return;
        int st = i.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE);
        if (st == PackageInstaller.STATUS_SUCCESS) return;
        boolean auto = i.getBooleanExtra("auto", false);
        if (st == PackageInstaller.STATUS_PENDING_USER_ACTION) {
            int id = i.getIntExtra(PackageInstaller.EXTRA_SESSION_ID, -1);
            Intent ask = i.getParcelableExtra(Intent.EXTRA_INTENT);
            if (auto || ask == null) {
                // il faudrait une confirmation : on n'interrompt pas, la pastille reste affichée
                try { c.getPackageManager().getPackageInstaller().abandonSession(id); } catch (Exception ignored) { }
                Prefs.sp(c).edit().putInt("majDemande", Prefs.sp(c).getInt("majVersion", 0)).apply(); // inutile de retenter tout seul
                return;
            }
            MiseAJour.aConfirmer = ask.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            // réglages fermés ou cachés : Android n'afficherait rien, la question attendra leur retour
            if (MiseAJour.ecran != null) MiseAJour.ecran.etat(100, "Android vous demande de confirmer.", false);
            return;
        }
        MiseAJour.aConfirmer = null;
        String m;
        switch (st) {
            case PackageInstaller.STATUS_FAILURE_ABORTED: m = "Installation annulée."; break;
            case PackageInstaller.STATUS_FAILURE_CONFLICT:
            case PackageInstaller.STATUS_FAILURE_INCOMPATIBLE: m = "Cette version est signée autrement : désinstallez puis réinstallez l'appli."; break;
            case PackageInstaller.STATUS_FAILURE_STORAGE: m = "Pas assez de place sur le téléphone."; break;
            case PackageInstaller.STATUS_FAILURE_BLOCKED: m = "Installation bloquée par le téléphone."; break;
            default: m = "Échec de l'installation : " + i.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE);
        }
        if (MiseAJour.ecran != null) MiseAJour.ecran.etat(0, m, true);
    }
}

package fr.minilauncher;

import android.app.Notification;
import android.os.Handler;
import android.os.Looper;
import android.service.notification.NotificationListenerService;
import android.service.notification.StatusBarNotification;

import java.util.HashMap;
import java.util.Map;

/**
 * Facultatif (« Accès aux notifications ») : compte les notifications de chaque appli pour
 * afficher des pastilles. Leur contenu n'est jamais enregistré ; il est seulement affiché dans
 * le menu de l'appli (appui long) si l'option est activée.
 */
public final class NotifService extends NotificationListenerService {

    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static NotifService instance;

    /** Notifications en cours d'une appli (les plus récentes d'abord), pour son menu. */
    static java.util.List<StatusBarNotification> of(String pkg) {
        java.util.List<StatusBarNotification> out = new java.util.ArrayList<>();
        NotifService s = instance;
        if (s == null) return out;
        try {
            StatusBarNotification[] all = s.getActiveNotifications();
            if (all != null) {
                for (StatusBarNotification sbn : all) {
                    Notification n = sbn.getNotification();
                    if (!sbn.getPackageName().equals(pkg) || sbn.isOngoing()
                            || (n.flags & Notification.FLAG_GROUP_SUMMARY) != 0) continue;
                    out.add(sbn);
                }
            }
        } catch (RuntimeException ignored) {
        }
        out.sort((a, b) -> Long.compare(b.getPostTime(), a.getPostTime()));
        return out;
    }

    static void dismiss(String key) {
        NotifService s = instance;
        if (s == null) return;
        try {
            s.cancelNotification(key);
        } catch (RuntimeException ignored) {
        }
    }

    @Override
    public void onListenerConnected() {
        instance = this;
        recount();
    }

    @Override
    public void onListenerDisconnected() {
        instance = null;
        Badges.set(new HashMap<>(), false);
    }

    @Override
    public void onNotificationPosted(StatusBarNotification sbn) {
        recount();
    }

    @Override
    public void onNotificationRemoved(StatusBarNotification sbn) {
        recount();
    }

    private void recount() {
        Map<String, Integer> counts = new HashMap<>();
        try {
            StatusBarNotification[] all = getActiveNotifications();
            if (all != null) {
                for (StatusBarNotification sbn : all) {
                    Notification n = sbn.getNotification();
                    // Ni les notifications permanentes (musique, service…), ni les résumés de groupe.
                    if (sbn.isOngoing() || (n.flags & Notification.FLAG_GROUP_SUMMARY) != 0) continue;
                    int c = n.number > 0 ? n.number : 1;
                    counts.merge(sbn.getPackageName(), c, Integer::sum);
                }
            }
        } catch (RuntimeException ignored) {
        }
        MAIN.post(() -> Badges.set(counts, true));
    }
}

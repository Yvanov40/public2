package fr.notes;

import android.app.AlarmManager;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Build;

import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Rappels des notes datées. La page envoie la liste des rappels à venir ; on garde
 * une seule alarme, réglée sur le prochain. Quand elle sonne, on affiche les rappels
 * arrivés à échéance et on règle la suivante. Reprogrammé au redémarrage du téléphone.
 */
public class Rappels extends BroadcastReceiver {
    private static final String CANAL = "rappels";
    private static final long RETARD_MAX = 12L * 3600 * 1000; // un rappel manqué (téléphone éteint) reste montré 12 h

    private static SharedPreferences prefs(Context c) { return c.getSharedPreferences("rappels", Context.MODE_PRIVATE); }

    static void enregistrer(Context c, String json) {
        prefs(c).edit().putString("liste", json).apply();
        programmer(c);
    }

    private static JSONArray liste(Context c) {
        try { return new JSONArray(prefs(c).getString("liste", "[]")); } catch (Exception e) { return new JSONArray(); }
    }

    static void programmer(Context c) {
        long maintenant = System.currentTimeMillis(), dernier = prefs(c).getLong("dernier", 0), prochain = Long.MAX_VALUE;
        JSONArray a = liste(c);
        for (int i = 0; i < a.length(); i++) {
            long at = a.optJSONObject(i).optLong("at");
            if (at > dernier && at > maintenant - RETARD_MAX && at < prochain) prochain = at;
        }
        AlarmManager am = (AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
        PendingIntent pi = PendingIntent.getBroadcast(c, 0, new Intent(c, Rappels.class).setAction("fr.notes.RAPPEL"),
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        am.cancel(pi);
        if (prochain == Long.MAX_VALUE) return;
        try {
            if (Build.VERSION.SDK_INT < 31 || am.canScheduleExactAlarms()) am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, prochain, pi);
            else am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, prochain, pi);
        } catch (SecurityException e) {
            am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, prochain, pi);
        }
    }

    @Override
    public void onReceive(Context c, Intent intent) {
        if ("fr.notes.RAPPEL".equals(intent.getAction())) sonner(c);
        programmer(c);
    }

    private static void sonner(Context c) {
        long maintenant = System.currentTimeMillis(), dernier = prefs(c).getLong("dernier", 0), nouveauDernier = dernier;
        NotificationManager nm = (NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm.getNotificationChannel(CANAL) == null) {
            NotificationChannel ch = new NotificationChannel(CANAL, "Rappels des notes", NotificationManager.IMPORTANCE_HIGH);
            ch.setDescription("À l'heure des notes datées");
            nm.createNotificationChannel(ch);
        }
        JSONArray a = liste(c);
        for (int i = 0; i < a.length(); i++) {
            JSONObject r = a.optJSONObject(i);
            long at = r.optLong("at");
            if (at <= dernier || at > maintenant + 30_000 || at < maintenant - RETARD_MAX) continue;
            String id = r.optString("id");
            Intent ouvrir = new Intent(c, MainActivity.class).putExtra("note", id)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
            PendingIntent pi = PendingIntent.getActivity(c, id.hashCode(), ouvrir, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
            String texte = r.optString("text");
            Notification.Builder b = new Notification.Builder(c, CANAL)
                    .setSmallIcon(R.drawable.ic_notif)
                    .setColor(0xFF3B5BDB)
                    .setContentTitle(r.optString("title", "Note"))
                    .setContentIntent(pi)
                    .setAutoCancel(true)
                    .setWhen(at)
                    .setShowWhen(true)
                    .setCategory(Notification.CATEGORY_REMINDER);
            if (!texte.isEmpty()) b.setContentText(texte).setStyle(new Notification.BigTextStyle().bigText(texte));
            try { nm.notify(id.hashCode(), b.build()); } catch (SecurityException ignored) { }
            nouveauDernier = Math.max(nouveauDernier, at);
        }
        prefs(c).edit().putLong("dernier", nouveauDernier).apply();
    }
}

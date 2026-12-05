package fr.lecteur

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import java.util.Calendar

/** Réveil en musique : Wire s'ouvre à l'heure choisie et lance la musique en douceur. */
object Alarm {
    val sources = listOf("liked" to "Titres likés", "mix" to "Mon mix", "resume" to "Reprendre la dernière lecture")

    private fun pending(ctx: Context) = PendingIntent.getActivity(
        ctx, 77,
        Intent(ctx, MainActivity::class.java).setAction("fr.lecteur.ALARM").putExtra("shortcut", "alarm")
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
    )

    /** Prochaine sonnerie (ms), en tenant compte de « en semaine seulement ». */
    fun next(now: Long = System.currentTimeMillis()): Long {
        val c = Calendar.getInstance().apply {
            timeInMillis = now
            set(Calendar.HOUR_OF_DAY, Settings.alarmHour); set(Calendar.MINUTE, Settings.alarmMinute)
            set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
            if (timeInMillis <= now) add(Calendar.DAY_OF_YEAR, 1)
        }
        if (Settings.alarmWeekdays) while (c.get(Calendar.DAY_OF_WEEK) == Calendar.SATURDAY || c.get(Calendar.DAY_OF_WEEK) == Calendar.SUNDAY)
            c.add(Calendar.DAY_OF_YEAR, 1)
        return c.timeInMillis
    }

    /** (Re)programme ou annule le réveil. Rend false si Android refuse les alarmes exactes. */
    fun schedule(ctx: Context): Boolean {
        val am = ctx.getSystemService(AlarmManager::class.java) ?: return false
        val pi = pending(ctx)
        am.cancel(pi)
        if (!Settings.alarmOn) return true
        return try {
            val show = PendingIntent.getActivity(ctx, 78, Intent(ctx, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
            am.setAlarmClock(AlarmManager.AlarmClockInfo(next(), show), pi)
            true
        } catch (_: SecurityException) {
            false
        }
    }

    fun label(): String {
        if (!Settings.alarmOn) return "Désactivé"
        val src = sources.firstOrNull { it.first == Settings.alarmSource }?.second ?: ""
        return "%d h %02d · %s · %s".format(Settings.alarmHour, Settings.alarmMinute,
            if (Settings.alarmWeekdays) "en semaine" else "tous les jours", src)
    }

    /** Après un redémarrage du téléphone ou une mise à jour : le réveil est reprogrammé. */
    class Receiver : BroadcastReceiver() {
        override fun onReceive(ctx: Context, intent: Intent) {
            try { schedule(ctx) } catch (_: Exception) {}
        }
    }
}

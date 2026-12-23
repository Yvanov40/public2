package fr.messagerie

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.ContactsContract
import androidx.core.app.NotificationCompat
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.concurrent.TimeUnit

/** Toutes les 15 minutes (le minimum permis par Android) : cherche les nouveaux messages et prévient. */
class Releve(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val r = Reglages(applicationContext)
        val m = r.messagerie() ?: return@withContext Result.success()
        try {
            r.relever(m).forEach { notifier(applicationContext, it) }
            Result.success()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.success() // nouvel essai au prochain passage
        }
    }

    companion object {
        fun programmer(ctx: Context) {
            WorkManager.getInstance(ctx).enqueueUniquePeriodicWork(
                "releve", ExistingPeriodicWorkPolicy.KEEP,
                PeriodicWorkRequestBuilder<Releve>(15, TimeUnit.MINUTES)
                    .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                    .build(),
            )
        }

        fun arreter(ctx: Context) {
            WorkManager.getInstance(ctx).cancelUniqueWork("releve")
        }
    }
}

fun notifier(ctx: Context, m: Message) {
    val nm = ctx.getSystemService(NotificationManager::class.java)
    nm.createNotificationChannel(NotificationChannel("messages", "Nouveaux messages", NotificationManager.IMPORTANCE_HIGH))
    val ouvrir = PendingIntent.getActivity(
        ctx, 0, Intent(ctx, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE,
    )
    nm.notify(
        m.id.hashCode(),
        NotificationCompat.Builder(ctx, "messages")
            .setSmallIcon(R.drawable.ic_notif)
            .setContentTitle(nomAppelant(ctx, m.appelant))
            .setContentText("Nouveau message vocal, ${minutes(m.duree)}")
            .setContentIntent(ouvrir)
            .setAutoCancel(true)
            .build(),
    )
}

fun minutes(s: Int) = "%d:%02d".format(s / 60, s % 60)

/** Le nom du contact, sinon le numéro. */
fun nomAppelant(ctx: Context, numero: String): String {
    if (numero.isEmpty()) return "Numéro masqué"
    if (ctx.checkSelfPermission(Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED) {
        runCatching {
            ctx.contentResolver.query(
                Uri.withAppendedPath(ContactsContract.PhoneLookup.CONTENT_FILTER_URI, Uri.encode(numero)),
                arrayOf(ContactsContract.PhoneLookup.DISPLAY_NAME), null, null, null,
            )?.use { if (it.moveToFirst()) it.getString(0) else null }
        }.getOrNull()?.let { return it }
    }
    return Numeros.lisible(numero)
}

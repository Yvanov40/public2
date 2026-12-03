package fr.lecteur

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Build
import android.widget.Toast
import androidx.core.app.NotificationCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Mise à jour automatique : la nouvelle version est téléchargée en silence, puis installée par Wire lui-même.
 * Android 12 et plus : sans fenêtre de confirmation (après la toute première mise à jour faite ainsi).
 */
object SelfUpdate {
    private const val ACTION_STATUS = "fr.lecteur.UPDATE_STATUS"
    private const val CHANNEL = "updates"

    /** Fenêtre de confirmation demandée par Android, à montrer dès que Wire est à l'écran. */
    @Volatile var confirm: Intent? = null

    private fun dir(ctx: Context) = File(ctx.cacheDir, "update").apply { mkdirs() }

    /** Télécharge la version (si elle n'est pas déjà là) ; les anciennes sont effacées. */
    suspend fun download(ctx: Context, u: Updates.Update): File = withContext(Dispatchers.IO) {
        val name = "lecteur-v${u.version}.apk"
        val f = File(dir(ctx), name)
        dir(ctx).listFiles()?.filter { it.name != name }?.forEach { it.delete() }
        if (f.exists() && f.length() > 1_000_000) return@withContext f
        val tmp = File(dir(ctx), "$name.part")
        val req = okhttp3.Request.Builder().url(u.url).header("User-Agent", "Lecteur").build()
        DownloaderImpl.instance.client.newCall(req).execute().use { r ->
            if (!r.isSuccessful) throw java.io.IOException("HTTP ${r.code}")
            tmp.outputStream().use { out -> r.body!!.byteStream().copyTo(out) }
        }
        if (tmp.length() < 1_000_000) { tmp.delete(); throw java.io.IOException("fichier incomplet") }
        tmp.renameTo(f)
        f
    }

    /** Installe le fichier par-dessus : Wire se ferme pendant l'installation. */
    fun install(ctx: Context, apk: File) {
        val app = ctx.applicationContext
        val pi = app.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setAppPackageName(app.packageName)
            if (Build.VERSION.SDK_INT >= 31) setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
        }
        val id = pi.createSession(params)
        pi.openSession(id).use { s ->
            s.openWrite("base.apk", 0, apk.length()).use { out ->
                apk.inputStream().use { it.copyTo(out) }
                s.fsync(out)
            }
            val status = PendingIntent.getBroadcast(
                app, id, Intent(app, UpdateReceiver::class.java).setAction(ACTION_STATUS),
                PendingIntent.FLAG_UPDATE_CURRENT or (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0)
            )
            s.commit(status.intentSender)
        }
    }

    /** Petit message « Wire est à jour », après l'installation (l'appli a été fermée). */
    fun notifyUpdated(ctx: Context) {
        val nm = ctx.getSystemService(NotificationManager::class.java) ?: return
        if (Build.VERSION.SDK_INT >= 26) nm.createNotificationChannel(NotificationChannel(CHANNEL, "Mises à jour", NotificationManager.IMPORTANCE_LOW))
        val open = PendingIntent.getActivity(
            ctx, 0, Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val n = NotificationCompat.Builder(ctx, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_sys_download_done)
            .setContentTitle("Wire est à jour (v${Updates.current(ctx)})")
            .setContentText("Touche pour rouvrir Wire")
            .setContentIntent(open)
            .setAutoCancel(true)
            .build()
        try { nm.notify(4242, n) } catch (_: SecurityException) {}
    }

    class UpdateReceiver : BroadcastReceiver() {
        override fun onReceive(ctx: Context, intent: Intent) {
            when (intent.action) {
                ACTION_STATUS -> when (intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
                    PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                        // Android veut une confirmation (première fois) : on l'ouvre, ou dès le retour dans Wire
                        @Suppress("DEPRECATION")
                        val i = intent.getParcelableExtra<Intent>(Intent.EXTRA_INTENT) ?: return
                        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        try { ctx.startActivity(i) } catch (_: Exception) { confirm = i }
                    }
                    PackageInstaller.STATUS_SUCCESS -> {}
                    PackageInstaller.STATUS_FAILURE_ABORTED -> {}
                    else -> Toast.makeText(
                        ctx, "Mise à jour non installée : ${intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE) ?: "erreur"}",
                        Toast.LENGTH_LONG
                    ).show()
                }
                Intent.ACTION_MY_PACKAGE_REPLACED -> notifyUpdated(ctx)
            }
        }
    }
}

package fr.trame

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Build
import android.widget.Toast
import java.io.File

/** Nouvelle version de l'appli : téléchargée puis installée par Trame lui-même. */
object SelfUpdate {
    private const val ACTION_STATUS = "fr.trame.UPDATE_STATUS"

    fun download(ctx: Context): File {
        val f = File(ctx.cacheDir, "trame-update.apk")
        val bytes = Web.get(Web.BASE + "trame.apk")
        if (bytes.size < 100_000) throw java.io.IOException("fichier incomplet")
        f.writeBytes(bytes)
        return f
    }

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
                app, id, Intent(app, Receiver::class.java).setAction(ACTION_STATUS),
                PendingIntent.FLAG_UPDATE_CURRENT or (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0)
            )
            s.commit(status.intentSender)
        }
    }

    class Receiver : BroadcastReceiver() {
        override fun onReceive(ctx: Context, intent: Intent) {
            when (intent.action) {
                ACTION_STATUS -> when (intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
                    PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                        // Android demande une confirmation (la première fois, ou avant Android 12)
                        @Suppress("DEPRECATION")
                        val i = intent.getParcelableExtra<Intent>(Intent.EXTRA_INTENT) ?: return
                        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        try { ctx.startActivity(i) } catch (_: Exception) {}
                    }
                    PackageInstaller.STATUS_SUCCESS, PackageInstaller.STATUS_FAILURE_ABORTED -> {}
                    PackageInstaller.STATUS_FAILURE_CONFLICT -> Toast.makeText(ctx,
                        "Mise à jour refusée : cette version n'a pas la même signature. Enregistrez vos documents dans un fichier, désinstallez Trame puis installez la nouvelle version.",
                        Toast.LENGTH_LONG).show()
                    else -> Toast.makeText(ctx,
                        "Mise à jour non installée : ${intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE) ?: "erreur"}",
                        Toast.LENGTH_LONG).show()
                }
                Intent.ACTION_MY_PACKAGE_REPLACED -> {
                    ctx.startActivity(Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                }
            }
        }
    }
}

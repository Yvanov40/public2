package com.yvanov40.calculatrice

import android.app.Activity
import android.app.PendingIntent
import android.content.Intent
import android.content.pm.PackageInstaller
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.widget.Toast
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

class Updater(private val activity: Activity) {

    fun checkAndInstall() {
        Thread {
            try {
                val info = fetchLatest()
                if (info == null) {
                    toast("Aucune mise à jour trouvée")
                    return@Thread
                }
                val (version, apkUrl) = info
                val current = currentVersion()
                if (compareVersions(version, current) <= 0) {
                    toast("Application à jour (v$current)")
                    return@Thread
                }
                toast("Nouvelle version v$version — téléchargement…")
                val apk = download(apkUrl)
                toast("Installation de la v$version…")
                install(apk)
            } catch (e: Exception) {
                toast("Mise à jour impossible : ${e.message ?: "erreur réseau"}")
            }
        }.start()
    }

    private fun fetchLatest(): Pair<String, String>? {
        releaseLatest()?.let { return it }
        return fallbackLatest()
    }

    // Le dépôt publie aussi d'autres applis (ex. mini-launcher-vNN) : on parcourt
    // les releases et on ne retient que celles de la calculatrice (tag « vX.Y »).
    private fun releaseLatest(): Pair<String, String>? {
        val conn = URL("https://api.github.com/repos/$REPO/releases?per_page=50")
            .openConnection() as HttpURLConnection
        try {
            conn.connectTimeout = 10000
            conn.readTimeout = 20000
            conn.setRequestProperty("User-Agent", "calculatrice-yvanov40")
            conn.setRequestProperty("Accept", "application/vnd.github+json")
            if (conn.responseCode != 200) return null
            val body = conn.inputStream.bufferedReader().use { it.readText() }
            val releases = JSONArray(body)
            var best: Pair<String, String>? = null
            for (r in 0 until releases.length()) {
                val json = releases.optJSONObject(r) ?: continue
                if (json.optBoolean("draft") || json.optBoolean("prerelease")) continue
                val rawTag = json.optString("tag_name", "").trim()
                if (!CALC_TAG.matches(rawTag)) continue
                val tag = rawTag.removePrefix("v")
                val assets = json.optJSONArray("assets") ?: continue
                for (i in 0 until assets.length()) {
                    val asset = assets.optJSONObject(i) ?: continue
                    val name = asset.optString("name", "")
                    val url = asset.optString("browser_download_url", "")
                    if (name.endsWith(".apk", true) && url.isNotEmpty()) {
                        if (best == null || compareVersions(tag, best.first) > 0) best = tag to url
                        break
                    }
                }
            }
            return best
        } finally {
            conn.disconnect()
        }
    }

    private fun fallbackLatest(): Pair<String, String>? {
        val conn = URL("https://raw.githubusercontent.com/$REPO/main/calculatrice-android/apk/version.json")
            .openConnection() as HttpURLConnection
        try {
            conn.connectTimeout = 10000
            conn.readTimeout = 20000
            conn.setRequestProperty("User-Agent", "calculatrice-yvanov40")
            if (conn.responseCode != 200) return null
            val body = conn.inputStream.bufferedReader().use { it.readText() }
            val version = JSONObject(body).optString("version", "").removePrefix("v").trim()
            if (version.isEmpty()) return null
            return version to "https://raw.githubusercontent.com/$REPO/main/calculatrice-android/apk/calculatrice-debug.apk"
        } finally {
            conn.disconnect()
        }
    }

    private fun download(url: String): File {
        val conn = URL(url).openConnection() as HttpURLConnection
        try {
            conn.connectTimeout = 10000
            conn.readTimeout = 60000
            conn.instanceFollowRedirects = true
            conn.setRequestProperty("User-Agent", "calculatrice-yvanov40")
            if (conn.responseCode !in 200..299) {
                throw RuntimeException("téléchargement (HTTP ${conn.responseCode})")
            }
            val tmp = File(activity.cacheDir, "maj-calculatrice.apk")
            conn.inputStream.use { ins ->
                tmp.outputStream().use { ins.copyTo(it) }
            }
            if (tmp.length() == 0L) throw RuntimeException("fichier téléchargé vide")
            return tmp
        } finally {
            conn.disconnect()
        }
    }

    private fun install(apk: File) {
        val pm = activity.packageManager
        if (Build.VERSION.SDK_INT >= 26 && !pm.canRequestPackageInstalls()) {
            toast("Autorise « Installer des applis inconnues » puis réappuie sur ⇩ MAJ")
            activity.startActivity(
                Intent(
                    Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    Uri.parse("package:${activity.packageName}")
                )
            )
            return
        }
        val installer = pm.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
        val sessionId = installer.createSession(params)
        installer.openSession(sessionId).use { session ->
            apk.inputStream().use { ins ->
                session.openWrite("calculatrice", 0, apk.length()).use { out ->
                    ins.copyTo(out)
                    session.fsync(out)
                }
            }
            val callback = Intent("${activity.packageName}.INSTALL_RESULT")
                .setPackage(activity.packageName)
            val pi = PendingIntent.getBroadcast(
                activity, sessionId, callback, PendingIntent.FLAG_IMMUTABLE
            )
            session.commit(pi.intentSender)
        }
    }

    private fun currentVersion(): String =
        activity.packageManager.getPackageInfo(activity.packageName, 0).versionName ?: "0"

    private fun compareVersions(a: String, b: String): Int {
        val pa = a.split('.').map { segment -> numberPart(segment) }
        val pb = b.split('.').map { segment -> numberPart(segment) }
        for (i in 0 until maxOf(pa.size, pb.size)) {
            val x = pa.getOrElse(i) { 0 }
            val y = pb.getOrElse(i) { 0 }
            if (x != y) return if (x < y) -1 else 1
        }
        return 0
    }

    private fun numberPart(segment: String): Int =
        segment.trim().takeWhile { it.isDigit() }.ifEmpty { "0" }.toInt()

    private fun toast(message: String) {
        activity.runOnUiThread {
            Toast.makeText(activity, message, Toast.LENGTH_LONG).show()
        }
    }

    companion object {
        private const val REPO = "Yvanov40/public2"
        private val CALC_TAG = Regex("""v\d+(\.\d+)*""")
    }
}

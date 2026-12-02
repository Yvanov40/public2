package fr.lecteur

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Build
import android.text.InputFilter
import android.text.InputType
import android.text.format.DateUtils
import android.view.View
import android.widget.EditText
import android.widget.FrameLayout
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.snackbar.Snackbar
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.HttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.IOException
import java.net.Inet4Address
import java.net.InetAddress
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.resume

/**
 * « Reprendre où j'en étais sur l'ordinateur » : synchronisation avec Wire pour ordinateur
 * sur le Wi-Fi de la maison, sans serveur ni compte. L'ordinateur s'annonce en mDNS (_wire._tcp),
 * le téléphone lui envoie ses données (POST /wire/sync, code à 4 chiffres) et fusionne la réponse.
 */
object Sync {
    private const val TYPE = "_wire._tcp"
    private const val PORT = 47321

    private class Target(val host: String, val port: Int, val name: String?)
    private class WrongCode : Exception()
    private class Result(val device: String, val added: Int, val last: JSONObject?, val target: Target)

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("sync", Context.MODE_PRIVATE)

    /** Sous-titre de la ligne des réglages. */
    fun subtitle(ctx: Context): String {
        val p = prefs(ctx)
        val last = p.getLong("last", 0)
        return if (last > 0) {
            "Dernière fois " + DateUtils.getRelativeTimeSpanString(last, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS) +
                (p.getString("device", null)?.let { " avec $it" } ?: "")
        } else "Même Wi-Fi, Wire ouvert sur l'ordinateur : abonnements, likes, playlists, historique et positions de lecture"
    }

    /**
     * Lance la synchronisation (demande le code la première fois).
     * [playVideo] / [playEpisode] servent à « Reprendre » ce qui était en cours sur l'ordinateur ;
     * [refresh] redessine les écrans une fois les données fusionnées.
     */
    fun start(
        a: AppCompatActivity, root: View,
        playVideo: (String) -> Unit, playEpisode: (Episode) -> Unit, refresh: () -> Unit
    ) {
        val ui = Ui(a, root, playVideo, playEpisode, refresh)
        if (prefs(a).getString("code", null).isNullOrEmpty()) askCode(ui, wrong = false) else run(ui, null)
    }

    private class Ui(
        val a: AppCompatActivity, val root: View,
        val playVideo: (String) -> Unit, val playEpisode: (Episode) -> Unit, val refresh: () -> Unit
    )

    private fun snack(ui: Ui, text: String, long: Boolean = true) {
        if (!ui.a.isFinishing) Snackbar.make(ui.root, text, if (long) Snackbar.LENGTH_LONG else Snackbar.LENGTH_SHORT).show()
    }

    private fun field(a: AppCompatActivity, input: EditText): FrameLayout {
        val d = a.resources.displayMetrics.density
        return FrameLayout(a).apply {
            setPadding((24 * d).toInt(), (8 * d).toInt(), (24 * d).toInt(), 0)
            addView(input)
        }
    }

    private fun askCode(ui: Ui, wrong: Boolean) {
        val a = ui.a
        if (a.isFinishing) return
        val input = EditText(a).apply {
            hint = "1234"
            inputType = InputType.TYPE_CLASS_NUMBER
            filters = arrayOf<InputFilter>(InputFilter.LengthFilter(4))
            setSingleLine()
        }
        MaterialAlertDialogBuilder(a)
            .setTitle(if (wrong) "Code incorrect" else "Code de l'ordinateur")
            .setMessage(
                (if (wrong) "Le code a peut-être changé. " else "") +
                    "Sur l'ordinateur : Wire → Réglages → Synchronisation avec le téléphone. Tape le code à 4 chiffres affiché."
            )
            .setView(field(a, input))
            .setPositiveButton("Synchroniser") { _, _ ->
                val code = input.text.toString().trim()
                if (code.length == 4) {
                    prefs(a).edit().putString("code", code).apply()
                    run(ui, null)
                } else snack(ui, "Le code fait 4 chiffres")
            }
            .setNegativeButton("Annuler", null)
            .show()
    }

    private fun notFound(ui: Ui, why: String?) {
        val a = ui.a
        if (a.isFinishing) return
        val saved = prefs(a).getString("host", null)
        val input = EditText(a).apply {
            hint = "Adresse, ex. 192.168.1.20"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
            setSingleLine()
            if (saved != null) setText(saved)
        }
        MaterialAlertDialogBuilder(a)
            .setTitle("Ordinateur introuvable")
            .setMessage(
                "Vérifie que Wire est ouvert sur l'ordinateur et que les deux appareils sont sur le même Wi-Fi. " +
                    "Sinon, tape l'adresse affichée dans les réglages de Wire sur l'ordinateur." +
                    (why?.let { "\n\n($it)" } ?: "")
            )
            .setView(field(a, input))
            .setPositiveButton("Réessayer") { _, _ -> run(ui, input.text.toString().trim().ifEmpty { null }) }
            .setNegativeButton("Annuler", null)
            .show()
    }

    private fun run(ui: Ui, manual: String?) {
        val a = ui.a
        val code = prefs(a).getString("code", null) ?: return askCode(ui, wrong = false)
        snack(ui, "Recherche de l'ordinateur…", long = false)
        a.lifecycleScope.launch {
            val before = withContext(Dispatchers.IO) { Store.lastPlayed() }
            val targets = mutableListOf<Target>()
            if (manual != null) parse(manual)?.let { targets += it }
            else {
                discover(a)?.let { targets += it }
                val p = prefs(a)
                p.getString("host", null)?.let { h ->
                    if (targets.none { it.host == h }) targets += Target(h, p.getInt("port", PORT), p.getString("device", null))
                }
            }
            var result: Result? = null
            var error: String? = null
            for (t in targets) {
                try {
                    result = withContext(Dispatchers.IO) { exchange(a, t, code) }
                    break
                } catch (e: CancellationException) {
                    throw e
                } catch (_: WrongCode) {
                    askCode(ui, wrong = true)
                    return@launch
                } catch (e: Exception) {
                    error = e.message ?: e.javaClass.simpleName
                }
            }
            val r = result ?: return@launch notFound(ui, error)
            prefs(a).edit().putLong("last", System.currentTimeMillis()).putString("device", r.device)
                .putString("host", r.target.host).putInt("port", r.target.port).apply()
            ui.refresh()
            snack(ui, "Synchronisé avec ${r.device} · " + when (r.added) {
                0 -> "déjà à jour"
                1 -> "1 élément"
                else -> "${r.added} éléments"
            })
            offerResume(ui, r, before)
        }
    }

    /** Si l'ordinateur a lu quelque chose plus récemment que le téléphone : proposer de reprendre. */
    private fun offerResume(ui: Ui, r: Result, before: JSONObject?) {
        val l = r.last ?: return
        val at = l.optLong("updatedAt")
        if (at <= (before?.optLong("updatedAt") ?: 0L)) return
        if (before != null && before.optString("id") == l.optString("id") && before.optLong("position") == l.optLong("position")) return
        val pos = l.optLong("position")
        if (pos <= 0 || ui.a.isFinishing) return
        val title = l.optString("title").ifEmpty { "la dernière lecture" }
        val sub = l.optString("sub").ifEmpty { null }
        MaterialAlertDialogBuilder(ui.a)
            .setTitle("Reprendre : $title")
            .setMessage(listOfNotNull(sub, "à ${time(pos)} sur ${r.device}").joinToString(" · "))
            .setPositiveButton("Reprendre") { _, _ ->
                val id = l.optString("id")
                // La position fusionnée est déjà rangée ; on s'assure qu'elle est bien celle de l'ordinateur
                Store.setPosition(id, pos)
                when (l.optString("kind")) {
                    "video" -> ui.playVideo(l.optString("url"))
                    "episode" -> l.optJSONObject("episode")?.let { o ->
                        val e = Store.episodeOf(o)
                        Store.addRecentEpisode(e)
                        ui.playEpisode(e)
                    }
                }
            }
            .setNegativeButton("Plus tard", null)
            .show()
    }

    private fun time(ms: Long): String {
        val s = ms / 1000
        val h = s / 3600
        val m = (s % 3600) / 60
        return if (h > 0) "%d:%02d:%02d".format(h, m, s % 60) else "%d:%02d".format(m, s % 60)
    }

    private fun parse(text: String): Target? {
        val t = text.removePrefix("http://").substringBefore('/').trim()
        if (t.isEmpty()) return null
        val port = t.substringAfterLast(':', "").toIntOrNull()
        val host = if (port != null && t.count { it == ':' } == 1) t.substringBeforeLast(':') else t
        return Target(host, if (port != null && host != t) port else PORT, null)
    }

    private fun deviceName(ctx: Context): String =
        android.provider.Settings.Global.getString(ctx.contentResolver, "device_name")?.ifBlank { null }
            ?: "${Build.MANUFACTURER} ${Build.MODEL}".trim()

    /** Envoie nos données, fusionne la réponse de l'ordinateur. */
    private fun exchange(ctx: Context, t: Target, code: String): Result {
        val body = Store.exportSync(deviceName(ctx)).toString()
        val url = HttpUrl.Builder().scheme("http").host(t.host).port(t.port).addPathSegments("wire/sync").build()
        val client = OkHttpClient.Builder()
            .connectTimeout(4, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .proxy(java.net.Proxy.NO_PROXY)
            .build()
        val req = okhttp3.Request.Builder().url(url)
            .header("X-Wire-Code", code)
            .post(body.toRequestBody("application/json; charset=utf-8".toMediaType()))
            .build()
        client.newCall(req).execute().use { r ->
            if (r.code == 403) throw WrongCode()
            if (!r.isSuccessful) throw IOException("réponse ${r.code} de l'ordinateur")
            val reply = JSONObject(r.body?.string().orEmpty())
            if (reply.optString("app") != "wire-sync") throw IOException("ce n'est pas Wire")
            val added = Store.importSync(reply) + reply.optInt("added")
            val device = reply.optString("device").ifEmpty { t.name ?: "l'ordinateur" }
            return Result(device, added, reply.optJSONObject("last"), t)
        }
    }

    // ——— Recherche de l'ordinateur sur le réseau local (mDNS / DNS-SD) ———

    @Suppress("DEPRECATION")
    private fun addressOf(s: NsdServiceInfo): String? {
        val all: List<InetAddress> = if (Build.VERSION.SDK_INT >= 34) s.hostAddresses else listOfNotNull(s.host)
        return (all.firstOrNull { it is Inet4Address } ?: all.firstOrNull())?.hostAddress?.substringBefore('%')
    }

    /** Premier ordinateur trouvé en 6 s au plus, sinon null. */
    private suspend fun discover(ctx: Context): Target? {
        val nsd = ctx.applicationContext.getSystemService(Context.NSD_SERVICE) as? NsdManager ?: return null
        val done = AtomicBoolean(false)
        val resolving = AtomicBoolean(false)
        var listener: NsdManager.DiscoveryListener? = null
        try {
            return withTimeoutOrNull(6_000) {
                suspendCancellableCoroutine<Target?> { cont ->
                    fun finish(t: Target?) {
                        if (done.compareAndSet(false, true)) cont.resume(t)
                    }
                    val l = object : NsdManager.DiscoveryListener {
                        override fun onDiscoveryStarted(serviceType: String) {}
                        override fun onDiscoveryStopped(serviceType: String) {}
                        override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) = finish(null)
                        override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) {}
                        override fun onServiceLost(serviceInfo: NsdServiceInfo) {}
                        override fun onServiceFound(serviceInfo: NsdServiceInfo) {
                            if (done.get() || !resolving.compareAndSet(false, true)) return
                            @Suppress("DEPRECATION")
                            nsd.resolveService(serviceInfo, object : NsdManager.ResolveListener {
                                override fun onResolveFailed(s: NsdServiceInfo, errorCode: Int) {
                                    resolving.set(false)
                                }

                                override fun onServiceResolved(s: NsdServiceInfo) {
                                    val addr = addressOf(s)
                                    if (addr == null) resolving.set(false) else finish(Target(addr, s.port, s.serviceName))
                                }
                            })
                        }
                    }
                    listener = l
                    try {
                        nsd.discoverServices(TYPE, NsdManager.PROTOCOL_DNS_SD, l)
                    } catch (_: Exception) {
                        finish(null)
                    }
                }
            }
        } finally {
            listener?.let { runCatching { nsd.stopServiceDiscovery(it) } }
        }
    }
}

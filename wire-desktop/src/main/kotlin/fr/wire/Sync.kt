package fr.wire

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import org.json.JSONObject
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.util.concurrent.Executors
import javax.jmdns.JmDNS
import javax.jmdns.ServiceInfo
import javax.swing.SwingUtilities
import kotlin.concurrent.thread

/**
 * Synchronisation avec le téléphone sur le Wi-Fi de la maison, sans serveur ni compte.
 * Tant que Wire est ouvert : petit serveur HTTP (POST /wire/sync) annoncé en mDNS (_wire._tcp),
 * protégé par un code à 4 chiffres affiché dans les réglages. Le téléphone envoie ses données,
 * on les fusionne, on lui répond avec les nôtres.
 */
object Sync {
    const val PORT = 47321
    private const val TYPE = "_wire._tcp.local."

    /** Ce qui était en cours sur le téléphone, plus récent que nos propres lectures. */
    data class Offer(val kind: String, val url: String, val title: String, val sub: String?, val thumb: String?,
                     val position: Long, val episode: Episode?, val device: String)

    var offer by mutableStateOf<Offer?>(null)
    var lastSync by mutableStateOf(Store.long("syncLast", 0L))
        private set
    var lastDevice by mutableStateOf(Store.text("syncDevice", ""))
        private set
    var code by mutableStateOf(Store.text("syncCode", "").ifEmpty { newCodeValue() })
        private set
    var port by mutableStateOf(PORT)
        private set

    @Volatile private var server: HttpServer? = null
    private val mdns = mutableMapOf<InetAddress, JmDNS>()

    private fun newCodeValue(): String {
        val c = "%04d".format(java.security.SecureRandom().nextInt(10_000))
        Store.setSetting("syncCode", c)
        return c
    }

    fun newCode() { code = newCodeValue() }

    val deviceName: String by lazy {
        (System.getenv("COMPUTERNAME")
            ?: runCatching { InetAddress.getLocalHost().hostName }.getOrNull()
            ?: "Ordinateur").removeSuffix(".local").removeSuffix(".lan").ifBlank { "Ordinateur" }
    }

    /** Adresses IPv4 du réseau local (pour l'annonce mDNS et pour l'afficher dans les réglages). */
    fun addresses(): List<InetAddress> = runCatching {
        NetworkInterface.getNetworkInterfaces().toList()
            .filter { it.isUp && !it.isLoopback && !it.isPointToPoint }
            .flatMap { it.inetAddresses.toList() }
            .filter { it is Inet4Address && it.isSiteLocalAddress }
    }.getOrDefault(emptyList())

    /** Démarre le serveur et l'annonce (en arrière-plan ; erreurs ignorées). */
    fun start() {
        thread(isDaemon = true, name = "wire-sync") {
            runCatching { startServer() }.onFailure { System.err.println("Synchronisation : serveur impossible (${it.message})") }
            val p = server?.address?.port ?: return@thread
            // Les adresses changent (Wi-Fi rebranché…) : on revérifie de temps en temps
            while (true) {
                runCatching { advertise(p) }
                Thread.sleep(30_000)
            }
        }
    }

    private fun startServer() {
        val s = try {
            HttpServer.create(InetSocketAddress(PORT), 0)
        } catch (_: java.net.BindException) {
            HttpServer.create(InetSocketAddress(0), 0) // port déjà pris (deuxième Wire ouvert…)
        }
        s.createContext("/wire/sync") { ex -> handle(ex) }
        // Un seul fil : les demandes passent l'une après l'autre (et les mauvais codes ralentissent)
        s.executor = Executors.newSingleThreadExecutor { r -> Thread(r, "wire-sync-http").apply { isDaemon = true } }
        s.start()
        server = s
        val p = s.address.port
        SwingUtilities.invokeLater { port = p }
    }

    @Synchronized private fun advertise(p: Int) {
        val now = addresses().toSet()
        (mdns.keys - now).forEach { a -> mdns.remove(a)?.let { j -> runCatching { j.unregisterAllServices(); j.close() } } }
        (now - mdns.keys).forEach { a ->
            runCatching {
                val j = JmDNS.create(a, deviceName)
                j.registerService(ServiceInfo.create(TYPE, deviceName, p, "Wire"))
                mdns[a] = j
            }
        }
    }

    private fun reply(ex: HttpExchange, status: Int, body: String) {
        val b = body.toByteArray()
        ex.responseHeaders.add("Content-Type", "application/json; charset=utf-8")
        ex.sendResponseHeaders(status, b.size.toLong())
        ex.responseBody.use { it.write(b) }
    }

    private fun handle(ex: HttpExchange) {
        try {
            if (ex.requestMethod != "POST") return reply(ex, 405, "{}")
            if (ex.requestHeaders.getFirst("X-Wire-Code") != code) {
                Thread.sleep(800)
                return reply(ex, 403, JSONObject().put("error", "code").toString())
            }
            val phone = JSONObject(ex.requestBody.readBytes().decodeToString())
            if (phone.optString("app") != "wire-sync") return reply(ex, 400, JSONObject().put("error", "format").toString())
            val before = Store.lastPlayed()
            val added = Store.mergeSync(phone)
            reply(ex, 200, Store.syncJson(deviceName).put("added", added).toString())
            Store.flush()
            val device = phone.optString("device").ifEmpty { "Téléphone" }
            val now = System.currentTimeMillis()
            Store.setSetting("syncLast", now)
            Store.setSetting("syncDevice", device)
            val o = phone.optJSONObject("last")?.takeIf { l ->
                l.optLong("position") > 0 && l.optLong("updatedAt") > (before?.optLong("updatedAt") ?: 0L)
            }?.let { l ->
                Offer(l.optString("kind"), l.optString("url"), l.optString("title"), l.optString("sub").ifEmpty { null },
                    l.optString("thumb").ifEmpty { null }, l.optLong("position"),
                    l.optJSONObject("episode")?.let(Store::episodeOf), device)
            }
            SwingUtilities.invokeLater {
                lastSync = now
                lastDevice = device
                if (o != null) offer = o
            }
        } catch (e: Exception) {
            runCatching { reply(ex, 500, JSONObject().put("error", e.message ?: "erreur").toString()) }
        } finally {
            ex.close()
        }
    }

    /** « Reprendre » ce qui était en cours sur le téléphone. */
    fun resume(o: Offer) {
        offer = null
        when (o.kind) {
            "video" -> {
                if (!Player.videoMode) Player.changeVideoMode(true)
                Player.playOne(PlayItem.of(Vid(o.url, o.title, o.sub, null, o.thumb, 0)))
                Nav.go(Screen.Now)
            }
            "episode" -> o.episode?.let { e ->
                Store.addRecentEpisode(e)
                Player.playOne(PlayItem.of(e))
            }
        }
    }
}

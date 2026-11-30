package fr.wire

import java.io.BufferedReader
import java.io.InputStream
import java.io.InputStreamReader
import java.io.OutputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlin.concurrent.thread

/**
 * Petit serveur local (127.0.0.1) entre VLC et YouTube : il récupère les fichiers googlevideo
 * par morceaux, avec les en-têtes attendus, comme le fait NewPipe. VLC lit simplement une adresse locale.
 */
object Proxy {
    private const val CHUNK = 4L * 1024 * 1024

    class Entry(val url: String, val mime: String, val length: Long)

    private var server: ServerSocket? = null
    private val entries = ConcurrentHashMap<String, Entry>()

    @Synchronized private fun port(): Int {
        server?.takeIf { !it.isClosed }?.let { return it.localPort }
        val s = ServerSocket()
        s.reuseAddress = true
        s.bind(InetSocketAddress(InetAddress.getLoopbackAddress(), 0))
        server = s
        thread(name = "WireProxy", isDaemon = true) {
            while (!s.isClosed) {
                val c = try { s.accept() } catch (_: Exception) { break }
                thread(isDaemon = true) { handle(c) }
            }
        }
        return s.localPort
    }

    fun publish(e: Entry): String {
        val p = port()
        if (entries.size > 40) entries.clear()
        val token = UUID.randomUUID().toString().replace("-", "")
        entries[token] = e
        return "http://127.0.0.1:$p/s/$token"
    }

    private fun handle(c: Socket) {
        c.use { sock ->
            try {
                sock.soTimeout = 60_000
                val reader = BufferedReader(InputStreamReader(sock.getInputStream()))
                val line = reader.readLine() ?: return
                val headers = HashMap<String, String>()
                while (true) {
                    val l = reader.readLine() ?: break
                    if (l.isEmpty()) break
                    val i = l.indexOf(':')
                    if (i > 0) headers[l.substring(0, i).trim().lowercase()] = l.substring(i + 1).trim()
                }
                val parts = line.split(" ")
                val method = parts.getOrNull(0) ?: "GET"
                val token = parts.getOrNull(1)?.substringAfter("/s/", "")?.substringBefore("?").orEmpty()
                val out = sock.getOutputStream()
                val e = entries[token]
                if (e == null) {
                    out.write("HTTP/1.1 404 Not Found\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray())
                    return
                }
                serve(e, method, headers["range"], out)
            } catch (_: Exception) {
            }
        }
    }

    private fun serve(e: Entry, method: String, range: String?, out: OutputStream) {
        val total = e.length
        var start = 0L
        var end = if (total > 0) total - 1 else -1L
        val partial = range != null && range.startsWith("bytes=")
        if (partial) {
            val spec = range!!.removePrefix("bytes=").split(",")[0]
            val a = spec.substringBefore('-').toLongOrNull()
            val b = spec.substringAfter('-').toLongOrNull()
            if (a != null) { start = a; if (b != null) end = b } else if (b != null && total > 0) start = (total - b).coerceAtLeast(0)
        }
        if (total > 0) end = end.coerceAtMost(total - 1)
        if (total > 0 && start > end) {
            out.write("HTTP/1.1 416 Range Not Satisfiable\r\nContent-Range: bytes */$total\r\nConnection: close\r\n\r\n".toByteArray())
            return
        }
        val head = StringBuilder()
        if (partial && total > 0) {
            head.append("HTTP/1.1 206 Partial Content\r\nContent-Range: bytes $start-$end/$total\r\nContent-Length: ${end - start + 1}\r\n")
        } else {
            head.append("HTTP/1.1 200 OK\r\n")
            if (total > 0) head.append("Content-Length: $total\r\n")
        }
        head.append("Content-Type: ${e.mime}\r\nAccept-Ranges: bytes\r\nConnection: close\r\n\r\n")
        out.write(head.toString().toByteArray())
        out.flush()
        if (method == "HEAD") return
        if (total <= 0) {
            Net.ytRequest(e.url, null).use { r -> r.body?.byteStream()?.let { copy(it, out, Long.MAX_VALUE) } }
        } else {
            var pos = start
            while (pos <= end) {
                val to = minOf(pos + CHUNK - 1, end)
                val r = retry { Net.ytRequest(e.url, pos to to) }
                r.use { copy(it.body!!.byteStream(), out, to - pos + 1) }
                pos = to + 1
            }
        }
        out.flush()
    }

    private inline fun <T> retry(block: () -> T): T {
        var n = 0
        while (true) {
            try { return block() } catch (e: java.io.IOException) {
                if (++n >= 3) throw e
                Thread.sleep(800L * n)
            }
        }
    }

    private fun copy(input: InputStream, out: OutputStream, max: Long) {
        val buf = ByteArray(64 * 1024)
        var left = max
        while (left > 0) {
            val n = input.read(buf, 0, minOf(buf.size.toLong(), left).toInt())
            if (n < 0) break
            out.write(buf, 0, n)
            left -= n
        }
    }
}

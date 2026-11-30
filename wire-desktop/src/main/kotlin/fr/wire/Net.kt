package fr.wire

import okhttp3.OkHttpClient
import okhttp3.RequestBody.Companion.toRequestBody
import org.schabi.newpipe.extractor.downloader.Downloader
import org.schabi.newpipe.extractor.downloader.Request
import org.schabi.newpipe.extractor.downloader.Response
import org.schabi.newpipe.extractor.exceptions.ReCaptchaException
import java.io.IOException
import java.net.URI
import java.util.concurrent.TimeUnit

object Net {
    const val USER_AGENT = "Mozilla/5.0 (Windows NT 10.0; Win64; x64; rv:128.0) Gecko/20100101 Firefox/128.0"

    val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .build()

    fun get(url: String): String {
        val req = okhttp3.Request.Builder().url(url).header("User-Agent", USER_AGENT).build()
        client.newCall(req).execute().use { r ->
            if (!r.isSuccessful) throw IOException("HTTP ${r.code}")
            return r.body?.string() ?: throw IOException("réponse vide")
        }
    }

    fun bytes(url: String): ByteArray? {
        val req = okhttp3.Request.Builder().url(url).header("User-Agent", USER_AGENT).build()
        client.newCall(req).execute().use { r -> return if (r.isSuccessful) r.body?.bytes() else null }
    }

    /** Paramètre d'une adresse (?c=…). */
    fun param(url: String, name: String): String? = runCatching {
        URI(url).rawQuery?.split("&")?.firstOrNull { it.startsWith("$name=") }
            ?.substringAfter("=")?.let { java.net.URLDecoder.decode(it, "UTF-8") }
    }.getOrNull()

    fun host(url: String): String = runCatching { URI(url).host.orEmpty() }.getOrDefault("")

    fun enc(s: String): String = java.net.URLEncoder.encode(s, "UTF-8")

    // ——— googlevideo : en-têtes selon le client YouTube qui a produit l'adresse ———

    fun isGoogleVideo(url: String) = host(url).endsWith("googlevideo.com")

    fun clientOf(url: String) = param(url, "c").orEmpty().uppercase()

    fun isWebClient(url: String) = clientOf(url).startsWith("WEB")

    fun headersFor(url: String): Map<String, String> {
        if (!isGoogleVideo(url)) return mapOf("User-Agent" to USER_AGENT)
        val c = clientOf(url)
        val ua = when {
            c.startsWith("ANDROID_VR") ->
                "com.google.android.apps.youtube.vr.oculus/1.61.48 (Linux; U; Android 12; fr_FR; Oculus Quest 3; Build/SQ3A.220605.009.A1; Cronet/132.0.6808.3)"
            c.startsWith("ANDROID") -> "com.google.android.youtube/19.28.35 (Linux; U; Android 15; FR) gzip"
            c.startsWith("IOS") -> "com.google.ios.youtube/20.03.02 (iPhone16,2; U; CPU iOS 18_2_1 like Mac OS X;)"
            else -> USER_AGENT
        }
        val h = mutableMapOf("User-Agent" to ua)
        if (c.startsWith("WEB") || c.startsWith("MWEB") || c.startsWith("TVHTML5")) {
            h["Origin"] = "https://www.youtube.com"
            h["Referer"] = "https://www.youtube.com/"
        }
        return h
    }

    /** Morceau d'un flux googlevideo (plage passée dans l'adresse, comme NewPipe). */
    private var rn = 0
    fun ytRequest(url: String, range: Pair<Long, Long>?): okhttp3.Response {
        val gv = isGoogleVideo(url)
        val full = if (range != null && gv) "$url&range=${range.first}-${range.second}&rn=${++rn}" else url
        val b = okhttp3.Request.Builder().url(full)
        headersFor(url).forEach { (k, v) -> b.header(k, v) }
        if (range != null && !gv) b.header("Range", "bytes=${range.first}-${range.second}")
        if (range != null && gv && isWebClient(url)) b.post(byteArrayOf(0x78, 0).toRequestBody(null))
        val r = client.newCall(b.build()).execute()
        if (!r.isSuccessful) {
            r.close()
            throw IOException("HTTP ${r.code}")
        }
        return r
    }
}

/** Réseau utilisé par NewPipeExtractor. */
object NpDownloader : Downloader() {
    override fun execute(request: Request): Response {
        val method = request.httpMethod()
        val data = request.dataToSend()
        val body = data?.toRequestBody(null)
            ?: if (method == "POST" || method == "PUT") ByteArray(0).toRequestBody(null) else null
        val builder = okhttp3.Request.Builder().method(method, body).url(request.url())
            .header("User-Agent", Net.USER_AGENT)
        for ((name, values) in request.headers()) {
            builder.removeHeader(name)
            values.forEach { builder.addHeader(name, it) }
        }
        Net.client.newCall(builder.build()).execute().use { r ->
            if (r.code == 429) throw ReCaptchaException("YouTube demande un captcha", request.url())
            return Response(r.code, r.message, r.headers.toMultimap(), r.body?.string(), r.request.url.toString())
        }
    }
}

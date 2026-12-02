package fr.lecteur

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.LruCache
import android.util.Size
import android.widget.ImageView
import java.util.concurrent.Executors

/** Chargeur d'images : cache en mémoire + cache sur le téléphone (images réduites, gardées entre les lancements). */
object Thumbs {
    private const val DISK_MAX = 80L * 1024 * 1024
    @Volatile private var dir: java.io.File? = null
    @Volatile private var pruned = false

    private fun diskDir(ctx: android.content.Context): java.io.File =
        dir ?: java.io.File(ctx.cacheDir, "vignettes").apply { mkdirs() }.also { dir = it }

    private fun keyFile(ctx: android.content.Context, url: String): java.io.File {
        val md = java.security.MessageDigest.getInstance("SHA-1").digest(url.toByteArray())
        return java.io.File(diskDir(ctx), md.joinToString("") { "%02x".format(it) } + ".jpg")
    }

    private fun readDisk(ctx: android.content.Context, url: String): Bitmap? {
        val f = keyFile(ctx, url)
        if (!f.exists()) return null
        f.setLastModified(System.currentTimeMillis())
        return BitmapFactory.decodeFile(f.path, BitmapFactory.Options().apply { inPreferredConfig = Bitmap.Config.RGB_565 })
    }

    private fun writeDisk(ctx: android.content.Context, url: String, bmp: Bitmap) {
        try {
            val f = keyFile(ctx, url)
            val tmp = java.io.File(f.path + ".tmp")
            tmp.outputStream().use { bmp.compress(Bitmap.CompressFormat.JPEG, 85, it) }
            tmp.renameTo(f)
            if (!pruned) {
                pruned = true
                // Une fois par lancement : on garde les plus récentes sous 80 Mo
                val files = diskDir(ctx).listFiles()?.sortedByDescending { it.lastModified() } ?: return
                var total = 0L
                files.forEach { x -> total += x.length(); if (total > DISK_MAX) x.delete() }
            }
        } catch (_: Exception) {
        }
    }

    private fun download(url: String): ByteArray? = try {
        val req = okhttp3.Request.Builder().url(url).header("User-Agent", DownloaderImpl.USER_AGENT).build()
        DownloaderImpl.instance.client.newCall(req).execute().use { r -> if (r.isSuccessful) r.body?.bytes() else null }
    } catch (_: Exception) {
        null
    }

    /** Vrai si l'image se télécharge (ou est déjà en cache). */
    fun works(ctx: android.content.Context, url: String?): Boolean {
        if (url.isNullOrEmpty()) return false
        if (cache.get(url) != null || keyFile(ctx, url).exists()) return true
        return try {
            val req = okhttp3.Request.Builder().url(url).head().header("User-Agent", DownloaderImpl.USER_AGENT).build()
            DownloaderImpl.instance.client.newCall(req).execute().use { it.isSuccessful }
        } catch (_: Exception) {
            false
        }
    }

    /** Téléchargement + réduction (≤ 640 px de large) d'une image distante. */
    private fun fetch(ctx: android.content.Context, url: String): Bitmap? {
        readDisk(ctx, url)?.let { return it }
        val bytes = download(url)
            // Lien YouTube expiré (paramètres signés) : la même image sans ces paramètres
            ?: url.takeIf { it.contains("ytimg.com") && it.contains('?') }?.let { download(it.substringBefore('?')) }
            ?: return null
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        var sample = 1
        while (bounds.outWidth / (sample * 2) >= 700) sample *= 2
        val opts = BitmapFactory.Options().apply { inSampleSize = sample; inPreferredConfig = Bitmap.Config.RGB_565 }
        val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts) ?: return null
        writeDisk(ctx, url, bmp)
        return bmp
    }

    private val cache = object : LruCache<String, Bitmap>((Runtime.getRuntime().maxMemory() / 5).toInt()) {
        override fun sizeOf(key: String, value: Bitmap) = value.byteCount
    }
    private val pool = Executors.newFixedThreadPool(4)
    private val main = Handler(Looper.getMainLooper())

    /**
     * Même image en grand, quand le serveur le permet :
     * pochettes Google (lh3 / yt3, « =w120-h120… ») demandées en 1200 px, miniatures YouTube en « maxresdefault ».
     */
    fun hiRes(url: String?): String? {
        if (url == null) return null
        val host = Uri.parse(url).host.orEmpty()
        if (host.endsWith("googleusercontent.com") || host.endsWith("ggpht.com")) {
            val sized = Regex("=w\\d+-h\\d+[^/]*$")
            if (sized.containsMatchIn(url)) return url.replace(sized, "=w1200-h1200-l90-rj")
            val s = Regex("=s\\d+[^/]*$")
            if (s.containsMatchIn(url)) return url.replace(s, "=s1200")
            if (!url.substringAfterLast('/').contains('=')) return "$url=w1200-h1200-l90-rj"
        }
        if (host.contains("ytimg.com")) {
            val m = Regex("/(default|mqdefault|hqdefault|sddefault|hq720)(_live)?\\.(jpg|webp)").find(url)
            if (m != null) return url.substringBefore('?').replace(m.value, "/maxresdefault." + m.groupValues[3])
        }
        return url
    }

    /** Pour les grandes images (écran de lecture, en-têtes) : la version haute définition, sinon l'image d'origine. */
    fun loadHi(view: ImageView, url: String?, placeholder: Int = 0) {
        val hi = hiRes(url)
        if (hi == null || hi == url) { load(view, url, placeholder); return }
        // On montre tout de suite la petite si elle est déjà là, puis la grande la remplace
        val small = url?.let { cache.get(it) }
        if (view.tag == hi && cache.get(hi) != null) { show(view, cache.get(hi)); return }
        view.tag = hi
        view.animate().cancel()
        view.alpha = 1f
        if (small != null) show(view, small) else {
            view.scaleType = ImageView.ScaleType.CENTER_INSIDE
            if (placeholder != 0) view.setImageResource(placeholder) else view.setImageDrawable(null)
        }
        cache.get(hi)?.let { show(view, it); return }
        val app = view.context.applicationContext
        pool.execute {
            try {
                // maxresdefault n'existe pas pour toutes les vidéos : on essaie sddefault, puis l'image d'origine
                val bmp = fetch(app, hi)
                    ?: (if (hi.contains("maxresdefault")) fetch(app, hi.replace("maxresdefault", "sddefault")) ?: fetch(app, hi.replace("maxresdefault", "hqdefault")) else null)
                    ?: url?.let { fetch(app, it) }
                    ?: return@execute
                cache.put(hi, bmp)
                main.post { if (view.tag == hi) show(view, bmp, fade = small == null) }
            } catch (_: Exception) {
            }
        }
    }

    fun load(view: ImageView, url: String?, placeholder: Int = 0) {
        // Déjà affichée : on ne repasse pas par l'icône d'attente (pas de clignotement)
        if (url != null && view.tag == url) {
            val c = cache.get(url)
            if (c != null) { show(view, c); return }
        }
        view.tag = url
        view.scaleType = ImageView.ScaleType.CENTER_INSIDE
        view.animate().cancel()
        view.alpha = 1f
        if (placeholder != 0) view.setImageResource(placeholder) else view.setImageDrawable(null)
        if (url == null) return
        if (url.startsWith("wire-station:")) { show(view, station(view.context, url.removePrefix("wire-station:"))); return }
        if (url.startsWith("wire-genre:")) { show(view, genre(view.context, url.removePrefix("wire-genre:"))); return }
        cache.get(url)?.let { show(view, it); return }
        val app = view.context.applicationContext
        pool.execute {
            try {
                if (url.startsWith("content://")) {
                    if (Build.VERSION.SDK_INT < 29) return@execute
                    val bmp = app.contentResolver.loadThumbnail(Uri.parse(url), Size(480, 270), null)
                    cache.put(url, bmp)
                    main.post { if (view.tag == url) show(view, bmp, fade = true) }
                    return@execute
                }
                val bmp = fetch(app, url) ?: return@execute
                cache.put(url, bmp)
                main.post { if (view.tag == url) show(view, bmp, fade = true) }
            } catch (_: Exception) {
            }
        }
    }

    /** Vignette d'une station de radio : dégradé à ses couleurs et son nom court. */
    private fun station(ctx: android.content.Context, key: String): Bitmap {
        cache.get("wire-station:$key")?.let { return it }
        val (c1, c2, label) = Radio.look(key)
        val size = 256
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val cv = android.graphics.Canvas(bmp)
        val p = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
        p.shader = android.graphics.LinearGradient(0f, 0f, size.toFloat(), size.toFloat(), c1, c2, android.graphics.Shader.TileMode.CLAMP)
        cv.drawRect(0f, 0f, size.toFloat(), size.toFloat(), p)
        p.shader = null
        p.color = android.graphics.Color.WHITE
        p.typeface = Ui.display(ctx, 800) ?: android.graphics.Typeface.DEFAULT_BOLD
        p.textAlign = android.graphics.Paint.Align.CENTER
        p.textSize = if (label.length <= 5) 78f else 58f
        val y = size / 2f - (p.descent() + p.ascent()) / 2
        cv.drawText(label, size / 2f, y, p)
        cache.put("wire-station:$key", bmp)
        return bmp
    }

    /** Vignette d'un genre : dégradé, disque stylisé et nom en bas à gauche. */
    private fun genre(ctx: android.content.Context, key: String): Bitmap {
        cache.get("wire-genre:$key")?.let { return it }
        val g = Music.genre(key)
        val c1 = g?.c1 ?: 0xFF5E35B1.toInt()
        val c2 = g?.c2 ?: 0xFF1A237E.toInt()
        val size = 320
        val f = size.toFloat()
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val cv = android.graphics.Canvas(bmp)
        val p = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
        p.shader = android.graphics.LinearGradient(0f, 0f, f, f, c1, c2, android.graphics.Shader.TileMode.CLAMP)
        cv.drawRect(0f, 0f, f, f, p)
        p.shader = null
        // Disque qui dépasse en haut à droite
        p.color = 0x33FFFFFF
        cv.drawCircle(f * 0.86f, f * 0.2f, f * 0.42f, p)
        p.color = 0x22000000
        cv.drawCircle(f * 0.86f, f * 0.2f, f * 0.12f, p)
        p.style = android.graphics.Paint.Style.STROKE
        p.strokeWidth = 3f
        p.color = 0x22FFFFFF
        cv.drawCircle(f * 0.86f, f * 0.2f, f * 0.3f, p)
        p.style = android.graphics.Paint.Style.FILL
        // Nom, sur une ou deux lignes
        p.color = android.graphics.Color.WHITE
        p.typeface = Ui.display(ctx, 800) ?: android.graphics.Typeface.DEFAULT_BOLD
        p.textSize = 52f
        val name = g?.name ?: key
        val words = name.split(" ")
        val lines = if (p.measureText(name) > f * 0.84f && words.size > 1) {
            val half = (words.size + 1) / 2
            listOf(words.take(half).joinToString(" "), words.drop(half).joinToString(" "))
        } else listOf(name)
        lines.forEach { while (p.measureText(it) > f * 0.86f && p.textSize > 30f) p.textSize -= 2f }
        var y = f - 26f - (lines.size - 1) * p.textSize * 1.08f
        lines.forEach { cv.drawText(it, 24f, y, p); y += p.textSize * 1.08f }
        cache.put("wire-genre:$key", bmp)
        return bmp
    }

    /** Récupère l'image (pour en extraire les couleurs). */
    fun get(ctx: android.content.Context, url: String?, cb: (Bitmap?) -> Unit) {
        if (url == null) return cb(null)
        cache.get(url)?.let { return cb(it) }
        val app = ctx.applicationContext
        pool.execute {
            val bmp = try {
                if (url.startsWith("content://")) {
                    if (Build.VERSION.SDK_INT >= 29) app.contentResolver.loadThumbnail(Uri.parse(url), Size(480, 480), null) else null
                } else fetch(app, url)
            } catch (_: Exception) {
                null
            }
            bmp?.let { cache.put(url, it) }
            main.post { cb(bmp) }
        }
    }

    private fun show(view: ImageView, bmp: Bitmap, fade: Boolean = false) {
        view.scaleType = ImageView.ScaleType.CENTER_CROP
        view.setImageBitmap(bmp)
        // Apparition en fondu quand l'image vient d'être téléchargée
        view.animate().cancel()
        if (fade) {
            view.alpha = 0f
            view.animate().alpha(1f).setDuration(180).start()
        } else view.alpha = 1f
    }
}

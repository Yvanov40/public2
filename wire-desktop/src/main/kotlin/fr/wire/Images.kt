package fr.wire

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Rect
import org.jetbrains.skia.Surface
import java.io.File
import java.security.MessageDigest

/** Images : cache en mémoire + cache disque (réduites à 640 px). */
object Images {
    private val mem = object : LinkedHashMap<String, ImageBitmap>(64, 0.75f, true) {
        override fun removeEldestEntry(e: MutableMap.MutableEntry<String, ImageBitmap>?) = size > 400
    }
    private val dir by lazy { File(Store.dir, "vignettes").apply { mkdirs() } }

    private fun file(url: String): File {
        val h = MessageDigest.getInstance("SHA-1").digest(url.toByteArray()).joinToString("") { "%02x".format(it) }
        return File(dir, "$h.jpg")
    }

    fun cached(url: String): ImageBitmap? = synchronized(mem) { mem[url] }

    suspend fun load(url: String?): ImageBitmap? {
        if (url.isNullOrEmpty()) return null
        cached(url)?.let { return it }
        return withContext(Dispatchers.IO) {
            try {
                val f = file(url)
                val bytes = if (f.exists()) f.readBytes() else {
                    val raw = Net.bytes(url) ?: return@withContext null
                    val small = shrink(raw)
                    runCatching { f.writeBytes(small) }
                    small
                }
                val bmp = org.jetbrains.skia.Image.makeFromEncoded(bytes).toComposeImageBitmap()
                synchronized(mem) { mem[url] = bmp }
                bmp
            } catch (_: Exception) {
                null
            }
        }
    }

    private fun shrink(raw: ByteArray): ByteArray {
        val img = org.jetbrains.skia.Image.makeFromEncoded(raw)
        if (img.width <= 640) return img.encodeToData(EncodedImageFormat.JPEG, 88)?.bytes ?: raw
        val w = 640
        val h = (img.height * 640.0 / img.width).toInt().coerceAtLeast(1)
        val s = Surface.makeRasterN32Premul(w, h)
        s.canvas.drawImageRect(img, Rect.makeWH(w.toFloat(), h.toFloat()))
        return s.makeImageSnapshot().encodeToData(EncodedImageFormat.JPEG, 88)?.bytes ?: raw
    }
}

@Composable
fun NetImage(url: String?, modifier: Modifier = Modifier, fallback: ImageVector? = null, scale: ContentScale = ContentScale.Crop) {
    val bmp by produceState(initialValue = url?.let { Images.cached(it) }, url) { value = Images.load(url) }
    Box(modifier.background(MaterialTheme.colorScheme.surfaceVariant), contentAlignment = Alignment.Center) {
        val b = bmp
        if (b != null) Image(b, null, Modifier.matchParentSize(), contentScale = scale)
        else if (fallback != null) Icon(fallback, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

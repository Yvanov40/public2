package fr.lecteur

import android.app.Activity
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.text.TextUtils
import androidx.core.content.FileProvider
import androidx.palette.graphics.Palette
import java.io.File

/** Carte image à partager : grande pochette, titre, artiste, aux couleurs de la pochette. */
object ShareCard {
    private const val W = 1080
    private const val H = 1350

    fun share(a: Activity, title: String, sub: String?, art: String?, link: String?, lines: List<String> = emptyList()) {
        Thumbs.get(a, art) { bmp ->
            Thread {
                val result = try {
                    val card = draw(title, sub, bmp, lines)
                    val dir = File(a.cacheDir, "share").apply { mkdirs() }
                    val f = File(dir, "wire-carte.png")
                    f.outputStream().use { card.compress(Bitmap.CompressFormat.PNG, 100, it) }
                    Result.success(FileProvider.getUriForFile(a, a.packageName + ".files", f))
                } catch (e: Exception) {
                    Result.failure(e)
                }
                a.runOnUiThread {
                    result.onSuccess { uri ->
                        val text = listOfNotNull(listOfNotNull(title, sub).joinToString(" — "), link).joinToString("\n")
                        val send = Intent(Intent.ACTION_SEND).setType("image/png")
                            .putExtra(Intent.EXTRA_STREAM, uri).putExtra(Intent.EXTRA_TEXT, text)
                            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        send.clipData = android.content.ClipData.newRawUri(null, uri)
                        runCatching { a.startActivity(Intent.createChooser(send, "Partager")) }
                    }.onFailure { e ->
                        android.widget.Toast.makeText(a, "Partage impossible : ${e.message}", android.widget.Toast.LENGTH_SHORT).show()
                    }
                }
            }.start()
        }
    }

    private fun blend(a: Int, b: Int, t: Float): Int {
        fun ch(s: Int) = ((a shr s and 0xFF) * (1 - t) + (b shr s and 0xFF) * t).toInt() shl s
        return (0xFF shl 24) or ch(16) or ch(8) or ch(0)
    }

    /** Pochette recadrée au carré (les miniatures vidéo sont en 16:9), en mémoire lisible. */
    private fun square(src: Bitmap, side: Int): Bitmap {
        val b = if (src.config == Bitmap.Config.HARDWARE) src.copy(Bitmap.Config.ARGB_8888, false) else src
        val s = minOf(b.width, b.height)
        val crop = Bitmap.createBitmap(b, (b.width - s) / 2, (b.height - s) / 2, s, s)
        return Bitmap.createScaledBitmap(crop, side, side, true)
    }

    fun draw(title: String, sub: String?, artIn: Bitmap?, lines: List<String>): Bitmap {
        val art = artIn?.let { runCatching { square(it, 840) }.getOrNull() }
        val out = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888)
        val c = Canvas(out)
        val base = art?.let { b ->
            Palette.from(b).generate().let { p -> p.getDarkVibrantColor(p.getDarkMutedColor(p.getMutedColor(0xFF303030.toInt()))) }
        } ?: 0xFF2A2A2A.toInt()
        val bg = Paint().apply {
            shader = LinearGradient(0f, 0f, 0f, H.toFloat(), blend(base, Color.WHITE, 0.08f), blend(base, Color.BLACK, 0.78f), Shader.TileMode.CLAMP)
        }
        c.drawRect(0f, 0f, W.toFloat(), H.toFloat(), bg)
        val side = if (lines.isEmpty()) 840f else 560f
        val left = (W - side) / 2f
        val top = 120f
        val rect = RectF(left, top, left + side, top + side)
        // Ombre douce sous la pochette
        val shadow = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x66000000; setShadowLayer(48f, 0f, 24f, 0x99000000.toInt()) }
        c.drawRoundRect(rect, 36f, 36f, shadow)
        if (art != null) {
            val scaled = if (art.width == side.toInt()) art else Bitmap.createScaledBitmap(art, side.toInt(), side.toInt(), true)
            val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = BitmapShader(scaled, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).also {
                    it.setLocalMatrix(android.graphics.Matrix().apply { setTranslate(left, top) })
                }
            }
            c.drawRoundRect(rect, 36f, 36f, p)
        } else {
            c.drawRoundRect(rect, 36f, 36f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x33FFFFFF })
        }
        var y = top + side + 70f
        val tp = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; textSize = 64f; typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD) }
        fun block(text: String, paint: TextPaint, maxLines: Int) {
            val l = StaticLayout.Builder.obtain(text, 0, text.length, paint, W - 160)
                .setAlignment(Layout.Alignment.ALIGN_NORMAL).setMaxLines(maxLines).setEllipsize(TextUtils.TruncateAt.END).build()
            c.save(); c.translate(80f, y); l.draw(c); c.restore()
            y += l.height + 16f
        }
        block(title, tp, 2)
        sub?.let { block(it, TextPaint(tp).apply { textSize = 44f; typeface = Typeface.DEFAULT; color = 0xCCFFFFFF.toInt() }, 1) }
        if (lines.isNotEmpty()) {
            y += 10f
            val lp = TextPaint(tp).apply { textSize = 40f; typeface = Typeface.DEFAULT; color = 0xEEFFFFFF.toInt() }
            lines.take(6).forEach { block(it, lp, 1) }
        }
        val foot = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x99FFFFFF.toInt(); textSize = 34f; letterSpacing = 0.08f }
        c.drawText("♪  ÉCOUTÉ SUR WIRE", 80f, H - 70f, foot)
        return out
    }
}

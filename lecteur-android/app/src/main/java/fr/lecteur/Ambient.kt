package fr.lecteur

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RadialGradient
import android.graphics.Shader
import android.graphics.drawable.Drawable
import android.os.SystemClock
import kotlin.math.cos
import kotlin.math.sin

/**
 * Fond « vivant » de Lecture en cours : la pochette très floutée dérive et respire lentement,
 * trois halos aux couleurs de la pochette flottent par-dessus, et un voile sombre garde le texte lisible.
 * Au changement de titre, l'ancien fond se fond dans le nouveau.
 */
class Ambient : Drawable() {
    private class Layer(val blur: Bitmap?, val base: Int, val bottom: Int, val blobs: IntArray) {
        var shaders: Array<RadialGradient>? = null
        var shaderR = 0f
    }

    private var cur: Layer? = null
    private var prev: Layer? = null
    private var fadeAt = 0L
    /** Temps propre de l'animation (n'avance que pendant la lecture). */
    private var clock = 0f
    private var lastFrame = 0L
    /** Énergie du son lissée, 0..1. */
    var energy = 0f
    var still = false

    private val bmpPaint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
    private val blobPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val shadePaint = Paint()
    private val m = Matrix()
    private var shadeFor = -1

    fun set(art: Bitmap?, base: Int, bottom: Int, blobs: IntArray) {
        val tiny = art?.let {
            runCatching {
                val src = if (it.config == Bitmap.Config.HARDWARE) it.copy(Bitmap.Config.ARGB_8888, false) else it
                Bitmap.createScaledBitmap(Bitmap.createScaledBitmap(src, 64, 64, true), 14, 14, true)
            }.getOrNull()
        }
        prev = cur
        cur = Layer(tiny, base, bottom, blobs)
        fadeAt = SystemClock.uptimeMillis()
        shadeFor = -1
        invalidateSelf()
    }

    /** Fait avancer l'animation d'une image (appelé à chaque trame pendant la lecture). */
    fun step() {
        val now = SystemClock.uptimeMillis()
        val dt = if (lastFrame == 0L) 16 else (now - lastFrame).coerceIn(0, 64)
        lastFrame = now
        clock += dt / 1000f
        invalidateSelf()
    }

    fun pauseClock() { lastFrame = 0L }

    override fun draw(c: Canvas) {
        val b = bounds
        val w = b.width().toFloat(); val h = b.height().toFloat()
        if (w <= 0 || h <= 0) return
        val now = SystemClock.uptimeMillis()
        val fade = ((now - fadeAt) / 700f).coerceIn(0f, 1f)
        val p = prev
        if (p != null && fade < 1f) {
            drawLayer(c, p, w, h, 1f)
            drawLayer(c, cur ?: return, w, h, fade)
            invalidateSelf() // continuer le fondu même à l'arrêt
        } else {
            prev = null
            drawLayer(c, cur ?: run { c.drawColor(0xFF202020.toInt()); return }, w, h, 1f)
        }
    }

    private fun drawLayer(c: Canvas, l: Layer, w: Float, h: Float, alpha: Float) {
        val a = (alpha * 255).toInt()
        val t = if (still) 0f else clock
        // Fond uni (bas de l'écran) puis la pochette floutée, agrandie et en lente dérive
        blobPaint.shader = null
        blobPaint.color = l.bottom; blobPaint.alpha = a
        c.drawRect(0f, 0f, w, h, blobPaint)
        val blur = l.blur
        if (blur != null) {
            val side = maxOf(w, h)
            val zoom = 1.45f + 0.10f * sin(t * 0.11f) + 0.05f * energy
            val s = side * zoom / blur.width
            val dx = (w - blur.width * s) / 2f + sin(t * 0.07f) * w * 0.08f
            val dy = (h - blur.height * s) / 2f + cos(t * 0.05f) * h * 0.05f
            m.reset()
            m.postRotate(sin(t * 0.04f) * 8f, blur.width / 2f, blur.height / 2f)
            m.postScale(s, s)
            m.postTranslate(dx, dy)
            bmpPaint.alpha = a
            c.drawBitmap(blur, m, bmpPaint)
        }
        // Halos de couleur qui flottent (plus lumineux quand la musique pousse)
        val r = maxOf(w, h) * 0.55f
        if (l.shaders == null || l.shaderR != r) {
            l.shaderR = r
            l.shaders = Array(l.blobs.size) { i ->
                RadialGradient(0f, 0f, r, l.blobs[i] or 0xFF000000.toInt(), l.blobs[i] and 0x00FFFFFF, Shader.TileMode.CLAMP)
            }
        }
        val glow = ((0.30f + 0.28f * energy) * alpha).coerceIn(0f, 1f)
        l.shaders?.forEachIndexed { i, sh ->
            val ph = i * 2.1f
            val cx = w * (0.5f + 0.38f * sin(t * (0.09f + i * 0.023f) + ph))
            val cy = h * (0.35f + 0.30f * cos(t * (0.07f + i * 0.019f) + ph * 1.3f))
            m.reset(); m.setTranslate(cx, cy)
            sh.setLocalMatrix(m)
            blobPaint.shader = sh
            blobPaint.alpha = (glow * 255).toInt()
            c.drawCircle(cx, cy, r, blobPaint)
        }
        blobPaint.shader = null
        // Voile : léger en haut, plus sombre en bas pour les commandes
        if (shadeFor != h.toInt() || shadePaint.shader == null) {
            shadeFor = h.toInt()
            shadePaint.shader = LinearGradient(0f, 0f, 0f, h,
                intArrayOf(0x66000000, 0x33000000, 0x99000000.toInt(), 0xE6000000.toInt()),
                floatArrayOf(0f, 0.35f, 0.7f, 1f), Shader.TileMode.CLAMP)
        }
        shadePaint.alpha = a
        c.drawRect(0f, 0f, w, h, shadePaint)
    }

    override fun setAlpha(alpha: Int) {}
    override fun setColorFilter(colorFilter: ColorFilter?) {}
    @Deprecated("Deprecated in Java")
    override fun getOpacity() = PixelFormat.OPAQUE

    companion object {
        fun mix(a: Int, b: Int, f: Float): Int {
            fun ch(x: Int, y: Int) = (x + (y - x) * f).toInt()
            return Color.rgb(ch(Color.red(a), Color.red(b)), ch(Color.green(a), Color.green(b)), ch(Color.blue(a), Color.blue(b)))
        }
    }
}

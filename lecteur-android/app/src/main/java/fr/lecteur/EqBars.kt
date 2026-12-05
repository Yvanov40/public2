package fr.lecteur

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.os.SystemClock
import android.util.AttributeSet
import android.view.View
import com.google.android.material.color.MaterialColors
import kotlin.math.sin

/** Petites barres d'égaliseur qui dansent à côté du titre en cours de lecture. */
class EqBars @JvmOverloads constructor(ctx: Context, attrs: AttributeSet? = null) : View(ctx, attrs) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private var colorSet = false

    override fun onDraw(c: Canvas) {
        if (!colorSet) { paint.color = MaterialColors.getColor(this, com.google.android.material.R.attr.colorPrimary); colorSet = true }
        val playing = PlayerHolder.peek()?.isPlaying == true && Settings.moving
        val t = SystemClock.uptimeMillis() / 1000f
        val n = 3
        val gap = width * 0.14f
        val bw = (width - gap * (n - 1)) / n
        for (i in 0 until n) {
            val lvl = if (!playing) 0.3f + 0.15f * i % 2
            else 0.25f + 0.75f * (0.5f + 0.5f * sin(t * (7.1f + i * 2.3f) + i * 1.7f)) * (0.6f + 0.4f * sin(t * (2.9f + i) + i))
            val bh = (height * lvl.coerceIn(0.15f, 1f))
            val x = i * (bw + gap)
            c.drawRoundRect(x, height - bh, x + bw, height.toFloat(), bw / 2, bw / 2, paint)
        }
        if (isShown) {
            if (playing) postInvalidateOnAnimation() else postInvalidateDelayed(600)
        }
    }
}

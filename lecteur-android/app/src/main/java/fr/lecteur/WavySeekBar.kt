package fr.lecteur

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.os.SystemClock
import android.util.AttributeSet
import androidx.appcompat.widget.AppCompatSeekBar
import kotlin.math.PI
import kotlin.math.min
import kotlin.math.sin

/**
 * Barre de progression ondulée : la partie déjà écoutée ondule doucement pendant la lecture
 * et redevient droite à la pause. Curseur en forme de petite pilule.
 */
class WavySeekBar @JvmOverloads constructor(ctx: Context, attrs: AttributeSet? = null) : AppCompatSeekBar(ctx, attrs) {
    private val d = resources.displayMetrics.density
    private val played = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeWidth = 4f * d; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND; color = 0xFFFFFFFF.toInt()
    }
    private val rest = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeWidth = 4f * d; strokeCap = Paint.Cap.ROUND; color = 0x55FFFFFF
    }
    private val knob = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFFFFFFF.toInt() }
    private val path = Path()
    private var amp = 0f
    private var phase = 0f
    private var last = 0L
    private var dragging = false

    /** En lecture : la vague bouge. */
    var playing = false
        set(v) { if (field != v) { field = v; invalidate() } }
    /** Vague autorisée (réglage « Animations »). */
    var wavy = true
        set(v) { field = v; invalidate() }

    fun setColor(c: Int) {
        played.color = c; knob.color = c
        rest.color = (c and 0x00FFFFFF) or 0x55000000
        invalidate()
    }

    override fun onTouchEvent(event: android.view.MotionEvent): Boolean {
        when (event.actionMasked) {
            android.view.MotionEvent.ACTION_DOWN -> dragging = true
            android.view.MotionEvent.ACTION_UP, android.view.MotionEvent.ACTION_CANCEL -> dragging = false
        }
        invalidate()
        return super.onTouchEvent(event)
    }

    override fun onDraw(c: Canvas) {
        val now = SystemClock.uptimeMillis()
        val dt = if (last == 0L) 16f else (now - last).coerceIn(0, 64).toFloat()
        last = now
        val target = if (playing && wavy && !dragging) 1f else 0f
        amp += (target - amp) * min(1f, dt / 220f)
        if (amp < 0.005f && target == 0f) amp = 0f
        if (playing && wavy) phase += dt / 1000f * 2f * PI.toFloat() * 0.8f

        val left = paddingLeft + 2f * d
        val right = width - paddingRight - 2f * d
        if (right <= left) return
        val cy = height / 2f
        val frac = if (max > 0) progress.toFloat() / max else 0f
        val x = left + (right - left) * frac
        val gap = 7f * d
        if (x + gap < right) c.drawLine(x + gap, cy, right, cy, rest)
        if (x - gap > left) {
            val a = 3.2f * d * amp
            val wl = 34f * d
            path.reset()
            path.moveTo(left, cy + a * sin(-phase))
            var px = left
            val end = x - gap
            while (px < end) {
                px = min(px + 2f * d, end)
                // La vague s'aplatit à l'approche du curseur
                val taper = min(1f, (end - px) / (14f * d) + 0.15f)
                path.lineTo(px, cy + a * taper * sin((px - left) / wl * 2f * PI.toFloat() - phase))
            }
            c.drawPath(path, played)
        }
        val th = (if (dragging) 24f else 18f) * d
        val tw = (if (dragging) 7f else 5f) * d
        c.drawRoundRect(x - tw / 2, cy - th / 2, x + tw / 2, cy + th / 2, tw / 2, tw / 2, knob)
        if (amp > 0f || target > 0f) postInvalidateOnAnimation() else last = 0L
    }
}

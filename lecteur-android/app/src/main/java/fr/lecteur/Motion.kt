package fr.lecteur

import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Shader
import android.graphics.drawable.Drawable
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator
import androidx.recyclerview.widget.RecyclerView
import kotlin.math.abs

/** Effets de mouvement : appui élastique, ondes du bouton lecture, reflet, bulles qui s'étirent. */
object Motion {

    // ——— Appui élastique ———

    /**
     * Tout ce qu'on touche dans une liste s'enfonce légèrement puis revient avec un petit rebond.
     * On écoute sans rien intercepter : les clics, glissés et appuis longs restent inchangés.
     */
    fun pressSpring(rv: RecyclerView) {
        val slop = ViewConfiguration.get(rv.context).scaledTouchSlop
        val d = rv.resources.displayMetrics.density
        var target: View? = null
        var x0 = 0f
        var y0 = 0f
        fun release() {
            val t = target ?: return
            target = null
            t.animate().scaleX(1f).scaleY(1f).setDuration(380).setInterpolator(OvershootInterpolator(3.2f)).start()
        }
        rv.addOnItemTouchListener(object : RecyclerView.SimpleOnItemTouchListener() {
            override fun onInterceptTouchEvent(r: RecyclerView, e: MotionEvent): Boolean {
                when (e.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        release()
                        if (!Settings.moving) return false
                        x0 = e.rawX; y0 = e.rawY
                        val t = pressable(r, e.rawX, e.rawY, d) ?: return false
                        target = t
                        t.animate().scaleX(0.955f).scaleY(0.955f).setDuration(120)
                            .setInterpolator(DecelerateInterpolator()).start()
                    }
                    MotionEvent.ACTION_MOVE -> if (abs(e.rawX - x0) > slop || abs(e.rawY - y0) > slop) release()
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL, MotionEvent.ACTION_POINTER_DOWN -> release()
                }
                return false
            }

            override fun onRequestDisallowInterceptTouchEvent(disallowIntercept: Boolean) {
                if (disallowIntercept) release()
            }
        })
        rv.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrollStateChanged(r: RecyclerView, newState: Int) {
                if (newState != RecyclerView.SCROLL_STATE_IDLE) release()
            }
        })
    }

    /** L'élément cliquable le plus précis sous le doigt (carte, tuile, ligne), sauf les grandes images d'en-tête. */
    private fun pressable(rv: RecyclerView, rawX: Float, rawY: Float, d: Float): View? {
        val loc = IntArray(2)
        fun under(v: View): Boolean {
            if (!v.isShown) return false
            v.getLocationOnScreen(loc)
            return rawX >= loc[0] && rawX < loc[0] + v.width && rawY >= loc[1] && rawY < loc[1] + v.height
        }
        fun ok(v: View) = v.isClickable && v.isEnabled && v.width >= 36 * d && v.height >= 36 * d &&
            v.height < rv.height * 0.55f && v !is android.widget.SeekBar && v !is android.widget.EditText &&
            v !is com.google.android.material.slider.Slider && !(v.width > rv.width * 0.9f && v.height > 180 * d)
        var best: View? = null
        fun walk(v: View) {
            if (!under(v)) return
            if (v !== rv && ok(v)) best = v
            if (v is ViewGroup) for (i in v.childCount - 1 downTo 0) {
                val c = v.getChildAt(i)
                if (under(c)) { walk(c); return }
            }
        }
        walk(rv)
        return best
    }

    // ——— Ondes autour du bouton lecture ———

    /**
     * Anneaux qui partent du bouton lecture et s'effacent, plus vite et plus forts quand le son est fort.
     * Dessinés en fond de la rangée des commandes, derrière les boutons.
     */
    class Halo(private val anchor: View) : Drawable() {
        var color = 0xFFFFFFFF.toInt()
        var energy = 0f
        private var on = false
        private var phase = 0f
        private var last = 0L
        private var fade = 0f
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }

        fun setPlaying(p: Boolean) {
            if (p == on) return
            on = p
            last = 0L
            invalidateSelf()
        }

        override fun draw(c: Canvas) {
            val now = android.os.SystemClock.uptimeMillis()
            val dt = if (last == 0L) 16L else (now - last).coerceAtMost(64L)
            last = now
            fade = (fade + (if (on) dt else -dt) / 400f).coerceIn(0f, 1f)
            if (fade <= 0f) return
            phase = (phase + dt / (2400f - 1100f * energy)) % 1f
            val cx = anchor.left + anchor.width / 2f
            val cy = anchor.top + anchor.height / 2f
            val base = anchor.width / 2f
            val dd = anchor.resources.displayMetrics.density
            for (i in 0 until 3) {
                val p = (phase + i / 3f) % 1f
                val r = base * (1f + 0.85f * p + 0.12f * energy)
                val a = (1f - p) * (1f - p) * fade * (0.18f + 0.22f * energy)
                paint.color = (color and 0x00FFFFFF) or ((a * 0.55f * 255).toInt().coerceIn(0, 255) shl 24)
                c.drawCircle(cx, cy, r, paint)
                ring.strokeWidth = (1.2f + 1.6f * energy) * dd
                ring.color = (color and 0x00FFFFFF) or ((a * 255).toInt().coerceIn(0, 255) shl 24)
                c.drawCircle(cx, cy, r, ring)
            }
            // Lueur douce juste sous le bouton
            val glow = fade * (0.10f + 0.25f * energy)
            paint.color = (color and 0x00FFFFFF) or ((glow * 255).toInt().coerceIn(0, 255) shl 24)
            c.drawCircle(cx, cy, base * (1.08f + 0.1f * energy), paint)
            if (on || fade > 0f) invalidateSelf()
        }

        override fun setAlpha(alpha: Int) {}
        override fun setColorFilter(colorFilter: ColorFilter?) {}
        @Deprecated("Deprecated in Java")
        override fun getOpacity() = PixelFormat.TRANSLUCENT
    }

    // ——— Reflet ———

    /** Un reflet lumineux traverse la vue en biais (nouveau titre, action réussie). */
    fun shine(v: View, strength: Int = 0x55) {
        if (!Settings.moving || v.width == 0 || !v.isShown) return
        val w = v.width.toFloat()
        val h = v.height.toFloat()
        val band = maxOf(w * 0.35f, 80f)
        val dr = object : Drawable() {
            var x = -band
            val p = Paint(Paint.ANTI_ALIAS_FLAG)
            override fun draw(c: Canvas) {
                p.shader = LinearGradient(
                    x, 0f, x + band, h * 0.35f,
                    intArrayOf(0x00FFFFFF, (strength shl 24) or 0xFFFFFF, 0x00FFFFFF), floatArrayOf(0f, 0.5f, 1f),
                    Shader.TileMode.CLAMP
                )
                c.drawRect(0f, 0f, w, h, p)
            }
            override fun setAlpha(alpha: Int) {}
            override fun setColorFilter(colorFilter: ColorFilter?) {}
            @Deprecated("Deprecated in Java")
            override fun getOpacity() = PixelFormat.TRANSLUCENT
        }
        dr.setBounds(0, 0, v.width, v.height)
        // Le reflet suit les coins arrondis de la vue
        val clip = v.clipToOutline
        v.clipToOutline = true
        v.overlay.add(dr)
        android.animation.ValueAnimator.ofFloat(-band, w + band).apply {
            duration = 750
            interpolator = android.view.animation.AccelerateDecelerateInterpolator()
            addUpdateListener { dr.x = it.animatedValue as Float; dr.invalidateSelf(); v.invalidate() }
            addListener(object : android.animation.AnimatorListenerAdapter() {
                override fun onAnimationEnd(a: android.animation.Animator) { v.overlay.remove(dr); v.clipToOutline = clip }
            })
            start()
        }
    }

    // ——— Bulles qui s'étirent ———

    /** Largeurs avant reconstruction (par clé), pour faire glisser chaque bulle vers sa nouvelle taille. */
    fun widths(box: ViewGroup): Map<Any, Int> =
        (0 until box.childCount).mapNotNull { i -> box.getChildAt(i).let { c -> c.tag?.let { it to c.width } } }.toMap()

    fun morph(box: ViewGroup, before: Map<Any, Int>) {
        if (!Settings.moving || before.isEmpty()) return
        box.post {
            for (i in 0 until box.childCount) {
                val c = box.getChildAt(i)
                val from = before[c.tag ?: continue] ?: continue
                val to = c.width
                if (from <= 0 || to <= 0 || abs(from - to) < 2) continue
                val lp = c.layoutParams
                val keep = lp.width
                android.animation.ValueAnimator.ofInt(from, to).apply {
                    duration = 420
                    interpolator = OvershootInterpolator(1.6f)
                    addUpdateListener { lp.width = it.animatedValue as Int; c.layoutParams = lp }
                    addListener(object : android.animation.AnimatorListenerAdapter() {
                        override fun onAnimationEnd(a: android.animation.Animator) { lp.width = keep; c.layoutParams = lp }
                    })
                    start()
                }
            }
        }
    }
}

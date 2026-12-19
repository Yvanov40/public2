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

/**
 * Anneau de progression autour de la pochette (disque ou carré arrondi) :
 * la lecture avance le long du bord, et on peut glisser le doigt sur l'anneau pour se déplacer.
 * Les touchers ailleurs passent à la pochette dessous (gestes suivant / précédent, double appui…).
 */
class CoverRing(ctx: android.content.Context, private val cover: View) : View(ctx) {
    var color = 0xFFFFFFFF.toInt()
        set(v) { field = v; invalidate() }
    /** 0..1 */
    var progress = 0f
        set(v) { if (!dragging) { field = v.coerceIn(0f, 1f); invalidate() } }
    /** Appelé au relâché, avec la nouvelle position (0..1). */
    var onSeek: ((Float) -> Unit)? = null
    /** Pendant le glissé (pour afficher le temps). */
    var onDrag: ((Float?) -> Unit)? = null

    private val d = resources.displayMetrics.density
    private val track = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
        style = android.graphics.Paint.Style.STROKE; strokeCap = android.graphics.Paint.Cap.ROUND
    }
    private val arc = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
        style = android.graphics.Paint.Style.STROKE; strokeCap = android.graphics.Paint.Cap.ROUND
    }
    private val knob = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
    private val path = android.graphics.Path()
    private val part = android.graphics.Path()
    private val pm = android.graphics.PathMeasure()
    private val pt = FloatArray(2)
    private var len = 0f
    private var dragging = false
    /** Vrai pendant qu'on fait glisser le doigt sur l'anneau. */
    val isDragging get() = dragging
    private var dragP = 0f
    private var grow = 0f

    /** Le contour suit la pochette : écart à l'extérieur, et rayon d'angle (moitié de la taille = disque). */
    private fun rebuild() {
        val w = cover.width.toFloat()
        val h = cover.height.toFloat()
        if (w <= 0f) { len = 0f; return }
        val round = (cover as? com.google.android.material.card.MaterialCardView)?.radius ?: 0f
        val disc = round >= w / 2f - 1f
        val cx = cover.left + w / 2f - left
        val cy = cover.top + h / 2f - top
        // Place libre autour de la pochette : l'anneau passe dehors s'il y a la place, sinon sur le bord
        val avail = minOf(cx - w / 2f, width - cx - w / 2f, cy - h / 2f, height - cy - h / 2f)
        val gap = if (avail < 8 * d) -3 * d else minOf(9 * d, avail - 7 * d)
        val hw = w / 2f + gap
        val hh = h / 2f + gap
        val r = if (disc) hw else (round + gap).coerceAtLeast(6 * d)
        path.reset()
        // Départ en haut au milieu, dans le sens des aiguilles d'une montre
        path.moveTo(cx, cy - hh)
        path.lineTo(cx + hw - r, cy - hh)
        path.arcTo(cx + hw - 2 * r, cy - hh, cx + hw, cy - hh + 2 * r, -90f, 90f, false)
        path.lineTo(cx + hw, cy + hh - r)
        path.arcTo(cx + hw - 2 * r, cy + hh - 2 * r, cx + hw, cy + hh, 0f, 90f, false)
        path.lineTo(cx - hw + r, cy + hh)
        path.arcTo(cx - hw, cy + hh - 2 * r, cx - hw + 2 * r, cy + hh, 90f, 90f, false)
        path.lineTo(cx - hw, cy - hh + r)
        path.arcTo(cx - hw, cy - hh, cx - hw + 2 * r, cy - hh + 2 * r, 180f, 90f, false)
        path.close()
        pm.setPath(path, true)
        len = pm.length
    }

    override fun onDraw(c: Canvas) {
        if (!cover.isShown || cover.alpha < 0.5f) return
        rebuild()
        if (len <= 0f) return
        val p = if (dragging) dragP else progress
        val w = (3f + 2.5f * grow) * d
        track.strokeWidth = w
        track.color = 0x2EFFFFFF
        c.drawPath(path, track)
        part.reset()
        pm.getSegment(0f, len * p, part, true)
        arc.strokeWidth = w
        arc.color = color
        c.drawPath(part, arc)
        pm.getPosTan(len * p, pt, null)
        knob.color = color
        c.drawCircle(pt[0], pt[1], (4.5f + 4f * grow) * d, knob)
        knob.color = 0x33000000
        c.drawCircle(pt[0], pt[1], (1.6f + 1.4f * grow) * d, knob)
    }

    /** Position (0..1) du point du contour le plus proche du doigt, et distance au contour. */
    private fun nearest(x: Float, y: Float): Pair<Float, Float> {
        var best = 0f
        var bestD = Float.MAX_VALUE
        val n = 240
        for (i in 0..n) {
            pm.getPosTan(len * i / n, pt, null)
            val dd = (pt[0] - x) * (pt[0] - x) + (pt[1] - y) * (pt[1] - y)
            if (dd < bestD) { bestD = dd; best = i / n.toFloat() }
        }
        return best to kotlin.math.sqrt(bestD)
    }

    private fun setGrow(to: Float) {
        android.animation.ValueAnimator.ofFloat(grow, to).apply {
            duration = 180
            addUpdateListener { grow = it.animatedValue as Float; invalidate() }
            start()
        }
    }

    @android.annotation.SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                if (len <= 0f || onSeek == null || !cover.isShown) return false
                val (p, dist) = nearest(e.x, e.y)
                // Seulement sur l'anneau, et près de la position actuelle ou franchement sur le bord
                if (dist > 22 * d) return false
                dragging = true
                dragP = p
                parent?.requestDisallowInterceptTouchEvent(true)
                performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK)
                setGrow(1f)
                onDrag?.invoke(dragP)
                invalidate()
                return true
            }
            MotionEvent.ACTION_MOVE -> if (dragging) {
                var p = nearest(e.x, e.y).first
                // Pas de saut de la fin au début (ou l'inverse) en passant par le haut
                if (dragP > 0.85f && p < 0.15f) p = 1f
                if (dragP < 0.15f && p > 0.85f) p = 0f
                if ((p * 20).toInt() != (dragP * 20).toInt()) performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK)
                dragP = p
                onDrag?.invoke(dragP)
                invalidate()
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> if (dragging) {
                dragging = false
                if (e.actionMasked == MotionEvent.ACTION_UP) { progress = dragP; onSeek?.invoke(dragP) }
                onDrag?.invoke(null)
                setGrow(0f)
                return true
            }
        }
        return dragging
    }
}

/**
 * Compte à rebours du minuteur autour d'un bouton lecture : un arc qui se vide doucement,
 * posé dans la surcouche du bouton (rien à changer dans la mise en page).
 */
class SleepRing(private val host: View) : Drawable() {
    var color = 0xFFFFFFFF.toInt()
    private val d = host.resources.displayMetrics.density
    private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeWidth = 2.4f * d; strokeCap = Paint.Cap.ROUND
    }
    private val tick = Runnable { invalidateSelf() }

    override fun draw(c: Canvas) {
        val at = Playback.sleepAt
        val total = Playback.sleepTotal
        if (at <= 0 || total <= 0) return
        val left = (at - System.currentTimeMillis()).coerceAtLeast(0)
        val f = (left.toFloat() / total).coerceIn(0f, 1f)
        val b = bounds
        val r = minOf(b.width(), b.height()) / 2f - 2.5f * d
        val cx = b.exactCenterX(); val cy = b.exactCenterY()
        p.color = color; p.alpha = 50
        c.drawCircle(cx, cy, r, p)
        p.alpha = 255
        c.drawArc(cx - r, cy - r, cx + r, cy + r, -90f, 360f * f, false, p)
        host.removeCallbacks(tick)
        host.postDelayed(tick, 1000)
    }

    override fun setAlpha(alpha: Int) { p.alpha = alpha }
    override fun setColorFilter(cf: ColorFilter?) { p.colorFilter = cf }
    @Deprecated("Deprecated in Java")
    override fun getOpacity() = PixelFormat.TRANSLUCENT

    companion object {
        /** Ajoute ou retire l'anneau selon qu'un minuteur tourne. */
        fun sync(v: View, color: Int) {
            val cur = v.getTag(R.id.sleep_ring) as? SleepRing
            val on = Playback.sleepAt > 0 && Playback.sleepTotal > 0
            if (on && cur == null) {
                val r = SleepRing(v)
                r.color = color
                r.setBounds(0, 0, v.width, v.height)
                v.overlay.add(r)
                v.setTag(R.id.sleep_ring, r)
                v.addOnLayoutChangeListener { _, l, t, rr, bb, _, _, _, _ -> r.setBounds(0, 0, rr - l, bb - t) }
            } else if (!on && cur != null) {
                v.overlay.remove(cur)
                v.setTag(R.id.sleep_ring, null)
            } else cur?.let { it.color = color; it.invalidateSelf() }
        }
    }
}

package fr.lecteur

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.animation.PathInterpolator
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * Animation d'ouverture : on part de l'écran de démarrage d'Android (fond rouge, le fil blanc de l'icône),
 * le fil vibre comme une corde pincée, se tend d'un bord à l'autre de l'écran pendant que « Wire » surgit,
 * puis un cercle s'ouvre au centre et dévoile l'appli. Environ 1,6 s ; un toucher la passe.
 */
@SuppressLint("ViewConstructor")
class IntroView(ctx: Context, private val content: View, private val onEnd: () -> Unit) : View(ctx) {

    companion object {
        /** Une seule fois par lancement de l'appli (pas à chaque retour sur l'écran). */
        private var shown = false

        fun play(activity: android.app.Activity, content: View) {
            if (shown) return
            shown = true
            if (!Settings.moving) return
            if (android.os.Build.FINGERPRINT == "robolectric") return // captures automatiques
            val decor = activity.window.decorView as? ViewGroup ?: return
            var intro: IntroView? = null
            intro = IntroView(activity, content) { intro?.let { decor.removeView(it) } }
            decor.addView(intro, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
            intro.start()
        }

        private const val TOTAL = 1650L
    }

    private val d = resources.displayMetrics.density
    private val red = 0xFFB4231F.toInt()
    /** Taille d'une unité de l'icône (108 unités pour 240 dp à l'écran de démarrage). */
    private val unit = 240f * d / 108f

    private val bg = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = red }
    private val wire = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND
        color = Color.WHITE; strokeWidth = 7 * unit
    }
    private val glow = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND
        color = Color.WHITE; strokeWidth = 7 * unit
        maskFilter = BlurMaskFilter(14 * d, BlurMaskFilter.Blur.NORMAL)
    }
    private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; color = Color.WHITE }
    private val dot = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE; textAlign = Paint.Align.CENTER; textSize = 64 * d
        typeface = Ui.display(ctx, 800) ?: android.graphics.Typeface.DEFAULT_BOLD
        letterSpacing = 0.04f
    }
    private val path = Path()
    private val hole = Path()
    private var t = 0f // millisecondes écoulées
    private var anim: ValueAnimator? = null
    private val easeOut = PathInterpolator(0.16f, 1f, 0.3f, 1f)
    private val easeInOut = PathInterpolator(0.7f, 0f, 0.2f, 1f)
    private val back = android.view.animation.OvershootInterpolator(2.2f)

    init {
        setLayerType(LAYER_TYPE_HARDWARE, null)
        isClickable = true
    }

    fun start() {
        content.scaleX = 1.06f; content.scaleY = 1.06f
        anim = ValueAnimator.ofFloat(0f, TOTAL.toFloat()).apply {
            duration = TOTAL
            interpolator = null
            addUpdateListener { t = it.animatedValue as Float; tick() }
            addListener(object : android.animation.AnimatorListenerAdapter() {
                override fun onAnimationEnd(a: android.animation.Animator) = finish()
            })
            start()
        }
    }

    private var done = false
    private fun finish() {
        if (done) return
        done = true
        content.scaleX = 1f; content.scaleY = 1f
        onEnd()
    }

    private fun phase(from: Float, to: Float) = ((t - from) / (to - from)).coerceIn(0f, 1f)

    private var snapped = false

    private fun tick() {
        // Petite vibration au moment où le fil claque
        if (!snapped && t >= 950f) {
            snapped = true
            try { performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY) } catch (_: Exception) {}
        }
        // L'appli derrière se pose pendant que le cercle s'ouvre
        val r = easeOut.getInterpolation(phase(1050f, 1650f))
        content.scaleX = 1.06f - 0.06f * r; content.scaleY = content.scaleX
        invalidate()
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        // Un toucher : on saute directement à l'ouverture
        if (e.action == MotionEvent.ACTION_DOWN && t < 1050f) anim?.currentPlayTime = 1050L
        return true
    }

    override fun onDraw(c: Canvas) {
        val w = width.toFloat(); val h = height.toFloat()
        val cx = w / 2; val cy = h / 2

        // 1. Le fond rouge, percé d'un cercle qui s'agrandit à la fin
        val open = easeInOut.getInterpolation(phase(1050f, 1600f))
        val fade = 1f - phase(1300f, 1650f)
        if (open > 0f) {
            hole.reset()
            hole.fillType = Path.FillType.INVERSE_EVEN_ODD
            hole.addCircle(cx, cy, open * hypot(w, h) / 2 * 1.05f, Path.Direction.CW)
            bg.alpha = (255 * fade).toInt()
            c.drawPath(hole, bg)
        } else {
            bg.alpha = 255
            c.drawRect(0f, 0f, w, h, bg)
        }

        // 2. Le fil : vibre (corde pincée), puis se tend jusqu'aux bords
        val stretch = easeInOut.getInterpolation(phase(520f, 1000f))
        val halfW0 = 24 * unit
        val halfW = halfW0 + (w / 2 + 40 * d - halfW0) * stretch
        val pluck = phase(80f, 900f)
        val shake = 1f + 0.85f * sin(pluck * 2 * PI.toFloat() * 4.5f) * exp(-pluck * 4.5f) * (if (t > 80f) 1f else 0f)
        val amp = 13.5f * unit * shake * (1f - stretch) + 3 * d * sin(stretch * PI.toFloat())
        val travel = easeOut.getInterpolation(phase(80f, 1000f)) * 2 * PI.toFloat() * 1.5f
        val waves = 1.5f + 3f * stretch
        path.reset()
        val steps = 90
        for (i in 0..steps) {
            val u = i / steps.toFloat()
            val x = cx - halfW + 2 * halfW * u
            // les bouts restent accrochés : l'onde s'éteint aux extrémités une fois tendue
            val pin = if (stretch > 0f) sin(u * PI.toFloat()).let { 1f - stretch + stretch * it } else 1f
            val y = cy - amp * pin * sin(2 * PI.toFloat() * waves * u - travel * (1f - stretch * 0.5f))
            if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        val lineAlpha = (255 * (1f - phase(1050f, 1350f))).toInt()
        val pulse = sin(phase(80f, 700f) * PI.toFloat())
        if (pulse > 0f && android.os.Build.VERSION.SDK_INT >= 28) {
            glow.alpha = (lineAlpha * 0.55f * pulse).toInt()
            c.drawPath(path, glow)
        }
        wire.alpha = lineAlpha
        wire.strokeWidth = 7 * unit * (1f - 0.6f * stretch)
        c.drawPath(path, wire)

        // les deux points au bout du fil
        val firstY = cy - amp * (if (stretch > 0f) 1f - stretch else 1f) * sin(-travel * (1f - stretch * 0.5f))
        val lastY = cy - amp * (if (stretch > 0f) 1f - stretch else 1f) * sin(2 * PI.toFloat() * waves - travel * (1f - stretch * 0.5f))
        val dotR = 5 * unit * (1f + 0.35f * pulse) * (1f - 0.5f * stretch)
        dot.alpha = lineAlpha
        c.drawCircle(cx - halfW, firstY, dotR, dot)
        c.drawCircle(cx + halfW, lastY, dotR, dot)

        // Onde de choc quand le fil claque, tendu d'un bord à l'autre
        val shock = phase(900f, 1300f)
        if (shock > 0f && shock < 1f) {
            ring.alpha = (150 * (1f - shock)).toInt()
            ring.strokeWidth = 10 * d * (1f - shock) + d
            c.drawCircle(cx, cy, easeOut.getInterpolation(shock) * hypot(w, h) * 0.55f, ring)
        }

        // 3. « Wire » surgit au-dessus du fil, lettre par lettre
        val word = "Wire"
        val textAlpha = 1f - phase(1150f, 1450f)
        if (t > 680f && textAlpha > 0f) {
            val total = text.measureText(word)
            var x = cx - total / 2
            for ((i, ch) in word.withIndex()) {
                val s = ch.toString()
                val cw = text.measureText(s)
                val p = phase(680f + i * 60f, 980f + i * 60f)
                val pop = back.getInterpolation(p)
                c.save()
                val baseY = cy - 48 * d
                c.translate(x + cw / 2, baseY + (1f - pop) * 40 * d)
                val sc = max(0f, 0.6f + 0.4f * pop)
                c.scale(sc, sc)
                text.alpha = (255 * min(1f, p * 2.5f) * textAlpha).toInt()
                c.drawText(s, 0f, 0f, text)
                c.restore()
                x += cw
            }
        }
    }

    override fun onDetachedFromWindow() {
        anim?.cancel()
        content.scaleX = 1f; content.scaleY = 1f
        super.onDetachedFromWindow()
    }
}

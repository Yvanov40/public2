package fr.lecteur

import android.content.Context
import android.util.AttributeSet
import android.view.MotionEvent
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import kotlin.math.abs

/** Conteneur au format 16:9. */
class RatioLayout @JvmOverloads constructor(ctx: Context, attrs: AttributeSet? = null) : FrameLayout(ctx, attrs) {
    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = MeasureSpec.getSize(widthMeasureSpec)
        super.onMeasure(widthMeasureSpec, MeasureSpec.makeMeasureSpec(w * 9 / 16, MeasureSpec.EXACTLY))
    }
}

/** Carré : hauteur = largeur (pochettes d'album, de podcast). */
class SquareLayout @JvmOverloads constructor(ctx: Context, attrs: AttributeSet? = null) : FrameLayout(ctx, attrs) {
    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = MeasureSpec.getSize(widthMeasureSpec)
        super.onMeasure(widthMeasureSpec, MeasureSpec.makeMeasureSpec(w, MeasureSpec.EXACTLY))
    }
}

/** Défilement horizontal qui cohabite avec le glissement entre les écrans. */
class NestedHScroll @JvmOverloads constructor(ctx: Context, attrs: AttributeSet? = null) :
    HorizontalScrollView(ctx, attrs) {
    private var startX = 0f
    private var startY = 0f

    override fun onInterceptTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                startX = e.x
                startY = e.y
                parent?.requestDisallowInterceptTouchEvent(true)
            }
            MotionEvent.ACTION_MOVE -> {
                val dx = e.x - startX
                val dy = e.y - startY
                if (abs(dy) > abs(dx) || !canScrollHorizontally(if (dx < 0) 1 else -1)) {
                    parent?.requestDisallowInterceptTouchEvent(false)
                }
            }
        }
        return super.onInterceptTouchEvent(e)
    }
}

/** Chargement : trois lignes fantômes qui pulsent doucement (à la place d'un texte « Chargement… »). */
class SkeletonView @JvmOverloads constructor(ctx: Context, attrs: AttributeSet? = null) : android.view.View(ctx, attrs) {
    private val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
    private val rect = android.graphics.RectF()
    private var phase = 0.5f
    private val anim = android.animation.ValueAnimator.ofFloat(0.35f, 1f).apply {
        duration = 850
        repeatMode = android.animation.ValueAnimator.REVERSE
        repeatCount = android.animation.ValueAnimator.INFINITE
        addUpdateListener { phase = it.animatedValue as Float; invalidate() }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (visibility == VISIBLE) anim.start()
    }

    override fun onDetachedFromWindow() {
        anim.cancel()
        super.onDetachedFromWindow()
    }

    override fun onVisibilityChanged(changedView: android.view.View, visibility: Int) {
        super.onVisibilityChanged(changedView, visibility)
        if (visibility == VISIBLE && isAttachedToWindow) { if (!anim.isStarted) anim.start() } else anim.cancel()
    }

    override fun onDraw(canvas: android.graphics.Canvas) {
        val d = resources.displayMetrics.density
        val base = com.google.android.material.color.MaterialColors.getColor(this, com.google.android.material.R.attr.colorSurfaceContainerHigh)
        paint.color = base
        paint.alpha = (255 * phase).toInt()
        val row = 68 * d
        val r = 10 * d
        var y = 4 * d
        val widths = floatArrayOf(0.72f, 0.55f, 0.64f)
        for (i in 0 until 3) {
            rect.set(0f, y, 56 * d, y + 56 * d)
            canvas.drawRoundRect(rect, r, r, paint)
            val x = 70 * d
            val w = (width - x) * widths[i]
            rect.set(x, y + 10 * d, x + w, y + 24 * d)
            canvas.drawRoundRect(rect, 6 * d, 6 * d, paint)
            rect.set(x, y + 34 * d, x + w * 0.6f, y + 46 * d)
            canvas.drawRoundRect(rect, 6 * d, 6 * d, paint)
            y += row
        }
    }
}

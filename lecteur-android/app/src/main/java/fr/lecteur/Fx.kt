package fr.lecteur

import android.animation.ValueAnimator
import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.drawable.Drawable
import android.view.View
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator
import android.widget.ImageView
import android.widget.TextView
import kotlin.math.cos
import kotlin.math.sin

/**
 * Petites animations de l'appli : courtes (moins d'une demi-seconde), jamais bloquantes,
 * et coupées quand les animations sont désactivées (réglage de Wire ou du téléphone).
 */
object Fx {
    private val on get() = Settings.moving

    /** Petit rebond (bouton touché, pastille qui apparaît). */
    fun pop(v: View, from: Float = 0.72f) {
        if (!on) return
        v.animate().cancel()
        v.scaleX = from; v.scaleY = from
        v.animate().scaleX(1f).scaleY(1f).setDuration(320).setInterpolator(OvershootInterpolator(3f)).start()
    }

    /** Change l'icône avec un petit tour (lecture ↔ pause), seulement si elle change vraiment. */
    fun swapIcon(iv: ImageView, res: Int) {
        val old = iv.getTag(R.id.fx_icon) as? Int
        if (old == res) return
        iv.setTag(R.id.fx_icon, res)
        if (!on || old == null || !iv.isShown) { iv.setImageResource(res); return }
        iv.animate().cancel()
        iv.animate().scaleX(0.55f).scaleY(0.55f).rotation(-60f).alpha(0.4f).setDuration(90)
            .setInterpolator(DecelerateInterpolator())
            .withEndAction {
                iv.setImageResource(res)
                iv.rotation = 60f
                iv.animate().scaleX(1f).scaleY(1f).rotation(0f).alpha(1f).setDuration(220)
                    .setInterpolator(OvershootInterpolator(2.2f)).start()
            }.start()
    }

    /** Nouveau texte qui monte en fondu (titre d'onglet, compteur…). */
    fun swapText(tv: TextView, text: CharSequence, dir: Int = 1) {
        if (tv.text.toString() == text.toString()) return
        if (!on || !tv.isShown || tv.text.isNullOrEmpty()) { tv.text = text; return }
        val d = tv.resources.displayMetrics.density
        tv.animate().cancel()
        tv.animate().alpha(0f).translationY(-8 * d * dir).setDuration(90).withEndAction {
            tv.text = text
            tv.translationY = 10 * d * dir
            tv.animate().alpha(1f).translationY(0f).setDuration(200).setInterpolator(DecelerateInterpolator(1.6f)).start()
        }.start()
    }

    /** Gerbe de petites étincelles autour d'un point de l'écran (j'aime, abonné, geste réussi). */
    fun burst(anchor: View, color: Int, cx: Float? = null, cy: Float? = null) {
        if (!on || !anchor.isAttachedToWindow) return
        val root = anchor.rootView as? ViewGroup ?: return
        val loc = IntArray(2); anchor.getLocationInWindow(loc)
        val x = cx ?: (loc[0] + anchor.width / 2f)
        val y = cy ?: (loc[1] + anchor.height / 2f)
        val d = anchor.resources.displayMetrics.density
        val spark = Burst(x, y, color, d)
        spark.setBounds(0, 0, root.width, root.height)
        root.overlay.add(spark)
        ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 520
            interpolator = DecelerateInterpolator(1.5f)
            addUpdateListener { spark.t = it.animatedValue as Float; spark.invalidateSelf(); root.invalidate() }
            addListener(object : android.animation.AnimatorListenerAdapter() {
                override fun onAnimationEnd(a: android.animation.Animator) { root.overlay.remove(spark) }
            })
            start()
        }
    }

    private class Burst(val x: Float, val y: Float, val color: Int, val d: Float) : Drawable() {
        var t = 0f
        private val p = Paint(Paint.ANTI_ALIAS_FLAG)
        override fun draw(c: Canvas) {
            val fade = 1f - t
            // Anneau qui s'élargit
            p.style = Paint.Style.STROKE
            p.strokeWidth = 3 * d * fade + 0.5f * d
            p.color = color; p.alpha = (200 * fade).toInt()
            c.drawCircle(x, y, 10 * d + 30 * d * t, p)
            // Étincelles : deux couronnes décalées
            p.style = Paint.Style.FILL
            for (i in 0 until 10) {
                val a = i * Math.PI / 5 + (if (i % 2 == 0) 0.0 else 0.3)
                val reach = (if (i % 2 == 0) 44f else 32f) * d * t + 12 * d
                val r = (if (i % 2 == 0) 3.2f else 2.4f) * d * fade + 0.4f * d
                p.alpha = (255 * fade).toInt()
                c.drawCircle(x + (cos(a) * reach).toFloat(), y + (sin(a) * reach).toFloat(), r, p)
            }
        }
        override fun setAlpha(alpha: Int) {}
        override fun setColorFilter(cf: ColorFilter?) {}
        @Deprecated("Deprecated in Java")
        override fun getOpacity() = PixelFormat.TRANSLUCENT
    }

    /**
     * Compteur discret dans le coin d'une bulle : pastille aux couleurs de l'appli, cerclée du fond,
     * qui apparaît avec un petit rebond.
     */
    fun count(v: View, n: Int, bg: Int, fg: Int, ring: Int) {
        v.getTag(R.id.fx_count)?.let { (it as? Drawable)?.let { old -> v.overlay.remove(old) } }
        if (n <= 0) { v.setTag(R.id.fx_count, null); return }
        val pill = CountPill(if (n > 99) "99+" else n.toString(), bg, fg, ring, v.resources.displayMetrics.density)
        pill.setBounds(0, 0, v.width, v.height)
        v.overlay.add(pill)
        v.setTag(R.id.fx_count, pill)
        if (on) ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 380; startDelay = 120
            interpolator = OvershootInterpolator(3f)
            addUpdateListener { pill.scale = it.animatedValue as Float; v.invalidate() }
            start()
        } else pill.scale = 1f
    }

    private class CountPill(val text: String, val bg: Int, val fg: Int, val ring: Int, val d: Float) : Drawable() {
        var scale = 0f
        private val p = Paint(Paint.ANTI_ALIAS_FLAG)
        private val tp = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = 9.5f * d; isFakeBoldText = true; textAlign = Paint.Align.CENTER
        }
        private val r = RectF()
        override fun draw(c: Canvas) {
            if (scale <= 0f) return
            val h = 15 * d
            val w = maxOf(h, tp.measureText(text) + 9 * d)
            val cx = bounds.right - 4 * d - w / 2
            val cy = bounds.top + 4 * d + h / 2
            c.save()
            c.scale(scale, scale, cx, cy)
            r.set(cx - w / 2, cy - h / 2, cx + w / 2, cy + h / 2)
            p.color = ring
            c.drawRoundRect(r.left - 2 * d, r.top - 2 * d, r.right + 2 * d, r.bottom + 2 * d, h, h, p)
            p.color = bg
            c.drawRoundRect(r, h / 2, h / 2, p)
            tp.color = fg
            c.drawText(text, cx, cy + 3.4f * d, tp)
            c.restore()
        }
        override fun setAlpha(alpha: Int) {}
        override fun setColorFilter(cf: ColorFilter?) {}
        @Deprecated("Deprecated in Java")
        override fun getOpacity() = PixelFormat.TRANSLUCENT
    }
}

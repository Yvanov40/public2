package fr.lecteur

import android.app.Activity
import android.widget.LinearLayout
import android.widget.TextView
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.slider.Slider

/** Fenêtre « Volume de Wire » : 100 à 200 % (amplification au-delà de 100 %). */
object VolumeBoost {
    fun label() = "Volume · ${Settings.boost} %"

    /** « 150 % », et un avertissement si le téléphone refuse l'amplification. */
    private fun status(pct: Int): String =
        if (pct > 100 && !PlayerHolder.boostReady) "$pct %  ·  amplification refusée par le téléphone" else "$pct %"

    fun show(a: Activity, onChange: () -> Unit = {}) {
        val d = a.resources.displayMetrics.density
        val box = LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL
            setPadding((24 * d).toInt(), (8 * d).toInt(), (24 * d).toInt(), 0)
        }
        val shown = TextView(a).apply {
            textSize = 28f
            text = status(Settings.boost)
        }
        val hint = TextView(a).apply {
            textSize = 13f
            alpha = 0.7f
            text = "100 % = volume normal. Au-delà, Wire amplifie le son (pratique pour une vidéo ou un podcast trop faible). " +
                "S'il sature, redescends un peu."
        }
        val slider = Slider(a).apply {
            valueFrom = 100f
            valueTo = 200f
            stepSize = 10f
            value = Settings.boost.toFloat().coerceIn(100f, 200f)
            setLabelFormatter { "${it.toInt()} %" }
            addOnChangeListener { _, v, _ ->
                Settings.boost = v.toInt()
                PlayerHolder.applyBoost()
                shown.text = status(v.toInt())
                onChange()
            }
        }
        box.addView(shown)
        box.addView(slider)
        box.addView(hint)
        MaterialAlertDialogBuilder(a)
            .setTitle("Volume de Wire")
            .setView(box)
            .setPositiveButton("OK", null)
            .show()
    }
}

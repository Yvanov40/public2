package fr.lecteur

import android.view.View
import android.widget.PopupMenu
import android.widget.TextView
import androidx.media3.common.Player
import com.google.android.material.color.MaterialColors
import java.util.Locale

/** Bouton de vitesse commun (bandeau, vidéo, écran de lecture) : une seule vitesse pour toute l'appli. */
object SpeedUi {
    val speeds = listOf(0.5f, 0.75f, 1f, 1.25f, 1.5f, 1.75f, 2f, 2.5f, 3f)

    fun label(s: Float): String {
        val txt = if (s == s.toInt().toFloat()) s.toInt().toString()
        else String.format(Locale.FRANCE, "%.2f", s).trimEnd('0').trimEnd(',')
        return "$txt×"
    }

    /**
     * Affiche la vitesse sur le bouton : discret à 1×, en pastille de la couleur de l'appli sinon.
     * [normal] = couleur du texte quand la vitesse est normale.
     */
    fun style(tv: TextView, speed: Float, normal: Int) {
        tv.text = label(speed)
        val d = tv.resources.displayMetrics.density
        if (speed == 1f) {
            tv.background = null
            tv.setTextColor((normal and 0x00FFFFFF) or (0xB0 shl 24))
        } else {
            tv.background = android.graphics.drawable.GradientDrawable().apply {
                cornerRadius = 14 * d
                setColor(MaterialColors.getColor(tv, com.google.android.material.R.attr.colorPrimary))
            }
            tv.setTextColor(MaterialColors.getColor(tv, com.google.android.material.R.attr.colorOnPrimary))
        }
        tv.contentDescription = "Vitesse de lecture : ${label(speed)}"
    }

    /** Menu des vitesses, sous le bouton. */
    fun menu(anchor: View, player: Player, onChange: () -> Unit) {
        val cur = player.playbackParameters.speed
        val m = PopupMenu(anchor.context, anchor)
        speeds.forEachIndexed { i, s ->
            m.menu.add(0, i, i, (if (s == cur) "✓  " else "     ") + label(s) + if (s == 1f) "  (normale)" else "")
        }
        m.setOnMenuItemClickListener { item ->
            player.setPlaybackSpeed(speeds[item.itemId])
            onChange()
            true
        }
        m.show()
    }
}

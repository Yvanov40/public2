package fr.lecteur

import android.app.Activity
import android.widget.LinearLayout
import android.widget.TextView
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.slider.Slider

/** Fenêtre « Volume de Wire » : 100 à 200 % (amplification au-delà de 100 %). */
object VolumeBoost {
    const val MIN = 0
    const val MAX = 300

    fun label() = "Son · ${Settings.boost} %" + if (eqOn()) " · EQ" else ""

    private fun eqOn() = Settings.eqBass != 0 || Settings.eqVoice != 0 || Settings.eqTreble != 0

    /** Réglages tout faits : basses, voix, aigus (dB). */
    private val presets = listOf(
        "Normal" to Triple(0, 0, 0),
        "Basses" to Triple(6, 0, 1),
        "Voix" to Triple(-3, 5, 2),
        "Clair" to Triple(0, 2, 5),
        "Doux" to Triple(2, -2, -5),
        "Fête" to Triple(7, -1, 4),
        "Rock" to Triple(5, -1, 4),
        "Pop" to Triple(2, 2, 3),
        "Jazz" to Triple(3, 1, 2),
        "Classique" to Triple(3, -1, 3),
        "Électro" to Triple(6, -2, 5),
        "Hip-hop" to Triple(7, 1, 1),
        "Acoustique" to Triple(1, 2, 3),
        "Nuit" to Triple(-2, 2, -3)
    )

    private fun addEq(a: Activity, box: LinearLayout, onChange: () -> Unit) {
        val d = a.resources.displayMetrics.density
        box.addView(TextView(a).apply {
            text = "Égaliseur"
            textSize = 18f
            setPadding(0, (20 * d).toInt(), 0, (4 * d).toInt())
            Ui.title(this, 700)
        })
        val sliders = mutableListOf<Slider>()
        var syncing = false
        val group = com.google.android.material.chip.ChipGroup(a).apply { isSingleLine = false }
        fun refreshChips() {
            val cur = Triple(Settings.eqBass, Settings.eqVoice, Settings.eqTreble)
            for (i in 0 until group.childCount) {
                val c = group.getChildAt(i) as com.google.android.material.chip.Chip
                Ui.styleChip(c, presets[i].second == cur)
            }
        }
        fun apply() {
            PlayerHolder.applyBoost()
            refreshChips()
            onChange()
        }
        presets.forEach { (name, v) ->
            group.addView(com.google.android.material.chip.Chip(a).apply {
                text = name
                setOnClickListener {
                    Settings.eqBass = v.first; Settings.eqVoice = v.second; Settings.eqTreble = v.third
                    syncing = true
                    sliders[0].value = v.first.toFloat(); sliders[1].value = v.second.toFloat(); sliders[2].value = v.third.toFloat()
                    syncing = false
                    apply()
                }
            })
        }
        box.addView(group)
        listOf(
            Triple("Basses", Settings.eqBass) { x: Int -> Settings.eqBass = x },
            Triple("Voix", Settings.eqVoice) { x: Int -> Settings.eqVoice = x },
            Triple("Aigus", Settings.eqTreble) { x: Int -> Settings.eqTreble = x }
        ).forEach { (name, cur, save) ->
            val label = TextView(a).apply { textSize = 13f; alpha = 0.8f }
            fun show(x: Int) { label.text = "$name · " + (if (x > 0) "+$x" else "$x") + " dB" }
            show(cur)
            val sl = Slider(a).apply {
                valueFrom = -12f; valueTo = 12f; stepSize = 1f
                value = cur.toFloat().coerceIn(-12f, 12f)
                setLabelFormatter { v -> (if (v > 0) "+" else "") + v.toInt() + " dB" }
                addOnChangeListener { _, v, _ ->
                    show(v.toInt())
                    if (syncing) return@addOnChangeListener
                    save(v.toInt())
                    apply()
                }
            }
            sliders += sl
            box.addView(label)
            box.addView(sl)
        }
        refreshChips()
        box.addView(TextView(a).apply {
            textSize = 13f
            alpha = 0.7f
            text = "Voix : rend les podcasts plus clairs. Basses : plus de rondeur au casque. Réglé pour tout ce que Wire joue."
            setPadding(0, 0, 0, (8 * d).toInt())
        })
    }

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
            text = "100 % = volume normal. En dessous, Wire baisse le son (utile quand le téléphone est déjà au plus bas). " +
                "Au-delà, jusqu'à 300 %, il l'amplifie (vidéo ou podcast trop faible). S'il sature, redescends un peu."
        }
        val slider = Slider(a).apply {
            valueFrom = MIN.toFloat()
            valueTo = MAX.toFloat()
            stepSize = 5f
            value = (Settings.boost.coerceIn(MIN, MAX) / 5 * 5).toFloat()
            setLabelFormatter { "${it.toInt()} %" }
            addOnChangeListener { _, v, _ ->
                Settings.boost = v.toInt()
                PlayerHolder.applyBoost()
                shown.text = status(v.toInt())
                onChange()
            }
        }
        // − et + : réglage fin, de 5 % en 5 %
        fun nudge(delta: Int) {
            slider.value = (slider.value + delta).coerceIn(MIN.toFloat(), MAX.toFloat())
        }
        fun btn(label: String, delta: Int) = com.google.android.material.button.MaterialButton(
            a, null, com.google.android.material.R.attr.materialIconButtonFilledTonalStyle
        ).apply {
            text = label
            textSize = 20f
            setOnClickListener { nudge(delta) }
        }
        val line = LinearLayout(a).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = android.view.Gravity.CENTER_VERTICAL
            addView(shown, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            addView(btn("−", -5))
            addView(android.view.View(a), LinearLayout.LayoutParams((8 * d).toInt(), 1))
            addView(btn("+", 5))
        }
        box.addView(line)
        box.addView(slider)
        box.addView(hint)
        addEq(a, box, onChange)
        box.addView(com.google.android.material.materialswitch.MaterialSwitch(a).apply {
            text = "Volume régulier d'un titre à l'autre"
            isChecked = Settings.level
            setOnCheckedChangeListener { _, on -> Settings.level = on; PlayerHolder.applyBoost(); onChange() }
            setPadding(0, 0, 0, (12 * d).toInt())
        })
        MaterialAlertDialogBuilder(a)
            .setTitle("Son de Wire")
            .setView(android.widget.ScrollView(a).apply { addView(box) })
            .setPositiveButton("OK", null)
            .show()
    }
}

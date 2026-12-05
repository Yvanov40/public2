package fr.lecteur

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import java.nio.ByteBuffer
import kotlin.math.abs
import kotlin.math.tanh

/**
 * Amplification faite par Wire lui-même : chaque échantillon du son est multiplié avant d'aller au haut-parleur.
 * Ne dépend pas des effets audio du téléphone (que certains systèmes, comme HyperOS, ignorent).
 * Les crêtes sont adoucies au lieu d'être coupées net, pour éviter le grésillement.
 */
@OptIn(UnstableApi::class)
object Gain : BaseAudioProcessor() {
    /** 1 = volume normal, 2 = deux fois plus fort (200 %). */
    @Volatile var factor = 1f

    /** Volume régulier : rapproche doucement le niveau de chaque titre d'une même cible. */
    @Volatile var level = false
    private var env = 0.12f
    private var agc = 1f

    /** Mesure de l'énergie du son pour l'écran de lecture (seulement quand il est affiché). */
    @Volatile var meter = false
    private val times = LongArray(96)
    private val values = FloatArray(96)
    private var head = 0

    /** Niveau (RMS) d'un morceau de son, échantillonné un sur huit, rangé avec l'heure de son passage. */
    private fun measure(input: ByteBuffer, float: Boolean, g: Float) {
        val b = input.duplicate().order(input.order())
        val step = if (float) 32 else 16
        var sum = 0.0; var cnt = 0
        var i = b.position()
        val end = b.limit() - (if (float) 4 else 2)
        while (i <= end) {
            val v = if (float) b.getFloat(i) else b.getShort(i) / 32768f
            sum += v * v; cnt++
            i += step
        }
        if (cnt == 0) return
        val rms = (kotlin.math.sqrt(sum / cnt).toFloat() * g).let { if (it.isNaN()) 0f else it }
        synchronized(times) {
            head = (head + 1) % times.size
            times[head] = android.os.SystemClock.uptimeMillis()
            values[head] = rms
        }
    }

    /**
     * Niveau entendu en ce moment : le son est préparé un peu avant d'être joué (tampon audio),
     * on reprend donc la mesure d'il y a ~[lagMs] millisecondes.
     */
    fun heard(lagMs: Long = 320): Float {
        val want = android.os.SystemClock.uptimeMillis() - lagMs
        synchronized(times) {
            var best = 0f; var bestT = Long.MIN_VALUE
            for (k in times.indices) {
                val t = times[k]
                if (t in (bestT + 1)..want) { bestT = t; best = values[k] }
            }
            return if (want - bestT > 600) 0f else best
        }
    }

    override fun onConfigure(f: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        if (f.encoding != C.ENCODING_PCM_16BIT && f.encoding != C.ENCODING_PCM_FLOAT) {
            throw AudioProcessor.UnhandledAudioFormatException(f)
        }
        return f
    }

    /** Au-delà de 85 % de l'amplitude maximale, la courbe s'aplatit doucement vers le maximum. */
    private fun soft(x: Float): Float {
        val a = abs(x)
        if (a <= 0.85f) return x
        val y = 0.85f + 0.15f * tanh((a - 0.85f) / 0.15f)
        return if (x < 0) -y else y
    }

    override fun queueInput(input: ByteBuffer) {
        val n = input.remaining()
        if (n == 0) return
        val out = replaceOutputBuffer(n)
        val float = inputAudioFormat.encoding == C.ENCODING_PCM_FLOAT
        if (level) {
            // Niveau moyen (RMS) de ce morceau de son, puis correction lente vers la cible (~ -18 dBFS)
            val peek = input.duplicate().order(input.order()) // duplicate() perd l'ordre des octets
            var sum = 0.0; var cnt = 0
            if (float) while (peek.remaining() >= 4) { val v = peek.float; sum += v * v; cnt++ }
            else while (peek.remaining() >= 2) { val v = peek.short / 32768f; sum += v * v; cnt++ }
            if (cnt > 0) {
                val rms = kotlin.math.sqrt(sum / cnt).toFloat()
                if (rms > 0.004f) { // pas dans les silences
                    env += (rms - env) * 0.04f
                    val want = (0.12f / env.coerceAtLeast(0.01f)).coerceIn(0.5f, 3.2f)
                    agc += (want - agc) * (if (want < agc) 0.15f else 0.015f)
                }
            }
        } else agc = 1f
        val g = factor * agc
        if (meter) measure(input, float, g)
        // Avec l'égaliseur, on garde l'adoucissement des crêtes même à 100 %
        val raw = g == 1f && Eq.flat
        if (float) {
            while (input.remaining() >= 4) out.putFloat(if (raw) input.float else soft(input.float * g))
        } else {
            while (input.remaining() >= 2) {
                val s = input.short
                if (raw) out.putShort(s) else out.putShort((soft(s / 32768f * g) * 32767f).toInt().toShort())
            }
        }
        input.position(input.limit())
        out.flip()
    }
}

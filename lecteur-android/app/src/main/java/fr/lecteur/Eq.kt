package fr.lecteur

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import java.nio.ByteBuffer
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Égaliseur de Wire, calculé par l'appli (comme l'amplification) : trois réglages simples.
 * Basses (plateau sous 120 Hz), voix (bosse autour de 2,5 kHz), aigus (plateau au-dessus de 8 kHz).
 * Réglages en dB, de −12 à +12.
 */
@OptIn(UnstableApi::class)
object Eq : BaseAudioProcessor() {
    @Volatile private var version = 0
    @Volatile var bass = 0; private set
    @Volatile var voice = 0; private set
    @Volatile var treble = 0; private set

    fun set(b: Int, v: Int, t: Int) {
        bass = b.coerceIn(-12, 12); voice = v.coerceIn(-12, 12); treble = t.coerceIn(-12, 12)
        version++
    }

    val flat get() = bass == 0 && voice == 0 && treble == 0

    /** Un filtre « biquad » (formules classiques de R. Bristow-Johnson), un état par canal. */
    private class Biquad {
        var b0 = 1.0; var b1 = 0.0; var b2 = 0.0; var a1 = 0.0; var a2 = 0.0
        var z1 = DoubleArray(8); var z2 = DoubleArray(8)

        fun shelf(low: Boolean, f0: Double, db: Double, fs: Double) {
            val a = 10.0.pow(db / 40)
            val w = 2 * PI * f0 / fs
            val cw = cos(w); val sw = sin(w)
            val alpha = sw / 2 * sqrt(2.0) // pente S = 1
            val sa = 2 * sqrt(a) * alpha
            val c = if (low) doubleArrayOf(
                a * ((a + 1) - (a - 1) * cw + sa), 2 * a * ((a - 1) - (a + 1) * cw), a * ((a + 1) - (a - 1) * cw - sa),
                (a + 1) + (a - 1) * cw + sa, -2 * ((a - 1) + (a + 1) * cw), (a + 1) + (a - 1) * cw - sa
            ) else doubleArrayOf(
                a * ((a + 1) + (a - 1) * cw + sa), -2 * a * ((a - 1) + (a + 1) * cw), a * ((a + 1) + (a - 1) * cw - sa),
                (a + 1) - (a - 1) * cw + sa, 2 * ((a - 1) - (a + 1) * cw), (a + 1) - (a - 1) * cw - sa
            )
            norm(c[0], c[1], c[2], c[3], c[4], c[5])
        }

        fun peak(f0: Double, db: Double, q: Double, fs: Double) {
            val a = 10.0.pow(db / 40)
            val w = 2 * PI * f0 / fs
            val alpha = sin(w) / (2 * q)
            val cw = cos(w)
            norm(1 + alpha * a, -2 * cw, 1 - alpha * a, 1 + alpha / a, -2 * cw, 1 - alpha / a)
        }

        private fun norm(nb0: Double, nb1: Double, nb2: Double, na0: Double, na1: Double, na2: Double) {
            b0 = nb0 / na0; b1 = nb1 / na0; b2 = nb2 / na0; a1 = na1 / na0; a2 = na2 / na0
        }

        fun reset() { z1.fill(0.0); z2.fill(0.0) }

        /** Forme transposée directe II. */
        fun run(x: Double, ch: Int): Double {
            val y = b0 * x + z1[ch]
            z1[ch] = b1 * x - a1 * y + z2[ch]
            z2[ch] = b2 * x - a2 * y
            return y
        }
    }

    private val low = Biquad()
    private val mid = Biquad()
    private val high = Biquad()
    private var built = -1
    private var channels = 2
    private var rate = 44100

    override fun onConfigure(f: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        if (f.encoding != C.ENCODING_PCM_16BIT && f.encoding != C.ENCODING_PCM_FLOAT) {
            throw AudioProcessor.UnhandledAudioFormatException(f)
        }
        channels = f.channelCount.coerceIn(1, 8)
        rate = f.sampleRate.coerceAtLeast(8000)
        built = -1
        return f
    }

    override fun onFlush() {
        low.reset(); mid.reset(); high.reset()
    }

    private fun rebuild() {
        val fs = rate.toDouble()
        low.shelf(true, 120.0, bass.toDouble(), fs)
        mid.peak(2500.0, voice.toDouble(), 0.9, fs)
        high.shelf(false, minOf(8000.0, fs * 0.4), treble.toDouble(), fs)
        headroom = 10.0.pow(-maxOf(0, bass, voice, treble) / 40.0)
        built = version
    }

    /** Marge pour que les réglages poussés ne saturent pas : on baisse un peu l'entrée. */
    private var headroom = 1.0

    private fun process(x: Double, ch: Int): Double {
        var y = x * headroom
        if (bass != 0) y = low.run(y, ch)
        if (voice != 0) y = mid.run(y, ch)
        if (treble != 0) y = high.run(y, ch)
        return y
    }

    override fun queueInput(input: ByteBuffer) {
        val n = input.remaining()
        if (n == 0) return
        val out = replaceOutputBuffer(n)
        if (flat) {
            out.put(input)
            out.flip()
            return
        }
        if (built != version) rebuild()
        var ch = 0
        if (inputAudioFormat.encoding == C.ENCODING_PCM_FLOAT) {
            while (input.remaining() >= 4) {
                out.putFloat(process(input.float.toDouble(), ch).toFloat())
                ch = (ch + 1) % channels
            }
        } else {
            while (input.remaining() >= 2) {
                val y = process(input.short / 32768.0, ch) * 32767.0
                out.putShort(y.coerceIn(-32768.0, 32767.0).toInt().toShort())
                ch = (ch + 1) % channels
            }
        }
        input.position(input.limit())
        out.flip()
    }
}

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
        val g = factor
        // Avec l'égaliseur, on garde l'adoucissement des crêtes même à 100 %
        val raw = g == 1f && Eq.flat
        if (inputAudioFormat.encoding == C.ENCODING_PCM_FLOAT) {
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

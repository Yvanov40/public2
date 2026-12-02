package fr.lecteur

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Vérifie que l'amplification de Wire agit vraiment sur le son. */
class GainTest {
    private fun run(factor: Float, samples: ShortArray): ShortArray {
        Gain.factor = factor
        Gain.configure(AudioProcessor.AudioFormat(44100, 1, C.ENCODING_PCM_16BIT))
        Gain.flush()
        val inp = ByteBuffer.allocateDirect(samples.size * 2).order(ByteOrder.nativeOrder())
        samples.forEach { inp.putShort(it) }
        inp.flip()
        Gain.queueInput(inp)
        val out = Gain.output
        return ShortArray(samples.size) { out.short }
    }

    @Test
    fun doubleLeSon() {
        val r = run(2f, shortArrayOf(1000, -1000, 5000))
        println("Gain ×2 : ${r.toList()}")
        assertEquals(2000.0, r[0].toDouble(), 2.0)
        assertEquals(-2000.0, r[1].toDouble(), 2.0)
        assertEquals(10000.0, r[2].toDouble(), 2.0)
    }

    @Test
    fun normalSansChangement() {
        val r = run(1f, shortArrayOf(1234, -4321))
        assertEquals(1234, r[0].toInt().toLong().toInt())
        assertEquals(-4321, r[1].toInt())
    }

    @Test
    fun cretesAdoucies() {
        val r = run(2f, shortArrayOf(30000, -30000))
        println("Crêtes ×2 : ${r.toList()}")
        assertTrue(r[0] in 27000..32767)
        assertTrue(r[1] in -32767..-27000)
    }
}

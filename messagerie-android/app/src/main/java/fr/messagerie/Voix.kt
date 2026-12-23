package fr.messagerie

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Locale
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/** Enregistre le micro en WAV (16 kHz, mono), format accepté par OVH pour l'annonce. */
class Micro {
    @Volatile private var actif = false
    private var fil: Thread? = null
    private val son = ByteArrayOutputStream()

    @SuppressLint("MissingPermission") // demandée par l'écran avant l'appel
    fun demarrer() {
        val min = AudioRecord.getMinBufferSize(HZ, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val rec = AudioRecord(MediaRecorder.AudioSource.MIC, HZ, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, min * 4)
        if (rec.state != AudioRecord.STATE_INITIALIZED) {
            rec.release()
            throw IOException("Le micro n'est pas disponible")
        }
        actif = true
        rec.startRecording()
        fil = thread {
            val t = ByteArray(min)
            while (actif && son.size() < HZ * 2 * MAX_SECONDES) {
                val n = rec.read(t, 0, t.size)
                if (n <= 0) break
                son.write(t, 0, n)
            }
            rec.stop()
            rec.release()
        }
    }

    fun arreter(vers: File) {
        actif = false
        fil?.join(2000)
        vers.writeBytes(wav(son.toByteArray()))
    }

    companion object {
        const val HZ = 16_000
        const val MAX_SECONDES = 60

        fun wav(pcm: ByteArray): ByteArray = ByteBuffer.allocate(44 + pcm.size).order(ByteOrder.LITTLE_ENDIAN).apply {
            put("RIFF".toByteArray()); putInt(36 + pcm.size); put("WAVEfmt ".toByteArray())
            putInt(16); putShort(1); putShort(1); putInt(HZ); putInt(HZ * 2); putShort(2); putShort(16)
            put("data".toByteArray()); putInt(pcm.size); put(pcm)
        }.array()
    }
}

/** Fait lire un texte par la voix de synthèse du téléphone. Bloquant, à lancer hors du fil principal. */
fun lireDansFichier(ctx: Context, texte: String, vers: File) {
    val pret = CompletableFuture<Int>()
    val tts = TextToSpeech(ctx) { pret.complete(it) }
    try {
        if (pret.get(15, TimeUnit.SECONDS) != TextToSpeech.SUCCESS) throw IOException("La voix de synthèse n'est pas disponible")
        if (tts.setLanguage(Locale.FRANCE) < 0) throw IOException("La voix française n'est pas installée sur ce téléphone")
        val fini = CompletableFuture<Boolean>()
        tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(id: String?) {}
            override fun onDone(id: String?) { fini.complete(true) }
            @Deprecated("Deprecated in Java") override fun onError(id: String?) { fini.complete(false) }
        })
        if (tts.synthesizeToFile(texte, null, vers, "t") != TextToSpeech.SUCCESS || !fini.get(60, TimeUnit.SECONDS))
            throw IOException("La voix de synthèse a échoué")
    } finally {
        tts.shutdown()
    }
}

/** Messages d'exemple, pour essayer l'appli sans compte OVH. */
class Demo(private val ctx: Context) : Messagerie {
    private val p = ctx.getSharedPreferences("demo", Context.MODE_PRIVATE)

    override fun messages(): List<Message> {
        val supprimes = p.getStringSet("supprimes", emptySet())!!
        val debut = p.getLong("debut", 0L).takeIf { it > 0 }
            ?: System.currentTimeMillis().also { p.edit().putLong("debut", it).apply() }
        return TEXTES.mapIndexed { i, (n, t) ->
            Message(i + 1L, n, debut - ECARTS[i] * 60_000L, t.length / 14)
        }.filter { "${it.id}" !in supprimes }
    }

    override fun audio(id: Long, vers: File) = lireDansFichier(ctx, transcription(id), vers)
    override fun transcription(id: Long) = TEXTES[id.toInt() - 1].second
    override fun supprimer(id: Long) =
        p.edit().putStringSet("supprimes", p.getStringSet("supprimes", emptySet())!! + "$id").apply()

    companion object {
        private val ECARTS = listOf(12, 190, 1500, 4400)

        // Numéros réservés à la fiction par l'Arcep
        val TEXTES = listOf(
            "+33639980112" to "Salut, c'est Camille. Je suis en avance, je t'attends devant le café. Rappelle-moi si tu as un souci.",
            "+33199004521" to "Bonjour, ici le garage. Votre voiture est prête, vous pouvez passer la chercher jusqu'à dix-neuf heures.",
            "" to "Bonjour, je vous appelle au sujet de l'annonce. Est-ce que le vélo est toujours disponible ? Je rappellerai ce soir.",
            "+33639980457" to "Coucou, c'est Papi. Rien d'urgent, je voulais juste prendre de tes nouvelles. Bisous.",
        )
    }
}

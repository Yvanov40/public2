package fr.messagerie

import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

/** L'appli face à un faux serveur OVH, qui vérifie aussi les signatures. */
@RunWith(RobolectricTestRunner::class)
class OvhTest {
    private val cles = Cles("AK", "AS", "CK")
    private val ligne = Ligne("ab1-ovh-1", "0033972100000")
    private val recu = mutableListOf<String>()
    private val s = MockWebServer()
    private lateinit var base: String
    private var telechargements = 0
    private var bonneSignature = true

    @Before fun demarrer() {
        s.start()
        base = "http://127.0.0.1:${s.port}"
        s.dispatcher = object : Dispatcher() { override fun dispatch(request: RecordedRequest): MockResponse {
            val url = request.path!!
            val methode = request.method!!
            val corps = request.body.readByteArray()
            val h = request.headers
            if (url.startsWith("/1.0/") && url != "/1.0/auth/time") {
                val t = h["X-Ovh-Timestamp"]!!.toLong()
                val attendu = Ovh.signature(cles, methode, base + url, corps.decodeToString(), t)
                // L'horloge du serveur a 1000 s d'avance
                if (h["X-Ovh-Signature"] != attendu || t < System.currentTimeMillis() / 1000 + 900) bonneSignature = false
            }
            recu += "$methode $url ${if (corps.size < 300) corps.decodeToString() else "${corps.size} octets"}".trim()
            val v = "/1.0/telephony/ab1-ovh-1/voicemail/0033972100000"
            val (code, rep) = when ("$methode $url") {
                "GET /1.0/auth/time" -> 200 to "${System.currentTimeMillis() / 1000 + 1000}"
                "GET /1.0/telephony" -> 200 to """["ab1-ovh-1"]"""
                "GET /1.0/telephony/ab1-ovh-1/voicemail" -> 200 to """["0033972100000"]"""
                "GET $v/directories" -> 200 to if (h["X-Pagination-Mode"] == null) "[1]" else
                    """[{"id":1,"caller":"0033639980112","creationDatetime":"2026-12-20T10:00:00+01:00","duration":7,"dir":"inbox"},
                        {"id":2,"caller":null,"creationDatetime":"2026-12-21T10:00:00+01:00","duration":3,"dir":"inbox"}]"""
                "GET $v/directories/1/download?format=mp3" ->
                    200 to if (telechargements++ < 2) """{"status":"doing","url":""}""" else """{"status":"done","url":"$base/son"}"""
                "GET $v/directories/1/transcript?format=text" -> 200 to """{"status":"done","url":"$base/texte"}"""
                "GET /son" -> 200 to "SON"
                "GET /texte" -> 200 to "00:00.000 --> 00:02.000\nBonjour,\n\n00:02.000 --> 00:03.000\nc'est moi."
                "DELETE $v/directories/1" -> 200 to "null"
                "DELETE $v/directories/9" -> 404 to """{"message":"absent"}"""
                "DELETE $v/directories/8" -> 403 to """{"message":"interdit"}"""
                "POST /1.0/me/document" -> 200 to """{"id":"doc-1","putUrl":"$base/depot"}"""
                "PUT /depot" -> 201 to ""
                "GET $v/greetings" -> 200 to "[5]"
                "DELETE $v/greetings/5" -> 200 to "null"
                "POST $v/greetings" -> 200 to "77"
                "PUT /1.0/telephony/ab1-ovh-1/line/0033972100000/options" -> 200 to "null"
                else -> 500 to "{}"
            }
            return MockResponse().setResponseCode(code).setBody(rep)
        } }
    }

    @After fun arreter() = s.shutdown()

    private fun ovh() = Ovh(cles, "$base/1.0", attente = 5)

    @Test fun lignesEtMessages() {
        val o = ovh()
        assertEquals(listOf(ligne), o.lignes())
        val m = o.messagerie(ligne).messages()
        assertEquals(listOf(2L, 1L), m.map { it.id })
        assertEquals("", m[0].appelant)
        assertEquals("+33639980112", m[1].appelant)
        assertEquals(7, m[1].duree)
        assertTrue(bonneSignature)
    }

    @Test fun audioAttendQueLeFichierSoitPret() {
        val f = File.createTempFile("son", null)
        ovh().messagerie(ligne).audio(1, f)
        assertEquals("SON", f.readText())
        assertEquals(3, telechargements)
    }

    @Test fun transcription() = assertEquals("Bonjour, c'est moi.", ovh().messagerie(ligne).transcription(1))

    @Test fun suppression() {
        val m = ovh().messagerie(ligne)
        m.supprimer(1)
        m.supprimer(9) // déjà supprimé : pas d'erreur
        assertEquals(403, assertThrows(ErreurOvh::class.java) { m.supprimer(8) }.code)
        assertTrue(bonneSignature)
    }

    @Test fun annonce() {
        val f = File.createTempFile("son", ".wav").apply { writeBytes(Micro.wav(ByteArray(1000))) }
        ovh().changerAnnonce(ligne, f)
        assertTrue(recu.contains("PUT /depot 1044 octets"))
        assertTrue(recu.last().startsWith("POST /1.0/telephony/ab1-ovh-1/voicemail/0033972100000/greetings"))
        assertTrue(recu.last().contains("\"dir\":\"greet\"") && recu.last().contains("doc-1"))
        assertTrue(bonneSignature)
    }

    @Test fun ligneToujoursAuRepondeur() {
        ovh().toujoursRepondre(ligne)
        assertTrue(recu.last().contains("\"forwardUnconditionalNature\":\"voicemail\""))
        assertTrue(bonneSignature)
    }

    @Test fun numerosEtCodes() {
        assertEquals("+33612345678", Numeros.international("06 12 34 56 78"))
        assertEquals("+33612345678", Numeros.international("0033612345678"))
        assertEquals("", Numeros.international("anonymous"))
        assertEquals("06 12 34 56 78", Numeros.lisible("+33612345678"))
        assertEquals("**61*+33972100000*11*20#", Renvoi.SANS_REPONSE.activer(ligne.numero))
        assertEquals("**67*+33972100000#", Renvoi.OCCUPE.activer(ligne.numero))
    }
}

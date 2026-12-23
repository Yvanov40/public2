package fr.messagerie

import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

class ErreurOvh(val code: Int, message: String) : IOException(message)

data class Cles(val application: String, val secret: String, val utilisateur: String)

/** Accès à l'API téléphonie d'OVHcloud. Tous les appels sont bloquants : à lancer hors du fil principal. */
class Ovh(
    private val cles: Cles,
    private val base: String = "https://eu.api.ovh.com/1.0",
    private val attente: Long = 1000,
) {
    private var decalage: Long? = null

    private fun heure(): Long {
        val d = decalage ?: run {
            // L'horloge du téléphone peut différer de celle d'OVH, qui refuse alors la signature
            val (code, texte) = http("GET", "$base/auth/time", null, emptyMap())
            if (code != 200) throw ErreurOvh(code, "OVH ne répond pas (erreur $code)")
            (texte.trim().toLong() - System.currentTimeMillis() / 1000).also { decalage = it }
        }
        return System.currentTimeMillis() / 1000 + d
    }

    private fun http(methode: String, url: String, corps: ByteArray?, entetes: Map<String, String>): Pair<Int, String> {
        val c = URL(url).openConnection() as HttpURLConnection
        try {
            c.requestMethod = methode
            c.connectTimeout = 15_000
            c.readTimeout = 30_000
            entetes.forEach(c::setRequestProperty)
            if (corps != null) {
                c.doOutput = true
                c.setFixedLengthStreamingMode(corps.size)
                c.outputStream.use { it.write(corps) }
            }
            val code = c.responseCode
            val flux = if (code < 400) c.inputStream else c.errorStream
            return code to (flux?.use { it.readBytes().decodeToString() } ?: "")
        } finally {
            c.disconnect()
        }
    }

    private fun appel(methode: String, chemin: String, corps: JSONObject? = null, liste: Boolean = false): Any? {
        val url = base + chemin
        val texte = corps?.toString() ?: ""
        val t = heure()
        val entetes = buildMap {
            put("X-Ovh-Application", cles.application)
            put("X-Ovh-Consumer", cles.utilisateur)
            put("X-Ovh-Timestamp", "$t")
            put("X-Ovh-Signature", signature(cles, methode, url, texte, t))
            put("Content-Type", "application/json")
            // Les objets complets en une requête, au lieu de leurs seuls identifiants
            if (liste) put("X-Pagination-Mode", "CachedObjectList-Pages")
        }
        val (code, rep) = http(methode, url, corps?.let { texte.toByteArray() }, entetes)
        if (code >= 400) {
            val detail = runCatching { JSONObject(rep).getString("message") }.getOrDefault("")
            throw ErreurOvh(
                code,
                when (code) {
                    401, 403 -> "OVH refuse les clés. Vérifie-les ou crées-en de nouvelles. ($detail)"
                    else -> "Erreur OVH $code. $detail"
                },
            )
        }
        return if (rep.isBlank()) null else JSONTokener(rep).nextValue()
    }

    fun lignes(): List<Ligne> =
        chaines(appel("GET", "/telephony")).flatMap { compte ->
            chaines(appel("GET", "/telephony/$compte/voicemail")).map { Ligne(compte, it) }
        }

    fun messagerie(ligne: Ligne) = object : Messagerie {
        private val racine = chemin(ligne) + "/directories"

        override fun messages(): List<Message> {
            val rep = appel("GET", racine, liste = true) as JSONArray
            return (0 until rep.length()).map { i ->
                val o = rep.get(i) as? JSONObject ?: appel("GET", "$racine/${rep.get(i)}") as JSONObject
                Message.depuisOvh(o)
            }.sortedByDescending { it.date }
        }

        override fun audio(id: Long, vers: File) = telecharger(fichierPret("$racine/$id/download?format=mp3"), vers)

        override fun transcription(id: Long): String {
            val tmp = File.createTempFile("texte", null)
            try {
                telecharger(fichierPret("$racine/$id/transcript?format=text"), tmp)
                return nettoyerTranscription(tmp.readText())
            } finally {
                tmp.delete()
            }
        }

        override fun supprimer(id: Long) {
            try {
                appel("DELETE", "$racine/$id")
            } catch (e: ErreurOvh) {
                if (e.code != 404) throw e // déjà supprimé
            }
        }
    }

    /** Tout appel reçu par la ligne part directement au répondeur, sans téléphone SIP branché. */
    fun toujoursRepondre(ligne: Ligne) {
        appel(
            "PUT", "/telephony/${ligne.compte}/line/${ligne.service}/options",
            JSONObject()
                .put("forwardUnconditional", true)
                .put("forwardUnconditionalNature", "voicemail")
                .put("forwardUnconditionalNumber", ligne.service),
        )
    }

    fun changerAnnonce(ligne: Ligne, son: File) {
        val doc = appel("POST", "/me/document", JSONObject().put("name", "annonce-${System.currentTimeMillis()}.wav")) as JSONObject
        val (code, _) = http("PUT", doc.getString("putUrl"), son.readBytes(), mapOf("Content-Type" to "multipart/form-data"))
        if (code >= 400) throw ErreurOvh(code, "L'annonce n'a pas pu être envoyée (erreur $code)")
        val racine = chemin(ligne) + "/greetings"
        val anciennes = chaines(appel("GET", racine))
        anciennes.forEach { appel("DELETE", "$racine/$it") }
        appel("POST", racine, JSONObject().put("dir", "greet").put("documentId", doc.getString("id")))
    }

    private fun chemin(l: Ligne) = "/telephony/${l.compte}/voicemail/${l.service}"

    private fun chaines(rep: Any?): List<String> =
        (rep as? JSONArray)?.let { a -> (0 until a.length()).map { a.get(it).toString() } } ?: emptyList()

    /** OVH prépare le fichier en tâche de fond : l'adresse n'est valable qu'une fois l'état « done » atteint. */
    private fun fichierPret(chemin: String): String {
        repeat(30) {
            val o = appel("GET", chemin) as JSONObject
            when (o.optString("status")) {
                "done" -> return o.getString("url")
                "todo", "doing" -> Thread.sleep(attente)
                else -> throw IOException("OVH n'a pas pu préparer le fichier")
            }
        }
        throw IOException("OVH met trop de temps à préparer le fichier. Réessaie dans un instant.")
    }

    private fun telecharger(url: String, vers: File) {
        val c = URL(url).openConnection() as HttpURLConnection
        val tmp = File(vers.path + ".part")
        try {
            c.connectTimeout = 15_000
            c.readTimeout = 30_000
            if (c.responseCode != 200) throw IOException("Téléchargement impossible (erreur ${c.responseCode})")
            c.inputStream.use { e -> tmp.outputStream().use { e.copyTo(it) } }
            vers.delete()
            if (!tmp.renameTo(vers)) throw IOException("Enregistrement impossible sur le téléphone")
        } finally {
            tmp.delete()
            c.disconnect()
        }
    }

    companion object {
        /** Page OVH qui crée les trois clés, limitées à ce que fait l'appli. */
        const val CREER_CLES = "https://eu.api.ovh.com/createToken/" +
            "?GET=/telephony&GET=/telephony/*&PUT=/telephony/*/line/*/options" +
            "&POST=/telephony/*/voicemail/*&DELETE=/telephony/*/voicemail/*&POST=/me/document"

        fun signature(c: Cles, methode: String, url: String, corps: String, t: Long): String {
            val brut = "${c.secret}+${c.utilisateur}+$methode+$url+$corps+$t"
            return "$1$" + MessageDigest.getInstance("SHA-1").digest(brut.toByteArray()).joinToString("") { "%02x".format(it) }
        }

        /** Le texte arrive sous forme de sous-titres : on retire les minutages. */
        fun nettoyerTranscription(brut: String): String =
            brut.lines().map { it.trim() }
                .filter { it.isNotEmpty() && it != "WEBVTT" && !Regex("""[\d:.,]+\s*-+>\s*[\d:.,]+""").matches(it) }
                .joinToString(" ")
    }
}

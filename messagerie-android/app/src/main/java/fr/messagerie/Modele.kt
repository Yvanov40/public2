package fr.messagerie

import org.json.JSONObject
import java.io.File
import java.time.OffsetDateTime

data class Message(
    val id: Long,
    /** Numéro international (+33…), vide si masqué */
    val appelant: String,
    /** Millisecondes */
    val date: Long,
    val duree: Int,
) {
    fun json(): JSONObject = JSONObject().put("id", id).put("appelant", appelant).put("date", date).put("duree", duree)

    companion object {
        fun lire(o: JSONObject) = Message(o.getLong("id"), o.getString("appelant"), o.getLong("date"), o.getInt("duree"))

        fun depuisOvh(o: JSONObject) = Message(
            id = o.getLong("id"),
            appelant = Numeros.international(if (o.isNull("caller")) "" else o.optString("caller")),
            date = runCatching { OffsetDateTime.parse(o.getString("creationDatetime")).toInstant().toEpochMilli() }.getOrDefault(0L),
            duree = o.optInt("duration"),
        )
    }
}

/** Une ligne OVH qui possède un répondeur. */
data class Ligne(val compte: String, val service: String) {
    val numero get() = Numeros.international(service)
}

object Numeros {
    /** 0033612345678, 0612345678 ou +33612345678 → +33612345678 ; vide si ce n'est pas un numéro */
    fun international(brut: String): String {
        val n = brut.filter { it.isDigit() || it == '+' }
        return when {
            n.count { it.isDigit() } < 3 -> ""
            n.startsWith("+") -> n
            n.startsWith("00") -> "+" + n.drop(2)
            n.length == 10 && n.startsWith("0") -> "+33" + n.drop(1)
            n.length == 11 && n.startsWith("33") -> "+$n"
            else -> n
        }
    }

    /** +33612345678 → 06 12 34 56 78 */
    fun lisible(n: String): String =
        if (n.startsWith("+33") && n.length == 12) ("0" + n.drop(3)).chunked(2).joinToString(" ") else n
}

/** Les trois cas où l'opérateur renvoie l'appel vers la messagerie, et leurs codes GSM. */
enum class Renvoi(val code: String, val titre: String) {
    SANS_REPONSE("61", "Je ne réponds pas"),
    OCCUPE("67", "Je suis déjà en ligne ou je refuse l'appel"),
    INJOIGNABLE("62", "Téléphone éteint ou sans réseau");

    fun activer(numero: String) =
        if (this == SANS_REPONSE) "**$code*$numero*11*20#" else "**$code*$numero#"

    val verifier get() = "*#$code#"
}

/** Ce que l'appli demande à une messagerie : OVH, ou la démonstration. */
interface Messagerie {
    fun messages(): List<Message>
    fun audio(id: Long, vers: File)
    fun transcription(id: Long): String
    fun supprimer(id: Long)
}

package fr.messagerie

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Tout ce que l'appli garde sur le téléphone. */
class Reglages(private val ctx: Context) {
    private val p = ctx.getSharedPreferences("messagerie", Context.MODE_PRIVATE)

    var demo: Boolean
        get() = p.getBoolean("demo", false)
        set(v) = p.edit().putBoolean("demo", v).apply()

    /** Les clés OVH, chiffrées par le coffre du téléphone. */
    var cles: Cles?
        get() = runCatching {
            val o = JSONObject(Coffre.dechiffrer(p.getString("cles", null)!!))
            Cles(o.getString("a"), o.getString("s"), o.getString("u"))
        }.getOrNull()
        set(v) = p.edit().putString("cles", v?.let {
            Coffre.chiffrer(JSONObject().put("a", it.application).put("s", it.secret).put("u", it.utilisateur).toString())
        }).apply()

    var ligne: Ligne?
        get() = p.getString("ligne", null)?.split("|")?.let { Ligne(it[0], it[1]) }
        set(v) = p.edit().putString("ligne", v?.let { "${it.compte}|${it.service}" }).apply()

    var ecoutes: Set<String>
        get() = p.getStringSet("ecoutes", emptySet())!!.toSet()
        set(v) = p.edit().putStringSet("ecoutes", v).apply()

    /** Null tant qu'aucune relève n'a eu lieu : la première ne déclenche pas de notification. */
    var messages: List<Message>?
        get() = p.getString("messages", null)?.let { t ->
            val a = JSONArray(t)
            (0 until a.length()).map { Message.lire(a.getJSONObject(it)) }
        }
        set(v) = p.edit().putString("messages", v?.let { l -> JSONArray(l.map { it.json() }).toString() }).apply()

    fun texte(id: Long): String? = p.getString("texte-$id", null)
    fun texte(id: Long, t: String) = p.edit().putString("texte-$id", t).apply()

    /** Numéro de l'ancienne messagerie de l'opérateur, pour pouvoir y revenir. */
    fun ancienne(op: String): String = p.getString("ancienne-$op", "")!!
    fun ancienne(op: String, n: String) = p.edit().putString("ancienne-$op", n).apply()

    private val dossier get() = File(ctx.filesDir, "messages").apply { mkdirs() }
    fun fichier(id: Long) = File(dossier, "$id.audio")

    fun oublier(id: Long) {
        fichier(id).delete()
        ecoutes = ecoutes - "$id"
        p.edit().remove("texte-$id").apply()
    }

    /** Oublie la ligne et ses messages, mais pas les numéros qui permettent de revenir à l'opérateur. */
    fun toutEffacer() {
        p.edit().apply { p.all.keys.filterNot { it.startsWith("ancienne-") }.forEach(::remove) }.apply()
        dossier.deleteRecursively()
    }

    fun messagerie(): Messagerie? = if (demo) Demo(ctx) else {
        val c = cles
        val l = ligne
        if (c != null && l != null) Ovh(c).messagerie(l) else null
    }

    /** Relève les messages, et renvoie ceux qui viennent d'arriver. */
    fun relever(m: Messagerie): List<Message> {
        val avant = messages
        val apres = m.messages()
        val ids = apres.mapTo(HashSet()) { it.id }
        avant?.filter { it.id !in ids }?.forEach { oublier(it.id) }
        messages = apres
        if (avant == null) return emptyList()
        val connus = avant.mapTo(HashSet()) { it.id }
        return apres.filter { it.id !in connus }
    }
}

private object Coffre {
    private const val NOM = "messagerie"

    private fun cle(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(NOM, null) as? SecretKey)?.let { return it }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").run {
            init(
                KeyGenParameterSpec.Builder(NOM, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .build(),
            )
            generateKey()
        }
    }

    fun chiffrer(t: String): String {
        val c = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, cle()) }
        return Base64.encodeToString(c.iv + c.doFinal(t.toByteArray()), Base64.NO_WRAP)
    }

    fun dechiffrer(t: String): String {
        val b = Base64.decode(t, Base64.NO_WRAP)
        val c = Cipher.getInstance("AES/GCM/NoPadding").apply {
            init(Cipher.DECRYPT_MODE, cle(), GCMParameterSpec(128, b, 0, 12))
        }
        return c.doFinal(b, 12, b.size - 12).decodeToString()
    }
}

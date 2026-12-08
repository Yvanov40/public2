package fr.lecteur

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject

/**
 * Plusieurs utilisateurs sur le même téléphone : chacun a ses abonnements, son historique, ses positions,
 * ses statistiques et ses réglages (couleur, style…). Le premier utilisateur garde les données d'origine ;
 * les suivants ont leurs propres fichiers (« store_<id> », « settings_<id> », « stats_<id> »).
 */
object Profiles {
    class Profile(val id: String, val name: String, val icon: String)

    /** Icônes au choix. */
    val icons = listOf(
        "🦊", "🐼", "🐸", "🐱", "🐶", "🦁", "🐯", "🐻", "🐨", "🐰", "🐧", "🦉",
        "🐙", "🦄", "🐢", "🐝", "🌵", "🌻", "🍄", "🌙", "⭐", "🔥", "🌊", "⚡",
        "🎧", "🎸", "🎹", "🥁", "🎮", "🚀", "⚽", "🏀", "🍕", "🍩", "👾", "🤖"
    )

    private lateinit var p: SharedPreferences

    fun init(ctx: Context) {
        p = ctx.getSharedPreferences("profiles", Context.MODE_PRIVATE)
    }

    /** Utilisateur en cours ("" : le premier, celui des données d'origine). */
    val active: String get() = p.getString("active", "") ?: ""

    /** Nom du fichier de données [base] pour l'utilisateur [id]. */
    fun file(base: String, id: String = active) = if (id.isEmpty()) base else "${base}_$id"

    fun list(): List<Profile> {
        val a = try { JSONArray(p.getString("list", "[]")) } catch (_: Exception) { JSONArray() }
        val out = (0 until a.length()).mapNotNull { a.optJSONObject(it) }.map {
            Profile(it.optString("id"), it.optString("name"), it.optString("icon"))
        }.toMutableList()
        // Le premier utilisateur existe toujours
        if (out.none { it.id.isEmpty() }) out.add(0, Profile("", "Moi", "🎧"))
        return out
    }

    private fun save(list: List<Profile>) {
        val a = JSONArray()
        list.forEach { a.put(JSONObject().put("id", it.id).put("name", it.name).put("icon", it.icon)) }
        p.edit().putString("list", a.toString()).apply()
    }

    fun current(): Profile = list().firstOrNull { it.id == active } ?: list().first()

    fun add(name: String, icon: String): Profile {
        val pr = Profile(java.lang.Long.toString(System.currentTimeMillis(), 36), name, icon)
        save(list() + pr)
        return pr
    }

    fun update(id: String, name: String, icon: String) =
        save(list().map { if (it.id == id) Profile(id, name, icon) else it })

    /** Supprime l'utilisateur et toutes ses données (jamais le premier, ni celui en cours). */
    fun remove(ctx: Context, id: String) {
        if (id.isEmpty() || id == active) return
        save(list().filterNot { it.id == id })
        for (base in listOf("store", "settings", "stats")) {
            ctx.getSharedPreferences(file(base, id), Context.MODE_PRIVATE).edit().clear().commit()
            try { ctx.deleteSharedPreferences(file(base, id)) } catch (_: Exception) {}
        }
    }

    /** Couleur choisie par un utilisateur (clé de [Settings.colors]). */
    fun colorOf(ctx: Context, id: String): String =
        ctx.getSharedPreferences(file("settings", id), Context.MODE_PRIVATE).getString("color", "auto") ?: "auto"

    fun setColor(ctx: Context, id: String, key: String) =
        ctx.getSharedPreferences(file("settings", id), Context.MODE_PRIVATE).edit().putString("color", key).commit()

    /** Passe à un autre utilisateur : toutes les données sont relues depuis ses fichiers. */
    fun switchTo(ctx: Context, id: String) {
        p.edit().putString("active", id).commit()
        Store.init(ctx)
        Settings.init(ctx)
        Stats.init(ctx)
        Settings.applyNightMode()
    }
}

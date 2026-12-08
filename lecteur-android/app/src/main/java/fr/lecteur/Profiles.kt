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
    val active: String get() = if (!::p.isInitialized) "" else p.getString("active", "") ?: ""

    /** Nom du fichier de données [base] pour l'utilisateur [id]. */
    fun file(base: String, id: String = active) = if (id.isEmpty()) base else "${base}_$id"

    fun list(): List<Profile> {
        val a = try { JSONArray(if (::p.isInitialized) p.getString("list", "[]") else "[]") } catch (_: Exception) { JSONArray() }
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
        photoFile(ctx, id).delete()
        for (base in listOf("store", "settings", "stats")) {
            ctx.getSharedPreferences(file(base, id), Context.MODE_PRIVATE).edit().clear().commit()
            try { ctx.deleteSharedPreferences(file(base, id)) } catch (_: Exception) {}
        }
    }

    // ——— Photo comme icône : icon = « photo:<version> », image carrée dans les fichiers de l'appli ———

    fun isPhoto(icon: String) = icon.startsWith("photo:")

    fun photoFile(ctx: Context, id: String) =
        java.io.File(ctx.filesDir, "profils").apply { mkdirs() }.let { java.io.File(it, (if (id.isEmpty()) "premier" else id) + ".jpg") }

    /** Photo en attente (choisie dans la fenêtre de création, avant d'avoir un identifiant). */
    fun pendingFile(ctx: Context) = photoFile(ctx, "_attente")

    fun photo(ctx: Context, id: String, icon: String): android.graphics.Bitmap? {
        if (!isPhoto(icon)) return null
        val f = if (icon == "photo:attente") pendingFile(ctx) else photoFile(ctx, id)
        return if (f.exists()) android.graphics.BitmapFactory.decodeFile(f.path) else null
    }

    /** Lit l'image choisie, la recadre en carré au centre (320 px) et la garde en attente. */
    fun importPhoto(ctx: Context, uri: android.net.Uri): Boolean = try {
        val opts = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
        ctx.contentResolver.openInputStream(uri)?.use { android.graphics.BitmapFactory.decodeStream(it, null, opts) }
        var sample = 1
        while (minOf(opts.outWidth, opts.outHeight) / (sample * 2) >= 320) sample *= 2
        val bmp = ctx.contentResolver.openInputStream(uri)?.use {
            android.graphics.BitmapFactory.decodeStream(it, null, android.graphics.BitmapFactory.Options().apply { inSampleSize = sample })
        } ?: error("image illisible")
        // Photo prise de travers : on suit l'orientation EXIF
        val rot = try {
            ctx.contentResolver.openInputStream(uri)?.use {
                when (android.media.ExifInterface(it).getAttributeInt(
                    android.media.ExifInterface.TAG_ORIENTATION, 1)) { 6 -> 90f; 3 -> 180f; 8 -> 270f; else -> 0f }
            } ?: 0f
        } catch (_: Throwable) { 0f }
        val side = minOf(bmp.width, bmp.height)
        val m = android.graphics.Matrix().apply { val s = 320f / side; postScale(s, s); postRotate(rot) }
        val sq = android.graphics.Bitmap.createBitmap(bmp, (bmp.width - side) / 2, (bmp.height - side) / 2, side, side, m, true)
        pendingFile(ctx).outputStream().use { sq.compress(android.graphics.Bitmap.CompressFormat.JPEG, 90, it) }
        true
    } catch (_: Exception) { false }

    /** Valide la photo en attente pour l'utilisateur [id] : renvoie la nouvelle valeur d'icône. */
    fun commitPhoto(ctx: Context, id: String): String {
        val f = pendingFile(ctx)
        if (f.exists()) { photoFile(ctx, id).delete(); f.renameTo(photoFile(ctx, id)) }
        return "photo:" + System.currentTimeMillis()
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

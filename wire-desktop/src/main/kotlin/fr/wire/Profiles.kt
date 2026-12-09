package fr.wire

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import org.json.JSONArray
import org.json.JSONObject
import java.awt.image.BufferedImage
import java.io.File
import javax.imageio.ImageIO

/** Un utilisateur : son nom, son icône (émoji, ou « photo:… ») et sa couleur. */
data class Profile(val id: String, val name: String, val icon: String, val color: String)

/**
 * Plusieurs utilisateurs sur le même ordinateur, comme sur le téléphone :
 * chacun a ses propres données (abonnements, historique, réglages…).
 */
object Profiles {
    private val file get() = File(wireDir, "profiles.json")

    /** Couleurs proposées (les mêmes que sur le téléphone). */
    val colors = listOf(
        "red" to 0xFFB4231F, "orange" to 0xFFC46A00, "pink" to 0xFFC2477F, "purple" to 0xFF6750A4,
        "blue" to 0xFF0B57D0, "teal" to 0xFF008A8A, "green" to 0xFF1E8E3E, "yellow" to 0xFF8B6A00,
        "indigo" to 0xFF3F51B5, "brown" to 0xFF8B5A2B, "grey" to 0xFF4A5568
    )
    val emojis = listOf(
        "🎧", "😀", "😎", "🤓", "🥳", "😺", "🐶", "🦊", "🐼", "🐨", "🦁", "🐸",
        "🐵", "🦄", "🐙", "🐢", "🌻", "🌈", "⭐", "🔥", "⚡", "🍀", "🍕", "🍩",
        "⚽", "🏀", "🎸", "🎹", "🎮", "🚀", "🚲", "📚", "🎨", "👑", "💎", "❤️"
    )

    private var data: JSONObject = try { JSONObject(file.readText()) } catch (_: Exception) { JSONObject() }

    /** Identifiant de l'utilisateur actif ("" = le premier). */
    var active: String = data.optString("active")
        private set

    /** Change à chaque modification : l'interface se redessine. */
    var version by mutableStateOf(0)
        private set

    @Synchronized private fun save() {
        data.put("active", active)
        runCatching { file.writeText(data.toString()) }
        version++
    }

    private fun custom(): JSONArray = data.optJSONArray("list") ?: JSONArray().also { data.put("list", it) }

    @Synchronized fun list(): List<Profile> {
        val a = custom()
        val first = data.optJSONObject("first")
        return listOf(Profile("", first?.optString("name")?.ifEmpty { null } ?: "Moi",
            first?.optString("icon")?.ifEmpty { null } ?: "🎧", first?.optString("color")?.ifEmpty { null } ?: "red")) +
            (0 until a.length()).mapNotNull { a.optJSONObject(it) }.map {
                Profile(it.optString("id"), it.optString("name"), it.optString("icon").ifEmpty { "🎧" }, it.optString("color").ifEmpty { "red" })
            }
    }

    fun current(): Profile = list().firstOrNull { it.id == active } ?: list().first()

    fun seed(p: Profile = current()): Color = Color(colors.firstOrNull { it.first == p.color }?.second ?: colors[0].second)

    @Synchronized fun save(pr: Profile) {
        val o = JSONObject().put("name", pr.name).put("icon", pr.icon).put("color", pr.color)
        if (pr.id.isEmpty()) data.put("first", o)
        else {
            val a = custom()
            val i = (0 until a.length()).firstOrNull { a.optJSONObject(it)?.optString("id") == pr.id }
            o.put("id", pr.id)
            if (i == null) a.put(o) else a.put(i, o)
        }
        save()
    }

    fun newId(): String = "u" + System.currentTimeMillis().toString(36)

    @Synchronized fun remove(id: String) {
        if (id.isEmpty()) return
        if (id == active) switchTo("")
        val a = custom()
        data.put("list", JSONArray((0 until a.length()).mapNotNull { a.optJSONObject(it) }.filter { it.optString("id") != id }))
        File(wireDir, "wire-$id.json").delete()
        photoFile(id).delete()
        save()
    }

    /** Passe à un autre utilisateur : arrête la lecture et recharge ses données. */
    fun switchTo(id: String) {
        if (id == active) return
        Player.stop()
        Store.swap { active = id }
        Feeds.reset(); Suggest.reset(); SubsFeed.reset()
        save()
    }

    // ——— Photo ———

    fun isPhoto(icon: String) = icon.startsWith("photo:")
    fun photoFile(id: String) = File(File(wireDir, "profils").apply { mkdirs() }, (id.ifEmpty { "premier" }) + ".png")

    private val cache = HashMap<String, ImageBitmap?>()

    /** Image de la photo (mise en cache selon la valeur de l'icône, qui change à chaque nouvelle photo). */
    fun photo(p: Profile): ImageBitmap? = cache.getOrPut(p.icon) {
        runCatching { ImageIO.read(photoFile(p.id))?.toComposeImageBitmap() }.getOrNull()
    }

    /** Demande une image à l'utilisateur, la recadre en carré et l'enregistre. Renvoie la nouvelle valeur d'icône. */
    fun pickPhoto(id: String): String? {
        val d = java.awt.FileDialog(null as java.awt.Frame?, "Choisir une photo", java.awt.FileDialog.LOAD)
        d.setFilenameFilter { _, n -> n.lowercase().let { it.endsWith(".jpg") || it.endsWith(".jpeg") || it.endsWith(".png") || it.endsWith(".gif") || it.endsWith(".bmp") } }
        d.isVisible = true
        val f = d.files.firstOrNull() ?: return null
        val src = runCatching { ImageIO.read(f) }.getOrNull() ?: return null
        val side = minOf(src.width, src.height)
        val crop = src.getSubimage((src.width - side) / 2, (src.height - side) / 2, side, side)
        val out = BufferedImage(320, 320, BufferedImage.TYPE_INT_RGB)
        out.createGraphics().apply {
            setRenderingHint(java.awt.RenderingHints.KEY_INTERPOLATION, java.awt.RenderingHints.VALUE_INTERPOLATION_BICUBIC)
            drawImage(crop, 0, 0, 320, 320, null); dispose()
        }
        return if (runCatching { ImageIO.write(out, "png", photoFile(id)) }.getOrDefault(false)) "photo:" + System.currentTimeMillis() else null
    }
}

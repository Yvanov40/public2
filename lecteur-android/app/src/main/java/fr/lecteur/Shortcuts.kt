package fr.lecteur

import android.content.Context
import android.content.Intent
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat

/** Raccourcis de l'icône (appui long sur Wire dans le lanceur). */
object Shortcuts {
    fun publish(ctx: Context) {
        try {
            fun sc(id: String, short: String, long: String, icon: Int) = ShortcutInfoCompat.Builder(ctx, id)
                .setShortLabel(short)
                .setLongLabel(long)
                .setIcon(IconCompat.createWithResource(ctx, icon))
                .setIntent(
                    Intent(ctx, MainActivity::class.java).setAction("fr.lecteur.SHORTCUT").putExtra("shortcut", id)
                        .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                )
                .build()
            ShortcutManagerCompat.setDynamicShortcuts(
                ctx, listOf(
                    sc("resume", "Reprendre", "Reprendre la dernière lecture", R.drawable.sc_resume),
                    sc("search", "Rechercher", "Rechercher partout", R.drawable.sc_search),
                    sc("mix", "Mon mix", "Mix d'après tes goûts", R.drawable.sc_mix),
                    sc("liked", "Titres likés", "Écouter mes titres likés", R.drawable.sc_liked)
                )
            )
        } catch (_: Exception) {
        }
    }
}

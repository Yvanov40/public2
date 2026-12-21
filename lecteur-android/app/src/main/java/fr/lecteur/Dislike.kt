package fr.lecteur

import android.app.Activity
import android.widget.Toast

/**
 * « Je n'aime pas » (musique) : on écarte un titre, ou tout un artiste, des suggestions, radios et mix.
 * Le titre en cours passe aussitôt au suivant ; dans une radio, les titres écartés à venir sont retirés.
 * Tout s'annule depuis Réglages → Musique écartée.
 */
object Dislike {
    fun ask(a: Activity, t: Track, done: () -> Unit = {}) {
        val artist = Music.clean(t.artist)
        val labels = listOfNotNull(
            "Ce titre : ne plus me le proposer",
            artist?.let { "Tout de $it : ne plus le proposer" }
        ).toTypedArray()
        com.google.android.material.dialog.MaterialAlertDialogBuilder(a)
            .setTitle("Je n'aime pas")
            .setItems(labels) { _, i ->
                apply(t, artistToo = i == 1)
                Toast.makeText(
                    a, if (i == 1) "On ne te proposera plus $artist" else "On ne te proposera plus ce titre",
                    Toast.LENGTH_SHORT
                ).show()
                done()
            }
            .setNegativeButton("Annuler", null)
            .show()
    }

    fun apply(t: Track, artistToo: Boolean) {
        Store.dislikeTrack(t)
        if (artistToo) t.artist?.let { Store.dislikeArtist(it) }
        if (Store.isLiked(t.url)) Store.toggleLike(t)
        Music.purgeDisliked()
        if (Music.current?.url == t.url || (artistToo && Music.current?.let { Store.isDisliked(it) } == true)) Playback.skipNext()
        Playback.notifyChanged()
    }
}

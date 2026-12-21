package fr.lecteur

import android.app.Activity
import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.schabi.newpipe.extractor.NewPipe
import org.schabi.newpipe.extractor.localization.ContentCountry
import org.schabi.newpipe.extractor.localization.Localization
import java.io.File
import java.time.Duration

/** Appli de test : mêmes données que la vraie, sans Chromecast ni tâches de fond. */
class TestApp : Application() {
    override fun onCreate() {
        super.onCreate()
        Store.init(this)
        Settings.init(this)
        // Captures fixes : sans les entrées en cascade (elles démarrent au premier affichage)
        Settings.motion = false
        Playback.init(this)
        Music.init(this)
        LocalStream.init(this)
        NewPipe.init(DownloaderImpl.instance, Localization("fr", "FR"), ContentCountry("FR"))
    }
}

/**
 * Banc d'essai des écrans : lance Wire avec des données d'exemple et enregistre une image de chaque écran
 * (dossier build/apercu). Sert à vérifier le design sans téléphone.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], application = TestApp::class)
class Apercu {
    private val out = File(System.getProperty("apercu.dir") ?: "build/apercu").apply { mkdirs() }

    private fun img(seed: String, w: Int = 480, h: Int = 480) = "https://picsum.photos/seed/$seed/$w/$h"

    private val vids = listOf(
        "Jancovici sur France Culture : Transition énergétique, avons-nous encore le temps ?" to "Jean-Marc Jancovici",
        "« ON FABRIQUE DES ENNEMIS DE L'INTÉRIEUR » - Barbara Stiegler" to "ÉLUCID",
        "LES COULISSES D'UNE RÉVOLTE RÉPRIMÉE PAR LE POUVOIR" to "ÉLUCID",
        "Gosses de riche horribles, enterrement et magie" to "Podkassos",
        "Faire le deuil du climat passé" to "France Inter",
        "L'argent magique des milliardaires" to "ÉLUCID",
        "Tiny Desk Concert : alt-J" to "NPR Music",
        "Comment le capitalisme nous tue ?" to "ÉLUCID"
    ).mapIndexed { i, (t, u) ->
        Vid("https://www.youtube.com/watch?v=vid$i", t, u, "https://www.youtube.com/channel/c$i", img("v$i", 640, 360),
            3600L + i * 420, "$u · ${12 + i * 37} k vues · il y a ${i + 1} sem.")
    }

    private val tracks = listOf(
        "Breezeblocks" to "alt-J", "On en a marre de Noël" to "Aldebert", "Honey Bones" to "DOPE LEMON",
        "Karma Police" to "Radiohead", "Le nécessaire" to "Aldebert", "San" to "Orelsan",
        "Dans quelques mois" to "Orelsan", "Smoking Gun" to "The Robert Cray Band"
    ).mapIndexed { i, (t, a) -> Track("https://www.youtube.com/watch?v=trk$i", t, a, null, img("t$i"), 180L + i * 17) }

    private val albums = listOf(
        "Honey Bones" to "DOPE LEMON", "Enfantillages de Noël" to "Aldebert", "La fête est finie" to "Orelsan",
        "OK Computer" to "Radiohead", "An Awesome Wave" to "alt-J"
    ).mapIndexed { i, (t, a) -> Music.Album("https://www.youtube.com/playlist?list=al$i", t, a, img("al$i"), 12) }

    private val pods = listOf(
        "Plutôt Caustique" to "Urbain et Clément", "Le Café Rhétorique" to "Clément Viktorovitch",
        "FloodCast" to "Florent Bernard", "FIGURES" to "Clément Viktorovitch", "F Kermesse" to "France Inter"
    ).mapIndexed { i, (t, a) -> Podcast("https://example.org/feed$i.xml", t, a, img("p$i")) }

    private fun episodes(): List<Episode> {
        val now = System.currentTimeMillis()
        val titles = listOf(
            "S6E17 : Épisode spécial candidature de Teddy Riner", "S6E16 : Plutôt Call Center #3",
            "Le nouveau coup de force d'Emmanuel Macron", "S6E15 : Soralo-bardellien ? Nuñézo-pétainiste ?",
            "#8 Citius, Altius, Eugénie Bastius", "#7 Jouissance chrétienne aux étrennes", "#6 Sexy and caustique, summer edition",
            "#5 Puceau de la bouche ? Affirmatif !", "#4 Partir à la campagne et mourir", "Passion Cluzet « L'École Buissonnière »"
        )
        return titles.mapIndexed { i, t ->
            val p = pods[i % 2]
            Episode(t, "https://example.org/ep$i.mp3", now - (i + 1) * 5 * 86_400_000L, 2500L + i * 311,
                img("e$i"), p.title, p.artwork, p.feedUrl)
        }
    }

    private fun seed() {
        Settings.black = true
        vids.forEach { Store.addWatched(it) }
        Store.setPosition(vids[0].url, 1_650_000)
        Store.setPosition(vids[1].url, 4_368_000)
        Store.setPosition(vids[3].url, -1)
        tracks.forEach { Store.addRecentTrack(it) }
        tracks.take(3).forEach { Store.toggleLike(it) }
        albums.take(3).forEach { Store.toggleAlbum(it) }
        albums.forEach { Store.addRecentAlbum(it) }
        listOf("alt-J", "U2", "Liquido", "Radiohead").forEachIndexed { i, n ->
            Store.toggleArtist(Music.Artist("https://www.youtube.com/channel/ar$i", n, img("ar$i")))
        }
        pods.forEach { Store.subscribePodcast(it) }
        listOf("ÉLUCID", "Jean-Marc Jancovici", "Podkassos").forEachIndexed { i, n ->
            Store.subscribe(Chan("https://www.youtube.com/channel/c$i", n, img("c$i", 200, 200)))
        }
        val id = Store.createPlaylist("Route")
        tracks.take(4).forEach { Store.addToPlaylist(id, it) }
        listOf("jancovici", "alt-j tiny desk", "élucid").forEach { Store.addSearch(it) }
        val eps = episodes()
        Store.setPosition(Pod.mediaId(eps[2]), 1_589_000)
        Store.setPosition(Pod.mediaId(eps[5]), -1)
        Store.addRecentEpisode(eps[2])
        Suggest.preview(Suggest.Result(vids.reversed(), tracks.reversed(), pods.reversed()))
    }

    /** Laisse le temps aux images et aux tâches de fond, en faisant tourner la boucle principale. */
    private fun settle(rounds: Int = 30) {
        repeat(rounds) {
            Thread.sleep(150)
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(150))
        }
    }

    private fun shot(a: Activity, name: String) {
        val v = a.window.decorView
        val bmp = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888)
        // Rendu fidèle (coins arrondis, ombres) quand c'est possible, sinon dessin simple
        var ok = false
        try {
            var result = -1
            android.view.PixelCopy.request(a.window, bmp, { result = it }, android.os.Handler(Looper.getMainLooper()))
            repeat(20) { if (result == -1) { Thread.sleep(50); shadowOf(Looper.getMainLooper()).idle() } }
            ok = result == android.view.PixelCopy.SUCCESS
        } catch (e: Throwable) {
            println("PixelCopy indisponible : $e")
        }
        if (!ok) v.draw(Canvas(bmp))
        File(out, "$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        println("Aperçu : $name (${v.width}x${v.height})")
    }

    private fun texts(v: View, into: MutableList<String>) {
        if (v is TextView && v.isShown && v.text.isNotEmpty()) into += v.text.toString()
        if (v is ViewGroup) for (i in 0 until v.childCount) texts(v.getChildAt(i), into)
    }

    private fun run(prefix: String) {
        seed()
        // Pas de service de lecture en arrière-plan dans le banc d'essai
        val app = org.robolectric.RuntimeEnvironment.getApplication()
        shadowOf(app).declareComponentUnbindable(android.content.ComponentName(app, PlaybackService::class.java))
        val c = Robolectric.buildActivity(MainActivity::class.java).setup()
        val a = c.get()
        settle(20)
        a.apercu("data", eps = episodes(), vids = vids)
        a.apercu("home"); settle(40); shot(a, "$prefix-01-tout")
        a.apercu("music"); settle(25); shot(a, "$prefix-02-musique")
        a.apercu("videos"); settle(25); shot(a, "$prefix-03-videos")
        a.apercu("podcasts"); settle(25); shot(a, "$prefix-04-podcasts")
        a.apercu("podcast", eps = episodes().filter { it.podcastTitle == pods[0].title }); settle(15); shot(a, "$prefix-05-podcast")
        a.apercu("album", tracks = tracks.map { it.copy(artist = "DOPE LEMON") }); settle(15); shot(a, "$prefix-06-album")
        a.apercu("home"); a.apercu("settings"); settle(8); shot(a, "$prefix-07-reglages")

        // Bandeau de lecture + écran « Lecture en cours »
        val p = PlayerHolder.get(a)
        val e = episodes()[2]
        p.setMediaItem(
            MediaItem.Builder().setUri(e.audioUrl).setMediaId(Pod.mediaId(e)).setMediaMetadata(
                MediaMetadata.Builder().setTitle(e.title).setArtist(e.podcastTitle).setArtworkUri(android.net.Uri.parse(e.image)).build()
            ).build()
        )
        PlayerHolder.videoMode = false
        a.apercu("home"); settle(20); shot(a, "$prefix-08-bandeau")
        val n = Robolectric.buildActivity(NowPlayingActivity::class.java).setup().get()
        settle(20); shot(n, "$prefix-09-lecture")
        // Rien ne joue : bandeau « Reprendre » (dernière musique écoutée)
        p.clearMediaItems()
        Store.saveMusicSession(tracks.map { it.copy(artist = "DOPE LEMON") }, 1)
        Store.setMusicPos(95_000)
        Settings.resumeHidden = ""
        Store.addWatched(vids[0].copy(duration = 1800))
        Store.setPosition(vids[0].url, 600_000)
        val ep = episodes()[1]
        Store.addRecentEpisode(ep)
        Store.setPosition(Pod.mediaId(ep), 900_000)
        a.apercu("home"); settle(25); shot(a, "$prefix-10-reprendre")
        Store.addSearch("Jancovici"); Store.addSearch("Orelsan")
        a.apercu("search"); settle(25); shot(a, "$prefix-11-recherche")
        a.apercu("livesearch", tracks = tracks.map { it.copy(artist = "Orelsan") }); settle(15); shot(a, "$prefix-12-bulle")
        a.apercu("nosearch"); settle(10)
        // Barre des blocs : seule la deuxième section reste affichée
        a.apercu("music"); a.apercu("fold"); settle(20); shot(a, "$prefix-13-blocs")
        a.apercu("unfold"); a.apercu("home"); settle(10)
        // Accès rapide (dernières pages ouvertes) + disposition « Rangées »
        Store.savedAlbums().take(3).forEach { al -> Store.addOpened("album", al.url, al.title, al.artist, al.thumb) }
        Store.addOpened("liked", "liked", "Titres likés", null, tracks.firstOrNull()?.thumb)
        Store.podcasts().take(3).forEach { pc -> Store.addOpened("podcast", pc.feedUrl, pc.title, pc.author, pc.artwork) }
        Settings.sectionLayout = "rows"
        a.apercu("music"); settle(25); shot(a, "$prefix-14-rangees")
        a.apercu("podcasts"); settle(25); shot(a, "$prefix-15-rangees-podcasts")
        Settings.sectionLayout = "grid"
        // Autres navigations : onglets avec leur nom, puis tout sur une page
        Settings.navMode = "tabs"
        a.apercu("music"); settle(20); shot(a, "$prefix-16-onglets")
        Settings.navMode = "single"
        a.apercu("home"); settle(25); shot(a, "$prefix-17-une-page")
        Settings.navMode = "bubbles"
        a.apercu("home"); settle(10)
        val all = mutableListOf<String>()
        texts(a.window.decorView, all)
        println("Textes visibles (accueil) : " + all.take(40).joinToString(" | "))
    }

    /** Taille d'un vrai téléphone : ce qu'on voit sans faire défiler. */
    @Test
    @Config(qualifiers = "w392dp-h850dp-night-xhdpi")
    fun telephone() = run("tel")

    /** Écran très haut : toute la page d'un coup. */
    @Test
    @Config(qualifiers = "w392dp-h2600dp-night-xhdpi")
    fun pageEntiere() = run("page")

    /** Changer de style depuis les réglages recrée l'écran : les logos doivent revenir. */
    @Test
    @Config(qualifiers = "w392dp-h850dp-night-xhdpi")
    fun changementDeStyle() {
        seed()
        val app = org.robolectric.RuntimeEnvironment.getApplication()
        shadowOf(app).declareComponentUnbindable(android.content.ComponentName(app, PlaybackService::class.java))
        val c = Robolectric.buildActivity(MainActivity::class.java).setup()
        settle(20)
        c.get().apercu("data", eps = episodes(), vids = vids)
        c.get().apercu("home"); c.get().apercu("settings"); settle(10)
        Settings.style = "sharp"
        c.recreate()
        settle(30); shot(c.get(), "recree-1-reglages")
        c.get().apercu("home"); settle(30); shot(c.get(), "recree-2-accueil")
        val box = c.get().findViewById<android.widget.LinearLayout>(R.id.bubbles)
        println("BULLES: n=${box.childCount} w=${box.width} h=${box.height} vis=${box.visibility} shown=${box.isShown} parentW=${(box.parent as android.view.View).width}")
        for (i in 0 until box.childCount) box.getChildAt(i).let { v -> println("BULLE $i: ${v.javaClass.simpleName} w=${v.width} h=${v.height} vis=${v.visibility} alpha=${v.alpha} x=${v.x}") }
    }

    /** Les autres styles (Réglages → Style). */
    @Test
    @Config(qualifiers = "w392dp-h850dp-night-xhdpi")
    fun styleDoux() { Settings.style = "soft"; Settings.npStyle = "vinyl"; run("doux") }

    @Test
    @Config(qualifiers = "w392dp-h850dp-night-xhdpi")
    fun styleNet() { Settings.style = "sharp"; Settings.npStyle = "minimal"; Settings.bubbleLabels = true; run("net") }

    @Test
    @Config(qualifiers = "w392dp-h850dp-night-xhdpi")
    fun styleMagazine() { Settings.style = "magazine"; run("magazine") }

    /** Thème clair. */
    @Test
    @Config(qualifiers = "w392dp-h850dp-notnight-xhdpi")
    fun clair() {
        Settings.black = false
        run("clair")
    }
}

package fr.wire

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Podcasts
import androidx.compose.material.icons.filled.Radio
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowPlacement
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState

/** Écrans de l'appli. */
sealed class Screen {
    object Home : Screen()
    object Search : Screen()
    object Music : Screen()
    object Podcasts : Screen()
    object Radio : Screen()
    object Now : Screen()
    object Downloads : Screen()
    object Settings : Screen()
    data class PodcastPage(val podcast: Podcast) : Screen()
    data class ChannelPage(val chan: Chan) : Screen()
    data class AlbumPage(val album: Album) : Screen()
    data class ArtistPage(val artist: Artist) : Screen()
    data class PlaylistPage(val id: String) : Screen()
}

/** Navigation simple avec retour. */
object Nav {
    var screen by mutableStateOf<Screen>(Screen.Home)
        private set
    private val stack = mutableStateListOf<Screen>()
    var fullscreen by mutableStateOf(false)
    var typing by mutableStateOf(false)

    fun go(s: Screen, root: Boolean = false) {
        if (s == screen) return
        if (root) stack.clear() else stack.add(screen)
        screen = s
    }

    fun back(): Boolean {
        if (stack.isEmpty()) return false
        screen = stack.removeAt(stack.lastIndex)
        return true
    }
}

fun main(args: Array<String>) {
    Yt.init()
    val vlc = Player.init()
    if ("--selftest" in args) selfTest(vlc) else { Updater.checkQuietly(); Sync.start() }
    application {
        val state = rememberWindowState(width = 1280.dp, height = 840.dp)
        androidx.compose.runtime.LaunchedEffect(Nav.fullscreen) {
            state.placement = if (Nav.fullscreen) WindowPlacement.Fullscreen else WindowPlacement.Floating
        }
        @Suppress("DEPRECATION")
        Window(
            onCloseRequest = { Player.release(); exitApplication() },
            title = "Wire",
            state = state,
            icon = painterResource("wire.png"),
            onKeyEvent = { e -> if (e.type == KeyEventType.KeyDown && !Nav.typing) handleKey(e.key, e.isMetaPressed) else false }
        ) {
            val scheme = androidx.compose.runtime.remember(Profiles.version) { wireScheme(Profiles.seed()) }
            MaterialTheme(colorScheme = scheme) {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    if (!vlc) NoVlc() else AppLayout()
                }
            }
        }
    }
}

private fun handleKey(key: Key, meta: Boolean): Boolean = when (key) {
    Key.Spacebar -> { Player.togglePause(); true }
    Key.DirectionLeft -> { Player.skip(-10_000); true }
    Key.DirectionRight -> { Player.skip(10_000); true }
    Key.F -> { if (Player.hasVideo) Nav.fullscreen = !Nav.fullscreen; true }
    Key.Escape -> { if (Nav.fullscreen) { Nav.fullscreen = false; true } else Nav.back() }
    Key.N -> { Player.next(); true }
    Key.P -> { Player.previous(); true }
    else -> false
}

@Composable
private fun AppLayout() {
    if (Nav.fullscreen && Player.hasVideo) {
        VideoFullscreen()
        return
    }
    Row(Modifier.fillMaxSize()) {
        NavigationRail(containerColor = MaterialTheme.colorScheme.surfaceContainer) {
            listOf(
                Triple(Screen.Home, Icons.Default.Home, "Accueil"),
                Triple(Screen.Search, Icons.Default.Search, "Vidéos"),
                Triple(Screen.Music, Icons.Default.MusicNote, "Musique"),
                Triple(Screen.Podcasts, Icons.Default.Podcasts, "Podcasts"),
                Triple(Screen.Radio, Icons.Default.Radio, "Radio"),
                Triple(Screen.Downloads, Icons.Default.Download, "Téléchargés"),
                Triple(Screen.Settings, Icons.Default.Settings, "Réglages")
            ).forEach { (s, icon, label) ->
                NavigationRailItem(
                    selected = Nav.screen == s,
                    onClick = { Nav.go(s, root = true) },
                    icon = { Icon(icon, label) },
                    label = { Text(label) }
                )
            }
        }
        Column(Modifier.weight(1f).fillMaxSize()) {
            TopBar()
            // Léger fondu à chaque changement d'écran ; tout est refait quand on change d'utilisateur
            val screen = Nav.screen
            val fade = androidx.compose.runtime.remember(screen) { androidx.compose.animation.core.Animatable(0.35f) }
            androidx.compose.runtime.LaunchedEffect(screen) { fade.animateTo(1f, androidx.compose.animation.core.tween(200)) }
            androidx.compose.runtime.key(Profiles.version) {
              Box(Modifier.weight(1f).fillMaxWidth().graphicsLayer { alpha = fade.value }) {
                when (val s = screen) {
                    Screen.Home -> HomeScreen()
                    Screen.Search -> SearchScreen()
                    Screen.Music -> MusicScreen()
                    Screen.Podcasts -> PodcastsScreen()
                    Screen.Radio -> RadioScreen()
                    Screen.Now -> NowScreen()
                    Screen.Downloads -> DownloadsScreen()
                    Screen.Settings -> SettingsScreen()
                    is Screen.PodcastPage -> PodcastPageScreen(s.podcast)
                    is Screen.ChannelPage -> ChannelScreen(s.chan)
                    is Screen.AlbumPage -> AlbumScreen(s.album)
                    is Screen.ArtistPage -> ArtistScreen(s.artist)
                    is Screen.PlaylistPage -> PlaylistScreen(s.id)
                }
              }
            }
            PlayerBar()
        }
    }
    PlaylistPickerDialog()
    UpdateDialog()
    ProfileDialogs()
}

@Composable
private fun NoVlc() {
    Column(Modifier.fillMaxSize().padding(48.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = androidx.compose.foundation.layout.Arrangement.Center) {
        Text("VLC est nécessaire", style = MaterialTheme.typography.headlineMedium)
        Text(
            "Wire utilise VLC (gratuit) pour lire les vidéos, la musique, les podcasts et la radio.\n" +
                "Installe VLC, puis relance Wire.",
            modifier = Modifier.padding(vertical = 16.dp).width(520.dp),
            style = MaterialTheme.typography.bodyLarge
        )
        Button(onClick = {
            runCatching { java.awt.Desktop.getDesktop().browse(java.net.URI("https://www.videolan.org/vlc/")) }
        }) { Text("Télécharger VLC") }
    }
}

/**
 * Autotest (compilation sur GitHub) : l'appli passe par tous ses écrans ;
 * la moindre exception fait échouer le test.
 */
private fun selfTest(vlc: Boolean) {
    println("Autotest : VLC ${if (vlc) "trouvé" else "absent"}")
    Thread.setDefaultUncaughtExceptionHandler { _, e ->
        System.err.println("Autotest : ÉCHEC")
        e.printStackTrace()
        Runtime.getRuntime().halt(1)
    }
    Thread(Runnable {
        fun on(s: Screen) {
            javax.swing.SwingUtilities.invokeAndWait { Nav.go(s, root = true) }
            Thread.sleep(2500)
            println("Autotest : écran $s OK")
        }
        fun ui(label: String, f: () -> Unit) {
            javax.swing.SwingUtilities.invokeAndWait(f)
            Thread.sleep(1500)
            println("Autotest : $label OK")
        }
        Thread.sleep(4000)
        on(Screen.Home)
        ui("Qui écoute ?") { ProfileUi.picker = true }
        ui("fermeture") { ProfileUi.picker = false; HomeLayout.organizing = true }
        ui("sections") { HomeLayout.move("radio", -1); HomeLayout.setHidden("watched", true) }
        ui("sections par défaut") { HomeLayout.reset(); HomeLayout.organizing = false }
        val test = Profile(Profiles.newId(), "Test", "🦊", "teal")
        ui("nouvel utilisateur") { Profiles.save(test); ProfileUi.editing = test }
        ui("changement d'utilisateur") { ProfileUi.editing = null; Profiles.switchTo(test.id) }
        on(Screen.Settings)
        ui("retour au premier utilisateur") { Profiles.switchTo(""); Profiles.remove(test.id) }
        Query.video = "musique"; on(Screen.Search)
        Query.music = "jazz"; on(Screen.Music)
        Query.podcast = "france inter"; on(Screen.Podcasts)
        on(Screen.Radio)
        on(Screen.Downloads)
        on(Screen.Settings)
        on(Screen.PlaylistPage("likes"))
        on(Screen.ArtistPage(Artist("https://www.youtube.com/channel/UC-9-kyTW8ZkZNDHQJ6FgpwQ", "Test", null)))
        on(Screen.AlbumPage(Album("https://www.youtube.com/playlist?list=PLFgquLnL59alCl_2TQvOiD5Vgm1hCaGSI", "Test", null, null)))
        on(Screen.PodcastPage(Podcast("https://radiofrance-podcast.net/podcast09/rss_10351.xml", "Test", null, null)))
        on(Screen.ChannelPage(Chan("https://www.youtube.com/@YouTube", "YouTube", null)))
        javax.swing.SwingUtilities.invokeAndWait {
            Player.playOne(PlayItem.of(Radio.main[0]))
        }
        on(Screen.Now)
        Thread.sleep(3000)
        println("Autotest : réussi")
        Store.flush()
        Runtime.getRuntime().halt(0)
    }, "autotest").apply { isDaemon = true }.start()
}

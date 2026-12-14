package fr.wire

import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.Checkbox
import androidx.compose.foundation.ContextMenuItem
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed as gridItemsIndexed
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.FullscreenExit
import androidx.compose.material.icons.filled.Headphones
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Podcasts
import androidx.compose.material.icons.filled.Radio
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.awt.SwingPanel
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

// ——— Données partagées (chargées une fois) ———

object Feeds {
    var episodes by mutableStateOf<List<Episode>?>(null)
    private var at = 0L

    fun reset() { episodes = null; at = 0L }

    suspend fun load(force: Boolean = false) {
        if (!force && episodes != null && System.currentTimeMillis() - at < 15 * 60_000) return
        val pods = Store.podcasts()
        val sem = Semaphore(4)
        val all = kotlinx.coroutines.coroutineScope {
            pods.map { p -> async { sem.withPermit { runCatching { Pod.feed(p.feedUrl).second.take(30) }.getOrDefault(emptyList()) } } }.awaitAll()
        }
        episodes = all.flatten().sortedByDescending { it.date }.take(150)
        at = System.currentTimeMillis()
    }
}

private fun resumeText(id: String): String? {
    val p = Store.position(id)
    return when {
        p < 0 -> "Écouté"
        p > 0 -> "Reprendre à " + time(p)
        else -> null
    }
}

private fun progressOf(id: String, durationSec: Long): Float {
    val p = Store.position(id)
    return when {
        p < 0 -> 1f
        p > 0 && durationSec > 0 -> p / (durationSec * 1000f)
        else -> 0f
    }
}

private fun playVideo(v: Vid, audio: Boolean = false) {
    if (audio == Player.videoMode) Player.changeVideoMode(!audio)
    Player.playOne(PlayItem.of(v))
    if (!audio) Nav.go(Screen.Now)
}

private fun videoMenu(v: Vid) = itemMenu(PlayItem.of(v), listOfNotNull(
    ContextMenuItem("Écouter (son seul)") { playVideo(v, audio = true) },
    v.uploaderUrl?.let { u -> ContextMenuItem("Ouvrir la chaîne") { Nav.go(Screen.ChannelPage(Chan(u, v.uploader ?: "Chaîne", null))) } },
    ContextMenuItem("Marquer comme vu") { Store.setPosition(v.url, -1) },
    ContextMenuItem("Reprendre depuis le début") { Store.setPosition(v.url, 0) }
))

/**
 * Lance un épisode puis enchaîne sur les suivants du même podcast (plus récents que lui),
 * jamais sur un plus ancien ni sur un épisode déjà écouté.
 */
private fun playEpisodes(all: List<Episode>, at: Int) {
    val first = all.getOrNull(at) ?: return
    Store.addRecentEpisode(first)
    val newestFirst = all.size > 1 && all.zipWithNext().count { (a, b) -> a.date >= b.date } * 2 > all.size - 1
    val rest = if (newestFirst) all.filter { it.feedUrl == first.feedUrl && it.date > first.date }.sortedBy { it.date }
        else all.drop(at + 1)
    val list = listOf(first) + rest.filter { it.audioUrl != first.audioUrl && Store.position(it.id) >= 0 }
        .distinctBy { it.audioUrl }.take(30)
    list.forEach { Player.episodes[it.id] = it }
    Player.play(list.map(PlayItem::of), 0)
}

// ——— Accueil ———

/** Sections de l'accueil : ordre et masquage choisis par l'utilisateur (clic droit sur un titre). */
object HomeLayout {
    val all = listOf(
        "resume" to "Reprendre", "subs" to "Nouveautés de tes chaînes", "suggest" to "Proposé pour toi",
        "episodes" to "Nouveaux épisodes", "tracks" to "Titres écoutés", "watched" to "Vues récemment", "radio" to "Radio en direct"
    )
    var version by mutableStateOf(0); private set
    var organizing by mutableStateOf(false)

    fun order(): List<String> {
        val saved = Store.text("homeOrder", "").split(',').filter { k -> all.any { it.first == k } }
        return saved + all.map { it.first }.filter { it !in saved }
    }
    fun hidden(): Set<String> = Store.text("homeHidden", "").split(',').filter { it.isNotEmpty() }.toSet()
    fun label(k: String) = all.firstOrNull { it.first == k }?.second ?: k

    fun setOrder(l: List<String>) { Store.setSetting("homeOrder", l.joinToString(",")); version++ }
    fun setHidden(k: String, hide: Boolean) {
        Store.setSetting("homeHidden", (if (hide) hidden() + k else hidden() - k).joinToString(",")); version++
    }
    fun move(k: String, d: Int) {
        val l = order().toMutableList(); val i = l.indexOf(k); val j = i + d
        if (i < 0 || j !in l.indices) return
        l[i] = l[j]; l[j] = k; setOrder(l)
    }
    /** Place [k] juste avant (ou après) la section visible [near], en sautant les sections masquées. */
    private fun place(k: String, near: String, after: Boolean) {
        val l = order().toMutableList(); l.remove(k)
        l.add(l.indexOf(near) + if (after) 1 else 0, k); setOrder(l)
    }
    fun reset() { Store.setSetting("homeOrder", ""); Store.setSetting("homeHidden", ""); version++ }

    fun menu(k: String): List<ContextMenuItem> {
        val l = order().filter { it !in hidden() }
        val i = l.indexOf(k)
        return listOfNotNull(
            if (i > 0) ContextMenuItem("Monter") { place(k, l[i - 1], after = false) } else null,
            if (i in 0 until l.lastIndex) ContextMenuItem("Descendre") { place(k, l[i + 1], after = true) } else null,
            ContextMenuItem("Masquer cette section") { setHidden(k, true) },
            ContextMenuItem("Ranger les sections…") { organizing = true }
        )
    }
}

/** Dernières vidéos des chaînes suivies, toutes chaînes confondues. */
object SubsFeed {
    var videos by mutableStateOf<List<Vid>?>(null); private set
    private var at = 0L
    /** Ce qui est plus récent que la visite précédente porte une pastille. */
    var seenBefore = 0L; private set

    fun reset() { videos = null; at = 0L }

    suspend fun load() {
        if (videos != null && System.currentTimeMillis() - at < 15 * 60_000) return
        val subs = Store.subs()
        if (seenBefore == 0L) {
            seenBefore = Store.long("subsSeenAt", System.currentTimeMillis() - 3 * 86_400_000L)
            Store.setSetting("subsSeenAt", System.currentTimeMillis())
        }
        if (subs.isEmpty()) { videos = emptyList(); return }
        val sem = Semaphore(4)
        videos = kotlinx.coroutines.coroutineScope {
            subs.map { c -> async { sem.withPermit { Yt.latest(c.url).take(6) } } }.awaitAll()
        }.flatten().distinctBy { it.url }.sortedByDescending { it.date }.take(30)
        seen = Store.watched().map { it.url }.toSet()
        at = System.currentTimeMillis()
    }

    private var seen = emptySet<String>()
    fun isNew(v: Vid) = v.date > seenBefore && v.url !in seen && Store.position(v.url) == 0L
}

@Composable
fun HomeScreen() {
    LaunchedEffect(Unit) { Feeds.load() }
    LaunchedEffect(Unit) { Suggest.load() }
    LaunchedEffect(Unit) { SubsFeed.load() }
    @Suppress("UNUSED_VARIABLE") val lv = HomeLayout.version
    val watched = remember { Store.watched() }
    val eps = (Store.recentEpisodes() + Feeds.episodes.orEmpty()).distinctBy { it.audioUrl }
    val epById = eps.associateBy { it.id }
    val vidById = watched.associateBy { it.url }
    val resume = Store.started().mapNotNull { id -> vidById[id]?.let { Triple(id, it, null as Episode?) } ?: epById[id]?.let { Triple(id, null, it) } }.take(20)
    val tracks = Store.recentTracks()
    val hidden = HomeLayout.hidden()
    val order = HomeLayout.order().filter { it !in hidden }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
        // Ce qui était en cours sur le téléphone (après une synchronisation)
        Sync.offer?.let { o ->
            item {
                Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("Depuis ${o.device} · Reprendre : ${o.title} · à ${time(o.position)}", Modifier.weight(1f))
                    TextButton(onClick = { Sync.offer = null }) { Text("Ignorer") }
                    Button(onClick = { Sync.resume(o) }) { Text("Reprendre") }
                }
            }
        }
        for (key in order) when (key) {
            "resume" -> if (resume.isNotEmpty()) {
                item(key = key) { SectionTitle("Reprendre", menu = HomeLayout.menu(key)) }
                item {
                    LazyRow(contentPadding = PaddingValues(horizontal = 14.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        items(resume) { (id, v, e) ->
                            Box(Modifier.width(280.dp)) {
                                if (v != null) VideoCard(v.copy(meta = listOfNotNull(v.uploader, resumeText(id)).joinToString(" · ")), progressOf(id, v.duration), videoMenu(v)) { playVideo(v) }
                                else if (e != null) {
                                    val card = Vid(id, e.title, e.podcastTitle, null, e.image ?: e.podcastArt, e.duration,
                                        listOfNotNull("🎧 " + e.podcastTitle, resumeText(id)).joinToString(" · "))
                                    VideoCard(card, progressOf(id, e.duration)) {
                                        val l = eps.filter { it.feedUrl == e.feedUrl }.sortedBy { it.date }
                                        playEpisodes(l, l.indexOf(e).coerceAtLeast(0))
                                    }
                                }
                            }
                        }
                    }
                }
            }
            "subs" -> SubsFeed.videos?.takeIf { it.isNotEmpty() }?.let { f ->
                val n = f.count(SubsFeed::isNew)
                item(key = key) {
                    SectionTitle(if (n > 0) "Nouveautés de tes chaînes · $n" else "Nouveautés de tes chaînes", "Mes chaînes", HomeLayout.menu(key)) {
                        Query.video = ""; Nav.go(Screen.Search, root = true)
                    }
                }
                item {
                    LazyRow(contentPadding = PaddingValues(horizontal = 14.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        items(f) { v ->
                            Box(Modifier.width(260.dp)) {
                                VideoCard(if (SubsFeed.isNew(v)) v.copy(meta = "● Nouveau · " + v.meta.orEmpty()) else v,
                                    progressOf(v.url, v.duration), videoMenu(v)) { playVideo(v) }
                            }
                        }
                    }
                }
            }
            "suggest" -> {
                val sv = Suggest.videos
                val st = Suggest.tracks
                if (sv.isNotEmpty() || st.isNotEmpty()) {
                    item(key = key) { SectionTitle("Proposé pour toi", menu = HomeLayout.menu(key)) }
                    item {
                        LazyRow(contentPadding = PaddingValues(horizontal = 14.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            val n = maxOf(sv.size, st.size).coerceAtMost(10)
                            items(n) { i ->
                                Row {
                                    sv.getOrNull(i)?.let { v -> Box(Modifier.width(260.dp)) { VideoCard(v, 0f, videoMenu(v)) { playVideo(v) } } }
                                    st.getOrNull(i)?.let { t ->
                                        Box(Modifier.width(260.dp)) {
                                            VideoCard(Vid(t.url, t.title, t.artist, null, t.thumb, t.duration, "♪ " + (t.artist ?: "Titre")), 0f, itemMenu(PlayItem.of(t))) {
                                                Player.play(st.map(PlayItem::of), i)
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
            "episodes" -> {
                val fresh = Feeds.episodes.orEmpty().filter { Store.position(it.id) >= 0 }.take(8)
                if (fresh.isNotEmpty()) {
                    item(key = key) { SectionTitle("Nouveaux épisodes", "Tous les podcasts", HomeLayout.menu(key)) { Nav.go(Screen.Podcasts, root = true) } }
                    itemsIndexed(fresh) { i, _ -> EpisodeRow(fresh, i, showPodcast = true) }
                }
            }
            "tracks" -> if (tracks.isNotEmpty()) {
                item(key = key) { SectionTitle("Titres écoutés", "Musique", HomeLayout.menu(key)) { Nav.go(Screen.Music, root = true) } }
                item {
                    LazyRow(contentPadding = PaddingValues(horizontal = 14.dp)) {
                        itemsIndexed(tracks.take(20)) { i, t ->
                            SquareTile(t.title, t.artist, t.thumb, Icons.Default.MusicNote) { Player.play(tracks.map(PlayItem::of), i) }
                        }
                    }
                }
            }
            "watched" -> if (watched.isNotEmpty()) {
                item(key = key) { SectionTitle("Vues récemment", menu = HomeLayout.menu(key)) }
                item {
                    LazyRow(contentPadding = PaddingValues(horizontal = 14.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        items(watched.take(20)) { v -> Box(Modifier.width(260.dp)) { VideoCard(v, progressOf(v.url, v.duration), videoMenu(v)) { playVideo(v) } } }
                    }
                }
            }
            "radio" -> {
                item(key = key) { SectionTitle("Radio en direct", "Toutes les radios", HomeLayout.menu(key)) { Nav.go(Screen.Radio, root = true) } }
                item {
                    LazyRow(contentPadding = PaddingValues(horizontal = 14.dp)) {
                        items(Radio.main) { s -> StationTile(s, Radio.main) }
                    }
                }
            }
        }
        if (resume.isEmpty() && watched.isEmpty() && tracks.isEmpty()) item {
            Text("Cherche une vidéo, un titre ou un podcast avec la barre en haut.\nL'accueil se remplira avec ce que tu écoutes.",
                Modifier.padding(24.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        item {
            Row(Modifier.fillMaxWidth().padding(top = 16.dp), horizontalArrangement = Arrangement.Center) {
                TextButton(onClick = { HomeLayout.organizing = true }) {
                    Text(if (hidden.isEmpty()) "Ranger les sections" else "Ranger les sections · ${hidden.size} masquée" + if (hidden.size > 1) "s" else "")
                }
            }
        }
    }
    if (HomeLayout.organizing) OrganizeDialog()
}

/** Ordre et visibilité des sections, appliqués tout de suite. */
@Composable
private fun OrganizeDialog() {
    @Suppress("UNUSED_VARIABLE") val lv = HomeLayout.version
    val order = HomeLayout.order()
    val hidden = HomeLayout.hidden()
    AlertDialog(
        onDismissRequest = { HomeLayout.organizing = false },
        title = { Text("Sections de l'accueil") },
        text = {
            Column(Modifier.width(420.dp)) {
                Text("Coche ce que tu veux voir et choisis l'ordre. C'est appliqué tout de suite.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(8.dp))
                order.forEachIndexed { i, k ->
                    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable { HomeLayout.setHidden(k, k !in hidden) }.padding(vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(k !in hidden, { HomeLayout.setHidden(k, !it) })
                        Text(HomeLayout.label(k), Modifier.weight(1f),
                            color = if (k in hidden) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface)
                        IconButton({ HomeLayout.move(k, -1) }, enabled = i > 0) { Icon(Icons.Default.KeyboardArrowUp, "Monter") }
                        IconButton({ HomeLayout.move(k, 1) }, enabled = i < order.lastIndex) { Icon(Icons.Default.KeyboardArrowDown, "Descendre") }
                    }
                }
            }
        },
        dismissButton = { TextButton({ HomeLayout.reset() }) { Text("Par défaut") } },
        confirmButton = { TextButton({ HomeLayout.organizing = false }) { Text("OK") } }
    )
}

// ——— Vidéos ———

@Composable
fun SearchScreen() {
    var res by remember { mutableStateOf<Yt.Results?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    val q = Query.video
    LaunchedEffect(q) {
        if (q.isEmpty()) return@LaunchedEffect
        res = null; error = null
        try { res = Yt.search(q) } catch (e: Exception) { error = e.message ?: "erreur" }
    }
    if (q.isEmpty()) {
        val searches = Store.searches()
        val subs = remember { Store.subs() }
        var feed by remember { mutableStateOf<List<Vid>?>(null) }
        LaunchedEffect(subs) {
            if (subs.isEmpty()) { feed = emptyList(); return@LaunchedEffect }
            val sem = Semaphore(4)
            feed = kotlinx.coroutines.coroutineScope {
                subs.map { c -> async { sem.withPermit { Yt.latest(c.url).take(10) } } }.awaitAll()
            }.flatten().distinctBy { it.url }.take(60)
        }
        LazyColumn(Modifier.fillMaxSize()) {
            if (subs.isNotEmpty()) {
                item { SectionTitle("Mes chaînes") }
                item { LazyRow(contentPadding = PaddingValues(horizontal = 14.dp)) {
                    items(subs) { c -> SquareTile(c.name, null, c.avatar, Icons.Default.Person, round = true) { Nav.go(Screen.ChannelPage(c)) } }
                } }
                item { SectionTitle("Nouvelles vidéos") }
                val f = feed
                if (f == null) item { Loading() } else item {
                    LazyRow(contentPadding = PaddingValues(horizontal = 14.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        items(f) { v -> Box(Modifier.width(260.dp)) { VideoCard(v, progressOf(v.url, v.duration), videoMenu(v)) { playVideo(v) } } }
                    }
                }
            }
            val sv = Suggest.videos
            if (sv.isNotEmpty()) {
                item { SectionTitle("D'après tes vidéos") }
                item { LazyRow(contentPadding = PaddingValues(horizontal = 14.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    items(sv) { v -> Box(Modifier.width(260.dp)) { VideoCard(v, 0f, videoMenu(v)) { playVideo(v) } } }
                } }
            }
            item { SectionTitle("Recherches récentes") }
            items(searches) { s ->
                Text(s, Modifier.fillMaxWidth().clickable { Query.text = s; Query.video = s }.padding(horizontal = 20.dp, vertical = 12.dp))
            }
            if (searches.isEmpty()) item { Text("Tape ta recherche en haut.", Modifier.padding(20.dp), color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
        return
    }
    val r = res
    when {
        error != null -> Text("Recherche impossible : $error", Modifier.padding(24.dp))
        r == null -> Loading()
        else -> LazyVerticalGrid(GridCells.Adaptive(260.dp), Modifier.fillMaxSize(), contentPadding = PaddingValues(14.dp)) {
            if (r.channels.isNotEmpty()) item(span = { GridItemSpan(maxLineSpan) }) {
                LazyRow {
                    items(r.channels) { c -> SquareTile(c.name, c.subs, c.avatar, Icons.Default.Person, round = true) { Nav.go(Screen.ChannelPage(c)) } }
                }
            }
            gridItemsIndexed(r.videos) { _, v -> VideoCard(v, progressOf(v.url, v.duration), videoMenu(v)) { playVideo(v) } }
        }
    }
}

@Composable
fun ChannelScreen(c: Chan) {
    var data by remember(c.url) { mutableStateOf<Yt.ChannelData?>(null) }
    var error by remember(c.url) { mutableStateOf<String?>(null) }
    LaunchedEffect(c.url) { try { data = Yt.channel(c.url) } catch (e: Exception) { error = e.message } }
    val d = data
    when {
        error != null -> Text("Chaîne introuvable : $error", Modifier.padding(24.dp))
        d == null -> Loading()
        else -> LazyVerticalGrid(GridCells.Adaptive(260.dp), Modifier.fillMaxSize(), contentPadding = PaddingValues(14.dp)) {
            item(span = { GridItemSpan(maxLineSpan) }) {
                Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    NetImage(d.chan.avatar, Modifier.size(88.dp).clip(CircleShape), Icons.Default.Person)
                    Column(Modifier.padding(start = 18.dp)) {
                        Text(d.chan.name, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                        d.chan.subs?.let { Text(it, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                        var following by remember(d.chan.url) { mutableStateOf(Store.isFollowing(d.chan.url)) }
                        Spacer(Modifier.height(8.dp))
                        if (following) OutlinedButton(onClick = { Store.unfollow(d.chan.url); following = false }) { Text("Abonné") }
                        else Button(onClick = { Store.follow(Chan(d.chan.url, d.chan.name, d.chan.avatar)); following = true }) { Text("S'abonner") }
                    }
                }
            }
            gridItemsIndexed(d.videos) { _, v -> VideoCard(v, progressOf(v.url, v.duration), videoMenu(v)) { playVideo(v) } }
        }
    }
}

// ——— Podcasts ———

@Composable
fun EpisodeRow(list: List<Episode>, i: Int, showPodcast: Boolean) {
    val e = list[i]
    val pos = Store.position(e.id)
    val sub = listOfNotNull(if (showPodcast) e.podcastTitle else null, Fmt.ago(e.date), Fmt.duration(e.duration).ifEmpty { null }, resumeText(e.id))
        .joinToString(" · ")
    ItemRow(
        (if (pos == 0L) "● " else "") + e.title, sub, e.image ?: e.podcastArt, Icons.Default.Headphones,
        dim = pos < 0, playing = Player.current?.id == e.id,
        menu = itemMenu(PlayItem.of(e)) + listOf(
            ContextMenuItem(if (pos < 0) "Marquer comme non écouté" else "Marquer comme écouté") { Store.setPosition(e.id, if (pos < 0) 0 else -1) },
            ContextMenuItem("Écouter depuis le début") { Store.setPosition(e.id, 0); playEpisodes(list, i) },
            ContextMenuItem("Marquer celui-ci et les plus anciens comme écoutés") {
                Store.setPositions(list.filter { it.feedUrl == e.feedUrl && it.date <= e.date }.map { it.id }, -1)
            }
        )
    ) { playEpisodes(list, i) }
}

@Composable
fun PodcastsScreen() {
    val scope = rememberCoroutineScope()
    var subs by remember { mutableStateOf(Store.podcasts()) }
    var res by remember { mutableStateOf<List<Podcast>?>(null) }
    var adding by remember { mutableStateOf(false) }
    var msg by remember { mutableStateOf<String?>(null) }
    val q = Query.podcast
    LaunchedEffect(Unit) { Feeds.load() }
    LaunchedEffect(q) {
        if (q.isEmpty()) return@LaunchedEffect
        res = null
        res = if (q.startsWith("http") || q.contains(".xml") || q.contains("/feed")) {
            runCatching { Pod.discover(q).map { Podcast(it, it.substringAfter("://"), "Flux trouvé", null) } }.getOrDefault(emptyList())
        } else runCatching { Pod.search(q) }.getOrDefault(emptyList())
    }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
        if (q.isNotEmpty()) {
            item { SectionTitle("Résultats pour « $q »", "Fermer") { Query.podcast = "" } }
            val r = res
            if (r == null) item { Loading() }
            else if (r.isEmpty()) item { Text("Aucun podcast trouvé.", Modifier.padding(20.dp)) }
            else items(r) { p ->
                val subscribed = subs.any { it.feedUrl == p.feedUrl }
                ItemRow(p.title, p.author, p.artwork, Icons.Default.Podcasts, trailing = {
                    OutlinedButton(onClick = {
                        if (subscribed) Store.unsubscribe(p.feedUrl) else Store.subscribe(p)
                        subs = Store.podcasts()
                        scope.launch { Feeds.load(force = true) }
                    }) { Text(if (subscribed) "Abonné" else "S'abonner") }
                }) { Nav.go(Screen.PodcastPage(p)) }
            }
            return@LazyColumn
        }
        item { SectionTitle("Mes podcasts", "Ajouter un flux RSS") { adding = true } }
        if (subs.isEmpty()) item {
            Text("Aucun podcast. Cherche-en un avec la barre en haut, ou ajoute l'adresse d'un flux RSS.",
                Modifier.padding(20.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
        } else item {
            LazyRow(contentPadding = PaddingValues(horizontal = 14.dp)) {
                items(subs) { p -> SquareTile(p.title, p.author, p.artwork, Icons.Default.Podcasts) { Nav.go(Screen.PodcastPage(p)) } }
            }
        }
        item { SectionTitle("Nouveaux épisodes") }
        val f = Feeds.episodes
        if (f == null) item { Loading() }
        else items(f.size.coerceAtMost(80)) { i -> EpisodeRow(f, i, showPodcast = true) }
    }
    msg?.let { m -> AlertDialog(onDismissRequest = { msg = null }, confirmButton = { TextButton({ msg = null }) { Text("OK") } }, text = { Text(m) }) }
    if (adding) {
        var url by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { adding = false },
            title = { Text("Ajouter un flux RSS") },
            text = { OutlinedTextField(url, { url = it }, placeholder = { Text("https://…") }, singleLine = true, modifier = Modifier.width(420.dp)) },
            confirmButton = {
                Button(onClick = {
                    adding = false
                    scope.launch {
                        try {
                            val feeds = Pod.discover(url.trim())
                            if (feeds.isEmpty()) msg = "Aucun flux RSS trouvé à cette adresse"
                            else {
                                val (p, _) = Pod.feed(feeds[0])
                                Store.subscribe(p); subs = Store.podcasts()
                                Feeds.load(force = true)
                                Nav.go(Screen.PodcastPage(p))
                            }
                        } catch (e: Exception) { msg = "Impossible : ${e.message}" }
                    }
                }) { Text("Ajouter") }
            },
            dismissButton = { TextButton({ adding = false }) { Text("Annuler") } }
        )
    }
}

@Composable
fun PodcastPageScreen(p0: Podcast) {
    var pod by remember(p0.feedUrl) { mutableStateOf(p0) }
    var eps by remember(p0.feedUrl) { mutableStateOf<List<Episode>?>(null) }
    var error by remember(p0.feedUrl) { mutableStateOf<String?>(null) }
    var subscribed by remember(p0.feedUrl) { mutableStateOf(Store.isSubscribed(p0.feedUrl)) }
    var filter by remember { mutableStateOf(Store.setting("podFilter", 0)) }
    var oldest by remember { mutableStateOf(Store.setting("podOldest", 0) == 1) }
    var tick by remember { mutableStateOf(0) }
    LaunchedEffect(p0.feedUrl) {
        try {
            val (p, e) = Pod.feed(p0.feedUrl)
            pod = p.copy(artwork = p.artwork ?: p0.artwork); eps = e
        } catch (e: Exception) { error = e.message ?: "flux illisible" }
    }
    val all = eps
    // Relit les positions après « Tout marquer comme écouté »
    key(tick) {
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
        item {
            Row(Modifier.padding(20.dp), verticalAlignment = Alignment.CenterVertically) {
                NetImage(pod.artwork, Modifier.size(160.dp).clip(RoundedCornerShape(14.dp)), Icons.Default.Podcasts)
                Column(Modifier.padding(start = 22.dp)) {
                    Text(pod.title, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                    pod.author?.let { Text(it, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                    Spacer(Modifier.height(12.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (subscribed) OutlinedButton(onClick = { Store.unsubscribe(pod.feedUrl); subscribed = false }) { Text("Abonné") }
                        else Button(onClick = { Store.subscribe(pod); subscribed = true }) { Text("S'abonner") }
                        if (all != null) OutlinedButton(onClick = { Store.setPositions(all.map { it.id }, -1); tick++ }) { Text("Tout marquer comme écouté") }
                    }
                }
            }
        }
        when {
            error != null -> item { Text("Impossible de lire ce flux : $error", Modifier.padding(20.dp)) }
            all == null -> item { Loading() }
            else -> {
                val labels = listOf("Tous", "Non écoutés", "En cours", "Écoutés")
                item {
                    Row(Modifier.padding(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        labels.forEachIndexed { i, l ->
                            FilterChip(selected = filter == i, onClick = { filter = i; Store.setSetting("podFilter", i) }, label = { Text(l) })
                        }
                        Spacer(Modifier.width(16.dp))
                        FilterChip(selected = !oldest, onClick = { oldest = false; Store.setSetting("podOldest", 0) }, label = { Text("Plus récents") })
                        FilterChip(selected = oldest, onClick = { oldest = true; Store.setSetting("podOldest", 1) }, label = { Text("Plus anciens") })
                    }
                }
                val shown = all.filter {
                    val pos = Store.position(it.id)
                    when (filter) { 1 -> pos >= 0; 2 -> pos > 0; 3 -> pos < 0; else -> true }
                }.let { l -> if (oldest) l.sortedBy { it.date } else l.sortedByDescending { it.date } }
                item {
                    val left = all.count { Store.position(it.id) >= 0 }
                    Text("${all.size} épisodes · $left non écoutés", Modifier.padding(start = 20.dp, top = 14.dp, bottom = 4.dp),
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                items(shown.size) { i -> EpisodeRow(shown, i, showPodcast = false) }
            }
        }
    }
    }
}

// ——— Radio ———

@Composable
fun StationTile(s: Station, list: List<Station>) {
    val on = Player.current?.id == "radio:${s.key}"
    Column(Modifier.width(170.dp).clip(RoundedCornerShape(14.dp)).clickable { Player.play(list.map(PlayItem::of), list.indexOf(s)) }.padding(6.dp)) {
        Box(
            Modifier.size(158.dp, 100.dp).clip(RoundedCornerShape(14.dp))
                .background(if (on) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerHighest),
            contentAlignment = Alignment.Center
        ) { Icon(Icons.Default.Radio, null, Modifier.size(40.dp)) }
        Text((if (on) "▶ " else "") + s.name, style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 8.dp))
        Text(s.group, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
fun RadioScreen() {
    LazyVerticalGrid(GridCells.Adaptive(176.dp), Modifier.fillMaxSize(), contentPadding = PaddingValues(14.dp)) {
        item(span = { GridItemSpan(maxLineSpan) }) { SectionTitle("Radio France en direct") }
        gridItemsIndexed(Radio.main) { _, s -> StationTile(s, Radio.main) }
        item(span = { GridItemSpan(maxLineSpan) }) { SectionTitle("Webradios FIP") }
        gridItemsIndexed(Radio.fip) { _, s -> StationTile(s, Radio.fip) }
    }
}

// ——— Lecture en cours ———

@Composable
fun VideoSurface(modifier: Modifier) {
    SwingPanel(background = Color.Black, modifier = modifier, factory = { Player.component })
}

@Composable
fun NowScreen() {
    val c = Player.current
    if (c == null) {
        Text("Rien en cours de lecture.", Modifier.padding(24.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
        return
    }
    Row(Modifier.fillMaxSize()) {
        LazyColumn(Modifier.weight(1f).fillMaxHeight(), contentPadding = PaddingValues(20.dp)) {
            item {
                if (Player.hasVideo) VideoSurface(Modifier.fillMaxWidth().aspectRatio(16f / 9f).clip(RoundedCornerShape(12.dp)))
                else Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                    NetImage(c.thumb, Modifier.size(360.dp).clip(RoundedCornerShape(16.dp)), Icons.Default.MusicNote)
                }
            }
            item {
                Text(c.title, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 16.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(c.subtitle.orEmpty(), color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.clickable(enabled = Player.uploaderUrl != null) {
                            Player.uploaderUrl?.let { Nav.go(Screen.ChannelPage(Chan(it, c.subtitle ?: "Chaîne", null))) }
                        })
                    Spacer(Modifier.weight(1f))
                    if (Player.viaRelay) Text("via serveur relais  ", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (c.kind == Kind.MUSIC) {
                        var liked by remember(c.id) { mutableStateOf(Store.isLiked(c.url)) }
                        IconButton(onClick = { liked = Store.toggleLike(c.asTrack()) }) {
                            Icon(if (liked) Icons.Default.Favorite else Icons.Default.FavoriteBorder, "J'aime",
                                tint = if (liked) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        IconButton(onClick = { PlaylistPicker.track = c.asTrack() }) { Icon(Icons.Default.Add, "Ajouter à une playlist") }
                    }
                    if (c.kind == Kind.VIDEO || c.kind == Kind.MUSIC || c.kind == Kind.EPISODE) {
                        var dl by remember { mutableStateOf(false) }
                        Box {
                            IconButton(onClick = { dl = true }) { Icon(Icons.Default.Download, "Télécharger") }
                            DropdownMenu(expanded = dl, onDismissRequest = { dl = false }) {
                                DropdownMenuItem(text = { Text("Télécharger le son") }, onClick = { Downloads.start(c); dl = false })
                                if (c.kind == Kind.VIDEO) DropdownMenuItem(text = { Text("Télécharger la vidéo (360p)") }, onClick = { Downloads.start(c, video = true); dl = false })
                            }
                        }
                    }
                    SubtitlesMenu()
                    Spacer(Modifier.width(8.dp))
                    if (c.kind == Kind.VIDEO && Player.heights.isNotEmpty()) QualityMenu()
                }
            }
            Player.description?.let { d ->
                item {
                    var open by remember(c.id) { mutableStateOf(false) }
                    val plain = d.replace(Regex("<br\\s*/?>"), "\n").replace(Regex("<[^>]+>"), "")
                        .replace("&amp;", "&").replace("&quot;", "\"").replace("&#39;", "'")
                    Text(plain, maxLines = if (open) Int.MAX_VALUE else 4, overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 14.dp).clip(RoundedCornerShape(8.dp))
                            .background(MaterialTheme.colorScheme.surfaceContainerHigh).clickable { open = !open }.padding(12.dp))
                }
            }
            if (Player.chapters.isNotEmpty()) item { ChaptersAndSubs() }
        }
        val rel = Player.related
        val q = Player.queue
        if (c.kind == Kind.MUSIC) {
            LyricsPanel(c, Modifier.width(420.dp).fillMaxHeight())
            return@Row
        }
        if (rel.isNotEmpty() || q.size > 1) LazyColumn(Modifier.width(380.dp).fillMaxHeight(), contentPadding = PaddingValues(vertical = 12.dp)) {
            if (q.size > 1) {
                item { SectionTitle("File de lecture") }
                items(q.size) { i ->
                    val it = q[i]
                    ItemRow(it.title, it.subtitle, it.thumb, if (it.kind == Kind.VIDEO) Icons.Default.Videocam else Icons.Default.MusicNote,
                        playing = i == Player.index,
                        menu = listOf(ContextMenuItem("Retirer de la file") { Player.removeAt(i) })) { Player.playAt(i) }
                }
            }
            if (rel.isNotEmpty()) {
                item { SectionTitle("À suivre") }
                items(rel) { v ->
                    Row(Modifier.fillMaxWidth().clickable { playVideo(v, audio = !Player.videoMode) }.padding(horizontal = 14.dp, vertical = 6.dp)) {
                        NetImage(v.thumb, Modifier.width(150.dp).aspectRatio(16f / 9f).clip(RoundedCornerShape(8.dp)), Icons.Default.Videocam)
                        Column(Modifier.padding(start = 10.dp)) {
                            Text(v.title, maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium)
                            Text(v.uploader.orEmpty(), maxLines = 1, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun QualityMenu() {
    var open by remember { mutableStateOf(false) }
    Box {
        OutlinedButton(onClick = { open = true }) { Text(if (Player.hasVideo && Player.height > 0) "Qualité · ${Player.height}p" else "Qualité") }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            (Player.heights + listOf(Player.maxHeight)).distinct().sortedDescending().forEach { h ->
                DropdownMenuItem(text = { Text((if (h == Player.maxHeight) "✓ " else "") + "${h}p") }, onClick = { Player.changeQuality(h); open = false })
            }
        }
    }
}

@Composable
fun VideoFullscreen() {
    Box(Modifier.fillMaxSize().background(Color.Black)) {
        VideoSurface(Modifier.fillMaxSize())
        IconButton(onClick = { Nav.fullscreen = false }, modifier = Modifier.align(Alignment.TopEnd).padding(12.dp)) {
            Icon(Icons.Default.FullscreenExit, "Quitter le plein écran", tint = Color.White)
        }
    }
}

@Composable
fun Loading() {
    Box(Modifier.fillMaxWidth().padding(40.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
}

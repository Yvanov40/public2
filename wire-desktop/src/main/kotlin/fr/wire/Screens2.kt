package fr.wire

import androidx.compose.foundation.ContextMenuItem
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Album
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.QueueMusic
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

// ——— Actions communes (menus clic droit) ———

/** Titre à ranger dans une playlist (ouvre la fenêtre de choix). */
object PlaylistPicker { var track by mutableStateOf<Track?>(null) }

fun itemMenu(item: PlayItem, extra: List<ContextMenuItem> = emptyList()): List<ContextMenuItem> = buildList {
    add(ContextMenuItem("Lire ensuite") { Player.insertNext(item) })
    add(ContextMenuItem("Ajouter à la file d'attente") { Player.addLast(item) })
    if (item.kind == Kind.MUSIC) add(ContextMenuItem("Ajouter à une playlist…") { PlaylistPicker.track = item.asTrack() })
    if (item.kind == Kind.VIDEO || item.kind == Kind.MUSIC || item.kind == Kind.EPISODE)
        add(ContextMenuItem("Télécharger le son") { Downloads.start(item) })
    if (item.kind == Kind.VIDEO) add(ContextMenuItem("Télécharger la vidéo (360p)") { Downloads.start(item, video = true) })
    addAll(extra)
}

@Composable
fun PlaylistPickerDialog() {
    val t = PlaylistPicker.track ?: return
    var name by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = { PlaylistPicker.track = null },
        title = { Text("Ajouter à une playlist") },
        text = {
            Column {
                Store.playlists().forEach { p ->
                    Text(p.name + " · ${p.tracks.size} titres", Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).clickable {
                        Store.addToPlaylist(p.id, t); Player.message = "Ajouté à « ${p.name} »"; PlaylistPicker.track = null
                    }.padding(10.dp))
                }
                OutlinedTextField(name, { name = it }, placeholder = { Text("Nouvelle playlist…") }, singleLine = true,
                    modifier = Modifier.padding(top = 8.dp).width(360.dp))
            }
        },
        confirmButton = {
            Button(enabled = name.isNotBlank(), onClick = {
                val p = Store.createPlaylist(name.trim()); Store.addToPlaylist(p.id, t)
                Player.message = "Ajouté à « ${p.name} »"; PlaylistPicker.track = null
            }) { Text("Créer et ajouter") }
        },
        dismissButton = { TextButton({ PlaylistPicker.track = null }) { Text("Annuler") } }
    )
}

// ——— Musique ———

@Composable
fun TrackRow(list: List<Track>, i: Int, onLikes: () -> Unit = {}, extra: List<ContextMenuItem> = emptyList(), number: Boolean = false) {
    val t = list[i]
    var liked by remember(t.url) { mutableStateOf(Store.isLiked(t.url)) }
    ItemRow(
        (if (number) "${i + 1}.  " else "") + t.title,
        listOfNotNull(t.artist, Fmt.duration(t.duration).ifEmpty { null }).joinToString(" · "), t.thumb,
        playing = Player.current?.id == t.url,
        menu = itemMenu(PlayItem.of(t), extra),
        trailing = {
            IconButton(onClick = { liked = Store.toggleLike(t); onLikes() }) {
                Icon(if (liked) Icons.Default.Favorite else Icons.Default.FavoriteBorder, "J'aime",
                    tint = if (liked) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    ) { Player.play(list.map(PlayItem::of), i) }
}

@Composable
private fun PlayButtons(list: List<Track>) {
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Button(onClick = { Player.play(list.map(PlayItem::of), 0) }, enabled = list.isNotEmpty()) {
            Icon(Icons.Default.PlayArrow, null); Spacer(Modifier.width(6.dp)); Text("Lecture")
        }
        FilledTonalButton(onClick = { if (!Player.shuffle) Player.toggleShuffle(); Player.play(list.map(PlayItem::of), list.indices.random()) },
            enabled = list.size > 1) {
            Icon(Icons.Default.Shuffle, null); Spacer(Modifier.width(6.dp)); Text("Aléatoire")
        }
    }
}

@Composable
private fun Header(title: String, sub: String?, thumb: String?, round: Boolean, list: List<Track>, extra: @Composable () -> Unit = {}) {
    Row(Modifier.padding(20.dp), verticalAlignment = Alignment.CenterVertically) {
        NetImage(thumb, Modifier.size(180.dp).clip(if (round) CircleShape else RoundedCornerShape(14.dp)), Icons.Default.Album)
        Column(Modifier.padding(start = 24.dp)) {
            Text(title, style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
            sub?.let { Text(it, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 4.dp)) }
            Spacer(Modifier.height(16.dp))
            Row(verticalAlignment = Alignment.CenterVertically) { PlayButtons(list); Spacer(Modifier.width(10.dp)); extra() }
        }
    }
}

@Composable
fun MusicScreen() {
    var res by remember { mutableStateOf<Music.Results?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var likes by remember { mutableStateOf(Store.likes()) }
    val q = Query.music
    LaunchedEffect(q) {
        if (q.isEmpty()) return@LaunchedEffect
        res = null; error = null
        try { res = Music.search(q) } catch (e: Exception) { error = e.message ?: "erreur" }
    }
    LaunchedEffect(Unit) { Suggest.load() }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
        if (q.isNotEmpty()) {
            item { SectionTitle("Résultats pour « $q »", "Fermer") { Query.music = "" } }
            val r = res
            when {
                error != null -> item { Text("Recherche impossible : $error", Modifier.padding(20.dp)) }
                r == null -> item { Loading() }
                else -> {
                    if (r.artists.isNotEmpty()) {
                        item { SectionTitle("Artistes") }
                        item { LazyRow(contentPadding = PaddingValues(horizontal = 14.dp)) {
                            items(r.artists) { a -> SquareTile(a.name, "Artiste", a.thumb, Icons.Default.Person, round = true) { Nav.go(Screen.ArtistPage(a)) } }
                        } }
                    }
                    if (r.songs.isNotEmpty()) {
                        item { SectionTitle("Titres") }
                        items(r.songs.size.coerceAtMost(12)) { i -> TrackRow(r.songs, i) }
                    }
                    if (r.albums.isNotEmpty()) {
                        item { SectionTitle("Albums") }
                        item { LazyRow(contentPadding = PaddingValues(horizontal = 14.dp)) {
                            items(r.albums) { a -> SquareTile(a.title, a.artist, a.thumb, Icons.Default.Album) { Nav.go(Screen.AlbumPage(a)) } }
                        } }
                    }
                    if (r.playlists.isNotEmpty()) {
                        item { SectionTitle("Playlists") }
                        item { LazyRow(contentPadding = PaddingValues(horizontal = 14.dp)) {
                            items(r.playlists) { a -> SquareTile(a.title, a.artist, a.thumb, Icons.Default.QueueMusic) { Nav.go(Screen.AlbumPage(a)) } }
                        } }
                    }
                }
            }
            return@LazyColumn
        }
        // Mes playlists, albums, titres likés
        val pls = Store.playlists()
        val albums = Store.savedAlbums()
        item { SectionTitle("Ma musique") }
        item {
            LazyRow(contentPadding = PaddingValues(horizontal = 14.dp)) {
                item { SquareTile("Titres likés", "${likes.size} titres", likes.firstOrNull()?.thumb, Icons.Default.Favorite) { Nav.go(Screen.PlaylistPage("likes")) } }
                items(pls) { p -> SquareTile(p.name, "Playlist · ${p.tracks.size} titres", p.tracks.firstOrNull()?.thumb, Icons.Default.QueueMusic) { Nav.go(Screen.PlaylistPage(p.id)) } }
                items(albums) { a -> SquareTile(a.title, a.artist, a.thumb, Icons.Default.Album) { Nav.go(Screen.AlbumPage(a)) } }
            }
        }
        val sug = Suggest.tracks
        if (sug.isNotEmpty()) {
            item { SectionTitle("Titres pour toi", "Tout lancer") { Player.play(sug.map(PlayItem::of), 0) } }
            item { LazyRow(contentPadding = PaddingValues(horizontal = 14.dp)) {
                itemsIndexed(sug) { i, t -> SquareTile(t.title, t.artist, t.thumb, Icons.Default.MusicNote) { Player.play(sug.map(PlayItem::of), i) } }
            } }
        }
        val recent = Store.recentTracks()
        if (recent.isNotEmpty()) {
            item { SectionTitle("Écoutés récemment") }
            items(recent.size.coerceAtMost(30)) { i -> TrackRow(recent, i, onLikes = { likes = Store.likes() }) }
        }
        if (likes.isEmpty() && recent.isEmpty()) item {
            Text("Cherche un titre, un album ou un artiste avec la barre en haut.", Modifier.padding(24.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
fun AlbumScreen(a0: Album) {
    var data by remember(a0.url) { mutableStateOf<Pair<Album, List<Track>>?>(null) }
    var error by remember(a0.url) { mutableStateOf<String?>(null) }
    var saved by remember(a0.url) { mutableStateOf(Store.isAlbumSaved(a0.url)) }
    LaunchedEffect(a0.url) { try { data = Music.albumTracks(a0) } catch (e: Exception) { error = e.message } }
    val d = data
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
        val a = d?.first ?: a0
        val list = d?.second.orEmpty()
        item {
            Header(a.title, listOfNotNull(a.artist, if (list.isNotEmpty()) "${list.size} titres" else null,
                Fmt.duration(list.sumOf { it.duration }).ifEmpty { null }).joinToString(" · "), a.thumb, false, list) {
                IconButton(onClick = { saved = Store.toggleAlbum(a) }) {
                    Icon(if (saved) Icons.Default.Favorite else Icons.Default.FavoriteBorder, "Enregistrer l'album",
                        tint = if (saved) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        when {
            error != null -> item { Text("Impossible de charger : $error", Modifier.padding(20.dp)) }
            d == null -> item { Loading() }
            else -> items(list.size) { i -> TrackRow(list, i, number = true) }
        }
    }
}

@Composable
fun ArtistScreen(a0: Artist) {
    var data by remember(a0.url) { mutableStateOf<Triple<Artist, List<Track>, List<Album>>?>(null) }
    LaunchedEffect(a0.url) { data = runCatching { Music.artist(a0) }.getOrNull() ?: Triple(a0, emptyList(), emptyList()) }
    val d = data
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
        val a = d?.first ?: a0
        item { Header(a.name, "Artiste", a.thumb, true, d?.second.orEmpty()) }
        if (d == null) item { Loading() } else {
            if (d.second.isNotEmpty()) {
                item { SectionTitle("Titres populaires") }
                items(d.second.size) { i -> TrackRow(d.second, i) }
            }
            if (d.third.isNotEmpty()) {
                item { SectionTitle("Albums") }
                item { LazyRow(contentPadding = PaddingValues(horizontal = 14.dp)) {
                    items(d.third) { al -> SquareTile(al.title, al.artist, al.thumb, Icons.Default.Album) { Nav.go(Screen.AlbumPage(al)) } }
                } }
            }
        }
    }
}

@Composable
fun PlaylistScreen(id: String) {
    var tick by remember { mutableStateOf(0) }
    val likes = id == "likes"
    val p = if (likes) null else Store.playlists().firstOrNull { it.id == id }
    @Suppress("UNUSED_VARIABLE") val t = tick
    val list = if (likes) Store.likes() else p?.tracks.orEmpty()
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
        item {
            Header(if (likes) "Titres likés" else p?.name ?: "Playlist", "${list.size} titres", list.firstOrNull()?.thumb, false, list) {
                if (p != null) IconButton(onClick = { Store.deletePlaylist(p.id); Nav.back() }) { Icon(Icons.Default.Delete, "Supprimer la playlist") }
            }
        }
        items(list.size) { i ->
            val extra = if (p != null) listOf(ContextMenuItem("Retirer de la playlist") { Store.removeFromPlaylist(p.id, list[i].url); tick++ }) else emptyList()
            TrackRow(list, i, onLikes = { tick++ }, extra = extra)
        }
        if (list.isEmpty()) item { Text("Aucun titre pour l'instant. Clic droit sur un titre → « Ajouter à une playlist… ».", Modifier.padding(20.dp)) }
    }
}

// ——— Téléchargements ———

@Composable
fun DownloadsScreen() {
    var tick by remember { mutableStateOf(0) }
    @Suppress("UNUSED_VARIABLE") val t = tick
    val done = Store.downloads()
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
        val jobs = Downloads.jobs.filter { !it.done }
        if (jobs.isNotEmpty()) {
            item { SectionTitle("En cours") }
            items(jobs) { j ->
                Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp)) {
                    Text(j.title, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(j.state + if (j.progress >= 0 && !j.failed) " · ${(j.progress * 100).toInt()} %" else "",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (!j.failed) {
                        if (j.progress >= 0) LinearProgressIndicator(progress = { j.progress }, modifier = Modifier.fillMaxWidth().padding(top = 4.dp))
                        else LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 4.dp))
                    }
                }
            }
        }
        item {
            SectionTitle("Téléchargés · ${done.size}", "Ouvrir le dossier") {
                runCatching { java.awt.Desktop.getDesktop().open(Downloads.musicDir) }
            }
        }
        if (done.isEmpty()) item {
            Text("Rien de téléchargé. Clic droit sur une vidéo, un titre ou un épisode → « Télécharger ».\n" +
                "Les fichiers vont dans Musique/Wire (son) et Vidéos/Wire (vidéo).",
                Modifier.padding(20.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        items(done.size) { i ->
            val d = done[i]
            ItemRow(d.title, listOfNotNull(d.sub, when (d.kind) { "video" -> "Vidéo"; "podcast" -> "Épisode"; else -> "Son" }).joinToString(" · "),
                d.thumb, if (d.kind == "video") Icons.Default.Videocam else Icons.Default.MusicNote,
                playing = Player.current?.id == "file:" + d.path,
                menu = listOf(
                    ContextMenuItem("Afficher dans le dossier") { runCatching { java.awt.Desktop.getDesktop().open(java.io.File(d.path).parentFile) } },
                    ContextMenuItem("Supprimer le fichier") { java.io.File(d.path).delete(); Store.removeDownload(d.path); tick++ }
                ),
                trailing = { IconButton(onClick = { java.io.File(d.path).delete(); Store.removeDownload(d.path); tick++ }) { Icon(Icons.Default.Delete, "Supprimer") } }
            ) {
                if (d.kind == "video" && !Player.videoMode) Player.changeVideoMode(true)
                Player.play(done.map(PlayItem::of), i)
                if (d.kind == "video") Nav.go(Screen.Now)
            }
        }
    }
}

// ——— Réglages ———

@Composable
private fun SettingRow(title: String, sub: String?, content: @Composable () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            sub?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
        content()
    }
}

@Composable
fun SettingsScreen() {
    var relays by remember { mutableStateOf(Store.flag("relays", true)) }
    var sb by remember { mutableStateOf(Store.flag("sponsorBlock", true)) }
    var msg by remember { mutableStateOf<String?>(null) }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
        item { SectionTitle("Utilisateur") }
        item {
            val me = remember(Profiles.version) { Profiles.current() }
            val n = remember(Profiles.version) { Profiles.list().size }
            SettingRow(me.name, if (n > 1) "$n utilisateurs sur cet ordinateur · chacun garde ses chaînes, son historique et ses réglages"
                else "Ajoute d'autres utilisateurs : chacun aura ses chaînes, son historique et ses réglages") {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Avatar(me, 40.dp, ring = true)
                    TextButton({ ProfileUi.editing = me }) { Text("Modifier") }
                    TextButton({ ProfileUi.picker = true }) { Text(if (n > 1) "Changer" else "Ajouter") }
                }
            }
        }
        item { SectionTitle("Accueil") }
        item {
            val h = HomeLayout.hidden().size
            SettingRow("Sections de l'accueil", if (h > 0) "$h masquée" + (if (h > 1) "s" else "") + " · clic droit sur un titre de section pour la déplacer ou la masquer"
                else "Clic droit sur un titre de section pour la déplacer ou la masquer") {
                TextButton({ HomeLayout.organizing = true; Nav.go(Screen.Home, root = true) }) { Text("Ranger…") }
            }
        }
        item { SectionTitle("Lecture") }
        item {
            SettingRow("Qualité vidéo maximale", "Aussi modifiable pendant la lecture") {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(480, 720, 1080, 1440, 2160).forEach { h ->
                        FilterChip(selected = Player.maxHeight == h, onClick = { Player.changeQuality(h) }, label = { Text("${h}p") })
                    }
                }
            }
        }
        item {
            SettingRow("SponsorBlock", "Saute les passages sponsorisés et les rappels d'abonnement (mode confidentiel)") {
                Switch(sb, { sb = it; Store.setSetting("sponsorBlock", it) })
            }
        }
        item {
            SettingRow("Serveurs relais", "Si YouTube refuse une vidéo, essayer via Piped / Invidious") {
                Switch(relays, { relays = it; Store.setSetting("relays", it) })
            }
        }
        item { SectionTitle("Téléphone") }
        item {
            val ips = remember { Sync.addresses().mapNotNull { it.hostAddress }.joinToString(", ") }
            SettingRow(
                "Synchronisation avec le téléphone : code ${Sync.code}",
                "Sur le téléphone : Réglages → Synchroniser avec l'ordinateur (même Wi-Fi, Wire ouvert ici). " +
                    (if (Sync.lastSync > 0) "Dernière : ${Fmt.ago(Sync.lastSync) ?: "à l'instant"} avec ${Sync.lastDevice}." else "Jamais synchronisé.") +
                    (if (ips.isNotEmpty()) " Adresse : $ips" else "") +
                    (if (Sync.port != Sync.PORT) " (port ${Sync.port})" else "")
            ) {
                OutlinedButton(onClick = { Sync.newCode() }) { Text("Nouveau code") }
            }
        }
        Sync.offer?.let { o ->
            item {
                SettingRow("Reprendre : ${o.title}", listOfNotNull(o.sub, "à ${time(o.position)} sur ${o.device}").joinToString(" · ")) {
                    Button(onClick = { Sync.resume(o) }) { Text("Reprendre") }
                }
            }
        }
        item { SectionTitle("Mes données") }
        item {
            SettingRow("Importer depuis le téléphone",
                "Sur le téléphone : Réglages → Sauvegarder tout. Puis choisis ce fichier ici : podcasts, chaînes, titres likés, playlists, historique et positions de lecture.") {
                OutlinedButton(onClick = {
                    val fd = java.awt.FileDialog(null as java.awt.Frame?, "Sauvegarde du téléphone", java.awt.FileDialog.LOAD)
                    fd.isVisible = true
                    val f = fd.file?.let { java.io.File(fd.directory, it) }
                    if (f != null) msg = runCatching { Store.importPhone(f) }.getOrElse { "Import impossible : ${it.message}" }
                }) { Text("Choisir le fichier…") }
            }
        }
        item {
            SettingRow("Dossier des données", Store.dir.path) {
                OutlinedButton(onClick = { runCatching { java.awt.Desktop.getDesktop().open(Store.dir) } }) { Text("Ouvrir") }
            }
        }
        item {
            SettingRow("Vider le cache des images", "Les images seront retéléchargées au besoin") {
                OutlinedButton(onClick = {
                    java.io.File(Store.dir, "vignettes").listFiles()?.forEach { it.delete() }
                    msg = "Cache vidé"
                }) { Text("Vider") }
            }
        }
        item { SectionTitle("Raccourcis clavier") }
        item {
            Text("Espace : lecture / pause · ← → : 10 s · F : plein écran · Échap : retour / quitter le plein écran · N / P : suivant / précédent",
                Modifier.padding(horizontal = 20.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        item { SectionTitle("À propos") }
        item {
            Text("Wire ${BuildInfo.VERSION} · NewPipeExtractor ${BuildInfo.NPE} · lecture par VLC",
                Modifier.padding(horizontal = 20.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
    msg?.let { m -> AlertDialog(onDismissRequest = { msg = null }, confirmButton = { TextButton({ msg = null }) { Text("OK") } }, text = { Text(m) }) }
}

// ——— Paroles synchronisées (écran « En cours » pour la musique) ———

@Composable
fun LyricsPanel(item: PlayItem, modifier: Modifier) {
    var lyr by remember(item.id) { mutableStateOf<Music.Lyrics?>(null) }
    var loaded by remember(item.id) { mutableStateOf(false) }
    LaunchedEffect(item.id) { lyr = Music.lyrics(item.title, item.subtitle, item.duration); loaded = true }
    val l = lyr
    val state = rememberLazyListState()
    val synced = l?.synced
    val cur = synced?.indexOfLast { it.first <= Player.time + 300 } ?: -1
    LaunchedEffect(cur) { if (cur > 2) state.animateScrollToItem(cur - 2) }
    LazyColumn(modifier, state = state, contentPadding = PaddingValues(20.dp)) {
        when {
            !loaded -> item { Loading() }
            l == null -> item { Text("Pas de paroles trouvées pour ce titre.", color = MaterialTheme.colorScheme.onSurfaceVariant) }
            synced != null -> itemsIndexed(synced) { i, (ms, line) ->
                Text(line.ifEmpty { "♪" }, Modifier.fillMaxWidth().clickable { Player.seek(ms) }.padding(vertical = 6.dp),
                    style = MaterialTheme.typography.titleLarge, fontWeight = if (i == cur) FontWeight.Bold else FontWeight.Normal,
                    color = if (i == cur) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f),
                    textAlign = TextAlign.Start)
            }
            else -> item { Text(l.plain.orEmpty(), style = MaterialTheme.typography.bodyLarge) }
        }
    }
}

@Composable
fun ChaptersAndSubs() {
    val ch = Player.chapters
    if (ch.isNotEmpty()) {
        Text("Chapitres", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 16.dp, bottom = 4.dp))
        val cur = ch.indexOfLast { it.first <= Player.time }
        ch.forEachIndexed { i, (ms, title) ->
            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).clickable { Player.seek(ms) }
                .background(if (i == cur) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surface).padding(8.dp)) {
                Text(time(ms), Modifier.width(70.dp), color = MaterialTheme.colorScheme.primary)
                Text(title)
            }
        }
    }
}

@Composable
fun SubtitlesMenu() {
    val subs = Player.subtitles
    if (subs.isEmpty()) return
    var open by remember { mutableStateOf(false) }
    Box {
        OutlinedButton(onClick = { open = true }) { Text(if (Player.subtitle >= 0) "Sous-titres · " + subs[Player.subtitle].label else "Sous-titres") }
        androidx.compose.material3.DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            androidx.compose.material3.DropdownMenuItem(text = { Text("Désactivés") }, onClick = { Player.selectSubtitle(-1); open = false })
            subs.forEachIndexed { i, s ->
                androidx.compose.material3.DropdownMenuItem(text = { Text((if (i == Player.subtitle) "✓ " else "") + s.label) },
                    onClick = { Player.selectSubtitle(i); open = false })
            }
        }
    }
}

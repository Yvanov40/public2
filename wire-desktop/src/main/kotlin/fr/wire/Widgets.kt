package fr.wire

import androidx.compose.foundation.ContextMenuArea
import androidx.compose.foundation.ContextMenuItem
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Bedtime
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Repeat
import androidx.compose.material.icons.filled.RepeatOne
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.material.icons.filled.Forward10
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.Headphones
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Replay10
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

/** Recherche commune : vidéos, musique ou podcasts selon l'écran. */
object Query {
    var text by mutableStateOf("")
    var video by mutableStateOf("")
    var music by mutableStateOf("")
    var podcast by mutableStateOf("")
}

@Composable
fun TopBar() {
    val s = Nav.screen
    val hint = when (s) {
        Screen.Music, is Screen.AlbumPage, is Screen.ArtistPage, is Screen.PlaylistPage -> "Chercher un titre, un album, un artiste…"
        Screen.Podcasts, is Screen.PodcastPage -> "Chercher un podcast, ou coller l'adresse d'un flux RSS…"
        else -> "Chercher une vidéo, une chaîne, ou coller un lien YouTube…"
    }
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        if (s is Screen.PodcastPage || s is Screen.ChannelPage || s is Screen.AlbumPage || s is Screen.ArtistPage ||
            s is Screen.PlaylistPage || s == Screen.Now) {
            IconButton(onClick = { Nav.back() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Retour") }
            Spacer(Modifier.width(4.dp))
        }
        OutlinedTextField(
            value = Query.text,
            onValueChange = { Query.text = it },
            placeholder = { Text(hint) },
            leadingIcon = { Icon(Icons.Default.Search, null) },
            trailingIcon = {
                if (Query.text.isNotEmpty()) IconButton(onClick = { Query.text = "" }) { Icon(Icons.Default.Close, "Effacer") }
            },
            singleLine = true,
            shape = RoundedCornerShape(28.dp),
            keyboardOptions = KeyboardOptions.Default,
            keyboardActions = KeyboardActions(onSearch = { submitQuery() }),
            modifier = Modifier.weight(1f).height(54.dp)
                .onFocusChanged { Nav.typing = it.isFocused }
                .onPreviewKeyEvent { e ->
                    if (e.type == KeyEventType.KeyDown && (e.key == Key.Enter || e.key == Key.NumPadEnter)) { submitQuery(); true } else false
                }
        )
        Spacer(Modifier.width(8.dp))
        UpdateButton()
        Spacer(Modifier.width(4.dp))
        Text("Wire", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
        Spacer(Modifier.width(12.dp))
        ProfileButton()
    }
}

fun submitQuery() {
    val q = Query.text.trim()
    if (q.isEmpty()) return
    val s = Nav.screen
    when {
        q.contains("youtube.com/") || q.contains("youtu.be/") -> {
            Player.playOne(PlayItem(q, Kind.VIDEO, "Vidéo", null, null, q))
            Nav.go(Screen.Now)
        }
        s == Screen.Music || s is Screen.AlbumPage || s is Screen.ArtistPage || s is Screen.PlaylistPage -> {
            Query.music = q
            if (s != Screen.Music) Nav.go(Screen.Music, root = true)
        }
        s == Screen.Podcasts || s is Screen.PodcastPage -> {
            Query.podcast = q
            if (s != Screen.Podcasts) Nav.go(Screen.Podcasts)
        }
        else -> {
            Query.video = q
            Store.addSearch(q)
            if (s != Screen.Search) Nav.go(Screen.Search, root = true)
        }
    }
}

fun time(ms: Long) = Fmt.duration(ms / 1000).ifEmpty { "0:00" }

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun SectionTitle(text: String, action: String? = null, menu: List<ContextMenuItem> = emptyList(), onAction: () -> Unit = {}) {
    ContextMenuArea(items = { menu }) {
        Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 12.dp, top = 22.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(text, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            if (action != null) TextButton(onClick = onAction) { Text(action) }
        }
    }
}

/** Carte vidéo (miniature 16:9, durée, titre, chaîne). */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun VideoCard(v: Vid, progress: Float = 0f, menu: List<ContextMenuItem> = emptyList(), onClick: () -> Unit) {
    ContextMenuArea(items = { menu }) {
        Column(Modifier.clip(RoundedCornerShape(12.dp)).clickable(onClick = onClick).padding(6.dp)) {
            Box(Modifier.fillMaxWidth().aspectRatio(16f / 9f).clip(RoundedCornerShape(12.dp))) {
                NetImage(v.thumb, Modifier.matchParentSize(), Icons.Default.Videocam)
                val d = Fmt.duration(v.duration)
                if (d.isNotEmpty()) Text(
                    d, color = Color.White, style = MaterialTheme.typography.labelMedium,
                    modifier = Modifier.align(Alignment.BottomEnd).padding(6.dp)
                        .background(Color(0xCC000000), RoundedCornerShape(4.dp)).padding(horizontal = 5.dp, vertical = 1.dp)
                )
                if (progress > 0f) Box(Modifier.align(Alignment.BottomStart).fillMaxWidth(progress.coerceIn(0f, 1f)).height(3.dp).background(MaterialTheme.colorScheme.primary))
            }
            Text(v.title, maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 8.dp))
            Text(v.meta ?: v.uploader.orEmpty(), maxLines = 1, overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** Ligne : vignette carrée + titre + sous-titre (titres, épisodes). */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ItemRow(
    title: String, sub: String?, thumb: String?, icon: ImageVector = Icons.Default.MusicNote,
    dim: Boolean = false, playing: Boolean = false, trailing: (@Composable () -> Unit)? = null,
    menu: List<ContextMenuItem> = emptyList(), onClick: () -> Unit
) {
    ContextMenuArea(items = { menu }) {
        Row(
            Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 20.dp, vertical = 8.dp).alpha(if (dim) 0.45f else 1f),
            verticalAlignment = Alignment.CenterVertically
        ) {
            NetImage(thumb, Modifier.size(56.dp).clip(RoundedCornerShape(8.dp)), icon)
            Column(Modifier.weight(1f).padding(horizontal = 14.dp)) {
                Text(title, maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyLarge,
                    color = if (playing) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface)
                if (!sub.isNullOrEmpty()) Text(sub, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            trailing?.invoke()
        }
    }
}

/** Petite tuile carrée (album, podcast, station). */
@Composable
fun SquareTile(title: String, sub: String?, thumb: String?, icon: ImageVector, round: Boolean = false, onClick: () -> Unit) {
    Column(Modifier.width(160.dp).clip(RoundedCornerShape(12.dp)).clickable(onClick = onClick).padding(6.dp)) {
        NetImage(thumb, Modifier.size(148.dp).clip(if (round) CircleShape else RoundedCornerShape(12.dp)), icon)
        Text(title, maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 8.dp))
        if (!sub.isNullOrEmpty()) Text(sub, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** Barre de lecture en bas. */
@Composable
fun PlayerBar() {
    val c = Player.current ?: return
    Surface(color = MaterialTheme.colorScheme.surfaceContainerHigh, tonalElevation = 2.dp) {
        Column(Modifier.fillMaxWidth()) {
            Player.message?.let { m ->
                Text(m, color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(start = 16.dp, top = 6.dp))
            }
            Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Row(Modifier.width(300.dp).clip(RoundedCornerShape(8.dp)).clickable { Nav.go(Screen.Now) }, verticalAlignment = Alignment.CenterVertically) {
                    NetImage(c.thumb, Modifier.size(52.dp).clip(RoundedCornerShape(8.dp)), Icons.Default.MusicNote)
                    Column(Modifier.padding(horizontal = 10.dp)) {
                        Text(c.title, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
                        Text(c.subtitle.orEmpty(), maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
                        IconButton(onClick = { Player.previous() }) { Icon(Icons.Default.SkipPrevious, "Précédent") }
                        IconButton(onClick = { Player.skip(-10_000) }, enabled = c.kind != Kind.RADIO) { Icon(Icons.Default.Replay10, "−10 s") }
                        Box(Modifier.size(46.dp).clip(CircleShape).background(MaterialTheme.colorScheme.onSurface).clickable { Player.togglePause() },
                            contentAlignment = Alignment.Center) {
                            if (Player.loading) CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp, color = MaterialTheme.colorScheme.surface)
                            else Icon(if (Player.playing) Icons.Default.Pause else Icons.Default.PlayArrow, "Lecture", tint = MaterialTheme.colorScheme.surface)
                        }
                        IconButton(onClick = { Player.skip(10_000) }, enabled = c.kind != Kind.RADIO) { Icon(Icons.Default.Forward10, "+10 s") }
                        IconButton(onClick = { Player.next() }, enabled = Player.index + 1 < Player.queue.size) { Icon(Icons.Default.SkipNext, "Suivant") }
                    }
                    if (c.kind != Kind.RADIO) Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(time(Player.time), style = MaterialTheme.typography.labelSmall)
                        var drag by remember { mutableStateOf<Float?>(null) }
                        val l = Player.length.coerceAtLeast(1)
                        Slider(
                            value = drag ?: (Player.time.toFloat() / l).coerceIn(0f, 1f),
                            onValueChange = { drag = it },
                            onValueChangeFinished = { drag?.let { Player.seek((it * l).toLong()) }; drag = null },
                            modifier = Modifier.weight(1f).padding(horizontal = 8.dp).height(24.dp)
                        )
                        Text(time(Player.length), style = MaterialTheme.typography.labelSmall)
                    } else Text("En direct", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                }
                Row(Modifier.width(420.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.End) {
                    if (c.kind == Kind.VIDEO) {
                        IconButton(onClick = { Player.changeVideoMode(!Player.videoMode) }) {
                            Icon(if (Player.videoMode) Icons.Default.Headphones else Icons.Default.Videocam,
                                if (Player.videoMode) "Son seul" else "Vidéo")
                        }
                    }
                    if (Player.queue.size > 1 || c.kind == Kind.MUSIC) {
                        IconButton(onClick = { Player.toggleShuffle() }) {
                            Icon(Icons.Default.Shuffle, "Aléatoire", tint = if (Player.shuffle) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        IconButton(onClick = { Player.cycleRepeat() }) {
                            Icon(if (Player.repeat == Player.Repeat.ONE) Icons.Default.RepeatOne else Icons.Default.Repeat, "Répéter",
                                tint = if (Player.repeat != Player.Repeat.OFF) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                    SleepMenu()
                    if (c.kind != Kind.RADIO) SpeedMenu()
                    Icon(Icons.AutoMirrored.Filled.VolumeUp, "Volume", Modifier.padding(start = 6.dp))
                    Slider(
                        value = Player.volume / 200f, onValueChange = { Player.changeVolume((it * 200).toInt()) },
                        modifier = Modifier.width(110.dp).height(24.dp)
                    )
                    if (Player.hasVideo) IconButton(onClick = { Nav.fullscreen = true }) { Icon(Icons.Default.Fullscreen, "Plein écran") }
                    IconButton(onClick = { Player.stop() }) { Icon(Icons.Default.Close, "Fermer") }
                }
            }
        }
    }
}

@Composable
private fun SleepMenu() {
    var open by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { open = true }) {
            Icon(Icons.Default.Bedtime, "Minuterie", tint = if (Player.sleepAt != 0L) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            listOf(15, 30, 45, 60, 90).forEach { m -> DropdownMenuItem(text = { Text("Dans $m min") }, onClick = { Player.setSleep(m); open = false }) }
            DropdownMenuItem(text = { Text("À la fin de l'élément en cours") }, onClick = { Player.setSleep(-1); open = false })
            if (Player.sleepAt != 0L) DropdownMenuItem(text = { Text("Arrêter la minuterie") }, onClick = { Player.setSleep(0); open = false })
        }
    }
}

@Composable
private fun SpeedMenu() {
    var open by remember { mutableStateOf(false) }
    Box {
        // En couleur quand la vitesse n'est pas normale
        val off = Player.rate != 1f
        TextButton(
            onClick = { open = true },
            colors = if (off) androidx.compose.material3.ButtonDefaults.textButtonColors(
                containerColor = MaterialTheme.colorScheme.primary, contentColor = MaterialTheme.colorScheme.onPrimary
            ) else androidx.compose.material3.ButtonDefaults.textButtonColors()
        ) { Text(Player.rate.toString().removeSuffix(".0").replace('.', ',') + "×", fontWeight = FontWeight.Bold) }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            listOf(0.5f, 0.75f, 1f, 1.25f, 1.5f, 1.75f, 2f, 2.5f, 3f).forEach { r ->
                DropdownMenuItem(
                    text = { Text((if (r == Player.rate) "✓ " else "") + r.toString().removeSuffix(".0").replace('.', ',') + "×" + if (r == 1f) " (normale)" else "") },
                    onClick = { Player.changeRate(r); open = false }
                )
            }
        }
    }
}

/** Icône de mise à jour : pastille quand une nouvelle version existe. */
object UpdateUi { var open by mutableStateOf(false); var checking by mutableStateOf(false) }

@Composable
fun UpdateButton() {
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    Box {
        IconButton(onClick = {
            if (Updater.available != null) UpdateUi.open = true
            else scope.launch {
                UpdateUi.checking = true
                val u = runCatching { Updater.check() }.getOrNull()
                UpdateUi.checking = false
                if (u != null) UpdateUi.open = true else Player.message = "Tu as la dernière version (${BuildInfo.VERSION})"
            }
        }) {
            Icon(Icons.Default.SystemUpdate, "Mise à jour",
                tint = if (Updater.available != null) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (Updater.available != null) Box(Modifier.align(Alignment.TopEnd).padding(10.dp).size(9.dp).clip(CircleShape).background(Color(0xFFE53935)))
    }
}

@Composable
fun UpdateDialog() {
    val u = Updater.available
    val st = Updater.status
    if (st != null) {
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { if (Updater.progress !in 0f..0.999f) Updater.clearStatus() },
            title = { Text("Mise à jour") },
            text = {
                Column {
                    Text(st)
                    if (Updater.progress in 0f..0.999f) androidx.compose.material3.LinearProgressIndicator(
                        progress = { Updater.progress }, modifier = Modifier.fillMaxWidth().padding(top = 12.dp))
                }
            },
            confirmButton = { TextButton({ Updater.clearStatus() }, enabled = Updater.progress !in 0f..0.999f) { Text("OK") } }
        )
        return
    }
    if (!UpdateUi.open || u == null) return
    androidx.compose.material3.AlertDialog(
        onDismissRequest = { UpdateUi.open = false },
        title = { Text("Nouvelle version : ${u.number}") },
        text = {
            Text("Tu as la version ${Updater.current}. La nouvelle version (${u.size / 1_000_000} Mo) va se télécharger, " +
                "puis l'installateur s'ouvrira. Tes données sont gardées.")
        },
        confirmButton = { androidx.compose.material3.Button(onClick = { UpdateUi.open = false; Updater.install(u) }) { Text("Installer") } },
        dismissButton = { TextButton({ UpdateUi.open = false }) { Text("Plus tard") } }
    )
}

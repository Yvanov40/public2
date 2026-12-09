package fr.wire

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ContextMenuArea
import androidx.compose.foundation.ContextMenuItem
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Thème sombre construit à partir de la couleur de l'utilisateur. */
fun wireScheme(seed: Color): ColorScheme = darkColorScheme(
    primary = lerp(seed, Color.White, 0.45f),
    onPrimary = lerp(seed, Color.Black, 0.65f),
    primaryContainer = lerp(seed, Color.Black, 0.3f),
    onPrimaryContainer = lerp(seed, Color.White, 0.82f),
    secondaryContainer = lerp(Color(0xFF2A2A2C), seed, 0.22f),
    onSecondaryContainer = lerp(Color.White, seed, 0.12f),
    background = Color(0xFF0E0E0F),
    surface = Color(0xFF0E0E0F),
    surfaceVariant = Color(0xFF232325),
    onSurfaceVariant = Color(0xFFC9C4C3),
    surfaceContainer = lerp(Color(0xFF161618), seed, 0.04f),
    surfaceContainerHigh = lerp(Color(0xFF1E1E20), seed, 0.05f),
    surfaceContainerHighest = lerp(Color(0xFF28282B), seed, 0.06f)
)

/** Pastille ronde : la photo ou l'émoji de l'utilisateur, sur sa couleur. */
@Composable
fun Avatar(p: Profile, size: Dp, ring: Boolean = false) {
    val seed = Profiles.seed(p)
    val photo = if (Profiles.isPhoto(p.icon)) Profiles.photo(p) else null
    var m = Modifier.size(size).clip(CircleShape).background(lerp(seed, Color.Black, 0.35f))
    if (ring) m = Modifier.size(size).border(2.dp, lerp(seed, Color.White, 0.45f), CircleShape).padding(3.dp)
        .clip(CircleShape).background(lerp(seed, Color.Black, 0.35f))
    Box(m, contentAlignment = Alignment.Center) {
        if (photo != null) Image(photo, p.name, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        else Text(if (Profiles.isPhoto(p.icon)) "🎧" else p.icon, fontSize = (size.value * 0.5f).sp, textAlign = TextAlign.Center)
    }
}

private fun Modifier.fillMaxSize() = this.then(Modifier.size(1000.dp))

object ProfileUi {
    var picker by mutableStateOf(false)
    var editing by mutableStateOf<Profile?>(null)
}

/** Bouton de la barre du haut : l'utilisateur actif, qui ouvre « Qui écoute ? ». */
@Composable
fun ProfileButton() {
    val v = Profiles.version
    val p = remember(v) { Profiles.current() }
    // Petit « bonjour » quand on change d'utilisateur
    var greet by remember { mutableStateOf(false) }
    LaunchedEffect(v) { greet = true; kotlinx.coroutines.delay(260); greet = false }
    val sc by animateFloatAsState(if (greet) 1.18f else 1f, tween(260))
    Box(Modifier.scale(sc).clip(CircleShape).clickable { ProfileUi.picker = true }.padding(2.dp)) {
        Avatar(p, 38.dp, ring = true)
    }
}

@OptIn(ExperimentalLayoutApi::class, ExperimentalFoundationApi::class)
@Composable
fun ProfileDialogs() {
    val v = Profiles.version
    if (ProfileUi.picker) {
        val list = remember(v) { Profiles.list() }
        AlertDialog(
            onDismissRequest = { ProfileUi.picker = false },
            title = { Text("Qui écoute ?") },
            text = {
                Column {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        list.forEach { p ->
                            ContextMenuArea(items = { listOf(ContextMenuItem("Modifier") { ProfileUi.picker = false; ProfileUi.editing = p }) }) {
                                Column(
                                    Modifier.width(96.dp).clip(MaterialTheme.shapes.medium)
                                        .clickable { ProfileUi.picker = false; Profiles.switchTo(p.id); Nav.go(Screen.Home, root = true) }
                                        .padding(8.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally
                                ) {
                                    Avatar(p, 64.dp, ring = p.id == Profiles.active)
                                    Spacer(Modifier.height(6.dp))
                                    Text(p.name, maxLines = 1, overflow = TextOverflow.Ellipsis,
                                        fontWeight = if (p.id == Profiles.active) FontWeight.Bold else FontWeight.Normal)
                                }
                            }
                        }
                        Column(
                            Modifier.width(96.dp).clip(MaterialTheme.shapes.medium)
                                .clickable { ProfileUi.picker = false; ProfileUi.editing = Profile(Profiles.newId(), "", Profiles.emojis.random(), Profiles.colors.random().first)}
                                .padding(8.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Box(Modifier.size(64.dp).clip(CircleShape).background(MaterialTheme.colorScheme.surfaceContainerHighest), contentAlignment = Alignment.Center) {
                                Text("+", fontSize = 30.sp)
                            }
                            Spacer(Modifier.height(6.dp))
                            Text("Ajouter")
                        }
                    }
                    Spacer(Modifier.height(10.dp))
                    Text("Chacun garde ses chaînes, son historique et ses réglages. Clic droit sur un utilisateur pour le modifier.",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            },
            confirmButton = {
                Row {
                    TextButton({ ProfileUi.picker = false; ProfileUi.editing = Profiles.current() }) { Text("Modifier le mien") }
                    TextButton({ ProfileUi.picker = false }) { Text("Fermer") }
                }
            }
        )
    }
    ProfileUi.editing?.let { start -> EditProfile(start) }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun EditProfile(start: Profile) {
    val exists = remember(start.id) { Profiles.list().any { it.id == start.id } }
    var p by remember(start.id) { mutableStateOf(start) }
    val close = { ProfileUi.editing = null }
    AlertDialog(
        onDismissRequest = close,
        title = { Text(if (exists) "Modifier l'utilisateur" else "Nouvel utilisateur") },
        text = {
            Column(Modifier.width(460.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Avatar(p, 72.dp, ring = true)
                    Spacer(Modifier.width(16.dp))
                    OutlinedTextField(p.name, { p = p.copy(name = it.take(24)) }, label = { Text("Prénom") }, singleLine = true, modifier = Modifier.weight(1f))
                }
                Spacer(Modifier.height(12.dp))
                OutlinedButton({ Profiles.pickPhoto(p.id)?.let { p = p.copy(icon = it) } }) { Text("Choisir une photo…") }
                Spacer(Modifier.height(12.dp))
                Text("Ou une icône", style = MaterialTheme.typography.labelLarge)
                Spacer(Modifier.height(6.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Profiles.emojis.forEach { e ->
                        val sel = p.icon == e
                        Box(
                            Modifier.size(40.dp).clip(CircleShape)
                                .background(if (sel) MaterialTheme.colorScheme.primaryContainer else Color.Transparent)
                                .clickable { p = p.copy(icon = e) },
                            contentAlignment = Alignment.Center
                        ) { Text(e, fontSize = 20.sp) }
                    }
                }
                Spacer(Modifier.height(12.dp))
                Text("Couleur", style = MaterialTheme.typography.labelLarge)
                Spacer(Modifier.height(6.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Profiles.colors.forEach { (k, c) ->
                        val col = Color(c)
                        Box(
                            Modifier.size(30.dp).clip(CircleShape).background(col)
                                .then(if (p.color == k) Modifier.border(3.dp, Color.White, CircleShape) else Modifier)
                                .clickable { p = p.copy(color = k) }
                        )
                    }
                }
            }
        },
        confirmButton = {
            Row {
                if (exists && p.id.isNotEmpty()) TextButton({ close(); Profiles.remove(p.id) }) {
                    Text("Supprimer", color = MaterialTheme.colorScheme.error)
                }
                TextButton(close) { Text("Annuler") }
                TextButton({
                    Profiles.save(p.copy(name = p.name.trim().ifEmpty { if (p.id.isEmpty()) "Moi" else "Invité" }))
                    close()
                    if (!exists) { Profiles.switchTo(p.id); Nav.go(Screen.Home, root = true) }
                }) { Text(if (exists) "Enregistrer" else "Créer") }
            }
        }
    )
}

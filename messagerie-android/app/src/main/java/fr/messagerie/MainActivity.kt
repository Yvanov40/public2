package fr.messagerie

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.text.format.DateUtils
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Message
import androidx.compose.material.icons.automirrored.filled.Notes
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory

class MainActivity : ComponentActivity() {
    private val vue: Vue by viewModels { viewModelFactory { initializer { Vue(application) } } }

    override fun onCreate(etat: Bundle?) {
        super.onCreate(etat)
        enableEdgeToEdge()
        setContent { Theme { Appli(vue) } }
    }

    override fun onStart() {
        super.onStart()
        vue.actualiser()
    }
}

private val Clair = lightColorScheme(
    primary = Color(0xFF1F3A5F), onPrimary = Color.White,
    primaryContainer = Color(0xFFDCE6F4), onPrimaryContainer = Color(0xFF12263F),
    secondaryContainer = Color(0xFFE3E8EF), onSecondaryContainer = Color(0xFF1C2733),
    tertiary = Color(0xFFB4471F),
    background = Color(0xFFF7F8FA), surface = Color(0xFFF7F8FA), onBackground = Color(0xFF17202B), onSurface = Color(0xFF17202B),
    surfaceContainer = Color.White, surfaceContainerHigh = Color.White, surfaceContainerHighest = Color(0xFFE3E8EF),
    onSurfaceVariant = Color(0xFF525E6C), outline = Color(0xFF7A8694),
)
private val Sombre = darkColorScheme(
    primary = Color(0xFFA9C7F0), onPrimary = Color(0xFF10243C),
    primaryContainer = Color(0xFF29456A), onPrimaryContainer = Color(0xFFDCE6F4),
    secondaryContainer = Color(0xFF2B3542), onSecondaryContainer = Color(0xFFDDE4EC),
    tertiary = Color(0xFFFFA37E),
    background = Color(0xFF10151B), surface = Color(0xFF10151B), onBackground = Color(0xFFE6EAEF), onSurface = Color(0xFFE6EAEF),
    surfaceContainer = Color(0xFF1A212A), surfaceContainerHigh = Color(0xFF212A35), surfaceContainerHighest = Color(0xFF2B3542),
    onSurfaceVariant = Color(0xFFA6B1BE), outline = Color(0xFF7A8694),
)

@Composable
fun Theme(contenu: @Composable () -> Unit) =
    MaterialTheme(if (isSystemInDarkTheme()) Sombre else Clair, content = contenu)

private fun Context.ouvrir(i: Intent): Boolean = runCatching { startActivity(i) }.isSuccess
private fun Context.composer(n: String) = ouvrir(Intent(Intent.ACTION_DIAL, Uri.parse("tel:" + Uri.encode(n))))

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun Appli(vue: Vue) {
    val barre = remember { SnackbarHostState() }
    LaunchedEffect(vue.info) {
        vue.info?.let { barre.showSnackbar(it, duration = SnackbarDuration.Long); vue.info = null }
    }
    val retour = {
        vue.ecran = if (vue.ecran == Ecran.RENVOIS) Ecran.REGLAGES else Ecran.MESSAGES
    }
    BackHandler(vue.ecran != Ecran.MESSAGES) { retour() }

    Scaffold(
        snackbarHost = { SnackbarHost(barre) },
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        when (vue.ecran) {
                            Ecran.MESSAGES -> "Messagerie"
                            Ecran.CONNEXION -> "Connecter ma ligne"
                            Ecran.REGLAGES -> "Réglages"
                            Ecran.RENVOIS -> "Renvoyer mes appels"
                        },
                    )
                },
                navigationIcon = {
                    if (vue.ecran != Ecran.MESSAGES) IconButton({ retour() }) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, "Retour")
                    }
                },
                actions = {
                    if (vue.pret && vue.ecran == Ecran.MESSAGES) IconButton({ vue.pause(); vue.ecran = Ecran.REGLAGES }) {
                        Icon(Icons.Default.Settings, "Réglages")
                    }
                },
            )
        },
    ) { marges ->
        Box(Modifier.padding(marges).fillMaxSize()) {
            when (vue.ecran) {
                Ecran.MESSAGES -> if (vue.pret) Messages(vue) else Bienvenue(vue)
                Ecran.CONNEXION -> Connexion(vue)
                Ecran.REGLAGES -> EcranReglages(vue)
                Ecran.RENVOIS -> Renvois(vue)
            }
        }
    }
}

@Composable
private fun Page(contenu: @Composable ColumnScope.() -> Unit) = Column(
    Modifier.fillMaxSize().imePadding().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 12.dp),
    verticalArrangement = Arrangement.spacedBy(16.dp),
    content = contenu,
)

@Composable
private fun Discret(t: String, m: Modifier = Modifier) =
    Text(t, m, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)

@Composable
private fun Titre(t: String) = Text(t, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)

// --- Première ouverture ---

@Composable
private fun Bienvenue(vue: Vue) = Page {
    Text("Tes messages vocaux, en liste", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.SemiBold)
    Text("Quand tu ne réponds pas, l'appel part vers ta propre messagerie. Ton annonce est jouée, et le message arrive ici.")
    Discret("Il te faut une ligne téléphonique OVHcloud, qui est payante. Tu peux d'abord essayer l'appli avec des messages d'exemple.")
    Button({ vue.ecran = Ecran.CONNEXION }, Modifier.fillMaxWidth()) { Text("Connecter ma ligne OVH") }
    OutlinedButton({ vue.lancerDemo() }, Modifier.fillMaxWidth()) { Text("Essayer avec des exemples") }
}

@Composable
private fun Connexion(vue: Vue) {
    val ctx = LocalContext.current
    var a by rememberSaveable { mutableStateOf("") }
    var s by remember { mutableStateOf("") }
    var u by remember { mutableStateOf("") }
    Page {
        if (vue.choix.isNotEmpty()) {
            Titre("Quelle ligne utiliser ?")
            vue.choix.forEach { l ->
                OutlinedButton({ vue.choisir(l) }, Modifier.fillMaxWidth(), enabled = !vue.occupe) { Text(Numeros.lisible(l.numero)) }
            }
            return@Page
        }
        Titre("1. Créer les clés d'accès")
        Discret("Sur la page OVH, connecte-toi, donne un nom à l'appli et choisis la validité « Unlimited ». Les droits sont déjà remplis.")
        OutlinedButton({
            if (!ctx.ouvrir(Intent(Intent.ACTION_VIEW, Uri.parse(Ovh.CREER_CLES)))) vue.info = "Aucun navigateur trouvé"
        }, Modifier.fillMaxWidth()) { Text("Ouvrir la page OVH") }

        Titre("2. Coller les trois clés")
        Discret("Elles restent sur ce téléphone, chiffrées. Ne les donne à personne.")
        OutlinedTextField(a, { a = it }, Modifier.fillMaxWidth(), label = { Text("Application Key") }, singleLine = true)
        val cache = KeyboardOptions(keyboardType = KeyboardType.Password)
        OutlinedTextField(s, { s = it }, Modifier.fillMaxWidth(), label = { Text("Application Secret") }, singleLine = true,
            visualTransformation = PasswordVisualTransformation(), keyboardOptions = cache)
        OutlinedTextField(u, { u = it }, Modifier.fillMaxWidth(), label = { Text("Consumer Key") }, singleLine = true,
            visualTransformation = PasswordVisualTransformation(), keyboardOptions = cache)
        Discret("En te connectant, l'appli règle ta ligne OVH pour que tous ses appels aillent au répondeur. N'utilise pas une ligne sur laquelle tu réponds.")
        Button({ vue.connecter(a, s, u) }, Modifier.fillMaxWidth(),
            enabled = !vue.occupe && a.isNotBlank() && s.isNotBlank() && u.isNotBlank()) {
            Text(if (vue.occupe) "Connexion…" else "Connecter")
        }
    }
}

// --- Liste ---

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun Messages(vue: Vue) {
    var aSupprimer by remember { mutableStateOf<Message?>(null) }
    var droits by remember { mutableIntStateOf(0) }
    val demande = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { droits++ }
    LaunchedEffect(Unit) {
        demande.launch(
            if (Build.VERSION.SDK_INT >= 33) arrayOf(Manifest.permission.READ_CONTACTS, Manifest.permission.POST_NOTIFICATIONS)
            else arrayOf(Manifest.permission.READ_CONTACTS),
        )
    }
    PullToRefreshBox(vue.releve, { vue.actualiser() }, Modifier.fillMaxSize()) {
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (vue.demo) item {
                Discret("Démonstration : ces messages sont inventés.", Modifier.padding(horizontal = 8.dp, vertical = 4.dp))
            }
            if (vue.messages.isEmpty() && !vue.releve) item {
                Column(Modifier.fillParentMaxWidth().padding(top = 120.dp, start = 24.dp, end = 24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("Aucun message", style = MaterialTheme.typography.titleLarge)
                    Spacer(Modifier.height(8.dp))
                    Text("Tire vers le bas pour vérifier.", textAlign = TextAlign.Center, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            items(vue.messages, key = { it.id }) { m -> Carte(vue, m, droits) { aSupprimer = m } }
        }
    }
    aSupprimer?.let { m ->
        AlertDialog(
            onDismissRequest = { aSupprimer = null },
            title = { Text("Supprimer ce message ?") },
            text = { Text("Il sera effacé pour de bon, sans retour possible.") },
            confirmButton = { TextButton({ vue.supprimer(m); aSupprimer = null }) { Text("Supprimer", color = MaterialTheme.colorScheme.error) } },
            dismissButton = { TextButton({ aSupprimer = null }) { Text("Garder") } },
        )
    }
}

private fun quand(ctx: Context, t: Long): String =
    DateUtils.getRelativeDateTimeString(ctx, t, DateUtils.MINUTE_IN_MILLIS, DateUtils.DAY_IN_MILLIS * 2, DateUtils.FORMAT_ABBREV_ALL).toString()

@Composable
private fun Carte(vue: Vue, m: Message, droits: Int, supprimer: () -> Unit) {
    val ctx = LocalContext.current
    val ouvert = vue.ouvert == m.id
    val nouveau = "${m.id}" !in vue.ecoutes
    val nom = remember(m.appelant, droits) { nomAppelant(ctx, m.appelant) }
    Surface(color = MaterialTheme.colorScheme.surfaceContainer, shape = MaterialTheme.shapes.large) {
        Column {
            Row(
                Modifier.fillMaxWidth().clickable { vue.ouvrir(m) }.padding(16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(nom, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        fontWeight = if (nouveau) FontWeight.Bold else FontWeight.Normal)
                    Discret(quand(ctx, m.date))
                }
                if (nouveau) {
                    Text("Nouveau", color = MaterialTheme.colorScheme.tertiary, style = MaterialTheme.typography.labelLarge)
                    Spacer(Modifier.width(6.dp))
                    Box(Modifier.size(8.dp).clip(CircleShape).background(MaterialTheme.colorScheme.tertiary))
                    Spacer(Modifier.width(12.dp))
                }
                Discret(minutes(m.duree))
            }
            AnimatedVisibility(ouvert) { Lecteur(vue, m, supprimer) }
        }
    }
}

@Composable
private fun Lecteur(vue: Vue, m: Message, supprimer: () -> Unit) {
    val ctx = LocalContext.current
    Column(Modifier.padding(start = 12.dp, end = 12.dp, bottom = 12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            FilledIconButton({ vue.lirePause() }, enabled = !vue.charge && vue.dureeLue > 0) {
                if (vue.charge) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                else Icon(if (vue.lecture) Icons.Default.Pause else Icons.Default.PlayArrow, if (vue.lecture) "Pause" else "Écouter")
            }
            Slider(vue.position, vue::aller, Modifier.weight(1f).padding(horizontal = 8.dp), enabled = vue.dureeLue > 0)
            Discret(minutes((vue.position * vue.dureeLue / 1000).toInt()))
        }
        vue.textes[m.id]?.let { Text(it, Modifier.padding(horizontal = 4.dp, vertical = 8.dp)) }
        Row(Modifier.fillMaxWidth().padding(top = 4.dp), horizontalArrangement = Arrangement.SpaceBetween) {
            val joignable = m.appelant.isNotEmpty()
            Action(Icons.Default.Call, "Rappeler", joignable) { vue.pause(); ctx.composer(m.appelant) }
            Action(Icons.AutoMirrored.Filled.Message, "SMS", joignable) {
                ctx.ouvrir(Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:" + Uri.encode(m.appelant))))
            }
            Action(Icons.AutoMirrored.Filled.Notes, "Texte", !vue.occupe && vue.textes[m.id] == null) { vue.transcrire(m) }
            if (vue.hautParleur) Action(Icons.AutoMirrored.Filled.VolumeUp, "Haut-parleur", true) { vue.changerSortie() }
            else Action(Icons.Default.Hearing, "À l'oreille", true) { vue.changerSortie() }
            Action(Icons.Default.Delete, "Supprimer", !vue.occupe, supprimer)
        }
    }
}

@Composable
private fun RowScope.Action(icone: ImageVector, nom: String, actif: Boolean, clic: () -> Unit) {
    val c = if (actif) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface.copy(alpha = .38f)
    Column(
        Modifier.weight(1f).clip(MaterialTheme.shapes.medium).clickable(actif, onClick = clic).padding(vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(icone, null, tint = c)
        Text(nom, color = c, style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

// --- Réglages ---

@Composable
private fun EcranReglages(vue: Vue) {
    val ctx = LocalContext.current
    var texte by rememberSaveable { mutableStateOf("Bonjour, je ne peux pas répondre pour le moment. Laissez-moi un message après le bip, je vous rappellerai.") }
    var quitter by remember { mutableStateOf(false) }
    val micro = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        if (it) vue.enregistrer() else vue.info = "Autorise le micro pour enregistrer ton annonce."
    }
    Page {
        Titre("Mon annonce")
        Discret("Enregistre-la avec ta voix (1 minute au plus), ou fais lire un texte par le téléphone.")
        Button({ if (vue.enregistre) vue.enregistrer() else micro.launch(Manifest.permission.RECORD_AUDIO) }, Modifier.fillMaxWidth(), enabled = !vue.occupe) {
            Icon(if (vue.enregistre) Icons.Default.Stop else Icons.Default.Mic, null)
            Spacer(Modifier.width(8.dp))
            Text(if (vue.enregistre) "Arrêter l'enregistrement" else "Enregistrer ma voix")
        }
        OutlinedTextField(texte, { texte = it }, Modifier.fillMaxWidth(), label = { Text("Texte à lire") }, minLines = 2)
        OutlinedButton({ vue.annonceDepuisTexte(texte) }, Modifier.fillMaxWidth(), enabled = !vue.occupe && !vue.enregistre && texte.isNotBlank()) {
            Text("Créer l'annonce avec ce texte")
        }
        if (vue.annonce != null) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton({ vue.ecouterAnnonce() }, Modifier.weight(1f)) { Text("Écouter") }
            Button({ vue.envoyerAnnonce() }, Modifier.weight(1f), enabled = !vue.occupe) { Text(if (vue.occupe) "Envoi…" else "Utiliser") }
        }
        HorizontalDivider()
        Titre("Renvoi des appels")
        Discret("À faire une fois pour chaque carte SIM.")
        OutlinedButton({ vue.ecran = Ecran.RENVOIS }, Modifier.fillMaxWidth()) { Text("Régler RED et B&You") }
        HorizontalDivider()
        Titre("Notifications")
        Discret("L'appli cherche les nouveaux messages toutes les 15 minutes environ. Sur Xiaomi et Poco, active « Démarrage automatique » et choisis « Aucune restriction » pour la batterie, sinon le téléphone bloque cette recherche.")
        OutlinedButton({
            ctx.ouvrir(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", ctx.packageName, null)))
        }, Modifier.fillMaxWidth()) { Text("Ouvrir les réglages de l'appli") }
        HorizontalDivider()
        vue.ligne?.let { Discret("Ligne OVH : ${Numeros.lisible(it.numero)}") }
        TextButton({ quitter = true }) { Text(if (vue.demo) "Quitter la démonstration" else "Déconnecter la ligne", color = MaterialTheme.colorScheme.error) }
    }
    if (quitter) AlertDialog(
        onDismissRequest = { quitter = false },
        title = { Text(if (vue.demo) "Quitter la démonstration ?" else "Déconnecter la ligne ?") },
        text = {
            Text(
                if (vue.demo) "Tu pourras ensuite connecter ta ligne OVH."
                else "Les clés sont effacées du téléphone. Les messages restent chez OVH et tes appels y sont toujours renvoyés : pense à rétablir tes renvois avant.",
            )
        },
        confirmButton = { TextButton({ quitter = false; vue.deconnecter() }) { Text(if (vue.demo) "Quitter" else "Déconnecter") } },
        dismissButton = { TextButton({ quitter = false }) { Text("Annuler") } },
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun Renvois(vue: Vue) {
    val ctx = LocalContext.current
    val sims = listOf("RED", "B&You")
    var sim by rememberSaveable { mutableIntStateOf(0) }
    var ancienne by remember(sim) { mutableStateOf(vue.reglages.ancienne(sims[sim])) }
    val composer = { code: String ->
        // Copié aussi, au cas où l'appli Téléphone n'afficherait pas le code
        ctx.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("code", code))
        if (!ctx.composer(code)) vue.info = "Code copié : colle-le dans l'appli Téléphone."
    }
    Page {
        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
            sims.forEachIndexed { i, n -> SegmentedButton(sim == i, { sim = i }, SegmentedButtonDefaults.itemShape(i, sims.size)) { Text(n) } }
        }
        Discret("Chaque bouton prépare un code dans l'appli Téléphone. Lance l'appel avec la carte SIM ${sims[sim]}, et attends la confirmation.")

        Titre("1. Noter le numéro actuel")
        Discret("Le téléphone affiche le numéro de la messagerie ${sims[sim]}. Recopie-le ici : il servira à revenir en arrière.")
        OutlinedButton({ composer(Renvoi.SANS_REPONSE.verifier) }, Modifier.fillMaxWidth()) { Text("Afficher le numéro actuel") }
        OutlinedTextField(ancienne, { ancienne = it; vue.reglages.ancienne(sims[sim], it) }, Modifier.fillMaxWidth(),
            label = { Text("Ancienne messagerie ${sims[sim]}") }, singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone))

        Titre("2. Renvoyer vers ma messagerie")
        val ligne = vue.ligne
        if (ligne == null) Discret("Connecte d'abord ta ligne OVH : la démonstration n'a pas de numéro.")
        else {
            Discret("Commence par le premier, puis appelle-toi depuis un autre téléphone. Vérifie ensuite sur ton suivi de consommation si ${sims[sim]} facture le renvoi vers ${Numeros.lisible(ligne.numero)}.")
            Renvoi.entries.forEach { r -> OutlinedButton({ composer(r.activer(ligne.numero)) }, Modifier.fillMaxWidth()) { Text(r.titre, textAlign = TextAlign.Center) } }
        }

        Titre("Revenir à la messagerie ${sims[sim]}")
        val n = Numeros.international(ancienne)
        if (n.isEmpty()) Discret("Remplis d'abord le numéro de l'étape 1.")
        else Renvoi.entries.forEach { r -> TextButton({ composer(r.activer(n)) }, Modifier.fillMaxWidth()) { Text(r.titre, textAlign = TextAlign.Center) } }
    }
}

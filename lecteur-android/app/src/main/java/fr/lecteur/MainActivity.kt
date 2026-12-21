package fr.lecteur

import android.Manifest
import android.annotation.SuppressLint
import android.content.ComponentName
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.net.Uri
import android.os.Build
import android.app.RecoverableSecurityException
import android.os.Bundle
import android.provider.MediaStore
import android.util.Log
import android.util.TypedValue
import android.view.GestureDetector
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.widget.FrameLayout
import android.graphics.Typeface
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.OptIn
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.core.view.isVisible
import androidx.core.widget.TextViewCompat
import androidx.core.widget.doAfterTextChanged
import androidx.documentfile.provider.DocumentFile
import androidx.lifecycle.lifecycleScope
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import androidx.media3.ui.PlayerView
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout
import androidx.viewpager2.widget.ViewPager2
import com.google.android.material.bottomnavigation.BottomNavigationView
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.chip.Chip
import com.google.android.material.color.MaterialColors
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.progressindicator.LinearProgressIndicator
import com.google.android.material.snackbar.Snackbar
import com.google.common.util.concurrent.ListenableFuture
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import org.schabi.newpipe.extractor.InfoItem
import org.schabi.newpipe.extractor.channel.ChannelInfoItem
import org.schabi.newpipe.extractor.stream.StreamInfoItem
import kotlin.math.abs

@OptIn(UnstableApi::class)
class MainActivity : AppCompatActivity() {

    private class FileEntry(val doc: DocumentFile, val name: String, val dir: Boolean, val type: String?)

    private class ChannelPage(val page: Int, var chan: Chan) {
        var subs: String? = null
        var videos: List<Vid>? = null
        var error: String? = null
        /** Page suivante de l'onglet Vidéos (null : tout est chargé). */
        var more: Yt.More? = null
        var loadingMore = false
        var moreError = false
    }

    private class Opt(val icon: Int, val label: String, val run: () -> Unit)

    private lateinit var root: View
    private lateinit var player: ExoPlayer
    private lateinit var playerView: PlayerView
    private lateinit var nowPanel: View
    private lateinit var nowTitle: TextView
    private lateinit var nowSub: TextView
    private lateinit var chipDownload: Chip
    private lateinit var chipChannel: Chip
    private lateinit var searchBar: View
    private lateinit var query: EditText
    private lateinit var clearBtn: ImageButton
    private lateinit var loading: LinearProgressIndicator
    private lateinit var pager: ViewPager2
    private lateinit var miniPlayer: View
    private lateinit var miniThumb: ImageView
    private lateinit var miniTitle: TextView
    private lateinit var miniSub: TextView
    private lateinit var miniPlay: ImageButton
    private lateinit var bottomNav: BottomNavigationView

    private val adapters = Array(PAGES) { RowAdapter() }
    private val lists = arrayOfNulls<RecyclerView>(PAGES)
    private val refreshers = arrayOfNulls<SwipeRefreshLayout>(PAGES)
    private val navIds = intArrayOf(R.id.nav_home, R.id.nav_offline)

    /** Bulle choisie sur l'Accueil : all, music, videos, podcasts. */
    private var homeFilter = "all"
    private var settingsOpen = false
    private var searchOpen = false
    private var bubbleKey = ""

    // ——— Musique ———
    private sealed class MPage {
        class AlbumP(var album: Music.Album) : MPage() { var tracks: List<Track>? = null; var error: String? = null }
        class ArtistP(var artist: Music.Artist) : MPage() {
            var songs: List<Track>? = null; var albums: List<Music.Album>? = null; var error: String? = null
        }
        class PlaylistP(val id: String) : MPage()
        class GenreP(val genre: Music.Genre) : MPage() { var playlists: List<Music.Album>? = null; var error: String? = null }
        object Genres : MPage()
        class Recap(val month: String) : MPage()
        object Liked : MPage()
        object Recent : MPage()
        class LocalAlbumP(val album: Music.LocalAlbum) : MPage()
        class LocalArtistP(val name: String) : MPage()
        object LocalAll : MPage()
        object LocalArtists : MPage()
        object LocalAlbums : MPage()
    }

    private val musicStack = ArrayList<MPage>()
    private var musicQuery: String? = null
    private var musicResult: Music.SearchResult? = null
    private var musicJob: Job? = null
    private var localMusic: List<Track>? = null
    private var localMusicJob: Job? = null

    private var controllerFuture: ListenableFuture<MediaController>? = null
    private var loadJob: Job? = null
    private var loadingCount = 0
    private var fullscreen = false

    private var searchQuery: String? = null
    private var searchResults: List<InfoItem> = emptyList()
    private var feed: List<Vid>? = null
    private var feedJob: Job? = null
    private var subsFeed: List<Vid>? = null
    private var subsFeedTime = 0L
    private var subsJob: Job? = null
    private var channelPage: ChannelPage? = null
    private var channelJob: Job? = null

    // Podcasts
    private class PodPage(val page: Int, var podcast: Podcast) {
        var episodes: List<Episode>? = null
        var error: String? = null
    }
    private var podPage: PodPage? = null

    /** Sélection multiple (appui long) : épisodes ou fichiers de la bibliothèque. */
    private class Sel(val episodes: Boolean, val universe: List<Any>) {
        val keys = LinkedHashSet<String>()
        val items = LinkedHashMap<String, Any>()
        var last = -1
    }
    private var sel: Sel? = null
    private var podJob: Job? = null
    private var podResults: List<Podcast> = emptyList()
    private var podFeed: List<Episode>? = null
    private var podFeedTime = 0L
    private var podFeedJob: Job? = null
    private var subsMode = "yt"
    private var podQuery: String? = null
    private var podResults2: List<Podcast>? = null
    private var podSearchJob: Job? = null
    private val folderStack = ArrayList<Pair<DocumentFile, String>>()
    private var folderFiles: List<FileEntry>? = null
    private var folderJob: Job? = null
    private var pendingDownload: Triple<String, Boolean, String?>? = null
    private var localFiles: List<LocalMedia.Item>? = null
    private var scanJob: Job? = null
    private var pendingDelete: OffItem? = null
    private val ui = android.os.Handler(android.os.Looper.getMainLooper())
    private val ticker = object : Runnable {
        override fun run() {
            updateChips()
            if (Playback.sleepAt > 0) ui.postDelayed(this, 30_000)
        }
    }

    private val importLauncher = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) lifecycleScope.launch {
            busy(true)
            try {
                val r = withContext(Dispatchers.IO) { Backup.importSubscriptions(applicationContext, uri) }
                snack("Importé : ${r.podcasts.size} podcasts, ${r.channels.size} chaînes")
                podFeed = null
                subsFeed = null
                renderAll()
                // Récupère les pochettes des podcasts importés
                withContext(Dispatchers.IO) {
                    r.podcasts.forEach { p ->
                        runCatching { Pod.feed(p.feedUrl).first }.getOrNull()?.let { info ->
                            Store.subscribePodcast(info.copy(feedUrl = p.feedUrl))
                        }
                    }
                }
                renderAll()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                snack("Import impossible : ${e.message}")
            } finally {
                busy(false)
            }
        }
    }
    private val backupLauncher = registerForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) try {
            Backup.export(this, uri)
            snack("Sauvegarde enregistrée")
        } catch (e: Exception) {
            snack("Sauvegarde impossible : ${e.message}")
        }
    }
    private val restoreLauncher = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) MaterialAlertDialogBuilder(this)
            .setTitle("Restaurer ?")
            .setMessage("Abonnements, historique, positions de lecture et réglages actuels seront remplacés.")
            .setPositiveButton("Restaurer") { _, _ ->
                try {
                    Backup.restore(this, uri)
                    Settings.applyNightMode()
                    recreate()
                } catch (e: Exception) {
                    snack("Restauration impossible : ${e.message}")
                }
            }
            .setNegativeButton("Annuler", null)
            .show()
    }
    private val opmlLauncher = registerForActivityResult(ActivityResultContracts.CreateDocument("text/x-opml")) { uri ->
        if (uri != null) try {
            Backup.exportOpml(this, uri)
            snack("${Store.podcasts().size} podcasts exportés")
        } catch (e: Exception) {
            snack("Export impossible : ${e.message}")
        }
    }

    /** Un fichier de Music/Lecteur ou Movies/Lecteur, avec les infos YouTube si on les connaît. */
    private class OffItem(
        val uri: Uri, val title: String, val uploader: String?, val thumb: String?,
        val video: Boolean, val path: String, val storeUri: String?,
        val podcast: Boolean = false, val added: Long = 0
    )

    /** Filtre de la Bibliothèque : all, video, audio, podcast, folders */
    private var libFilter = "all"

    private val mediaPerm = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        localMusic = null
        render(MUSIC)
        rescanLocal()
    }
    private val deleteLauncher =
        registerForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { res ->
            val item = pendingDelete
            pendingDelete = null
            if (res.resultCode == RESULT_OK && item != null) {
                if (Build.VERSION.SDK_INT == 29) {
                    try { contentResolver.delete(item.uri, null, null) } catch (_: Exception) {}
                }
                item.storeUri?.let { Store.removeDownload(it) }
            }
            rescanLocal()
        }

    private val openFile = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) playSingleLocal(uri)
    }
    private val openTree = registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            try {
                contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            } catch (_: SecurityException) {
            }
            Store.addFolder(uri.toString())
            render(OFFLINE)
        }
    }
    /** Photo d'utilisateur : la fenêtre d'édition attend le résultat. */
    private var onProfilePhoto: ((Boolean) -> Unit)? = null
    private val profilePhotoPick = registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        val cb = onProfilePhoto ?: return@registerForActivityResult
        if (uri == null) return@registerForActivityResult
        lifecycleScope.launch {
            val ok = withContext(Dispatchers.IO) { Profiles.importPhoto(this@MainActivity, uri) }
            if (!ok) snack("Impossible de lire cette image")
            cb(ok)
        }
    }

    private val voiceLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { res ->
        val said = res.data?.getStringArrayListExtra(android.speech.RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()
        if (res.resultCode != RESULT_OK || said.isNullOrBlank()) return@registerForActivityResult
        query.setText(said)
        query.setSelection(said.length)
        submit()
    }

    private fun voiceSearch() {
        val i = android.content.Intent(android.speech.RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
            .putExtra(android.speech.RecognizerIntent.EXTRA_LANGUAGE_MODEL, android.speech.RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            .putExtra(android.speech.RecognizerIntent.EXTRA_LANGUAGE, java.util.Locale.getDefault().toLanguageTag())
            .putExtra(android.speech.RecognizerIntent.EXTRA_PROMPT, "Un titre, un artiste, une vidéo, un podcast…")
        try { voiceLauncher.launch(i) } catch (_: Exception) { snack("Pas de reconnaissance vocale sur ce téléphone") }
    }

    private val notifPerm = registerForActivityResult(ActivityResultContracts.RequestPermission()) { }
    private val storagePerm = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        val p = pendingDownload
        pendingDownload = null
        if (granted && p != null) startDownload(p.first, p.second, p.third)
        else if (!granted) snack("Permission refusée : impossible d'enregistrer le fichier")
    }

    private val listener = object : Player.Listener {
        override fun onPlaybackParametersChanged(playbackParameters: androidx.media3.common.PlaybackParameters) = updateSpeedUi()

        override fun onIsPlayingChanged(isPlaying: Boolean) {
            updateMiniPlay()
            updateKeepScreenOn()
            ui.removeCallbacks(miniTick)
            if (isPlaying) ui.post(miniTick)
        }

        override fun onVideoSizeChanged(videoSize: androidx.media3.common.VideoSize) = updateChips()
        override fun onPlaybackStateChanged(state: Int) = updateMiniPlay()
        override fun onMediaMetadataChanged(m: MediaMetadata) = updateNowPlaying()
        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) = refreshUi()
        override fun onPlayerError(error: PlaybackException) {
            Log.e("Lecteur", "Erreur de lecture", error)
            // Si l'appli est déjà en train de réessayer, pas de message d'erreur
            if (Playback.recovering) return
            val why = if (error.errorCode == PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS)
                "YouTube a refusé le fichier" else "Erreur de lecture (${error.errorCodeName})"
            snack("$why. Réessaie, ou lance Réglages → Diagnostic YouTube.")
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        Ui.applyTheme(this)
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        root = findViewById(R.id.root)
        Ui.applyFont(root)
        IntroView.play(this, root)
        setupAmbient()
        playerView = findViewById(R.id.player)
        nowPanel = findViewById(R.id.nowPanel)
        nowTitle = findViewById(R.id.nowTitle)
        nowSub = findViewById(R.id.nowSub)
        chipDownload = findViewById(R.id.chipDownload)
        chipChannel = findViewById(R.id.chipChannel)
        searchBar = findViewById(R.id.searchBar)
        query = findViewById(R.id.query)
        clearBtn = findViewById(R.id.clearBtn)
        loading = findViewById(R.id.loading)
        pager = findViewById(R.id.pager)
        miniPlayer = findViewById(R.id.miniPlayer)
        miniThumb = findViewById(R.id.miniThumb)
        miniTitle = findViewById(R.id.miniTitle)
        miniSub = findViewById(R.id.miniSub)
        miniPlay = findViewById(R.id.miniPlay)
        bottomNav = findViewById(R.id.bottomNav)

        val night = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES
        WindowCompat.getInsetsController(window, window.decorView).apply {
            isAppearanceLightStatusBars = !night
            isAppearanceLightNavigationBars = !night
        }
        Ui.styleSystemBars(this, MaterialColors.getColor(root, com.google.android.material.R.attr.colorSurface), night)

        player = PlayerHolder.get(this)
        playerView.player = player
        player.addListener(listener)

        // Recherche
        query.setOnEditorActionListener { _, id, _ ->
            if (id == EditorInfo.IME_ACTION_SEARCH) { submit(); true } else false
        }
        // Recherche vocale : le micro tant que le champ est vide
        val mic = findViewById<ImageButton>(R.id.micBtn)
        mic.setOnClickListener { voiceSearch() }
        query.doAfterTextChanged {
            clearBtn.isVisible = !it.isNullOrEmpty()
            mic.isVisible = it.isNullOrEmpty()
            if (searchOpen) scheduleLive(it?.toString().orEmpty())
        }
        clearBtn.setOnClickListener { if (searchOpen) query.setText("") else clearSearch() }

        // Écrans : glisser à gauche / à droite, ou barre du bas
        pager.adapter = PagesAdapter()
        // Un seul onglet : la page des fichiers s'ouvre depuis les encarts « Sur cet appareil »
        pager.isUserInputEnabled = false
        bottomNav.isVisible = false
        pager.offscreenPageLimit = PAGES - 1
        pager.registerOnPageChangeCallback(object : ViewPager2.OnPageChangeCallback() {
            override fun onPageSelected(position: Int) {
                if (bottomNav.selectedItemId != navIds[position]) bottomNav.selectedItemId = navIds[position]
                if (settingsOpen) settingsOpen = false
                if (sel != null) { sel = null; updateSelBar() }
                if (position == 1) rescanLocal() else ensureLoads()
                showTopPill(false)
                renderAll()
            }
        })
        setupProfileButton()
        findViewById<View>(R.id.settingsBtn).setOnClickListener {
            settingsOpen = !settingsOpen
            renderAll()
            lists[pager.currentItem]?.scrollToPosition(0)
        }
        bottomNav.setOnItemSelectedListener { item ->
            val i = navIds.indexOf(item.itemId)
            if (i >= 0 && pager.currentItem != i) pager.setCurrentItem(i, true)
            true
        }
        bottomNav.setOnItemReselectedListener { item -> onReselect(navIds.indexOf(item.itemId)) }

        // Sous la vidéo
        findViewById<Chip>(R.id.chipAudio).setOnClickListener { setVideoMode(false) }
        chipDownload.setOnClickListener {
            PlayerHolder.current?.let { askDownload(it.url, it.title) }
        }
        chipChannel.setOnClickListener {
            PlayerHolder.current?.let { v ->
                v.uploaderUrl?.let { openChannel(Chan(it, v.uploader ?: "Chaîne", null)) }
            }
        }
        findViewById<Chip>(R.id.chipClose).setOnClickListener { stopPlayback() }
        findViewById<Chip>(R.id.chipSleep).setOnClickListener { sleepMenu() }
        findViewById<Chip>(R.id.chipInfo).setOnClickListener { infoSheet() }
        findViewById<Chip>(R.id.chipChapters).setOnClickListener { chaptersSheet() }
        findViewById<Chip>(R.id.chipQueue).setOnClickListener { queueSheet() }
        findViewById<Chip>(R.id.chipQuality).setOnClickListener { qualityMenu() }
        findViewById<Chip>(R.id.chipVolume).setOnClickListener { VolumeBoost.show(this) { updateChips() } }
        findViewById<Chip>(R.id.chipSpeed).setOnClickListener { v -> SpeedUi.menu(v, player) { updateSpeedUi() } }
        findViewById<View>(R.id.miniSpeed).setOnClickListener { v -> SpeedUi.menu(v, player) { updateSpeedUi() } }
        miniPlayer.setOnLongClickListener { playerMenu(); true }

        findViewById<View>(R.id.topBack).setOnClickListener { onBackPressedDispatcher.onBackPressed() }

        // Mini-lecteur
        miniPlayer.setOnClickListener {
            // Musique ou audio : écran « en cours de lecture » ; vidéo : on réaffiche l'image
            openFromMini()
        }
        findViewById<ImageButton>(R.id.miniBoost).setOnClickListener { VolumeBoost.show(this) { updateChips() } }
        findViewById<ImageButton>(R.id.miniClose).setOnClickListener { stopPlayback() }
        miniPlay.setOnClickListener {
            if (player.isPlaying) player.pause() else {
                if (player.playbackState == Player.STATE_ENDED) player.seekTo(0)
                player.play()
            }
        }
        // Appui long sur lecture : minuteur de mise en veille
        miniPlay.setOnLongClickListener { v ->
            v.performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS)
            sleepMenu(); true
        }
        setupTopPill()

        // Bulle loupe : ouvre la recherche flottante ; toucher en dehors la referme
        findViewById<View>(R.id.searchBubble).setOnClickListener { toggleSearch() }
        // Appui long sur la loupe : recherche vocale directe
        findViewById<View>(R.id.searchBubble).setOnLongClickListener {
            vibrate()
            if (!searchOpen) toggleSearch()
            voiceSearch(); true
        }
        findViewById<View>(R.id.searchOverlay).setOnClickListener { if (searchOpen) toggleSearch() }
        androidx.core.view.ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.searchOverlay)) { v, ins ->
            val bars = ins.getInsets(WindowInsetsCompat.Type.systemBars())
            val ime = ins.getInsets(WindowInsetsCompat.Type.ime())
            v.setPadding(bars.left, bars.top, bars.right, maxOf(bars.bottom, ime.bottom))
            // Clavier rangé pendant la recherche flottante → la bulle se ferme aussi
            val imeOn = ins.isVisible(WindowInsetsCompat.Type.ime())
            if (imeShown && !imeOn && searchOpen && query.text.isNullOrBlank()) v.post { if (searchOpen && query.text.isNullOrBlank()) toggleSearch() }
            imeShown = imeOn
            ins
        }

        // Mise à jour (icône en haut)
        findViewById<View>(R.id.updateBtn).setOnClickListener { checkUpdate(manual = true) }
        showUpdateDot(false)

        // Chromecast
        try {
            com.google.android.gms.cast.framework.CastButtonFactory.setUpMediaRouteButton(
                applicationContext, findViewById(R.id.castBtn)
            )
        } catch (_: Throwable) {
            findViewById<View>(R.id.castBtn).isVisible = false
        }
        findViewById<View>(R.id.castPlay).setOnClickListener { Caster.togglePlayback() }
        findViewById<View>(R.id.castStop).setOnClickListener { Caster.disconnect() }
        findViewById<View>(R.id.castBar).setOnClickListener {
            if (player.mediaItemCount > 0) startActivity(Intent(this, NowPlayingActivity::class.java))
        }
        Caster.listener = { runOnUiThread { updateCastBar() } }

        setupSwipeDown()
        setupFullscreenButtons()
        playerView.setFullscreenButtonClickListener { full ->
            requestedOrientation = if (full) ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            else ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
        }

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                val phys = pager.currentItem
                val v = currentVirtual()
                when {
                    fullscreen -> requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
                    sel != null -> selEnd()
                    searchOpen -> toggleSearch()
                    settingsOpen -> { settingsOpen = false; renderAll() }
                    podPage?.page == phys -> closePodcast()
                    channelPage?.page == phys -> closeChannel()
                    v == MUSIC && musicStack.isNotEmpty() -> popMusic()
                    v == OFFLINE && folderStack.isNotEmpty() -> leaveFolder()
                    phys == 0 && (searchQuery != null || musicQuery != null || podQuery != null) -> clearSearch()
                    phys == 0 && homeFilter != startTab() -> selectFilter(startTab(), -1)
                    phys != 0 -> pager.setCurrentItem(0, true)
                    else -> moveTaskToBack(true) // l'audio continue
                }
            }
        })

        // Relie l'écran au service : c'est lui qui maintient la lecture en arrière-plan
        controllerFuture = MediaController.Builder(
            this, SessionToken(this, ComponentName(this, PlaybackService::class.java))
        ).buildAsync()

        Playback.listener = { refreshUi() }
        Store.onChange = { rescanLocal() }
        Downloads.onChange = { render(OFFLINE) }
        refreshUi()
        renderAll()
        savedInstanceState?.getString("filter")?.let { homeFilter = it }
        // Après un changement de couleur / police : on reste dans les réglages
        if (savedInstanceState?.getBoolean("settings") == true) settingsOpen = true
        savedInstanceState?.getInt("page", -1)?.takeIf { it in 0 until PAGES }?.let {
            pager.setCurrentItem(it, false)
        }
        renderAll()
        if (savedInstanceState == null) {
            // Onglet choisi au démarrage
            if (homeFilter != startTab()) selectFilter(startTab(), 0)
            Shortcuts.publish(this)
            Alarm.schedule(this)
            handleIntent(intent)
            autoUpdateCheck()
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIntent(intent)
    }

    // ——— Image dans l'image ———
    private var inPip = false

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        if (Settings.pip && player.isPlaying && PlayerHolder.videoMode && player.mediaItemCount > 0) {
            try {
                enterPictureInPictureMode(
                    android.app.PictureInPictureParams.Builder()
                        .setAspectRatio(android.util.Rational(16, 9)).build()
                )
            } catch (_: Exception) {
            }
        }
    }

    override fun onPictureInPictureModeChanged(isInPictureInPictureMode: Boolean, newConfig: Configuration) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        inPip = isInPictureInPictureMode
        playerView.useController = !inPip
        refreshUi()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putInt("page", pager.currentItem)
        outState.putString("filter", homeFilter)
        outState.putBoolean("settings", settingsOpen)
    }

    override fun onStart() {
        super.onStart()
        Updates.resumePending(this)
        // Confirmation d'installation demandée par Android pendant que Wire était en arrière-plan
        SelfUpdate.confirm?.let { i -> SelfUpdate.confirm = null; try { startActivity(i) } catch (_: Exception) {} }
        // Retour au premier plan : la vidéo revient si on était en mode vidéo
        PlayerHolder.setVideoEnabled(player, PlayerHolder.videoMode)
        refreshUi()
        rescanLocal()
    }

    override fun onStop() {
        super.onStop()
        // Appli en arrière-plan ou écran verrouillé : audio seul, la vidéo n'est plus téléchargée
        if (!isChangingConfigurations && !inPip) PlayerHolder.setVideoEnabled(player, false)
    }

    override fun onDestroy() {
        Store.onChange = null
        Downloads.onChange = null
        Playback.listener = null
        Caster.listener = null
        ui.removeCallbacks(ticker)
        player.removeListener(listener)
        playerView.player = null
        controllerFuture?.let { MediaController.releaseFuture(it) }
        super.onDestroy()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        refreshUi()
    }

    // ——— Pages ———

    private inner class PagesAdapter : RecyclerView.Adapter<PagesAdapter.PageHolder>() {
        inner class PageHolder(v: View) : RecyclerView.ViewHolder(v) {
            val refresh: SwipeRefreshLayout = v.findViewById(R.id.refresh)
            val list: RecyclerView = v.findViewById(R.id.list)
        }

        override fun getItemCount() = PAGES

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) =
            PageHolder(LayoutInflater.from(parent.context).inflate(R.layout.page, parent, false))

        override fun onBindViewHolder(h: PageHolder, position: Int) {
            if (h.list.layoutManager == null) {
                val glm = GridLayoutManager(h.list.context, columns())
                glm.spanSizeLookup = object : GridLayoutManager.SpanSizeLookup() {
                    override fun getSpanSize(p: Int) = adapters[position].spanSize(p, glm.spanCount)
                }
                h.list.layoutManager = glm
                adapters[position].onSectionLong = { a, k, t, adj -> sectionMenu(a, k, t, adj) }
                attachPinch(h.list)
                Motion.pressSpring(h.list)
                h.list.addOnScrollListener(headerScroll)
                h.list.addItemDecoration(Sections(adapters[position]))
                rowSwipe(adapters[position]).attachToRecyclerView(h.list)
            }
            h.list.adapter = adapters[position]
            applyGrid(h.list)
            lists[position] = h.list
            refreshers[position] = h.refresh
            h.refresh.isEnabled = position == 0
            h.refresh.setOnRefreshListener { onPullRefresh(position) }
        }
    }

    /** À 1 colonne, la grille en compte 2 pour que les tuiles carrées aillent par deux. */
    // ——— Pincer / écarter deux doigts : nombre de colonnes ———

    /** Niveaux : 0 = liste, puis cartes à 1, 2, 3, 4 colonnes. */
    private fun layoutLevel() = if (!Settings.cards) 0 else Settings.columns.coerceIn(1, 4)

    private fun setLayoutLevel(level: Int) {
        val l = level.coerceIn(0, 4)
        if (l == layoutLevel()) return
        if (l == 0) Settings.layout = "list" else {
            Settings.layout = "cards"
            Settings.columns = l
        }
        relayout()
        val label = when (l) { 0 -> "Liste"; 1 -> "1 colonne"; else -> "$l colonnes" }
        Toast.makeText(this, label, Toast.LENGTH_SHORT).show()
    }

    /** Au bout de la plage (4 colonnes / liste) : on continue en changeant la taille des tuiles. */
    private fun scaleTiles(delta: Float) {
        val v = ((Settings.tileScale + delta) * 10).let { Math.round(it) / 10f }.coerceIn(0.7f, 1.4f)
        if (v == Settings.tileScale) return
        Settings.tileScale = v
        relayout()
        Toast.makeText(this, "Taille des tuiles : ${Math.round(v * 100)} %", Toast.LENGTH_SHORT).show()
    }

    private fun attachPinch(list: RecyclerView) {
        var acc = 1f
        val detector = android.view.ScaleGestureDetector(this, object : android.view.ScaleGestureDetector.SimpleOnScaleGestureListener() {
            override fun onScaleBegin(d: android.view.ScaleGestureDetector): Boolean { acc = 1f; return true }
            override fun onScale(d: android.view.ScaleGestureDetector): Boolean {
                acc *= d.scaleFactor
                when {
                    // Pincer : tuiles plus petites, plus de colonnes
                    acc < 0.75f -> { if (layoutLevel() < 4) setLayoutLevel(layoutLevel() + 1) else scaleTiles(-0.1f); acc = 1f }
                    // Écarter : tuiles plus grandes, moins de colonnes (jusqu'à la liste)
                    acc > 1.35f -> { if (layoutLevel() > 0) setLayoutLevel(layoutLevel() - 1) else scaleTiles(0.1f); acc = 1f }
                }
                return true
            }
        })
        list.addOnItemTouchListener(object : RecyclerView.OnItemTouchListener {
            override fun onInterceptTouchEvent(rv: RecyclerView, e: MotionEvent): Boolean {
                detector.onTouchEvent(e)
                if (e.pointerCount > 1) {
                    rv.parent?.requestDisallowInterceptTouchEvent(true)
                    return true
                }
                return false
            }
            override fun onTouchEvent(rv: RecyclerView, e: MotionEvent) { detector.onTouchEvent(e) }
            override fun onRequestDisallowInterceptTouchEvent(disallowIntercept: Boolean) {}
        })
    }

    private fun columns() = RowAdapter.SPAN

    private fun applyGrid(list: RecyclerView) {
        (list.layoutManager as? GridLayoutManager)?.spanCount = columns()
        val pad = if ((list.adapter as? RowAdapter)?.multiColumn() == true) (7 * resources.displayMetrics.density).toInt() else 0
        list.setPadding(pad, list.paddingTop, pad, list.paddingBottom)
    }

    // ——— Maintenir un titre de section : sa disposition à elle ———

    private var lookPop: android.widget.PopupWindow? = null

    /**
     * Petite bulle sous le titre d'une section (« Nouveautés », « Nouveaux épisodes »…) :
     * liste ou cartes sur 1 à 4 colonnes, taille des vignettes. Le choix ne vaut que pour cette section ;
     * « Comme ailleurs » la remet sur le réglage général.
     */
    private fun sectionMenu(anchor: View, key: String, title: String, adjustable: Boolean) {
        if (!anchor.isAttachedToWindow || settingsOpen) return
        val phys = pager.currentItem
        val page = blockPage(phys)
        val bKey = blockKey(title).ifEmpty { "bloc" }
        val canArrange = page != null && pageBlocks[phys]?.second?.any { it.key == bKey } == true
        if (!adjustable && !canArrange) return
        lookPop?.dismiss()
        val d = resources.displayMetrics.density
        fun c(attr: Int) = MaterialColors.getColor(root, attr)
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding((14 * d).toInt(), (12 * d).toInt(), (14 * d).toInt(), (10 * d).toInt())
            background = android.graphics.drawable.GradientDrawable().apply {
                cornerRadius = if (Ui.square) 0f else 22 * d
                setColor(c(com.google.android.material.R.attr.colorSurfaceContainerHigh))
                if (Ui.square) setStroke(d.toInt().coerceAtLeast(1), (c(com.google.android.material.R.attr.colorOnSurface) and 0xFFFFFF) or (0x55 shl 24))
            }
            elevation = 10 * d
        }
        val head = TextView(this).apply {
            text = RowAdapter.sectionKey(title)
            textSize = 13f
            setTextColor(c(com.google.android.material.R.attr.colorOnSurfaceVariant))
            setPadding((2 * d).toInt(), 0, 0, (6 * d).toInt())
        }
        box.addView(head)
        val levels = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val sizes = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = android.view.Gravity.CENTER_VERTICAL }
        val sizeLabel = TextView(this).apply {
            textSize = 13f
            setTextColor(c(com.google.android.material.R.attr.colorOnSurface))
            gravity = android.view.Gravity.CENTER
            minWidth = (64 * d).toInt()
        }
        val reset = TextView(this).apply {
            textSize = 13f
            setTextColor(c(com.google.android.material.R.attr.colorPrimary))
            setPadding((2 * d).toInt(), (8 * d).toInt(), (2 * d).toInt(), (2 * d).toInt())
        }
        fun current(): Pair<Int, Float> = Settings.sectionLook(key)
            ?: ((if (Settings.cards) Settings.columns.coerceIn(1, 4) else 0) to Settings.tileScale)
        lateinit var refresh: () -> Unit
        fun apply(l: Pair<Int, Float>?) {
            Settings.setSectionLook(key, l)
            relayout()
            refresh()
        }
        val labels = listOf("Liste", "1", "2", "3", "4")
        val chips = labels.mapIndexed { i, label ->
            com.google.android.material.chip.Chip(this).apply {
                text = label
                isCheckable = false
                chipMinHeight = 34 * d
                setEnsureMinTouchTargetSize(false)
                contentDescription = if (i == 0) "Liste" else if (i == 1) "Cartes, 1 colonne" else "Cartes, $i colonnes"
                setOnClickListener {
                    if (current().first != i) { apply(i to current().second); Fx.pop(this, 0.85f) }
                }
            }.also {
                levels.addView(it, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT)
                    .apply { marginEnd = (6 * d).toInt() })
            }
        }
        val colsNote = TextView(this).apply {
            text = "Colonnes"
            textSize = 11.5f
            setTextColor(c(com.google.android.material.R.attr.colorOnSurfaceVariant))
            setPadding((2 * d).toInt(), (2 * d).toInt(), 0, (8 * d).toInt())
        }
        fun step(label: String, delta: Float) = com.google.android.material.chip.Chip(this).apply {
            text = label
            textSize = 16f
            chipMinHeight = 34 * d
            setEnsureMinTouchTargetSize(false)
            contentDescription = if (delta < 0) "Plus petit" else "Plus grand"
            setOnClickListener {
                val (l, s) = current()
                val v = (Math.round((s + delta) * 10) / 10f).coerceIn(0.7f, 1.4f)
                if (v != s) { apply(l to v); Fx.pop(sizeLabel, 0.85f) }
            }
        }
        val minus = step("−", -0.1f)
        val plus = step("+", 0.1f)
        sizes.addView(TextView(this).apply {
            text = "Taille"
            textSize = 13f
            setTextColor(c(com.google.android.material.R.attr.colorOnSurfaceVariant))
            setPadding((2 * d).toInt(), 0, (10 * d).toInt(), 0)
        })
        sizes.addView(minus); sizes.addView(sizeLabel); sizes.addView(plus)
        refresh = {
            val (l, s) = current()
            chips.forEachIndexed { i, ch -> Ui.styleChip(ch, i == l) }
            Ui.styleChip(minus, false); Ui.styleChip(plus, false)
            sizeLabel.text = "${Math.round(s * 100)} %"
            colsNote.text = if (l == 0) "Liste · une ligne par élément" else if (l == 1) "Cartes · 1 colonne" else "Cartes · $l colonnes"
            val own = Settings.sectionLook(key) != null
            reset.text = if (own) "↺ Comme ailleurs (réglage général)" else "Suit le réglage général · ton choix ne vaudra qu'ici"
            reset.isEnabled = own
            reset.alpha = if (own) 1f else 0.6f
        }
        reset.setOnClickListener { if (Settings.sectionLook(key) != null) apply(null) }
        if (adjustable) {
            box.addView(levels)
            box.addView(colsNote)
            box.addView(sizes)
            box.addView(reset)
        }
        // Ranger la section : monter, descendre, masquer, ou tout ranger d'un coup
        var arrangeRefresh: () -> Unit = {}
        if (canArrange && page != null) {
            if (adjustable) box.addView(View(this).apply {
                setBackgroundColor((c(com.google.android.material.R.attr.colorOnSurface) and 0xFFFFFF) or (0x22 shl 24))
            }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, d.toInt().coerceAtLeast(1)).apply {
                topMargin = (8 * d).toInt(); bottomMargin = (8 * d).toInt()
            })
            val acts = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            fun visibleKeys() = pageBlocks[phys]?.second?.map { it.key }.orEmpty().filter { blockShown(page, it) }
            fun move(dir: Int) {
                val keys = pageBlocks[phys]?.second?.map { it.key }?.toMutableList() ?: return
                val vis = visibleKeys()
                val target = vis.getOrNull(vis.indexOf(bKey) + dir) ?: return
                keys.remove(bKey)
                val ti = keys.indexOf(target)
                keys.add(if (dir < 0) ti else ti + 1, bKey)
                Settings.setBlockOrder(page, keys)
                // Le titre reste sous le doigt : c'est le reste de la page qui bouge autour
                val item = generateSequence(anchor as View?) { it.parent as? View }.firstOrNull { it.parent === lists[phys] }
                val offset = item?.top ?: 0
                renderPhys(phys)
                tick()
                val pos = blockStarts[phys]?.get(bKey)
                val rv = lists[phys]
                if (pos != null && rv != null) {
                    (rv.layoutManager as? GridLayoutManager)?.scrollToPositionWithOffset(pos, offset)
                    rv.post {
                        val t = rv.findViewHolderForAdapterPosition(pos)?.itemView?.findViewById<View>(R.id.text)
                        if (t != null && t.isAttachedToWindow) lookPop?.update(t, 0, (4 * d).toInt(), -1, -1)
                    }
                }
                arrangeRefresh()
            }
            fun act(label: String, desc: String, run: () -> Unit) = com.google.android.material.chip.Chip(this).apply {
                text = label
                chipMinHeight = 34 * d
                setEnsureMinTouchTargetSize(false)
                contentDescription = desc
                setOnClickListener { run() }
                Ui.styleChip(this, false)
            }.also {
                acts.addView(it, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT)
                    .apply { marginEnd = (6 * d).toInt() })
            }
            val up = act("↑", "Monter la section") { move(-1) }
            val down = act("↓", "Descendre la section") { move(1) }
            act("Masquer", "Masquer la section") {
                lookPop?.dismiss()
                val label = RowAdapter.sectionKey(title)
                Settings.setBlockFolded(page, Settings.blockFolded(page) + bKey)
                blockSession[page]?.remove(bKey)
                renderPhys(phys)
                snack("« $label » masquée · maintiens un autre titre puis « Ranger » pour la retrouver") {
                    Settings.setBlockFolded(page, Settings.blockFolded(page) - bKey)
                    renderPhys(phys)
                }
            }
            act("Ranger…", "Choisir l'ordre et les sections affichées") { lookPop?.dismiss(); organizeSections(phys) }
            arrangeRefresh = {
                val vis = visibleKeys()
                val i = vis.indexOf(bKey)
                up.isEnabled = i > 0; up.alpha = if (i > 0) 1f else 0.35f
                down.isEnabled = i in 0 until vis.size - 1; down.alpha = if (down.isEnabled) 1f else 0.35f
            }
            box.addView(acts)
            arrangeRefresh()
        }
        refresh()
        Ui.applyFont(box)
        box.measure(
            View.MeasureSpec.makeMeasureSpec((root.width - 24 * d).toInt(), View.MeasureSpec.AT_MOST),
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
        )
        try { anchor.performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS) } catch (_: Exception) {}
        lookPop = android.widget.PopupWindow(box, ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, true).apply {
            isOutsideTouchable = true
            elevation = 10 * d
            animationStyle = android.R.style.Animation_Dialog
            setOnDismissListener { if (lookPop === this) lookPop = null }
            showAsDropDown(anchor, 0, (4 * d).toInt())
        }
        Settings.tipsSeen = Settings.tipsSeen + "section"
    }

    /** « Ranger… » : toutes les sections de la page, à cocher pour les afficher et à faire glisser pour l'ordre. */
    private fun organizeSections(phys: Int) {
        val page = blockPage(phys) ?: return
        val items = pageBlocks[phys]?.second ?: return
        val label = items.associate { it.key to it.label }
        orderDialog(
            "Sections de la page", "Coche les sections à afficher. Fais glisser ≡ pour les ranger.",
            items.map { it.key }, items.map { it.key }.filterNot { blockShown(page, it) }.toSet(), label,
            onSave = { order, hidden ->
                Settings.setBlockOrder(page, order)
                Settings.setBlockFolded(page, hidden)
                blockSession.remove(page)
                renderPhys(phys)
            },
            onDefault = {
                Settings.clearBlockOrder(page)
                Settings.setBlockFolded(page, emptySet())
                blockSession.remove(page)
                renderPhys(phys)
            }
        )
    }

    private fun onPullRefresh(phys: Int) {
        when (virtualFor(phys)) {
            ALL -> {
                feed = null
                loadSuggest(force = true)
                loadFeed()
                loadSubsFeed(force = true)
                loadPodFeed(force = true)
            }
            MUSIC -> {
                refreshers[phys]?.isRefreshing = false
                loadSuggest(force = true)
            }
            HOME -> if (searchQuery != null) {
                refresherFor(HOME)?.isRefreshing = false
                searchQuery?.let { search(it) }
            } else {
                feed = null
                loadFeed()
            }
            SUBS -> if (subsMode == "pod") loadPodFeed(force = true) else loadSubsFeed(force = true)
        }
    }

    private fun onReselect(phys: Int) {
        when {
            settingsOpen -> { settingsOpen = false; renderAll() }
            podPage?.page == phys -> closePodcast()
            channelPage?.page == phys -> closeChannel()
            phys == 0 && (searchQuery != null || musicQuery != null || podQuery != null || musicStack.isNotEmpty()) -> {
                musicStack.clear()
                musicQuery = null
                musicResult = null
                searchQuery = null
                searchResults = emptyList()
                podQuery = null
                podResults2 = null
                query.setText("")
                renderAll()
            }
            phys == 0 && homeFilter != startTab() -> selectFilter(startTab(), -1)
            phys == 1 && (folderStack.isNotEmpty() || libFilter != "all") -> {
                libFilter = "all"
                folderStack.clear()
                folderFiles = null
                renderAll()
            }
            else -> lists[phys]?.smoothScrollToPosition(0)
        }
    }

    /** La vue affichée sur un écran réel. */
    private fun virtualFor(phys: Int): Int = when {
        settingsOpen && phys == pager.currentItem -> SETTINGS
        phys == 1 -> OFFLINE
        homeFilter == "music" -> MUSIC
        homeFilter == "videos" -> HOME
        homeFilter == "podcasts" -> SUBS
        else -> ALL
    }

    /** Les vues dont dépend une vue (le « Tout » rassemble un peu de chaque). */
    private fun deps(v: Int): Set<Int> = when (v) {
        ALL -> setOf(ALL, HOME, MUSIC, SUBS)
        HOME -> setOf(HOME, SUBS)
        else -> setOf(v)
    }

    private fun currentVirtual() = virtualFor(pager.currentItem)
    private fun physOf(v: Int): Int? = (0 until PAGES).firstOrNull { v in deps(virtualFor(it)) }
    private fun listFor(v: Int): RecyclerView? = physOf(v)?.let { lists[it] }
    private fun refresherFor(v: Int): SwipeRefreshLayout? = physOf(v)?.let { refreshers[it] }

    /** Affiche une vue : choisit l'onglet et la bulle qui conviennent. */
    private fun show(v: Int) {
        settingsOpen = v == SETTINGS
        when (v) {
            OFFLINE -> pager.setCurrentItem(1, true)
            SETTINGS -> {}
            else -> {
                homeFilter = when (v) {
                    MUSIC -> "music"
                    HOME -> "videos"
                    SUBS -> if (subsMode == "pod") "podcasts" else "videos"
                    else -> "all"
                }
                if (homeFilter == "videos") subsMode = "yt"
                if (homeFilter == "podcasts") subsMode = "pod"
                pager.setCurrentItem(0, true)
            }
        }
        ensureLoads()
        if (::playerView.isInitialized) updateResumeBar(player.mediaItemCount == 0 && !fullscreen && !Caster.isCasting)
        renderAll()
    }

    private fun ensureLoads() {
        if (pager.currentItem != 0) return
        when (homeFilter) {
            "all" -> { loadSubsFeed(); loadPodFeed() }
            "videos" -> loadSubsFeed()
            "podcasts" -> loadPodFeed()
        }
    }

    private fun renderAll() {
        fixHome()
        (0 until PAGES).forEach { renderPhys(it) }
        ui.removeCallbacks(tipRunnable)
        ui.postDelayed(tipRunnable, 2600)
        // La barre « Reprendre » n'a rien à faire dans les réglages
        if (::playerView.isInitialized) updateResumeBar(player.mediaItemCount == 0 && !fullscreen && !Caster.isCasting)
    }

    /** Onglet ouvert au démarrage (ou le premier affiché). */
    private fun startTab() = if (Settings.navMode == "single") "all" else Settings.startTab.takeIf { it in filters } ?: filters.first()

    /**
     * Plus d'onglet « Tout » : hors résultats de recherche, l'accueil affiche toujours un onglet
     * (celui choisi au démarrage quand on revient d'une recherche ou d'un raccourci).
     */
    private fun fixHome() {
        if (homeFilter != "all" || searchQuery != null || musicQuery != null || podQuery != null) return
        homeFilter = startTab()
        if (homeFilter == "videos") subsMode = "yt"
        if (homeFilter == "podcasts") subsMode = "pod"
        if (::pager.isInitialized) ensureLoads()
    }

    private fun render(v: Int) {
        for (phys in 0 until PAGES) if (v in deps(virtualFor(phys))) renderPhys(phys)
        if (v == OFFLINE) updateBadge()
    }

    private fun updateBadge() {
        val n = Downloads.active()
        val badge = bottomNav.getOrCreateBadge(R.id.nav_offline)
        badge.isVisible = n > 0
        if (n > 0) badge.number = n
    }

    private fun renderPhys(phys: Int) {
        seenCache = null
        val rows = mutableListOf<Row>()
        val v = virtualFor(phys)
        val cp = channelPage
        val pp = podPage
        when {
            v == SETTINGS -> {
                settingsRows(rows)
            }
            pp != null && pp.page == phys -> podcastRows(pp, rows)
            cp != null && cp.page == phys -> channelRows(cp, rows)
            v == ALL -> allRows(rows)
            v == MUSIC -> musicRows(rows)
            v == HOME -> {
                if (searchQuery == null) {
                    quickVideos()?.let { rows += it }
                    // Raccourcis de l'appareil en haut, hors des blocs (sinon ils tombent dans « Mes chaînes »)
                    deviceRows(rows, "video")
                    quickOpenedRows(rows, setOf("channel"))
                    stripChannels(rows)
                    suggestVideos(rows)
                }
                homeRows(rows, showResume = false)
                // Les nouveautés des chaînes suivies, sous les vidéos
                if (searchQuery == null) {
                    subsMode = "yt"
                    subsRows(rows, strip = false)
                }
            }
            v == SUBS -> subsRows(rows)
            v == OFFLINE -> offlineRows(rows)
        }
        // Disposition « Rangées » : chaque section tient sur une rangée qui défile de côté
        val home = (pp == null || pp.page != phys) && (cp == null || cp.page != phys) && searchQuery == null &&
            musicQuery == null && podQuery == null && (v != MUSIC || musicStack.isEmpty()) && v != SETTINGS && v != OFFLINE
        if (home && Settings.sectionLayout == "rows") {
            val r = asRows(rows); rows.clear(); rows.addAll(r)
        }
        // Résultats de recherche : les mots cherchés ressortent en gras dans les titres
        adapters[phys].highlight = if ((pp != null && pp.page == phys) || (cp != null && cp.page == phys)) null
            else if (v == ALL || v == HOME) searchQuery else null
        adapters[phys].submit(applyBlocks(phys, rows))
        revealBlock(phys)
        // En-tête de page (titre qui apparaît, bouton ▶ flottant) remis à jour pour la nouvelle page
        if (phys == pager.currentItem) lists[phys]?.let { l -> l.post { parallax(l) } }
        val sig = pageSignature(phys)
        if (pageSig[phys] != sig) {
            pageSig[phys] = sig
            if (phys == pager.currentItem) lists[phys]?.let { cascade(it) }
        }
        if (phys == pager.currentItem) {
            updateBubbles()
            updateSearchBar()
            updateTopTitle()
            updateAmbient()
        }
    }

    // ——— Barre des blocs : une tuile par section de la page, pour l'afficher, la masquer, la ranger ———

    private class BlockInfo(val key: String, val label: String, val icon: Int)

    /** Blocs de chaque page affichée (page, tuiles), lus par la barre. */
    private val pageBlocks = HashMap<Int, Pair<String, List<BlockInfo>>>()
    /** Choix du moment (tuile enfoncée ou non), par page : prioritaire sur le réglage par défaut. */
    private val blockSession = HashMap<String, HashMap<String, Boolean>>()
    /** Première ligne de chaque bloc affiché (pour y amener la liste quand on l'ouvre). */
    private val blockStarts = HashMap<Int, Map<String, Int>>()
    private var blockToReveal: Pair<Int, String>? = null

    /** Clé de la page si elle peut se ranger en blocs (pages principales, hors recherche et sous-pages). */
    private fun blockPage(phys: Int): String? {
        if (settingsOpen || virtualFor(phys) == SETTINGS) return null
        if (podPage?.page == phys || channelPage?.page == phys) return null
        return if (phys == 0) {
            if (searchQuery != null || musicQuery != null || podQuery != null) null
            else if (homeFilter == "music" && musicStack.isNotEmpty()) null
            else "home_$homeFilter"
        } else if (folderStack.isEmpty()) "lib_$libFilter" else null
    }

    private fun blockShown(page: String, key: String) =
        blockSession[page]?.get(key) ?: (key !in Settings.blockFolded(page))

    private fun blockKey(text: String) =
        text.substringBefore(" · ").replace(Regex("\\d+"), "").trim().lowercase()

    private fun blockLabel(text: String): String {
        val t = text.substringBefore(" · ").replace(Regex("^(Tes|Mes|Ta|Ma|Ton|Mon|Tous les|Toutes les) ", RegexOption.IGNORE_CASE), "").trim()
        return t.replaceFirstChar { it.uppercase() }.let { if (it.length > 18) it.take(17).trimEnd() + "…" else it }
    }

    private fun blockIcon(key: String): Int = when {
        key == "_top" -> R.drawable.ic_all
        listOf("reprendre", "en cours").any { it in key } -> R.drawable.ic_replay_ring
        listOf("favori", "aimé").any { it in key } -> R.drawable.ic_heart
        "réveil" in key -> R.drawable.ic_timer
        listOf("épisode", "podcast", "à écouter").any { it in key } -> R.drawable.ic_podcast
        listOf("téléphone", "dossier", "fichier", "ajoutés").any { it in key } -> R.drawable.ic_folder
        listOf("chaîne", "artiste").any { it in key } -> R.drawable.ic_person
        listOf("album", "playlist").any { it in key } -> R.drawable.ic_library
        listOf("genre", "ambiance", "radio", "explorer").any { it in key } -> R.drawable.ic_radio
        listOf("recherche", "quand tu", "récemment", "récents", "mois").any { it in key } -> R.drawable.ic_timer
        listOf("nouveau", "nouveauté").any { it in key } -> R.drawable.ic_update
        listOf("vidéo", "regard").any { it in key } -> R.drawable.ic_video
        "audio" in key -> R.drawable.ic_audio
        listOf("pour toi", "d'après", "découvrir", "proposé").any { it in key } -> R.drawable.ic_heart_outline
        listOf("titre", "musique", "écout").any { it in key } -> R.drawable.ic_music
        else -> R.drawable.ic_all
    }

    /** Lignes « contenu » d'un en-tête de page sans titre (accès rapide, carrousels…). */
    private fun blockContent(r: Row) = r is Row.Quick || r is Row.Grid || r is Row.Carousel || r is Row.Avatars || r is Row.Cards ||
        r is Row.Video || r is Row.Track || r is Row.Channel || (r is Row.Entry && r.icon != R.drawable.ic_settings)

    /**
     * Découpe la page en blocs (un titre et ce qui suit), les range dans l'ordre choisi
     * et ne garde que ceux dont la tuile est enfoncée. Les lignes d'outils (filtres, personnaliser) restent.
     */
    private fun applyBlocks(phys: Int, rows: List<Row>): List<Row> {
        pageBlocks.remove(phys)
        blockStarts.remove(phys)
        val page = blockPage(phys) ?: return rows
        val fixed = mutableListOf<Row>()
        val top = mutableListOf<Row>()
        val blocks = LinkedHashMap<String, Pair<String, MutableList<Row>>>()
        var cur: MutableList<Row>? = null
        for (r in rows) {
            if (r is Row.Header) {
                var k = blockKey(r.text).ifEmpty { "bloc" }
                var n = 2
                while (k in blocks) k = blockKey(r.text) + "#" + n++
                cur = mutableListOf(r)
                blocks[k] = r.text to cur
            } else if (cur != null) cur.add(r)
            else if (blockContent(r)) top += r
            else fixed += r
        }
        // Lignes d'outils en fin de page (« Personnaliser cet écran ») : toujours là
        val footer = mutableListOf<Row>()
        blocks.values.lastOrNull()?.second?.let { last ->
            while (last.size > 1 && (last.last() as? Row.Entry)?.icon == R.drawable.ic_settings) footer.add(0, last.removeAt(last.size - 1))
        }
        val all = LinkedHashMap<String, Pair<String, List<Row>>>()
        if (top.isNotEmpty()) all["_top"] = "Raccourcis" to top
        all.putAll(blocks)
        if (all.size < 2) return rows

        // Ordre : celui choisi en glissant les tuiles ; un bloc nouveau se place après son voisin d'origine
        val natural = all.keys.toList()
        val order = Settings.blockOrder(page).filter { it in all }.toMutableList()
        natural.forEachIndexed { i, k ->
            if (k in order) return@forEachIndexed
            val prev = natural.take(i).lastOrNull { it in order }
            order.add(if (prev == null) 0 else order.indexOf(prev) + 1, k)
        }

        val out = ArrayList<Row>(fixed)
        val starts = HashMap<String, Int>()
        for (k in order) {
            if (!blockShown(page, k)) continue
            starts[k] = out.size
            out += all.getValue(k).second
        }
        if (starts.isEmpty()) out += Row.Entry(
            "Toutes les sections sont masquées", "Touche ici pour en afficher", null, R.drawable.ic_expand_more,
            onClick = { organizeSections(phys) }
        )
        out += footer
        pageBlocks[phys] = page to order.map { k ->
            BlockInfo(k, if (k == "_top") "Raccourcis" else blockLabel(all.getValue(k).first), blockIcon(k))
        }
        blockStarts[phys] = starts
        return out
    }

    /** Après l'ouverture d'un bloc : la liste glisse jusqu'à lui. */
    private fun revealBlock(phys: Int) {
        val (p, key) = blockToReveal ?: return
        if (p != phys) return
        blockToReveal = null
        val pos = blockStarts[phys]?.get(key) ?: return
        val rv = lists[phys] ?: return
        rv.post {
            val sc = object : androidx.recyclerview.widget.LinearSmoothScroller(this) {
                override fun getVerticalSnapPreference() = SNAP_TO_START
            }
            sc.targetPosition = pos
            rv.layoutManager?.startSmoothScroll(sc)
            // Arrivé au bloc : son titre fait un petit signe (léger rebond)
            if (Settings.moving) rv.postDelayed({
                rv.findViewHolderForAdapterPosition(pos)?.itemView?.findViewById<View>(R.id.text)?.let { t ->
                    t.pivotX = 0f
                    t.animate().scaleX(1.12f).scaleY(1.12f).setDuration(140).withEndAction {
                        t.animate().scaleX(1f).scaleY(1f).setDuration(260)
                            .setInterpolator(android.view.animation.OvershootInterpolator(2.5f)).start()
                    }.start()
                }
            }, 380)
        }
    }

    private var blockBarSig = ""
    private var blockDragging = false
    private val blockItems = ArrayList<BlockInfo>()
    private var blockBarAdapter: RecyclerView.Adapter<RecyclerView.ViewHolder>? = null

    private fun blockTile(ctx: android.content.Context): com.google.android.material.button.MaterialButton {
        val d = resources.displayMetrics.density
        val square = Settings.style == "sharp" || Settings.style == "magazine"
        return com.google.android.material.button.MaterialButton(ctx, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
            insetTop = 0; insetBottom = 0
            minWidth = 0; minHeight = 0; minimumWidth = 0; minimumHeight = 0
            iconSize = (18 * d).toInt()
            iconPadding = (6 * d).toInt()
            setPadding((11 * d).toInt(), 0, (13 * d).toInt(), 0)
            cornerRadius = if (square) 0 else (17 * d).toInt()
            textSize = 13f
            isAllCaps = false
            maxLines = 1
            Ui.applyFont(this)
            layoutParams = RecyclerView.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, (34 * d).toInt()).apply {
                marginEnd = (8 * d).toInt()
            }
        }
    }

    private fun styleTile(b: com.google.android.material.button.MaterialButton, info: BlockInfo, on: Boolean) {
        val d = resources.displayMetrics.density
        fun c(attr: Int) = MaterialColors.getColor(b, attr)
        val surface = c(com.google.android.material.R.attr.colorSurface)
        val primary = c(com.google.android.material.R.attr.colorPrimary)
        val onSurface = c(com.google.android.material.R.attr.colorOnSurface)
        val dark = android.graphics.Color.luminance(surface) < 0.5f
        b.text = info.label
        b.setIconResource(info.icon)
        b.contentDescription = info.label + if (on) ", affiché" else ", masqué"
        val fg = if (on) Ui.blend(onSurface, primary, if (dark) 0.2f else 0.5f) else (onSurface and 0x00FFFFFF) or (0x88 shl 24)
        b.backgroundTintList = android.content.res.ColorStateList.valueOf(
            if (on) Ui.blend(surface, primary, if (dark) 0.34f else 0.24f) else android.graphics.Color.TRANSPARENT
        )
        b.strokeColor = android.content.res.ColorStateList.valueOf(
            if (on) Ui.blend(surface, primary, if (dark) 0.42f else 0.36f) else (onSurface and 0x00FFFFFF) or (0x30 shl 24)
        )
        b.strokeWidth = d.toInt().coerceAtLeast(1)
        b.setTextColor(fg)
        b.iconTint = android.content.res.ColorStateList.valueOf(fg)
    }

    /** Affiche la barre des blocs de la page visible (masquée en plein écran, en recherche, en sélection). */
    private fun updateBlockBar() {
        val bar = findViewById<View>(R.id.blockBar) as? RecyclerView ?: return
        val phys = pager.currentItem
        val pb = pageBlocks[phys]
        // Remplacée par le menu des titres de section (maintenir un titre)
        val show = false
        bar.isVisible = show
        if (!show || pb == null || blockDragging) return
        if (blockBarAdapter == null) setupBlockBar(bar)
        val (page, items) = pb
        val sig = page + "|" + items.joinToString(",") { it.key + "=" + blockShown(page, it.key) + "/" + it.label } + "|" + Settings.style
        if (sig == blockBarSig) return
        val samePage = blockBarSig.substringBefore('|') == page
        blockBarSig = sig
        blockItems.clear(); blockItems += items
        blockBarAdapter?.notifyDataSetChanged()
        if (!samePage) bar.scrollToPosition(0)
    }

    private fun setupBlockBar(bar: RecyclerView) {
        bar.layoutManager = androidx.recyclerview.widget.LinearLayoutManager(this, RecyclerView.HORIZONTAL, false)
        bar.itemAnimator = null
        val ad = object : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
            override fun getItemCount() = blockItems.size
            override fun onCreateViewHolder(parent: ViewGroup, type: Int): RecyclerView.ViewHolder = object : RecyclerView.ViewHolder(blockTile(parent.context)) {}
            override fun onBindViewHolder(h: RecyclerView.ViewHolder, pos: Int) {
                val b = h.itemView as com.google.android.material.button.MaterialButton
                val info = blockItems[pos]
                val page = pageBlocks[pager.currentItem]?.first ?: return
                styleTile(b, info, blockShown(page, info.key))
                b.setOnClickListener { goToBlock(info.key) }
                b.setOnLongClickListener { blockMenu(page, info.key); true } // accessibilité
                b.setOnTouchListener { v, e -> holdTouch(v, h, info, e) }
            }
        }
        blockBarAdapter = ad
        bar.adapter = ad
        // Maintenir 4 s : la tuile se soulève. Relâcher sur place = réglages du bloc ; glisser = changer l'ordre.
        var moved = false
        val touch = androidx.recyclerview.widget.ItemTouchHelper(object : androidx.recyclerview.widget.ItemTouchHelper.SimpleCallback(
            androidx.recyclerview.widget.ItemTouchHelper.LEFT or androidx.recyclerview.widget.ItemTouchHelper.RIGHT, 0
        ) {
            override fun isLongPressDragEnabled() = false
            override fun onMove(rv: RecyclerView, from: RecyclerView.ViewHolder, to: RecyclerView.ViewHolder): Boolean {
                val a = from.bindingAdapterPosition
                val b = to.bindingAdapterPosition
                if (a < 0 || b < 0) return false
                java.util.Collections.swap(blockItems, a, b)
                ad.notifyItemMoved(a, b)
                if (!moved) { moved = true; hideTip() }
                tick()
                return true
            }
            override fun onSwiped(vh: RecyclerView.ViewHolder, dir: Int) {}
            override fun onSelectedChanged(vh: RecyclerView.ViewHolder?, state: Int) {
                super.onSelectedChanged(vh, state)
                if (state == androidx.recyclerview.widget.ItemTouchHelper.ACTION_STATE_DRAG && vh != null) {
                    moved = false
                    blockDragging = true
                    vibrate()
                    vh.itemView.animate().scaleX(1.12f).scaleY(1.12f).setDuration(120).start()
                    vh.itemView.translationZ = 6 * resources.displayMetrics.density
                }
            }
            override fun clearView(rv: RecyclerView, vh: RecyclerView.ViewHolder) {
                super.clearView(rv, vh)
                vh.itemView.animate().scaleX(1f).scaleY(1f).setDuration(120).start()
                vh.itemView.translationZ = 0f
                blockDragging = false
                hideTip()
                val page = pageBlocks[pager.currentItem]?.first ?: return
                if (moved) {
                    moved = false
                    Settings.setBlockOrder(page, blockItems.map { it.key })
                    ui.post { renderPhys(pager.currentItem) }
                } else {
                    val key = blockItems.getOrNull(vh.bindingAdapterPosition)?.key
                    ui.post { if (key != null) blockMenu(page, key); updateBlockBar() }
                }
            }
        })
        touch.attachToRecyclerView(bar)
        blockTouch = touch
    }

    private var blockTouch: androidx.recyclerview.widget.ItemTouchHelper? = null
    private var holdStage = 0
    private val holdSteps = ArrayList<Runnable>()

    /**
     * Appui sur une tuile : simple = aller au bloc ; maintenu 2 s = le plier ou le déplier ;
     * maintenu 4 s = la tuile se soulève (glisser pour la déplacer, relâcher pour le menu).
     * Une petite bulle au-dessus explique ce qui va se passer.
     */
    private fun holdTouch(v: View, h: RecyclerView.ViewHolder, info: BlockInfo, e: android.view.MotionEvent): Boolean {
        val page = pageBlocks[pager.currentItem]?.first ?: return false
        fun stop() { holdSteps.forEach { ui.removeCallbacks(it) }; holdSteps.clear() }
        fun later(ms: Long, r: () -> Unit) { val run = Runnable(r); holdSteps += run; ui.postDelayed(run, ms) }
        when (e.actionMasked) {
            android.view.MotionEvent.ACTION_DOWN -> {
                stop()
                holdStage = 0
                blockDragging = true // la barre ne bouge pas pendant l'appui
                v.isPressed = true
                val shown = blockShown(page, info.key)
                later(350) {
                    holdStage = 1
                    showTip(v, "Maintiens… 2 s : ${if (shown) "replier" else "déplier"} ce bloc · 4 s : menu et déplacer")
                }
                later(2000) {
                    holdStage = 2
                    tick()
                    v.animate().scaleX(1.06f).scaleY(1.06f).setDuration(150).start()
                    showTip(v, "Relâche pour ${if (shown) "replier" else "déplier"} « ${info.label} » · continue pour le menu")
                }
                later(4000) {
                    if (h.itemView.parent == null || blockTouch == null) return@later
                    holdStage = 3
                    showTip(v, "Glisse pour déplacer · relâche pour les réglages")
                    v.isPressed = false
                    blockTouch?.startDrag(h)
                }
                return true
            }
            android.view.MotionEvent.ACTION_UP, android.view.MotionEvent.ACTION_CANCEL -> {
                stop()
                if (holdStage == 3) return true // le glisser-déposer a pris la main
                v.isPressed = false
                v.animate().scaleX(1f).scaleY(1f).setDuration(120).start()
                hideTip()
                blockDragging = false
                if (e.actionMasked == android.view.MotionEvent.ACTION_UP) {
                    if (holdStage >= 2) foldBlock(info.key) else v.performClick()
                }
                holdStage = 0
                ui.post { updateBlockBar() }
                return true
            }
        }
        return true
    }

    /** Toucher une tuile : la liste glisse jusqu'au bloc (déplié pour l'occasion s'il était replié). */
    private fun goToBlock(key: String) {
        val phys = pager.currentItem
        val page = pageBlocks[phys]?.first ?: return
        tick()
        blockToReveal = phys to key
        if (!blockShown(page, key)) {
            blockSession.getOrPut(page) { HashMap() }[key] = true
            renderPhys(phys)
        } else revealBlock(phys)
    }

    /** Maintenir 2 s : plier ou déplier le bloc, et le garder ainsi les prochaines fois. */
    private fun foldBlock(key: String) {
        val phys = pager.currentItem
        val page = pageBlocks[phys]?.first ?: return
        val show = !blockShown(page, key)
        val folded = Settings.blockFolded(page)
        Settings.setBlockFolded(page, if (show) folded - key else folded + key)
        blockSession[page]?.remove(key)
        vibrate()
        if (show) blockToReveal = phys to key
        renderPhys(phys)
    }

    private var tip: android.widget.PopupWindow? = null
    private var tipText: TextView? = null

    /** Petite bulle d'explication au-dessus d'une tuile, par-dessus le reste. */
    // ——— Astuces : chaque geste caché est expliqué une fois, au bon moment ———

    private var lastTipAt = 0L
    private val tipRunnable = Runnable { maybeTip() }

    private fun maybeTip() {
        if (isFinishing || fullscreen || searchOpen || settingsOpen || sel != null || tip?.isShowing == true) return
        if (System.currentTimeMillis() - lastTipAt < 25_000) return
        val seen = Settings.tipsSeen
        val phys = pager.currentItem
        val resume = findViewById<View>(R.id.resumeBar)
        val list = lists[phys]
        val hasSwipeRow = list != null && (0 until list.childCount).any { i ->
            val pos = list.getChildAdapterPosition(list.getChildAt(i)); pos >= 0 && adapters[phys].swipeAt(pos) != null
        }
        val sectionHead = list?.let { l ->
            (0 until l.childCount).map { l.getChildAt(it) }.firstOrNull { ch ->
                val pos = l.getChildAdapterPosition(ch)
                pos >= 0 && adapters[phys].rowAt(pos) is Row.Header && ch.top > 0 && blockPage(phys) != null
            }?.findViewById<View>(R.id.text)
        }
        val candidates = listOf(
            Triple("bubbles", findViewById<View>(R.id.bubbles).takeIf { phys == 0 && it.isShown },
                "Touche à nouveau l'onglet ouvert pour revenir tout en haut · glisse vers le haut pour chercher"),
            Triple("rows", findViewById<View>(R.id.bubbles).takeIf { hasSwipeRow && it.isShown },
                "Glisse une vidéo ou un épisode vers la droite pour le lire ensuite, vers la gauche pour le marquer comme vu"),
            Triple("mini", miniPlayer.takeIf { it.isShown },
                "Glisse le lecteur vers la gauche ou la droite pour changer de titre, vers le haut pour l'ouvrir"),
            Triple("section", sectionHead?.takeIf { it.isShown },
                "Maintiens le titre d'une section pour choisir son affichage, la déplacer ou la masquer"),
            Triple("resume2", resume.takeIf { it.isShown },
                "Glisse le bandeau vers le haut pour voir toutes tes écoutes récentes · maintiens une tuile pour la masquer")
        )
        val (key, anchor, text) = candidates.firstOrNull { it.first !in seen && it.second != null } ?: return
        Settings.tipsSeen = seen + key
        lastTipAt = System.currentTimeMillis()
        showTip(anchor!!, text)
        ui.postDelayed({ hideTip() }, 7000)
    }

    private fun showTip(anchor: View, text: String) {
        if (!anchor.isAttachedToWindow) return
        val d = resources.displayMetrics.density
        val tv = tipText ?: TextView(this).apply {
            textSize = 13f
            maxWidth = (300 * d).toInt()
            setPadding((14 * d).toInt(), (9 * d).toInt(), (14 * d).toInt(), (9 * d).toInt())
            setTextColor(MaterialColors.getColor(root, com.google.android.material.R.attr.colorSurface))
            background = android.graphics.drawable.GradientDrawable().apply {
                cornerRadius = if (Settings.style == "sharp" || Settings.style == "magazine") 0f else 14 * d
                setColor(MaterialColors.getColor(root, com.google.android.material.R.attr.colorOnSurface))
            }
            elevation = 8 * d
            Ui.applyFont(this)
        }.also { tipText = it }
        tv.text = text
        tv.measure(
            View.MeasureSpec.makeMeasureSpec((300 * d).toInt(), View.MeasureSpec.AT_MOST),
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
        )
        val x = (anchor.width - tv.measuredWidth) / 2
        val y = -(anchor.height + tv.measuredHeight + (10 * d).toInt())
        val p = tip
        if (p != null && p.isShowing) {
            p.update(anchor, x, y, tv.measuredWidth, tv.measuredHeight)
        } else {
            (tv.parent as? ViewGroup)?.removeView(tv)
            tip = android.widget.PopupWindow(tv, tv.measuredWidth, tv.measuredHeight, false).apply {
                isTouchable = false
                elevation = 8 * d
                animationStyle = android.R.style.Animation_Toast
                showAsDropDown(anchor, x, y)
            }
        }
    }

    private fun hideTip() {
        tip?.dismiss()
        tip = null
    }

    /** Maintenir une tuile : réglage par défaut du bloc (déplié ou replié), affichage seul, ordre d'origine. */
    private fun blockMenu(page: String, key: String) {
        val phys = pager.currentItem
        val info = pageBlocks[phys]?.second?.firstOrNull { it.key == key } ?: return
        val keys = pageBlocks[phys]?.second?.map { it.key }.orEmpty()
        val folded = Settings.blockFolded(page)
        val opts = mutableListOf<Opt>()
        opts += Opt(R.drawable.ic_expand_more, (if (key !in folded) "✓ " else "") + "Déplié par défaut") {
            Settings.setBlockFolded(page, folded - key)
            blockSession[page]?.remove(key)
            renderPhys(phys)
        }
        opts += Opt(R.drawable.ic_close, (if (key in folded) "✓ " else "") + "Replié par défaut") {
            Settings.setBlockFolded(page, folded + key)
            blockSession[page]?.remove(key)
            renderPhys(phys)
        }
        opts += Opt(R.drawable.ic_check, "Afficher seulement ce bloc") {
            blockSession[page] = HashMap(keys.associateWith { it == key })
            blockToReveal = phys to key
            renderPhys(phys)
        }
        opts += Opt(R.drawable.ic_all, "Tout afficher") {
            blockSession[page] = HashMap(keys.associateWith { true })
            renderPhys(phys)
        }
        if (Settings.blockOrder(page).isNotEmpty()) opts += Opt(R.drawable.ic_retry, "Remettre l'ordre d'origine") {
            Settings.clearBlockOrder(page)
            renderPhys(phys)
        }
        sheet(info.label, "Toucher une icône : aller au bloc · maintenir 2 s : le plier ou le déplier · 4 s : ce menu, et glisser pour changer l'ordre.", opts)
    }

    // ——— Animations : entrée des pages, en-têtes qui défilent ———

    private val pageSig = HashMap<Int, String>()

    /** Ce qui définit « une autre page » (et pas un simple rafraîchissement). */
    private fun pageSignature(phys: Int): String = listOf(
        virtualFor(phys), settingsOpen, homeFilter, libFilter,
        podPage?.takeIf { it.page == phys }?.podcast?.feedUrl,
        channelPage?.takeIf { it.page == phys }?.chan?.url,
        if (phys == 0) musicStack.size.toString() + ":" + (musicStack.lastOrNull()?.let { it::class.java.simpleName }) else ""
    ).joinToString("|")

    /** Les lignes arrivent en cascade : fondu et petite montée, l'une après l'autre. */
    private fun cascade(rv: RecyclerView) {
        if (!Settings.moving) return
        val d = resources.displayMetrics.density
        val anim = android.view.animation.AnimationSet(true).apply {
            addAnimation(android.view.animation.AlphaAnimation(0f, 1f))
            addAnimation(android.view.animation.TranslateAnimation(0f, 0f, 22 * d, 0f))
            duration = 340
            interpolator = android.view.animation.DecelerateInterpolator(1.8f)
        }
        rv.layoutAnimation = android.view.animation.LayoutAnimationController(anim, 0.09f)
        rv.layoutAnimationListener = object : android.view.animation.Animation.AnimationListener {
            override fun onAnimationStart(a: android.view.animation.Animation?) {}
            override fun onAnimationRepeat(a: android.view.animation.Animation?) {}
            override fun onAnimationEnd(a: android.view.animation.Animation?) { rv.layoutAnimation = null }
        }
        rv.scheduleLayoutAnimation()
    }

    /**
     * Balayer une vidéo ou un épisode : vers la droite « Lire ensuite », vers la gauche « Vu / écouté ».
     * Un titre de musique : vers la droite « Lire ensuite », vers la gauche « J'aime ».
     * La ligne revient en place aussitôt (l'action s'annule depuis le bandeau du bas).
     */
    private fun rowSwipe(ad: RowAdapter) = androidx.recyclerview.widget.ItemTouchHelper(object : androidx.recyclerview.widget.ItemTouchHelper.Callback() {
        private val d = resources.displayMetrics.density
        private val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
        private val label = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { textSize = 14 * d; isFakeBoldText = true }

        override fun getMovementFlags(rv: RecyclerView, vh: RecyclerView.ViewHolder): Int {
            val p = vh.bindingAdapterPosition
            // Seulement les lignes pleine largeur (liste, ou carte seule sur sa ligne)
            val full = vh.itemView.width >= rv.width - rv.paddingLeft - rv.paddingRight - 80 * d
            if (p < 0 || ad.swipeAt(p) == null || !full || sel != null) return 0
            return makeMovementFlags(0, androidx.recyclerview.widget.ItemTouchHelper.LEFT or androidx.recyclerview.widget.ItemTouchHelper.RIGHT)
        }

        override fun onMove(rv: RecyclerView, a: RecyclerView.ViewHolder, b: RecyclerView.ViewHolder) = false
        override fun getSwipeThreshold(vh: RecyclerView.ViewHolder) = 0.35f
        override fun getSwipeEscapeVelocity(defaultValue: Float) = defaultValue * 3

        override fun onSwiped(vh: RecyclerView.ViewHolder, dir: Int) {
            val p = vh.bindingAdapterPosition
            val action = ad.swipeAt(p)
            ad.notifyItemChanged(p) // la ligne revient
            vibrate()
            // Petite gerbe du côté où l'action s'est affichée
            val v = vh.itemView
            val loc = IntArray(2); v.getLocationInWindow(loc)
            val right = dir == androidx.recyclerview.widget.ItemTouchHelper.RIGHT
            Fx.burst(v, MaterialColors.getColor(v, if (right) com.google.android.material.R.attr.colorPrimary else com.google.android.material.R.attr.colorTertiary),
                loc[0] + if (right) 48 * d else v.width - 48 * d, loc[1] + v.height / 2f)
            action?.invoke(if (dir == androidx.recyclerview.widget.ItemTouchHelper.RIGHT) 1 else -1)
        }

        override fun onChildDraw(c: android.graphics.Canvas, rv: RecyclerView, vh: RecyclerView.ViewHolder, dX: Float, dY: Float, state: Int, active: Boolean) {
            if (state == androidx.recyclerview.widget.ItemTouchHelper.ACTION_STATE_SWIPE && dX != 0f) {
                val v = vh.itemView
                val right = dX > 0
                val p = vh.bindingAdapterPosition
                val video = ad.rowAt(p) is Row.Video
                val reach = (kotlin.math.abs(dX) / (v.width * 0.35f)).coerceAtMost(1f)
                val base = MaterialColors.getColor(rv, if (right) com.google.android.material.R.attr.colorPrimaryContainer else com.google.android.material.R.attr.colorTertiaryContainer)
                val fg = MaterialColors.getColor(rv, if (right) com.google.android.material.R.attr.colorOnPrimaryContainer else com.google.android.material.R.attr.colorOnTertiaryContainer)
                paint.color = base
                paint.alpha = (110 + 145 * reach).toInt()
                val l = if (right) v.left.toFloat() else v.right + dX
                val r = if (right) v.left + dX else v.right.toFloat()
                val rad = if (Ui.square) 0f else 14 * d
                c.drawRoundRect(l, v.top + 2 * d, r, v.bottom - 2 * d, rad, rad, paint)
                val seenNow = when (val row = ad.rowAt(p)) {
                    is Row.Video -> Store.position(row.v.url) != 0L
                    is Row.Entry -> row.dim
                    else -> false
                }
                val track = ad.rowAt(p) as? Row.Track
                val text = when {
                    right -> "▶  Lire ensuite"
                    track != null -> if (track.liked) "Je n'aime plus  ♡" else "J'aime  ♥"
                    seenNow -> if (video) "Pas vue  ↺" else "Pas écouté  ↺"
                    else -> if (video) "Vue  ✓" else "Écouté  ✓"
                }
                label.color = fg
                label.alpha = (255 * reach).toInt()
                label.textAlign = if (right) android.graphics.Paint.Align.LEFT else android.graphics.Paint.Align.RIGHT
                val x = if (right) v.left + 20 * d else v.right - 20 * d
                c.drawText(text, x, (v.top + v.bottom) / 2f + 5 * d, label)
            }
            super.onChildDraw(c, rv, vh, dX, dY, state, active)
        }
    })

    private val headerScroll = object : RecyclerView.OnScrollListener() {
        override fun onScrolled(rv: RecyclerView, dx: Int, dy: Int) {
            parallax(rv)
            topPillScroll(rv, dy)
            if (dy > 0) maybeMoreChannel(rv)
        }
    }

    /**
     * Pages d'album, d'artiste, de podcast ou de chaîne : la grande image glisse plus lentement que la liste
     * et s'estompe, puis le nom de la page apparaît en haut une fois l'en-tête passé.
     */
    private fun parallax(rv: RecyclerView) {
        if (rv !== lists[pager.currentItem]) return
        val top = findViewById<TextView>(R.id.topTitle)
        val head = (rv.adapter as? RowAdapter)?.rowAt(0)
        val name = when (head) {
            is Row.MusicHeader -> head.title
            is Row.ChannelHeader -> head.c.name
            else -> null
        }
        updatePagePlay(if (head is Row.MusicHeader) head.onPlay else null, rv)
        if (name == null) {
            top.alpha = 1f
            // Le grand titre se resserre un peu quand on fait défiler, et reprend sa taille en haut
            val p = if (Settings.moving) (rv.computeVerticalScrollOffset() / (110 * resources.displayMetrics.density)).coerceIn(0f, 1f) else 0f
            top.pivotX = 0f; top.pivotY = top.height / 2f
            val sc = 1f - 0.16f * p
            top.scaleX = sc; top.scaleY = sc
            return
        }
        top.scaleX = 1f; top.scaleY = 1f
        val v = rv.layoutManager?.findViewByPosition(0)
        val h = v?.height ?: 0
        val progress = if (v == null || h == 0) 1f else (-v.top / (h * 0.75f)).coerceIn(0f, 1f)
        if (v != null) {
            val img = v.findViewById<View>(R.id.thumb) ?: v.findViewById(R.id.avatar)
            if (img != null) {
                if (Settings.moving) {
                    img.translationY = -v.top * 0.42f
                    img.alpha = 1f - progress * 0.85f
                    val sc = 1f - 0.14f * progress
                    img.scaleX = sc; img.scaleY = sc
                } else { img.translationY = 0f; img.alpha = 1f; img.scaleX = 1f; img.scaleY = 1f }
            }
        }
        if (top.text.toString() != name) top.text = name
        top.alpha = ((progress - 0.55f) / 0.45f).coerceIn(0f, 1f)
    }

    // ——— Titre d'en-tête et fond d'ambiance ———

    private fun greeting(): String {
        val h = java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY)
        return when (h) { in 5..11 -> "Bonjour"; in 12..17 -> "Bon après-midi"; else -> "Bonsoir" }
    }

    /** Grand titre en haut : salutation sur l'accueil, nom de la bulle ailleurs, rien sur une page qui a son en-tête. */
    private fun updateTopTitle() {
        val phys = pager.currentItem
        val t = findViewById<TextView>(R.id.topTitle)
        Ui.title(t, if (Settings.style == "soft") 600 else 800)
        when (Settings.style) {
            "sharp" -> { t.isAllCaps = true; t.letterSpacing = 0.08f; t.textSize = 21f }
            "magazine" -> { t.textSize = 33f; t.letterSpacing = -0.01f }
            "soft" -> t.textSize = 28f
            else -> t.textSize = 27f
        }
        val newTitle = when {
            settingsOpen -> "Réglages"
            podPage?.page == phys || channelPage?.page == phys -> ""
            phys != 0 -> when (libFilter) { "video" -> "Vidéos téléchargées"; "audio" -> "Audio téléchargé"; "podcast" -> "Épisodes téléchargés"; "folders" -> "Sur le téléphone"; else -> "Téléchargés" }
            homeFilter == "music" -> if (musicStack.isNotEmpty()) "" else "Musique"
            homeFilter == "videos" -> "Vidéos"
            homeFilter == "podcasts" -> "Podcasts"
            else -> greeting()
        }
        // Le titre de l'onglet change en montant, en fondu
        if (t.text.isNullOrEmpty() || newTitle.isEmpty()) { t.animate().cancel(); t.text = newTitle; t.alpha = 1f; t.translationY = 0f }
        else Fx.swapText(t, newTitle)
        // Flèche retour visible dès qu'on est dans une page « en profondeur »
        findViewById<View>(R.id.topBack).isVisible = canGoBack() && !searchOpen
        lists[phys]?.let { l -> l.post { parallax(l) } }
    }

    private var ambientColor = 0
    private var ambientKey: String? = "?"
    private var ambientAnim: android.animation.ValueAnimator? = null
    private val ambientGradient = android.graphics.drawable.GradientDrawable(
        android.graphics.drawable.GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(0, 0)
    )

    /** Fond d'ambiance : un dégradé en haut de l'écran, à la couleur de l'appli ou de la pochette de la page ouverte. */
    private fun setupAmbient() {
        val surface = MaterialColors.getColor(root, com.google.android.material.R.attr.colorSurface)
        val layers = android.graphics.drawable.LayerDrawable(arrayOf(android.graphics.drawable.ColorDrawable(surface), ambientGradient))
        layers.setLayerHeight(1, ((if (Settings.style == "soft") 460 else 340) * resources.displayMetrics.density).toInt())
        layers.setLayerGravity(1, android.view.Gravity.TOP)
        root.background = layers
        // Fondu du bas : la liste s'efface avant les bulles
        findViewById<View>(R.id.bottomFade).background = android.graphics.drawable.GradientDrawable(
            android.graphics.drawable.GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(surface and 0x00FFFFFF, surface)
        )
    }

    private fun applyAmbient(color: Int, animate: Boolean) {
        val surface = MaterialColors.getColor(root, com.google.android.material.R.attr.colorSurface)
        val k = Ui.ambientStrength()
        fun set(c: Int) {
            ambientColor = c
            ambientGradient.colors = intArrayOf(Ui.blend(surface, c, k), Ui.blend(surface, c, k * 0.4f), surface)
        }
        ambientAnim?.cancel()
        if (!animate || ambientColor == 0) { set(color); return }
        val from = ambientColor
        ambientAnim = android.animation.ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 350
            addUpdateListener { set(Ui.blend(from, color, it.animatedValue as Float)) }
            start()
        }
    }

    /** Pochette en cours (accueil aux couleurs de la musique), si le réglage est actif. */
    private fun nowArt(): String? =
        if (!Settings.artTint || settingsOpen || player.mediaItemCount == 0) null
        else player.mediaMetadata.artworkUri?.toString()

    private fun updateAmbient() {
        val phys = pager.currentItem
        val art: String? = when {
            settingsOpen -> null
            podPage?.page == phys -> podPage?.podcast?.artwork
            channelPage?.page == phys -> channelPage?.chan?.avatar
            phys == 0 && homeFilter == "music" -> when (val m = musicStack.lastOrNull()) {
                is MPage.AlbumP -> m.album.thumb
                is MPage.ArtistP -> m.artist.thumb
                else -> nowArt()
            }
            else -> nowArt()
        }
        val key = art ?: if (settingsOpen) "settings" else "accent"
        if (key == ambientKey) return
        ambientKey = key
        val accent = MaterialColors.getColor(root, com.google.android.material.R.attr.colorPrimary)
        if (art == null) {
            applyAmbient(if (settingsOpen) MaterialColors.getColor(root, com.google.android.material.R.attr.colorSurface) else accent, true)
            return
        }
        Thumbs.get(this, art) { bmp ->
            if (ambientKey != key) return@get
            applyAmbient(if (bmp != null) Ui.ambientOf(bmp) else accent, true)
        }
    }

    // ——— Bulles (en bas) ———

    private fun bubble(label: String, checked: Boolean, icon: Int = 0, onClick: () -> Unit): Chip {
        val d = resources.displayMetrics.density
        return Chip(this).apply {
            setChipDrawable(
                com.google.android.material.chip.ChipDrawable.createFromAttributes(
                    this@MainActivity, null, 0, com.google.android.material.R.style.Widget_Material3_Chip_Filter
                )
            )
            text = label
            isCheckable = true
            isChecked = checked
            Ui.styleChip(this, checked)
            if (icon != 0) {
                chipIcon = ContextCompat.getDrawable(this@MainActivity, icon)
                isChipIconVisible = true
                if (label.isEmpty()) {
                    textStartPadding = 0f
                    textEndPadding = 0f
                    chipEndPadding = 4 * d
                }
            }
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                .apply { marginEnd = (8 * d).toInt() }
            setOnClickListener { onClick() }
            Ui.applyFont(this)
            Ui.title(this, 500)
            textSize = 14.5f
        }
    }

    /** Onglets affichés (Réglages → Onglets), au moins un. */
    private val filters get() = Settings.tabs.ifEmpty { listOf("music", "videos", "podcasts") }
    private val allFilterIcons = listOf(
        Triple("music", "Musique", R.drawable.ic_music),
        Triple("videos", "Vidéos", R.drawable.ic_video),
        Triple("podcasts", "Podcasts", R.drawable.ic_podcast)
    )
    private val filterIcons get() =
        if (Settings.navMode == "single") listOf(Triple("all", "Accueil", R.drawable.ic_home))
        else allFilterIcons.filter { it.first in filters }

    /**
     * Bulle en logo (Tout, Musique, Vidéos, Podcasts) : rond comme la recherche,
     * un peu plus large et en couleur quand elle est choisie. Appui long : son nom.
     */
    private fun iconBubble(label: String, icon: Int, checked: Boolean, onLong: (() -> Unit)? = null, onClick: () -> Unit): View {
        val d = resources.displayMetrics.density
        val square = Settings.style == "sharp" || Settings.style == "magazine"
        return com.google.android.material.button.MaterialButton(
            this, null, com.google.android.material.R.attr.materialIconButtonFilledTonalStyle
        ).apply {
            setIconResource(icon)
            iconGravity = com.google.android.material.button.MaterialButton.ICON_GRAVITY_TEXT_START
            iconPadding = 0
            iconSize = (22 * d).toInt()
            insetTop = 0; insetBottom = 0
            minWidth = 0; minHeight = 0
            setPadding(0, 0, 0, 0)
            cornerRadius = if (square) 0 else (22 * d).toInt()
            contentDescription = label
            androidx.appcompat.widget.TooltipCompat.setTooltipText(this, label)
            fun c(attr: Int) = MaterialColors.getColor(this, attr)
            val net = Settings.style == "sharp"
            val (bg, fg) = when {
                checked && (net || Settings.style == "magazine") -> c(com.google.android.material.R.attr.colorOnSurface) to c(com.google.android.material.R.attr.colorSurface)
                checked && Settings.style == "soft" -> c(com.google.android.material.R.attr.colorPrimaryContainer) to c(com.google.android.material.R.attr.colorOnPrimaryContainer)
                checked -> c(com.google.android.material.R.attr.colorPrimary) to c(com.google.android.material.R.attr.colorOnPrimary)
                net -> android.graphics.Color.TRANSPARENT to c(com.google.android.material.R.attr.colorOnSurface)
                else -> c(com.google.android.material.R.attr.colorSurfaceContainerHigh) to c(com.google.android.material.R.attr.colorOnSurface)
            }
            backgroundTintList = android.content.res.ColorStateList.valueOf(bg)
            iconTint = android.content.res.ColorStateList.valueOf(fg)
            if (net && !checked) {
                strokeWidth = d.toInt().coerceAtLeast(1)
                strokeColor = android.content.res.ColorStateList.valueOf((c(com.google.android.material.R.attr.colorOnSurface) and 0x00FFFFFF) or (0x55 shl 24))
            }
            iconSize = (24 * d).toInt()
            cornerRadius = if (square) 0 else (24 * d).toInt()
            // Largeur adaptée à l'écran et au nombre d'onglets : tout tient, sans défilement
            val n = filterIcons.size.coerceAtLeast(1)
            val avail = resources.configuration.screenWidthDp - 56 - 24 - 1 - 16 - n * 8
            val unit = minOf(if (n <= 2) 72f else 58f, avail / (n + 0.4f)).coerceAtLeast(40f)
            val tabs = Settings.navMode == "tabs" || Settings.navMode == "single"
            val labelled = !tabs && checked && Settings.bubbleLabels
            if (tabs) {
                // Onglet classique : le logo, et son nom dessous, pour chaque onglet
                text = label
                textSize = 11.5f
                isAllCaps = false
                setTextColor(fg)
                iconGravity = com.google.android.material.button.MaterialButton.ICON_GRAVITY_TOP
                iconPadding = (1 * d).toInt()
                iconSize = (22 * d).toInt()
                setPadding((6 * d).toInt(), (5 * d).toInt(), (6 * d).toInt(), (4 * d).toInt())
                cornerRadius = if (square) 0 else (18 * d).toInt()
                Ui.applyFont(this)
            }
            if (labelled) {
                text = label
                textSize = 14f
                iconPadding = (6 * d).toInt()
                setPadding((14 * d).toInt(), 0, (16 * d).toInt(), 0)
                setTextColor(fg)
                isAllCaps = false
                Ui.applyFont(this)
            }
            layoutParams = if (tabs) LinearLayout.LayoutParams(
                ((if (n == 1) unit * 2f else unit * 1.25f) * d).toInt(), (56 * d).toInt()
            ).apply { marginStart = (3 * d).toInt(); marginEnd = (3 * d).toInt() }
            else LinearLayout.LayoutParams(
                if (labelled) ViewGroup.LayoutParams.WRAP_CONTENT else ((if (checked) unit * 1.38f else unit) * d).toInt(), (48 * d).toInt()
            ).apply { marginStart = (4 * d).toInt(); marginEnd = (4 * d).toInt() }
            setOnClickListener { onClick() }
            if (onLong != null) setOnLongClickListener { onLong(); true }
        }
    }

    /** Nouveautés pas encore vues ou écoutées (30 derniers jours), pour les chiffres sur les bulles du bas. */
    private fun newCounts(): Map<String, Int> = mapOf(
        "videos" to subsFeed.orEmpty().count { it.date > freshWindow && unseen(it) },
        "podcasts" to podFeed.orEmpty().count { it.date > freshWindow && Store.position(Pod.mediaId(it)) == 0L }
    )

    /** Petit chiffre dans le coin d'une bulle, aux couleurs de l'appli. */
    private fun countBadge(v: View, n: Int) {
        if (!v.isAttachedToWindow) return
        Fx.count(
            v, n,
            MaterialColors.getColor(v, com.google.android.material.R.attr.colorTertiary),
            MaterialColors.getColor(v, com.google.android.material.R.attr.colorOnTertiary),
            MaterialColors.getColor(v, com.google.android.material.R.attr.colorSurface)
        )
    }

    /**
     * Toucher la bulle de l'onglet déjà ouvert : on remonte (page d'artiste, de chaîne… → accueil de l'onglet),
     * puis tout en haut de la liste.
     */
    private fun tapBubble(k: String) {
        if (homeFilter != k || settingsOpen || pager.currentItem != 0) { selectFilter(k, 0); return }
        val deep = podPage?.page == 0 || channelPage?.page == 0 || musicStack.isNotEmpty() ||
            searchQuery != null || musicQuery != null || podQuery != null
        if (deep) { onReselect(0); lists[0]?.scrollToPosition(0); return }
        lists[0]?.let { l ->
            val lm = l.layoutManager as? androidx.recyclerview.widget.LinearLayoutManager
            // De loin : on saute près du haut, puis on finit en douceur
            if ((lm?.findFirstVisibleItemPosition() ?: 0) > 12) l.scrollToPosition(8)
            l.smoothScrollToPosition(0)
        }
    }

    /** Change de bulle sur l'Accueil. dir : 1 = vient de la droite (glissé vers la gauche), -1 = de la gauche, 0 = fondu. */
    private fun selectFilter(k: String, dir: Int) {
        settingsOpen = false
        homeFilter = k
        updateResumeBar(player.mediaItemCount == 0 && !fullscreen && !Caster.isCasting)
        if (k == "videos") subsMode = "yt"
        if (k == "podcasts") subsMode = "pod"
        ensureLoads()
        renderAll()
        lists[0]?.scrollToPosition(0)
        lists[0]?.let { l ->
            l.animate().cancel()
            l.alpha = 0f
            l.translationX = dir * 48 * resources.displayMetrics.density
            l.animate().alpha(1f).translationX(0f).setDuration(200).start()
        }
    }

    /** Le toucher commence-t-il sur quelque chose qui défile déjà de côté (carrousel, curseur, vidéo, bandeau) ? */
    private fun startsOnSideScroller(x: Float, y: Float): Boolean {
        fun walk(v: View): Boolean {
            if (!v.isShown) return false
            val r = android.graphics.Rect()
            if (!v.getGlobalVisibleRect(r) || !r.contains(x.toInt(), y.toInt())) return false
            if (v === playerView || v === miniPlayer) return true
            if (v is com.google.android.material.slider.Slider || v is android.widget.SeekBar) return true
            if (v !is ViewPager2 && (v.canScrollHorizontally(1) || v.canScrollHorizontally(-1))) {
                // La liste verticale principale ne compte pas, seulement ce qui défile de côté
                if (v !is RecyclerView || (v.layoutManager?.canScrollHorizontally() == true)) return true
            }
            if (v is android.view.ViewGroup) for (i in 0 until v.childCount) if (walk(v.getChildAt(i))) return true
            return false
        }
        return walk(window.decorView)
    }

    private var swipeBlocked = false
    private val filterSwipe by lazy {
        val d = resources.displayMetrics.density
        GestureDetector(this, object : GestureDetector.SimpleOnGestureListener() {
            override fun onDown(e: MotionEvent): Boolean {
                swipeBlocked = Settings.navMode == "single" || pager.currentItem != 0 || canGoBack() || searchOpen || startsOnSideScroller(e.rawX, e.rawY) ||
                    startsOnSwipeRow(e.rawX, e.rawY)
                return false
            }
            override fun onFling(e1: MotionEvent?, e2: MotionEvent, vx: Float, vy: Float): Boolean {
                // Glisser vers le haut depuis les bulles du bas : la recherche s'ouvre
                if (e1 != null && !searchOpen && e2.y - e1.y < -60 * d && abs(e2.y - e1.y) > abs(e2.x - e1.x) * 1.5f) {
                    val bar = findViewById<View>(R.id.bubbleBar)
                    val rc = android.graphics.Rect()
                    // … depuis le bandeau « Reprendre » : toutes les écoutes récentes
                    val resume = findViewById<View>(R.id.resumeBar)
                    if (resume.isShown && resume.getGlobalVisibleRect(rc) && rc.contains(e1.rawX.toInt(), e1.rawY.toInt())) {
                        resumeSheet()
                        return true
                    }
                    if (bar.isShown && bar.getGlobalVisibleRect(rc) && rc.contains(e1.rawX.toInt(), e1.rawY.toInt())) {
                        if (pager.currentItem != 0) pager.setCurrentItem(0, false)
                        toggleSearch()
                        return true
                    }
                }
                if (swipeBlocked || e1 == null) return false
                val dx = e2.x - e1.x
                val dy = e2.y - e1.y
                if (abs(dx) < 80 * d || abs(dx) < abs(dy) * 2f || abs(vx) < 600) return false
                val i = filters.indexOf(homeFilter).coerceAtLeast(0)
                val j = if (dx < 0) i + 1 else i - 1
                if (j !in filters.indices) return false
                selectFilter(filters[j], if (dx < 0) 1 else -1)
                return true
            }
        })
    }

    /** Le toucher commence-t-il sur une vidéo ou un épisode qu'on peut balayer (lire ensuite / vu) ? */
    private fun startsOnSwipeRow(x: Float, y: Float): Boolean {
        val l = lists[pager.currentItem] ?: return false
        val loc = IntArray(2)
        l.getLocationOnScreen(loc)
        val child = l.findChildViewUnder(x - loc[0], y - loc[1]) ?: return false
        val pos = l.getChildAdapterPosition(child)
        return pos >= 0 && adapters[pager.currentItem].swipeAt(pos) != null
    }

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        if (dragTouch(ev)) return true
        if (filterSwipe.onTouchEvent(ev) && ev.actionMasked == MotionEvent.ACTION_UP) {
            // Geste reconnu : la tuile ou la bulle sous le doigt ne doit pas aussi recevoir un toucher
            ev.action = MotionEvent.ACTION_CANCEL
            super.dispatchTouchEvent(ev)
            return true
        }
        return super.dispatchTouchEvent(ev)
    }

    /** Une sous-page est ouverte sur l'écran courant (réglages, podcast, chaîne, album, dossier). */
    private fun canGoBack(): Boolean {
        val phys = pager.currentItem
        val v = currentVirtual()
        return settingsOpen || phys != 0 || podPage?.page == phys || channelPage?.page == phys ||
            (v == MUSIC && musicStack.isNotEmpty()) || (v == OFFLINE && folderStack.isNotEmpty())
    }

    private var lastBubble: String? = null

    private fun updateBubbles() {
        updateBlockBar()
        val phys = pager.currentItem
        val back = canGoBack()
        val searching = searchOpen || searchQuery != null || musicQuery != null || podQuery != null
        val counts = newCounts()
        val key = "$phys|$homeFilter|$libFilter|$searching|$settingsOpen|$back|$counts|${Settings.navMode}"
        val box = findViewById<LinearLayout>(R.id.bubbles)
        if (key == bubbleKey && box.childCount > 0) return
        bubbleKey = key
        val before = Motion.widths(box)
        box.removeAllViews()
        // Loupe : bouton rond plus gros, à part à droite (le retour passe par le geste du système)
        val btnCorner = (if (Settings.style == "sharp" || Settings.style == "magazine") 0f else 28f) * resources.displayMetrics.density
        findViewById<View>(R.id.searchSep).isVisible = phys == 0
        findViewById<com.google.android.material.button.MaterialButton>(R.id.searchBubble).apply {
            cornerRadius = btnCorner.toInt()
            isVisible = phys == 0
            backgroundTintList = android.content.res.ColorStateList.valueOf(
                MaterialColors.getColor(this, if (searching) com.google.android.material.R.attr.colorPrimary
                    else com.google.android.material.R.attr.colorSurfaceContainerHigh)
            )
            iconTint = android.content.res.ColorStateList.valueOf(
                MaterialColors.getColor(this, if (searching) com.google.android.material.R.attr.colorOnPrimary
                    else com.google.android.material.R.attr.colorOnSurface)
            )
        }
        if (phys == 0) {
            filterIcons.forEach { (k, label, icon) ->
                // Appui long : raccourci (musique → mix d'après tes goûts ; podcasts → reprendre le dernier épisode)
                val long: (() -> Unit)? = when (k) {
                    "music" -> { { vibrate(); snack("Mix d'après tes goûts…"); playMix() } }
                    "podcasts" -> { {
                        val e = Store.recentEpisodes().firstOrNull { Store.position(Pod.mediaId(it)) >= 0 }
                        vibrate()
                        if (e != null) { playEpisodes(listOf(e), 0); snack("Reprise : ${e.title}") } else snack("Aucun épisode à reprendre")
                    } }
                    else -> null
                }
                val b = iconBubble(label, icon, homeFilter == k && !settingsOpen, onLong = long) { tapBubble(k) }
                b.tag = k
                box.addView(b)
                counts[k]?.takeIf { it > 0 }?.let { n -> b.post { countBadge(b, n) } }
            }
            // La bulle choisie s'élargit avec un petit rebond
            val sel = if (settingsOpen) -1 else filterIcons.indexOfFirst { it.first == homeFilter }
            if (sel >= 0 && lastBubble != null && lastBubble != homeFilter && Settings.moving) {
                box.getChildAt(sel)?.let { b ->
                    b.scaleX = 0.82f; b.scaleY = 0.82f
                    b.animate().scaleX(1f).scaleY(1f).setDuration(360)
                        .setInterpolator(android.view.animation.OvershootInterpolator(2.2f)).start()
                }
                if (Settings.haptics) box.performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK)
            }
            lastBubble = homeFilter
            // Les bulles glissent de leur ancienne largeur à la nouvelle (l'ancienne se resserre, la nouvelle s'étire)
            Motion.morph(box, before)
        } else {
            // Liste des fichiers : les bulles ramènent à l'accueil sur le bon type
            filterIcons.forEach { (k, label, icon) ->
                box.addView(iconBubble(label, icon, false) {
                    settingsOpen = false
                    homeFilter = k
                    if (k == "videos") subsMode = "yt"
                    if (k == "podcasts") subsMode = "pod"
                    pager.setCurrentItem(0, true)
                    ensureLoads()
                    renderAll()
                    lists[0]?.scrollToPosition(0)
                })
            }
        }
        // Après une recréation (changement de style), la rangée pouvait rester avec des logos
        // jamais mesurés (largeur 0) : on force mesure et placement une fois l'écran posé.
        box.post {
            var v: View? = box
            while (v != null) { v.requestLayout(); v = v.parent as? View }
            if (box.width > 0 && box.childCount > 0 && box.getChildAt(0).width == 0) {
                box.measure(
                    View.MeasureSpec.makeMeasureSpec(box.width, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(box.height, View.MeasureSpec.EXACTLY)
                )
                box.layout(box.left, box.top, box.right, box.bottom)
                box.invalidate()
            }
        }
    }

    // ——— Recherche (bulle loupe) ———

    private fun toggleSearch() {
        searchOpen = !searchOpen
        updateSearchBar()
        bubbleKey = ""
        updateBubbles()
        if (searchOpen) {
            scheduleLive(query.text.toString())
            query.requestFocus()
            (getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager).showSoftInput(query, InputMethodManager.SHOW_IMPLICIT)
        } else hideKeyboard()
    }

    private var searchHome: Pair<android.view.ViewGroup, Int>? = null
    private var imeShown = false
    private var blurAnim: android.animation.ValueAnimator? = null

    /**
     * Recherche flottante : la barre quitte sa place et vient en bulle au-dessus du contenu,
     * qui se floute derrière (voile sombre en plus). Elle reprend sa place une fois fermée.
     */
    private fun showSearchOverlay(open: Boolean) {
        val overlay = findViewById<android.widget.FrameLayout>(R.id.searchOverlay) ?: return
        val slot = findViewById<LinearLayout>(R.id.searchSlot)
        val d = resources.displayMetrics.density
        if (open == (searchBar.parent === slot)) return
        if (open) {
            val parent = searchBar.parent as android.view.ViewGroup
            searchHome = parent to parent.indexOfChild(searchBar)
            parent.removeView(searchBar)
            slot.removeAllViews()
            // Résultats en direct, dans une grande bulle au-dessus de la barre
            val panel = searchPanel()
            (panel.parent as? android.view.ViewGroup)?.removeView(panel)
            panel.isVisible = false
            slot.addView(panel, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f).apply {
                marginStart = (14 * d).toInt(); marginEnd = (14 * d).toInt(); bottomMargin = (10 * d).toInt()
            })
            // Bulle vide : les recherches récentes (voir updatePanel)
            slot.addView(searchBar, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, (56 * d).toInt()).apply {
                marginStart = (14 * d).toInt(); marginEnd = (14 * d).toInt()
            })
            searchBar.isClickable = true
            updatePanel()
            (searchBar as? com.google.android.material.card.MaterialCardView)?.apply {
                cardElevation = 10 * d
                radius = if (Settings.style == "sharp" || Settings.style == "magazine") 0f else 28 * d
            }
            overlay.setBackgroundColor(0)
            overlay.isVisible = true
            slot.alpha = 0f
            slot.translationY = 24 * d
            slot.animate().alpha(1f).translationY(0f).setDuration(220)
                .setInterpolator(android.view.animation.DecelerateInterpolator()).start()
            animateBlur(true)
        } else {
            slot.removeAllViews()
            (searchBar as? com.google.android.material.card.MaterialCardView)?.cardElevation = 0f
            searchHome?.let { (parent, i) ->
                parent.addView(searchBar, i.coerceAtMost(parent.childCount), LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, (52 * d).toInt()).apply {
                    marginStart = (12 * d).toInt(); marginEnd = (12 * d).toInt()
                    topMargin = (8 * d).toInt(); bottomMargin = (4 * d).toInt()
                })
            }
            (searchBar as? com.google.android.material.card.MaterialCardView)?.radius = 26 * d
            animateBlur(false) { overlay.isVisible = false }
        }
    }

    private fun animateBlur(on: Boolean, end: () -> Unit = {}) {
        val overlay = findViewById<View>(R.id.searchOverlay)
        val dark = (resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK) == android.content.res.Configuration.UI_MODE_NIGHT_YES
        val veil = if (dark) 0x99000000.toInt() else 0x66FFFFFF
        blurAnim?.cancel()
        blurAnim = android.animation.ValueAnimator.ofFloat(if (on) 0f else 1f, if (on) 1f else 0f).apply {
            duration = 220
            addUpdateListener { a ->
                val f = a.animatedValue as Float
                val alpha = ((veil ushr 24) * f).toInt()
                overlay.setBackgroundColor((alpha shl 24) or (veil and 0xFFFFFF))
                if (Build.VERSION.SDK_INT >= 31) {
                    val r = 22f * resources.displayMetrics.density * f
                    root.setRenderEffect(if (r < 0.5f) null else android.graphics.RenderEffect.createBlurEffect(r, r, android.graphics.Shader.TileMode.CLAMP))
                }
            }
            addListener(object : android.animation.AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: android.animation.Animator) {
                    if (!on && Build.VERSION.SDK_INT >= 31) root.setRenderEffect(null)
                    end()
                }
            })
            start()
        }
    }

    private fun updateSearchBar() {
        val allowed = !fullscreen && pager.currentItem == 0 && !settingsOpen
        // Plus de bandeau en haut : la barre n'existe que dans la bulle flottante.
        // Une recherche en cours se voit à la loupe colorée ; retour l'efface.
        searchBar.isVisible = searchOpen && allowed
        showSearchOverlay(searchOpen && allowed)
        // La recherche porte toujours sur tout : musique, vidéos et podcasts
        query.hint = getString(R.string.hint)
    }

    // ——— Entrées : partage, lien, recherche ———

    private fun openFromPlayer(kind: String, url: String?, name: String, extra: String?) {
        settingsOpen = false
        podPage = null; channelPage = null
        when (kind) {
            "artist" -> {
                show(MUSIC)
                if (url != null) { musicStack.clear(); pushMusic(MPage.ArtistP(Music.Artist(url, name, null))); return }
                lifecycleScope.launch {
                    val a = runCatching { Music.search(name).artists }.getOrDefault(emptyList())
                        .let { l -> l.firstOrNull { it.name.equals(name, true) } ?: l.firstOrNull() }
                    if (a != null) { musicStack.clear(); pushMusic(MPage.ArtistP(a)) } else snack("Artiste introuvable")
                }
            }
            "album" -> {
                show(MUSIC)
                val known = (Store.savedAlbums() + Store.recentAlbums()).firstOrNull { it.title.equals(name, true) }
                if (known != null) { musicStack.clear(); pushMusic(MPage.AlbumP(known)); return }
                snack("Recherche de l'album…")
                lifecycleScope.launch {
                    val l = runCatching { Music.search(listOfNotNull(name, extra).joinToString(" ")).albums }.getOrDefault(emptyList())
                    val a = l.firstOrNull { it.title.equals(name, true) && (extra == null || it.artist?.contains(extra, true) != false) }
                        ?: l.firstOrNull { it.title.equals(name, true) } ?: l.firstOrNull()
                    if (a != null) { musicStack.clear(); pushMusic(MPage.AlbumP(a)) } else snack("Album introuvable")
                }
            }
            "channel" -> if (url != null) {
                show(HOME)
                openChannel(Chan(url, name, Store.subs().firstOrNull { it.url == url }?.avatar))
            }
            "podcast" -> if (url != null) {
                subsMode = "pod"
                show(SUBS)
                openPodcast(Store.podcasts().firstOrNull { it.feedUrl == url } ?: Podcast(url, name, null, extra))
            }
        }
    }

    private fun handleIntent(intent: Intent?) {
        // Raccourcis de l'icône (appui long dans le lanceur)
        intent?.getStringExtra("shortcut")?.let { sc ->
            intent.removeExtra("shortcut")
            root.post {
                when (sc) {
                    "search" -> { show(ALL); if (!searchOpen) toggleSearch() }
                    "resume" -> resumeCandidates().firstOrNull()?.go?.invoke() ?: snack("Rien à reprendre pour l'instant")
                    "mix" -> playMix()
                    "alarm" -> wakeUp()
                    "liked" -> {
                        val likes = Store.likes()
                        show(MUSIC); musicStack.clear(); pushMusic(MPage.Liked)
                        if (likes.isNotEmpty()) { Music.play(likes.shuffled(), 0); openNowPlayingSoon() } else snack("Aucun titre liké pour l'instant")
                    }
                }
            }
            return
        }
        // Depuis « Lecture en cours » : ouvrir l'artiste, l'album, la chaîne ou le podcast
        intent?.getStringExtra("openKind")?.let { kind ->
            val name = intent.getStringExtra("openName").orEmpty()
            openFromPlayer(kind, intent.getStringExtra("openUrl"), name, intent.getStringExtra("openExtra"))
            intent.removeExtra("openKind")
            return
        }
        // Notification « Nouveautés » : accueil, bulle « Tout »
        if ((intent?.getIntExtra("page", -1) ?: -1) >= 0) {
            show(ALL)
            return
        }
        val text = when (intent?.action) {
            Intent.ACTION_SEND -> intent.getStringExtra(Intent.EXTRA_TEXT)
            Intent.ACTION_VIEW -> intent.dataString
            else -> null
        } ?: return
        val url = Regex("https?://\\S+").find(text)?.value ?: return
        openLink(url)
    }

    private fun submit() {
        val text = query.text.toString().trim()
        if (text.isEmpty()) return
        hideKeyboard()
        // La bulle flottante se referme : les résultats s'affichent dessous, net
        if (searchOpen) { searchOpen = false; updateSearchBar(); bubbleKey = ""; updateBubbles() }
        when {
            Yt.looksLikeUrl(text) -> openLink(text)
            // Recherche d'office partout : musique, vidéos et podcasts, résultats réunis sur « Tout »
            else -> commitSearch(text)
        }
    }

    private fun hideKeyboard() {
        query.clearFocus()
        (getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager)
            .hideSoftInputFromWindow(query.windowToken, 0)
    }

    /** Lien YouTube → lecture ; autre lien → flux RSS de podcast. */
    private fun openLink(url: String) {
        val host = Uri.parse(url).host.orEmpty()
        if (host.contains("youtu") || !url.startsWith("http")) play(url)
        else discoverAndOpen(url)
    }

    // ——— Recherche en direct, dans la bulle ———

    private var searchPanelView: com.google.android.material.card.MaterialCardView? = null
    private var liveProgress: View? = null
    private val liveAdapter = RowAdapter(compact = true)
    private var liveJob: kotlinx.coroutines.Job? = null
    private var liveQ: String? = null
    private var liveSugg: Pair<String, List<String>>? = null
    private var liveMusic: Pair<String, Music.SearchResult>? = null
    private var liveYt: Pair<String, List<InfoItem>>? = null
    private var livePods: Pair<String, List<Podcast>>? = null
    private val liveRunnable = Runnable { startLive(query.text.toString().trim()) }

    /** Un résultat touché dans la bulle : on la referme (après l'action du résultat). */
    private val pickDetector by lazy {
        GestureDetector(this, object : GestureDetector.SimpleOnGestureListener() {
            override fun onSingleTapUp(e: MotionEvent) = true
        })
    }
    /** La bulle montre les recherches récentes (un toucher relance la recherche, sans fermer). */
    private var showingRecents = false

    private val pickCloser = object : RecyclerView.SimpleOnItemTouchListener() {
        override fun onInterceptTouchEvent(rv: RecyclerView, e: MotionEvent): Boolean {
            if (showingRecents) return false
            if (pickDetector.onTouchEvent(e) && e.actionMasked == MotionEvent.ACTION_UP) {
                val child = rv.findChildViewUnder(e.x, e.y)
                val r = child?.let { liveAdapter.rowAt(rv.getChildAdapterPosition(it)) }
                if (r != null && r !is Row.Note && r !is Row.Chips && !(r is Row.Header && r.action == null)) {
                    val q = liveQ
                    rv.post { rv.post {
                        q?.let { Store.addSearch(it) }
                        if (searchOpen) toggleSearch()
                    } }
                }
            }
            return false
        }
    }

    private fun searchPanel(): com.google.android.material.card.MaterialCardView {
        searchPanelView?.let { return it }
        val d = resources.displayMetrics.density
        val list = RecyclerView(this).apply {
            layoutManager = androidx.recyclerview.widget.LinearLayoutManager(this@MainActivity)
            adapter = liveAdapter
            clipToPadding = false
            setPadding(0, (6 * d).toInt(), 0, (10 * d).toInt())
            addOnItemTouchListener(pickCloser)
            // Faire défiler les résultats range le clavier (la bulle reste ouverte)
            addOnScrollListener(object : RecyclerView.OnScrollListener() {
                override fun onScrollStateChanged(rv: RecyclerView, state: Int) {
                    if (state == RecyclerView.SCROLL_STATE_DRAGGING && query.hasFocus()) hideKeyboard()
                }
            })
        }
        val bar = com.google.android.material.progressindicator.LinearProgressIndicator(this).apply {
            isIndeterminate = true
            trackThickness = (3 * d).toInt()
            visibility = View.GONE
        }
        liveProgress = bar
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(bar, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
            addView(list, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
        }
        val sharp = Settings.style == "sharp" || Settings.style == "magazine"
        val card = com.google.android.material.card.MaterialCardView(this).apply {
            radius = if (sharp) 0f else 28 * d
            cardElevation = 10 * d
            setCardBackgroundColor(MaterialColors.getColor(root, com.google.android.material.R.attr.colorSurfaceContainerLow))
            strokeWidth = if (Settings.style == "sharp") d.toInt().coerceAtLeast(1) else 0
            strokeColor = (MaterialColors.getColor(root, com.google.android.material.R.attr.colorOnSurface) and 0x00FFFFFF) or (0x55 shl 24)
            isClickable = true // un toucher dans la bulle ne la referme pas
            addView(box, android.widget.FrameLayout.LayoutParams(android.widget.FrameLayout.LayoutParams.MATCH_PARENT, android.widget.FrameLayout.LayoutParams.MATCH_PARENT))
        }
        Ui.applyFont(card)
        searchPanelView = card
        return card
    }

    /** À chaque lettre : on attend une courte pause dans la frappe, puis on cherche partout. */
    private fun scheduleLive(text: String) {
        ui.removeCallbacks(liveRunnable)
        val t = text.trim()
        if (t.length < 2 || Yt.looksLikeUrl(t)) {
            liveJob?.cancel()
            liveQ = null
            updatePanel()
            return
        }
        updatePanel()
        ui.postDelayed(liveRunnable, 350)
    }

    private fun startLive(q: String) {
        if (q.length < 2 || q == liveQ) return
        liveJob?.cancel()
        liveQ = q
        updatePanel()
        liveJob = lifecycleScope.launch {
            launch {
                val s = Yt.suggestions(q)
                if (liveQ == q) { liveSugg = q to s; updatePanel() }
            }
            launch {
                val m = runCatching { Music.search(q) }.getOrNull()
                if (liveQ == q) { liveMusic = q to (m ?: Music.SearchResult(emptyList(), emptyList(), emptyList(), emptyList())); updatePanel() }
            }
            launch {
                val y = runCatching { Yt.search(q, "all").filter { it is StreamInfoItem || it is ChannelInfoItem } }.getOrNull()
                if (liveQ == q) { liveYt = q to y.orEmpty(); updatePanel() }
            }
            launch {
                val p = runCatching { Pod.search(q) }.getOrNull()
                if (liveQ == q) { livePods = q to p.orEmpty(); updatePanel() }
            }
        }
        liveJob?.invokeOnCompletion { ui.post { updatePanel() } }
    }

    private fun liveDone(q: String) = liveMusic?.first == q && liveYt?.first == q && livePods?.first == q

    private fun updatePanel() {
        val panel = searchPanelView ?: return
        val text = query.text.toString().trim()
        val live = searchOpen && text.length >= 2 && !Yt.looksLikeUrl(text)
        // Rien de tapé : les recherches récentes, dans une bulle à leur taille, juste au-dessus de la barre
        val recents = if (searchOpen && text.isEmpty()) Store.searches().take(8) else emptyList()
        val show = live || recents.isNotEmpty() || (searchOpen && text.isEmpty() && Settings.quickAccess &&
            openedHistory(setOf("album", "playlist", "podcast", "channel")).size >= 2)
        showingRecents = !live
        (panel.layoutParams as? LinearLayout.LayoutParams)?.let { lp ->
            val h = if (live) 0 else LinearLayout.LayoutParams.WRAP_CONTENT
            val w = if (live) 1f else 0f
            if (lp.height != h || lp.weight != w) { lp.height = h; lp.weight = w; panel.layoutParams = lp }
        }
        if (show != panel.isVisible) {
            panel.isVisible = show
            if (show && Settings.moving) {
                panel.alpha = 0f; panel.translationY = 30 * resources.displayMetrics.density
                panel.animate().alpha(1f).translationY(0f).setDuration(240)
                    .setInterpolator(android.view.animation.DecelerateInterpolator()).start()
            }
        }
        if (!show) return
        if (!live) {
            liveProgress?.isVisible = false
            liveAdapter.highlight = null
            liveAdapter.submit(recentRows(recents))
            return
        }
        val q = liveQ ?: text
        liveProgress?.isVisible = !liveDone(q)
        liveAdapter.highlight = q
        liveAdapter.submit(liveRows(q))
    }

    /** Bulle de recherche vide : les dernières recherches (toucher pour relancer, maintenir pour l'oublier). */
    private fun recentRows(list: List<String>): List<Row> {
        val rows = mutableListOf<Row>()
        // Ouvert dernièrement : loupe, puis un toucher, et on y est
        if (Settings.quickAccess) {
            val items = openedItems(setOf("album", "artist", "playlist", "liked", "podcast", "channel"), viaTab = true)
            if (items.size >= 2) {
                rows += Row.Header("Ouvert dernièrement")
                rows += Row.Quick(items)
            }
        }
        if (list.isNotEmpty()) rows += Row.Header("Recherches récentes", "Effacer") {
            Store.clearSearches()
            feed = emptyList()
            updatePanel()
            render(HOME)
        }
        list.forEach { q ->
            rows += Row.Entry(q, null, null, R.drawable.ic_history,
                onClick = { query.setText(q); query.setSelection(q.length) },
                onLong = { Store.removeSearch(q); feed = null; updatePanel(); render(HOME) })
        }
        return rows
    }

    /** Contenu de la bulle : suggestions, puis le meilleur de la musique, des vidéos et des podcasts. */
    private fun liveRows(q: String): List<Row> {
        val rows = mutableListOf<Row>()
        // Résultats de cette recherche s'il y en a déjà ; sinon on garde ceux de la précédente le temps qu'ils arrivent
        val fresh = liveMusic?.first == q || liveYt?.first == q || livePods?.first == q
        fun <T> pick(p: Pair<String, T>?): T? = if (p == null) null else if (fresh) p.second.takeIf { p.first == q } else p.second
        val sugg = liveSugg?.second.orEmpty().filter { !it.equals(q, true) }.take(6)
        if (sugg.isNotEmpty()) rows += Row.Chips(sugg, { s -> query.setText(s); query.setSelection(s.length) }, { })
        val r = pick(liveMusic)
        val yt = pick(liveYt)?.mapNotNull { searchRow(it) }
        val pods = pick(livePods)
        if (r == null && yt == null && pods == null) { rows += Row.Note("Recherche…"); return rows }
        fun all(tab: String): () -> Unit = { commitSearch(q); if (tab != "all") selectFilter(tab, 1) }
        if (r != null && r.artists.isNotEmpty()) rows += artistRow(r.artists.first())
        if (r != null && r.songs.isNotEmpty()) {
            rows += Row.Header("Musique", "Tout voir", all("music"))
            r.songs.indices.take(4).forEach { rows += trackRow(r.songs, it) }
        }
        if (!yt.isNullOrEmpty()) {
            rows += Row.Header("Vidéos", "Tout voir", all("videos"))
            yt.take(5).forEach { rows += it }
        }
        if (!pods.isNullOrEmpty()) {
            rows += Row.Header("Podcasts", "Tout voir", all("podcasts"))
            pods.take(3).forEach { rows += podRow(it) }
        }
        if (r != null && r.albums.isNotEmpty()) {
            rows += Row.Header("Albums")
            r.albums.take(3).forEach { rows += albumRow(it, "Album") }
        }
        val empty = yt.isNullOrEmpty() && pods.isNullOrEmpty() && (r == null || r.songs.isEmpty() && r.albums.isEmpty() && r.artists.isEmpty())
        when {
            !liveDone(q) && empty -> rows += Row.Note("Recherche…")
            empty -> rows += Row.Note("Aucun résultat pour « $q ».", R.drawable.ic_search)
            liveDone(q) -> rows += Row.Entry("Tous les résultats pour « $q »", "Musique, vidéos et podcasts en grand", null, R.drawable.ic_search, onClick = all("all"))
        }
        return rows
    }

    /** Valider : les résultats déjà trouvés dans la bulle passent en grand sur « Tout », sans tout rechercher à nouveau. */
    private fun commitSearch(q: String) {
        if (searchOpen) toggleSearch()
        val r = liveMusic?.takeIf { it.first == q }?.second
        val yt = liveYt?.takeIf { it.first == q }?.second
        val pods = livePods?.takeIf { it.first == q }?.second
        if (r == null || yt == null || pods == null) { search(q); return }
        hideKeyboard()
        Store.addSearch(q)
        feed = null
        if (channelPage?.page == 0) channelPage = null
        if (podPage?.page == 0) podPage = null
        musicStack.clear()
        searchJob?.cancel(); musicJob?.cancel(); podSearchJob?.cancel()
        searchQuery = q; searchResults = yt; podResults = pods; searchPending = false
        songsShown = 8; albumsShown = 8; podMoreFor = null
        musicQuery = q; musicResult = r
        podQuery = q; podResults2 = pods
        show(ALL)
        renderAll()
        lists[0]?.scrollToPosition(0)
    }

    private var searchJob: kotlinx.coroutines.Job? = null

    /** Recherche partout à la fois : vidéos et chaînes YouTube, musique, podcasts. */
    private fun search(q: String) {
        hideKeyboard()
        Store.addSearch(q)
        feed = null
        if (channelPage?.page == 0) channelPage = null
        if (podPage?.page == 0) podPage = null
        musicStack.clear()
        searchQuery = q; searchResults = emptyList(); podResults = emptyList(); searchPending = true
        songsShown = 8; albumsShown = 8; podMoreFor = null
        musicQuery = q; musicResult = null
        podQuery = q; podResults2 = null
        show(ALL)
        renderAll()
        lists[0]?.scrollToPosition(0)
        searchJob?.cancel(); musicJob?.cancel(); podSearchJob?.cancel()
        searchJob = lifecycleScope.launch {
            busy(true)
            try {
                val pods = async { runCatching { Pod.search(q) }.getOrDefault(emptyList()) }
                val music = async { runCatching { Music.search(q) }.getOrElse { Music.SearchResult(emptyList(), emptyList(), emptyList(), emptyList()) } }
                val items = async {
                    runCatching { Yt.search(q, "all").filter { it is StreamInfoItem || it is ChannelInfoItem } }
                        .onFailure { if (it is CancellationException) throw it; Log.e("Lecteur", "Recherche", it) }
                        .getOrDefault(emptyList())
                }
                searchResults = items.await()
                musicResult = music.await()
                podResults = pods.await()
                podResults2 = podResults
                searchPending = false
                renderAll()
                lists[0]?.scrollToPosition(0)
                val r = musicResult
                if (searchResults.isEmpty() && podResults.isEmpty() && (r == null || r.songs.isEmpty() && r.artists.isEmpty() && r.albums.isEmpty()))
                    snack("Aucun résultat")
            } finally {
                searchPending = false
                busy(false)
                refresherFor(HOME)?.isRefreshing = false
            }
        }
    }

    private var searchPending = false

    /** « Plus de résultats » : boutons en cours de chargement, et nombre de titres / albums affichés. */
    private val moreBusy = HashSet<String>()
    private var songsShown = 8
    private var albumsShown = 8
    private var podMoreFor: String? = null

    /** Bouton en bas d'une liste de résultats ; « Chargement… » pendant que la suite arrive. */
    private fun moreRow(key: String, label: String, load: suspend () -> Unit): Row =
        if (key in moreBusy) Row.Note("Chargement de la suite…", R.drawable.ic_search)
        else Row.Entry(label, null, null, R.drawable.ic_add, onClick = {
            moreBusy += key
            renderAll()
            lifecycleScope.launch {
                try {
                    load()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    snack("Impossible de charger la suite : ${e.message}")
                } finally {
                    moreBusy -= key
                    renderAll()
                }
            }
        })

    /** Vidéos et chaînes suivantes de la recherche en cours. */
    private fun moreVideosRow(q: String): Row? {
        if (!Yt.hasMore(q, "all")) return null
        return moreRow("yt", "Plus de vidéos") {
            val add = Yt.searchMore(q, "all").filter { it is StreamInfoItem || it is ChannelInfoItem }
            if (searchQuery != q) return@moreRow
            val known = searchResults.map { it.url }.toHashSet()
            val fresh = add.filter { it.url !in known }
            if (fresh.isEmpty()) snack("Pas d'autres résultats")
            searchResults = searchResults + fresh
        }
    }

    /** « Tout » pendant une recherche : le meilleur de chaque type, avec un lien vers l'onglet complet. */
    private fun searchAllRows(rows: MutableList<Row>, q: String) {
        rows += Row.Header("Résultats pour « $q »", "Fermer") { clearSearch() }
        if (searchPending) { rows += Row.Note("Recherche dans la musique, les vidéos et les podcasts…", R.drawable.ic_search); return }
        val r = musicResult
        val yt = searchResults.mapNotNull { searchRow(it) }
        if (r != null && r.songs.isNotEmpty()) {
            rows += Row.Header("Musique", "Tout voir") { selectFilter("music", 1) }
            r.songs.indices.take(4).forEach { rows += trackRow(r.songs, it) }
        }
        if (r != null && r.artists.isNotEmpty()) r.artists.take(1).forEach { rows += artistRow(it) }
        if (yt.isNotEmpty()) {
            rows += Row.Header("Vidéos", "Tout voir") { selectFilter("videos", 1) }
            yt.take(6).forEach { rows += it }
        }
        if (podResults.isNotEmpty()) {
            rows += Row.Header("Podcasts", "Tout voir") { selectFilter("podcasts", 1) }
            podResults.take(3).forEach { rows += podRow(it) }
        }
        if (r != null && r.albums.isNotEmpty()) {
            rows += Row.Header("Albums")
            r.albums.take(4).forEach { rows += albumRow(it, "Album") }
        }
        if (yt.size > 6) {
            rows += Row.Header("Autres vidéos")
            yt.drop(6).forEach { rows += it }
        }
        if (yt.isNotEmpty()) moreVideosRow(q)?.let { rows += it }
        if (yt.isEmpty() && podResults.isEmpty() && (r == null || r.songs.isEmpty() && r.albums.isEmpty() && r.artists.isEmpty()))
            rows += Row.Note("Aucun résultat pour « $q ».", R.drawable.ic_search)
    }

    private fun clearSearch() {
        searchOpen = false
        searchJob?.cancel(); musicJob?.cancel(); podSearchJob?.cancel()
        searchPending = false
        searchQuery = null; searchResults = emptyList(); podResults = emptyList()
        musicQuery = null; musicResult = null
        podQuery = null; podResults2 = null
        query.setText("")
        hideKeyboard()
        renderAll()
    }

    private fun play(url: String, audioOnly: Boolean = false) {
        loadJob?.cancel()
        loadJob = lifecycleScope.launch {
            busy(true)
            try {
                Playback.playYoutube(url, audioOnly)
                refreshUi()
                if (searchQuery == null) render(HOME)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e("Lecteur", "Chargement", e)
                snack(if (e.message == Playback.AGE_MESSAGE) Playback.AGE_MESSAGE else "Impossible de lire cette vidéo : ${e.message}")
            } finally {
                busy(false)
            }
        }
    }

    // ——— Utilisateurs : chacun ses abonnements, son historique, ses réglages ———

    private fun profileColor(id: String): Int {
        val key = Profiles.colorOf(this, id)
        val seed = Settings.colors.firstOrNull { it.key == key }?.seed ?: 0
        return if (seed == 0) MaterialColors.getColor(root, com.google.android.material.R.attr.colorPrimary) else seed
    }

    /** Rond de couleur avec l'icône de l'utilisateur. */
    private fun avatarBg(id: String, ring: Boolean = false): android.graphics.drawable.Drawable {
        val d = resources.displayMetrics.density
        val surface = MaterialColors.getColor(root, com.google.android.material.R.attr.colorSurface)
        return android.graphics.drawable.GradientDrawable().apply {
            shape = if (Ui.square) android.graphics.drawable.GradientDrawable.RECTANGLE else android.graphics.drawable.GradientDrawable.OVAL
            setColor(Ui.blend(profileColor(id), surface, 0.55f))
            if (ring) setStroke((3 * d).toInt(), profileColor(id))
        }
    }

    /** Icône (emoji) ou photo de l'utilisateur dans un rond, cerclé de sa couleur si [ring]. */
    private fun setAvatar(tv: TextView, id: String, icon: String, ring: Boolean = false, color: Int? = null) {
        val bmp = Profiles.photo(this, id, icon)
        if (bmp == null) {
            tv.text = if (Profiles.isPhoto(icon)) "🙂" else icon
            tv.background = if (color == null) avatarBg(id, ring) else android.graphics.drawable.GradientDrawable().apply {
                shape = if (Ui.square) android.graphics.drawable.GradientDrawable.RECTANGLE else android.graphics.drawable.GradientDrawable.OVAL
                setColor(Ui.blend(color, MaterialColors.getColor(root, com.google.android.material.R.attr.colorSurface), 0.55f))
                if (ring) setStroke((3 * resources.displayMetrics.density).toInt(), color)
            }
            return
        }
        tv.text = ""
        val pic = androidx.core.graphics.drawable.RoundedBitmapDrawableFactory.create(resources, bmp).apply {
            if (Ui.square) cornerRadius = 0f else isCircular = true
        }
        tv.background = if (!ring) pic else android.graphics.drawable.LayerDrawable(arrayOf(pic, android.graphics.drawable.GradientDrawable().apply {
            shape = if (Ui.square) android.graphics.drawable.GradientDrawable.RECTANGLE else android.graphics.drawable.GradientDrawable.OVAL
            setStroke((3 * resources.displayMetrics.density).toInt(), color ?: profileColor(id))
        }))
    }

    private fun setupProfileButton() {
        val b = findViewById<TextView>(R.id.profileBtn)
        val pr = Profiles.current()
        setAvatar(b, pr.id, pr.icon)
        b.contentDescription = "Utilisateur : ${pr.name} · toucher pour changer"
        b.setOnClickListener { Fx.pop(b, 0.85f); profileSheet() }
        // Juste après un changement d'utilisateur : petit bonjour
        if (greetProfile) {
            greetProfile = false
            b.post {
                if (Settings.moving) {
                    b.scaleX = 0.3f; b.scaleY = 0.3f
                    b.animate().scaleX(1f).scaleY(1f).setStartDelay(120).setDuration(420)
                        .setInterpolator(android.view.animation.OvershootInterpolator(3f)).start()
                    b.postDelayed({ Fx.burst(b, profileColor(pr.id)) }, 260)
                }
                snack("Bonjour ${pr.name}" + if (Profiles.isPhoto(pr.icon)) "" else " ${pr.icon}")
            }
        }
    }

    /** « Qui écoute ? » : les utilisateurs du téléphone ; toucher pour changer, maintenir pour modifier. */
    private fun profileSheet() {
        val dlg = BottomSheetDialog(this)
        val d = resources.displayMetrics.density
        fun dp(x: Float) = (x * d).toInt()
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12f), dp(6f), dp(12f), dp(24f))
        }
        box.addView(TextView(this).apply {
            text = "Qui écoute ?"
            TextViewCompat.setTextAppearance(this, attrRes(com.google.android.material.R.attr.textAppearanceTitleLarge))
            Ui.title(this, 700)
            setPadding(dp(12f), dp(6f), dp(12f), dp(2f))
        })
        box.addView(TextView(this).apply {
            text = "Chacun a ses abonnements, son historique, ses positions de lecture et ses couleurs. Maintiens un utilisateur pour le modifier."
            TextViewCompat.setTextAppearance(this, attrRes(com.google.android.material.R.attr.textAppearanceBodySmall))
            setPadding(dp(12f), 0, dp(12f), dp(12f))
        })
        val grid = android.widget.GridLayout(this).apply { columnCount = 4 }
        val cell = (resources.displayMetrics.widthPixels - dp(24f)) / 4
        fun tile(icon: String, name: String, bg: android.graphics.drawable.Drawable?, current: Boolean, click: () -> Unit, long: (() -> Unit)?, id: String? = null) =
            LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = android.view.Gravity.CENTER_HORIZONTAL
                setPadding(0, dp(6f), 0, dp(10f))
                val tv = android.util.TypedValue()
                theme.resolveAttribute(android.R.attr.selectableItemBackgroundBorderless, tv, true)
                setBackgroundResource(tv.resourceId)
                addView(TextView(context).apply {
                    text = icon
                    textSize = 30f
                    gravity = android.view.Gravity.CENTER
                    includeFontPadding = false
                    if (id != null) setAvatar(this, id, icon, ring = current) else background = bg
                }, LinearLayout.LayoutParams(dp(64f), dp(64f)))
                addView(TextView(context).apply {
                    text = name
                    textSize = 13f
                    maxLines = 1
                    ellipsize = android.text.TextUtils.TruncateAt.END
                    gravity = android.view.Gravity.CENTER
                    setPadding(dp(4f), dp(6f), dp(4f), 0)
                    if (current) setTypeface(typeface, android.graphics.Typeface.BOLD)
                }, LinearLayout.LayoutParams(-1, -2))
                setOnClickListener { click() }
                if (long != null) setOnLongClickListener { long(); true }
            }.also { grid.addView(it, android.widget.GridLayout.LayoutParams().apply { width = cell }) }
        val active = Profiles.active
        Profiles.list().forEachIndexed { i, pr ->
            val t = tile(pr.icon, pr.name, null, pr.id == active,
                click = { dlg.dismiss(); if (pr.id != active) switchProfile(pr.id) },
                long = { dlg.dismiss(); editProfile(pr) }, id = pr.id)
            if (Settings.moving) {
                t.alpha = 0f; t.scaleX = 0.7f; t.scaleY = 0.7f
                t.animate().alpha(1f).scaleX(1f).scaleY(1f).setStartDelay(40L * i).setDuration(300)
                    .setInterpolator(android.view.animation.OvershootInterpolator(2f)).start()
            }
        }
        tile("+", "Ajouter", android.graphics.drawable.GradientDrawable().apply {
            shape = if (Ui.square) android.graphics.drawable.GradientDrawable.RECTANGLE else android.graphics.drawable.GradientDrawable.OVAL
            setStroke(dp(2f), (MaterialColors.getColor(root, com.google.android.material.R.attr.colorOnSurface) and 0xFFFFFF) or (0x55 shl 24))
        }, false, click = { dlg.dismiss(); editProfile(null) }, long = null)
        box.addView(grid)
        Ui.applyFont(box)
        dlg.setContentView(androidx.core.widget.NestedScrollView(this).apply { addView(box) })
        dlg.behavior.skipCollapsed = true
        dlg.behavior.state = com.google.android.material.bottomsheet.BottomSheetBehavior.STATE_EXPANDED
        dlg.show()
    }

    /** Créer (pr = null) ou modifier un utilisateur : nom, icône, couleur de l'appli. */
    private fun editProfile(pr: Profiles.Profile?) {
        val d = resources.displayMetrics.density
        fun dp(x: Float) = (x * d).toInt()
        Profiles.pendingFile(this).delete()
        var icon = pr?.icon ?: Profiles.icons.filter { i -> Profiles.list().none { it.icon == i } }.randomOrNull() ?: Profiles.icons.random()
        var color = pr?.let { Profiles.colorOf(this, it.id) } ?: Settings.colors.drop(1).map { it.key }
            .filter { k -> Profiles.list().none { Profiles.colorOf(this, it.id) == k } }.randomOrNull() ?: "blue"
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(20f), dp(8f), dp(20f), 0) }
        val preview = TextView(this).apply {
            textSize = 40f
            gravity = android.view.Gravity.CENTER
            includeFontPadding = false
        }
        box.addView(preview, LinearLayout.LayoutParams(dp(84f), dp(84f)).apply { gravity = android.view.Gravity.CENTER_HORIZONTAL; bottomMargin = dp(10f) })
        val name = com.google.android.material.textfield.TextInputEditText(this).apply {
            setText(pr?.name ?: "")
            hint = "Prénom"
            setSingleLine()
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_CAP_WORDS
        }
        box.addView(name)
        fun refreshPreview() {
            val seed = Settings.colors.firstOrNull { it.key == color }?.seed?.takeIf { it != 0 }
                ?: MaterialColors.getColor(root, com.google.android.material.R.attr.colorPrimary)
            setAvatar(preview, pr?.id ?: "_attente", icon, ring = true, color = seed)
        }
        fun label(t: String) = TextView(this).apply {
            text = t
            TextViewCompat.setTextAppearance(this, attrRes(com.google.android.material.R.attr.textAppearanceLabelLarge))
            setPadding(0, dp(14f), 0, dp(6f))
        }
        box.addView(label("Icône"))
        lateinit var icons: android.widget.GridLayout
        box.addView(com.google.android.material.button.MaterialButton(this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
            text = "Choisir une photo"
            setIconResource(R.drawable.ic_folder)
            setOnClickListener {
                onProfilePhoto = { ok ->
                    if (ok) {
                        icon = "photo:attente"
                        for (i in 0 until icons.childCount) icons.getChildAt(i).alpha = 0.45f
                        refreshPreview(); Fx.pop(preview, 0.8f)
                    }
                }
                try { profilePhotoPick.launch("image/*") } catch (_: Exception) { snack("Aucune galerie pour choisir une photo") }
            }
        }, LinearLayout.LayoutParams(-2, -2).apply { bottomMargin = dp(6f) })
        icons = android.widget.GridLayout(this).apply { columnCount = 6 }
        val iconViews = Profiles.icons.map { ic ->
            TextView(this).apply {
                text = ic
                textSize = 24f
                gravity = android.view.Gravity.CENTER
                includeFontPadding = false
                setOnClickListener { icon = ic; Fx.pop(this, 0.7f); Fx.pop(preview, 0.8f); refreshPreview(); (parent as ViewGroup).let { g -> for (i in 0 until g.childCount) g.getChildAt(i).alpha = if ((g.getChildAt(i) as TextView).text == icon) 1f else 0.45f } }
                alpha = if (ic == icon) 1f else 0.45f
            }.also { icons.addView(it, android.widget.GridLayout.LayoutParams().apply { width = dp(44f); height = dp(44f) }) }
        }
        box.addView(icons)
        box.addView(label("Couleur de l'appli"))
        val colors = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val dots = ArrayList<View>()
        fun refreshDots() = dots.forEachIndexed { i, v -> v.alpha = if (Settings.colors[i].key == color) 1f else 0.4f; v.scaleX = if (Settings.colors[i].key == color) 1.15f else 1f; v.scaleY = v.scaleX }
        Settings.colors.forEach { opt ->
            val v = View(this).apply {
                background = android.graphics.drawable.GradientDrawable().apply {
                    shape = android.graphics.drawable.GradientDrawable.OVAL
                    setColor(if (opt.seed != 0) opt.seed else MaterialColors.getColor(root, com.google.android.material.R.attr.colorPrimary))
                }
                contentDescription = opt.label
                setOnClickListener { color = opt.key; refreshDots(); refreshPreview(); Fx.pop(preview, 0.85f) }
            }
            dots += v
            colors.addView(v, LinearLayout.LayoutParams(dp(28f), dp(28f)).apply { marginEnd = dp(8f) })
        }
        box.addView(android.widget.HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            setPadding(0, dp(4f), 0, dp(4f)); clipToPadding = false
            addView(colors)
        })
        refreshPreview(); refreshDots()
        Ui.applyFont(box)
        val b = MaterialAlertDialogBuilder(this)
            .setTitle(if (pr == null) "Nouvel utilisateur" else "Modifier")
            .setView(androidx.core.widget.NestedScrollView(this).apply { addView(box) })
            .setPositiveButton(if (pr == null) "Créer" else "Enregistrer") { _, _ ->
                val n = name.text?.toString()?.trim().orEmpty().ifEmpty { "Utilisateur ${Profiles.list().size + 1}" }
                if (pr == null) {
                    val np = Profiles.add(n, icon)
                    if (icon == "photo:attente") Profiles.update(np.id, n, Profiles.commitPhoto(this, np.id))
                    Profiles.setColor(this, np.id, color)
                    switchProfile(np.id)
                } else {
                    if (icon == "photo:attente") icon = Profiles.commitPhoto(this, pr.id)
                    else if (!Profiles.isPhoto(icon)) Profiles.photoFile(this, pr.id).delete()
                    Profiles.update(pr.id, n, icon)
                    val oldColor = Profiles.colorOf(this, pr.id)
                    if (pr.id == Profiles.active) {
                        if (oldColor != color) { Settings.color = color; recreate() } else setupProfileButton()
                    } else Profiles.setColor(this, pr.id, color)
                }
            }
            .setNegativeButton("Annuler", null)
        if (pr != null && pr.id.isNotEmpty() && pr.id != Profiles.active) b.setNeutralButton("Supprimer") { _, _ ->
            MaterialAlertDialogBuilder(this)
                .setTitle("Supprimer ${pr.name} ?")
                .setMessage("Ses abonnements, son historique et ses réglages seront effacés de ce téléphone.")
                .setPositiveButton("Supprimer") { _, _ -> Profiles.remove(this, pr.id); snack("${pr.name} supprimé") }
                .setNegativeButton("Annuler", null)
                .show()
        }
        b.show()
    }

    private fun switchProfile(id: String) {
        if (player.mediaItemCount > 0) stopPlayback()
        Profiles.switchTo(this, id)
        greetProfile = true
        recreate()
    }

    private fun stopPlayback() {
        if (fullscreen) requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
        player.stop()
        player.clearMediaItems()
        Playback.startedLocal()
        refreshUi()
    }

    // ——— Tuiles et ronds propres à chaque bulle ———

    // ——— Propositions d'après ce qui est écouté ———

    private var suggestJob: Job? = null

    private fun loadSuggest(force: Boolean = false) {
        if (suggestJob?.isActive == true) return
        if (!force && !Suggest.stale()) return
        suggestJob = lifecycleScope.launch {
            try { Suggest.load() } catch (e: CancellationException) { throw e } catch (_: Exception) {}
            renderAll()
        }
    }

    private fun suggestVideos(rows: MutableList<Row>) {
        loadSuggest()
        val v = Suggest.cache?.videos.orEmpty()
        if (v.isEmpty()) return
        rows += Row.Header("D'après tes vidéos")
        rows += Row.Carousel(v.take(15), onClick = { play(it.url) }, onLong = { videoMenu(it) })
    }

    private fun suggestTracks(rows: MutableList<Row>) {
        loadSuggest()
        val t = Suggest.cache?.tracks.orEmpty()
        if (t.isEmpty()) return
        rows += Row.Header("Titres pour toi", "Tout lancer") { Music.play(t, 0); openNowPlayingSoon() }
        rows += Row.Cards(t.take(15).mapIndexed { i, x ->
            Row.Card(x.title, x.artist, x.thumb, onClick = { Music.play(t, i); openNowPlayingSoon() }, onLong = { trackMenu(x, null, i) })
        })
    }

    // ——— Playlists d'autres auditeurs, par genre ———
    private var community: List<Music.Album>? = null
    private var communityAt = 0L
    private var communityJob: kotlinx.coroutines.Job? = null

    /** Playlists faites par d'autres auditeurs, autour des artistes que j'écoute. */
    private fun communityPlaylists(rows: MutableList<Row>) {
        val artists = (Store.savedArtists() + Store.recentArtists()).distinctBy { it.url }.map { it.name }
            .ifEmpty { Store.recentTracks().mapNotNull { it.artist }.distinct() }
        if (artists.isEmpty()) return
        if ((community == null || System.currentTimeMillis() - communityAt > 6 * 3600_000L) && communityJob?.isActive != true) {
            communityJob = lifecycleScope.launch {
                try {
                    val picks = artists.take(8).shuffled().take(3)
                    community = Music.playlists(picks.map { "$it playlist" }, 18).filter(Music::byListener)
                    communityAt = System.currentTimeMillis()
                } catch (e: CancellationException) { throw e } catch (_: Exception) {}
                render(MUSIC)
            }
        }
        val list = community.orEmpty()
        if (list.isEmpty()) return
        rows += Row.Header("Playlists d'autres auditeurs")
        rows += Row.Cards(list.map { a -> playlistCard(a) })
    }

    private fun playlistCard(a: Music.Album) = Row.Card(
        a.title, listOfNotNull(a.artist?.let { "par $it" }, a.count.takeIf { it > 0 }?.let { "$it titres" }).joinToString(" · ").ifEmpty { null },
        a.thumb, onClick = { pushMusic(MPage.AlbumP(a)) }, onLong = { albumMenu(a) }, onPlay = { playAlbum(a, false) }
    )

    /** Genres : une rangée de vignettes colorées, avec un lien vers la liste complète. */
    private fun genreRows(rows: MutableList<Row>) {
        rows += Row.Header("Explorer par genre", "Tout voir") { pushMusic(MPage.Genres) }
        // 6 genres en 3 colonnes sur 2 lignes (Rock, Pop, Indie d'abord) ; « Tout voir » pour les autres
        val first = listOf("rock", "pop", "indie", "rapfr", "electro", "hiphop")
        val six = first.mapNotNull { Music.genre(it) }
        rows += Row.Grid(six.map { g -> Row.Card(g.name, null, g.art, onClick = { pushMusic(MPage.GenreP(g)) }) }, 3)
    }

    // ——— Récap du mois ———
    private fun fmtMinutes(m: Long) = if (m >= 60) "${m / 60} h" + (if (m % 60 > 0) " ${m % 60} min" else "") else "$m min"

    /** Lien vers le récap : ce mois-ci s'il y a assez d'écoute, sinon le mois dernier. */
    private fun recapEntry(rows: MutableList<Row>) {
        val cur = Stats.monthKey()
        val key = Stats.months().firstOrNull { it == cur && Stats.minutes(Stats.month(it)) >= 20 }
            ?: Stats.months().firstOrNull { it < cur } ?: return
        val m = Stats.month(key)
        val top = Stats.top(m, "artists", 1).firstOrNull()?.id
        val thumb = Stats.top(m, "tracks", 1).firstOrNull()?.data?.optString("thumb")?.ifEmpty { null }
        rows += Row.Entry(
            "Ton récap de ${Stats.monthName(key)}",
            listOfNotNull(fmtMinutes(Stats.minutes(m)) + " d'écoute", top?.let { "$it en tête" }).joinToString(" · "),
            thumb, R.drawable.ic_library,
            onClick = { show(MUSIC); pushMusic(MPage.Recap(key)) }
        )
    }

    /** Petite jauge en texte pour la colonne de gauche des moments de la journée. */
    private fun momentBar(pct: Int): String { val n = ((pct + 5) / 10).coerceIn(0, 10); return "▰".repeat(n) + "▱".repeat(10 - n) }

    private fun recapRows(key: String, rows: MutableList<Row>) {
        val m = Stats.month(key)
        val tracks = Stats.top(m, "tracks", 10).map { it to Track(
            it.id, it.data.optString("title"), it.data.optString("artist").ifEmpty { null },
            it.data.optString("artistUrl").ifEmpty { null }, it.data.optString("thumb").ifEmpty { null }, it.data.optLong("duration")
        ) }
        val list = tracks.map { it.second }
        rows += Row.MusicHeader(
            "Ton mois de ${Stats.monthName(key)}", key.substringBefore("-") + " · " + fmtMinutes(Stats.minutes(m)) + " d'écoute",
            list.firstOrNull()?.thumb, false,
            onPlay = if (list.isEmpty()) null else ({ Music.play(list, 0); openNowPlayingSoon() }),
            onShuffle = if (list.size < 2) null else ({ Music.play(list, list.indices.random(), shuffled = true); openNowPlayingSoon() })
        )
        val parts = listOf("music" to "musique", "video" to "vidéos", "audio" to "podcasts et radio")
            .mapNotNull { (k, l) -> Stats.minutes(m, k).takeIf { it > 0 }?.let { "${fmtMinutes(it)} de $l" } }
        if (parts.isNotEmpty()) rows += Row.Note(parts.joinToString(" · "))
        val counts = listOfNotNull(
            m.optJSONObject("tracks")?.length()?.takeIf { it > 0 }?.let { "$it titres différents" },
            m.optInt("videos").takeIf { it > 0 }?.let { "$it vidéos" },
            m.optInt("episodes").takeIf { it > 0 }?.let { "$it épisodes" }
        )
        if (counts.isNotEmpty()) rows += Row.Note(counts.joinToString(" · "))

        val moments = Stats.moments(m)
        if (moments.isNotEmpty()) {
            rows += Row.Header("Quand tu écoutes")
            moments.forEach { (label, pct) ->
                rows += Row.Track(label, momentBar(pct) + "  $pct %", null, onClick = {})
            }
            val facts = listOfNotNull(
                Stats.busiestDay(m)?.let { "Ton jour : le $it" },
                Stats.busiestHour(m)?.let { "Ton heure : ${it} h" },
                Stats.daysListened(m).takeIf { it > 0 }?.let { "$it jour" + (if (it > 1) "s" else "") + " d'écoute" }
            )
            if (facts.isNotEmpty()) rows += Row.Note(facts.joinToString(" · "))
        }
        val artistsTop = Stats.top(m, "artists", 3)
        if (artistsTop.isNotEmpty() || tracks.isNotEmpty())
            rows += Row.Entry("Partager mon récap", "Une image à envoyer à tes amis", null, R.drawable.ic_share, onClick = {
                val lines = mutableListOf<String>()
                lines += fmtMinutes(Stats.minutes(m)) + " d'écoute"
                artistsTop.forEachIndexed { i, a -> lines += "${i + 1}. ${a.id}" }
                tracks.firstOrNull()?.second?.let { t -> lines += "Titre du mois : ${t.title}" }
                ShareCard.share(this, "Mon mois de ${Stats.monthName(key)}", "Mon récap Wire", list.firstOrNull()?.thumb, null, lines)
            })

        val artists = Stats.top(m, "artists", 5)
        if (artists.isNotEmpty()) {
            rows += Row.Header("Tes artistes")
            artists.forEachIndexed { i, a ->
                val url = a.data.optString("url").ifEmpty { null }
                val thumb = tracks.firstOrNull { it.second.artist == a.id }?.second?.thumb
                rows += Row.Track(a.id, "${a.n} écoute" + if (a.n > 1) "s" else "", thumb, number = "${i + 1}", round = true,
                    onClick = { url?.let { pushMusic(MPage.ArtistP(Music.Artist(it, a.id, null))) } })
            }
        }
        if (tracks.isNotEmpty()) {
            rows += Row.Header("Tes titres", "Tout lancer") { Music.play(list, 0); openNowPlayingSoon() }
            tracks.forEachIndexed { i, (st, t) ->
                rows += Row.Track(t.title, listOfNotNull(t.artist, "${st.n} écoute" + if (st.n > 1) "s" else "").joinToString(" · "), t.thumb,
                    number = "${i + 1}", onClick = { Music.play(list, i); openNowPlayingSoon() }, onLong = { trackMenu(t, null, i) })
            }
        }
        val pods = Stats.top(m, "podcasts", 5)
        if (pods.isNotEmpty()) {
            rows += Row.Header("Tes podcasts")
            pods.forEachIndexed { i, p ->
                val feed = p.data.optString("feed").ifEmpty { null }
                rows += Row.Track(p.id, "${p.n} épisode" + if (p.n > 1) "s" else "", p.data.optString("art").ifEmpty { null }, number = "${i + 1}",
                    onClick = { feed?.let { openPodcast(Podcast(it, p.id, null, p.data.optString("art").ifEmpty { null })) } })
            }
        }
        val chans = Stats.top(m, "channels", 5)
        if (chans.isNotEmpty()) {
            rows += Row.Header("Tes chaînes")
            chans.forEachIndexed { i, c ->
                val url = c.data.optString("url").ifEmpty { null }
                rows += Row.Track(c.id, "${c.n} vidéo" + if (c.n > 1) "s" else "", null, number = "${i + 1}", round = true,
                    onClick = { url?.let { openChannel(Chan(it, c.id, null)) } })
            }
        }
        val others = Stats.months().filter { it != key }
        if (others.isNotEmpty()) {
            rows += Row.Header("Autres mois")
            others.take(12).forEach { k ->
                rows += Row.Track(Stats.label(k).replaceFirstChar { it.uppercase() }, fmtMinutes(Stats.minutes(Stats.month(k))) + " d'écoute", null,
                    onClick = { pushMusic(MPage.Recap(k)) })
            }
        }
        if (artists.isEmpty() && tracks.isEmpty() && pods.isEmpty() && chans.isEmpty())
            rows += Row.Note("Pas encore assez d'écoute ce mois-ci. Reviens dans quelques jours !")
    }

    private fun suggestPodcasts(rows: MutableList<Row>) {
        loadSuggest()
        val p = Suggest.cache?.podcasts.orEmpty()
        if (p.isEmpty()) return
        rows += Row.Header("Podcasts à découvrir")
        p.take(3).forEach { rows += podRow(it) }
    }

    /** « Tout » : vidéos et titres proposés mélangés, puis podcasts à découvrir. */
    private fun suggestMixed(rows: MutableList<Row>) {
        loadSuggest()
        val c = Suggest.cache ?: return
        val tracks = c.tracks
        val asVid = tracks.map { t -> Vid(t.url, t.title, t.artist, null, t.thumb, t.duration, meta = "♪ " + (t.artist ?: "Titre")) }
        val mixed = interleave(c.videos.take(8), asVid.take(8))
        if (mixed.isNotEmpty()) {
            rows += Row.Header("Proposé pour toi")
            rows += Row.Carousel(mixed, onClick = { v ->
                val i = tracks.indexOfFirst { it.url == v.url }
                if (i >= 0) { Music.play(tracks, i); openNowPlayingSoon() } else play(v.url)
            }, onLong = { v ->
                val i = tracks.indexOfFirst { it.url == v.url }
                if (i >= 0) trackMenu(tracks[i], null, i) else videoMenu(v)
            })
        }
        if (c.podcasts.isNotEmpty()) {
            rows += Row.Header("Podcasts à découvrir")
            rows += Row.Avatars(
                c.podcasts.take(10).map { Chan(it.feedUrl, it.title, it.artwork) },
                onClick = { ch -> c.podcasts.firstOrNull { it.feedUrl == ch.url }?.let { openPodcast(it) } },
                onLong = {}
            )
        }
    }

    // ——— Encart « Sur cet appareil » de chaque bulle (remplace l'onglet Bibliothèque) ———

    /** Ouvre la liste des fichiers (téléchargés ou dossiers) ; la bulle ← ramène à l'accueil. */
    private fun openLib(key: String) {
        libFilter = key
        if (key != "folders") {
            folderStack.clear()
            folderFiles = null
        }
        settingsOpen = false
        pager.setCurrentItem(1, true)
        renderAll()
        lists[1]?.scrollToPosition(0)
    }

    /** kind : all, music, video, podcast. */
    private fun deviceRows(rows: MutableList<Row>, kind: String) {
        if (localFiles == null && scanJob == null) rescanLocal()
        val all = offlineItems()
        val list = when (kind) {
            "music" -> all.filter { !it.video && !it.podcast }
            "video" -> all.filter { it.video }
            "podcast" -> all.filter { it.podcast }
            else -> all
        }
        val running = Downloads.all().count {
            it.state == Downloads.State.WAITING || it.state == Downloads.State.RUNNING
        }
        val dlTitle = "Téléchargés" + (if (list.isNotEmpty()) " · ${list.size}" else "") + if (running > 0) " · $running en cours" else ""
        val libKey = when (kind) { "music" -> "audio"; "video" -> "video"; "podcast" -> "podcast"; else -> "all" }
        val items = mutableListOf(
            Row.QuickItem(dlTitle, list.firstOrNull()?.thumb?.takeIf { it.startsWith("http") }, R.drawable.ic_download, { openLib(libKey) })
        )
        items += if (kind == "music") {
            Row.QuickItem("Sur le téléphone", null, R.drawable.ic_folder, {
                if (hasMediaPerm()) pushMusic(MPage.LocalAll) else askMediaPerm()
            })
        } else {
            Row.QuickItem("Sur le téléphone", null, R.drawable.ic_folder, { openLib("folders") })
        }
        rows += Row.Quick(items, compact = true)
    }

    /** « Album - La fête est finie » → « La fête est finie » (titres YouTube Music). */
    private fun albumName(t: String) = t.replace(Regex("^(Album|EP|Single)\\s*[-–−:]\\s*", RegexOption.IGNORE_CASE), "")

    private var artRefreshed = false

    /**
     * Une fois par lancement : les pochettes d'albums / photos d'artistes enregistrés dont le lien
     * ne marche plus (liens YouTube qui expirent) sont redemandées, puis l'écran est rafraîchi.
     */
    private fun refreshArt() {
        if (artRefreshed) return
        artRefreshed = true
        lifecycleScope.launch(Dispatchers.IO) {
            var changed = false
            val albums = (Store.savedAlbums() + Store.recentAlbums()).distinctBy { it.url }
            for (a in albums) {
                if (Thumbs.works(applicationContext, a.thumb)) continue
                val fresh = runCatching { Music.albumTracks(a).first.thumb }.getOrNull() ?: continue
                if (fresh != a.thumb) { Store.updateAlbumThumb(a.url, fresh); changed = true }
            }
            val artists = (Store.savedArtists() + Store.recentArtists()).distinctBy { it.url }
            for (a in artists) {
                if (Thumbs.works(applicationContext, a.thumb)) continue
                val fresh = runCatching { Music.artist(a).first.thumb }.getOrNull() ?: continue
                if (fresh != a.thumb) { Store.updateArtistThumb(a.url, fresh); changed = true }
            }
            if (changed) withContext(Dispatchers.Main) { renderAll() }
        }
    }

    /** Accès rapide musique, en deux parties : mes albums, mes titres. */
    private fun quickMusic(rows: MutableList<Row>) {
        refreshArt()
        val albums = mutableListOf<Row.QuickItem>()
        val recentA = Store.recentAlbums()
        (recentA + Store.savedAlbums()).distinctBy { it.url }.forEach { a ->
            val recent = recentA.any { it.url == a.url }
            albums += Row.QuickItem(albumName(a.title), a.thumb, R.drawable.ic_music, { pushMusic(MPage.AlbumP(a)) }, { albumMenu(a, recent = recent) })
        }
        Store.playlists().forEach { p ->
            albums += Row.QuickItem(p.name, p.tracks.firstOrNull()?.thumb, R.drawable.ic_queue, { pushMusic(MPage.PlaylistP(p.id)) }, { playlistMenu(p) })
        }
        if (albums.isNotEmpty()) {
            rows += Row.Header("Mes albums")
            rows += Row.Quick(albums.take(6))
        }
        val titles = mutableListOf<Row.QuickItem>()
        val likes = Store.likes()
        if (likes.isNotEmpty()) titles += Row.QuickItem("Titres likés · ${likes.size}", likes.first().thumb, R.drawable.ic_heart, { pushMusic(MPage.Liked) })
        val recent = Store.recentTracks()
        recent.take(6 - titles.size).forEachIndexed { i, t ->
            titles += Row.QuickItem(t.title, t.thumb, R.drawable.ic_music, { Music.play(recent, i); openNowPlayingSoon() }, { trackMenu(t, null, i) })
        }
        if (titles.isNotEmpty()) {
            rows += Row.Header("Mes titres", if (recent.size > 5) "Tout voir" else null) { pushMusic(MPage.Recent) }
            rows += Row.Quick(titles)
        }
    }

    private fun quickVideos(): Row? {
        val w = Store.watched().take(8)
        if (w.isEmpty()) return null
        return Row.Quick(w.map { v -> Row.QuickItem(v.title, v.thumb, R.drawable.ic_video, { play(v.url) }, { videoMenu(v) }) })
    }

    /** Épisodes commencés d'abord, puis les plus récents pas encore écoutés. */
    private fun quickPodcasts(): Row? {
        val f = podFeed ?: return null
        val started = f.filter { Store.position(Pod.mediaId(it)) > 0 }
        val fresh = f.filter { Store.position(Pod.mediaId(it)) == 0L }
        val pick = (started + fresh).distinctBy { it.audioUrl }.take(6)
        if (pick.isEmpty()) return null
        return Row.Quick(pick.map { e ->
            Row.QuickItem(e.title, e.image ?: e.podcastArt, R.drawable.ic_headphones, {
                playEpisodes(f, f.indexOf(e).coerceAtLeast(0))
            }, { episodeMenu(f, f.indexOf(e).coerceAtLeast(0)) })
        })
    }

    /** « À écouter » : épisodes mis de côté (les écoutés s'en vont tout seuls). */
    private fun laterRows(rows: MutableList<Row>) {
        val all = Store.later()
        all.filter { Store.position(Pod.mediaId(it)) < 0 }.forEach { Store.removeLater(it.audioUrl) }
        val list = all.filter { Store.position(Pod.mediaId(it)) >= 0 }
        if (list.isEmpty()) return
        rows += Row.Header("À écouter · ${list.size}", "Tout lire") { playEpisodes(list, 0) }
        list.indices.take(4).forEach { rows += episodeRow(list, it, true) }
        if (list.size > 4) rows += Row.Entry("Voir les ${list.size} épisodes", null, null, R.drawable.ic_queue, onClick = { laterSheet(list) })
    }

    private fun laterSheet(list: List<Episode>) {
        sheet("À écouter", "${list.size} épisodes", list.mapIndexed { i, e ->
            Opt(R.drawable.ic_headphones, e.title + " · " + e.podcastTitle) { playEpisodes(list, i) }
        } + Opt(R.drawable.ic_delete, "Vider la liste") { list.forEach { Store.removeLater(it.audioUrl) }; renderAll() })
    }

    /** Rangées de ronds (podcasts, artistes, chaînes) : 1, 2 ou 3 lignes selon le nombre. */
    private fun stripLines(n: Int) = when { n <= 4 -> 1; n <= 10 -> 2; else -> 3 }

    private fun stripArtists(rows: MutableList<Row>) {
        val artists = (Store.savedArtists() + Store.recentArtists()).distinctBy { it.url }
        if (artists.isEmpty()) return
        rows += Row.Header("Mes artistes")
        rows += Row.Avatars(
            artists.map { Chan(it.url, it.name, it.thumb) },
            onClick = { c -> artists.firstOrNull { it.url == c.url }?.let { pushMusic(MPage.ArtistP(it)) } },
            onLong = { c -> artists.firstOrNull { it.url == c.url }?.let { artistMenu(it, recent = !Store.isArtistSaved(it.url)) } },
            lines = stripLines(artists.size),
            badges = artistBadges()
        )
        checkArtistReleases()
    }

    // ——— Pastilles : du nouveau (pleine) ou pas encore tout écouté / vu (discrète) ———

    private val freshWindow get() = System.currentTimeMillis() - 30L * 86_400_000
    private fun chanId(url: String?) = url?.trimEnd('/')?.substringAfterLast('/')

    /** Podcasts : épisode sorti depuis la dernière ouverture (pleine), ou épisode récent pas écouté jusqu'au bout. */
    private fun podBadges(): Pair<Set<String>, Set<String>> {
        val recent = podFeed.orEmpty().filter { it.date > freshWindow && Store.position(Pod.mediaId(it)) != -1L }
        val fresh = recent.filter { it.date > Store.podOpened(it.feedUrl) && Store.position(Pod.mediaId(it)) == 0L }.map { it.feedUrl }.toSet()
        return fresh to (recent.map { it.feedUrl }.toSet() - fresh)
    }

    /** Chaînes : vidéo sortie depuis la dernière ouverture (pleine), ou vidéo récente pas vue jusqu'au bout. */
    private fun chanBadges(subs: List<Chan>): Pair<Set<String>, Set<String>> {
        val byId = subs.associateBy { chanId(it.url) }
        val recent = subsFeed.orEmpty().filter { it.date > freshWindow && Store.position(it.url) != -1L }
        val fresh = HashSet<String>(); val soft = HashSet<String>()
        recent.forEach { v ->
            val c = byId[chanId(v.uploaderUrl)] ?: return@forEach
            if (v.date > Store.chanOpened(c.url) && Store.position(v.url) == 0L) fresh += c.url else soft += c.url
        }
        return fresh to (soft - fresh)
    }

    /** Artistes : nouvelle sortie (album ou single) depuis la dernière visite de sa page. */
    private fun artistBadges(): Set<String> =
        (Store.savedArtists() + Store.recentArtists()).map { it.url }.filter { Store.artistNew(it) }.toSet()

    private var artistCheck: kotlinx.coroutines.Job? = null

    /** Deux fois par jour au plus : regarde les dernières sorties des artistes suivis. */
    private fun checkArtistReleases() {
        if (artistCheck?.isActive == true || System.currentTimeMillis() - Store.artistsChecked() < 12 * 3_600_000L) return
        val list = (Store.savedArtists() + Store.recentArtists()).distinctBy { it.url }.take(16)
        if (list.isEmpty()) return
        artistCheck = lifecycleScope.launch {
            var changed = false
            for (a in list) {
                val albums = runCatching { Music.artist(a).third }.getOrNull() ?: continue
                val ids = albums.take(6).map { it.url }.toSet()
                if (ids.isEmpty()) continue
                val seen = Store.artistSeen(a.url)
                if (seen.isEmpty()) Store.setArtistSeen(a.url, ids)
                else if (!Store.artistNew(a.url) && (ids - seen).isNotEmpty()) { Store.setArtistNew(a.url); changed = true }
            }
            Store.setArtistsChecked()
            if (changed) render(MUSIC)
        }
    }

    private fun stripChannels(rows: MutableList<Row>) {
        val subs = Store.subs()
        if (subs.isEmpty()) return
        rows += Row.Header("Mes chaînes")
        val (fresh, soft) = chanBadges(subs)
        rows += Row.Avatars(subs, onClick = { openChannel(it) }, onLong = { confirmUnsubscribe(it) }, lines = stripLines(subs.size), badges = fresh, softBadges = soft)
    }

    /** Tout : artistes suivis, podcasts et chaînes réunis. */
    private fun stripFavorites(rows: MutableList<Row>) {
        val artists = Store.savedArtists()
        val pods = Store.podcasts()
        val chans = Store.subs()
        val items = artists.map { Chan(it.url, it.name, it.thumb) } +
            pods.map { Chan(it.feedUrl, it.title, it.artwork) } + chans
        if (items.isEmpty()) return
        rows += Row.Header("Mes favoris")
        rows += Row.Avatars(
            items.distinctBy { it.url },
            onClick = { c ->
                val a = artists.firstOrNull { it.url == c.url }
                val p = pods.firstOrNull { it.feedUrl == c.url }
                when {
                    a != null -> { show(MUSIC); pushMusic(MPage.ArtistP(a)) }
                    p != null -> openPodcast(p)
                    else -> openChannel(c)
                }
            },
            onLong = { c ->
                val a = artists.firstOrNull { it.url == c.url }
                val p = pods.firstOrNull { it.feedUrl == c.url }
                when {
                    a != null -> artistMenu(a)
                    p != null -> confirmUnsubscribePodcast(p)
                    else -> confirmUnsubscribe(c)
                }
            },
            lines = stripLines(items.distinctBy { it.url }.size)
        )
    }

    // ——— Accueil « Tout » : accès rapide façon Spotify ———

    /**
     * Les éléments d'une section (titres, albums, vidéos, épisodes…) passent en une seule rangée de pochettes
     * qui défile de côté : toutes les sections tiennent sur un écran, on voit tout d'un coup d'œil.
     */
    private fun asRows(rows: List<Row>): List<Row> {
        val out = ArrayList<Row>(rows.size)
        val pending = ArrayList<Pair<Row, Row.Card>>()
        fun flush() {
            if (pending.size >= 3) out += Row.Cards(pending.map { it.second })
            else pending.forEach { out += it.first }
            pending.clear()
        }
        for (r in rows) {
            val card = when (r) {
                is Row.Track -> if (r.thumb != null) Row.Card(r.title, r.sub, r.thumb, r.round, onClick = r.onClick, onLong = r.onLong) else null
                is Row.Entry -> if (r.thumb != null && r.icon != R.drawable.ic_settings)
                    Row.Card(r.title, r.subtitle, r.thumb, onClick = r.onClick, onLong = r.onLong ?: r.onMore) else null
                is Row.Video -> Row.Card(r.v.title, r.v.uploader, r.v.thumb, onClick = r.onClick, onLong = r.onLong)
                else -> null
            }
            if (card != null) pending += r to card else { flush(); out += r }
        }
        flush()
        return out
    }

    /** Prend à tour de rôle dans chaque liste : a1, b1, c1, a2, b2… */
    private fun <T> interleave(vararg lists: List<T>): List<T> {
        val out = mutableListOf<T>()
        val n = lists.maxOfOrNull { it.size } ?: 0
        for (i in 0 until n) lists.forEach { l -> l.getOrNull(i)?.let { out += it } }
        return out
    }

    private fun allRows(rows: MutableList<Row>) {
        searchQuery?.let { searchAllRows(rows, it); return }
        // Navigation « tout sur une page » : les trois univers en tête, à un toucher
        if (Settings.navMode == "single") {
            rows += Row.Quick(listOfNotNull(
                Row.QuickItem("Musique", null, R.drawable.ic_music, { show(MUSIC) }),
                Row.QuickItem("Vidéos", null, R.drawable.ic_video, { show(HOME) }),
                Row.QuickItem("Podcasts", null, R.drawable.ic_podcast, { subsMode = "pod"; show(SUBS) }),
                Row.QuickItem("Téléchargés", null, R.drawable.ic_download, { show(OFFLINE) })
            ), compact = true)
            quickOpenedRows(rows, setOf("album", "artist", "playlist", "liked", "podcast", "channel"))
        }
        // Deux colonnes : à gauche albums, podcasts, chaînes ; à droite titres, épisodes, vidéos
        val qPods = Store.podcasts()
        if (podFeed == null && qPods.isNotEmpty()) loadPodFeed()
        val qFeed = podFeed.orEmpty()
        val started = qFeed.filter { Store.position(Pod.mediaId(it)) > 0 }
        val fresh = qFeed.filter { Store.position(Pod.mediaId(it)) == 0L }

        val qAlbums = (Store.recentAlbums() + Store.savedAlbums()).distinctBy { it.url }.take(3).map { a ->
            Row.QuickItem(albumName(a.title), a.thumb, R.drawable.ic_music, { show(MUSIC); pushMusic(MPage.AlbumP(a)) }, { albumMenu(a) })
        } + Store.playlists().take(1).map { p ->
            Row.QuickItem(p.name, p.tracks.firstOrNull()?.thumb, R.drawable.ic_queue, { show(MUSIC); pushMusic(MPage.PlaylistP(p.id)) }, { playlistMenu(p) })
        }
        // Podcasts : d'abord ceux qu'on est en train d'écouter
        val podOrder = (started.map { it.feedUrl } + qPods.map { it.feedUrl }).distinct()
        val podcasts = podOrder.mapNotNull { u -> qPods.firstOrNull { it.feedUrl == u } }.take(3).map { p ->
            Row.QuickItem(p.title, p.artwork, R.drawable.ic_headphones, { openPodcast(p) }, { confirmUnsubscribePodcast(p) })
        }
        // Chaînes : celles des vidéos vues récemment, puis les abonnements
        val qSubs = Store.subs()
        val qWatched = Store.watched()
        val chanOrder = (qWatched.mapNotNull { it.uploaderUrl } + qSubs.map { it.url }).distinct()
        val channels = chanOrder.mapNotNull { u -> qSubs.firstOrNull { it.url == u } }.take(3).map { c ->
            Row.QuickItem(c.name, c.avatar, R.drawable.ic_person, { openChannel(c) })
        }
        val left = interleave(qAlbums, podcasts, channels).take(4)

        val qRecent = Store.recentTracks()
        val tracks = qRecent.take(3).mapIndexed { i, t ->
            Row.QuickItem(t.title, t.thumb, R.drawable.ic_music, { Music.play(qRecent, i); openNowPlayingSoon() }, { trackMenu(t, null, i) })
        }
        val episodes = (started + fresh).distinctBy { it.audioUrl }.take(3).map { e ->
            val i = qFeed.indexOf(e).coerceAtLeast(0)
            Row.QuickItem(e.title, e.image ?: e.podcastArt, R.drawable.ic_headphones, { playEpisodes(qFeed, i) }, { episodeMenu(qFeed, i) })
        }
        val videos = qWatched.take(3).map { v ->
            Row.QuickItem(v.title, v.thumb, R.drawable.ic_video, { play(v.url) }, { videoMenu(v) })
        }
        val right = interleave(tracks, episodes, videos).take(4)

        // Grille de 2 : on alterne gauche / droite pour former les deux colonnes (case vide si besoin)
        val quick = mutableListOf<Row.QuickItem>()
        val blank = Row.QuickItem("", null, 0, {})
        for (i in 0 until maxOf(left.size, right.size)) {
            quick += left.getOrNull(i) ?: blank
            quick += right.getOrNull(i) ?: blank
        }
        // Sections dans l'ordre choisi (Réglages → Personnaliser l'accueil)
        val hidden = Settings.homeHidden
        for (key in Settings.homeOrder) {
            if (key in hidden) continue
            when (key) {
                "quick" -> if (quick.isNotEmpty()) rows += Row.Quick(quick.take(8), "Mes artistes" to "Mes lectures")
                "favs" -> stripFavorites(rows)
                "device" -> deviceRows(rows, "all")
                "resume" -> resumeRows(rows, qWatched)
                "later" -> laterRows(rows)
                "recap" -> recapEntry(rows)
                "suggest" -> suggestMixed(rows)
                "albums" -> {
                    val albums = Store.recentAlbums() + Store.savedAlbums().filterNot { s -> Store.recentAlbums().any { it.url == s.url } }
                    if (albums.size > 3) {
                        rows += Row.Header("Ta musique", "Tout voir") { show(MUSIC) }
                        rows += Row.Cards(albums.map { a ->
                            Row.Card(a.title, a.artist, a.thumb, onClick = { show(MUSIC); pushMusic(MPage.AlbumP(a)) }, onLong = { albumMenu(a) }, onPlay = { playAlbum(a, false) })
                        })
                    }
                }
                "episodes" -> podFeed?.takeIf { it.isNotEmpty() }?.let { f ->
                    rows += Row.Header("Nouveaux épisodes", "Tout voir") { subsMode = "pod"; show(SUBS) }
                    f.indices.take(3).forEach { rows += episodeRow(f, it, true) }
                }
                "channels" -> subsFeed?.takeIf { it.isNotEmpty() }?.let { f ->
                    rows += Row.Header("Nouveautés de tes chaînes", "Tout voir") { subsMode = "yt"; show(HOME) }
                    f.take(4).forEach { rows += videoRow(it) }
                }
                "foryou" -> {
                    val fd = feed
                    if (Store.searches().isNotEmpty()) {
                        if (fd == null) loadFeed()
                        else if (fd.isNotEmpty()) {
                            rows += Row.Header("Pour toi", "Tout voir") { show(HOME) }
                            fd.take(4).forEach { rows += videoRow(it) }
                        }
                    }
                }
            }
        }
        if (rows.isNotEmpty()) rows += Row.Entry(
            "Personnaliser cet écran", "Choisir et ranger les sections de « Tout »", null, R.drawable.ic_settings,
            onClick = { customizeHome() }
        )
        if (rows.isEmpty()) {
            rows += Row.Note(
                "Bienvenue !\nTouche la loupe en bas pour chercher une vidéo, une musique ou un podcast. " +
                    "Cet écran se remplira avec ce que tu écoutes.",
                R.drawable.ic_search
            )
        }
    }

    // ——— Accueil ———

    /** « Reprendre » : vidéos et épisodes de podcast commencés, le plus récent d'abord. */
    private fun resumeRows(rows: MutableList<Row>, watched: List<Vid>) {
        val episodes = (Store.recentEpisodes() + podFeed.orEmpty()).distinctBy { it.audioUrl }
        val epById = episodes.associateBy { Pod.mediaId(it) }
        val vidById = watched.associateBy { it.url }
        // Ordre : lectures commencées (dernière écoutée d'abord), puis les autres vidéos vues
        val started = Store.startedIds().filter { it in epById || it in vidById }
        val ids = (started + watched.map { it.url }).distinct().take(14)
        if (ids.size < 2) return
        val cards = ids.mapNotNull { id ->
            vidById[id]?.let { v -> v.copy(meta = listOfNotNull(v.uploader, Yt.agoMs(v.date), resumeText(v.url)).joinToString(" · ")) }
                ?: epById[id]?.let { e ->
                    Vid(id, e.title, e.podcastTitle, null, e.image ?: e.podcastArt, e.duration,
                        meta = listOfNotNull("🎧 " + e.podcastTitle, resumeText(id)).joinToString(" · "))
                }
        }
        rows += Row.Header("Reprendre")
        rows += Row.Carousel(
            cards,
            onClick = { c ->
                val e = epById[c.url]
                if (e != null) {
                    val list = episodes.filter { it.feedUrl == e.feedUrl }.sortedByDescending { it.date }
                    playEpisodes(list, list.indexOf(e).coerceAtLeast(0))
                } else play(c.url)
            },
            onLong = { c ->
                val e = epById[c.url]
                if (e != null) episodeMenu(listOf(e), 0) else videoMenu(c)
            }
        )
    }

    private fun resumeText(id: String): String? {
        val pos = Store.position(id)
        return when {
            pos < 0 -> "Vu"
            pos > 0 -> "Reprise à " + Yt.formatDuration(pos / 1000)
            else -> null
        }
    }

    /** Ajoute « Reprise à 12:34 » ou « Vu » aux infos de la vidéo. */
    private fun withResume(v: Vid): Vid {
        val r = resumeText(v.url) ?: return v
        return v.copy(meta = listOfNotNull((v.meta ?: v.uploader)?.ifEmpty { null }, r).joinToString(" · "))
    }

    private fun videoRow(v: Vid) = Row.Video(withResume(v), onClick = { play(v.url) }, onLong = { videoMenu(v) }, fresh = unseen(v),
        onSwipe = { dir ->
            if (dir > 0) {
                Playback.addNext(Playback.QItem(v.title, v.uploader, v.thumb, ytUrl = v.url))
                snack("« ${v.title} » sera lu ensuite")
            } else markVideo(v, Store.position(v.url) == 0L)
        })

    /** Identifiants des chaînes suivies, relus à chaque rendu (pour les pastilles « pas regardée »). */
    private var seenCache: Set<String>? = null

    /** Pastille sur une vidéo : chaîne suivie, jamais commencée (ni marquée comme vue). */
    private fun unseen(v: Vid): Boolean {
        val subs = seenCache ?: Store.subs().mapNotNull { chanId(it.url) }.toHashSet().also { seenCache = it }
        val id = chanId(v.uploaderUrl) ?: return false
        return id in subs && Store.position(v.url) == 0L
    }

    private fun searchRow(item: InfoItem): Row? = when (item) {
        is StreamInfoItem -> videoRow(Yt.vid(item))
        is ChannelInfoItem -> {
            val c = Chan(item.url, item.name, Sources.bestThumb(item.thumbnails, 88))
            Row.Channel(
                c, Yt.subs(item.subscriberCount), Store.isSubscribed(c.url),
                onClick = { openChannel(c) }, onToggle = { toggleSub(c) }
            )
        }
        else -> null
    }

    private fun homeRows(rows: MutableList<Row>, showResume: Boolean = true) {
        val q = searchQuery
        if (q != null) {
            rows += Row.Header("Résultats pour « $q »", "Fermer") { clearSearch() }
            if (searchPending) { rows += Row.Note("Recherche…", R.drawable.ic_search); return }
            val pods = podResults
            val ytRows = searchResults.mapNotNull { searchRow(it) }
            // Chaînes et premières vidéos, puis les podcasts, puis le reste
            ytRows.take(4).forEach { rows += it }
            if (pods.isNotEmpty()) {
                rows += Row.Header("Podcasts")
                pods.take(4).forEach { rows += podRow(it) }
                rows += Row.Header("Vidéos")
            }
            ytRows.drop(4).forEach { rows += it }
            moreVideosRow(q)?.let { rows += it }
            return
        }
        val searches = Store.searches()
        val watched = Store.watched()
        if (searches.isNotEmpty()) {
            rows += Row.Header("Recherches récentes", "Effacer") {
                Store.clearSearches()
                feed = emptyList()
                render(HOME)
            }
            rows += Row.Chips(
                searches.take(15),
                onClick = { s -> query.setText(s); search(s) },
                onLong = { s -> Store.removeSearch(s); feed = null; render(HOME) }
            )
        }
        if (showResume && watched.isNotEmpty()) resumeRows(rows, watched)
        if (searches.isNotEmpty()) {
            rows += Row.Header("Pour toi")
            val f = feed
            if (f == null) {
                rows += Row.Note("Chargement…")
                loadFeed()
            } else f.forEach { rows += videoRow(it) }
        }
        if (searches.isEmpty() && watched.isEmpty()) {
            rows += Row.Note(
                "Cherche une vidéo ou une chaîne, ou colle un lien YouTube.\n" +
                    "L'accueil se remplira d'après tes recherches.",
                R.drawable.ic_search
            )
        }
    }

    /** Fil d'accueil : résultats des 3 dernières recherches, entremêlés. */
    private fun loadFeed() {
        if (feedJob?.isActive == true) return
        feedJob = lifecycleScope.launch {
            val qs = Store.searches().take(3)
            val lists = qs.map { q ->
                async {
                    runCatching { Yt.search(q, "videos").filterIsInstance<StreamInfoItem>().map(Yt::vid) }
                        .getOrDefault(emptyList())
                }
            }.awaitAll()
            val out = LinkedHashMap<String, Vid>()
            val max = lists.maxOfOrNull { it.size } ?: 0
            for (i in 0 until max) for (l in lists) l.getOrNull(i)?.let { out.putIfAbsent(it.url, it) }
            feed = out.values.take(45)
            refresherFor(HOME)?.isRefreshing = false
            render(HOME)
        }
    }

    // ——— Abonnements et chaînes ———

    private fun subsRows(rows: MutableList<Row>, strip: Boolean = true) {
        if (subsMode == "pod") {
            podcastSubsRows(rows)
            return
        }
        val subs = Store.subs()
        if (subs.isEmpty()) {
            rows += Row.Note(
                "Aucun abonnement pour l'instant.\nCherche une chaîne et touche « S'abonner », " +
                    "ou fais un appui long sur une vidéo puis « Voir la chaîne ».",
                R.drawable.ic_subs
            )
            return
        }
        if (strip) {
            rows += Row.Header("Mes chaînes")
            val (fresh, soft) = chanBadges(subs)
            rows += Row.Avatars(subs, onClick = { openChannel(it) }, onLong = { confirmUnsubscribe(it) }, lines = stripLines(subs.size), badges = fresh, softBadges = soft)
        }
        val fresh = subsFeed.orEmpty().filter { unseen(it) }
        if (fresh.isNotEmpty()) rows += Row.Header("Nouveautés · ${fresh.size} pas vues", "Tout marquer vu") {
            val before = fresh.associate { it.url to Store.position(it.url) }
            Store.setPositions(fresh.map { it.url }, -1)
            snack("${fresh.size} vidéos marquées comme vues") { restorePositions(before) }
            renderAll()
        } else rows += Row.Header("Nouveautés")
        val f = subsFeed
        when {
            f == null -> rows += Row.Note("Chargement…")
            f.isEmpty() -> rows += Row.Note("Rien de nouveau pour l'instant. Tire vers le bas pour actualiser.")
            else -> f.forEach { rows += videoRow(it) }
        }
    }

    private fun loadSubsFeed(force: Boolean = false) {
        if (subsJob?.isActive == true) return
        if (!force && subsFeed != null && System.currentTimeMillis() - subsFeedTime < 15 * 60_000) return
        val subs = Store.subs()
        if (subs.isEmpty()) {
            subsFeed = emptyList()
            refresherFor(SUBS)?.isRefreshing = false
            render(SUBS)
            return
        }
        subsJob = lifecycleScope.launch {
            val sem = Semaphore(4)
            val all = subs.map { c ->
                async { sem.withPermit { runCatching { Yt.latest(c.url) }.getOrDefault(emptyList()) } }
            }.awaitAll()
            subsFeed = all.flatten().distinctBy { it.url }.sortedByDescending { it.date }.take(150)
            subsFeedTime = System.currentTimeMillis()
            refresherFor(SUBS)?.isRefreshing = false
            render(SUBS)
        }
    }

    // ——— Podcasts ———

    private fun podRow(p: Podcast) = Row.Channel(
        Chan(p.feedUrl, p.title, p.artwork), p.author, Store.isPodSubscribed(p.feedUrl),
        onClick = { openPodcast(p) }, onToggle = { togglePodcast(p) }, kind = "Podcast"
    )

    private fun episodeRow(list: List<Episode>, i: Int, showPodcast: Boolean): Row {
        val e = list[i]
        val pos = Store.position(Pod.mediaId(e))
        val state = when {
            pos < 0 -> "Écouté"
            pos > 0 -> "Reprendre à " + Yt.formatDuration(pos / 1000)
            else -> null
        }
        val sub = listOfNotNull(
            if (showPodcast) e.podcastTitle else null, Pod.ago(e.date),
            Yt.formatDuration(e.duration).ifEmpty { null }, state
        ).joinToString(" · ")
        val key = Pod.mediaId(e)
        val sl = sel?.takeIf { it.episodes }
        return selRow(list, i, Row.Entry(
            (if (pos == 0L) "● " else "") + e.title, sub, e.image ?: e.podcastArt, R.drawable.ic_audio,
            onClick = { if (sl != null) selToggle(key, e, list, i) else playEpisodes(list, i) },
            onLong = { if (sl != null) selRange(list, i) else selStart(true, list, i) },
            dim = pos < 0, tile = true, selected = sl?.keys?.contains(key) == true,
            progress = if (pos > 0 && e.duration > 0) pos / (e.duration * 1000f) else 0f,
            playing = player.currentMediaItem?.mediaId == key,
            onMore = if (sl != null) null else ({ episodeMenu(list, i) }),
            onSwipe = if (sl != null) null else ({ dir ->
                if (dir > 0) {
                    Playback.addNext(Playback.QItem(e.title, e.podcastTitle, e.image ?: e.podcastArt, uri = e.audioUrl, mediaId = key))
                    snack("« ${e.title} » sera lu ensuite")
                } else markAll(listOf(e), Store.position(key) >= 0L)
            })
        ))
    }

    // ——— Tri et filtre des épisodes ———

    private val podFilters = listOf("all" to "Tous", "unplayed" to "Non écoutés", "started" to "En cours", "played" to "Écoutés")
    private val podSorts = listOf("new" to "Plus récents", "old" to "Plus anciens", "long" to "Plus longs", "short" to "Plus courts")

    private fun sortFilter(eps: List<Episode>, sort: Boolean = true): List<Episode> {
        val f = Settings.podFilter
        val kept = if (f == "all") eps else eps.filter {
            val pos = Store.position(Pod.mediaId(it))
            when (f) {
                "unplayed" -> pos >= 0
                "started" -> pos > 0
                "played" -> pos < 0
                else -> true
            }
        }
        if (!sort) return kept
        return when (Settings.podSort) {
            "old" -> kept.sortedBy { it.date }
            "long" -> kept.sortedByDescending { it.duration }
            "short" -> kept.sortedBy { it.duration.takeIf { d -> d > 0 } ?: Long.MAX_VALUE }
            else -> kept.sortedByDescending { it.date }
        }
    }

    /** Bulles de filtre (et de tri sur la page d'un podcast). */
    private fun episodeControls(rows: MutableList<Row>, withSort: Boolean) {
        val curF = podFilters.first { it.first == Settings.podFilter }.second
        rows += Row.Chips(podFilters.map { it.second }, onClick = { label ->
            Settings.podFilter = podFilters.first { it.second == label }.first
            renderAll()
        }, onLong = {}, selected = setOf(curF))
        if (withSort) {
            val curS = podSorts.firstOrNull { it.first == Settings.podSort }?.second ?: podSorts[0].second
            rows += Row.Chips(podSorts.map { it.second }, onClick = { label ->
                Settings.podSort = podSorts.first { it.second == label }.first
                renderAll()
            }, onLong = {}, selected = setOf(curS))
        }
    }

    private fun markAll(eps: List<Episode>, played: Boolean) {
        val ids = eps.map { Pod.mediaId(it) }
        val before = ids.associateWith { Store.position(it) }
        Store.setPositions(ids, if (played) -1 else 0)
        val what = if (eps.size == 1) "Épisode marqué" else "${eps.size} épisodes marqués"
        snack(if (played) "$what comme écouté" + (if (eps.size > 1) "s" else "") else "$what comme non écouté" + (if (eps.size > 1) "s" else "")) {
            restorePositions(before)
        }
        renderAll()
    }

    private fun markVideo(v: Vid, seen: Boolean) {
        val before = mapOf(v.url to Store.position(v.url))
        Store.setPosition(v.url, if (seen) -1 else 0)
        snack(if (seen) "Marquée comme vue" else "Marquée comme pas vue") { restorePositions(before) }
        renderAll()
    }

    /** Remet les positions d'avant (bouton « Annuler »). */
    private fun restorePositions(before: Map<String, Long>) {
        before.entries.groupBy { it.value }.forEach { (pos, list) -> Store.setPositions(list.map { it.key }, pos) }
        renderAll()
    }

    private fun markAllMenu(all: List<Episode>, shown: List<Episode>) {
        val opts = mutableListOf(
            Opt(R.drawable.ic_play, "Tout marquer comme écouté") { markAll(all, true) },
            Opt(R.drawable.ic_retry, "Tout marquer comme non écouté") { markAll(all, false) }
        )
        if (shown.size != all.size) {
            opts += Opt(R.drawable.ic_play, "Marquer les ${shown.size} affichés comme écoutés") { markAll(shown, true) }
        }
        sheet("Marquer les épisodes", null, opts)
    }

    // ——— Radio en direct ———

    private fun playRadio(list: List<Radio.Station>, index: Int) {
        val items = list.map { st ->
            MediaItem.Builder()
                .setUri(st.url)
                .setMediaId(st.mediaId)
                .setMimeType("audio/mpeg")
                .setMediaMetadata(
                    MediaMetadata.Builder().setTitle(st.name).setArtist("En direct · ${st.group}").build()
                )
                .build()
        }
        startLocal(items, index, audio = true)
        snack("${list[index].name} en direct")
    }

    private fun radioRows(rows: MutableList<Row>) {
        val playing = player.currentMediaItem?.mediaId
        rows += Row.Header("Radio en direct", "Webradios FIP") { radioMenu() }
        rows += Row.Quick(Radio.main.mapIndexed { i, st ->
            Row.QuickItem((if (st.mediaId == playing) "▶ " else "") + st.name, st.art, R.drawable.ic_radio, { playRadio(Radio.main, i) })
        })
    }

    private fun radioMenu() {
        sheet("Webradios FIP", "En direct, sans pub", Radio.fip.mapIndexed { i, st ->
            Opt(R.drawable.ic_radio, st.name) { playRadio(Radio.fip, i) }
        })
    }

    private fun podcastSubsRows(rows: MutableList<Row>) {
        val addRss = Row.Entry(
            "Ajouter un flux RSS…",
            "Adresse d'un flux, ou lien d'une page (Acast, site du podcast, Apple Podcasts…)",
            null, R.drawable.ic_add, onClick = { askRssUrl() }
        )
        val q = podQuery
        if (q != null) {
            rows += Row.Header("Résultats pour « $q »", "Fermer") { clearSearch() }
            val res = podResults2
            when {
                res == null -> rows += Row.Note("Recherche…")
                res.isEmpty() -> rows += Row.Note(
                    "Aucun podcast ni flux trouvé.\nEssaie d'autres mots, ou colle directement l'adresse du flux RSS."
                )
                else -> {
                    res.forEach { rows += podRow(it) }
                    if (podMoreFor != q && !looksLikeLink(q)) rows += moreRow("pods", "Plus de podcasts") {
                        val more = Pod.search(q, more = true)
                        if (podQuery != q) return@moreRow
                        val known = res.map { it.feedUrl }.toHashSet()
                        val add = more.filter { it.feedUrl !in known }
                        podMoreFor = q
                        if (add.isEmpty()) snack("Pas d'autres podcasts") else podResults2 = res + add
                    }
                }
            }
            return
        }
        val pods = Store.podcasts()
        if (pods.isEmpty()) {
            rows += Row.Note(
                "Aucun podcast pour l'instant.\nTouche la loupe en bas pour chercher un podcast, " +
                    "ou ajoute directement l'adresse de son flux RSS.",
                R.drawable.ic_headphones
            )
            rows += addRss
            radioRows(rows)
            return
        }
        quickPodcasts()?.let { rows += it }
        deviceRows(rows, "podcast")
        quickOpenedRows(rows, setOf("podcast"))
        // Pastilles : nouvel épisode depuis la dernière ouverture, ou épisodes récents pas tout écoutés
        val (fresh, soft) = podBadges()
        laterRows(rows)
        rows += Row.Header("Mes podcasts")
        rows += Row.Avatars(
            pods.map { Chan(it.feedUrl, it.title, it.artwork) },
            onClick = { c -> pods.firstOrNull { it.feedUrl == c.url }?.let { openPodcast(it) } },
            onLong = { c -> pods.firstOrNull { it.feedUrl == c.url }?.let { confirmUnsubscribePodcast(it) } },
            // Podcasts seulement : 2 ou 3 rangées pour en voir beaucoup d'un coup
            lines = stripLines(pods.size),
            badges = fresh,
            softBadges = soft
        )
        radioRows(rows)
        suggestPodcasts(rows)
        rows += Row.Header("Nouveaux épisodes")
        val f = podFeed
        when {
            f == null -> rows += Row.Note("Chargement…")
            f.isEmpty() -> rows += Row.Note("Aucun épisode trouvé. Tire vers le bas pour actualiser.")
            else -> {
                episodeControls(rows, false)
                val shown = sortFilter(f, sort = false)
                if (shown.isEmpty()) rows += Row.Note("Aucun épisode dans ce filtre.")
                shown.indices.forEach { rows += episodeRow(shown, it, true) }
            }
        }
        rows += addRss
    }

    private fun loadPodFeed(force: Boolean = false) {
        if (podFeedJob?.isActive == true) return
        if (!force && podFeed != null && System.currentTimeMillis() - podFeedTime < 15 * 60_000) return
        val pods = Store.podcasts()
        if (pods.isEmpty()) {
            podFeed = emptyList()
            refresherFor(SUBS)?.isRefreshing = false
            render(SUBS)
            return
        }
        podFeedJob = lifecycleScope.launch {
            val sem = Semaphore(4)
            val all = pods.map { p ->
                async { sem.withPermit { runCatching { Pod.feed(p.feedUrl).second.take(30) }.getOrDefault(emptyList()) } }
            }.awaitAll()
            podFeed = all.flatten().sortedByDescending { it.date }.take(150)
            podFeedTime = System.currentTimeMillis()
            refresherFor(SUBS)?.isRefreshing = false
            render(SUBS)
        }
    }

    private fun openPodcast(p: Podcast) {
        val page = pager.currentItem
        if (channelPage?.page == page) channelPage = null
        Store.setPodOpened(p.feedUrl)
        Store.addOpened("podcast", p.feedUrl, p.title, p.author, p.artwork)
        val pp = PodPage(page, p)
        podPage = pp
        renderPhys(page)
        lists[page]?.scrollToPosition(0)
        podJob?.cancel()
        podJob = lifecycleScope.launch {
            try {
                val (info, eps) = Pod.feed(p.feedUrl)
                pp.podcast = info.copy(artwork = info.artwork ?: p.artwork, author = info.author ?: p.author)
                pp.episodes = eps
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e("Lecteur", "Podcast", e)
                pp.error = e.message ?: "flux illisible"
            }
            if (podPage === pp) renderPhys(pp.page)
        }
    }

    private fun closePodcast() {
        val p = podPage?.page ?: return
        podPage = null
        podJob?.cancel()
        renderPhys(p)
    }

    private fun podcastRows(pp: PodPage, rows: MutableList<Row>) {
        val p = pp.podcast
        rows += Row.ChannelHeader(Chan(p.feedUrl, p.title, p.artwork), p.author, Store.isPodSubscribed(p.feedUrl), square = true) {
            togglePodcast(pp.podcast)
        }
        val eps = pp.episodes
        when {
            pp.error != null -> rows += Row.Note("Impossible de lire ce flux : ${pp.error}\nVérifie que c'est bien l'adresse d'un flux RSS.")
            eps == null -> rows += Row.Note("Chargement…")
            eps.isEmpty() -> rows += Row.Note("Aucun épisode.")
            else -> {
                val unplayed = eps.count { Store.position(Pod.mediaId(it)) >= 0 }
                val shown = sortFilter(eps)
                rows += Row.Header("${eps.size} épisodes · $unplayed non écoutés", "Marquer…") { markAllMenu(eps, shown) }
                episodeControls(rows, true)
                if (shown.isEmpty()) rows += Row.Note("Aucun épisode dans ce filtre.")
                shown.indices.forEach { rows += episodeRow(shown, it, false) }
            }
        }
    }

    private fun togglePodcast(p: Podcast) {
        if (Store.isPodSubscribed(p.feedUrl)) {
            Store.unsubscribePodcast(p.feedUrl)
            snack("Désabonné de ${p.title}") { if (!Store.isPodSubscribed(p.feedUrl)) togglePodcast(p) }
        } else {
            val best = podPage?.podcast?.takeIf { it.feedUrl == p.feedUrl } ?: p
            Store.subscribePodcast(best)
            snack("Abonné à ${best.title}")
        }
        podFeed = null
        renderAll()
        loadPodFeed()
    }

    /** Plus de boîte de confirmation : on se désabonne, et « Annuler » dans le bandeau le rétablit. */
    private fun confirmUnsubscribePodcast(p: Podcast) = sheet(p.title, p.author, listOf(
        Opt(R.drawable.ic_podcast, "Ouvrir le podcast") { openPodcast(p) },
        Opt(R.drawable.ic_close, "Se désabonner") { togglePodcast(p) }
    ))

    private fun askRssUrl() {
        val d = resources.displayMetrics.density
        val input = EditText(this).apply {
            hint = "Nom du podcast, ou https://…"
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_URI
            imeOptions = EditorInfo.IME_ACTION_SEARCH
            setSingleLine()
        }
        val box = android.widget.FrameLayout(this).apply {
            setPadding((24 * d).toInt(), (8 * d).toInt(), (24 * d).toInt(), 0)
            addView(input)
        }
        val dlg = MaterialAlertDialogBuilder(this)
            .setTitle("Rechercher un podcast")
            .setMessage("Des mots-clés (annuaires Apple Podcasts et fyyd), l'adresse d'un flux RSS, ou le lien d'une page web du podcast.")
            .setView(box)
            .setPositiveButton("Chercher") { _, _ -> runPodSearch(input.text.toString()) }
            .setNegativeButton("Annuler", null)
            .create()
        input.setOnEditorActionListener { _, id, _ ->
            if (id == EditorInfo.IME_ACTION_SEARCH) { dlg.dismiss(); runPodSearch(input.text.toString()); true } else false
        }
        dlg.show()
    }

    private fun looksLikeLink(t: String) =
        t.startsWith("http://") || t.startsWith("https://") || (!t.contains(' ') && Regex("^[\\w.-]+\\.[a-z]{2,}(/.*)?$").matches(t))

    private fun runPodSearch(raw: String) {
        val text = raw.trim()
        if (text.isEmpty()) return
        if (looksLikeLink(text)) {
            discoverAndOpen(text)
            return
        }
        podQuery = text
        podResults2 = null
        podMoreFor = null
        subsMode = "pod"
        podPage?.takeIf { it.page == 0 }?.let { podPage = null }
        show(SUBS)
        render(SUBS)
        podSearchJob?.cancel()
        podSearchJob = lifecycleScope.launch {
            busy(true)
            podResults2 = try {
                Pod.search(text)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                snack("Recherche impossible : ${e.message}")
                emptyList()
            } finally {
                busy(false)
            }
            render(SUBS)
        }
    }

    private fun clearPodSearch() {
        podQuery = null
        podResults2 = null
        podSearchJob?.cancel()
        render(SUBS)
    }

    /** Ouvre le flux RSS trouvé derrière un lien (flux direct, page web, Apple Podcasts). */
    private fun discoverAndOpen(raw: String) {
        val url = if (raw.startsWith("http")) raw else "https://$raw"
        lifecycleScope.launch {
            busy(true)
            try {
                val host = Uri.parse(url).host.orEmpty()
                val closed = listOf("spotify.", "deezer.", "podcasts.google.", "music.amazon.", "castbox.", "audible.")
                    .any { host.contains(it) }
                // Appli fermée : on cherche le même podcast dans les annuaires ouverts
                val bridged = if (closed) Pod.bridge(url) else emptyList()
                val feeds = if (closed) bridged.map { it.feedUrl } else Pod.discover(url)
                val viaTitle = if (!closed && feeds.isEmpty()) runCatching { Pod.bridge(url) }.getOrDefault(emptyList()) else emptyList()
                when {
                    bridged.size == 1 -> openPodcast(bridged[0])
                    bridged.size > 1 || viaTitle.isNotEmpty() -> {
                        podQuery = "lien partagé"
                        podResults2 = bridged.ifEmpty { viaTitle }
                        subsMode = "pod"
                        show(SUBS)
                    }
                    feeds.isEmpty() -> snack(
                        if (closed) "Ce podcast n'a pas de flux public : il n'est disponible que dans son appli"
                        else "Aucun flux RSS trouvé à cette adresse"
                    )
                    feeds.size == 1 -> openPodcast(Podcast(feeds[0], "Podcast", null, null))
                    else -> {
                        podQuery = url
                        podResults2 = feeds.map { Podcast(it, it.substringAfter("://"), "Flux trouvé sur la page", null) }
                        subsMode = "pod"
                        show(SUBS)
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                snack("Impossible d'ouvrir ce lien : ${e.message}")
            } finally {
                busy(false)
            }
        }
    }

    private fun playEpisodes(all: List<Episode>, at: Int) {
        val first = all.getOrNull(at) ?: return
        Store.addRecentEpisode(first)
        // À la fin d'un épisode on enchaîne sur le suivant du même podcast (le plus récent après lui),
        // jamais sur un plus ancien ni sur un épisode déjà écouté : les listes sont rangées du plus
        // récent au plus ancien, et « le suivant à l'écran » était un vieil épisode.
        val newestFirst = all.size > 1 && all.zipWithNext().count { (a, b) -> a.date >= b.date } * 2 > all.size - 1
        val rest = if (newestFirst) all.filter { it.feedUrl == first.feedUrl && it.date > first.date }.sortedBy { it.date }
            else all.drop(at + 1)
        val list = listOf(first) + rest.filter { it.audioUrl != first.audioUrl && Store.position(Pod.mediaId(it)) >= 0 }
            .distinctBy { it.audioUrl }.take(30)
        val index = 0
        list.forEach { Playback.episodes[Pod.mediaId(it)] = it }
        val items = list.map { e ->
            MediaItem.Builder()
                .setUri(e.audioUrl)
                .setMediaId(Pod.mediaId(e))
                .setMediaMetadata(
                    MediaMetadata.Builder()
                        .setTitle(e.title)
                        .setArtist(e.podcastTitle)
                        .setArtworkUri((e.image ?: e.podcastArt)?.let(Uri::parse))
                        .build()
                )
                .build()
        }
        val start = Store.position(Pod.mediaId(list[index])).coerceAtLeast(0)
        loadJob?.cancel()
        Playback.startedLocal()
        list.forEach { e ->
            if (e.description != null || e.chapters.isNotEmpty())
                Playback.setInfo(Pod.mediaId(e), Playback.Info(e.description, true, e.chapters))
        }
        PlayerHolder.videoMode = false
        PlayerHolder.setVideoEnabled(player, false)
        player.setMediaItems(items, index, start)
        player.prepare()
        player.play()
        refreshUi()
    }

    private fun downloadEpisode(e: Episode) {
        if (Build.VERSION.SDK_INT < 29 &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.WRITE_EXTERNAL_STORAGE) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            storagePerm.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
            return
        }
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) notifPerm.launch(Manifest.permission.POST_NOTIFICATIONS)
        DownloadService.startDirect(this, e.audioUrl, e.title, e.podcastTitle, e.image ?: e.podcastArt)
        Snackbar.make(root, "Téléchargement ajouté", Snackbar.LENGTH_LONG)
            .setAnchorView(if (bottomNav.isVisible) bottomNav else null)
            .setAction("Voir") { show(OFFLINE) }
            .show()
    }

    // ——— Banc d'essai des écrans (appelé seulement par les tests de capture) ———

    internal fun apercu(what: String, eps: List<Episode> = emptyList(), tracks: List<Track> = emptyList(), vids: List<Vid> = emptyList()) {
        when (what) {
            "data" -> {
                podFeedJob?.cancel(); podFeed = eps; podFeedTime = System.currentTimeMillis()
                feedJob?.cancel(); feed = vids
                subsFeed = vids.reversed(); subsFeedTime = System.currentTimeMillis()
            }
            "home" -> { podPage = null; channelPage = null; musicStack.clear(); settingsOpen = false; show(ALL) }
            "music" -> { podPage = null; musicStack.clear(); settingsOpen = false; show(MUSIC) }
            "videos" -> { podPage = null; musicStack.clear(); settingsOpen = false; show(HOME) }
            "podcasts" -> { podPage = null; musicStack.clear(); settingsOpen = false; subsMode = "pod"; show(SUBS) }
            "podcast" -> {
                val pp = PodPage(pager.currentItem, Store.podcasts().first())
                pp.episodes = eps
                podJob?.cancel()
                podPage = pp
            }
            "album" -> {
                podPage = null
                show(MUSIC)
                musicStack += MPage.AlbumP(Store.savedAlbums().first()).also { it.tracks = tracks }
            }
            "settings" -> settingsOpen = true
            // Barre des blocs : n'affiche que la deuxième section de la page (puis tout réafficher)
            "fold" -> {
                renderAll()
                pageBlocks[pager.currentItem]?.let { (page, items) ->
                    blockSession[page] = HashMap(items.mapIndexed { i, b -> b.key to (i == 1) }.toMap())
                }
            }
            "unfold" -> blockSession.clear()
            "search" -> if (!searchOpen) toggleSearch()
            "nosearch" -> if (searchOpen) toggleSearch()
            // Bulle de recherche avec des résultats d'exemple (sans réseau)
            "livesearch" -> {
                if (!searchOpen) toggleSearch()
                val q = "orelsan"
                query.setText(q)
                ui.removeCallbacks(liveRunnable)
                liveJob?.cancel()
                liveQ = q
                liveSugg = q to listOf("orelsan la fête est finie", "orelsan san", "orelsan concert", "orelsan civilisation")
                liveMusic = q to Music.SearchResult(tracks, Store.savedAlbums().take(2), emptyList(), emptyList())
                liveYt = q to emptyList()
                livePods = q to Store.podcasts().take(2)
                updatePanel()
            }
        }
        renderAll()
        refreshUi()
    }

    // ——— Sélection multiple ———

    private fun keyOf(o: Any): String = when (o) {
        is Episode -> Pod.mediaId(o)
        is OffItem -> o.uri.toString()
        else -> o.toString()
    }

    private fun selStart(episodes: Boolean, list: List<Any>, i: Int) {
        val s0 = Sel(episodes, list)
        sel = s0
        val o = list[i]
        s0.keys += keyOf(o)
        s0.items[keyOf(o)] = o
        s0.last = i
        vibrate()
        armDrag(list, i)
        updateSelBar()
        renderAll()
    }

    private fun selToggle(key: String, o: Any, list: List<Any>, i: Int) {
        val s0 = sel ?: return
        if (!s0.keys.remove(key)) {
            s0.keys += key
            s0.items[key] = o
            s0.last = list.indexOfFirst { keyOf(it) == key }.takeIf { it >= 0 && list === s0.universe } ?: i
        } else s0.items.remove(key)
        if (s0.keys.isEmpty()) selEnd() else { updateSelBar(); renderAll() }
    }

    /** Appui long pendant la sélection : coche tout entre le dernier coché et celui-ci. */
    private fun selRange(list: List<Any>, i: Int) {
        val s0 = sel ?: return
        val from = if (s0.last in list.indices) s0.last else i
        for (j in minOf(from, i)..maxOf(from, i)) {
            val o = list[j]
            s0.keys += keyOf(o)
            s0.items[keyOf(o)] = o
        }
        s0.last = i
        vibrate()
        armDrag(list, i)
        updateSelBar()
        renderAll()
    }

    // ——— Glisser pour sélectionner : appui long, puis on fait glisser le doigt sans le lever ———

    private class DragSel(val list: List<Any>, val anchor: Int, val base: Set<String>, val baseItems: Map<String, Any>) {
        var engaged = false
        var cur = -1
        var x = 0f; var y = 0f
        var downX = Float.NaN; var downY = Float.NaN
    }
    private var dragSel: DragSel? = null
    private val selRows = java.util.WeakHashMap<Row, Pair<List<Any>, Int>>()

    private fun <T : Row> selRow(list: List<Any>, i: Int, r: T): T { selRows[r] = list to i; return r }

    private fun armDrag(list: List<Any>, i: Int) {
        val s0 = sel ?: return
        dragSel = DragSel(list, i, s0.keys.toSet(), LinkedHashMap(s0.items))
    }

    private val dragScroll = object : Runnable {
        override fun run() {
            val g = dragSel ?: return
            if (!g.engaged) return
            val rv = lists[pager.currentItem] ?: return
            val r = android.graphics.Rect()
            rv.getGlobalVisibleRect(r)
            val edge = 72 * resources.displayMetrics.density
            val dy = when {
                g.y < r.top + edge -> -((r.top + edge - g.y) / edge * 28).toInt().coerceAtLeast(6)
                g.y > r.bottom - edge -> ((g.y - (r.bottom - edge)) / edge * 28).toInt().coerceAtLeast(6)
                else -> 0
            }
            if (dy != 0) { rv.scrollBy(0, dy); dragUpdate() }
            rv.postOnAnimation(this)
        }
    }

    /** Coche tout entre l'élément de départ et celui sous le doigt (en plus de ce qui était déjà coché). */
    private fun dragUpdate() {
        val g = dragSel ?: return
        val s0 = sel ?: return
        val rv = lists[pager.currentItem] ?: return
        val loc = IntArray(2); rv.getLocationOnScreen(loc)
        val child = rv.findChildViewUnder(g.x - loc[0], g.y - loc[1]) ?: return
        val pos = rv.getChildAdapterPosition(child).takeIf { it >= 0 } ?: return
        val row = adapters[pager.currentItem].rowAt(pos) ?: return
        val (l, i) = selRows[row] ?: return
        if (l !== g.list || i == g.cur) return
        g.cur = i
        s0.keys.clear(); s0.items.clear()
        s0.keys += g.base
        s0.items.putAll(g.baseItems)
        for (j in minOf(g.anchor, i)..maxOf(g.anchor, i)) {
            val o = g.list[j]
            s0.keys += keyOf(o); s0.items[keyOf(o)] = o
        }
        s0.last = i
        tick()
        updateSelBar()
        renderPhys(pager.currentItem)
    }

    /** Rend true si le geste est pris par la sélection au glisser. */
    private fun dragTouch(ev: MotionEvent): Boolean {
        val g = dragSel ?: return false
        if (sel == null) { dragSel = null; return false }
        when (ev.actionMasked) {
            MotionEvent.ACTION_MOVE -> {
                if (g.downX.isNaN()) { g.downX = ev.rawX; g.downY = ev.rawY }
                g.x = ev.rawX; g.y = ev.rawY
                if (!g.engaged) {
                    val slop = 12 * resources.displayMetrics.density
                    if (abs(ev.rawX - g.downX) < slop && abs(ev.rawY - g.downY) < slop) return false
                    g.engaged = true
                    // La liste et les pages ne doivent plus bouger : on leur annule le geste
                    val c = MotionEvent.obtain(ev).apply { action = MotionEvent.ACTION_CANCEL }
                    super.dispatchTouchEvent(c); c.recycle()
                    lists[pager.currentItem]?.postOnAnimation(dragScroll)
                }
                dragUpdate()
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                dragSel = null
                return g.engaged
            }
            MotionEvent.ACTION_DOWN -> { dragSel = null; return false }
        }
        return g.engaged
    }

    private fun selEnd() {
        sel = null
        updateSelBar()
        renderAll()
    }

    private fun vibrate() {
        if (!Settings.haptics) return
        try { root.performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS) } catch (_: Exception) {}
    }

    @Suppress("UNCHECKED_CAST")
    private fun selEpisodes(): List<Episode> = sel?.items?.values?.filterIsInstance<Episode>() ?: emptyList()
    private fun selFiles(): List<OffItem> = sel?.items?.values?.filterIsInstance<OffItem>() ?: emptyList()

    private fun updateSelBar() {
        val bar = findViewById<View>(R.id.selBar)
        val s0 = sel
        bar.isVisible = s0 != null
        updateBlockBar()
        findViewById<View>(R.id.topBar).isVisible = s0 == null && !fullscreen
        if (s0 == null) return
        val n = s0.keys.size
        findViewById<TextView>(R.id.selCount).text = "$n sélectionné" + if (n > 1) "s" else ""
        val a = findViewById<ImageButton>(R.id.selA)
        val b = findViewById<ImageButton>(R.id.selB)
        val c = findViewById<ImageButton>(R.id.selC)
        findViewById<View>(R.id.selClose).setOnClickListener { selEnd() }
        b.setOnClickListener { selQueue() }
        findViewById<View>(R.id.selMore).setOnClickListener { selMenu() }
        if (s0.episodes) {
            a.setImageResource(R.drawable.ic_check)
            a.contentDescription = "Marquer comme écouté"
            a.setOnClickListener { selMark(true) }
            c.setImageResource(R.drawable.ic_download)
            c.contentDescription = "Télécharger"
            c.setOnClickListener { selDownload() }
        } else {
            a.setImageResource(R.drawable.ic_play)
            a.contentDescription = "Lire la sélection"
            a.setOnClickListener { selPlayFiles() }
            c.setImageResource(R.drawable.ic_delete)
            c.contentDescription = "Supprimer"
            c.setOnClickListener { selDelete() }
        }
        listOf(a, b, c).forEach { btn ->
            btn.setOnLongClickListener { snack(btn.contentDescription.toString()); true }
        }
    }

    private fun selMark(played: Boolean) {
        val eps = selEpisodes()
        Store.setPositions(eps.map { Pod.mediaId(it) }, if (played) -1 else 0)
        snack("${eps.size} marqué" + (if (eps.size > 1) "s" else "") + if (played) " comme écouté" else " comme non écouté")
        selEnd()
    }

    private fun selQueue() {
        val s0 = sel ?: return
        if (s0.episodes) selEpisodes().forEach { e ->
            Playback.addLast(Playback.QItem(e.title, e.podcastTitle, e.image ?: e.podcastArt, uri = e.audioUrl, mediaId = Pod.mediaId(e)))
        } else selFiles().forEach { d ->
            Playback.addLast(Playback.QItem(d.title, d.uploader, d.thumb, uri = d.uri.toString()))
        }
        snack("${s0.keys.size} ajouté(s) à la file (${Playback.queue.size})")
        selEnd()
    }

    private fun selDownload() {
        val eps = selEpisodes()
        eps.forEach { downloadEpisode(it) }
        if (eps.size > 1) snack("${eps.size} téléchargements ajoutés")
        selEnd()
    }

    private fun selPlayFiles() {
        val files = selFiles()
        if (files.isEmpty()) return
        selEnd()
        playDownloads(files, 0, files.none { it.video })
    }

    private fun selDelete() {
        val files = selFiles()
        MaterialAlertDialogBuilder(this)
            .setTitle("Supprimer ${files.size} fichier" + (if (files.size > 1) "s" else "") + " ?")
            .setMessage("Ils seront supprimés du téléphone.")
            .setPositiveButton("Supprimer") { _, _ ->
                files.forEach { deleteFile(it) }
                selEnd()
            }
            .setNegativeButton("Annuler", null)
            .show()
    }

    private fun selMenu() {
        val s0 = sel ?: return
        val opts = mutableListOf<Opt>()
        opts += Opt(R.drawable.ic_check, "Tout sélectionner (${s0.universe.size})") {
            s0.universe.forEach { o -> s0.keys += keyOf(o); s0.items[keyOf(o)] = o }
            updateSelBar(); renderAll()
        }
        if (s0.episodes) {
            // Gagner du temps : tout ce qui est sorti avant (et la sélection) passe en écouté
            val chosen = selEpisodes()
            if (chosen.isNotEmpty()) {
                val pool = (podPage?.episodes.orEmpty() + s0.universe.filterIsInstance<Episode>() + podFeed.orEmpty()).distinctBy { it.audioUrl }
                val older = chosen.groupBy { it.feedUrl }.flatMap { (feed, es) ->
                    val newest = es.maxOf { it.date }
                    pool.filter { it.feedUrl == feed && it.date <= newest }
                }.distinctBy { it.audioUrl }
                val label = if (chosen.size == 1) "Marquer comme écoutés celui-ci et tous ceux d'avant" else "Marquer comme écoutés la sélection et tous ceux d'avant"
                opts += Opt(R.drawable.ic_check, "$label (${older.size})") { sel = null; updateSelBar(); markAll(older, true) }
            }
            opts += Opt(R.drawable.ic_check, "Marquer comme écouté") { selMark(true) }
            opts += Opt(R.drawable.ic_retry, "Marquer comme non écouté") { selMark(false) }
            opts += Opt(R.drawable.ic_download, "Télécharger") { selDownload() }
            opts += Opt(R.drawable.ic_queue, "Ajouter à la file d'attente") { selQueue() }
            opts += Opt(R.drawable.ic_playlist_add, "Écouter plus tard") {
                val eps = selEpisodes(); Store.addLater(eps)
                snack("${eps.size} ajouté" + (if (eps.size > 1) "s" else "") + " à « À écouter »"); selEnd()
            }
            val eps = selEpisodes()
            if (eps.size == 1) {
                val list = s0.universe.filterIsInstance<Episode>()
                val idx = list.indexOfFirst { Pod.mediaId(it) == Pod.mediaId(eps[0]) }
                if (idx >= 0) opts += Opt(R.drawable.ic_more_vert, "Autres options de l'épisode…") { selEnd(); episodeMenu(list, idx) }
            }
        } else {
            opts += Opt(R.drawable.ic_play, "Lire la sélection") { selPlayFiles() }
            opts += Opt(R.drawable.ic_queue, "Ajouter à la file d'attente") { selQueue() }
            opts += Opt(R.drawable.ic_delete, "Supprimer du téléphone") { selDelete() }
            val files = selFiles()
            if (files.size == 1) {
                val list = s0.universe.filterIsInstance<OffItem>()
                val idx = list.indexOfFirst { it.uri == files[0].uri }
                if (idx >= 0) opts += Opt(R.drawable.ic_more_vert, "Autres options du fichier…") { selEnd(); downloadMenu(list, idx) }
            }
        }
        sheet("${s0.keys.size} sélectionné(s)", "Astuce : appui long puis glisser le doigt pour cocher plusieurs éléments d'un coup", opts)
    }

    private fun episodeMenu(list: List<Episode>, i: Int) {
        val e = list[i]
        val id = Pod.mediaId(e)
        val done = Store.position(id) < 0
        sheet(
            e.title, e.podcastTitle, listOf(
                Opt(R.drawable.ic_headphones, "Écouter") { playEpisodes(list, i) },
                Opt(R.drawable.ic_retry, "Écouter depuis le début") {
                    Store.setPosition(id, 0)
                    playEpisodes(list, i)
                },
                Opt(R.drawable.ic_queue, "Ajouter à la file d'attente") {
                    Playback.addLast(Playback.QItem(e.title, e.podcastTitle, e.image ?: e.podcastArt, uri = e.audioUrl, mediaId = id))
                    snack("Ajouté à la file (${Playback.queue.size})")
                },
                Opt(R.drawable.ic_download, "Télécharger l'épisode") { downloadEpisode(e) },
                if (Store.isLater(e.audioUrl)) Opt(R.drawable.ic_close, "Retirer de « À écouter »") { Store.removeLater(e.audioUrl); renderAll() }
                else Opt(R.drawable.ic_playlist_add, "Écouter plus tard") { Store.addLater(listOf(e)); snack("Ajouté à « À écouter »"); renderAll() },
                Opt(R.drawable.ic_play, if (done) "Marquer comme non écouté" else "Marquer comme écouté") { markAll(listOf(e), !done) },
                Opt(R.drawable.ic_play, "Marquer celui-ci et les plus anciens comme écoutés") {
                    val all = podPage?.episodes?.takeIf { l -> l.any { it.audioUrl == e.audioUrl } } ?: list
                    markAll(all.filter { it.feedUrl == e.feedUrl && it.date <= e.date }, true)
                },
                Opt(R.drawable.ic_share, "Partager le lien") {
                    startActivity(
                        Intent.createChooser(
                            Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, e.audioUrl),
                            e.title
                        )
                    )
                }
            )
        )
    }

    private fun openChannel(c: Chan) {
        Store.setChanOpened(c.url)
        Store.addOpened("channel", c.url, c.name, "Chaîne", c.avatar)
        val page = pager.currentItem
        if (podPage?.page == page) podPage = null
        val cp = ChannelPage(page, c)
        channelPage = cp
        renderPhys(page)
        lists[page]?.scrollToPosition(0)
        channelJob?.cancel()
        channelJob = lifecycleScope.launch {
            try {
                val d = Yt.channel(c.url)
                cp.chan = d.chan
                cp.subs = d.subs
                cp.videos = d.videos
                cp.more = d.more
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e("Lecteur", "Chaîne", e)
                cp.error = e.message ?: "erreur"
            }
            if (channelPage === cp) renderPhys(cp.page)
        }
    }

    private fun closeChannel() {
        val p = channelPage?.page ?: return
        channelPage = null
        channelJob?.cancel()
        renderPhys(p)
    }

    private fun channelRows(cp: ChannelPage, rows: MutableList<Row>) {
        rows += Row.ChannelHeader(cp.chan, cp.subs, Store.isSubscribed(cp.chan.url)) { toggleSub(cp.chan) }
        val vids = cp.videos
        when {
            cp.error != null -> rows += Row.Note("Impossible de charger la chaîne : ${cp.error}")
            vids == null -> rows += Row.Note("Chargement…")
            vids.isEmpty() -> rows += Row.Note("Aucune vidéo.")
            else -> {
                rows += Row.Header("Vidéos")
                vids.forEach { rows += videoRow(it) }
                when {
                    cp.loadingMore -> rows += Row.Note("Chargement…")
                    cp.moreError && cp.more != null -> rows += Row.Entry(
                        "Charger les vidéos plus anciennes", "Le chargement a échoué : toucher pour réessayer", null,
                        R.drawable.ic_retry, onClick = { moreChannel(cp, force = true) }
                    )
                }
            }
        }
    }

    /** Arrivé en bas d'une chaîne : on charge les vidéos plus anciennes (page suivante), au fil du défilement. */
    private fun moreChannel(cp: ChannelPage, force: Boolean = false) {
        val m = cp.more ?: return
        if (cp.loadingMore || (cp.moreError && !force)) return
        cp.loadingMore = true
        cp.moreError = false
        renderPhys(cp.page)
        lifecycleScope.launch {
            try {
                val (vids, next) = Yt.channelMore(m)
                val known = cp.videos.orEmpty().map { it.url }.toHashSet()
                cp.videos = cp.videos.orEmpty() + vids.filter { it.url !in known }
                cp.more = next
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e("Lecteur", "Chaîne, suite", e)
                cp.moreError = true
            }
            cp.loadingMore = false
            if (channelPage === cp) renderPhys(cp.page)
        }
    }

    private fun maybeMoreChannel(rv: RecyclerView) {
        val cp = channelPage ?: return
        if (rv !== lists[cp.page] || cp.more == null || cp.loadingMore || cp.moreError || cp.videos == null) return
        val lm = rv.layoutManager as? androidx.recyclerview.widget.LinearLayoutManager ?: return
        val count = rv.adapter?.itemCount ?: return
        if (lm.findLastVisibleItemPosition() >= count - 6) moreChannel(cp)
    }

    private fun toggleSub(c: Chan) {
        if (Store.isSubscribed(c.url)) {
            Store.unsubscribe(c.url)
            snack("Désabonné de ${c.name}") { if (!Store.isSubscribed(c.url)) toggleSub(c) }
        } else {
            val best = channelPage?.chan?.takeIf { it.url == c.url && it.avatar != null } ?: c
            Store.subscribe(best)
            snack("Abonné à ${c.name}")
        }
        subsFeed = null
        renderAll()
        loadSubsFeed()
    }

    private fun confirmUnsubscribe(c: Chan) = sheet(c.name, null, listOf(
        Opt(R.drawable.ic_person, "Ouvrir la chaîne") { openChannel(c) },
        Opt(R.drawable.ic_close, "Se désabonner") { toggleSub(c) }
    ))

    // ——— Menus (appui long) ———

    private fun sheet(title: String?, subtitle: String?, opts: List<Opt>) {
        val dlg = BottomSheetDialog(this)
        val d = resources.displayMetrics.density
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, (4 * d).toInt(), 0, (20 * d).toInt())
        }
        if (title != null) {
            box.addView(TextView(this).apply {
                text = title
                maxLines = 2
                TextViewCompat.setTextAppearance(this, attrRes(com.google.android.material.R.attr.textAppearanceTitleMedium))
                setPadding((24 * d).toInt(), (8 * d).toInt(), (24 * d).toInt(), (2 * d).toInt())
            })
        }
        if (subtitle != null) {
            box.addView(TextView(this).apply {
                text = subtitle
                TextViewCompat.setTextAppearance(this, attrRes(com.google.android.material.R.attr.textAppearanceBodySmall))
                setPadding((24 * d).toInt(), 0, (24 * d).toInt(), (8 * d).toInt())
            })
        }
        opts.forEach { o ->
            val row = layoutInflater.inflate(R.layout.item_sheet_option, box, false)
            row.findViewById<ImageView>(R.id.icon).setImageResource(o.icon)
            row.findViewById<TextView>(R.id.label).text = o.label
            row.setOnClickListener { dlg.dismiss(); o.run() }
            box.addView(row)
        }
        Ui.applyFont(box)
        dlg.setContentView(box)
        dlg.show()
    }

    private fun attrRes(attr: Int): Int {
        val tv = TypedValue()
        theme.resolveAttribute(attr, tv, true)
        return tv.resourceId
    }

    private fun videoMenu(v: Vid) {
        val opts = mutableListOf(
            Opt(R.drawable.ic_headphones, "Écouter en arrière-plan") { play(v.url, audioOnly = true) },
            Opt(R.drawable.ic_play, "Lire la vidéo") { play(v.url) },
            Opt(R.drawable.ic_retry, "Lire depuis le début") {
                Store.setPosition(v.url, 0)
                play(v.url)
            },
            Opt(R.drawable.ic_playnext, "Lire ensuite") {
                Playback.addNext(Playback.QItem(v.title, v.uploader, v.thumb, ytUrl = v.url))
                snack("Sera lu ensuite")
            },
            Opt(R.drawable.ic_queue, "Ajouter à la file d'attente") {
                Playback.addLast(Playback.QItem(v.title, v.uploader, v.thumb, ytUrl = v.url))
                snack("Ajouté à la file (${Playback.queue.size})")
            },
            Opt(R.drawable.ic_audio, "Télécharger l'audio") { startDownload(v.url, false, v.title) },
            Opt(R.drawable.ic_download, "Télécharger la vidéo") { startDownload(v.url, true, v.title) }
        )
        val seen = Store.position(v.url) != 0L
        opts += Opt(R.drawable.ic_check, if (seen) "Marquer comme pas vue" else "Marquer comme vue") { markVideo(v, !seen) }
        v.uploaderUrl?.let { u ->
            opts += Opt(R.drawable.ic_person, "Voir la chaîne") { openChannel(Chan(u, v.uploader ?: "Chaîne", null)) }
        }
        opts += Opt(R.drawable.ic_share, "Partager le lien") {
            startActivity(
                Intent.createChooser(
                    Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, v.url),
                    v.title
                )
            )
        }
        sheet(v.title, v.uploader, opts)
    }

    // ——— Fichiers locaux ———

    private fun mediaItem(uri: Uri, title: String, artist: String?, thumb: String?) =
        MediaItem.Builder()
            .setUri(uri)
            .setMediaId(uri.toString())
            .setMediaMetadata(
                MediaMetadata.Builder()
                    .setTitle(title)
                    .setArtist(artist)
                    .setArtworkUri(thumb?.let(Uri::parse))
                    .build()
            )
            .build()

    private fun startLocal(items: List<MediaItem>, index: Int, audio: Boolean) {
        loadJob?.cancel()
        Playback.startedLocal()
        PlayerHolder.videoMode = !audio
        PlayerHolder.setVideoEnabled(player, !audio)
        player.setMediaItems(items, index, Store.position(items[index].mediaId).coerceAtLeast(0))
        player.prepare()
        player.play()
        refreshUi()
    }

    private fun playSingleLocal(uri: Uri) {
        val doc = DocumentFile.fromSingleUri(this, uri)
        val name = doc?.name ?: "Fichier"
        startLocal(listOf(mediaItem(uri, name, null, null)), 0, isAudio(doc?.type, name))
    }

    private fun playDownloads(list: List<OffItem>, index: Int, audioOnly: Boolean = false) {
        val items = list.map { mediaItem(it.uri, it.title, it.uploader, it.thumb?.takeIf { t -> t.startsWith("http") }) }
        startLocal(items, index, audioOnly || !list[index].video)
    }

    private fun playFolder(media: List<FileEntry>, index: Int) {
        val items = media.map { mediaItem(it.doc.uri, it.name, null, null) }
        startLocal(items, index, isAudio(media[index].type, media[index].name))
    }

    private fun ext(name: String) = name.substringAfterLast('.', "").lowercase()

    private fun isAudio(type: String?, name: String) =
        type?.startsWith("audio/") == true || ext(name) in AUDIO_EXT

    private fun isMedia(type: String?, name: String) =
        isAudio(type, name) || type?.startsWith("video/") == true || ext(name) in VIDEO_EXT

    private fun enterFolder(doc: DocumentFile, name: String) {
        libFilter = "folders"
        folderStack += doc to name
        loadFolder()
    }

    private fun leaveFolder() {
        if (folderStack.isNotEmpty()) folderStack.removeAt(folderStack.size - 1)
        if (folderStack.isEmpty()) {
            folderFiles = null
            render(OFFLINE)
        } else loadFolder()
    }

    private fun loadFolder() {
        val doc = folderStack.lastOrNull()?.first ?: return
        folderFiles = null
        render(OFFLINE)
        folderJob?.cancel()
        folderJob = lifecycleScope.launch {
            val list = withContext(Dispatchers.IO) {
                doc.listFiles().mapNotNull { d ->
                    val n = d.name ?: return@mapNotNull null
                    val dir = d.isDirectory
                    val t = d.type
                    if (!dir && !isMedia(t, n)) null else FileEntry(d, n, dir, t)
                }.sortedWith(compareBy<FileEntry>({ !it.dir }, { it.name.lowercase() }))
            }
            folderFiles = list
            render(OFFLINE)
        }
    }

    private fun folderRows(rows: MutableList<Row>) {
        if (folderStack.isEmpty()) {
            rows += Row.Header("Sur ce téléphone")
            rows += Row.Entry(
                "Ouvrir un fichier…", "Audio ou vidéo", null, R.drawable.ic_file,
                onClick = { openFile.launch(arrayOf("audio/*", "video/*")) }
            )
            rows += Row.Entry(
                "Ajouter un dossier…", "Il restera dans la liste", null, R.drawable.ic_add,
                onClick = { openTree.launch(null) }
            )
            val folders = Store.folders()
            if (folders.isNotEmpty()) rows += Row.Header("Mes dossiers")
            folders.forEach { s ->
                val uri = Uri.parse(s)
                val doc = DocumentFile.fromTreeUri(this, uri)
                val name = doc?.name ?: uri.lastPathSegment ?: s
                rows += Row.Entry(
                    name, null, null, R.drawable.ic_folder,
                    onClick = { if (doc != null) enterFolder(doc, name) },
                    onLong = { confirmRemoveFolder(s) }
                )
            }
            return
        }
        rows += Row.Header(folderStack.last().second)
        val files = folderFiles
        if (files == null) {
            rows += Row.Note("Chargement…")
            return
        }
        if (files.isEmpty()) rows += Row.Note("Aucun fichier audio ou vidéo ici.", R.drawable.ic_folder)
        val media = files.filter { !it.dir }
        files.forEach { f ->
            rows += if (f.dir) {
                Row.Entry(f.name, "Dossier", null, R.drawable.ic_folder, onClick = { enterFolder(f.doc, f.name) })
            } else {
                val audio = isAudio(f.type, f.name)
                Row.Entry(
                    f.name, if (audio) "Audio" else "Vidéo", null,
                    if (audio) R.drawable.ic_audio else R.drawable.ic_video,
                    onClick = { playFolder(media, media.indexOf(f)) },
                    tile = true
                )
            }
        }
    }

    private fun confirmRemoveFolder(uri: String) {
        MaterialAlertDialogBuilder(this)
            .setMessage("Retirer ce dossier de la liste ? Les fichiers ne sont pas supprimés.")
            .setPositiveButton("Retirer") { _, _ ->
                try {
                    contentResolver.releasePersistableUriPermission(
                        Uri.parse(uri), Intent.FLAG_GRANT_READ_URI_PERMISSION
                    )
                } catch (_: Exception) {
                }
                Store.removeFolder(uri)
                render(OFFLINE)
            }
            .setNegativeButton("Annuler", null)
            .show()
    }

    // ——— Téléchargements ———

    private fun askDownload(url: String, title: String?) {
        sheet(
            "Télécharger", title, listOf(
                Opt(R.drawable.ic_audio, "Audio seul (écoute hors ligne)") { startDownload(url, false, title) },
                Opt(R.drawable.ic_video, "Vidéo (720p max)") { startDownload(url, true, title) }
            )
        )
    }

    private fun startDownload(url: String, video: Boolean, title: String?) {
        if (Build.VERSION.SDK_INT < 29 &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.WRITE_EXTERNAL_STORAGE) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            pendingDownload = Triple(url, video, title)
            storagePerm.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
            return
        }
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) notifPerm.launch(Manifest.permission.POST_NOTIFICATIONS)
        DownloadService.start(this, url, video, title)
        Snackbar.make(root, "Téléchargement ajouté", Snackbar.LENGTH_LONG)
            .setAnchorView(if (bottomNav.isVisible) bottomNav else null)
            .setAction("Voir") { show(OFFLINE) }
            .show()
    }

    private fun hasMediaPerm(): Boolean {
        fun ok(p: String) = ContextCompat.checkSelfPermission(this, p) == PackageManager.PERMISSION_GRANTED
        return if (Build.VERSION.SDK_INT >= 33) ok(Manifest.permission.READ_MEDIA_AUDIO) && ok(Manifest.permission.READ_MEDIA_VIDEO)
        else ok(Manifest.permission.READ_EXTERNAL_STORAGE)
    }

    private fun askMediaPerm() {
        mediaPerm.launch(
            if (Build.VERSION.SDK_INT >= 33)
                arrayOf(Manifest.permission.READ_MEDIA_AUDIO, Manifest.permission.READ_MEDIA_VIDEO)
            else arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)
        )
    }

    private fun rescanLocal() {
        scanJob?.cancel()
        scanJob = lifecycleScope.launch {
            localFiles = withContext(Dispatchers.IO) { LocalMedia.scan(applicationContext) }
            renderAll()
            cleanListened()
        }
    }

    /** Réglage « Supprimer les épisodes écoutés » : efface les téléchargements de podcast finis. */
    private fun cleanListened() {
        if (!Settings.autoClean || localFiles == null) return
        val store = Store.downloads()
        var n = 0
        offlineItems().filter { it.podcast && it.storeUri != null }.forEach { d ->
            val src = store.firstOrNull { it.uri == d.storeUri }?.source ?: return@forEach
            if (Store.position("pod:$src") >= 0) return@forEach
            if (player.currentMediaItem?.mediaId == "pod:$src") return@forEach
            try {
                if (d.uri.scheme == "file") d.uri.path?.let { java.io.File(it).delete() }
                else contentResolver.delete(d.uri, null, null)
                d.storeUri?.let { Store.removeDownload(it) }
                n++
            } catch (_: Exception) {
            }
        }
        if (n > 0) {
            snack("$n épisode" + (if (n > 1) "s écoutés supprimés" else " écouté supprimé") + " du téléphone")
            rescanLocal()
        }
    }

    /** Contenu réel des dossiers, complété par ce que l'appli sait des téléchargements. */
    private fun offlineItems(): List<OffItem> {
        val store = Store.downloads()
        fun idOf(u: String) = Uri.parse(u).takeIf { it.scheme == "content" }?.lastPathSegment?.toLongOrNull()
        val out = (localFiles ?: emptyList()).map { f ->
            val d = store.firstOrNull { it.video == f.video && idOf(it.uri) == f.id }
            OffItem(
                f.uri, d?.title ?: f.name.substringBeforeLast('.'), d?.uploader,
                if (f.video) f.uri.toString() else (d?.thumb ?: f.uri.toString()),
                f.video, f.path, d?.uri,
                podcast = d != null && !d.video && !d.source.contains("youtu"),
                added = f.added * 1000
            )
        }.toMutableList()
        // Anciennes versions d'Android : fichiers enregistrés directement (file://)
        store.filter { Uri.parse(it.uri).scheme == "file" }.forEach { d ->
            val path = Uri.parse(d.uri).path
            if (path != null && java.io.File(path).exists() && out.none { it.path == d.path }) {
                out += OffItem(
                    Uri.parse(d.uri), d.title, d.uploader, d.thumb, d.video,
                    d.path ?: if (d.video) "Movies/Lecteur" else "Music/Lecteur", d.uri,
                    podcast = !d.video && !d.source.contains("youtu")
                )
            }
        }
        return out
    }

    private fun offlineRows(rows: MutableList<Row>) {
        val queue = Downloads.all()
        if (queue.isNotEmpty()) {
            rows += Row.Header("En cours")
            queue.forEach { d ->
                val kind = if (d.video) "Vidéo" else "Audio"
                val icon = if (d.video) R.drawable.ic_video else R.drawable.ic_audio
                rows += when (d.state) {
                    Downloads.State.WAITING, Downloads.State.RUNNING -> Row.Progress(
                        d.title,
                        "$kind · " + d.stage + if (d.pct >= 0) " · ${d.pct} %" else "",
                        if (d.state == Downloads.State.WAITING) 0 else d.pct,
                        icon, R.drawable.ic_close,
                        onAction = { Downloads.cancel(d) }
                    )
                    else -> Row.Progress(
                        d.title, "$kind · ${d.stage}", null, icon, R.drawable.ic_retry,
                        onAction = {
                            Downloads.remove(d)
                            startDownload(d.url, d.video, d.title)
                        },
                        onClick = {
                            MaterialAlertDialogBuilder(this)
                                .setTitle(d.title)
                                .setMessage(d.stage)
                                .setPositiveButton("Relancer") { _, _ ->
                                    Downloads.remove(d)
                                    startDownload(d.url, d.video, d.title)
                                }
                                .setNegativeButton("Retirer") { _, _ -> Downloads.remove(d) }
                                .show()
                        }
                    )
                }
            }
        }

        if (libFilter == "folders") {
            folderRows(rows)
            return
        }

        val all = offlineItems()
        val videos = all.filter { it.video }
        val audios = all.filter { !it.video && !it.podcast }
        val pods = all.filter { it.podcast }

        if (!hasMediaPerm()) {
            rows += Row.Entry(
                "Retrouver tous les fichiers",
                "Autorise l'accès pour afficher aussi ceux d'avant une réinstallation",
                null, R.drawable.ic_download, onClick = { askMediaPerm() }
            )
        }

        fun entries(list: List<OffItem>, max: Int = Int.MAX_VALUE, showKind: Boolean = false) {
            list.take(max).forEachIndexed { i, d ->
                val kind = when { d.video -> "Vidéo"; d.podcast -> "Podcast"; else -> "Audio" }
                rows += selRow(list, i, Row.Entry(
                    d.title,
                    listOfNotNull(if (showKind) kind else null, d.uploader, resumeText(d.uri.toString()))
                        .joinToString(" · ").ifEmpty { d.path },
                    d.thumb,
                    if (d.video) R.drawable.ic_video else R.drawable.ic_audio,
                    onClick = { if (sel?.episodes == false) selToggle(d.uri.toString(), d, list, i) else playDownloads(list, i) },
                    onLong = { if (sel?.episodes == false) selRange(list, i) else selStart(false, list, i) },
                    tile = true,
                    selected = sel?.takeIf { !it.episodes }?.keys?.contains(d.uri.toString()) == true
                ))
            }
        }

        fun section(title: String, list: List<OffItem>, key: String) {
            if (list.isEmpty()) return
            rows += Row.Header("$title · ${list.size}", if (list.size > 4) "Tout voir" else null) {
                libFilter = key
                render(OFFLINE)
                listFor(OFFLINE)?.scrollToPosition(0)
            }
            entries(list, 4)
        }

        when (libFilter) {
            "video" -> {
                rows += Row.Header("Vidéos · ${videos.size}")
                if (videos.isEmpty()) rows += Row.Note("Aucune vidéo téléchargée.", R.drawable.ic_video)
                entries(videos)
            }
            "audio" -> {
                rows += Row.Header("Audio · ${audios.size}")
                if (audios.isEmpty()) rows += Row.Note("Aucun audio téléchargé.", R.drawable.ic_audio)
                entries(audios)
            }
            "podcast" -> {
                if (pods.isEmpty()) rows += Row.Note("Aucun épisode téléchargé.", R.drawable.ic_headphones)
                // Regroupés par émission
                pods.groupBy { it.uploader ?: "Podcast" }.forEach { (show, eps) ->
                    rows += Row.Header("$show · ${eps.size}")
                    entries(eps)
                }
            }
            else -> {
                if (all.isEmpty()) {
                    rows += Row.Note(
                        "Rien de téléchargé pour l'instant.\nFais un appui long sur une vidéo ou un épisode, " +
                            "ou touche « Télécharger » sous la vidéo en cours.",
                        R.drawable.ic_download
                    )
                }
                val resume = all.filter { Store.position(it.uri.toString()) > 0 }
                if (resume.isNotEmpty()) {
                    rows += Row.Header("À reprendre")
                    entries(resume, 5, showKind = true)
                }
                val weekAgo = System.currentTimeMillis() - 7 * 86_400_000L
                val recent = all.filter { it.added > weekAgo }
                if (recent.isNotEmpty() && recent.size < all.size) {
                    rows += Row.Header("Ajoutés récemment")
                    entries(recent, 5, showKind = true)
                }
                section("Vidéos", videos, "video")
                section("Audio", audios, "audio")
                section("Podcasts", pods, "podcast")

                rows += Row.Note("Téléchargements : mémoire interne › Music/Lecteur (audio) et Movies/Lecteur (vidéo)")
            }
        }
    }

    private fun downloadMenu(list: List<OffItem>, i: Int) {
        val d = list[i]
        val opts = mutableListOf(
            Opt(R.drawable.ic_play, "Lire") { playDownloads(list, i) }
        )
        if (d.video) opts += Opt(R.drawable.ic_headphones, "Écouter en arrière-plan") { playDownloads(list, i, true) }
        opts += Opt(R.drawable.ic_queue, "Ajouter à la file d'attente") {
            Playback.addLast(Playback.QItem(d.title, d.uploader, d.thumb, uri = d.uri.toString()))
            snack("Ajouté à la file (${Playback.queue.size})")
        }
        opts += Opt(R.drawable.ic_share, "Partager le fichier") { share(d) }
        opts += Opt(R.drawable.ic_delete, "Supprimer du téléphone") { confirmDelete(d) }
        sheet(d.title, "Mémoire interne › ${d.path}", opts)
    }

    private fun share(d: OffItem) {
        if (d.uri.scheme != "content") {
            snack("Partage possible depuis l'appli Fichiers")
            return
        }
        val send = Intent(Intent.ACTION_SEND)
            .setType(if (d.video) "video/mp4" else "audio/*")
            .putExtra(Intent.EXTRA_STREAM, d.uri)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        startActivity(Intent.createChooser(send, d.title))
    }

    private fun confirmDelete(d: OffItem) {
        MaterialAlertDialogBuilder(this)
            .setTitle("Supprimer ?")
            .setMessage("« ${d.title} » sera supprimé du téléphone.")
            .setPositiveButton("Supprimer") { _, _ -> deleteFile(d) }
            .setNegativeButton("Annuler", null)
            .show()
    }

    private fun deleteFile(d: OffItem) {
        try {
            if (d.uri.scheme == "file") d.uri.path?.let { java.io.File(it).delete() }
            else contentResolver.delete(d.uri, null, null)
            d.storeUri?.let { Store.removeDownload(it) }
            rescanLocal()
        } catch (e: SecurityException) {
            // Fichier créé par une ancienne installation : Android demande la confirmation
            val sender = when {
                Build.VERSION.SDK_INT >= 30 ->
                    MediaStore.createDeleteRequest(contentResolver, listOf(d.uri)).intentSender
                Build.VERSION.SDK_INT == 29 && e is RecoverableSecurityException ->
                    e.userAction.actionIntent.intentSender
                else -> null
            }
            if (sender != null) {
                pendingDelete = d
                deleteLauncher.launch(IntentSenderRequest.Builder(sender).build())
            } else snack("Suppression impossible : utilise l'appli Fichiers")
        }
    }

    // ——— Musique ———

    private fun musicSearch(q: String) {
        hideKeyboard()
        musicQuery = q
        musicResult = null
        songsShown = 8; albumsShown = 8
        musicStack.clear()
        render(MUSIC)
        musicJob?.cancel()
        musicJob = lifecycleScope.launch {
            busy(true)
            try {
                musicResult = Music.search(q)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                snack("Recherche impossible : ${e.message}")
                musicResult = Music.SearchResult(emptyList(), emptyList(), emptyList(), emptyList())
            } finally {
                busy(false)
            }
            render(MUSIC)
            listFor(MUSIC)?.scrollToPosition(0)
        }
    }

    private fun pushMusic(p: MPage) {
        when (p) {
            is MPage.AlbumP -> Store.addOpened("album", p.album.url, p.album.title, p.album.artist, p.album.thumb)
            is MPage.ArtistP -> Store.addOpened("artist", p.artist.url, p.artist.name, "Artiste", p.artist.thumb)
            is MPage.PlaylistP -> Store.playlists().firstOrNull { it.id == p.id }?.let { pl ->
                Store.addOpened("playlist", pl.id, pl.name, "Playlist", pl.tracks.firstOrNull()?.thumb)
            }
            is MPage.Liked -> Store.addOpened("liked", "liked", "Titres likés", null, Store.likes().firstOrNull()?.thumb)
            else -> {}
        }
        musicStack += p
        render(MUSIC)
        slidePage(1)
        listFor(MUSIC)?.scrollToPosition(0)
        when (p) {
            is MPage.AlbumP -> lifecycleScope.launch {
                try {
                    val (a, t) = Music.albumTracks(p.album)
                    p.album = a
                    p.tracks = t
                    // Met à jour la pochette des albums mémorisés qui n'en avaient pas
                    if (a.thumb != null) {
                        Store.recentAlbums().firstOrNull { it.url == a.url && it.thumb == null }?.let { Store.addRecentAlbum(a) }
                        if (Store.savedAlbums().any { it.url == a.url && it.thumb == null }) { Store.toggleAlbum(a); Store.toggleAlbum(a) }
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    p.error = e.message ?: "erreur"
                }
                if (musicStack.lastOrNull() === p) render(MUSIC)
            }
            is MPage.ArtistP -> lifecycleScope.launch {
                try {
                    val (a, songs, albums) = Music.artist(p.artist)
                    p.artist = a
                    p.songs = songs
                    p.albums = albums
                    Store.addRecentArtist(a)
                    albums.take(6).map { it.url }.toSet().takeIf { it.isNotEmpty() }?.let { Store.setArtistSeen(p.artist.url, it) }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    p.error = e.message ?: "erreur"
                }
                if (musicStack.lastOrNull() === p) render(MUSIC)
            }
            is MPage.GenreP -> lifecycleScope.launch {
                try {
                    p.playlists = Music.genrePlaylists(p.genre)
                    if (p.playlists.isNullOrEmpty()) p.error = "Aucune playlist trouvée"
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    p.error = e.message ?: "erreur"
                }
                if (musicStack.lastOrNull() === p) render(MUSIC)
            }
            else -> {}
        }
    }

    private fun popMusic() {
        if (musicStack.isNotEmpty()) musicStack.removeAt(musicStack.size - 1)
        render(MUSIC)
        slidePage(-1)
    }

    /** Petite glissade de la page (ouverture d'un album, d'un artiste… et retour). */
    private fun slidePage(dir: Int) {
        val l = lists[pager.currentItem] ?: return
        val d = resources.displayMetrics.density
        l.animate().cancel()
        l.alpha = 0.2f
        l.translationX = dir * 36 * d
        l.animate().alpha(1f).translationX(0f).setDuration(220)
            .setInterpolator(android.view.animation.DecelerateInterpolator()).start()
    }

    private fun loadLocalMusic() {
        if (localMusicJob?.isActive == true) return
        localMusicJob = lifecycleScope.launch {
            localMusic = withContext(Dispatchers.IO) { Music.localTracks(applicationContext) }
            render(MUSIC)
        }
    }

    private fun trackRow(list: List<Track>, i: Int, number: Boolean = false, playlistId: String? = null, onPlayed: (() -> Unit)? = null): Row {
        val t = list[i]
        val sub = listOfNotNull(t.artist, if (number) null else t.album, Yt.formatDuration(t.duration).ifEmpty { null })
            .joinToString(" · ")
        return Row.Track(
            t.title, sub, t.thumb, if (number) "${i + 1}" else null,
            playing = Music.current?.url == t.url, liked = Store.isLiked(t.url),
            onClick = { onPlayed?.invoke(); Music.play(list, i); openNowPlayingSoon() },
            onLong = { trackMenu(t, playlistId, i) },
            onSwipe = { dir ->
                if (dir > 0) { Music.insertNext(t); snack("Sera lu ensuite") }
                else {
                    val liked = Store.toggleLike(t)
                    snack(if (liked) "Ajouté aux titres likés" else "Retiré des titres likés")
                    renderAll()
                }
            }
        )
    }

    /**
     * Musique lancée : on reste sur la page, le bandeau du bas suffit (petit rebond pour le signaler).
     * L'écran « Lecture en cours » s'ouvre en touchant le bandeau.
     */
    private fun openNowPlayingSoon() {
        refreshUi()
        miniPlayer.post {
            if (!miniPlayer.isVisible) return@post
            miniPlayer.animate().cancel()
            miniPlayer.scaleX = 0.94f; miniPlayer.scaleY = 0.94f
            miniPlayer.animate().scaleX(1f).scaleY(1f).setDuration(260)
                .setInterpolator(android.view.animation.OvershootInterpolator(2.5f)).start()
        }
        renderAll()
    }

    private fun albumRow(a: Music.Album, kind: String) = Row.Track(
        a.title, listOfNotNull(kind, a.artist).joinToString(" · "), a.thumb,
        liked = Store.isAlbumSaved(a.url),
        onClick = { pushMusic(MPage.AlbumP(a)) }, onLong = { albumMenu(a) }
    )

    private fun artistRow(a: Music.Artist) = Row.Track(
        a.name, "Artiste", a.thumb, round = true, liked = Store.isArtistSaved(a.url),
        onClick = { pushMusic(MPage.ArtistP(a)) }, onLong = { artistMenu(a) }
    )

    /** Lance un album directement (sans ouvrir sa page). */
    private fun playAlbum(a: Music.Album, shuffled: Boolean) {
        lifecycleScope.launch {
            busy(true)
            try {
                val (album, tracks) = Music.albumTracks(a)
                if (tracks.isEmpty()) { snack("Album vide"); return@launch }
                Store.addRecentAlbum(album)
                Music.play(tracks, if (shuffled) tracks.indices.random() else 0, shuffled)
                openNowPlayingSoon()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                snack("Impossible de lire l'album : ${e.message}")
            } finally {
                busy(false)
            }
        }
    }

    private fun albumMenu(a: Music.Album, recent: Boolean = false) {
        val saved = Store.isAlbumSaved(a.url)
        val opts = mutableListOf(
            Opt(R.drawable.ic_play, "Lire l'album") { playAlbum(a, false) },
            Opt(R.drawable.ic_shuffle, "Lecture aléatoire") { playAlbum(a, true) },
            Opt(if (saved) R.drawable.ic_heart else R.drawable.ic_heart_outline,
                if (saved) "Retirer de mes albums" else "Ajouter à mes albums") {
                snack(if (Store.toggleAlbum(a)) "Ajouté à tes albums" else "Retiré de tes albums")
                render(MUSIC)
            }
        )
        if (recent) opts += Opt(R.drawable.ic_close, "Retirer des écoutés récemment") { Store.removeRecentAlbum(a.url); render(MUSIC) }
        sheet(a.title, a.artist, opts)
    }

    private fun artistMenu(a: Music.Artist, recent: Boolean = false) {
        val saved = Store.isArtistSaved(a.url)
        val opts = mutableListOf(
            Opt(R.drawable.ic_person, "Voir l'artiste") { pushMusic(MPage.ArtistP(a)) },
            Opt(R.drawable.ic_shuffle, "Lecture aléatoire de ses titres") {
                lifecycleScope.launch {
                    busy(true)
                    try {
                        val songs = Music.songs(a.name).filter { it.artist?.contains(a.name, true) == true }.ifEmpty { Music.songs(a.name) }
                        if (songs.isEmpty()) snack("Aucun titre trouvé") else {
                            Store.addRecentArtist(a)
                            Music.play(songs, songs.indices.random(), true)
                            openNowPlayingSoon()
                        }
                    } finally {
                        busy(false)
                    }
                }
            },
            Opt(if (saved) R.drawable.ic_heart else R.drawable.ic_heart_outline,
                if (saved) "Ne plus suivre" else "Suivre") {
                snack(if (Store.toggleArtist(a)) "Tu suis ${a.name}" else "Tu ne suis plus ${a.name}")
                render(MUSIC)
            }
        )
        if (recent) opts += Opt(R.drawable.ic_close, "Retirer des récents") { Store.removeRecentArtist(a.url); render(MUSIC) }
        sheet(a.name, "Artiste", opts)
    }

    /** Ce qui a été écarté : un toucher le remet dans les propositions. */
    private fun dislikesSheet() {
        val opts = mutableListOf<Opt>()
        Store.dislikedArtists().forEach { a ->
            opts += Opt(R.drawable.ic_person, "Artiste : " + a.replaceFirstChar { it.uppercase() }) {
                Store.undislikeArtist(a); snack("De nouveau proposé"); renderAll()
            }
        }
        Store.dislikedTracks().forEach { o ->
            val label = o.optString("t") + (o.optString("a").takeIf { it.isNotEmpty() }?.let { " · $it" } ?: "")
            opts += Opt(R.drawable.ic_music, label) {
                Store.undislikeTrack(o.optString("u")); snack("De nouveau proposé"); renderAll()
            }
        }
        if (opts.isEmpty()) { snack("Rien d'écarté pour l'instant"); return }
        sheet("Je n'aime pas", "Toucher un élément pour qu'il soit de nouveau proposé", opts)
    }

    private fun trackMenu(t: Track, playlistId: String?, index: Int) {
        val liked = Store.isLiked(t.url)
        val opts = mutableListOf(
            Opt(R.drawable.ic_playnext, "Lire ensuite") { Music.insertNext(t); snack("Sera lu ensuite") },
            Opt(R.drawable.ic_queue, "Ajouter à la file d'attente") { Music.addLast(t); snack("Ajouté à la file") },
            Opt(if (liked) R.drawable.ic_heart else R.drawable.ic_heart_outline, if (liked) "Retirer des titres likés" else "J'aime") {
                Store.toggleLike(t)
                render(MUSIC)
            },
            Opt(R.drawable.ic_playlist_add, "Ajouter à une playlist…") { NowPlayingActivity.addToPlaylist(this, t) }
        )
        if (playlistId != null) opts += Opt(R.drawable.ic_close, "Retirer de cette playlist") {
            Store.removeFromPlaylist(playlistId, index)
            render(MUSIC)
        }
        if (!t.local) {
            t.artistUrl?.let { u ->
                opts += Opt(R.drawable.ic_person, "Voir l'artiste") {
                    pushMusic(MPage.ArtistP(Music.Artist(u, t.artist ?: "Artiste", null)))
                }
            }
            opts.add(0, Opt(R.drawable.ic_radio, "Radio de ce titre") {
                snack("Radio de « ${t.title} »…")
                Music.startRadio(t) { openNowPlayingSoon() }
            })
            opts += Opt(R.drawable.ic_thumb_down, "Je n'aime pas…") { Dislike.ask(this, t) { renderAll() } }
            opts += Opt(R.drawable.ic_download, "Télécharger") { startDownload(t.url, false, t.title) }
            opts += Opt(R.drawable.ic_video, "Voir le clip") { play(t.url) }
            opts += Opt(R.drawable.ic_share, "Partager le lien") {
                startActivity(
                    Intent.createChooser(
                        Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, t.url), t.title
                    )
                )
            }
        }
        sheet(t.title, t.artist, opts)
    }

    private fun playlistMenu(p: Store.Playlist) {
        sheet(
            p.name, "${p.tracks.size} titres", listOf(
                Opt(R.drawable.ic_settings, "Renommer") {
                    NowPlayingActivity.askName(this, "Renommer", p.name) { Store.renamePlaylist(p.id, it); render(MUSIC) }
                },
                Opt(R.drawable.ic_delete, "Supprimer la playlist") {
                    MaterialAlertDialogBuilder(this)
                        .setMessage("Supprimer la playlist « ${p.name} » ? Les titres ne sont pas supprimés.")
                        .setPositiveButton("Supprimer") { _, _ ->
                            Store.deletePlaylist(p.id)
                            if ((musicStack.lastOrNull() as? MPage.PlaylistP)?.id == p.id) popMusic() else render(MUSIC)
                        }
                        .setNegativeButton("Annuler", null)
                        .show()
                }
            )
        )
    }

    // ——— Réveil en musique ———
    private fun wakeUp() {
        if (Build.VERSION.SDK_INT >= 27) { setShowWhenLocked(true); setTurnScreenOn(true) }
        window.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        Alarm.schedule(this) // le prochain
        PlayerHolder.startRamp(45_000)
        val likes = Store.likes()
        val resume = resumeCandidates().firstOrNull()?.go
        when {
            Settings.alarmSource == "mix" -> playMix()
            Settings.alarmSource == "resume" && resume != null -> resume()
            likes.isNotEmpty() -> { show(MUSIC); Music.play(likes.shuffled(), 0) }
            resume != null -> resume()
            else -> playMix()
        }
        val c = java.util.Calendar.getInstance()
        MaterialAlertDialogBuilder(this)
            .setTitle("Bonjour ☀")
            .setMessage("Il est %d h %02d. Le son monte doucement.".format(c.get(java.util.Calendar.HOUR_OF_DAY), c.get(java.util.Calendar.MINUTE)))
            .setPositiveButton("Arrêter") { _, _ -> PlayerHolder.stopRamp(); PlayerHolder.peek()?.pause() }
            .setNegativeButton("Continuer") { _, _ -> }
            .setOnDismissListener {
                window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                if (Build.VERSION.SDK_INT >= 27) { setShowWhenLocked(false); setTurnScreenOn(false) }
            }
            .show()
    }

    private fun alarmChanged() {
        if (!Alarm.schedule(this) && Build.VERSION.SDK_INT >= 31) {
            snack("Autorise les alarmes pour Wire, puis réactive le réveil")
            runCatching { startActivity(Intent(android.provider.Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, Uri.parse("package:$packageName"))) }
        } else if (Settings.alarmOn) {
            val min = ((Alarm.next() - System.currentTimeMillis()) / 60_000).coerceAtLeast(1)
            snack("Réveil dans " + fmtMinutes(min))
        }
        render(SETTINGS)
    }

    private fun alarmRows(rows: MutableList<Row>) {
        rows += Row.Header("Réveil en musique")
        rows += Row.Toggle(
            "Me réveiller avec Wire", if (Settings.alarmOn) Alarm.label() else "Wire s'ouvre à l'heure choisie et lance ta musique, le son monte doucement",
            Settings.alarmOn
        ) { on -> Settings.alarmOn = on; alarmChanged() }
        if (!Settings.alarmOn) return
        rows += Row.Entry("Heure", "%d h %02d".format(Settings.alarmHour, Settings.alarmMinute), null, R.drawable.ic_timer, onClick = {
            android.app.TimePickerDialog(this, { _, h, m ->
                Settings.alarmHour = h; Settings.alarmMinute = m; alarmChanged()
            }, Settings.alarmHour, Settings.alarmMinute, true).show()
        })
        rows += Row.Choice("Jours", null, listOf("En semaine", "Tous les jours"), if (Settings.alarmWeekdays) 0 else 1) { i ->
            Settings.alarmWeekdays = i == 0; alarmChanged()
        }
        val srcIdx = Alarm.sources.indexOfFirst { it.first == Settings.alarmSource }.coerceAtLeast(0)
        rows += Row.Choice("Musique", null, listOf("Likés", "Mon mix", "Reprendre"), srcIdx) { i ->
            Settings.alarmSource = Alarm.sources[i].first; alarmChanged()
        }
    }

    /** Mix : titres des artistes que tu aimes, mélangés. */
    private fun playMix() {
        val seeds = (Store.likes() + Store.recentTracks()).filter { !it.local && !Store.isDisliked(it) }
        val artists = seeds.mapNotNull { it.artist }.distinct().shuffled().take(5)
        if (artists.isEmpty()) {
            snack("Like quelques titres d'abord (♥) pour créer ton mix")
            return
        }
        lifecycleScope.launch {
            busy(true)
            try {
                val found = artists.map { a -> async { runCatching { Music.songs(a).take(6) }.getOrDefault(emptyList()) } }.awaitAll()
                val mix = (found.flatten() + Store.likes().filter { !it.local }.shuffled().take(10)).distinctBy { it.url }
                    .filter { !Store.isDisliked(it) }.shuffled()
                if (mix.isEmpty()) snack("Mix impossible pour l'instant") else {
                    Music.play(mix, 0)
                    openNowPlayingSoon()
                }
            } finally {
                busy(false)
            }
        }
    }

    /**
     * « Accès rapide » : les derniers albums, artistes, playlists, podcasts ou chaînes ouverts,
     * en tête de page, à un seul toucher. Appui long : le retirer.
     */
    private fun quickOpenedRows(rows: MutableList<Row>, kinds: Set<String>) {
        if (!Settings.quickAccess) return
        val items = openedItems(kinds, viaTab = false)
        if (items.size < 2) return
        rows += Row.Header("Accès rapide")
        rows += Row.Quick(items)
    }

    /** Éléments de l'accès rapide. [viaTab] : depuis la recherche, on ferme la bulle et on passe d'abord sur le bon onglet. */
    /**
     * Ce qu'on a ouvert explicitement, complété par l'historique déjà connu de l'appli
     * (podcasts écoutés ou ouverts, chaînes ouvertes, albums récents, playlists) : la grille est remplie dès le départ.
     */
    private fun openedHistory(kinds: Set<String>): List<Store.Opened> {
        val out = ArrayList(Store.opened().filter { it.kind in kinds })
        if ("podcast" in kinds) {
            val pods = Store.podcasts()
            val byFeed = pods.associateBy { it.feedUrl }
            // Derniers épisodes écoutés, puis dernières ouvertures
            val listened = Store.recentEpisodes().mapNotNull { byFeed[it.feedUrl] }
            val opened = pods.filter { Store.podOpened(it.feedUrl) > 0 }.sortedByDescending { Store.podOpened(it.feedUrl) }
            (listened + opened).forEach { p -> out += Store.Opened("podcast", p.feedUrl, p.title, p.author, p.artwork) }
        }
        if ("channel" in kinds) {
            Store.subs().filter { Store.chanOpened(it.url) > 0 }.sortedByDescending { Store.chanOpened(it.url) }
                .forEach { c -> out += Store.Opened("channel", c.url, c.name, "Chaîne", c.avatar) }
        }
        if ("playlist" in kinds) Store.playlists().filter { it.tracks.isNotEmpty() }.forEach { p ->
            out += Store.Opened("playlist", p.id, p.name, "Playlist", p.tracks.firstOrNull()?.thumb)
        }
        val hidden = Store.openedHidden()
        return out.distinctBy { it.kind + "|" + it.url }.filterNot { (it.kind + "|" + it.url) in hidden }
    }

    private fun openedItems(kinds: Set<String>, viaTab: Boolean, max: Int = 6): List<Row.QuickItem> =
        openedHistory(kinds).mapNotNull { o ->
            val icon = when (o.kind) {
                "album" -> R.drawable.ic_library; "artist" -> R.drawable.ic_person; "playlist", "liked" -> R.drawable.ic_queue
                "podcast" -> R.drawable.ic_podcast; else -> R.drawable.ic_subs
            }
            val open: () -> Unit = when (o.kind) {
                "album" -> { { pushMusic(MPage.AlbumP(Music.Album(o.url, o.title, o.sub, o.thumb))) } }
                "artist" -> { { pushMusic(MPage.ArtistP(Music.Artist(o.url, o.title, o.thumb))) } }
                "playlist" -> {
                    if (Store.playlists().none { it.id == o.url }) return@mapNotNull null
                    { pushMusic(MPage.PlaylistP(o.url)) }
                }
                "liked" -> { { pushMusic(MPage.Liked) } }
                "podcast" -> { { openPodcast(Podcast(o.url, o.title, o.sub, o.thumb)) } }
                "channel" -> { { openChannel(Chan(o.url, o.title, o.thumb)) } }
                else -> return@mapNotNull null
            }
            val tab = when (o.kind) { "podcast" -> "podcasts"; "channel" -> "videos"; else -> "music" }
            val go: () -> Unit = if (!viaTab) open else { {
                if (searchOpen) toggleSearch()
                hideKeyboard()
                if (tab in filters) selectFilter(tab, 0)
                open()
            } }
            Row.QuickItem(o.title, o.thumb, icon, go) {
                Store.removeOpened(o.kind, o.url)
                snack("Retiré de l'accès rapide")
                renderAll()
                if (viaTab) updatePanel()
            }
        }.take(max)

    private fun musicRows(rows: MutableList<Row>) {
        val page = musicStack.lastOrNull()
        if (page != null) {
            musicPageRows(page, rows)
            return
        }
        val q = musicQuery
        if (q != null) {
            val r = musicResult
            if (r == null) {
                rows += Row.Note("Recherche de « $q »…")
                return
            }
            if (r.songs.isEmpty() && r.albums.isEmpty() && r.artists.isEmpty() && r.playlists.isEmpty()) {
                rows += Row.Note("Aucun résultat pour « $q ».", R.drawable.ic_music)
                return
            }
            if (r.songs.isNotEmpty()) {
                rows += Row.Header("Titres", "Tout lire") { Music.play(r.songs, 0); openNowPlayingSoon() }
                r.songs.indices.take(songsShown).forEach { rows += trackRow(r.songs, it) }
                if (songsShown < r.songs.size || Music.hasMore(q, "music_songs")) rows += moreRow("songs", "Plus de titres") {
                    songsShown += 12
                    if (songsShown > r.songs.size && Music.hasMore(q, "music_songs")) {
                        val known = r.songs.map { it.url }.toHashSet()
                        r.songs = r.songs + Music.searchMore(q, "music_songs").filterIsInstance<StreamInfoItem>()
                            .map(Music::track).filter { it.url !in known }
                    }
                }
            }
            if (r.artists.isNotEmpty()) {
                rows += Row.Header("Artistes")
                r.artists.take(4).forEach { rows += artistRow(it) }
            }
            if (r.albums.isNotEmpty()) {
                rows += Row.Header("Albums")
                r.albums.take(albumsShown).forEach { rows += albumRow(it, "Album") }
                if (albumsShown < r.albums.size || Music.hasMore(q, "music_albums")) rows += moreRow("albums", "Plus d'albums") {
                    albumsShown += 12
                    if (albumsShown > r.albums.size && Music.hasMore(q, "music_albums")) {
                        val known = r.albums.map { it.url }.toHashSet()
                        r.albums = r.albums + Music.searchMore(q, "music_albums").filterIsInstance<org.schabi.newpipe.extractor.playlist.PlaylistInfoItem>()
                            .map(Music::album).filter { it.url !in known }
                    }
                }
            }
            if (r.playlists.isNotEmpty()) {
                rows += Row.Header("Playlists")
                r.playlists.take(6).forEach { rows += albumRow(it, "Playlist") }
            }
            return
        }

        // Accueil musique : raccourcis de l'appareil en haut, hors des blocs
        deviceRows(rows, "music")
        quickOpenedRows(rows, setOf("album", "artist", "playlist", "liked"))
        quickMusic(rows)
        stripArtists(rows)
        suggestTracks(rows)
        communityPlaylists(rows)
        genreRows(rows)
        recapEntry(rows)
        val likes = Store.likes()
        val pls = Store.playlists()
        val recent = Store.recentTracks()
        rows += Row.Header("Ma musique")
        rows += Row.Track(
            "Titres likés", "${likes.size} titre" + if (likes.size > 1) "s" else "", null,
            onClick = { pushMusic(MPage.Liked) }
        )
        rows += Row.Track("Mix d'après tes goûts", "Titres de tes artistes, mélangés", null, onClick = { playMix() })
        pls.forEach { p ->
            rows += Row.Track(
                p.name, "Playlist · ${p.tracks.size} titres", p.tracks.firstOrNull()?.thumb,
                onClick = { pushMusic(MPage.PlaylistP(p.id)) }, onLong = { playlistMenu(p) }, tile = false
            )
        }
        rows += Row.Track("Nouvelle playlist…", null, null, onClick = {
            NowPlayingActivity.askName(this, "Nouvelle playlist", "") { Store.createPlaylist(it); render(MUSIC) }
        })
        val myAlbums = Store.savedAlbums()
        if (myAlbums.isNotEmpty()) {
            rows += Row.Header("Albums enregistrés")
            rows += Row.Cards(myAlbums.map { a ->
                Row.Card(albumName(a.title), a.artist, a.thumb, onClick = { pushMusic(MPage.AlbumP(a)) }, onLong = { albumMenu(a) }, onPlay = { playAlbum(a, false) })
            })
        }
        val myArtists = Store.savedArtists()
        val recentAlbums = Store.recentAlbums()
        if (recentAlbums.isNotEmpty()) {
            rows += Row.Header("Albums écoutés récemment")
            rows += Row.Cards(recentAlbums.map { a ->
                Row.Card(albumName(a.title), a.artist, a.thumb, onClick = { pushMusic(MPage.AlbumP(a)) }, onLong = { albumMenu(a, recent = true) }, onPlay = { playAlbum(a, false) })
            })
        }
        val recentArtists = Store.recentArtists().filterNot { r -> myArtists.any { it.url == r.url } }
        if (recentArtists.isNotEmpty()) {
            rows += Row.Header("Artistes récents")
            rows += Row.Cards(recentArtists.map { a ->
                Row.Card(a.name, null, a.thumb, round = true, onClick = { pushMusic(MPage.ArtistP(a)) }, onLong = { artistMenu(a, recent = true) })
            })
        }
        if (recent.isNotEmpty()) {
            rows += Row.Header("Titres écoutés récemment", "Tout voir") { pushMusic(MPage.Recent) }
            rows += Row.Cards(recent.take(15).mapIndexed { i, t ->
                Row.Card(t.title, t.artist, t.thumb, onClick = { Music.play(recent, i); openNowPlayingSoon() },
                    onLong = { trackMenu(t, null, i) })
            })
        }

        // Musique du téléphone
        rows += Row.Header("Sur ce téléphone")
        if (!hasMediaPerm()) {
            rows += Row.Entry(
                "Afficher ma musique", "Autorise l'accès aux fichiers audio du téléphone", null, R.drawable.ic_music,
                onClick = { askMediaPerm() }
            )
        } else {
            val local = localMusic
            if (local == null) {
                rows += Row.Note("Chargement…")
                loadLocalMusic()
            } else if (local.isEmpty()) {
                rows += Row.Note("Aucune musique trouvée sur le téléphone.")
            } else {
                val albums = Music.localAlbums(local)
                rows += Row.Cards(albums.take(15).map { a ->
                    Row.Card(a.title, a.artist, a.thumb, onClick = { pushMusic(MPage.LocalAlbumP(a)) })
                })
                rows += Row.Track("Tous les titres", "${local.size} titres", null, onClick = { pushMusic(MPage.LocalAll) })
                rows += Row.Track("Albums", "${albums.size} albums", null, onClick = { pushMusic(MPage.LocalAlbums) })
                rows += Row.Track(
                    "Artistes", "${local.mapNotNull { it.artist }.distinct().size} artistes", null, round = true,
                    onClick = { pushMusic(MPage.LocalArtists) }
                )
            }
        }
        rows += Row.Note("Cherche un titre, un album ou un artiste avec la barre en haut.")
    }

    private fun musicPageRows(page: MPage, rows: MutableList<Row>) {
        fun list(
            title: String, sub: String?, thumb: String?, tracks: List<Track>, numbered: Boolean = false,
            playlistId: String? = null, round: Boolean = false, onMore: (() -> Unit)? = null,
            onPlayed: (() -> Unit)? = null, saveLabel: String? = null, saved: Boolean = false, onSave: (() -> Unit)? = null
        ) {
            rows += Row.MusicHeader(
                albumName(title), sub, thumb, round,
                onPlay = if (tracks.isEmpty()) null else ({ onPlayed?.invoke(); Music.play(tracks, 0); openNowPlayingSoon() }),
                onShuffle = if (tracks.size < 2) null else ({ onPlayed?.invoke(); Music.play(tracks, (tracks.indices).random(), shuffled = true); openNowPlayingSoon() }),
                onMore = onMore, saveLabel = saveLabel, saved = saved, onSave = onSave
            )
            tracks.indices.forEach { rows += trackRow(tracks, it, numbered, playlistId, onPlayed) }
        }
        when (page) {
            is MPage.Recap -> recapRows(page.month, rows)
            is MPage.Genres -> {
                rows += Row.Header("Genres et ambiances")
                val lead = listOf("rock", "pop", "indie")
                val all = lead.mapNotNull { Music.genre(it) } + Music.genres.filter { it.key !in lead }
                rows += Row.Grid(all.map { g -> Row.Card(g.name, null, g.art, onClick = { pushMusic(MPage.GenreP(g)) }) }, 3)
            }
            is MPage.GenreP -> {
                val g = page.genre
                val pls = page.playlists
                val first = pls?.firstOrNull()
                rows += Row.MusicHeader(
                    g.name, pls?.let { "${it.size} playlists d'auditeurs" } ?: "Playlists d'auditeurs", g.art, false,
                    onPlay = first?.let { { playAlbum(it, false) } },
                    onShuffle = pls?.takeIf { it.isNotEmpty() }?.let { l -> { playAlbum(l.random(), true) } }
                )
                when {
                    page.error != null -> rows += Row.Note("Impossible de charger : ${page.error}")
                    pls == null -> rows += Row.Note("Chargement…")
                    else -> pls.forEach { a ->
                        rows += Row.Track(
                            a.title,
                            listOfNotNull(a.artist?.let { "par $it" }, a.count.takeIf { it > 0 }?.let { "$it titres" }).joinToString(" · "),
                            a.thumb, liked = Store.isAlbumSaved(a.url),
                            onClick = { pushMusic(MPage.AlbumP(a)) }, onLong = { albumMenu(a) }
                        )
                    }
                }
            }
            is MPage.AlbumP -> {
                val t = page.tracks
                when {
                    page.error != null -> {
                        rows += Row.MusicHeader(albumName(page.album.title), page.album.artist, page.album.thumb, false, null, null)
                        rows += Row.Note("Impossible de charger : ${page.error}")
                    }
                    t == null -> {
                        rows += Row.MusicHeader(albumName(page.album.title), page.album.artist, page.album.thumb, false, null, null)
                        rows += Row.Note("Chargement…")
                    }
                    else -> {
                        val total = t.sumOf { it.duration }
                        val saved = Store.isAlbumSaved(page.album.url)
                        list(
                            page.album.title,
                            listOfNotNull(page.album.artist, "${t.size} titres", Yt.formatDuration(total).ifEmpty { null }).joinToString(" · "),
                            page.album.thumb, t, numbered = true,
                            onPlayed = { Store.addRecentAlbum(page.album) },
                            saveLabel = if (saved) "Ajouté" else "Ajouter", saved = saved,
                            onSave = {
                                snack(if (Store.toggleAlbum(page.album)) "Ajouté à tes albums" else "Retiré de tes albums")
                                render(MUSIC)
                            }
                        )
                    }
                }
            }
            is MPage.ArtistP -> {
                val a = page.artist
                val songs = page.songs
                val followed = Store.isArtistSaved(a.url)
                rows += Row.MusicHeader(
                    a.name, "Artiste", a.thumb, true,
                    onPlay = songs?.takeIf { it.isNotEmpty() }?.let { s -> { Music.play(s, 0); openNowPlayingSoon() } },
                    onShuffle = songs?.takeIf { it.size > 1 }?.let { s -> { Music.play(s, s.indices.random(), true); openNowPlayingSoon() } },
                    saveLabel = if (followed) "Suivi" else "Suivre", saved = followed,
                    onSave = {
                        snack(if (Store.toggleArtist(a)) "Tu suis ${a.name}" else "Tu ne suis plus ${a.name}")
                        render(MUSIC)
                    }
                )
                when {
                    page.error != null -> rows += Row.Note("Impossible de charger : ${page.error}")
                    songs == null -> rows += Row.Note("Chargement…")
                    else -> {
                        if (songs.isNotEmpty()) {
                            rows += Row.Header("Titres populaires")
                            songs.indices.forEach { rows += trackRow(songs, it) }
                        }
                        val al = page.albums.orEmpty()
                        if (al.isNotEmpty()) {
                            rows += Row.Header("Albums")
                            rows += Row.Cards(al.map { x -> Row.Card(x.title, x.artist, x.thumb, onClick = { pushMusic(MPage.AlbumP(x)) }, onLong = { albumMenu(x) }, onPlay = { playAlbum(x, false) }) })
                        }
                        if (songs.isEmpty() && al.isEmpty()) rows += Row.Note("Rien trouvé pour cet artiste.")
                    }
                }
            }
            is MPage.PlaylistP -> {
                val p = Store.playlists().firstOrNull { it.id == page.id }
                if (p == null) {
                    rows += Row.Note("Playlist supprimée.")
                    return
                }
                list(p.name, "Playlist · ${p.tracks.size} titres", p.tracks.firstOrNull()?.thumb, p.tracks, playlistId = p.id, onMore = { playlistMenu(p) })
                if (p.tracks.isEmpty()) rows += Row.Note("Playlist vide.\nAppui long sur un titre → « Ajouter à une playlist… »")
            }
            MPage.Liked -> {
                val l = Store.likes()
                list("Titres likés", "${l.size} titres", null, l)
                if (l.isEmpty()) rows += Row.Note("Touche ♥ sur l'écran de lecture, ou appui long sur un titre → « J'aime ».")
            }
            MPage.Recent -> list("Écoutés récemment", null, null, Store.recentTracks())
            is MPage.LocalAlbumP -> list(page.album.title, listOfNotNull(page.album.artist, "${page.album.tracks.size} titres").joinToString(" · "), page.album.thumb, page.album.tracks, numbered = true)
            is MPage.LocalArtistP -> {
                val t = localMusic.orEmpty().filter { it.artist == page.name }
                list(page.name, "${t.size} titres", t.firstOrNull()?.thumb, t, round = true)
            }
            MPage.LocalAll -> {
                val t = localMusic.orEmpty().sortedBy { it.title.lowercase() }
                list("Tous les titres", "${t.size} titres sur le téléphone", null, t)
            }
            MPage.LocalAlbums -> {
                rows += Row.Header("Albums du téléphone")
                Music.localAlbums(localMusic.orEmpty()).forEach { a ->
                    rows += Row.Track(a.title, listOfNotNull(a.artist, "${a.tracks.size} titres").joinToString(" · "), a.thumb,
                        onClick = { pushMusic(MPage.LocalAlbumP(a)) })
                }
            }
            MPage.LocalArtists -> {
                rows += Row.Header("Artistes du téléphone")
                localMusic.orEmpty().groupBy { it.artist ?: "Artiste inconnu" }.toSortedMap(String.CASE_INSENSITIVE_ORDER)
                    .forEach { (name, t) ->
                        rows += Row.Track(name, "${t.size} titres", t.firstOrNull()?.thumb, round = true,
                            onClick = { pushMusic(MPage.LocalArtistP(name)) })
                    }
            }
        }
    }

    // ——— Minuteur, infos, file d'attente ———

    /** Liste des chapitres de la vidéo ou de l'épisode : toucher pour y aller. */
    private fun chaptersSheet() {
        val chs = Playback.currentInfo()?.chapters.orEmpty()
        if (chs.isEmpty()) return
        val cur = chs.lastOrNull { it.first <= player.currentPosition }
        sheet("Chapitres", "${chs.size} chapitres", chs.map { (ms, t) ->
            Opt(if (cur?.first == ms) R.drawable.ic_play else R.drawable.ic_queue, Yt.formatDuration(ms / 1000).ifEmpty { "0:00" } + "  ·  " + t) {
                player.seekTo(ms); updateChips()
            }
        })
    }

    private fun updateChips() {
        findViewById<Chip>(R.id.chipSleep).text = Playback.sleepLabel()?.let { "Minuteur · $it" } ?: getString(R.string.sleep)
        // Compte à rebours autour du bouton lecture du mini-lecteur
        SleepRing.sync(miniPlay, miniPlay.imageTintList?.defaultColor ?: MaterialColors.getColor(miniPlay, com.google.android.material.R.attr.colorOnSurface))
        val n = Playback.queue.size
        findViewById<Chip>(R.id.chipQueue).text = if (n > 0) "File · $n" else getString(R.string.queue)
        val info = Playback.currentInfo()
        findViewById<Chip>(R.id.chipInfo).isVisible = info != null
        val chs = info?.chapters.orEmpty()
        findViewById<Chip>(R.id.chipChapters).apply {
            isVisible = chs.isNotEmpty()
            val cur = chs.lastOrNull { it.first <= player.currentPosition }
            text = if (cur != null) "Chapitre · ${cur.second}".take(40) else "Chapitres · ${chs.size}"
        }
        findViewById<Chip>(R.id.chipVolume).text = VolumeBoost.label()
        // Qualité : celle en cours de lecture (vidéos YouTube)
        val qChip = findViewById<Chip>(R.id.chipQuality)
        qChip.isVisible = PlayerHolder.current != null
        val h = player.videoFormat?.height?.takeIf { it > 0 }
        qChip.text = if (h != null) "Qualité · ${h}p" else "Qualité"
        if (Playback.sleepAt > 0) {
            ui.removeCallbacks(ticker)
            ui.postDelayed(ticker, 30_000)
        }
    }

    private val heights = listOf(240, 360, 480, 720, 1080, 1440)

    /** Change la qualité de la vidéo en cours, à la même position (retenue pour les suivantes). */
    private fun qualityMenu() {
        val cur = player.videoFormat?.height
        sheet(
            "Qualité vidéo", "Retenue pour les prochaines vidéos. Plus bas = moins de données.",
            heights.reversed().map { h ->
                val mark = if (h == Settings.maxHeight) "✓ " else ""
                Opt(R.drawable.ic_hd, "$mark${h}p" + if (h == cur) " (en cours)" else "") { applyQuality(h) }
            }
        )
    }

    private fun applyQuality(h: Int) {
        Settings.maxHeight = h
        reloadVideo("Qualité ${h}p", "Qualité ${h}p pour les prochaines vidéos")
    }

    /** Relance la vidéo en cours à la même position (nouvelle qualité d'image ou de son). */
    private fun reloadVideo(done: String, later: String) {
        val v = PlayerHolder.current
        if (v == null || !PlayerHolder.videoMode) { snack(later); return }
        val pos = player.currentPosition
        if (pos > 0) Store.setPosition(v.url, pos)
        lifecycleScope.launch {
            busy(true)
            try {
                Playback.playYoutube(v.url, audioOnly = false)
                snack(done)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                snack("Changement impossible : ${e.message}")
            } finally {
                busy(false)
            }
        }
    }

    /** Qualité du son : retenue pour les prochaines lectures, appliquée tout de suite à la vidéo en cours. */
    private fun audioQualityMenu() {
        val notes = mapOf("best" to " · le meilleur flux", "normal" to " · environ 128 kb/s", "saver" to " · le plus léger")
        sheet(
            "Qualité du son", "Retenue pour les prochaines lectures. Économie = moins de données mobiles.",
            Settings.audioQualities.map { (k, label) ->
                val mark = if (k == Settings.audioQuality) "✓ " else ""
                Opt(R.drawable.ic_audio, "$mark$label${notes[k].orEmpty()}") {
                    Settings.audioQuality = k
                    reloadVideo("Son : $label", "Son : $label pour les prochaines lectures")
                }
            }
        )
    }

    /** Plein écran : image et son au même endroit. */
    private fun fullscreenQualityMenu() {
        val h = player.videoFormat?.height?.takeIf { it > 0 }
        val aLabel = Settings.audioQualities.firstOrNull { it.first == Settings.audioQuality }?.second ?: "Meilleure"
        val kbps = player.audioFormat?.bitrate?.takeIf { it > 0 }?.let { " (${it / 1000} kb/s)" } ?: ""
        val opts = mutableListOf<Opt>()
        if (PlayerHolder.current != null) opts += Opt(R.drawable.ic_hd, "Image · " + (h?.let { "${it}p" } ?: "${Settings.maxHeight}p max")) { qualityMenu() }
        opts += Opt(R.drawable.ic_audio, "Son · $aLabel$kbps") { audioQualityMenu() }
        sheet("Qualité", null, opts)
    }

    private var fsButtons: List<View> = emptyList()

    /**
     * Plein écran : boutons « Son » (volume, égaliseur) et « Qualité » dans la barre du bas du lecteur,
     * à côté des sous-titres et des réglages. Ils apparaissent et disparaissent avec les commandes.
     */
    private fun setupFullscreenButtons() {
        val bar = playerView.findViewById<View>(androidx.media3.ui.R.id.exo_basic_controls) as? ViewGroup ?: return
        val d = resources.displayMetrics.density
        fun button(icon: Int, desc: String, run: () -> Unit) = ImageButton(this).apply {
            setImageResource(icon)
            contentDescription = desc
            imageTintList = android.content.res.ColorStateList.valueOf(android.graphics.Color.WHITE)
            scaleType = android.widget.ImageView.ScaleType.FIT_CENTER
            val pad = (12 * d).toInt()
            setPadding(pad, pad, pad, pad)
            background = with(android.util.TypedValue()) {
                theme.resolveAttribute(android.R.attr.selectableItemBackgroundBorderless, this, true)
                androidx.core.content.ContextCompat.getDrawable(this@MainActivity, resourceId)
            }
            layoutParams = LinearLayout.LayoutParams((48 * d).toInt(), (48 * d).toInt())
            tooltipText = desc
            setOnClickListener { run() }
        }
        val sound = button(R.drawable.ic_volume, "Son") { VolumeBoost.show(this) { updateChips() } }
        val quality = button(R.drawable.ic_hd, "Qualité") { fullscreenQualityMenu() }
        bar.addView(quality, 0)
        bar.addView(sound, 0)
        fsButtons = listOf(sound, quality)
        fsButtons.forEach { it.isVisible = fullscreen }
    }

    // Bouton ▶ flottant : sur une page d'album, d'artiste ou de playlist, une fois l'en-tête passé
    private var pagePlay: View? = null
    private var pagePlayAction: (() -> Unit)? = null
    private var pagePlayOn = false

    private fun updatePagePlay(action: (() -> Unit)?, rv: RecyclerView) {
        pagePlayAction = action
        val first = (rv.layoutManager as? androidx.recyclerview.widget.LinearLayoutManager)?.findFirstVisibleItemPosition() ?: 0
        val headView = rv.layoutManager?.findViewByPosition(0)
        val gone = headView == null || first > 0 || headView.bottom < headView.height * 0.3f
        val on = action != null && gone
        if (on && pagePlay == null) {
            val d = resources.displayMetrics.density
            val shell = findViewById<FrameLayout>(R.id.shell)
            val b = com.google.android.material.button.MaterialButton(this, null, com.google.android.material.R.attr.materialIconButtonFilledStyle).apply {
                setIconResource(R.drawable.ic_play)
                iconSize = (24 * d).toInt()
                iconGravity = com.google.android.material.button.MaterialButton.ICON_GRAVITY_TEXT_START
                iconPadding = 0
                insetTop = 0; insetBottom = 0
                minWidth = 0; minHeight = 0
                setPadding(0, 0, 0, 0)
                cornerRadius = if (Ui.square) 0 else (26 * d).toInt()
                elevation = 6 * d
                contentDescription = "Tout lire"
                alpha = 0f
                visibility = View.GONE
                setOnClickListener { vibrate(); Fx.pop(this, 0.8f); pagePlayAction?.invoke() }
            }
            shell.addView(b, FrameLayout.LayoutParams((52 * d).toInt(), (52 * d).toInt(), android.view.Gravity.TOP or android.view.Gravity.END).apply {
                marginEnd = (16 * d).toInt()
            })
            pagePlay = b
        }
        val b = pagePlay ?: return
        if (on == pagePlayOn) return
        pagePlayOn = on
        val d = resources.displayMetrics.density
        b.animate().cancel()
        if (on) {
            val loc = IntArray(2); val sh = IntArray(2)
            pager.getLocationInWindow(loc); findViewById<View>(R.id.shell).getLocationInWindow(sh)
            b.translationY = (loc[1] - sh[1]) + 10 * d
            b.visibility = View.VISIBLE
            b.scaleX = 0.5f; b.scaleY = 0.5f
            b.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(if (Settings.moving) 280 else 0)
                .setInterpolator(android.view.animation.OvershootInterpolator(2f)).start()
        } else {
            b.animate().alpha(0f).scaleX(0.6f).scaleY(0.6f).setDuration(if (Settings.moving) 160 else 0)
                .withEndAction { b.visibility = View.GONE }.start()
        }
    }

    // Pastille « Haut de la liste » : apparaît quand on remonte après être descendu loin
    private var topPill: TextView? = null
    private var topPillOn = false
    private var topPillUp = 0

    private fun setupTopPill() {
        val d = resources.displayMetrics.density
        val shell = findViewById<FrameLayout>(R.id.shell)
        val bg = com.google.android.material.color.MaterialColors.getColor(shell, com.google.android.material.R.attr.colorPrimary)
        val fg = com.google.android.material.color.MaterialColors.getColor(shell, com.google.android.material.R.attr.colorOnPrimary)
        val pill = TextView(this).apply {
            text = "Haut de la liste"
            textSize = 13.5f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(fg)
            gravity = android.view.Gravity.CENTER_VERTICAL
            val icon = androidx.core.content.ContextCompat.getDrawable(context, R.drawable.ic_arrow_up)?.mutate()
            icon?.setTint(fg)
            icon?.setBounds(0, 0, (16 * d).toInt(), (16 * d).toInt())
            setCompoundDrawables(icon, null, null, null)
            compoundDrawablePadding = (6 * d).toInt()
            setPadding((14 * d).toInt(), (9 * d).toInt(), (16 * d).toInt(), (9 * d).toInt())
            background = android.graphics.drawable.GradientDrawable().apply { cornerRadius = 100 * d; setColor(bg) }
            elevation = 8 * d
            alpha = 0f
            visibility = View.GONE
            contentDescription = "Revenir en haut de la liste"
            setOnClickListener {
                val rv = lists[pager.currentItem] ?: return@setOnClickListener
                performHapticFeedback(android.view.HapticFeedbackConstants.CONTEXT_CLICK)
                rv.stopScroll()
                val first = (rv.layoutManager as? androidx.recyclerview.widget.LinearLayoutManager)?.findFirstVisibleItemPosition() ?: 0
                if (first > 14) rv.scrollToPosition(10)
                rv.smoothScrollToPosition(0)
                showTopPill(false)
            }
        }
        shell.addView(pill, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT,
            android.view.Gravity.TOP or android.view.Gravity.CENTER_HORIZONTAL
        ))
        topPill = pill
    }

    private fun topPillScroll(rv: RecyclerView, dy: Int) {
        if (rv !== lists[pager.currentItem]) return
        val off = rv.computeVerticalScrollOffset()
        if (dy < 0) topPillUp -= dy else if (dy > 0) topPillUp = 0
        when {
            off < rv.height * 0.8f -> showTopPill(false)
            dy > 4 -> showTopPill(false)
            off > rv.height * 2.5f && topPillUp > 60 * resources.displayMetrics.density -> showTopPill(true)
        }
    }

    private fun showTopPill(on: Boolean) {
        val pill = topPill ?: return
        if (on == topPillOn) return
        topPillOn = on
        val d = resources.displayMetrics.density
        pill.animate().cancel()
        if (on) {
            // Juste sous l'en-tête, au-dessus de la liste
            val loc = IntArray(2); val sh = IntArray(2)
            pager.getLocationInWindow(loc); findViewById<View>(R.id.shell).getLocationInWindow(sh)
            val y = (loc[1] - sh[1]) + 10 * d
            pill.visibility = View.VISIBLE
            pill.translationY = y - 16 * d
            pill.scaleX = 0.85f; pill.scaleY = 0.85f
            pill.animate().alpha(1f).translationY(y).scaleX(1f).scaleY(1f).setDuration(if (Settings.moving) 300 else 0)
                .setInterpolator(android.view.animation.OvershootInterpolator(1.6f)).start()
        } else {
            pill.animate().alpha(0f).translationY(pill.translationY - 12 * d).scaleX(0.9f).scaleY(0.9f)
                .setDuration(if (Settings.moving) 180 else 0).withEndAction { pill.visibility = View.GONE }.start()
        }
    }

    private fun sleepMenu() {
        val opts = mutableListOf<Opt>()
        listOf(10, 15, 30, 45, 60, 90).forEach { m ->
            opts += Opt(R.drawable.ic_timer, "$m minutes") { Playback.setSleep(m); snack("Arrêt dans $m min") }
        }
        opts += Opt(R.drawable.ic_timer, "À la fin de la vidéo / de l'épisode") {
            Playback.setSleepEndOfItem()
            snack("Arrêt à la fin de l'élément en cours")
        }
        if (Playback.sleepLabel() != null) opts += Opt(R.drawable.ic_close, "Désactiver le minuteur") { Playback.cancelSleep() }
        sheet("Minuteur de sommeil", Playback.sleepLabel()?.let { "En cours : $it" }, opts)
    }

    private fun playerMenu() {
        val opts = mutableListOf(
            Opt(R.drawable.ic_timer, "Minuteur de sommeil") { sleepMenu() },
            Opt(R.drawable.ic_queue, "File d'attente (${Playback.queue.size})") { queueSheet() }
        )
        if (Playback.currentInfo() != null) opts.add(1, Opt(R.drawable.ic_info, "Description et chapitres") { infoSheet() })
        sheet(player.mediaMetadata.title?.toString(), player.mediaMetadata.artist?.toString(), opts)
    }

    /** Description et chapitres de l'élément en cours ; toucher un chapitre y saute. */
    private fun infoSheet() {
        val info = Playback.currentInfo() ?: return
        val dlg = BottomSheetDialog(this)
        val d = resources.displayMetrics.density
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, (4 * d).toInt(), 0, (24 * d).toInt())
        }
        fun text(t: CharSequence, attr: Int, top: Int = 8) = TextView(this).apply {
            text = t
            TextViewCompat.setTextAppearance(this, attrRes(attr))
            setPadding((24 * d).toInt(), (top * d).toInt(), (24 * d).toInt(), (4 * d).toInt())
        }
        box.addView(text(player.mediaMetadata.title ?: "", com.google.android.material.R.attr.textAppearanceTitleMedium))
        // Chaîne, date de publication et nombre de vues
        Playback.currentVid()?.takeIf { it.url == player.currentMediaItem?.mediaId }?.let { v ->
            val line = listOfNotNull(
                v.uploader,
                v.date.takeIf { it > 0 }?.let { "Publiée le " + Yt.fullDate(it) },
                Yt.views(v.views)
            ).joinToString(" · ")
            if (line.isNotEmpty()) box.addView(text(line, com.google.android.material.R.attr.textAppearanceBodyMedium, 0).apply { alpha = 0.75f })
        }
        if (info.chapters.isNotEmpty()) {
            box.addView(text("Chapitres", com.google.android.material.R.attr.textAppearanceLabelLarge, 16))
            info.chapters.forEach { (ms, title) ->
                val row = layoutInflater.inflate(R.layout.item_sheet_option, box, false)
                row.findViewById<ImageView>(R.id.icon).setImageResource(R.drawable.ic_play)
                row.findViewById<TextView>(R.id.label).text = Yt.formatDuration(ms / 1000).ifEmpty { "0:00" } + "  ·  " + title
                row.setOnClickListener {
                    player.seekTo(ms)
                    player.play()
                    dlg.dismiss()
                }
                box.addView(row)
            }
        }
        info.description?.let { desc ->
            box.addView(text("Description", com.google.android.material.R.attr.textAppearanceLabelLarge, 16))
            val body = if (info.html || desc.contains("<")) androidx.core.text.HtmlCompat.fromHtml(desc, androidx.core.text.HtmlCompat.FROM_HTML_MODE_COMPACT) else desc
            box.addView(text(body, com.google.android.material.R.attr.textAppearanceBodyMedium).apply {
                setTextIsSelectable(true)
                movementMethod = android.text.method.LinkMovementMethod.getInstance()
                android.text.util.Linkify.addLinks(this, android.text.util.Linkify.WEB_URLS)
            })
        }
        Ui.applyFont(box)
        dlg.setContentView(androidx.core.widget.NestedScrollView(this).apply { addView(box) })
        dlg.show()
    }

    private fun queueSheet() {
        val q = Playback.queue
        val opts = q.mapIndexed { i, item ->
            Opt(R.drawable.ic_close, "${i + 1}. ${item.title}") {
                Playback.removeFromQueue(i)
                snack("Retiré de la file")
            }
        }.toMutableList()
        if (q.isNotEmpty()) opts += Opt(R.drawable.ic_delete, "Vider la file") { Playback.clearQueue() }
        sheet(
            "File d'attente",
            if (q.isEmpty()) "Vide. Appui long sur une vidéo ou un épisode → « Lire ensuite » ou « Ajouter à la file »."
            else "Toucher un élément pour le retirer. La suite démarre à la fin de la lecture en cours.",
            opts
        )
    }

    // ——— Diagnostic ———

    private fun runDiagnostic() {
        val d = resources.displayMetrics.density
        val text = TextView(this).apply {
            typeface = android.graphics.Typeface.MONOSPACE
            textSize = 12f
            setTextIsSelectable(true)
            setPadding((20 * d).toInt(), (8 * d).toInt(), (20 * d).toInt(), (8 * d).toInt())
            text = "Tests en cours…\n"
        }
        val scroll = android.widget.ScrollView(this).apply { addView(text) }
        val log = StringBuilder()
        val dlg = MaterialAlertDialogBuilder(this)
            .setTitle("Diagnostic YouTube · en cours…")
            .setView(scroll)
            .setPositiveButton("Copier", null)
            .setNegativeButton("Fermer", null)
            .show()
        // « Copier » ne ferme pas la fenêtre (sinon les tests en cours s'arrêtaient)
        dlg.getButton(android.content.DialogInterface.BUTTON_POSITIVE).setOnClickListener {
            val cm = getSystemService(android.content.ClipboardManager::class.java)
            cm.setPrimaryClip(android.content.ClipData.newPlainText("Diagnostic Wire", log.toString()))
            snack(if (log.contains("Terminé.")) "Résultat copié : tu peux le coller dans un message"
                else "Copié, mais les tests ne sont pas finis : attends « Terminé » pour tout avoir")
        }
        val job = lifecycleScope.launch {
            Diagnostic.run(applicationContext) { line ->
                log.append(line).append('\n')
                text.text = log
                scroll.post { scroll.fullScroll(View.FOCUS_DOWN) }
            }
            dlg.setTitle("Diagnostic YouTube · terminé")
        }
        dlg.setOnDismissListener { if (!job.isCompleted) job.cancel() }
    }

    // ——— Mises à jour ———

    private var autoUpdating = false

    /**
     * Au démarrage : s'il y a une nouvelle version, elle se télécharge en silence,
     * puis s'installe dès que rien ne joue (Wire se ferme quelques secondes et prévient quand c'est fait).
     */
    private fun silentUpdate(): Boolean {
        if (!Settings.autoUpdate || autoUpdating) return false
        autoUpdating = true
        lifecycleScope.launch {
            try {
                val u = Updates.check(applicationContext)
                Settings.lastUpdateCheck = System.currentTimeMillis()
                showUpdateDot(u != null)
                if (u == null) return@launch
                val apk = SelfUpdate.download(applicationContext, u)
                // On n'interrompt pas une écoute : on attend que rien ne joue
                while (player.isPlaying || Caster.isCasting) kotlinx.coroutines.delay(20_000)
                snack("Mise à jour vers la v${u.version}…")
                kotlinx.coroutines.delay(1_500)
                withContext(Dispatchers.IO) { SelfUpdate.install(applicationContext, apk) }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Échec discret : la pastille et le bouton de mise à jour restent là
            } finally {
                autoUpdating = false
            }
        }
        return true
    }

    private fun autoUpdateCheck() {
        if (silentUpdate()) return
        if (System.currentTimeMillis() - Settings.lastUpdateCheck < 12 * 3600_000L) {
            // Vérification discrète : seulement la pastille sur l'icône, sans fenêtre
            lifecycleScope.launch {
                try { showUpdateDot(Updates.check(applicationContext) != null) } catch (e: CancellationException) { throw e } catch (_: Exception) {}
            }
            return
        }
        checkUpdate(manual = false)
    }

    private fun showUpdateDot(available: Boolean) {
        findViewById<View>(R.id.updateDot).isVisible = available
        val icon = findViewById<ImageView>(R.id.updateIcon)
        icon.imageTintList = android.content.res.ColorStateList.valueOf(
            MaterialColors.getColor(
                icon, if (available) com.google.android.material.R.attr.colorPrimary
                else com.google.android.material.R.attr.colorOnSurfaceVariant
            )
        )
        findViewById<View>(R.id.updateBtn).contentDescription =
            if (available) "Nouvelle version disponible" else "Rechercher une mise à jour"
    }

    private fun checkUpdate(manual: Boolean) {
        lifecycleScope.launch {
            try {
                val u = Updates.check(applicationContext)
                Settings.lastUpdateCheck = System.currentTimeMillis()
                showUpdateDot(u != null)
                if (u == null) {
                    if (manual) snack("Tu as la dernière version (v${Updates.current(this@MainActivity)})")
                    return@launch
                }
                MaterialAlertDialogBuilder(this@MainActivity)
                    .setTitle("Nouvelle version : v${u.version}")
                    .setMessage("Tu as la v${Updates.current(this@MainActivity)}. La nouvelle version va se télécharger puis s'installer par-dessus (tes données sont gardées).")
                    .setPositiveButton("Installer") { _, _ -> Updates.downloadAndInstall(this@MainActivity, u) }
                    .setNegativeButton("Plus tard", null)
                    .show()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (manual) snack("Vérification impossible : ${e.message}")
            }
        }
    }

    // ——— Réglages ———

    /** Réglages rangés en groupes repliables : toucher « Afficher » / « Replier » à droite du titre. */
    private fun settingsRows(rows: MutableList<Row>) {
        val all = mutableListOf<Row>()
        settingsAll(all)
        val folded = Settings.settingsFolded
        var i = 0
        while (i < all.size) {
            val h = all[i] as? Row.Header
            if (h == null || h.action != null) { rows += all[i]; i++; continue }
            var j = i + 1
            while (j < all.size && !(all[j] is Row.Header && (all[j] as Row.Header).action == null)) j++
            val n = all.subList(i + 1, j).count { it !is Row.Header }
            val closed = h.text in folded
            rows += Row.Header(h.text, if (closed) "Afficher ($n)" else "Replier") {
                Settings.settingsFolded = if (closed) folded - h.text else folded + h.text
                renderPhys(pager.currentItem)
            }
            if (!closed) {
                if (h.text == "Apparence") rows += Row.Preview
                rows.addAll(all.subList(i + 1, j))
            }
            i = j
        }
    }

    private fun settingsAll(rows: MutableList<Row>) {
        val me = Profiles.current()
        rows += Row.Header("Utilisateur")
        rows += Row.Entry(
            if (Profiles.isPhoto(me.icon)) me.name else "${me.icon}  ${me.name}",
            if (Profiles.list().size > 1) "Toucher pour changer d'utilisateur ou en ajouter un" else "Ajoute d'autres utilisateurs : chacun ses abonnements, son historique, ses couleurs",
            null, R.drawable.ic_person, onClick = { profileSheet() }, onLong = { editProfile(me) }
        )
        rows += Row.Header("Affichage")
        val blockKeys = listOf("cards", "gradient", "lines", "none")
        rows += Row.Choice(
            "Séparation des sections",
            "Teinté : chaque section sur un fond aux nuances de la couleur de l'appli · Dégradé : la teinte s'efface vers la droite · " +
                "Filets : un trait fin entre elles · Aucune : tout uni",
            listOf("Teinté", "Dégradé", "Filets", "Aucune"), blockKeys.indexOf(Settings.blocks).coerceAtLeast(0)
        ) { i ->
            Settings.blocks = blockKeys[i]
            renderAll()
            lists.forEach { it?.invalidateItemDecorations() }
        }

        val navKeys = listOf("bubbles", "tabs", "single")
        rows += Row.Choice(
            "Navigation",
            "Bulles : un logo rond par onglet · Onglets : chaque onglet avec son nom, plus lisible · " +
                "Une page : tout sur un seul accueil (musique, vidéos, podcasts, accès rapide), la flèche retour ramène à l'accueil",
            listOf("Bulles", "Onglets", "Une page"), navKeys.indexOf(Settings.navMode).coerceAtLeast(0)
        ) { i ->
            Settings.navMode = navKeys[i]
            homeFilter = startTab()
            bubbleKey = ""
            selectFilter(homeFilter, 0)
            updateBubbles()
            settingsOpen = true
            render(SETTINGS)
        }
        rows += Row.Choice(
            "Disposition des pages",
            "Grille : chaque section en liste ou en tuiles · Rangées : une rangée de pochettes par section, qui défile de côté — tout tient sur un écran",
            listOf("Grille", "Rangées"), if (Settings.sectionLayout == "rows") 1 else 0
        ) { i ->
            Settings.sectionLayout = if (i == 1) "rows" else "grid"
            renderAll()
        }
        rows += Row.Toggle(
            "Accès rapide", "En haut de chaque page : les albums, artistes, playlists, podcasts et chaînes ouverts dernièrement (appui long pour en retirer un)",
            Settings.quickAccess
        ) { on -> Settings.quickAccess = on; renderAll() }

        rows += Row.Header("Apparence")
        val styleIdx = Settings.styles.indexOfFirst { it.first == Settings.style }.coerceAtLeast(0)
        rows += Row.Choice(
            "Style", "Moderne : équilibré · Doux : très arrondi, tendre · Net : angles droits, contours fins · Magazine : grandes images, titres à empattements",
            Settings.styles.map { it.second }, styleIdx
        ) { i ->
            Settings.style = Settings.styles[i].first
            Toast.makeText(this, "Style : ${Settings.styles[i].second}", Toast.LENGTH_SHORT).show()
            recreate()
        }
        val colorIdx = Settings.colors.indexOfFirst { it.key == Settings.color }.coerceAtLeast(0)
        rows += Row.Colors(
            "Couleur", Settings.colors.map { it.label to it.seed }, colorIdx
        ) { i ->
            Settings.color = Settings.colors[i].key
            Toast.makeText(this, "Couleur : ${Settings.colors[i].label}", Toast.LENGTH_SHORT).show()
            recreate()
        }
        val modes = listOf("system", "light", "dark")
        rows += Row.Choice(
            "Thème", null, listOf("Comme le téléphone", "Clair", "Sombre"),
            modes.indexOf(Settings.themeMode).coerceAtLeast(0)
        ) { i -> Settings.themeMode = modes[i]; Settings.applyNightMode() }
        rows += Row.Toggle(
            "Noir pur", "En thème sombre, fond entièrement noir (économise la batterie sur écran OLED)",
            Settings.black
        ) { on -> Settings.black = on; recreate() }
        rows += Row.Choice(
            "Police", null, Settings.fonts.map { it.second },
            Settings.fonts.indexOfFirst { it.first == Settings.font }.coerceAtLeast(0)
        ) { i -> Settings.font = Settings.fonts[i].first; recreate() }

        rows += Row.Header("Personnalisation")
        listOf("music" to "Onglet Musique", "videos" to "Onglet Vidéos", "podcasts" to "Onglet Podcasts").forEach { (k, label) ->
            rows += Row.Toggle(label, if (k == "music") "Masque les onglets dont tu ne te sers pas (il en reste toujours un)" else null, k in Settings.tabs) { on ->
                val next = listOf("music", "videos", "podcasts").filter { t -> if (t == k) on else t in Settings.tabs }
                if (next.isEmpty()) snack("Il faut garder au moins un onglet")
                else {
                    Settings.tabs = next
                    if (Settings.startTab !in filters) Settings.startTab = filters.first()
                    if (homeFilter !in filters && homeFilter != "all") homeFilter = filters.first()
                }
                bubbleKey = ""; updateBubbles(); render(SETTINGS)
            }
        }
        val starts = filters
        rows += Row.Choice(
            "Onglet au démarrage", null, starts.map { k -> allFilterIcons.first { it.first == k }.second },
            starts.indexOf(startTab()).coerceAtLeast(0)
        ) { i -> Settings.startTab = starts[i] }
        rows += Row.Toggle(
            "Nom de l'onglet choisi", "Affiche « Musique », « Vidéos »… à côté du logo sélectionné", Settings.bubbleLabels
        ) { on -> Settings.bubbleLabels = on; bubbleKey = ""; updateBubbles() }
        rows += Row.Choice(
            "Écran de lecture", "Pochette : carrée · Vinyle : disque qui tourne pendant la musique · Épuré : pochette plus petite, plus d'air",
            Settings.npStyles.map { it.second }, Settings.npStyles.indexOfFirst { it.first == Settings.npStyle }.coerceAtLeast(0)
        ) { i -> Settings.npStyle = Settings.npStyles[i].first }
        rows += Row.Toggle(
            "Fond flouté", "Écran de lecture : la pochette floutée en fond (sinon, un dégradé de sa couleur)", Settings.npBlur
        ) { on -> Settings.npBlur = on }
        rows += Row.Toggle(
            "Animations et effets",
            "Fond vivant et pochette qui respire pendant la lecture, barre ondulée, listes en cascade, paroles en relief",
            Settings.motion
        ) { on -> Settings.motion = on }
        rows += Row.Toggle(
            "Accueil aux couleurs de la musique", "Le halo en haut de l'écran prend la couleur de la pochette en cours", Settings.artTint
        ) { on -> Settings.artTint = on; ambientKey = "?"; updateAmbient() }
        rows += Row.Toggle(
            "Vibrations", "Petit retour au toucher : sélection, glisser, rangement", Settings.haptics
        ) { on -> Settings.haptics = on }

        rows += Row.Header("Musique écartée")
        val nd = Store.dislikedTracks().size + Store.dislikedArtists().size
        rows += Row.Entry(
            "Je n'aime pas" + if (nd > 0) " · $nd" else "",
            if (nd > 0) "Titres et artistes que Wire ne propose plus (radios, mix, suggestions). Toucher pour en remettre."
            else "Rien d'écarté. Sur un titre : 👎 dans l'écran de lecture, ou appui long → « Je n'aime pas… »",
            null, R.drawable.ic_thumb_down, onClick = { dislikesSheet() }
        )

        rows += Row.Header("Lecture")
        val qualities = heights
        rows += Row.Choice(
            "Qualité vidéo maximale", "Aussi pour les téléchargements. Plus bas = moins de données.",
            qualities.map { "${it}p" }, qualities.indexOf(Settings.maxHeight).let { if (it < 0) 4 else it }
        ) { i -> Settings.maxHeight = qualities[i]; render(SETTINGS) }
        val aq = Settings.audioQualities
        rows += Row.Choice(
            "Qualité du son", "Meilleure : le meilleur flux · Normale : environ 128 kb/s · Économie : le plus léger, pour les données mobiles",
            listOf("Meilleure", "Normale", "Économie"), aq.indexOfFirst { it.first == Settings.audioQuality }.coerceAtLeast(0)
        ) { i -> Settings.audioQuality = aq[i].first; render(SETTINGS) }
        rows += Row.Toggle(
            "HD sur la télé (Chromecast)",
            "Image jusqu'à 1080p. Si l'écran la refuse, retour automatique en 360p.",
            Settings.castHd
        ) { on -> Settings.castHd = on }

        rows += Row.Slider(
            "Volume de Wire (0 à 300 %)", "100 % = normal. En dessous, Wire baisse le son ; au-delà, il l'amplifie " +
                "(utile pour les vidéos ou podcasts trop faibles). Si ça sature ou grésille, redescends.",
            (Settings.boost.coerceIn(VolumeBoost.MIN, VolumeBoost.MAX) / 5 * 5).toFloat(), VolumeBoost.MIN.toFloat(), VolumeBoost.MAX.toFloat(), 5f, { "${it.toInt()} %" }
        ) { v -> Settings.boost = v.toInt(); PlayerHolder.applyBoost() }
        rows += Row.Toggle(
            "Volume régulier", "Rapproche le niveau des titres et des vidéos : plus besoin de toucher au volume d'un morceau à l'autre",
            Settings.level
        ) { on -> Settings.level = on; PlayerHolder.applyBoost() }
        rows += Row.Slider(
            "Fondu entre les titres", "Musique : le son baisse doucement en fin de titre et remonte au début du suivant",
            Settings.fadeSec.toFloat(), 0f, 8f, 1f, { if (it == 0f) "Aucun" else "${it.toInt()} s" }
        ) { v -> Settings.fadeSec = v.toInt() }
        rows += Row.Toggle(
            "Sauter les silences", "Raccourcit les blancs, surtout utile pour les podcasts", Settings.skipSilence
        ) { on -> Settings.skipSilence = on; PlayerHolder.applySkipSilence() }
        rows += Row.Toggle(
            "Serveurs relais en secours",
            "Si YouTube refuse une vidéo ou une recherche, passe par un serveur public (Piped)", Settings.fallback
        ) { on -> Settings.fallback = on }
        rows += Row.Toggle(
            "Vidéo suivante automatique",
            "À la fin d'une vidéo, enchaîne sur une suggestion si la file d'attente est vide", Settings.autoplay
        ) { on -> Settings.autoplay = on }
        val steps = listOf(5, 10, 15, 30)
        rows += Row.Choice(
            "Double appui sur la vidéo", "Saut en arrière (à gauche) ou en avant (à droite). Plusieurs appuis s'additionnent.",
            steps.map { "$it s" }, steps.indexOf(Settings.seekStep).coerceAtLeast(1)
        ) { i -> Settings.seekStep = steps[i] }
        rows += Row.Toggle(
            "Luminosité et volume en glissant",
            "Glisser verticalement à gauche (luminosité) ou à droite (volume), même hors plein écran. En plein écran : toujours actif, et pincer pour remplir l'écran.",
            Settings.gesturesAlways
        ) { on -> Settings.gesturesAlways = on }
        rows += Row.Toggle(
            "Image dans l'image",
            "En quittant l'appli pendant une vidéo, elle continue dans une petite fenêtre (sinon : audio seul)",
            Settings.pip
        ) { on -> Settings.pip = on }

        rows += Row.Header("SponsorBlock")
        rows += Row.Toggle(
            "Sauter les passages sponsorisés",
            "Base collaborative SponsorBlock, vidéos YouTube uniquement", Settings.sponsorBlock
        ) { on -> Settings.sponsorBlock = on; render(SETTINGS) }
        if (Settings.sponsorBlock) {
            Settings.sbCategories.forEach { (key, label) ->
                rows += Row.Toggle(label, null, Settings.sbEnabled(key)) { on -> Settings.setSb(key, on) }
            }
        }

        alarmRows(rows)

        rows += Row.Header("Nouveautés")
        rows += Row.Toggle(
            "Vérifier les nouveautés", "Toutes les 6 h : notification des nouveaux épisodes et vidéos", Settings.checkNew
        ) { on -> Settings.checkNew = on }
        rows += Row.Toggle(
            "Supprimer les épisodes écoutés", "Efface du téléphone les épisodes téléchargés une fois finis (libère de la place)",
            Settings.autoClean
        ) { on -> Settings.autoClean = on; if (on) cleanListened() }
        rows += Row.Toggle(
            "Télécharger les nouveaux épisodes", "Automatiquement, en Wi-Fi seulement (5 au plus à chaque fois)",
            Settings.autoDownload
        ) { on -> Settings.autoDownload = on }

        rows += Row.Header("Données")
        rows += Row.Entry(
            "Synchroniser avec l'ordinateur", Sync.subtitle(this), null, R.drawable.ic_retry,
            onClick = { Sync.start(this, root, { play(it) }, { playEpisodes(listOf(it), 0) }) { renderAll() } }
        )
        rows += Row.Entry(
            "Importer des abonnements…", "Podcast Addict et autres (OPML), NewPipe (JSON), Google Takeout (CSV)",
            null, R.drawable.ic_download, onClick = { importLauncher.launch(arrayOf("*/*")) }
        )
        rows += Row.Entry(
            "Exporter mes podcasts (OPML)", "Pour les retrouver dans une autre appli", null, R.drawable.ic_upload,
            onClick = { opmlLauncher.launch("lecteur-podcasts.opml") }
        )
        rows += Row.Entry(
            "Sauvegarder tout…", "Abonnements, historique, positions de lecture, réglages", null, R.drawable.ic_upload,
            onClick = {
                val day = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.FRANCE).format(java.util.Date())
                backupLauncher.launch("lecteur-sauvegarde-$day.json")
            }
        )
        rows += Row.Entry(
            "Restaurer une sauvegarde…", null, null, R.drawable.ic_download,
            onClick = { restoreLauncher.launch(arrayOf("application/json", "*/*")) }
        )
        rows += Row.Entry(
            "Effacer l'historique", "Recherches récentes et vidéos lues", null, R.drawable.ic_delete,
            onClick = {
                MaterialAlertDialogBuilder(this)
                    .setMessage("Effacer les recherches récentes et les vidéos lues ?")
                    .setPositiveButton("Effacer") { _, _ ->
                        Store.clearSearches()
                        Store.clearWatched()
                        feed = emptyList()
                        renderAll()
                        snack("Historique effacé")
                    }
                    .setNegativeButton("Annuler", null)
                    .show()
            }
        )
        val version = try {
            packageManager.getPackageInfo(packageName, 0).let {
                "${it.versionName} (${androidx.core.content.pm.PackageInfoCompat.getLongVersionCode(it)})"
            }
        } catch (_: Exception) {
            "?"
        }
        rows += Row.Header("Application")
        rows += Row.Entry(
            "Diagnostic YouTube", "Teste la lecture directe, le jeton et chaque serveur relais", null, R.drawable.ic_info,
            onClick = { runDiagnostic() }
        )
        rows += Row.Entry(
            "Rechercher une mise à jour", "Vérifie aussi automatiquement à chaque ouverture", null, R.drawable.ic_update,
            onClick = { checkUpdate(manual = true) }
        )
        rows += Row.Toggle(
            "Mettre à jour automatiquement",
            "Au démarrage, la nouvelle version se télécharge puis s'installe quand rien ne joue. " +
                "La première fois, Android demande une confirmation ; ensuite c'est tout seul.",
            Settings.autoUpdate
        ) { on -> Settings.autoUpdate = on }
        rows += Row.Note("Wire · version $version")
    }

    /**
     * Personnaliser « Tout » : cocher les sections voulues et les ranger en les faisant glisser.
     */
    private fun customizeHome() {
        orderDialog(
            "Personnaliser « Tout »", "Coche les sections à afficher. Fais glisser ≡ pour les ranger.",
            Settings.homeOrder, Settings.homeHidden, Settings.homeSections.toMap(),
            onSave = { order, hidden ->
                Settings.homeOrder = order
                Settings.homeHidden = hidden
                Settings.clearBlockOrder("home_all")
                renderAll()
            },
            onDefault = {
                Settings.clearBlockOrder("home_all")
                Settings.homeOrder = Settings.homeSections.map { it.first }
                Settings.homeHidden = emptySet()
                renderAll()
            }
        )
    }

    /** Liste à cocher et à ranger en glissant (sections d'une page). */
    private fun orderDialog(
        title: String, message: String, initial: List<String>, initialHidden: Set<String>, label: Map<String, String>,
        onSave: (List<String>, Set<String>) -> Unit, onDefault: () -> Unit
    ) {
        val d = resources.displayMetrics.density
        val order = initial.toMutableList()
        val hidden = initialHidden.toMutableSet()
        val list = RecyclerView(this).apply {
            layoutManager = androidx.recyclerview.widget.LinearLayoutManager(context)
            setPadding(0, (8 * d).toInt(), 0, 0)
        }
        lateinit var touch: androidx.recyclerview.widget.ItemTouchHelper
        val adapter = object : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
            override fun getItemCount() = order.size
            override fun onCreateViewHolder(parent: ViewGroup, type: Int): RecyclerView.ViewHolder {
                val row = LinearLayout(parent.context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = android.view.Gravity.CENTER_VERTICAL
                    setPadding((20 * d).toInt(), (2 * d).toInt(), (12 * d).toInt(), (2 * d).toInt())
                    layoutParams = RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, (56 * d).toInt())
                    addView(com.google.android.material.checkbox.MaterialCheckBox(parent.context).apply { id = R.id.title })
                    addView(TextView(parent.context).apply {
                        id = R.id.sub
                        textSize = 16f
                        setPadding((8 * d).toInt(), 0, 0, 0)
                        Ui.applyFont(this)
                    }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                    addView(TextView(parent.context).apply {
                        id = R.id.more
                        text = "≡"
                        textSize = 24f
                        gravity = android.view.Gravity.CENTER
                        contentDescription = "Déplacer"
                    }, LinearLayout.LayoutParams((48 * d).toInt(), (48 * d).toInt()))
                }
                return object : RecyclerView.ViewHolder(row) {}
            }
            @android.annotation.SuppressLint("ClickableViewAccessibility")
            override fun onBindViewHolder(h: RecyclerView.ViewHolder, pos: Int) {
                val key = order[pos]
                val cb = h.itemView.findViewById<com.google.android.material.checkbox.MaterialCheckBox>(R.id.title)
                cb.setOnCheckedChangeListener(null)
                cb.isChecked = key !in hidden
                cb.setOnCheckedChangeListener { _, on -> if (on) hidden -= key else hidden += key; tick(); onSave(order, hidden) }
                h.itemView.findViewById<TextView>(R.id.sub).text = label[key]
                h.itemView.setOnClickListener { cb.toggle() }
                h.itemView.findViewById<View>(R.id.more).setOnTouchListener { _, e ->
                    if (e.actionMasked == MotionEvent.ACTION_DOWN) touch.startDrag(h)
                    false
                }
            }
        }
        touch = androidx.recyclerview.widget.ItemTouchHelper(object : androidx.recyclerview.widget.ItemTouchHelper.SimpleCallback(
            androidx.recyclerview.widget.ItemTouchHelper.UP or androidx.recyclerview.widget.ItemTouchHelper.DOWN, 0
        ) {
            override fun onMove(rv: RecyclerView, a: RecyclerView.ViewHolder, b: RecyclerView.ViewHolder): Boolean {
                val from = a.bindingAdapterPosition; val to = b.bindingAdapterPosition
                if (from < 0 || to < 0) return false
                order.add(to, order.removeAt(from))
                adapter.notifyItemMoved(from, to)
                tick()
                return true
            }
            override fun onSwiped(vh: RecyclerView.ViewHolder, dir: Int) {}
            override fun onSelectedChanged(vh: RecyclerView.ViewHolder?, state: Int) {
                super.onSelectedChanged(vh, state)
                vh?.itemView?.animate()?.scaleX(1.03f)?.scaleY(1.03f)?.translationZ(8 * d)?.setDuration(120)?.start()
            }
            override fun clearView(rv: RecyclerView, vh: RecyclerView.ViewHolder) {
                super.clearView(rv, vh)
                vh.itemView.animate().scaleX(1f).scaleY(1f).translationZ(0f).setDuration(120).start()
                // Lâché : la page derrière se range aussitôt
                onSave(order, hidden)
            }
        })
        list.adapter = adapter
        touch.attachToRecyclerView(list)
        // Feuille du bas : chaque case et chaque déplacement s'appliquent tout de suite (plus de bouton caché sous la liste)
        val dlg = BottomSheetDialog(this)
        fun dp(x: Float) = (x * d).toInt()
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(0, dp(4f), 0, dp(12f)) }
        box.addView(TextView(this).apply {
            text = title
            TextViewCompat.setTextAppearance(this, attrRes(com.google.android.material.R.attr.textAppearanceTitleLarge))
            Ui.title(this, 700)
            setPadding(dp(24f), dp(8f), dp(24f), dp(2f))
        })
        box.addView(TextView(this).apply {
            text = "$message Les changements s'appliquent tout de suite."
            TextViewCompat.setTextAppearance(this, attrRes(com.google.android.material.R.attr.textAppearanceBodySmall))
            setPadding(dp(24f), 0, dp(24f), dp(4f))
        })
        val maxH = (resources.displayMetrics.heightPixels * 0.6f).toInt()
        box.addView(list, LinearLayout.LayoutParams(-1, minOf(maxH, order.size * dp(56f) + dp(8f))))
        val btns = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = android.view.Gravity.END
            setPadding(dp(16f), dp(8f), dp(16f), 0)
        }
        btns.addView(com.google.android.material.button.MaterialButton(this, null, com.google.android.material.R.attr.borderlessButtonStyle).apply {
            text = "Par défaut"
            setOnClickListener { dlg.dismiss(); onDefault() }
        })
        btns.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f))
        btns.addView(com.google.android.material.button.MaterialButton(this).apply {
            text = "OK"
            setOnClickListener { dlg.dismiss() }
        })
        box.addView(btns)
        Ui.applyFont(box); Ui.squareButtons(box)
        dlg.setContentView(box)
        dlg.behavior.skipCollapsed = true
        dlg.behavior.state = com.google.android.material.bottomsheet.BottomSheetBehavior.STATE_EXPANDED
        // Le glisser des sections ne doit pas fermer la feuille
        dlg.behavior.isDraggable = false
        dlg.show()
    }

    /** Petit retour tactile (désactivable dans les réglages). */
    private fun tick() {
        if (!Settings.haptics) return
        try { root.performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK) } catch (_: Exception) {}
    }

    /** Applique disposition, colonnes et taille sans redémarrer l'écran. */
    private fun relayout() {
        lists.forEach { it?.let(::applyGrid) }
        renderAll()
    }

    // ——— Bascule vidéo ⇄ audio ———

    private fun setVideoMode(on: Boolean) {
        PlayerHolder.videoMode = on
        PlayerHolder.setVideoEnabled(player, on)
        if (!on && fullscreen) requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
        refreshUi()
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun setupSwipeDown() {
        val density = resources.displayMetrics.density
        fun vertical(e1: MotionEvent?, e2: MotionEvent, vy: Float): Int {
            if (e1 == null) return 0
            val dy = e2.y - e1.y
            val dx = e2.x - e1.x
            if (abs(dy) < 60 * density || abs(dy) < abs(dx) * 1.5f || abs(vy) < 400) return 0
            return if (dy > 0) 1 else -1
        }
        /** Glissé horizontal franc : 1 = vers la gauche (suivant), -1 = vers la droite (précédent), 0 = non. */
        fun horizontal(e1: MotionEvent?, e2: MotionEvent, vx: Float): Int {
            if (e1 == null) return 0
            val dy = e2.y - e1.y
            val dx = e2.x - e1.x
            if (abs(dx) < 70 * density || abs(dx) < abs(dy) * 1.5f || abs(vx) < 400) return 0
            return if (dx < 0) 1 else -1
        }
        // Vidéo : vers le haut → plein écran ; vers le bas → sort du plein écran, sinon passe en audio
        // Double appui à gauche / à droite : −10 s / +10 s (sans faire clignoter les commandes)
        // Plein écran : glisser verticalement à gauche → luminosité, à droite → volume
        val audio = getSystemService(AUDIO_SERVICE) as android.media.AudioManager
        var zone = 0 // 0 : rien encore, 1 : luminosité, 2 : volume, -1 : autre
        var volAcc = 0f
        val detector = GestureDetector(this, object : GestureDetector.SimpleOnGestureListener() {
            override fun onDown(e: MotionEvent): Boolean {
                zone = 0
                volAcc = 0f
                return true
            }

            // Un seul appui (confirmé, donc pas le début d'un double) : commandes affichées / masquées
            override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
                if (playerView.isControllerFullyVisible) playerView.hideController() else playerView.showController()
                return true
            }

            override fun onDoubleTap(e: MotionEvent): Boolean {
                val left = e.x < playerView.width / 2f
                val step = Settings.seekStep
                // Appuis rapprochés du même côté : les sauts s'additionnent (« 30 s »)
                val now = System.currentTimeMillis()
                seekCombo = if (now - seekComboAt < 1200 && seekComboDir == (if (left) -1 else 1)) seekCombo + step else step
                seekComboAt = now; seekComboDir = if (left) -1 else 1
                val delta = (if (left) -step else step) * 1000L
                val d = player.duration
                var to = (player.currentPosition + delta).coerceAtLeast(0)
                if (d > 0) to = to.coerceAtMost(d - 500)
                player.seekTo(to)
                flash(if (left) "« $seekCombo s" else "$seekCombo s »", if (left) -1 else 1)
                return true
            }

            override fun onScroll(e1: MotionEvent?, e2: MotionEvent, distanceX: Float, distanceY: Float): Boolean {
                if (!(fullscreen || Settings.gesturesAlways) || e1 == null) return false
                if (zone == 0) {
                    val dy = abs(e2.y - e1.y)
                    if (dy < 20 * density || dy < abs(e2.x - e1.x)) return false
                    val w = playerView.width
                    zone = when {
                        e1.x < w / 3f -> 1
                        e1.x > w * 2 / 3f -> 2
                        else -> -1
                    }
                }
                val h = playerView.height.coerceAtLeast(1)
                when (zone) {
                    1 -> {
                        val lp = window.attributes
                        var cur = if (dimLevel > 0f) MIN_BRIGHT - dimLevel else lp.screenBrightness
                        if (cur < 0 && dimLevel == 0f) cur = try {
                            android.provider.Settings.System.getInt(contentResolver, android.provider.Settings.System.SCREEN_BRIGHTNESS) / 255f
                        } catch (_: Exception) { 0.5f }
                        // Sous le minimum du téléphone, on continue « en négatif » : un voile noir assombrit encore la vidéo
                        val b = (cur + distanceY / h * 1.2f).coerceIn(MIN_BRIGHT - MAX_DIM, 1f)
                        lp.screenBrightness = b.coerceAtLeast(MIN_BRIGHT)
                        window.attributes = lp
                        setDim(if (b < MIN_BRIGHT) MIN_BRIGHT - b else 0f)
                        val pct = Math.round(b * 100)
                        flash(if (pct < 0) "🌙 $pct %" else "☀ $pct %", -1)
                    }
                    2 -> {
                        val max = audio.getStreamMaxVolume(android.media.AudioManager.STREAM_MUSIC)
                        volAcc += distanceY / h * max * 1.2f
                        while (volAcc >= 1f) {
                            audio.adjustStreamVolume(android.media.AudioManager.STREAM_MUSIC, android.media.AudioManager.ADJUST_RAISE, 0)
                            volAcc -= 1f
                        }
                        while (volAcc <= -1f) {
                            audio.adjustStreamVolume(android.media.AudioManager.STREAM_MUSIC, android.media.AudioManager.ADJUST_LOWER, 0)
                            volAcc += 1f
                        }
                        val cur = audio.getStreamVolume(android.media.AudioManager.STREAM_MUSIC)
                        flash("🔊 ${Math.round(cur * 100f / max.coerceAtLeast(1))} %", 1)
                    }
                }
                return zone > 0
            }

            override fun onFling(e1: MotionEvent?, e2: MotionEvent, vx: Float, vy: Float): Boolean {
                if (zone > 0) return true // c'était un réglage de luminosité / volume
                if (horizontal(e1, e2, vx) != 0) {
                    val dir = horizontal(e1, e2, vx)
                    if (if (dir > 0) Playback.skipNext() else Playback.skipPrevious())
                        flash(if (dir > 0) "Suivant ⏭" else "⏮ Précédent", dir)
                    return true
                }
                when (vertical(e1, e2, vy)) {
                    -1 -> if (!fullscreen) {
                        requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
                        return true
                    }
                    1 -> {
                        if (fullscreen) requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
                        else setVideoMode(false)
                        return true
                    }
                }
                return false
            }
        })
        // Pincer en plein écran : l'image remplit l'écran (rogne les bords) ou revient entière
        val pinch = android.view.ScaleGestureDetector(this, object : android.view.ScaleGestureDetector.SimpleOnScaleGestureListener() {
            var total = 1f
            override fun onScaleBegin(d: android.view.ScaleGestureDetector): Boolean { total = 1f; return fullscreen }
            override fun onScale(d: android.view.ScaleGestureDetector): Boolean { total *= d.scaleFactor; return true }
            override fun onScaleEnd(d: android.view.ScaleGestureDetector) {
                val zoom = total > 1.08f
                if (total in 0.93f..1.08f) return
                playerView.resizeMode = if (zoom) androidx.media3.ui.AspectRatioFrameLayout.RESIZE_MODE_ZOOM
                else androidx.media3.ui.AspectRatioFrameLayout.RESIZE_MODE_FIT
                flash(if (zoom) "Plein écran rogné" else "Image entière", 0)
            }
        })
        // On garde tous les touchers : c'est nous qui affichons / masquons les commandes
        playerView.setOnTouchListener { _, e ->
            pinch.onTouchEvent(e)
            if (!pinch.isInProgress && e.pointerCount == 1) detector.onTouchEvent(e)
            true
        }

        // Mini-lecteur : le bandeau suit le doigt.
        // Gauche / droite : lâché assez loin (ou d'un geste vif) → titre suivant / précédent.
        // Vers le haut : il monte et grandit ; lâché assez haut → écran « en cours » (ou la vidéo).
        val slop = ViewConfiguration.get(this).scaledTouchSlop * 1.4f
        var downX = 0f
        var downY = 0f
        var swiping = 0 // 0 : rien, 1 : horizontal, 2 : vers le haut
        var vt: android.view.VelocityTracker? = null
        miniPlayer.setOnTouchListener { v, e ->
            if (e.actionMasked == MotionEvent.ACTION_DOWN) {
                downX = e.rawX; downY = e.rawY; swiping = 0
                v.animate().cancel()
                vt?.recycle(); vt = android.view.VelocityTracker.obtain()
            }
            MotionEvent.obtain(e).let { m -> m.setLocation(e.rawX, e.rawY); vt?.addMovement(m); m.recycle() }
            val dx = e.rawX - downX
            val dy = e.rawY - downY
            if (swiping == 0 && e.actionMasked == MotionEvent.ACTION_MOVE) {
                swiping = when {
                    abs(dx) > slop && abs(dx) > abs(dy) * 1.3f -> 1
                    -dy > slop && -dy > abs(dx) * 1.3f -> 2
                    else -> 0
                }
                if (swiping != 0) {
                    v.parent?.requestDisallowInterceptTouchEvent(true)
                    val c = MotionEvent.obtain(e).apply { action = MotionEvent.ACTION_CANCEL }
                    v.onTouchEvent(c); c.recycle()
                    downX = e.rawX - if (swiping == 1) dx else 0f
                }
            }
            if (swiping == 0) {
                if (e.actionMasked == MotionEvent.ACTION_UP || e.actionMasked == MotionEvent.ACTION_CANCEL) { vt?.recycle(); vt = null }
                return@setOnTouchListener false
            }
            val w = v.width.coerceAtLeast(1).toFloat()
            val d = resources.displayMetrics.density
            when (e.actionMasked) {
                MotionEvent.ACTION_MOVE -> if (swiping == 1) {
                    // Résistance douce : le bandeau suit, de moins en moins vite
                    val tx = dx * (1f - 0.25f * (abs(dx) / w).coerceAtMost(1f))
                    v.translationX = tx
                    v.rotation = tx / w * 3f
                    v.alpha = 1f - 0.55f * (abs(tx) / w).coerceAtMost(1f)
                } else {
                    val up = (-dy).coerceAtLeast(0f)
                    val ty = -up * 0.55f
                    val p = (up / (140 * d)).coerceAtMost(1f)
                    v.pivotY = v.height.toFloat()
                    v.translationY = ty
                    v.scaleX = 1f + 0.05f * p; v.scaleY = 1f + 0.05f * p
                    if (android.os.Build.VERSION.SDK_INT >= 28) v.translationZ = 12 * d * p
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    vt?.computeCurrentVelocity(1000)
                    val velX = vt?.xVelocity ?: 0f
                    val velY = vt?.yVelocity ?: 0f
                    vt?.recycle(); vt = null
                    val kind = swiping
                    swiping = 0
                    val upEvent = e.actionMasked == MotionEvent.ACTION_UP
                    if (kind == 1) {
                        val go = upEvent && (abs(dx) > w * 0.3f || (abs(velX) > 900 * d && velX * dx > 0 && abs(dx) > 24 * d))
                        if (go) {
                            val dir = if (dx < 0) -1f else 1f
                            v.performHapticFeedback(android.view.HapticFeedbackConstants.CONTEXT_CLICK)
                            v.animate().translationX(dir * w).rotation(dir * 4f).alpha(0f).setDuration(150)
                                .setInterpolator(android.view.animation.AccelerateInterpolator()).withEndAction {
                                    if (dir < 0) Playback.skipNext() else Playback.skipPrevious()
                                    v.translationX = -dir * w * 0.45f
                                    v.rotation = -dir * 2f
                                    v.animate().translationX(0f).rotation(0f).alpha(1f).setDuration(320)
                                        .setInterpolator(android.view.animation.OvershootInterpolator(1.4f)).start()
                                }.start()
                        } else {
                            v.animate().translationX(0f).rotation(0f).alpha(1f).setDuration(380)
                                .setInterpolator(android.view.animation.OvershootInterpolator(2.2f)).start()
                        }
                    } else {
                        val go = upEvent && (-dy > 70 * d || (velY < -800 * d && -dy > 20 * d))
                        if (go) {
                            v.performHapticFeedback(android.view.HapticFeedbackConstants.CONTEXT_CLICK)
                            v.animate().translationY(-60 * d).alpha(0.6f).setDuration(110).withEndAction {
                                openFromMini()
                                v.postDelayed({
                                    v.translationY = 0f; v.scaleX = 1f; v.scaleY = 1f; v.alpha = 1f; v.translationZ = 0f
                                }, 350)
                            }.start()
                        } else {
                            v.animate().translationY(0f).scaleX(1f).scaleY(1f).translationZ(0f).setDuration(380)
                                .setInterpolator(android.view.animation.OvershootInterpolator(2.2f)).start()
                        }
                    }
                }
            }
            true
        }
    }

    private var seekLabel: TextView? = null

    /** Petite étiquette (−10 s, luminosité, volume) du côté touché, qui s'efface. side : -1 gauche, 1 droite. */
    private var seekCombo = 0
    private var seekComboAt = 0L
    private var seekComboDir = 0

    private fun flash(text: String, side: Int) {
        val left = side < 0
        val frame = playerView.overlayFrameLayout ?: return
        val d = resources.displayMetrics.density
        val tv = seekLabel ?: TextView(this).apply {
            setTextColor(android.graphics.Color.WHITE)
            textSize = 18f
            setPadding((16 * d).toInt(), (8 * d).toInt(), (16 * d).toInt(), (8 * d).toInt())
            background = android.graphics.drawable.GradientDrawable().apply {
                cornerRadius = 24 * d
                setColor(0x99000000.toInt())
            }
            frame.addView(this, android.widget.FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ))
            seekLabel = this
        }
        tv.text = text
        (tv.layoutParams as android.widget.FrameLayout.LayoutParams).apply {
            gravity = android.view.Gravity.CENTER_VERTICAL or if (left) android.view.Gravity.START else android.view.Gravity.END
            marginStart = (32 * d).toInt()
            marginEnd = (32 * d).toInt()
        }
        tv.requestLayout()
        tv.animate().cancel()
        tv.alpha = 1f
        tv.visibility = View.VISIBLE
        tv.animate().alpha(0f).setStartDelay(500).setDuration(300).start()
    }

    // ——— Bandeau « Reprendre » (quand rien ne joue) ———
    private class ResumeItem(
        val key: String, val kind: String, val title: String, val sub: String?, val thumb: String?,
        val pos: Long, val durMs: Long, val at: Long, val go: () -> Unit
    ) { val hideKey get() = "$key|$at" }

    private var resumeKey = ""

    private fun hiddenResume(): Set<String> = Settings.resumeHidden.split("\n").filter { it.isNotEmpty() }.toSet()

    /**
     * Les 10 dernières écoutes, tous types mélangés (vidéos, épisodes, musique), de la plus récente à la plus ancienne.
     * La musique en cours de liste reprend à l'endroit exact ; les autres titres relancent les titres récents.
     */
    private fun resumeCandidates(
        limit: Int = 10,
        kind: String? = when (homeFilter) { "music" -> "music"; "videos" -> "video"; "podcasts" -> "episode"; else -> null },
        days: Int = 30
    ): List<ResumeItem> {
        val list = mutableListOf<ResumeItem>()
        Store.watched().take(limit).forEach { v ->
            list += ResumeItem(v.url, "video", v.title, v.uploader, v.thumb, Store.position(v.url).coerceAtLeast(0),
                v.duration * 1000, Store.positionAt(v.url)) { play(v.url) }
        }
        Store.recentEpisodes().take(limit).forEach { e ->
            val id = Pod.mediaId(e)
            list += ResumeItem(id, "episode", e.title, e.podcastTitle, e.image ?: e.podcastArt,
                Store.position(id).coerceAtLeast(0), e.duration * 1000, Store.positionAt(id)) { playEpisodes(listOf(e), 0) }
        }
        val m = Store.musicSession()
        val session = m?.tracks?.getOrNull(m.index)
        if (m != null && session != null) {
            list += ResumeItem("music:" + session.url, "music", session.title, session.artist, session.thumb, m.pos,
                session.duration * 1000, m.at) { Music.play(m.tracks, m.index, startAt = m.pos) }
        }
        val recent = Store.recentTracks()
        recent.take(limit).forEachIndexed { i, t ->
            if (t.url == session?.url) return@forEachIndexed
            list += ResumeItem("music:" + t.url, "music", t.title, t.artist, t.thumb, 0, t.duration * 1000, Store.trackAt(t.url)) {
                Music.play(recent, i)
            }
        }
        val hidden = hiddenResume()
        val old = System.currentTimeMillis() - days * 86_400_000L
        // Sur Musique, Vidéos ou Podcasts : seulement ce type ; date inconnue : gardé, mais rangé après les autres
        return list.filter { it.hideKey !in hidden && (it.at == 0L || it.at > old) && (kind == null || it.kind == kind) }
            .distinctBy { it.key }.sortedByDescending { it.at }.take(limit)
    }

    private fun updateResumeBar(allowed: Boolean) {
        val bar = findViewById<View>(R.id.resumeBar)
        val row = findViewById<LinearLayout>(R.id.resumeRow)
        val items = if (allowed && !settingsOpen) resumeCandidates() else emptyList()
        if (items.isEmpty()) {
            bar.isVisible = false
            resumeKey = ""
            return
        }
        val key = items.joinToString { it.hideKey } + Settings.style + homeFilter
        if (key == resumeKey && bar.isVisible) return
        resumeKey = key
        row.removeAllViews()
        // Largeur : une ou deux tuiles remplissent la barre ; au-delà, un peu plus de deux tuiles visibles
        // (la suivante dépasse pour inviter à faire défiler) pour que les titres restent lisibles
        val w = ((resources.displayMetrics.widthPixels - 12 * resources.displayMetrics.density) / (if (items.size <= 2) items.size.coerceAtLeast(1).toFloat() else 2.15f)).toInt()
        items.forEach { row.addView(resumeTile(it, w)) }
        (bar as? android.widget.HorizontalScrollView)?.scrollTo(0, 0)
        if (!bar.isVisible) {
            bar.isVisible = true
            bar.alpha = 0f
            bar.translationY = 24 * resources.displayMetrics.density
            bar.animate().alpha(1f).translationY(0f).setDuration(260).start()
        }
    }

    /** Une tuile : la pochette en fond, voile sombre aux couleurs de l'image, type, titre et avancement. */
    private fun resumeTile(item: ResumeItem, width: Int, onGo: (() -> Unit)? = null, onHidden: (() -> Unit)? = null): View {
        val d = resources.displayMetrics.density
        fun dp(x: Float) = (x * d).toInt()
        val net = Settings.style == "sharp"
        val card = com.google.android.material.card.MaterialCardView(this).apply {
            layoutParams = LinearLayout.LayoutParams(width - dp(6f), LinearLayout.LayoutParams.MATCH_PARENT).apply { marginStart = dp(3f); marginEnd = dp(3f) }
            radius = when (Settings.style) { "sharp", "magazine" -> 0f; "soft" -> 22 * d; else -> 16 * d }
            cardElevation = 0f
            strokeWidth = if (net) maxOf(1, d.toInt()) else 0
            strokeColor = 0x55FFFFFF
            setCardBackgroundColor(MaterialColors.getColor(this, com.google.android.material.R.attr.colorSurfaceContainerHigh))
        }
        val frame = android.widget.FrameLayout(this)
        val img = ImageView(this).apply { scaleType = ImageView.ScaleType.CENTER_CROP }
        Thumbs.load(img, item.thumb, 0)
        val veil = View(this)
        fun tint(c: Int) {
            val deep = Ui.blend(c, android.graphics.Color.BLACK, 0.55f)
            veil.background = android.graphics.drawable.GradientDrawable(
                android.graphics.drawable.GradientDrawable.Orientation.LEFT_RIGHT,
                intArrayOf((deep and 0x00FFFFFF) or (0xF2 shl 24), (deep and 0x00FFFFFF) or (0xCC shl 24), (deep and 0x00FFFFFF) or (0x8C shl 24))
            )
        }
        tint(if (net) android.graphics.Color.BLACK else MaterialColors.getColor(card, com.google.android.material.R.attr.colorPrimary))
        if (!net) Thumbs.get(this, item.thumb) { bmp -> if (bmp != null) tint(Ui.ambientOf(bmp)) }
        // Même hauteur que le mini-lecteur : une ligne « type · reste », puis le titre sur deux lignes
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = android.view.Gravity.CENTER_VERTICAL
            setPadding(dp(10f), dp(5f), dp(30f), dp(6f))
        }
        val remain = if (item.durMs > 0 && item.pos > 0) ((item.durMs - item.pos) / 60_000).coerceAtLeast(1) else 0
        val kind = when (item.kind) { "video" -> "▶ VIDÉO"; "episode" -> "◉ PODCAST"; else -> "♪ MUSIQUE" }
        val more = (if (remain > 0 && item.kind != "music") "reste $remain min" else item.sub).orEmpty()
        val label = TextView(this).apply {
            text = if (more.isEmpty()) kind else "$kind · $more"
            textSize = 9.5f
            letterSpacing = 0.06f
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
            setShadowLayer(4f, 0f, 1f, 0x99000000.toInt())
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            setTextColor(0xDDFFFFFF.toInt())
        }
        val title = TextView(this).apply {
            text = item.title
            textSize = 13f
            setShadowLayer(8f, 0f, 1f, 0xAA000000.toInt())
            maxLines = 2
            ellipsize = android.text.TextUtils.TruncateAt.END
            setLineSpacing(0f, 0.95f)
            setTextColor(android.graphics.Color.WHITE)
            Ui.title(this, 700)
        }
        box.addView(label)
        box.addView(title)
        val bar = View(this).apply {
            setBackgroundColor(android.graphics.Color.WHITE)
            pivotX = 0f
            scaleX = if (item.durMs > 0) (item.pos.toFloat() / item.durMs).coerceIn(0f, 1f) else 0f
        }
        val track = View(this).apply { setBackgroundColor(0x33FFFFFF) }
        val playIcon = ImageView(this).apply {
            setImageResource(R.drawable.ic_play)
            imageTintList = android.content.res.ColorStateList.valueOf(android.graphics.Color.WHITE)
            setPadding(dp(5f), dp(5f), dp(5f), dp(5f))
            background = android.graphics.drawable.GradientDrawable().apply { shape = android.graphics.drawable.GradientDrawable.OVAL; setColor(0x40FFFFFF) }
        }
        val mp = android.widget.FrameLayout.LayoutParams.MATCH_PARENT
        frame.addView(img, android.widget.FrameLayout.LayoutParams(mp, mp))
        frame.addView(veil, android.widget.FrameLayout.LayoutParams(mp, mp))
        frame.addView(box, android.widget.FrameLayout.LayoutParams(mp, mp))
        frame.addView(playIcon, android.widget.FrameLayout.LayoutParams(dp(24f), dp(24f), android.view.Gravity.CENTER_VERTICAL or android.view.Gravity.END).apply { marginEnd = dp(5f) })
        if (item.pos > 0 && item.durMs > 0) {
            frame.addView(track, android.widget.FrameLayout.LayoutParams(mp, dp(2.5f), android.view.Gravity.BOTTOM))
            frame.addView(bar, android.widget.FrameLayout.LayoutParams(mp, dp(2.5f), android.view.Gravity.BOTTOM))
        }
        card.addView(frame)
        card.setOnClickListener { onGo?.invoke(); item.go() }
        // Appui long : masquer cette tuile (elle revient à la prochaine écoute)
        card.setOnLongClickListener {
            Settings.resumeHidden = (hiddenResume().toList().takeLast(19) + item.hideKey).joinToString("\n")
            card.animate().alpha(0f).scaleX(0.9f).scaleY(0.9f).setDuration(160).withEndAction {
                resumeKey = ""
                updateResumeBar(true)
                onHidden?.invoke()
            }.start()
            snack("« ${item.title} » masqué")
            true
        }
        return card
    }

    /**
     * Glisser le bandeau « Reprendre » vers le haut : toutes les écoutes récentes (jusqu'à 60, sur 3 mois),
     * en grille de deux, avec un tri par type (bulles, ou glisser à gauche / à droite).
     */
    private fun resumeSheet() {
        val dlg = BottomSheetDialog(this)
        val d = resources.displayMetrics.density
        fun dp(x: Float) = (x * d).toInt()
        var kind: String? = when (homeFilter) { "music" -> "music"; "videos" -> "video"; "podcasts" -> "episode"; else -> null }
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(10f), dp(4f), dp(10f), dp(24f))
        }
        val title = TextView(this).apply {
            text = "Récemment"
            TextViewCompat.setTextAppearance(this, attrRes(com.google.android.material.R.attr.textAppearanceTitleLarge))
            Ui.title(this, 700)
            setPadding(dp(8f), dp(6f), dp(8f), dp(6f))
        }
        val chipRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(dp(4f), 0, 0, dp(8f)) }
        val grid = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        box.addView(title); box.addView(android.widget.HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false; addView(chipRow)
        }); box.addView(grid)
        val kinds = listOf(null to "Tout", "music" to "Musique", "video" to "Vidéos", "episode" to "Podcasts")
        val chips = ArrayList<com.google.android.material.chip.Chip>()
        lateinit var fill: () -> Unit
        var slide = 0
        fill = {
            chips.forEachIndexed { i, c -> Ui.styleChip(c, kinds[i].first == kind) }
            grid.removeAllViews()
            val items = resumeCandidates(limit = 60, kind = kind, days = 92)
            if (items.isEmpty()) grid.addView(TextView(this).apply {
                text = "Rien d'écouté récemment ici."
                setPadding(dp(8f), dp(16f), dp(8f), dp(16f))
                alpha = 0.7f
            })
            items.chunked(2).forEachIndexed { r, pair ->
                val line = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
                // Deux tuiles de même largeur, quelle que soit la largeur de la feuille
                pair.forEach {
                    line.addView(resumeTile(it, 0, onGo = { dlg.dismiss() }, onHidden = { fill() }),
                        LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f).apply { marginStart = dp(3f); marginEnd = dp(3f) })
                }
                if (pair.size == 1) line.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f).apply { marginStart = dp(3f); marginEnd = dp(3f) })
                grid.addView(line, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(76f)).apply { bottomMargin = dp(6f) })
                if (Settings.moving) {
                    line.alpha = 0f
                    if (slide != 0) line.translationX = slide * dp(40f).toFloat() else line.translationY = dp(14f).toFloat()
                    line.animate().alpha(1f).translationX(0f).translationY(0f).setStartDelay((r * 30L).coerceAtMost(240)).setDuration(220).start()
                }
            }
        }
        kinds.forEach { (k, label) ->
            chips += com.google.android.material.chip.Chip(this).apply {
                text = label
                setEnsureMinTouchTargetSize(false)
                setOnClickListener {
                    if (kind != k) {
                        val dir = kinds.indexOfFirst { it.first == k } - kinds.indexOfFirst { it.first == kind }
                        kind = k; slide = if (dir > 0) 1 else -1; tick(); fill(); slide = 0
                    }
                }
            }.also { chipRow.addView(it, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(6f) }) }
        }
        fill()
        Ui.applyFont(box)
        // Glisser à gauche / à droite dans la feuille : type suivant / précédent
        val swipe = GestureDetector(this, object : GestureDetector.SimpleOnGestureListener() {
            override fun onFling(e1: MotionEvent?, e2: MotionEvent, vx: Float, vy: Float): Boolean {
                if (e1 == null) return false
                val dx = e2.x - e1.x; val dy = e2.y - e1.y
                if (abs(dx) < 70 * d || abs(dx) < abs(dy) * 1.8f || abs(vx) < 500) return false
                val i = kinds.indexOfFirst { it.first == kind }
                val j = if (dx < 0) i + 1 else i - 1
                if (j !in kinds.indices) return false
                kind = kinds[j].first; slide = if (dx < 0) 1 else -1; tick(); fill(); slide = 0
                chips.getOrNull(j)?.let { c -> chipRow.post { c.parent?.let { (it.parent as? android.widget.HorizontalScrollView)?.smoothScrollTo(c.left - dp(24f), 0) } } }
                return true
            }
        })
        dlg.setContentView(object : androidx.core.widget.NestedScrollView(this) {
            override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
                if (swipe.onTouchEvent(ev) && ev.actionMasked == MotionEvent.ACTION_UP) {
                    ev.action = MotionEvent.ACTION_CANCEL
                    super.dispatchTouchEvent(ev)
                    return true
                }
                return super.dispatchTouchEvent(ev)
            }
        }.apply { addView(box) })
        dlg.behavior.skipCollapsed = true
        dlg.behavior.state = com.google.android.material.bottomsheet.BottomSheetBehavior.STATE_EXPANDED
        dlg.show()
    }

    private fun openFromMini() {
        val hasVideo = player.currentTracks.containsType(androidx.media3.common.C.TRACK_TYPE_VIDEO) ||
            PlayerHolder.current != null
        if (Music.active || !hasVideo) startActivity(Intent(this, NowPlayingActivity::class.java))
        else setVideoMode(true)
    }

    // ——— Affichage ———

    private fun refreshUi() {
        val has = player.mediaItemCount > 0
        val video = PlayerHolder.videoMode
        val land = resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        fullscreen = has && video && (land || inPip)
        if (!fullscreen && playerView.resizeMode != androidx.media3.ui.AspectRatioFrameLayout.RESIZE_MODE_FIT)
            playerView.resizeMode = androidx.media3.ui.AspectRatioFrameLayout.RESIZE_MODE_FIT
        val yt = PlayerHolder.current != null

        playerView.isVisible = has && video
        updateKeepScreenOn()
        nowPanel.isVisible = has && video && !fullscreen
        updateChips()
        miniPlayer.isVisible = has && !video && !fullscreen
        updateResumeBar(!has && !fullscreen && !Caster.isCasting)
        chipDownload.isVisible = yt
        chipChannel.isVisible = yt && PlayerHolder.current?.uploaderUrl != null
        updateSearchBar()
        findViewById<View>(R.id.topBar).isVisible = !fullscreen && sel == null
        findViewById<View>(R.id.selBar).isVisible = !fullscreen && sel != null
        findViewById<View>(R.id.bubbleBar).isVisible = !fullscreen
        fsButtons.forEach { it.isVisible = fullscreen }
        updateBlockBar()
        pager.isVisible = !fullscreen
        bottomNav.isVisible = false
        if (fullscreen) loading.visibility = View.INVISIBLE
        else if (window.attributes.screenBrightness >= 0) {
            // Hors plein écran : luminosité normale du téléphone, sans voile
            window.attributes = window.attributes.also { it.screenBrightness = -1f }
            setDim(0f)
        }

        val lp = playerView.layoutParams as LinearLayout.LayoutParams
        if (fullscreen) {
            lp.height = LinearLayout.LayoutParams.MATCH_PARENT
            lp.weight = 1f
        } else {
            lp.height = resources.displayMetrics.widthPixels * 9 / 16
            lp.weight = 0f
        }
        playerView.layoutParams = lp

        val insets = WindowCompat.getInsetsController(window, window.decorView)
        if (fullscreen) {
            insets.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            insets.hide(WindowInsetsCompat.Type.systemBars())
        } else {
            insets.show(WindowInsetsCompat.Type.systemBars())
        }
        // Paysage plein écran : la vidéo va jusqu'aux bords, encoche (caméra) et place de la barre de
        // navigation comprises — sinon une bande vide restait sur le côté
        if (android.os.Build.VERSION.SDK_INT >= 28) {
            val mode = if (fullscreen) android.view.WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
                else android.view.WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_DEFAULT
            if (window.attributes.layoutInDisplayCutoutMode != mode) {
                window.attributes = window.attributes.apply { layoutInDisplayCutoutMode = mode }
            }
        }
        if (root.fitsSystemWindows == fullscreen) {
            root.fitsSystemWindows = !fullscreen
            if (fullscreen) root.setPadding(0, 0, 0, 0)
            androidx.core.view.ViewCompat.requestApplyInsets(root)
        }
        updateNowPlaying()
        updateMiniPlay()
        updateCastBar()
        updateSpeedUi()
        ui.removeCallbacks(miniTick)
        ui.post(miniTick)
    }

    private val screenOffLater = Runnable { playerView.keepScreenOn = false }

    /**
     * Écran allumé tant que la vidéo est affichée (en haut ou en plein écran) et qu'elle joue ;
     * en pause, il reste allumé encore 10 minutes.
     */
    // ——— Luminosité « négative » : voile noir sur la vidéo, sous le minimum du téléphone ———

    private var dimLevel = 0f
    private var dimView: View? = null

    private fun setDim(level: Float) {
        dimLevel = level.coerceIn(0f, MAX_DIM)
        if (dimLevel == 0f && dimView == null) return
        val v = dimView ?: View(this).apply { setBackgroundColor(android.graphics.Color.BLACK) }.also { v ->
            dimView = v
            // Au-dessus de l'image, sous les commandes (elles restent lisibles)
            (playerView.overlayFrameLayout ?: playerView).addView(
                v, android.widget.FrameLayout.LayoutParams(android.widget.FrameLayout.LayoutParams.MATCH_PARENT, android.widget.FrameLayout.LayoutParams.MATCH_PARENT)
            )
        }
        v.alpha = dimLevel
        v.isVisible = dimLevel > 0f
    }

    private fun updateKeepScreenOn() {
        val shown = player.mediaItemCount > 0 && PlayerHolder.videoMode && playerView.isVisible
        ui.removeCallbacks(screenOffLater)
        when {
            shown && player.isPlaying -> playerView.keepScreenOn = true
            shown -> { playerView.keepScreenOn = true; ui.postDelayed(screenOffLater, 10 * 60_000L) }
            else -> playerView.keepScreenOn = false
        }
    }

    private fun updateNowPlaying() {
        val m = player.mediaMetadata
        nowTitle.text = m.title
        nowSub.text = m.artist
        nowSub.isVisible = !m.artist.isNullOrEmpty()
        miniTitle.text = m.title
        Ui.title(miniTitle, 600)
        miniSub.text = m.artist
        miniSub.isVisible = !m.artist.isNullOrEmpty()
        val art = m.artworkUri?.toString()
        if (miniThumb.tag != art || art == null) {
            val changed = miniThumb.tag != null && miniThumb.tag != art
            Thumbs.load(miniThumb, art, R.drawable.ic_audio)
            if (changed && Settings.moving && miniPlayer.isShown) {
                // Nouveau titre : la vignette et le texte arrivent en douceur
                miniThumb.alpha = 0f; miniThumb.scaleX = 0.7f; miniThumb.scaleY = 0.7f
                miniThumb.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(320)
                    .setInterpolator(android.view.animation.OvershootInterpolator(1.4f)).start()
                miniTitle.translationX = 24 * resources.displayMetrics.density; miniTitle.alpha = 0f
                miniTitle.animate().translationX(0f).alpha(1f).setDuration(300).start()
                // Et un reflet traverse le mini-lecteur
                miniPlayer.postDelayed({ Motion.shine(miniPlayer) }, 180)
            }
        }
        tintMini(art)
        updateMiniProgress()
        if (Settings.artTint) updateAmbient()
    }

    private var miniFg = 0

    /** Vitesse affichée partout (bandeau, sous la vidéo) ; en couleur quand elle n'est pas à 1×. */
    private fun updateSpeedUi() {
        val sp = player.playbackParameters.speed
        val mini = findViewById<TextView>(R.id.miniSpeed)
        SpeedUi.style(mini, sp, if (miniFg != 0) miniFg else MaterialColors.getColor(mini, com.google.android.material.R.attr.colorOnSecondaryContainer))
        val chip = findViewById<Chip>(R.id.chipSpeed)
        chip.text = "Vitesse · " + SpeedUi.label(sp)
        Ui.styleChip(chip, sp != 1f)
        chip.isCheckable = false
    }

    private var miniTintKey: String? = "?"

    /** Bandeau de lecture à la couleur de la pochette (comme l'écran « Lecture en cours »). */
    private fun tintMini(art: String?) {
        if (art == miniTintKey) return
        miniTintKey = art
        val card = miniPlayer as com.google.android.material.card.MaterialCardView
        fun apply(bg: Int, fg: Int) {
            miniFg = fg
            updateSpeedUi()
            card.setCardBackgroundColor(bg)
            miniTitle.setTextColor(fg)
            miniSub.setTextColor((fg and 0x00FFFFFF) or (0xB8 shl 24))
            val tint = android.content.res.ColorStateList.valueOf(fg)
            listOf(R.id.miniBoost, R.id.miniClose).forEach { findViewById<ImageButton>(it).imageTintList = tint }
            miniPlay.imageTintList = tint
            findViewById<LinearProgressIndicator>(R.id.miniProgress).apply {
                setIndicatorColor(fg)
                trackColor = (fg and 0x00FFFFFF) or (0x33 shl 24)
            }
        }
        val d = resources.displayMetrics.density
        card.radius = when (Settings.style) { "soft" -> 32f * d; "sharp", "magazine" -> 0f; else -> 16f * d }
        val defBg = MaterialColors.getColor(root, com.google.android.material.R.attr.colorSecondaryContainer)
        val defFg = MaterialColors.getColor(root, com.google.android.material.R.attr.colorOnSecondaryContainer)
        if (Settings.style == "sharp") {
            // Net : bandeau noir et blanc avec un contour fin, sans couleur de pochette
            card.strokeWidth = d.toInt().coerceAtLeast(1)
            card.strokeColor = (MaterialColors.getColor(root, com.google.android.material.R.attr.colorOnSurface) and 0x00FFFFFF) or (0x55 shl 24)
            apply(MaterialColors.getColor(root, com.google.android.material.R.attr.colorSurface),
                MaterialColors.getColor(root, com.google.android.material.R.attr.colorOnSurface))
            return
        }
        card.strokeWidth = 0
        if (art == null) { apply(defBg, defFg); return }
        Thumbs.get(this, art) { bmp ->
            if (miniTintKey != art) return@get
            if (bmp == null) { apply(defBg, defFg); return@get }
            // Couleur de la pochette, assombrie pour que le texte blanc reste lisible
            val c = Ui.blend(Ui.ambientOf(bmp), android.graphics.Color.BLACK, 0.45f)
            apply(c, android.graphics.Color.WHITE)
        }
    }

    private val miniTick = object : Runnable {
        override fun run() {
            updateMiniProgress()
            if (miniPlayer.isVisible && player.isPlaying) ui.postDelayed(this, 1000)
        }
    }

    private fun updateMiniProgress() {
        val bar = findViewById<LinearProgressIndicator>(R.id.miniProgress)
        val d = player.duration
        val known = d > 0 && !player.isCurrentMediaItemLive
        bar.visibility = if (known) View.VISIBLE else View.INVISIBLE
        if (known) bar.setProgressCompat((player.currentPosition * 1000 / d).toInt().coerceIn(0, 1000), false)
    }

    private fun updateCastBar() {
        val bar = findViewById<View>(R.id.castBar)
        bar.isVisible = Caster.isCasting && !fullscreen
        if (!Caster.isCasting) return
        findViewById<TextView>(R.id.castDevice).text = "Diffusion sur ${Caster.deviceName ?: "l'enceinte"}"
        findViewById<TextView>(R.id.castTitle).text = Caster.title ?: "Choisis un titre à diffuser"
        findViewById<ImageButton>(R.id.castPlay).setImageResource(if (Caster.isPlaying) R.drawable.ic_pause else R.drawable.ic_play)
        // Pendant la diffusion, la vidéo du téléphone est inutile
        if (playerView.isVisible) setVideoMode(false)
        miniPlayer.isVisible = false
    }

    private fun updateMiniPlay() {
        Fx.swapIcon(miniPlay,
            if (player.isPlaying || (player.playWhenReady && player.playbackState == Player.STATE_BUFFERING))
                R.drawable.ic_pause
            else R.drawable.ic_play
        )
    }

    private fun busy(on: Boolean) {
        loadingCount = (loadingCount + if (on) 1 else -1).coerceAtLeast(0)
        loading.visibility = if (loadingCount > 0 && !fullscreen) View.VISIBLE else View.INVISIBLE
    }

    /** Bandeau en bas ; avec undo, un bouton « Annuler » pendant quelques secondes. */
    private fun snack(text: String, undo: (() -> Unit)? = null) {
        Snackbar.make(root, text, if (undo != null) 5000 else Snackbar.LENGTH_LONG)
            .apply { if (undo != null) setAction("Annuler") { undo() } }
            .setAnchorView(
                when {
                    miniPlayer.isVisible -> miniPlayer
                    findViewById<View>(R.id.resumeBar).isVisible -> findViewById<View>(R.id.resumeBar)
                    bottomNav.isVisible -> bottomNav
                    else -> null
                }
            )
            .show()
    }

    companion object {
        /** Utilisateur qui vient de changer : son icône dit bonjour à la réouverture. */
        private var greetProfile = false
        /** Écrans réels (onglets) : Accueil et Bibliothèque. */
        private const val PAGES = 2
        /** Luminosité la plus basse demandée au téléphone, puis voile noir jusqu'à -80 %. */
        private const val MIN_BRIGHT = 0.01f
        private const val MAX_DIM = 0.81f
        /** Vues : vidéos, musique, abonnements/podcasts, bibliothèque, réglages, « tout ». */
        private const val HOME = 0
        private const val MUSIC = 1
        private const val SUBS = 2
        private const val OFFLINE = 3
        private const val SETTINGS = 4
        private const val ALL = 5
        private val AUDIO_EXT = setOf("mp3", "m4a", "aac", "ogg", "oga", "opus", "flac", "wav", "wma", "amr")
        private val VIDEO_EXT = setOf("mp4", "mkv", "webm", "mov", "3gp", "avi", "m4v", "ts")
    }
}

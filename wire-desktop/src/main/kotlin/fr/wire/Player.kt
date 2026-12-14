package fr.wire

import uk.co.caprica.vlcj.player.base.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.extractor.stream.StreamInfoItem
import uk.co.caprica.vlcj.factory.discovery.NativeDiscovery
import uk.co.caprica.vlcj.player.base.MediaPlayer
import uk.co.caprica.vlcj.player.base.MediaPlayerEventAdapter
import uk.co.caprica.vlcj.player.component.CallbackMediaPlayerComponent

/** Lecteur unique (VLC) : file d'attente, aléatoire / répétition, minuterie, sous-titres, chapitres, reprise. */
object Player {
    enum class Repeat { OFF, ALL, ONE }
    class Subtitle(val url: String, val label: String)

    var available by mutableStateOf(false)
        private set
    lateinit var component: CallbackMediaPlayerComponent
        private set
    private val mp: MediaPlayer get() = component.mediaPlayer()

    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var job: Job? = null

    var current by mutableStateOf<PlayItem?>(null); private set
    var queue by mutableStateOf<List<PlayItem>>(emptyList()); private set
    var index by mutableStateOf(0); private set
    var playing by mutableStateOf(false); private set
    var time by mutableStateOf(0L); private set
    var length by mutableStateOf(0L); private set
    var loading by mutableStateOf(false); private set
    var message by mutableStateOf<String?>(null)
    var viaRelay by mutableStateOf(false); private set

    var videoMode by mutableStateOf(true); private set
    var hasVideo by mutableStateOf(false); private set
    var heights by mutableStateOf<List<Int>>(emptyList()); private set
    var height by mutableStateOf(0); private set
    var related by mutableStateOf<List<Vid>>(emptyList()); private set
    var description by mutableStateOf<String?>(null); private set
    var uploaderUrl by mutableStateOf<String?>(null); private set
    var chapters by mutableStateOf<List<Pair<Long, String>>>(emptyList()); private set
    var subtitles by mutableStateOf<List<Subtitle>>(emptyList()); private set
    var subtitle by mutableStateOf(-1); private set

    var shuffle by mutableStateOf(false); private set
    var repeat by mutableStateOf(Repeat.OFF); private set
    /** Minuterie : heure d'arrêt (ms), ou -1 = à la fin de l'élément en cours. */
    var sleepAt by mutableStateOf(0L); private set

    var maxHeight by mutableStateOf(Store.setting("maxHeight", 1080)); private set
    var rate by mutableStateOf(Store.setting("rate", 1f)); private set
    var volume by mutableStateOf(Store.setting("volume", 80)); private set

    private var original: List<PlayItem> = emptyList()
    private var triedRelay = false

    fun init(): Boolean {
        available = try {
            if (!NativeDiscovery().discover()) false else {
                component = CallbackMediaPlayerComponent()
                mp.events().addMediaPlayerEventListener(object : MediaPlayerEventAdapter() {
                    override fun finished(mediaPlayer: MediaPlayer) { scope.launch { onFinished() } }
                    override fun error(mediaPlayer: MediaPlayer) { scope.launch { onError() } }
                    override fun playing(mediaPlayer: MediaPlayer) {
                        scope.launch {
                            loading = false
                            mediaPlayer.audio().setVolume(volume)
                            if (rate != 1f && current?.kind != Kind.RADIO) mediaPlayer.controls().setRate(rate)
                        }
                    }
                })
                true
            }
        } catch (_: Throwable) {
            false
        }
        if (available) scope.launch { tick() }
        return available
    }

    fun release() {
        savePosition()
        Store.flush()
        if (available) runCatching { component.release() }
    }

    // ——— File d'attente ———

    fun play(list: List<PlayItem>, i: Int) {
        if (list.isEmpty() || !available) return
        savePosition()
        original = list
        val start = list[i.coerceIn(list.indices)]
        queue = if (shuffle) listOf(start) + (list - start).shuffled() else list
        index = queue.indexOf(start).coerceAtLeast(0)
        start(queue[index])
    }

    fun playOne(item: PlayItem) = play(listOf(item), 0)

    fun playAt(i: Int) {
        if (i !in queue.indices) return
        savePosition(); index = i; start(queue[i])
    }

    fun insertNext(item: PlayItem) {
        if (current == null) { playOne(item); return }
        queue = queue.toMutableList().apply { add((index + 1).coerceAtMost(size), item) }
        message = "« ${item.title} » sera lu ensuite"
    }

    fun addLast(item: PlayItem) {
        if (current == null) { playOne(item); return }
        queue = queue + item
        message = "Ajouté à la file (${queue.size - index - 1} à suivre)"
    }

    fun removeAt(i: Int) {
        if (i == index || i !in queue.indices) return
        queue = queue.toMutableList().apply { removeAt(i) }
        if (i < index) index -= 1
    }

    fun toggleShuffle() {
        shuffle = !shuffle
        val c = current ?: return
        queue = if (shuffle) listOf(c) + (queue - c).shuffled() else original.ifEmpty { queue }
        index = queue.indexOf(c).coerceAtLeast(0)
    }

    fun cycleRepeat() { repeat = Repeat.values()[(repeat.ordinal + 1) % 3] }

    fun setSleep(minutes: Int) {
        sleepAt = when {
            minutes == 0 -> 0
            minutes < 0 -> -1
            else -> System.currentTimeMillis() + minutes * 60_000L
        }
        message = when {
            minutes == 0 -> "Minuterie arrêtée"
            minutes < 0 -> "Arrêt à la fin de « ${current?.title ?: ""} »"
            else -> "Arrêt dans $minutes min"
        }
    }

    // ——— Commandes ———

    fun togglePause() {
        val c = current
        if (!available || c == null || loading) return
        if (mp.status().isPlaying) { mp.controls().setPause(true); savePosition(); pausedAt = System.currentTimeMillis(); return }
        // Reprise fiable : après une erreur, une longue pause (les liens YouTube expirent) ou une radio
        // restée en pause, on relance proprement au même endroit au lieu de rester bloqué.
        val st = mp.status().state()
        val broken = st == State.ERROR || st == State.STOPPED || st == State.NOTHING_SPECIAL || message?.startsWith("Lecture impossible") == true
        val stale = isYoutube(c) && System.currentTimeMillis() - loadedAt > 3 * 3600_000L
        val liveLag = c.kind == Kind.RADIO && pausedAt > 0 && System.currentTimeMillis() - pausedAt > 60_000
        pausedAt = 0
        if ((broken && st != State.ENDED) || stale || liveLag) { restartHere(); return }
        mp.controls().play()
    }

    fun seek(ms: Long) { if (available && current?.kind != Kind.RADIO) mp.controls().setTime(ms.coerceAtLeast(0)) }

    fun skip(deltaMs: Long) {
        if (!available || current?.kind == Kind.RADIO) return
        val l = mp.status().length()
        var t = (mp.status().time() + deltaMs).coerceAtLeast(0)
        if (l > 0) t = t.coerceAtMost(l - 500)
        mp.controls().setTime(t)
    }

    fun next() {
        when {
            index + 1 < queue.size -> { savePosition(); index += 1; start(queue[index]) }
            repeat == Repeat.ALL && queue.isNotEmpty() -> { savePosition(); index = 0; start(queue[0]) }
        }
    }

    fun previous() {
        if (available && mp.status().time() > 5000) { mp.controls().setTime(0); return }
        if (index > 0) { savePosition(); index -= 1; start(queue[index]) }
    }

    fun stop() {
        savePosition()
        job?.cancel()
        if (available) mp.controls().stop()
        current = null; queue = emptyList(); playing = false; hasVideo = false; sleepAt = 0
    }

    fun changeRate(r: Float) { rate = r; Store.setSetting("rate", r); if (available) mp.controls().setRate(r) }

    fun changeVolume(v: Int) { volume = v.coerceIn(0, 200); Store.setSetting("volume", volume); if (available) mp.audio().setVolume(volume) }

    fun changeVideoMode(on: Boolean) {
        videoMode = on
        if (current?.kind == Kind.VIDEO) restartHere()
    }

    fun changeQuality(h: Int) {
        maxHeight = h
        Store.setSetting("maxHeight", h)
        if (current?.kind == Kind.VIDEO && hasVideo) restartHere()
    }

    fun selectSubtitle(i: Int) {
        if (!available) return
        subtitle = i
        val s = subtitles.getOrNull(i)
        if (s == null) mp.subpictures().setTrack(-1) else mp.subpictures().setSubTitleUri(s.url)
    }

    private fun restartHere() {
        val c = current ?: return
        val t = maxOf(mp.status().time(), time)
        if (t > 0 && c.kind != Kind.RADIO) { Store.setPosition(c.id, t); resumeAt = t }
        start(c)
    }

    /** Moment où le flux a été préparé (les adresses YouTube expirent au bout de quelques heures). */
    private var loadedAt = 0L
    private var pausedAt = 0L
    /** Position où reprendre au prochain démarrage (utile pour la musique, qui ne garde pas de position). */
    private var resumeAt = -1L

    // ——— Lecture ———

    private class Resolved(val mrl: String, val options: List<String>, val video: Boolean)

    /** Épisodes mis en lecture : celui qui démarre devient le dernier écouté (pour « Reprendre »). */
    val episodes = HashMap<String, Episode>()

    private fun start(item: PlayItem, relay: Boolean = false) {
        job?.cancel()
        if (!relay && item.kind == Kind.EPISODE) episodes[item.id]?.let { Store.addRecentEpisode(it) }
        current = item
        loading = true
        message = null
        triedRelay = relay
        viaRelay = relay
        related = emptyList(); description = null; uploaderUrl = null; heights = emptyList(); height = 0
        chapters = emptyList(); subtitles = emptyList(); subtitle = -1
        time = 0; length = item.duration * 1000
        job = scope.launch {
            try {
                val r = withContext(Dispatchers.IO) { if (relay) resolveRelay(item) else resolve(item) }
                val forced = resumeAt.also { resumeAt = -1 }
                val startAt = forced.takeIf { it > 0 && item.kind != Kind.RADIO }
                    ?: Store.position(item.id).takeIf { it > 0 && item.kind != Kind.RADIO && item.kind != Kind.MUSIC }
                val opts = r.options.toMutableList()
                if (startAt != null) opts += ":start-time=${startAt / 1000.0}"
                hasVideo = r.video
                mp.media().play(r.mrl, *opts.toTypedArray())
                loadedAt = System.currentTimeMillis()
                if (item.kind == Kind.VIDEO) launch(Dispatchers.IO) { SponsorBlock.load(item.url) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (!relay && isYoutube(item) && Store.flag("relays", true)) {
                    message = "YouTube refuse, essai par un serveur relais…"
                    start(item, relay = true)
                } else {
                    loading = false
                    message = "Lecture impossible : ${e.message ?: e.javaClass.simpleName}"
                    if (item.kind == Kind.MUSIC && index + 1 < queue.size) { delay(1500); next() }
                }
            }
        }
    }

    private fun isYoutube(i: PlayItem) = i.kind == Kind.VIDEO || i.kind == Kind.MUSIC

    private fun resolve(item: PlayItem): Resolved {
        when (item.kind) {
            Kind.EPISODE -> return Resolved(item.url, listOf(":http-user-agent=${Net.USER_AGENT}"), false)
            Kind.RADIO -> return Resolved(item.url, listOf(":http-user-agent=${Net.USER_AGENT}", ":network-caching=3000"), false)
            Kind.FILE -> return Resolved(java.io.File(item.url).toURI().toString(), emptyList(),
                item.url.endsWith(".mp4", true) || item.url.endsWith(".webm", true) || item.url.endsWith(".mkv", true))
            else -> {}
        }
        val info = StreamInfo.getInfo(item.url)
        val audio = Yt.pickAudio(info.audioStreams)
        if (item.kind == Kind.VIDEO) {
            related = info.relatedItems.filterIsInstance<StreamInfoItem>().map(Yt::vid)
            description = info.description?.content
            uploaderUrl = info.uploaderUrl
            heights = Yt.heights(info)
            chapters = info.streamSegments.map { it.startTimeSeconds * 1000L to it.title }
            subtitles = info.subtitles.filter { it.isUrl }.map {
                Subtitle(it.content, (it.displayLanguageName ?: it.languageTag) + if (it.isAutoGenerated) " (auto)" else "")
            }.distinctBy { it.label }
            Store.addWatched(Vid(info.url, info.name, info.uploaderName, info.uploaderUrl, Yt.bestThumb(info.thumbnails, 300), info.duration))
        } else {
            Store.addRecentTrack(Track(item.url, item.title, item.subtitle, item.thumb, info.duration))
        }
        if (item.kind == Kind.VIDEO && videoMode) {
            val v = Yt.pickVideo(info.videoOnlyStreams, maxHeight)
            if (v != null && audio != null) {
                height = v.height
                val vUrl = Proxy.publish(Proxy.Entry(v.content, v.format?.mimeType ?: "video/mp4", Yt.length(v)))
                val aUrl = Proxy.publish(Proxy.Entry(audio.content, audio.format?.mimeType ?: "audio/mp4", Yt.length(audio)))
                return Resolved(vUrl, listOf(":input-slave=$aUrl"), true)
            }
            info.videoStreams.filter { it.isUrl }.maxByOrNull { it.height }?.let { m ->
                height = m.height
                return Resolved(Proxy.publish(Proxy.Entry(m.content, m.format?.mimeType ?: "video/mp4", Yt.length(m))), emptyList(), true)
            }
        }
        val a = audio ?: throw java.io.IOException("aucun flux audio")
        return Resolved(Proxy.publish(Proxy.Entry(a.content, a.format?.mimeType ?: "audio/mp4", Yt.length(a))), listOf(":no-video"), false)
    }

    /** Même chose via un serveur relais (les adresses se lisent directement). */
    private fun resolveRelay(item: PlayItem): Resolved {
        val id = Relay.videoId(item.url) ?: throw java.io.IOException("lien non reconnu")
        val wantVideo = item.kind == Kind.VIDEO && videoMode
        val s = Relay.streams(id, maxHeight, audioOnly = !wantVideo)
        if (item.kind == Kind.VIDEO) {
            related = s.related; description = s.description; uploaderUrl = s.uploaderUrl
        }
        val ua = ":http-user-agent=${Net.USER_AGENT}"
        if (wantVideo) {
            if (s.video != null && s.audio != null) return Resolved(s.video, listOf(ua, ":input-slave=${s.audio}"), true)
            if (s.muxed != null) return Resolved(s.muxed, listOf(ua), true)
        }
        return Resolved(s.audio ?: s.muxed ?: throw java.io.IOException("aucun flux"), listOf(ua, ":no-video"), false)
    }

    private fun onError() {
        val c = current ?: return
        if (isYoutube(c) && !triedRelay && Store.flag("relays", true)) {
            message = "YouTube a interrompu la lecture, essai par un serveur relais…"
            val t = mp.status().time()
            if (t > 5000) Store.setPosition(c.id, t)
            start(c, relay = true)
            return
        }
        loading = false
        message = "Lecture impossible de « ${c.title} »"
        if (c.kind == Kind.MUSIC) next()
    }

    private fun onFinished() {
        val c = current ?: return
        if (c.kind == Kind.VIDEO || c.kind == Kind.EPISODE || c.kind == Kind.FILE) Store.setPosition(c.id, -1)
        if (sleepAt == -1L) { sleepAt = 0; playing = false; message = "Minuterie : lecture arrêtée"; return }
        when {
            repeat == Repeat.ONE -> start(c)
            index + 1 < queue.size -> next()
            repeat == Repeat.ALL && queue.isNotEmpty() -> { index = 0; start(queue[0]) }
            else -> playing = false
        }
    }

    private var lastSave = 0L

    private fun savePosition() {
        if (!available) return
        val c = current ?: return
        if (c.kind != Kind.VIDEO && c.kind != Kind.EPISODE && c.kind != Kind.FILE) return
        val t = mp.status().time()
        val l = mp.status().length()
        if (t <= 0) return
        // Durée inconnue : on retient quand même où on en est
        if (l <= 0) { if (t > 5_000) Store.setPosition(c.id, t); return }
        val end = if (l > 120_000) l - 30_000 else l - 2_000
        when {
            t >= end -> Store.setPosition(c.id, -1)
            t > 5_000 -> Store.setPosition(c.id, t)
        }
    }

    private suspend fun tick() {
        while (true) {
            delay(400)
            if (current == null) continue
            val st = mp.status()
            playing = st.isPlaying
            time = st.time().coerceAtLeast(0)
            val l = st.length()
            if (l > 0) length = l
            val now = System.currentTimeMillis()
            if (playing && now - lastSave > 5000) { lastSave = now; savePosition() }
            // SponsorBlock
            val c = current
            if (playing && c?.kind == Kind.VIDEO) SponsorBlock.at(c.url, time)?.let { s ->
                mp.controls().setTime(s.end)
                message = "Passage sauté : " + (SponsorBlock.labels[s.category] ?: "sponsor")
            }
            // Minuterie
            if (sleepAt > 0 && now >= sleepAt) {
                sleepAt = 0
                if (st.isPlaying) mp.controls().setPause(true)
                savePosition()
                message = "Minuterie : lecture arrêtée"
            }
        }
    }
}

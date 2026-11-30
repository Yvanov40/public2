package fr.wire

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
import org.schabi.newpipe.extractor.stream.StreamInfoItem
import uk.co.caprica.vlcj.factory.discovery.NativeDiscovery
import uk.co.caprica.vlcj.player.base.MediaPlayer
import uk.co.caprica.vlcj.player.base.MediaPlayerEventAdapter
import uk.co.caprica.vlcj.player.component.CallbackMediaPlayerComponent

/** Lecteur unique (VLC), file d'attente, reprise de la lecture. */
object Player {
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

    /** Préférence : vidéos affichées (true) ou son seul (false). */
    var videoMode by mutableStateOf(true); private set
    /** L'élément en cours a une image. */
    var hasVideo by mutableStateOf(false); private set
    var heights by mutableStateOf<List<Int>>(emptyList()); private set
    var height by mutableStateOf(0); private set
    var related by mutableStateOf<List<Vid>>(emptyList()); private set
    var description by mutableStateOf<String?>(null); private set
    var uploaderUrl by mutableStateOf<String?>(null); private set

    var maxHeight by mutableStateOf(Store.setting("maxHeight", 1080)); private set
    var rate by mutableStateOf(Store.setting("rate", 1f)); private set
    var volume by mutableStateOf(Store.setting("volume", 80)); private set

    fun init(): Boolean {
        available = try {
            if (!NativeDiscovery().discover()) false else {
                component = CallbackMediaPlayerComponent()
                mp.events().addMediaPlayerEventListener(object : MediaPlayerEventAdapter() {
                    override fun finished(mediaPlayer: MediaPlayer) { scope.launch { onFinished() } }
                    override fun error(mediaPlayer: MediaPlayer) {
                        scope.launch { message = "Lecture impossible de « ${current?.title ?: ""} »"; loading = false }
                    }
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

    // ——— Commandes ———

    fun play(list: List<PlayItem>, i: Int) {
        if (list.isEmpty() || !available) return
        savePosition()
        queue = list
        index = i.coerceIn(list.indices)
        start(list[index])
    }

    fun playOne(item: PlayItem) = play(listOf(item), 0)

    fun togglePause() {
        if (!available || current == null) return
        if (mp.status().isPlaying) { mp.controls().setPause(true); savePosition() } else mp.controls().play()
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
        if (index + 1 < queue.size) { savePosition(); index += 1; start(queue[index]) }
    }

    fun previous() {
        if (available && mp.status().time() > 5000) { mp.controls().setTime(0); return }
        if (index > 0) { savePosition(); index -= 1; start(queue[index]) }
    }

    fun stop() {
        savePosition()
        job?.cancel()
        if (available) mp.controls().stop()
        current = null; queue = emptyList(); playing = false; hasVideo = false
    }

    fun changeRate(r: Float) {
        rate = r
        Store.setSetting("rate", r)
        if (available) mp.controls().setRate(r)
    }

    fun changeVolume(v: Int) {
        volume = v.coerceIn(0, 150)
        Store.setSetting("volume", volume)
        if (available) mp.audio().setVolume(volume)
    }

    /** Vidéo ⇄ son seul, au même endroit. */
    fun changeVideoMode(on: Boolean) {
        videoMode = on
        val c = current ?: return
        if (c.kind == Kind.VIDEO) restartHere()
    }

    fun changeQuality(h: Int) {
        maxHeight = h
        Store.setSetting("maxHeight", h)
        if (current?.kind == Kind.VIDEO && hasVideo) restartHere()
    }

    private fun restartHere() {
        val c = current ?: return
        val t = mp.status().time()
        if (t > 0) Store.setPosition(c.id, t)
        start(c)
    }

    // ——— Lecture ———

    private class Resolved(val mrl: String, val options: List<String>, val video: Boolean)

    private fun start(item: PlayItem) {
        job?.cancel()
        current = item
        loading = true
        message = null
        related = emptyList(); description = null; uploaderUrl = null; heights = emptyList(); height = 0
        time = 0; length = item.duration * 1000
        job = scope.launch {
            try {
                val r = withContext(Dispatchers.IO) { resolve(item) }
                val startAt = Store.position(item.id).takeIf { it > 0 && item.kind != Kind.RADIO && item.kind != Kind.MUSIC }
                val opts = r.options.toMutableList()
                if (startAt != null) opts += ":start-time=${startAt / 1000.0}"
                hasVideo = r.video
                mp.media().play(r.mrl, *opts.toTypedArray())
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                loading = false
                message = "Lecture impossible : ${e.message ?: e.javaClass.simpleName}"
            }
        }
    }

    private fun resolve(item: PlayItem): Resolved {
        when (item.kind) {
            Kind.EPISODE -> return Resolved(item.url, listOf(":http-user-agent=${Net.USER_AGENT}"), false)
            Kind.RADIO -> return Resolved(item.url, listOf(":http-user-agent=${Net.USER_AGENT}", ":network-caching=3000"), false)
            else -> {}
        }
        val info = org.schabi.newpipe.extractor.stream.StreamInfo.getInfo(item.url)
        val audio = Yt.pickAudio(info.audioStreams)
        if (item.kind == Kind.VIDEO) {
            related = info.relatedItems.filterIsInstance<StreamInfoItem>().map(Yt::vid)
            description = info.description?.content
            uploaderUrl = info.uploaderUrl
            heights = Yt.heights(info)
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
            // Repli : image et son dans un seul fichier (360p)
            info.videoStreams.filter { it.isUrl }.maxByOrNull { it.height }?.let { m ->
                height = m.height
                val u = Proxy.publish(Proxy.Entry(m.content, m.format?.mimeType ?: "video/mp4", Yt.length(m)))
                return Resolved(u, emptyList(), true)
            }
        }
        val a = audio ?: throw java.io.IOException("aucun flux audio")
        val u = Proxy.publish(Proxy.Entry(a.content, a.format?.mimeType ?: "audio/mp4", Yt.length(a)))
        return Resolved(u, listOf(":no-video"), false)
    }

    private fun onFinished() {
        val c = current ?: return
        if (c.kind == Kind.VIDEO || c.kind == Kind.EPISODE) Store.setPosition(c.id, -1)
        if (index + 1 < queue.size) next() else { playing = false }
    }

    private var lastSave = 0L

    private fun savePosition() {
        if (!available) return
        val c = current ?: return
        if (c.kind != Kind.VIDEO && c.kind != Kind.EPISODE) return
        val t = mp.status().time()
        val l = mp.status().length()
        if (l <= 0 || t <= 0) return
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
            if (playing && now - lastSave > 5000) {
                lastSave = now
                savePosition()
            }
        }
    }
}

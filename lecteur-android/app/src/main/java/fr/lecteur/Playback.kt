package fr.lecteur

import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.schabi.newpipe.extractor.stream.StreamInfoItem

/**
 * Lecture partagée entre l'écran et l'arrière-plan : vidéo YouTube, file d'attente,
 * vidéo suivante automatique, minuteur de sommeil, chapitres et description.
 */
object Playback {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val handler = Handler(Looper.getMainLooper())
    private lateinit var app: Context

    fun init(ctx: Context) {
        app = ctx.applicationContext
    }

    /** Prévenir l'écran qu'il faut se rafraîchir. */
    var listener: (() -> Unit)? = null
    private fun changed() = listener?.invoke()
    fun notifyChanged() = changed()

    // ——— Infos de l'élément en cours (par mediaId) ———
    class Info(val description: String?, val html: Boolean, val chapters: List<Pair<Long, String>>)

    /** Date de publication et vues de la vidéo en cours (pour la fiche d'infos). */
    fun currentVid(): Vid? = PlayerHolder.current

    private val infos = HashMap<String, Info>()
    private var related: List<Vid> = emptyList()

    fun setInfo(mediaId: String, info: Info) {
        infos[mediaId] = info
    }

    fun currentInfo(): Info? = PlayerHolder.peek()?.currentMediaItem?.mediaId?.let { infos[it] }

    // ——— YouTube ———
    private var autoJob: Job? = null

    /** Charge et lance une vidéo YouTube (reprise à la dernière position). */
    /** Vidéo avec limite d'âge : YouTube exige un compte connecté (les relais n'y peuvent rien). */
    fun isAgeRestricted(e: Throwable?): Boolean {
        var t = e
        while (t != null) {
            if (t is org.schabi.newpipe.extractor.exceptions.AgeRestrictedContentException) return true
            val m = t.message.orEmpty().lowercase()
            if (m.contains("confirm your age") || m.contains("age-restricted") || m.contains("age restricted") ||
                m.contains("inappropriate for some users")) return true
            t = t.cause
        }
        return false
    }

    const val AGE_MESSAGE = "Vidéo avec limite d'âge : YouTube exige un compte connecté"

    suspend fun playYoutube(url: String, audioOnly: Boolean): Vid {
        Music.stop()
        val (info, source) = try {
            withContext(Dispatchers.IO) {
                val i = Yt.info(url)
                i to Sources.build(i)
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            if (isAgeRestricted(e)) {
                throw java.io.IOException(AGE_MESSAGE)
            }
            // YouTube refuse : on passe par un serveur relais
            if (!Settings.fallback) throw e
            return playViaFallback(url, audioOnly, e)
        }
        val p = PlayerHolder.get(app)
        // En arrière-plan direct : la piste vidéo n'est jamais chargée
        PlayerHolder.videoMode = !audioOnly
        PlayerHolder.setVideoEnabled(p, !audioOnly)
        p.setMediaSource(source, Store.position(info.url).coerceAtLeast(0))
        resolvedAt = System.currentTimeMillis()
        p.prepare()
        p.play()
        val date = runCatching { info.uploadDate?.offsetDateTime()?.toInstant()?.toEpochMilli() }.getOrNull() ?: 0L
        val v = Vid(
            info.url, info.name, info.uploaderName, info.uploaderUrl,
            Sources.bestThumb(info.thumbnails, 300), info.duration,
            Yt.meta(info.uploaderName, info.viewCount, date), date, info.viewCount
        )
        PlayerHolder.current = v
        Store.addWatched(v)
        val desc = info.description
        infos[info.url] = Info(
            desc?.content?.ifBlank { null }, desc?.type?.toString()?.contains("HTML") == true,
            info.streamSegments.map { it.startTimeSeconds * 1000L to it.title }
        )
        related = info.relatedItems.filterIsInstance<StreamInfoItem>().map(Yt::vid)
        SponsorBlock.load(scope, info.url)
        changed()
        return v
    }

    /** Mêmes étapes que [playYoutube], mais via un serveur relais (Piped). */
    private suspend fun playViaFallback(url: String, audioOnly: Boolean, cause: Exception?): Vid {
        val id = Fallback.videoId(url) ?: throw (cause ?: java.io.IOException("lien non reconnu"))
        val mediaId = "https://www.youtube.com/watch?v=$id"
        val r = try {
            withContext(Dispatchers.IO) { Fallback.build(id, mediaId, audioOnly) }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            throw java.io.IOException((cause?.message?.let { "$it — " } ?: "") + "relais : ${e.message}")
        }
        val p = PlayerHolder.get(app)
        PlayerHolder.videoMode = !audioOnly
        PlayerHolder.setVideoEnabled(p, !audioOnly)
        p.setMediaSource(r.source, Store.position(mediaId).coerceAtLeast(0))
        p.prepare()
        resolvedAt = System.currentTimeMillis()
        p.play()
        PlayerHolder.current = r.vid
        Store.addWatched(r.vid)
        infos[mediaId] = r.info
        related = r.related
        SponsorBlock.load(scope, mediaId)
        Toast.makeText(app, "Lecture via un serveur relais", Toast.LENGTH_SHORT).show()
        changed()
        return r.vid
    }

    private val attempts = HashMap<String, Int>()

    /** Dernier titre ou vidéo refusé (adresse, titre), testé par le Diagnostic. */
    var lastFailed: Pair<String, String>?
        get() {
            val pr = app.getSharedPreferences("lecteur", Context.MODE_PRIVATE)
            val u = pr.getString("lastFailedUrl", null) ?: return null
            // Ancien échec sans date (versions d'avant) ou de plus d'une semaine : oublié
            val at = pr.getLong("lastFailedAt", 0)
            if (at == 0L || System.currentTimeMillis() - at > 7 * 86_400_000L) {
                pr.edit().remove("lastFailedUrl").remove("lastFailedTitle").remove("lastFailedAt").apply()
                return null
            }
            return u to (pr.getString("lastFailedTitle", null) ?: "Titre")
        }
        set(v) {
            app.getSharedPreferences("lecteur", Context.MODE_PRIVATE).edit()
                .putString("lastFailedUrl", v?.first).putString("lastFailedTitle", v?.second)
                .putLong("lastFailedAt", if (v == null) 0 else System.currentTimeMillis()).apply()
        }

    /** Ce que le lecteur a répondu lors du dernier échec (montré par le Diagnostic). */
    var lastFailedReason: String?
        get() = app.getSharedPreferences("lecteur", Context.MODE_PRIVATE).getString("lastFailedReason", null)
        set(v) { app.getSharedPreferences("lecteur", Context.MODE_PRIVATE).edit().putString("lastFailedReason", v).apply() }

    /** Quand le dernier échec a eu lieu (0 = inconnu). */
    val lastFailedAt: Long
        get() = app.getSharedPreferences("lecteur", Context.MODE_PRIVATE).getLong("lastFailedAt", 0)

    /** Vrai si la dernière erreur est en cours de récupération (l'écran n'affiche alors pas d'erreur). */
    @Volatile var recovering = false
        private set

    /**
     * Erreur pendant la lecture (souvent un refus de YouTube) :
     * 1er essai = lien tout neuf chez YouTube, 2e essai = serveur relais.
     */
    fun onPlayerError(error: androidx.media3.common.PlaybackException) {
        recovering = false
        val p = PlayerHolder.peek() ?: return
        val io = error.errorCode in 2000..2999
        // On garde la raison exacte, pour le Diagnostic
        val cause = generateSequence(error.cause) { it.cause }.lastOrNull()
        val reason = listOfNotNull(error.errorCodeName, (error.cause as? androidx.media3.datasource.HttpDataSource.InvalidResponseCodeException)?.let { "HTTP ${it.responseCode}" },
            cause?.let { "${it.javaClass.simpleName} : ${it.message?.take(120)}" }).joinToString(" · ")
        if (!io) return

        if (Music.active) {
            val key = Music.failingKey() ?: return
            Music.failingTrack()?.let { lastFailed = it.url to it.title }
            lastFailedReason = reason
            val n = attempts.getOrDefault(key, 0)
            if (n >= 2 || (n >= 1 && !Settings.fallback)) {
                // Titre vraiment illisible : on passe au suivant, comme Spotify
                recovering = true
                Toast.makeText(app, "Titre illisible, passage au suivant", Toast.LENGTH_SHORT).show()
                Music.skipFailing()
                return
            }
            attempts[key] = n + 1
            recovering = true
            Toast.makeText(app, "YouTube a refusé ce titre, nouvel essai…", Toast.LENGTH_SHORT).show()
            Music.recover(viaFallback = n >= 1)
            return
        }
        val id = p.currentMediaItem?.mediaId ?: return
        if (!(id.contains("youtube.com/watch") || id.contains("youtu.be"))) return
        lastFailed = id to (p.mediaMetadata.title?.toString() ?: "Vidéo")
        lastFailedReason = reason
        val n = attempts.getOrDefault(id, 0)
        // Deux essais directs (nouveau lien YouTube à chaque fois), puis un relais, puis abandon
        if (n >= 3 || (n >= 2 && !Settings.fallback)) {
            // Abandon : on le dit, et le prochain appui sur lecture réessaiera depuis le début
            attempts.remove(id)
            Toast.makeText(app, "Lecture interrompue par YouTube. Appuie sur lecture pour réessayer.", Toast.LENGTH_LONG).show()
            return
        }
        attempts[id] = n + 1
        recovering = true
        val pos = p.currentPosition
        val audioOnly = !PlayerHolder.videoMode
        Toast.makeText(app, "YouTube a refusé la vidéo, nouvel essai…", Toast.LENGTH_SHORT).show()
        scope.launch {
            try {
                if (n < 2) {
                    if (n == 1) kotlinx.coroutines.delay(1_500)
                    playYoutube(id, audioOnly)
                } else playViaFallback(id, audioOnly, null)
                if (pos > 0) PlayerHolder.peek()?.seekTo(pos)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                Toast.makeText(app, if (isAgeRestricted(e) || e.message == AGE_MESSAGE) AGE_MESSAGE
                    else "Lecture impossible : ${e.message}. Lance Réglages → Diagnostic YouTube.", Toast.LENGTH_LONG).show()
            } finally {
                recovering = false
            }
        }
    }

    /** Lecture réussie : on oublie les essais (un futur refus aura de nouveau droit à 2 essais). */
    /** Heure à laquelle le lien YouTube en cours a été obtenu (les liens expirent au bout de ~6 h). */
    @Volatile var resolvedAt = 0L

    /**
     * Juste avant de reprendre la lecture : si le lien YouTube a plus de 4 h (longue pause),
     * on en redemande un neuf à la même position, au lieu d'attendre le refus de YouTube.
     */
    fun beforeResume(p: androidx.media3.common.Player) {
        if (recovering) return
        if (Music.active) { Music.refreshIfStale(p); return }
        val id = p.currentMediaItem?.mediaId ?: return
        if (!(id.contains("youtube.com/watch") || id.contains("youtu.be"))) {
            // Épisode ou fichier arrêté sur une erreur (réseau coupé pendant la pause) : on le reprépare
            if (p.playerError != null || p.playbackState == androidx.media3.common.Player.STATE_IDLE) p.prepare()
            return
        }
        val broken = p.playerError != null || p.playbackState == androidx.media3.common.Player.STATE_IDLE
        if (!broken && (resolvedAt == 0L || System.currentTimeMillis() - resolvedAt < 4 * 3600_000L)) return
        val pos = p.currentPosition
        if (pos > 5_000) Store.setPosition(id, pos)
        val audioOnly = !PlayerHolder.videoMode
        recovering = true
        resolvedAt = System.currentTimeMillis()
        scope.launch {
            try {
                playYoutube(id, audioOnly)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (_: Exception) {
            } finally {
                recovering = false
            }
        }
    }

    fun onPlaying() {
        val id = PlayerHolder.peek()?.currentMediaItem?.mediaId ?: return
        // Le titre en échec joue de nouveau : on l'oublie (le diagnostic ne le montre plus)
        lastFailed?.let { (u, _) ->
            if (u == id || u == "music:$id" || "music:$u" == id || Music.current?.url == u) {
                handler.postDelayed({
                    if (PlayerHolder.peek()?.isPlaying == true) lastFailed = null
                }, 20_000)
            }
        }
        attempts.remove(id)
        Music.current?.let { attempts.remove(it.mediaId) }
        recovering = false
    }

    /** Lecture de fichiers ou d'épisodes (adresses directes). */
    fun startedLocal() {
        Music.stop()
        PlayerHolder.current = null
        related = emptyList()
        SponsorBlock.clear()
        changed()
    }

    // ——— File d'attente ———
    data class QItem(
        val title: String, val artist: String?, val thumb: String?,
        val ytUrl: String? = null, val uri: String? = null, val mediaId: String = ytUrl ?: uri.orEmpty()
    )

    val queue = mutableListOf<QItem>()

    /** Épisodes mis dans le lecteur : quand l'un d'eux démarre, il devient le dernier écouté (pour « Reprendre »). */
    val episodes = HashMap<String, Episode>()

    fun addNext(q: QItem) {
        queue.add(0, q)
        changed()
    }

    fun addLast(q: QItem) {
        queue.add(q)
        changed()
    }

    fun moveToTop(i: Int) {
        if (i in queue.indices && i > 0) queue.add(0, queue.removeAt(i))
        changed()
    }

    fun removeFromQueue(i: Int) {
        if (i in queue.indices) queue.removeAt(i)
        changed()
    }

    fun clearQueue() {
        queue.clear()
        changed()
    }

    /** Appelé quand la lecture arrive au bout. Renvoie true si quelque chose d'autre démarre. */
    fun onEnded(): Boolean {
        if (sleepEndOfItem) {
            cancelSleep()
            return false
        }
        if (Music.active) return Music.onEnded()
        val next = queue.removeFirstOrNull()
        if (next != null) {
            playQueued(next)
            return true
        }
        val cur = PlayerHolder.current ?: return false
        if (!Settings.autoplay) return false
        val watched = Store.watched().map { it.url }.toSet()
        val sug = related.firstOrNull { it.url !in watched && it.url != cur.url } ?: related.firstOrNull() ?: return false
        startYoutube(sug.url, !PlayerHolder.videoMode)
        return true
    }

    private fun playQueued(q: QItem) {
        if (q.ytUrl != null) {
            startYoutube(q.ytUrl, !PlayerHolder.videoMode)
        } else if (q.uri != null) {
            val p = PlayerHolder.get(app)
            val item = MediaItem.Builder()
                .setUri(q.uri)
                .setMediaId(q.mediaId)
                .setMediaMetadata(
                    MediaMetadata.Builder().setTitle(q.title).setArtist(q.artist)
                        .setArtworkUri(q.thumb?.takeIf { it.startsWith("http") }?.let(Uri::parse)).build()
                )
                .build()
            startedLocal()
            p.setMediaItem(item, Store.position(q.mediaId).coerceAtLeast(0))
            p.prepare()
            p.play()
        }
        changed()
    }

    /** Vidéos déjà vues dans cette session, pour revenir en arrière d'un geste. */
    private val history = ArrayDeque<String>()
    private var goingBack = false

    /** Titre suivant (geste ou bouton), pour la musique comme pour les vidéos. */
    fun skipNext(): Boolean {
        if (Caster.isCasting) { Caster.next(); return true }
        if (Music.active) { Music.next(); return true }
        val p = PlayerHolder.peek() ?: return false
        if (p.hasNextMediaItem()) { p.seekToNextMediaItem(); return true }
        queue.removeFirstOrNull()?.let { playQueued(it); return true }
        // Pas de file d'attente : on enchaîne sur une suggestion, même si l'enchaînement auto est coupé
        val cur = PlayerHolder.current ?: return false
        val watched = Store.watched().map { it.url }.toSet()
        val sug = related.firstOrNull { it.url !in watched && it.url != cur.url }
            ?: related.firstOrNull { it.url != cur.url } ?: return false
        startYoutube(sug.url, !PlayerHolder.videoMode)
        return true
    }

    /** Titre précédent ; après quelques secondes de lecture, revient d'abord au début. */
    fun skipPrevious(): Boolean {
        if (Caster.isCasting) { Caster.previous(); return true }
        if (Music.active) { Music.previous(); return true }
        val p = PlayerHolder.peek() ?: return false
        if (p.hasPreviousMediaItem() && p.currentPosition < 5_000) { p.seekToPreviousMediaItem(); return true }
        val prev = history.removeLastOrNull()
        if (prev == null || p.currentPosition > 5_000) {
            if (prev != null) history.addLast(prev)
            p.seekTo(0)
            return true
        }
        goingBack = true
        startYoutube(prev, !PlayerHolder.videoMode)
        return true
    }

    /**
     * Relance la dernière écoute quand le lecteur est vide (Wire fermé, puis « lecture » sur les écouteurs
     * ou dans les contrôles d'Android) : musique, vidéo ou épisode, à l'endroit où on s'était arrêté.
     */
    fun resumeLast(): Boolean {
        val p = PlayerHolder.peek() ?: return false
        if (p.mediaItemCount > 0) return false
        val m = Store.musicSession()
        val v = Store.watched().firstOrNull()
        // Le dernier épisode écouté ; s'il a été fini, on ne relance pas un ancien à sa place
        val e = Store.recentEpisodes().firstOrNull()?.takeIf { Store.position(Pod.mediaId(it)) >= 0 }
        val musicAt = m?.at ?: -1
        val vidAt = v?.let { Store.positionAt(it.url) } ?: -1
        val epAt = e?.let { Store.positionAt(Pod.mediaId(it)) } ?: -1
        when {
            m != null && musicAt >= vidAt && musicAt >= epAt -> Music.play(m.tracks, m.index, startAt = m.pos)
            e != null && epAt >= vidAt -> {
                val id = Pod.mediaId(e)
                startedLocal()
                PlayerHolder.videoMode = false
                PlayerHolder.setVideoEnabled(p, false)
                p.setMediaItem(
                    androidx.media3.common.MediaItem.Builder().setUri(e.audioUrl).setMediaId(id)
                        .setMediaMetadata(
                            androidx.media3.common.MediaMetadata.Builder().setTitle(e.title).setArtist(e.podcastTitle)
                                .setArtworkUri((e.image ?: e.podcastArt)?.let(android.net.Uri::parse)).build()
                        ).build(),
                    Store.position(id).coerceAtLeast(0)
                )
                p.prepare()
                p.play()
            }
            v != null -> { PlayerHolder.videoMode = false; startYoutube(v.url, audioOnly = true) }
            else -> return false
        }
        return true
    }

    fun startYoutube(url: String, audioOnly: Boolean) {
        // Mémorise la vidéo qu'on quitte (sauf quand on revient justement en arrière)
        PlayerHolder.current?.url?.takeIf { it != url && !Music.active }?.let { from ->
            if (!goingBack) {
                history.remove(from)
                history.addLast(from)
                while (history.size > 50) history.removeFirst()
            }
        }
        goingBack = false
        autoJob?.cancel()
        autoJob = scope.launch {
            try {
                playYoutube(url, audioOnly)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                Toast.makeText(app, "Lecture impossible : ${e.message}", Toast.LENGTH_LONG).show()
            }
        }
    }

    // ——— Minuteur de sommeil ———
    var sleepAt = 0L
        private set
    var sleepEndOfItem = false
        private set
    /** Durée totale du minuteur en cours (pour l'anneau de compte à rebours). */
    var sleepTotal = 0L
        private set
    private val sleeper = Runnable {
        PlayerHolder.peek()?.pause()
        sleepAt = 0
        changed()
    }

    fun setSleep(minutes: Int) {
        cancelSleep()
        sleepAt = System.currentTimeMillis() + minutes * 60_000L
        sleepTotal = minutes * 60_000L
        handler.postDelayed(sleeper, minutes * 60_000L)
        changed()
    }

    fun setSleepEndOfItem() {
        cancelSleep()
        sleepEndOfItem = true
        changed()
    }

    fun cancelSleep() {
        handler.removeCallbacks(sleeper)
        sleepAt = 0
        sleepEndOfItem = false
        changed()
    }

    /** Fin d'un élément dans une liste : le minuteur « fin de l'élément » met en pause. */
    fun onItemFinishedInList() {
        if (sleepEndOfItem) {
            PlayerHolder.peek()?.pause()
            cancelSleep()
        }
    }

    fun sleepLabel(): String? = when {
        sleepEndOfItem -> "Fin de l'élément"
        sleepAt > 0 -> "${((sleepAt - System.currentTimeMillis()) / 60_000 + 1).coerceAtLeast(1)} min"
        else -> null
    }
}

package fr.lecteur

import android.content.Context
import android.net.Uri
import android.util.Log
import android.widget.Toast
import androidx.media3.common.Player
import com.google.android.gms.cast.MediaInfo
import com.google.android.gms.cast.MediaLoadRequestData
import com.google.android.gms.cast.MediaSeekOptions
import com.google.android.gms.cast.MediaStatus
import com.google.android.gms.cast.framework.CastContext
import com.google.android.gms.cast.framework.CastSession
import com.google.android.gms.cast.framework.SessionManagerListener
import com.google.android.gms.cast.framework.media.RemoteMediaClient
import com.google.android.gms.common.images.WebImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.schabi.newpipe.extractor.stream.StreamInfo
import java.util.concurrent.Executors

/**
 * Diffusion sur une enceinte ou un téléviseur Google Cast.
 * Le son est envoyé à l'appareil ; le téléphone garde la file, les playlists et les commandes.
 */
object Caster {
    private const val TAG = "Caster"
    private lateinit var app: Context
    private var cast: CastContext? = null
    private var session: CastSession? = null
    private var loadJob: Job? = null

    /** Ce qui est en cours sur l'enceinte. */
    var title: String? = null
        private set

    /** Prévenir l'écran (nom de l'appareil, lecture/pause…). */
    var listener: (() -> Unit)? = null
    private fun changed() { listener?.invoke() }

    val available get() = cast != null
    val isCasting get() = session?.isConnected == true
    val deviceName get() = session?.castDevice?.friendlyName
    private val client: RemoteMediaClient? get() = session?.remoteMediaClient
    val isPlaying get() = client?.isPlaying == true

    fun position(): Long = client?.approximateStreamPosition ?: 0
    fun duration(): Long = client?.streamDuration ?: 0

    fun init(ctx: Context) {
        app = ctx.applicationContext
        try {
            CastContext.getSharedInstance(app, Executors.newSingleThreadExecutor())
                .addOnSuccessListener { c ->
                    cast = c
                    c.sessionManager.addSessionManagerListener(sessions, CastSession::class.java)
                    c.sessionManager.currentCastSession?.let { started(it) }
                    changed()
                }
                .addOnFailureListener { Log.w(TAG, "Cast indisponible", it) }
        } catch (e: Throwable) {
            Log.w(TAG, "Cast indisponible (services Google absents ?)", e)
        }
    }

    // ——— Connexion / déconnexion ———

    private val sessions = object : SessionManagerListener<CastSession> {
        override fun onSessionStarted(s: CastSession, sessionId: String) = started(s)
        override fun onSessionResumed(s: CastSession, wasSuspended: Boolean) = started(s)
        override fun onSessionEnded(s: CastSession, error: Int) = ended()
        override fun onSessionSuspended(s: CastSession, reason: Int) { changed() }
        override fun onSessionStarting(s: CastSession) {}
        override fun onSessionStartFailed(s: CastSession, error: Int) {
            Toast.makeText(app, "Connexion à l'enceinte impossible", Toast.LENGTH_SHORT).show()
        }
        override fun onSessionEnding(s: CastSession) {
            // On retient où en était l'enceinte, pour reprendre sur le téléphone
            lastRemotePos = client?.approximateStreamPosition ?: 0
        }
        override fun onSessionResuming(s: CastSession, sessionId: String) {}
        override fun onSessionResumeFailed(s: CastSession, error: Int) {}
    }

    private var lastRemotePos = 0L

    private val remote = object : RemoteMediaClient.Callback() {
        override fun onStatusUpdated() {
            val st = client?.mediaStatus
            if (st != null && st.playerState == MediaStatus.PLAYER_STATE_IDLE && st.idleReason == MediaStatus.IDLE_REASON_FINISHED) {
                next()
            }
            // Erreur de lecture sur l'écran pendant la HD : retour au 360p
            if (st != null && st.playerState == MediaStatus.PLAYER_STATE_IDLE && st.idleReason == MediaStatus.IDLE_REASON_ERROR && playingDash) {
                useFallback(lastRemotePos)
            }
            changed()
        }
    }

    private fun started(s: CastSession) {
        session = s
        s.remoteMediaClient?.registerCallback(remote)
        val p = PlayerHolder.peek()
        if (p != null && p.mediaItemCount > 0) {
            val wasPlaying = p.isPlaying || p.playWhenReady
            p.pause()
            castCurrent(autoplay = wasPlaying)
        }
        Toast.makeText(app, "Connecté à ${s.castDevice?.friendlyName ?: "l'enceinte"}", Toast.LENGTH_SHORT).show()
        changed()
    }

    private fun ended() {
        LocalStream.stop()
        session?.remoteMediaClient?.unregisterCallback(remote)
        session = null
        title = null
        loadJob?.cancel()
        // Retour sur le téléphone, en pause, au même endroit
        PlayerHolder.peek()?.let { p ->
            if (p.mediaItemCount > 0 && lastRemotePos > 0) p.seekTo(lastRemotePos)
        }
        changed()
    }

    fun disconnect() {
        try { cast?.sessionManager?.endCurrentSession(true) } catch (_: Exception) {}
    }

    // ——— Lecture à distance ———

    /** Le lecteur du téléphone s'est mis à jouer pendant la diffusion : on renvoie vers l'enceinte. */
    fun onLocalPlay(p: Player) {
        if (!isCasting) return
        p.pause()
        castCurrent(autoplay = true)
    }

    private class Media(
        val url: String, val mime: String, val title: String, val artist: String?, val art: String?,
        val video: Boolean = mime.startsWith("video/")
    )

    /** En cas de refus de la HD par l'écran : la version 360p à relancer. */
    @Volatile private var fallbackMedia: Media? = null
    @Volatile private var playingDash = false

    private fun muxedMedia(info: StreamInfo, title: String, artist: String?, art: String?): Media? {
        val mx = info.videoStreams
            .filter { it.isUrl && !it.isVideoOnly && it.format == org.schabi.newpipe.extractor.MediaFormat.MPEG_4 }
            .maxByOrNull { it.height } ?: return null
        val len = mx.itagItem?.contentLength?.takeIf { it > 0 }
            ?: Uri.parse(mx.content).getQueryParameter("clen")?.toLongOrNull() ?: -1L
        return Media(LocalStream.publish(LocalStream.Entry(ytUrl = mx.content, mime = "video/mp4", length = len)), "video/mp4", title, artist, art)
    }

    /** Manifeste DASH : vidéo H.264 (jusqu'à la qualité choisie, 1080p max) + son AAC, servis par le téléphone. */
    private fun dashMedia(info: StreamInfo, title: String, artist: String?, art: String?): Media? {
        val maxH = minOf(Settings.maxHeight, 1080)
        val v = info.videoOnlyStreams.filter {
            it.isUrl && it.format == org.schabi.newpipe.extractor.MediaFormat.MPEG_4 &&
                it.codec?.startsWith("avc1") == true && it.height in 1..maxH &&
                it.initEnd > 0 && it.indexEnd > it.indexStart
        }.maxByOrNull { it.height * 1000 + it.fps } ?: return null
        if (v.height <= 360) return null
        val a = info.audioStreams.filter {
            it.isUrl && it.format == org.schabi.newpipe.extractor.MediaFormat.M4A &&
                it.initEnd > 0 && it.indexEnd > it.indexStart &&
                (it.audioTrackType == null || it.audioTrackType == org.schabi.newpipe.extractor.stream.AudioTrackType.ORIGINAL)
        }.maxByOrNull { it.averageBitrate } ?: return null
        fun len(st: org.schabi.newpipe.extractor.stream.Stream) = st.itagItem?.contentLength?.takeIf { it > 0 }
            ?: Uri.parse(st.content).getQueryParameter("clen")?.toLongOrNull() ?: -1L
        val vLen = len(v)
        val aLen = len(a)
        if (vLen <= 0 || aLen <= 0) return null
        val vUrl = LocalStream.publish(LocalStream.Entry(ytUrl = v.content, mime = "video/mp4", length = vLen))
        val aUrl = LocalStream.publish(LocalStream.Entry(ytUrl = a.content, mime = "audio/mp4", length = aLen))
        val dur = info.duration.coerceAtLeast(1)
        fun esc(x: String) = x.replace("&", "&amp;").replace("<", "&lt;").replace("\"", "&quot;")
        val mpd = """<?xml version="1.0" encoding="UTF-8"?>
<MPD xmlns="urn:mpeg:dash:schema:mpd:2011" profiles="urn:mpeg:dash:profile:isoff-on-demand:2011" type="static" mediaPresentationDuration="PT${dur}S" minBufferTime="PT2S">
  <Period start="PT0S" duration="PT${dur}S">
    <AdaptationSet mimeType="video/mp4" contentType="video" segmentAlignment="true" subsegmentAlignment="true" subsegmentStartsWithSAP="1">
      <Representation id="v" codecs="${esc(v.codec ?: "avc1.4d401f")}" bandwidth="${v.bitrate.coerceAtLeast(1)}" width="${v.width}" height="${v.height}" frameRate="${v.fps.coerceAtLeast(1)}">
        <BaseURL>${esc(vUrl)}</BaseURL>
        <SegmentBase indexRange="${v.indexStart}-${v.indexEnd}"><Initialization range="${v.initStart}-${v.initEnd}"/></SegmentBase>
      </Representation>
    </AdaptationSet>
    <AdaptationSet mimeType="audio/mp4" contentType="audio" lang="und" segmentAlignment="true" subsegmentAlignment="true" subsegmentStartsWithSAP="1">
      <Representation id="a" codecs="${esc(a.codec ?: "mp4a.40.2")}" bandwidth="${a.bitrate.coerceAtLeast(1)}" audioSamplingRate="${a.itagItem?.sampleRate?.takeIf { it > 0 } ?: 44100}">
        <AudioChannelConfiguration schemeIdUri="urn:mpeg:dash:23003:3:audio_channel_configuration:2011" value="${a.itagItem?.audioChannels?.takeIf { it > 0 } ?: 2}"/>
        <BaseURL>${esc(aUrl)}</BaseURL>
        <SegmentBase indexRange="${a.indexStart}-${a.indexEnd}"><Initialization range="${a.initStart}-${a.initEnd}"/></SegmentBase>
      </Representation>
    </AdaptationSet>
  </Period>
</MPD>
"""
        val bytes = mpd.toByteArray()
        val url = LocalStream.publish(LocalStream.Entry(mime = "application/dash+xml", length = bytes.size.toLong(), bytes = bytes))
        return Media(url, "application/dash+xml", title, artist, art, video = true)
    }

    /** L'appareil Cast a un écran (télé, Chromecast) : on envoie l'image, pas seulement le son. */
    private fun hasScreen(): Boolean = try {
        session?.castDevice?.hasCapability(com.google.android.gms.cast.CastDevice.CAPABILITY_VIDEO_OUT) == true
    } catch (_: Exception) { false }

    /** Prépare ce que l'enceinte doit lire, d'après l'élément en cours sur le téléphone. */
    private suspend fun resolve(p: Player): Media {
        val item = p.currentMediaItem ?: throw java.io.IOException("rien à diffuser")
        val m = p.mediaMetadata
        val title = m.title?.toString() ?: "Wire"
        val artist = m.artist?.toString()
        val art = m.artworkUri?.toString()?.takeIf { it.startsWith("http") }
        val id = item.mediaId
        val ytUrl = when {
            id.startsWith("music:http") -> id.removePrefix("music:")
            id.contains("youtube.com/watch") || id.contains("youtu.be/") -> id
            else -> null
        }
        if (ytUrl != null) {
            // YouTube : le son passe par le téléphone (l'enceinte ne sait pas le récupérer seule)
            val wantVideo = !id.startsWith("music:") && hasScreen()
            return withContext(Dispatchers.IO) {
                try {
                    val info = StreamInfo.getInfo(ytUrl)
                    if (wantVideo) {
                        // HD : image et son séparés, réunis par l'écran grâce à un manifeste DASH
                        val muxed = muxedMedia(info, title, artist, art)
                        val hd = if (Settings.castHd) runCatching { dashMedia(info, title, artist, art) }.getOrNull() else null
                        if (hd != null) {
                            fallbackMedia = muxed
                            return@withContext hd
                        }
                        if (muxed != null) return@withContext muxed
                        // Vidéo avec le son dans le même fichier (l'écran lit un seul flux)
                        val mx = info.videoStreams
                            .filter { it.isUrl && !it.isVideoOnly && it.format == org.schabi.newpipe.extractor.MediaFormat.MPEG_4 }
                            .maxByOrNull { it.height }
                        if (mx != null) {
                            val vlen = mx.itagItem?.contentLength?.takeIf { it > 0 }
                                ?: Uri.parse(mx.content).getQueryParameter("clen")?.toLongOrNull() ?: -1L
                            return@withContext Media(
                                LocalStream.publish(LocalStream.Entry(ytUrl = mx.content, mime = "video/mp4", length = vlen)),
                                "video/mp4", title, artist, art
                            )
                        }
                    }
                    val a = Sources.pickAudio(info.audioStreams) ?: throw java.io.IOException("pas de son")
                    val len = a.itagItem?.contentLength?.takeIf { it > 0 }
                        ?: Uri.parse(a.content).getQueryParameter("clen")?.toLongOrNull() ?: -1L
                    val mime = a.format?.mimeType ?: "audio/mp4"
                    Media(LocalStream.publish(LocalStream.Entry(ytUrl = a.content, mime = mime, length = len)), mime, title, artist, art)
                } catch (e: Exception) {
                    if (!Settings.fallback) throw e
                    // Serveur relais : l'enceinte peut lire son adresse directement
                    val vid = Fallback.videoId(ytUrl) ?: throw e
                    val mx = if (wantVideo) runCatching { Fallback.muxedUrl(vid) }.getOrNull() else null
                    if (mx != null) Media(mx, "video/mp4", title, artist, art)
                    else Media(Fallback.audioUrl(vid), "audio/mp4", title, artist, art)
                }
            }
        }
        val uri = item.localConfiguration?.uri ?: Uri.parse(id)
        return when (uri.scheme) {
            "http", "https" -> Media(uri.toString(), item.localConfiguration?.mimeType ?: "audio/mpeg", title, artist, art)
            "content", "file" -> withContext(Dispatchers.IO) {
                val mime = app.contentResolver.getType(uri) ?: "audio/mpeg"
                val len = try {
                    app.contentResolver.openAssetFileDescriptor(uri, "r")?.use { it.length } ?: -1L
                } catch (_: Exception) {
                    -1L
                }
                Media(LocalStream.publish(LocalStream.Entry(contentUri = uri, mime = mime, length = len)), mime, title, artist, art)
            }
            else -> throw java.io.IOException("format non pris en charge")
        }
    }

    fun castCurrent(autoplay: Boolean = true) {
        val p = PlayerHolder.peek() ?: return
        val pos = p.currentPosition
        loadJob?.cancel()
        loadJob = Playback.scope.launch {
            try {
                val m = resolve(p)
                val c = client ?: return@launch
                val md = com.google.android.gms.cast.MediaMetadata(
                    if (m.video) com.google.android.gms.cast.MediaMetadata.MEDIA_TYPE_MOVIE
                    else com.google.android.gms.cast.MediaMetadata.MEDIA_TYPE_MUSIC_TRACK
                ).apply {
                    putString(com.google.android.gms.cast.MediaMetadata.KEY_TITLE, m.title)
                    m.artist?.let { putString(com.google.android.gms.cast.MediaMetadata.KEY_ARTIST, it) }
                    m.art?.let { addImage(WebImage(Uri.parse(it))) }
                }
                val live = p.currentMediaItem?.mediaId?.startsWith("radio:") == true
                val info = MediaInfo.Builder(m.url)
                    .setStreamType(if (live) MediaInfo.STREAM_TYPE_LIVE else MediaInfo.STREAM_TYPE_BUFFERED)
                    .setContentType(m.mime)
                    .setMetadata(md)
                    .build()
                playingDash = m.mime == "application/dash+xml"
                if (!playingDash) fallbackMedia = null
                c.load(
                    MediaLoadRequestData.Builder().setMediaInfo(info).setAutoplay(autoplay).setCurrentTime(pos).build()
                ).setResultCallback { r ->
                    // L'écran refuse la HD : on relance en 360p
                    if (!r.status.isSuccess && playingDash) useFallback(pos, autoplay)
                }
                title = m.title
                changed()
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Diffusion impossible", e)
                Toast.makeText(app, "Diffusion impossible : ${e.message}", Toast.LENGTH_LONG).show()
            }
        }
    }

    /** Relance en 360p (image et son dans un seul fichier) au même endroit. */
    private fun useFallback(pos: Long, autoplay: Boolean = true) {
        val m = fallbackMedia ?: return
        fallbackMedia = null
        playingDash = false
        val c = client ?: return
        val md = com.google.android.gms.cast.MediaMetadata(com.google.android.gms.cast.MediaMetadata.MEDIA_TYPE_MOVIE).apply {
            putString(com.google.android.gms.cast.MediaMetadata.KEY_TITLE, m.title)
            m.artist?.let { putString(com.google.android.gms.cast.MediaMetadata.KEY_ARTIST, it) }
            m.art?.let { addImage(WebImage(Uri.parse(it))) }
        }
        val info = MediaInfo.Builder(m.url).setStreamType(MediaInfo.STREAM_TYPE_BUFFERED)
            .setContentType(m.mime).setMetadata(md).build()
        c.load(MediaLoadRequestData.Builder().setMediaInfo(info).setAutoplay(autoplay).setCurrentTime(pos).build())
        Toast.makeText(app, "HD refusée par l'écran : passage en 360p", Toast.LENGTH_SHORT).show()
    }

    fun togglePlayback() {
        client?.togglePlayback()
    }

    fun seekTo(ms: Long) {
        client?.seek(MediaSeekOptions.Builder().setPosition(ms).build())
    }

    fun seekBy(deltaMs: Long) = seekTo((position() + deltaMs).coerceAtLeast(0))

    /** Fin du titre sur l'enceinte : suivant (musique, liste, file d'attente). */
    fun next() {
        val p = PlayerHolder.peek() ?: return
        when {
            Music.active -> Music.next()                 // le lecteur repart, puis est renvoyé vers l'enceinte
            p.hasNextMediaItem() -> {
                p.seekToNextMediaItem()
                castCurrent(autoplay = true)
            }
            else -> if (!Playback.onEnded()) changed()
        }
    }

    fun previous() {
        val p = PlayerHolder.peek() ?: return
        when {
            position() > 3000 -> seekTo(0)
            Music.active -> Music.previous()
            p.hasPreviousMediaItem() -> {
                p.seekToPreviousMediaItem()
                castCurrent(autoplay = true)
            }
            else -> seekTo(0)
        }
    }
}

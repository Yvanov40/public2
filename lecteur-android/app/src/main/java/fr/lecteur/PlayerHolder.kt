package fr.lecteur

import android.content.Context
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer

/** Un seul lecteur, partagé entre l'écran et le service d'arrière-plan. */
@OptIn(UnstableApi::class)
object PlayerHolder {
    private var player: ExoPlayer? = null

    /** Ce que l'utilisateur veut : vidéo affichée (true) ou audio seul (false). */
    var videoMode = true

    /** Vidéo YouTube en cours (null pour un fichier local). */
    var current: Vid? = null

    fun get(ctx: Context): ExoPlayer {
        player?.let { return it }
        val app = ctx.applicationContext
        val prefs = app.getSharedPreferences("lecteur", Context.MODE_PRIVATE)
        val attrs = AudioAttributes.Builder()
            .setUsage(C.USAGE_MEDIA)
            .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
            .build()
        // Redirections http ⇄ https autorisées (fréquentes pour les épisodes de podcast)
        val http = androidx.media3.datasource.DefaultHttpDataSource.Factory()
            .setAllowCrossProtocolRedirects(true)
            .setUserAgent(DownloaderImpl.USER_AGENT)
        // Beaucoup de MP3 de podcast n'ont pas d'index : sans ce réglage, le lecteur ne connaît ni la durée
        // ni le moyen d'avancer dans le fichier, et l'épisode repart toujours du début.
        val extractors = androidx.media3.extractor.DefaultExtractorsFactory()
            .setConstantBitrateSeekingEnabled(true)
            .setConstantBitrateSeekingAlwaysEnabled(true)
        val sources = androidx.media3.exoplayer.source.DefaultMediaSourceFactory(
            androidx.media3.datasource.DefaultDataSource.Factory(app, http), extractors
        )
        // Chaîne audio avec l'amplification de Wire (avant la vitesse et le saut des silences)
        val renderers = object : androidx.media3.exoplayer.DefaultRenderersFactory(app) {
            override fun buildAudioSink(
                context: Context, enableFloatOutput: Boolean, enableAudioTrackPlaybackParams: Boolean
            ): androidx.media3.exoplayer.audio.AudioSink =
                androidx.media3.exoplayer.audio.DefaultAudioSink.Builder(context)
                    .setEnableFloatOutput(enableFloatOutput)
                    .setEnableAudioTrackPlaybackParams(enableAudioTrackPlaybackParams)
                    .setAudioProcessors(arrayOf(Eq, Gain))
                    .build()
        }
        val p = ExoPlayer.Builder(app, renderers)
            .setMediaSourceFactory(sources)
            .setAudioAttributes(attrs, true)
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_NETWORK)
            .setSeekBackIncrementMs(10_000)
            .setSeekForwardIncrementMs(10_000)
            .build()
        // Sous-titres désactivés par défaut : aucun n'est choisi tout seul (langue du téléphone, piste
        // « par défaut »…) ; on les active à la main depuis le bouton des sous-titres de la vidéo.
        p.trackSelectionParameters = p.trackSelectionParameters.buildUpon()
            .setPreferredTextLanguages()
            .setPreferredTextRoleFlags(0)
            .setSelectUndeterminedTextLanguage(false)
            .setIgnoredTextSelectionFlags(C.SELECTION_FLAG_DEFAULT or C.SELECTION_FLAG_FORCED or C.SELECTION_FLAG_AUTOSELECT)
            .build()
        // La vitesse choisie est retenue d'une vidéo à l'autre et entre les lancements
        p.playbackParameters = PlaybackParameters(prefs.getFloat("speed", 1f))
        // Canal audio du lecteur : nécessaire pour l'amplification (il ne change presque jamais ensuite)
        sessionId = p.audioSessionId
        player = p
        applyBoost()
        p.skipSilenceEnabled = Settings.skipSilence
        p.addListener(object : Player.Listener {
            override fun onPlayerError(error: androidx.media3.common.PlaybackException) {
                Playback.onPlayerError(error)
            }

            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                if (playWhenReady) Playback.beforeResume(p)
            }

            override fun onPlaybackParametersChanged(pp: PlaybackParameters) {
                // Vitesse retenue pour ce podcast / cette chaîne ; sinon, vitesse par défaut
                val key = sourceKey(p)
                if (key != null) Store.setSpeedFor(key, pp.speed)
                else prefs.edit().putFloat("speed", pp.speed).apply()
            }

            override fun onAudioSessionIdChanged(audioSessionId: Int) {
                sessionId = audioSessionId
                applyNormalize()
                applyBoost()
            }

            override fun onIsPlayingChanged(isPlaying: Boolean) {
                WireWidget.update(app)
                // Pendant une diffusion Chromecast, le son part sur l'enceinte
                if (isPlaying && Caster.isCasting) {
                    handler.post { Caster.onLocalPlay(p) }
                    return
                }
                // L'égaliseur ne tourne que pendant la lecture (jamais en pause)
                if (android.os.Build.VERSION.SDK_INT >= 28) {
                    try { (dynamics as? android.media.audiofx.DynamicsProcessing)?.enabled = isPlaying && Settings.normalize } catch (_: Exception) {}
                }
                if (isPlaying) {
                    handler.removeCallbacks(fader); handler.post(fader)
                    Playback.onPlaying()
                    handler.postDelayed(saver, 15_000)
                    handler.removeCallbacks(sponsorCheck)
                    handler.postDelayed(sponsorCheck, 500)
                } else {
                    handler.removeCallbacks(saver)
                    handler.removeCallbacks(sponsorCheck)
                    savePosition(p)
                }
            }

            override fun onMediaMetadataChanged(mediaMetadata: androidx.media3.common.MediaMetadata) {
                WireWidget.update(app)
            }

            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                // Élément précédent terminé : marqué comme vu / écouté
                if (reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO) {
                    lastId?.takeIf { !it.startsWith("music:") }?.let { Store.setPosition(it, -1) }
                    Playback.onItemFinishedInList()
                }
                lastId = mediaItem?.mediaId?.ifEmpty { null }
                // Chaque podcast / chaîne reprend sa vitesse (après que l'appli a noté ce qui joue)
                handler.removeCallbacks(speedApply)
                speedApply = Runnable {
                    val want = sourceKey(p)?.let { Store.speedFor(it) } ?: prefs.getFloat("speed", 1f)
                    if (p.playbackParameters.speed != want) p.playbackParameters = PlaybackParameters(want)
                }
                handler.postDelayed(speedApply, 500)
                Music.onTransition()
                if (lastId?.startsWith("music:") == true) return
                // Épisode suivant d'une liste : c'est lui qu'on reprendra (écouteurs, « Reprendre »)
                lastId?.let { Playback.episodes[it] }?.let { e -> handler.post { Store.addRecentEpisode(e) } }
                // Élément suivant d'une liste : reprise là où on s'était arrêté
                if (reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO || reason == Player.MEDIA_ITEM_TRANSITION_REASON_SEEK) {
                    val pos = lastId?.let { Store.position(it) } ?: 0
                    if (pos > 0) p.seekTo(pos)
                }
            }

            override fun onPlaybackStateChanged(state: Int) {
                if (state == Player.STATE_ENDED) {
                    lastId?.takeIf { !it.startsWith("music:") }?.let { Store.setPosition(it, -1) }
                    // File d'attente, vidéo suivante automatique ou minuteur « fin de l'élément »
                    handler.post { Playback.onEnded() }
                }
            }
        })
        saver = object : Runnable {
            override fun run() {
                savePosition(p)
                if (p.isPlaying) {
                    // Temps d'écoute pour le récap du mois
                    Stats.listened(if (Music.active) "music" else if (videoMode) "video" else "audio", (15_000 * p.playbackParameters.speed).toLong())
                    handler.postDelayed(this, 15_000)
                }
            }
        }
        // Fondu : le son baisse doucement avant la fin d'un titre et remonte au début du suivant
        fader = object : Runnable {
            override fun run() {
                val f = Settings.fadeSec * 1000L
                val vol = if (f <= 0 || !Music.active || Caster.isCasting) 1f else {
                    val d = p.duration; val pos = p.currentPosition
                    val endIn = if (d > 0) d - pos else Long.MAX_VALUE
                    minOf(if (endIn < f) endIn.toFloat() / f else 1f, if (pos < f) pos.toFloat() / f else 1f).coerceIn(0.05f, 1f)
                }
                // Réveil : le son monte doucement depuis presque rien
                val ramp = if (rampStart <= 0L) 1f else {
                    val t = (android.os.SystemClock.elapsedRealtime() - rampStart).toFloat() / rampMs
                    if (t >= 1f) { rampStart = 0L; 1f } else (0.03f + 0.97f * t * t).coerceIn(0.03f, 1f)
                }
                val target = (vol * ramp).coerceIn(0.02f, 1f)
                if (kotlin.math.abs(p.volume - target) > 0.01f) p.volume = target
                if (p.isPlaying) handler.postDelayed(this, 100)
                else if (p.volume < 1f && !Music.active && rampStart <= 0L) p.volume = 1f
            }
        }
        sponsorCheck = object : Runnable {
            override fun run() {
                SponsorBlock.check(p)?.let { label ->
                    android.widget.Toast.makeText(app, "$label passé", android.widget.Toast.LENGTH_SHORT).show()
                }
                if (p.isPlaying) handler.postDelayed(this, 1_000)
            }
        }
        player = p
        return p
    }

    /** Le lecteur s'il existe déjà (sans le créer). */
    fun peek(): ExoPlayer? = player

    private var sponsorCheck: Runnable = Runnable { }
    private var fader: Runnable = Runnable { }
    private var rampStart = 0L
    private var rampMs = 1L

    /** Réveil en musique : le volume part de presque rien et monte en [ms] millisecondes. */
    fun startRamp(ms: Long) {
        rampMs = ms.coerceAtLeast(1L)
        rampStart = android.os.SystemClock.elapsedRealtime()
        player?.volume = 0.03f
    }

    fun stopRamp() {
        rampStart = 0L
    }
    private var speedApply: Runnable = Runnable { }

    /** « pod|flux » pour un épisode, « yt|chaîne » pour une vidéo ; rien pour la musique. */
    fun sourceKey(p: Player): String? {
        val id = p.currentMediaItem?.mediaId ?: return null
        if (id.startsWith("music:")) return null
        if (id.startsWith("pod:")) return Store.recentEpisodes().firstOrNull { Pod.mediaId(it) == id }?.feedUrl?.let { "pod|$it" }
        return current?.takeIf { it.url == id }?.uploaderUrl?.let { "yt|$it" }
    }
    private var sessionId = 0
    private var dynamics: Any? = null

    fun applySkipSilence() {
        player?.skipSilenceEnabled = Settings.skipSilence
    }

    /** Égaliseur de volume : compresse les écarts (voix plus régulières), Android 9+. */
    /** L'amplification de Wire marche partout (calcul fait par l'appli). */
    val boostReady: Boolean get() = true

    /** Volume au-delà de 100 % (jusqu'à 200 %), appliqué par Wire lui-même. */
    fun applyBoost() {
        Gain.factor = Settings.boost.coerceIn(VolumeBoost.MIN, VolumeBoost.MAX) / 100f
        Gain.level = Settings.level
        Eq.set(Settings.eqBass, Settings.eqVoice, Settings.eqTreble)
    }

    fun applyNormalize() {
        if (android.os.Build.VERSION.SDK_INT < 28) return
        (dynamics as? android.media.audiofx.DynamicsProcessing)?.release()
        dynamics = null
        if (!Settings.normalize || sessionId == 0) return
        try {
            val cfg = android.media.audiofx.DynamicsProcessing.Config.Builder(
                android.media.audiofx.DynamicsProcessing.VARIANT_FAVOR_FREQUENCY_RESOLUTION,
                2, false, 0, true, 1, false, 0, true
            ).build()
            val d = android.media.audiofx.DynamicsProcessing(0, sessionId, cfg)
            // Réglage doux : compression légère, pas d'amplification du bruit de fond
            d.setMbcBandAllChannelsTo(
                0, android.media.audiofx.DynamicsProcessing.MbcBand(
                    true, 20000f, 10f, 300f, 2f, -24f, 6f, -60f, 1f, 0f, 2f
                )
            )
            d.setLimiterAllChannelsTo(
                android.media.audiofx.DynamicsProcessing.Limiter(true, true, 1, 2f, 80f, 10f, -2f, 0f)
            )
            d.enabled = player?.isPlaying == true
            dynamics = d
        } catch (_: Exception) {
        }
    }

    private val handler = android.os.Handler(android.os.Looper.getMainLooper())
    private var saver: Runnable = Runnable { }
    private var lastId: String? = null

    /** Mémorise où on en est (vidéo, épisode, fichier) pour reprendre plus tard. */
    private fun savePosition(p: Player) {
        val id = p.currentMediaItem?.mediaId?.ifEmpty { null } ?: return
        // Musique : on retient la position dans la liste en cours (pour « Reprendre »)
        if (id.startsWith("music:")) { if (Music.active) Store.setMusicPos(p.currentPosition); return }
        if (p.isCurrentMediaItemLive) return
        val dur = p.duration
        val pos = p.currentPosition
        // Durée inconnue : on retient quand même où on en est
        if (dur == C.TIME_UNSET || dur <= 0) { if (pos > 5_000) Store.setPosition(id, pos); return }
        val end = if (dur > 120_000) dur - 30_000 else dur - 2_000
        when {
            pos >= end -> Store.setPosition(id, -1)
            pos > 5_000 -> Store.setPosition(id, pos)
        }
    }

    fun setVideoEnabled(p: Player, on: Boolean) {
        p.trackSelectionParameters = p.trackSelectionParameters.buildUpon()
            .setTrackTypeDisabled(C.TRACK_TYPE_VIDEO, !on)
            .build()
    }

    fun clear(p: Player) {
        if (player === p) {
            player = null
            if (android.os.Build.VERSION.SDK_INT >= 28) (dynamics as? android.media.audiofx.DynamicsProcessing)?.release()
            dynamics = null
        }
    }
}

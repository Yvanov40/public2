package fr.lecteur

import android.app.Activity
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.View
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.annotation.OptIn
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.WindowCompat
import androidx.core.view.isVisible
import androidx.lifecycle.lifecycleScope
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.palette.graphics.Palette
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** Écran « en cours de lecture » façon Spotify : grande pochette, couleurs de la pochette, paroles. */
@OptIn(UnstableApi::class)
class NowPlayingActivity : AppCompatActivity() {

    private lateinit var player: ExoPlayer
    private lateinit var root: View
    private lateinit var cover: ImageView
    private lateinit var coverCard: MaterialCardView
    private lateinit var title: TextView
    private lateinit var artist: TextView
    private lateinit var like: ImageButton
    private lateinit var seek: WavySeekBar
    private lateinit var pos: TextView
    private lateinit var dur: TextView
    private lateinit var play: ImageView
    private lateinit var shuffle: ImageButton
    private lateinit var repeat: ImageButton
    private lateinit var lyricsScroll: ScrollView
    private lateinit var lyricsBox: LinearLayout
    private lateinit var lyricsBtn: MaterialButton
    private lateinit var timerBtn: MaterialButton

    private val ui = Handler(Looper.getMainLooper())
    private var prevCast: (() -> Unit)? = null
    private var dragging = false
    private var showLyrics = false
    private var lyrics: Music.Lyrics? = null
    private var lyricsFor: String? = null
    private var lyricsJob: Job? = null
    private var lyricLine = -1
    private var artFor: String? = null
    private val ambient = Ambient()

    // ——— Fond vivant et pochette qui respire avec la musique ———
    private var looping = false
    private var resumed = false
    private var energy = 0f
    private var frameN = 0
    private val frame = object : android.view.Choreographer.FrameCallback {
        override fun doFrame(frameTimeNanos: Long) {
            if (!looping) return
            val raw = Gain.heard()
            val norm = ((raw - 0.02f) / 0.22f).coerceIn(0f, 1f)
            energy += (norm - energy) * (if (norm > energy) 0.20f else 0.06f)
            ambient.energy = energy
            halo?.energy = energy
            // Le fond bouge lentement : une image sur deux suffit (économie de batterie)
            if (++frameN % 2 == 0) ambient.step()
            // (pas pendant que la pochette glisse sous le doigt)
            if (!showLyrics && !sliding && coverCard.translationX == 0f) {
                val sc = 1f + 0.03f * energy
                coverCard.scaleX = sc; coverCard.scaleY = sc
                if (android.os.Build.VERSION.SDK_INT >= 28) coverCard.translationZ = 14f * resources.displayMetrics.density * energy
            }
            android.view.Choreographer.getInstance().postFrameCallback(this)
        }
    }

    private fun updateLoop(playing: Boolean) {
        val want = resumed && playing && Settings.moving && !Caster.isCasting
        if (want == looping) return
        looping = want
        Gain.meter = want
        if (want) android.view.Choreographer.getInstance().postFrameCallback(frame)
        else {
            android.view.Choreographer.getInstance().removeFrameCallback(frame)
            ambient.pauseClock()
            energy = 0f
            coverCard.animate().scaleX(1f).scaleY(1f).translationZ(0f).setDuration(300).start()
        }
    }

    private val listener = object : Player.Listener {
        override fun onMediaMetadataChanged(m: MediaMetadata) = refresh()
        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) = refresh()
        override fun onIsPlayingChanged(isPlaying: Boolean) = refresh()
        override fun onPlaybackStateChanged(state: Int) = refresh()
        override fun onPlaybackParametersChanged(playbackParameters: androidx.media3.common.PlaybackParameters) = updateSpeed()
    }

    private val tick = object : Runnable {
        override fun run() {
            updateProgress()
            ui.postDelayed(this, 400)
        }
    }

    // ——— Ouverture par le bas, fermeture vers le bas (glisser vers le bas pour refermer) ———

    @Suppress("DEPRECATION")
    private fun slideIn() {
        if (android.os.Build.VERSION.SDK_INT >= 34) {
            overrideActivityTransition(OVERRIDE_TRANSITION_OPEN, R.anim.np_in, R.anim.np_stay)
            overrideActivityTransition(OVERRIDE_TRANSITION_CLOSE, R.anim.np_stay, R.anim.np_out)
        } else overridePendingTransition(R.anim.np_in, R.anim.np_stay)
    }

    @Suppress("DEPRECATION")
    override fun finish() {
        super.finish()
        if (closeQuiet) {
            // Déjà sorti de l'écran en suivant le doigt : pas de seconde animation
            if (android.os.Build.VERSION.SDK_INT >= 34) overrideActivityTransition(OVERRIDE_TRANSITION_CLOSE, 0, 0)
            else overridePendingTransition(0, 0)
        } else if (android.os.Build.VERSION.SDK_INT < 34) overridePendingTransition(R.anim.np_stay, R.anim.np_out)
    }

    private val swipeDown by lazy {
        val density = resources.displayMetrics.density
        GestureDetector(this, object : GestureDetector.SimpleOnGestureListener() {
            // Double appui sur la pochette : j'aime (avec un cœur qui éclot)
            override fun onDoubleTap(e: MotionEvent): Boolean {
                val r = android.graphics.Rect(); coverCard.getGlobalVisibleRect(r)
                if (!coverCard.isShown || !r.contains(e.rawX.toInt(), e.rawY.toInt())) return false
                val t = currentTrack() ?: return false
                if (!Store.isLiked(t.url)) Store.toggleLike(t)
                heartPop()
                refresh()
                return true
            }
            override fun onFling(e1: MotionEvent?, e2: MotionEvent, vx: Float, vy: Float): Boolean {
                if (e1 == null) return false
                val dy = e2.y - e1.y
                val dx = e2.x - e1.x
                // Gauche / droite : titre suivant / précédent
                if (Math.abs(dx) > 80 * density && Math.abs(dx) > Math.abs(dy) * 1.5f && Math.abs(vx) > 400) {
                    // Pas sur la barre de progression (on y fait glisser le curseur)
                    val bar = findViewById<View>(R.id.seek)
                    if (bar != null) {
                        val r = android.graphics.Rect(); bar.getGlobalVisibleRect(r)
                        if (r.contains(e1.rawX.toInt(), e1.rawY.toInt())) return false
                    }
                    swipeSkip(if (dx < 0) 1 else -1)
                    return true
                }
                // Vers le haut : la file d'attente (pas pendant les paroles, qu'on fait défiler)
                val lyr = findViewById<View>(R.id.lyricsScroll)
                if (-dy > 110 * density && -dy > Math.abs(dx) * 1.5f && vy < -600 && !(lyr != null && lyr.isShown)) {
                    showQueue()
                    return true
                }
                return false
            }
        })
    }

    private fun heartPop() {
        val frame = coverCard.parent as FrameLayout
        val d = resources.displayMetrics.density
        val heart = ImageView(this).apply {
            setImageResource(R.drawable.ic_heart)
            imageTintList = android.content.res.ColorStateList.valueOf(Color.WHITE)
            alpha = 0f; scaleX = 0.4f; scaleY = 0.4f
            elevation = 20 * d
        }
        frame.addView(heart, FrameLayout.LayoutParams((110 * d).toInt(), (110 * d).toInt(), android.view.Gravity.CENTER))
        try { coverCard.performHapticFeedback(android.view.HapticFeedbackConstants.CONFIRM) } catch (_: Exception) {}
        heart.animate().alpha(0.95f).scaleX(1.1f).scaleY(1.1f).setDuration(220)
            .setInterpolator(android.view.animation.OvershootInterpolator(2.5f)).withEndAction {
                heart.animate().alpha(0f).scaleX(1.3f).scaleY(1.3f).translationY(-30 * d).setStartDelay(250).setDuration(300)
                    .withEndAction { frame.removeView(heart) }.start()
            }.start()
    }

    // ——— Style de l'écran : pochette, vinyle (disque qui tourne), épuré ———

    private var halo: Motion.Halo? = null
    private var ring: CoverRing? = null
    private var seekChapter = -2
    private var spin: android.animation.ObjectAnimator? = null
    private var hole: View? = null

    private fun applyCoverStyle(size: Int) {
        val d = resources.displayMetrics.density
        when (Settings.npStyle) {
            "vinyl" -> {
                coverCard.radius = size / 2f
                coverCard.cardElevation = 14 * d
                coverCard.strokeWidth = (6 * d).toInt()
                coverCard.strokeColor = 0xFF111111.toInt()
                if (hole == null) {
                    // Centre du disque : étiquette sombre avec un trou
                    hole = View(this).apply {
                        background = GradientDrawable().apply {
                            shape = GradientDrawable.OVAL
                            setColor(0xFF161616.toInt())
                            setStroke((3 * d).toInt(), 0x66FFFFFF)
                        }
                    }
                    coverCard.addView(hole)
                }
                val hs = (size * 0.14f).toInt()
                hole?.layoutParams = FrameLayout.LayoutParams(hs, hs, android.view.Gravity.CENTER)
                if (spin == null) spin = android.animation.ObjectAnimator.ofFloat(coverCard, View.ROTATION, 0f, 360f).apply {
                    duration = 14_000
                    repeatCount = android.animation.ValueAnimator.INFINITE
                    interpolator = android.view.animation.LinearInterpolator()
                }
            }
            "minimal" -> {
                coverCard.cardElevation = 0f
            }
        }
    }

    private fun updateSpin(playing: Boolean) {
        val a = spin ?: return
        if (playing && !showLyrics) {
            if (!a.isStarted) a.start() else if (a.isPaused) a.resume()
        } else if (a.isRunning) a.pause()
    }

    private fun currentChapter(chapters: List<Pair<Long, String>>): Pair<Long, String>? {
        if (chapters.isEmpty()) return null
        val pos = player.currentPosition
        return chapters.lastOrNull { it.first <= pos }
    }

    private fun chaptersDialog() {
        val chapters = Playback.currentInfo()?.chapters.orEmpty()
        if (chapters.isEmpty()) return
        val cur = currentChapter(chapters)
        val labels = chapters.map { (ms, t) -> (if (cur?.first == ms) "▶ " else "") + fmt(ms) + "  ·  " + t }.toTypedArray()
        com.google.android.material.dialog.MaterialAlertDialogBuilder(this)
            .setTitle("Chapitres")
            .setItems(labels) { _, i -> player.seekTo(chapters[i].first); refresh() }
            .setNegativeButton("Fermer", null)
            .show()
    }


    /** Petite glissade de la pochette dans le sens du geste, puis titre suivant / précédent. */
    private fun swipeSkip(dir: Int) {
        val art = findViewById<View>(R.id.coverCard)
        val d = resources.displayMetrics.density
        art?.animate()?.translationX(-dir * 60 * d)?.alpha(0.3f)?.setDuration(120)?.withEndAction {
            art.translationX = dir * 60 * d
            art.animate().translationX(0f).alpha(1f).setDuration(180).start()
        }?.start()
        if (dir > 0) Playback.skipNext() else Playback.skipPrevious()
    }

    // ——— Glisser vers le bas : tout l'écran suit le doigt, rétrécit et s'arrondit ; lâché assez bas, il se ferme ———
    private var pullY0 = 0f
    private var pullX0 = 0f
    private var pulling = false
    private var sliding = false
    private var slideFromCover = false
    private var pullBlocked = false
    private var pullVt: android.view.VelocityTracker? = null
    private var madeTranslucent = false

    private fun inView(id: Int, ev: MotionEvent): Boolean {
        val v = findViewById<View>(id) ?: return false
        if (!v.isShown) return false
        val r = android.graphics.Rect(); v.getGlobalVisibleRect(r)
        return r.contains(ev.rawX.toInt(), ev.rawY.toInt())
    }

    private fun pullApply(dy: Float) {
        val h = root.height.coerceAtLeast(1).toFloat()
        val t = (dy * 0.92f).coerceAtLeast(0f)
        val p = (t / h).coerceIn(0f, 1f)
        root.translationY = t
        val sc = 1f - 0.1f * p
        root.pivotY = 0f
        root.scaleX = sc; root.scaleY = sc
        pullRadius = 34 * resources.displayMetrics.density * (p * 4f).coerceAtMost(1f)
        root.invalidateOutline()
    }

    private var pullRadius = 0f

    private fun pullEnd(close: Boolean) {
        val h = root.height.toFloat()
        if (close) {
            root.animate().translationY(h).scaleX(0.86f).scaleY(0.86f).alpha(0.6f).setDuration(200)
                .setInterpolator(android.view.animation.AccelerateInterpolator()).withEndAction {
                    closeQuiet = true
                    finish()
                }.start()
        } else {
            val a = android.animation.ValueAnimator.ofFloat(root.translationY, 0f)
            a.duration = 420
            a.interpolator = android.view.animation.OvershootInterpolator(1.2f)
            a.addUpdateListener { pullApply((it.animatedValue as Float) / 0.92f) }
            a.addListener(object : android.animation.AnimatorListenerAdapter() {
                override fun onAnimationEnd(x: android.animation.Animator) {
                    pullApply(0f)
                    root.clipToOutline = false
                }
            })
            a.start()
        }
    }

    private var closeQuiet = false

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        val d = resources.displayMetrics.density
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                pullY0 = ev.rawY; pullX0 = ev.rawX; pulling = false
                // Pas depuis la barre de progression, ni quand les paroles ne sont pas tout en haut
                val lyr = findViewById<View>(R.id.lyricsScroll)
                pullBlocked = inView(R.id.seek, ev) || (lyr != null && lyr.isShown && lyr.canScrollVertically(-1))
                slideFromCover = inView(R.id.coverCard, ev)
                pullVt?.recycle(); pullVt = android.view.VelocityTracker.obtain()
            }
        }
        MotionEvent.obtain(ev).let { m -> m.setLocation(ev.rawX, ev.rawY); pullVt?.addMovement(m); m.recycle() }
        val dy = ev.rawY - pullY0
        val dx = ev.rawX - pullX0
        if (!pulling && !pullBlocked && ev.actionMasked == MotionEvent.ACTION_MOVE && ring?.isDragging != true &&
            dy > 14 * d && dy > Math.abs(dx) * 1.6f) {
            pulling = true
            // On annule le toucher en cours pour les boutons dessous
            val c = MotionEvent.obtain(ev).apply { action = MotionEvent.ACTION_CANCEL }
            super.dispatchTouchEvent(c); c.recycle()
            // L'écran principal apparaît derrière (Android 11 et plus)
            if (!madeTranslucent && android.os.Build.VERSION.SDK_INT >= 30) {
                madeTranslucent = runCatching { setTranslucent(true) }.getOrDefault(false)
                if (madeTranslucent) window.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(Color.TRANSPARENT))
            }
            root.outlineProvider = object : android.view.ViewOutlineProvider() {
                override fun getOutline(v: View, o: android.graphics.Outline) { o.setRoundRect(0, 0, v.width, v.height, pullRadius) }
            }
            root.clipToOutline = true
            pullY0 = ev.rawY - 1f
        }
        // Gauche / droite sur la pochette : elle suit le doigt, lâchée assez loin → titre suivant / précédent
        if (!pulling && !sliding && !pullBlocked && ev.actionMasked == MotionEvent.ACTION_MOVE && ring?.isDragging != true &&
            Math.abs(dx) > 14 * d && Math.abs(dx) > Math.abs(dy) * 1.5f && slideFromCover) {
            sliding = true
            val c = MotionEvent.obtain(ev).apply { action = MotionEvent.ACTION_CANCEL }
            super.dispatchTouchEvent(c); c.recycle()
            pullX0 = ev.rawX - dx
        }
        if (sliding) {
            val w = coverCard.width.coerceAtLeast(1).toFloat()
            when (ev.actionMasked) {
                MotionEvent.ACTION_MOVE -> {
                    val t = dx * (1f - 0.2f * (Math.abs(dx) / w).coerceAtMost(1f))
                    val p = (Math.abs(t) / w).coerceAtMost(1f)
                    coverCard.translationX = t
                    coverCard.alpha = 1f - 0.5f * p
                    ring?.alpha = 1f - p * 2f
                    val sc = 1f - 0.08f * p
                    coverCard.scaleX = sc; coverCard.scaleY = sc
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    pullVt?.computeCurrentVelocity(1000)
                    val vx = pullVt?.xVelocity ?: 0f
                    pullVt?.recycle(); pullVt = null
                    sliding = false
                    val go = ev.actionMasked == MotionEvent.ACTION_UP &&
                        (Math.abs(dx) > w * 0.28f || (Math.abs(vx) > 900 * d && vx * dx > 0 && Math.abs(dx) > 30 * d))
                    if (go) {
                        val dir = if (dx < 0) -1f else 1f
                        coverCard.performHapticFeedback(android.view.HapticFeedbackConstants.CONTEXT_CLICK)
                        coverCard.animate().translationX(dir * w * 1.1f).alpha(0f).scaleX(0.85f).scaleY(0.85f).setDuration(160)
                            .setInterpolator(android.view.animation.AccelerateInterpolator()).withEndAction {
                                if (dir < 0) Playback.skipNext() else Playback.skipPrevious()
                                coverCard.translationX = -dir * w * 0.6f
                                coverCard.animate().translationX(0f).alpha(1f).scaleX(1f).scaleY(1f).setDuration(360)
                                    .setInterpolator(android.view.animation.OvershootInterpolator(1.3f)).start()
                                ring?.animate()?.alpha(1f)?.setDuration(300)?.setStartDelay(200)?.start()
                            }.start()
                    } else {
                        coverCard.animate().translationX(0f).alpha(1f).scaleX(1f).scaleY(1f).setDuration(380)
                            .setInterpolator(android.view.animation.OvershootInterpolator(2f)).start()
                        ring?.animate()?.alpha(1f)?.setDuration(200)?.start()
                    }
                }
            }
            return true
        }
        if (pulling) {
            when (ev.actionMasked) {
                MotionEvent.ACTION_MOVE -> pullApply(ev.rawY - pullY0)
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    pullVt?.computeCurrentVelocity(1000)
                    val vy = pullVt?.yVelocity ?: 0f
                    pullVt?.recycle(); pullVt = null
                    pulling = false
                    val far = root.translationY > root.height * 0.22f
                    val quick = vy > 1100 * d && root.translationY > 30 * d
                    pullEnd(ev.actionMasked == MotionEvent.ACTION_UP && (far || quick) && vy > -300 * d)
                }
            }
            return true
        }
        swipeDown.onTouchEvent(ev)
        return super.dispatchTouchEvent(ev)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        Ui.applyTheme(this)
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_now_playing)
        slideIn()
        Ui.styleSystemBars(this, 0xFF0C0C0C.toInt(), darkBackground = true)
        player = PlayerHolder.get(this)

        root = findViewById(R.id.root)
        cover = findViewById(R.id.cover)
        coverCard = findViewById(R.id.coverCard)
        title = findViewById(R.id.title)
        artist = findViewById(R.id.artist)
        like = findViewById(R.id.like)
        seek = findViewById(R.id.seek)
        pos = findViewById(R.id.pos)
        dur = findViewById(R.id.dur)
        play = findViewById(R.id.play)
        // Ondes autour du bouton lecture, dessinées derrière la rangée des commandes
        findViewById<View>(R.id.playCard).let { pc ->
            halo = Motion.Halo(pc)
            (pc.parent as? android.view.ViewGroup)?.let { row ->
                row.background = halo
                row.clipChildren = false
                (row.parent as? android.view.ViewGroup)?.clipChildren = false
            }
        }
        shuffle = findViewById(R.id.shuffle)
        repeat = findViewById(R.id.repeat)
        lyricsScroll = findViewById(R.id.lyricsScroll)
        lyricsBox = findViewById(R.id.lyricsBox)
        lyricsBtn = findViewById(R.id.lyricsBtn)
        timerBtn = findViewById(R.id.timerBtn)
        Ui.applyFont(root)
        title.isSelected = true // défilement des titres longs
        Ui.title(title, 700)

        // Pochette carrée, la plus grande possible
        val frame = coverCard.parent as FrameLayout
        frame.addOnLayoutChangeListener { v, _, _, _, _, _, _, _, _ ->
            val full = minOf(v.width - v.paddingLeft - v.paddingRight, v.height - v.paddingTop - v.paddingBottom)
            val size = when (Settings.npStyle) {
                "minimal" -> (full * 0.78f).toInt()
                "vinyl" -> (full * 0.94f).toInt()
                else -> full
            }
            val lp = coverCard.layoutParams as FrameLayout.LayoutParams
            if (size > 0 && lp.width != size) {
                lp.width = size
                lp.height = size
                coverCard.layoutParams = lp
                v.post { applyCoverStyle(size) }
            }
        }

        // Anneau de progression autour de la pochette, qu'on fait glisser pour avancer
        ring = CoverRing(this, coverCard).also { r ->
            frame.addView(r, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
            // Au-dessus de l'ombre de la pochette (sinon la carte surélevée le recouvre)
            r.translationZ = 40 * resources.displayMetrics.density
            r.outlineProvider = null
            r.onDrag = { p ->
                val d = if (Caster.isCasting) Caster.duration() else player.duration
                dragging = p != null
                if (p != null && d > 0) { pos.text = fmt((d * p).toLong()); seek.progress = (p * 1000).toInt() }
            }
            r.onSeek = { p ->
                val d = if (Caster.isCasting) Caster.duration() else player.duration
                if (d > 0) { val to = (d * p).toLong(); if (Caster.isCasting) Caster.seekTo(to) else player.seekTo(to) }
            }
        }
        // Appui long sur lecture : minuteur de mise en veille
        findViewById<View>(R.id.playCard).setOnLongClickListener { v ->
            v.performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS)
            sleepDialog(); true
        }

        findViewById<View>(R.id.close).setOnClickListener { finish() }
        try {
            com.google.android.gms.cast.framework.CastButtonFactory.setUpMediaRouteButton(
                applicationContext, findViewById(R.id.castBtn)
            )
        } catch (_: Throwable) {
            findViewById<View>(R.id.castBtn).isVisible = false
        }
        // On garde aussi la mise à jour de l'écran principal
        prevCast = Caster.listener
        Caster.listener = {
            prevCast?.invoke()
            runOnUiThread { refresh() }
        }
        findViewById<View>(R.id.playCard).setOnClickListener {
            if (Caster.isCasting) Caster.togglePlayback()
            else if (player.isPlaying) player.pause() else {
                if (player.playbackState == Player.STATE_ENDED) player.seekTo(0)
                player.play()
            }
        }
        findViewById<View>(R.id.next).setOnClickListener {
            if (Caster.isCasting) Caster.next()
            else if (Music.active) Music.next() else if (player.hasNextMediaItem()) player.seekToNextMediaItem() else player.seekForward()
        }
        findViewById<View>(R.id.prev).setOnClickListener {
            if (Caster.isCasting) Caster.previous()
            else if (Music.active) Music.previous() else player.seekToPrevious()
        }
        // −15 / +15 s (podcasts, vidéos : à la place d'aléatoire / répéter)
        findViewById<View>(R.id.back15).setOnClickListener { jump(-15_000) }
        findViewById<View>(R.id.fwd15).setOnClickListener { jump(15_000) }
        holdToRepeat(findViewById(R.id.back15), -1)
        holdToRepeat(findViewById(R.id.fwd15), 1)
        // Toucher la durée : temps restant ↔ durée totale
        dur.setOnClickListener {
            showRemaining = !showRemaining
            it.performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK)
            Fx.pop(it, 0.8f)
            updateProgress()
        }
        shuffle.setOnClickListener { Music.toggleShuffle(); refresh() }
        repeat.setOnClickListener { Music.cycleRepeat(); refresh() }
        like.setOnClickListener {
            val t = currentTrack() ?: return@setOnClickListener
            val liked = Store.toggleLike(t)
            Toast.makeText(this, if (liked) "Ajouté aux titres likés" else "Retiré des titres likés", Toast.LENGTH_SHORT).show()
            refresh()
            // Cœur qui rebondit, et une gerbe d'étincelles quand on aime
            Fx.pop(like, if (liked) 0.5f else 0.8f)
            if (liked) Fx.burst(like, 0xFFFF5277.toInt())
        }
        findViewById<View>(R.id.dislike).setOnClickListener { v ->
            val t = currentTrack() ?: return@setOnClickListener
            Fx.pop(v, 0.7f)
            Dislike.ask(this, t) { refresh() }
        }
        findViewById<View>(R.id.addBtn).setOnClickListener { currentTrack()?.let { addToPlaylist(this, it) } }
        findViewById<View>(R.id.queue).setOnClickListener { showQueue() }
        findViewById<View>(R.id.shareBtn).setOnClickListener { shareCard() }
        timerBtn.setOnClickListener { sleepDialog() }
        findViewById<View>(R.id.volumeBtn).setOnClickListener { VolumeBoost.show(this) }
        findViewById<View>(R.id.speedBtn).setOnClickListener { v -> SpeedUi.menu(v, player) { updateSpeed() } }
        updateSpeed()
        lyricsBtn.setOnClickListener {
            showLyrics = !showLyrics
            refresh()
        }
        findViewById<View>(R.id.chaptersBtn).setOnClickListener { chaptersDialog() }
        seek.max = 1000
        seek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(s: SeekBar, p: Int, fromUser: Boolean) {
                if (fromUser && player.duration > 0) {
                    val at = player.duration * p / 1000
                    pos.text = fmt(at)
                    if (showRemaining) dur.text = "−" + fmt((player.duration - at).coerceAtLeast(0))
                    // Petit déclic en passant un chapitre
                    val chapters = Playback.currentInfo()?.chapters.orEmpty()
                    val idx = chapters.indexOfLast { it.first <= at }
                    if (idx != seekChapter) { if (seekChapter != -2) s.performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK); seekChapter = idx }
                }
            }
            override fun onStartTrackingTouch(s: SeekBar) { dragging = true; seekChapter = -2 }
            override fun onStopTrackingTouch(s: SeekBar) {
                dragging = false
                val d = if (Caster.isCasting) Caster.duration() else player.duration
                if (d > 0) {
                    if (Caster.isCasting) Caster.seekTo(d * s.progress / 1000) else player.seekTo(d * s.progress / 1000)
                }
            }
        })
        player.addListener(listener)
        refresh()
    }

    // ——— Pochette qui s'incline légèrement quand on bouge le téléphone (effet de relief) ———
    private var tiltX = 0f
    private var tiltY = 0f
    private var baseX = Float.NaN
    private var baseY = 0f
    private val tiltListener = object : android.hardware.SensorEventListener {
        override fun onSensorChanged(e: android.hardware.SensorEvent) {
            val gx = e.values[0]; val gy = e.values[1]
            if (baseX.isNaN()) { baseX = gx; baseY = gy }
            // La position de repos suit lentement la façon dont on tient le téléphone
            baseX += (gx - baseX) * 0.01f; baseY += (gy - baseY) * 0.01f
            val tx = ((gx - baseX) * 2.2f).coerceIn(-7f, 7f)
            val ty = ((gy - baseY) * 2.2f).coerceIn(-7f, 7f)
            tiltX += (tx - tiltX) * 0.18f; tiltY += (ty - tiltY) * 0.18f
            if (!coverCard.isShown) return
            coverCard.rotationY = -tiltX
            coverCard.rotationX = tiltY
        }
        override fun onAccuracyChanged(s: android.hardware.Sensor?, a: Int) {}
    }

    private fun tilt(on: Boolean) {
        val sm = getSystemService(SENSOR_SERVICE) as? android.hardware.SensorManager ?: return
        sm.unregisterListener(tiltListener)
        if (on && Settings.moving) {
            val g = sm.getDefaultSensor(android.hardware.Sensor.TYPE_GRAVITY) ?: return
            baseX = Float.NaN
            coverCard.cameraDistance = 9000 * resources.displayMetrics.density
            sm.registerListener(tiltListener, g, android.hardware.SensorManager.SENSOR_DELAY_GAME)
        } else {
            coverCard.animate().rotationX(0f).rotationY(0f).setDuration(200).start()
        }
    }

    override fun onResume() {
        super.onResume()
        tilt(true)
        resumed = true
        ui.post(tick)
        refresh()
    }

    override fun onPause() {
        super.onPause()
        tilt(false)
        resumed = false
        ui.removeCallbacks(tick)
        updateLoop(false)
    }

    override fun onDestroy() {
        spin?.cancel()
        looping = false
        Gain.meter = false
        android.view.Choreographer.getInstance().removeFrameCallback(frame)
        Caster.listener = prevCast
        player.removeListener(listener)
        super.onDestroy()
    }

    private fun fmt(ms: Long) = Yt.formatDuration(ms / 1000).ifEmpty { "0:00" }

    /** Le titre en cours, quelle que soit son origine (musique, vidéo, fichier). */
    /**
     * Sous le titre : l'artiste (ou la chaîne, ou le podcast) et l'album, à toucher pour les ouvrir
     * dans l'appli.
     */
    private fun bindSource(m: androidx.media3.common.MediaMetadata) {
        val albumView = findViewById<TextView>(R.id.album)
        val t = Music.current
        val vid = PlayerHolder.current
        val mediaId = player.currentMediaItem?.mediaId.orEmpty()
        val ep = if (t == null && vid == null) Store.recentEpisodes().firstOrNull { Pod.mediaId(it) == mediaId } else null
        when {
            t != null && !t.local -> {
                val name = t.artist ?: m.artist?.toString()
                val url = t.artistUrl ?: Music.artistUrlOf[t.url]
                artist.text = name.orEmpty()
                artist.setOnClickListener { if (name != null) openInApp("artist", url, name, null) }
                val alb = t.album ?: Music.albumOf[t.url]
                albumView.isVisible = alb != null
                albumView.text = alb?.let { "Album · $it" }
                albumView.setOnClickListener { if (alb != null) openInApp("album", null, alb, name) }
            }
            vid != null -> {
                artist.text = vid.uploader ?: m.artist?.toString().orEmpty()
                artist.setOnClickListener { vid.uploaderUrl?.let { openInApp("channel", it, vid.uploader ?: "Chaîne", null) } }
                albumView.isVisible = false
            }
            ep != null -> {
                artist.text = ep.podcastTitle
                artist.setOnClickListener { openInApp("podcast", ep.feedUrl, ep.podcastTitle, ep.podcastArt) }
                albumView.isVisible = false
            }
            else -> {
                artist.text = listOfNotNull(m.artist?.toString(), m.albumTitle?.toString()).joinToString(" · ")
                artist.setOnClickListener(null)
                artist.isClickable = false
                albumView.isVisible = false
            }
        }
    }

    private fun openInApp(kind: String, url: String?, name: String, extra: String?) {
        startActivity(
            Intent(this, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                .putExtra("openKind", kind).putExtra("openUrl", url).putExtra("openName", name).putExtra("openExtra", extra)
        )
        finish()
    }

    /** Carte image du titre en cours, à envoyer (pochette, titre, artiste, lien). */
    private fun shareCard() {
        val t = currentTrack() ?: return
        val m = player.mediaMetadata
        val sub = listOfNotNull(t.artist ?: m.artist?.toString(), (t.album ?: Music.albumOf[t.url])?.takeIf { Music.current != null })
            .joinToString(" · ").ifEmpty { null }
        val link = t.url.takeIf { it.startsWith("http") }
        ShareCard.share(this, t.title, sub, t.thumb ?: m.artworkUri?.toString(), link)
    }

    private fun currentTrack(): Track? {
        Music.current?.let { return it }
        PlayerHolder.current?.let { return Track(it.url, it.title, it.uploader, it.uploaderUrl, it.thumb, it.duration) }
        val item = player.currentMediaItem ?: return null
        val m = player.mediaMetadata
        val uri = item.localConfiguration?.uri?.toString() ?: item.mediaId
        return Track(uri, m.title?.toString() ?: "Titre", m.artist?.toString(), null, m.artworkUri?.toString(),
            (player.duration / 1000).coerceAtLeast(0))
    }

    /** Appui maintenu sur −15 / +15 : on continue d'avancer, de plus en plus vite (15 s, puis 30 s, puis 60 s). */
    @android.annotation.SuppressLint("ClickableViewAccessibility")
    private fun holdToRepeat(v: View, dir: Int) {
        var steps = 0
        val r = object : Runnable {
            override fun run() {
                steps++
                val amount = when { steps > 12 -> 60_000L; steps > 5 -> 30_000L; else -> 15_000L }
                jump(dir * amount)
                v.performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK)
                Fx.pop(v, 0.82f)
                ui.postDelayed(this, if (steps > 5) 180 else 260)
            }
        }
        v.setOnLongClickListener { steps = 0; ui.post(r); true }
        v.setOnTouchListener { _, e ->
            if (e.actionMasked == MotionEvent.ACTION_UP || e.actionMasked == MotionEvent.ACTION_CANCEL) ui.removeCallbacks(r)
            false
        }
    }

    private fun jump(deltaMs: Long) {
        if (Caster.isCasting) {
            Caster.seekBy(deltaMs)
        } else {
            val d = player.duration
            var to = (player.currentPosition + deltaMs).coerceAtLeast(0)
            if (d > 0) to = to.coerceAtMost(d - 1000)
            player.seekTo(to)
        }
        refresh()
    }

    private fun refresh() {
        if (player.mediaItemCount == 0) {
            finish()
            return
        }
        val m = player.mediaMetadata
        title.text = m.title
        bindSource(m)
        val playing = if (Caster.isCasting) Caster.isPlaying
        else player.isPlaying || (player.playWhenReady && player.playbackState == Player.STATE_BUFFERING)
        Fx.swapIcon(play, if (playing) R.drawable.ic_pause else R.drawable.ic_play)
        updateSpin(playing)
        halo?.setPlaying(playing && Settings.moving)
        seek.playing = playing
        seek.wavy = Settings.moving
        ambient.still = !Settings.moving
        updateLoop(playing)
        val t = currentTrack()
        like.setImageResource(if (t != null && Store.isLiked(t.url)) R.drawable.ic_heart else R.drawable.ic_heart_outline)
        // « Je n'aime pas » : musique seulement (titres en ligne)
        findViewById<View>(R.id.dislike).isVisible = Music.active && t != null && !t.local
        shuffle.isVisible = Music.active
        repeat.isVisible = Music.active
        findViewById<View>(R.id.back15).isVisible = !Music.active
        findViewById<View>(R.id.fwd15).isVisible = !Music.active
        shuffle.alpha = if (Music.shuffle) 1f else 0.45f
        repeat.alpha = if (Music.repeat != Music.Repeat.OFF) 1f else 0.45f
        repeat.setImageResource(if (Music.repeat == Music.Repeat.ONE) R.drawable.ic_repeat_one else R.drawable.ic_repeat)
        findViewById<TextView>(R.id.context).text = if (Caster.isCasting) "Diffusion sur ${Caster.deviceName ?: "l'enceinte"}" else if (Music.active && Music.radio) "Radio · sans fin" else if (Music.active) "Musique · ${Music.index + 1} / ${Music.tracks.size}" else "Lecture en cours"
        timerBtn.text = Playback.sleepLabel() ?: "Minuteur"
        SleepRing.sync(findViewById(R.id.playCard), 0xFF1A1A1A.toInt())

        // Pochette et couleurs
        val art = m.artworkUri?.toString()
        if (art != artFor) {
            val first = artFor == null
            artFor = art
            if (first || !Settings.moving) Thumbs.loadHi(cover, art, R.drawable.ic_music)
            else {
                // Changement de titre : la pochette s'efface puis revient en douceur
                cover.animate().alpha(0f).setDuration(140).withEndAction {
                    Thumbs.loadHi(cover, art, R.drawable.ic_music)
                    cover.scaleX = 0.94f; cover.scaleY = 0.94f
                    cover.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(320)
                        .setInterpolator(android.view.animation.DecelerateInterpolator()).start()
                }.start()
                title.alpha = 0f; title.animate().alpha(1f).setDuration(360).start()
                artist.alpha = 0f; artist.animate().alpha(1f).setDuration(360).setStartDelay(60).start()
            }
            Thumbs.get(this, art) { bmp ->
                if (art != artFor) return@get
                val pal = bmp?.let { runCatching { Palette.from(it).generate() }.getOrNull() }
                val base = pal?.let { p -> p.getDarkVibrantColor(p.getDarkMutedColor(p.getMutedColor(0xFF303030.toInt()))) } ?: 0xFF303030.toInt()
                val bottom = blend(base, Color.BLACK, 0.75f)
                val blobs = if (pal == null) intArrayOf(0xFF3A3A5A.toInt(), 0xFF5A3A4A.toInt(), 0xFF2A4A4A.toInt())
                else intArrayOf(
                    pal.getVibrantColor(pal.getLightVibrantColor(base)),
                    pal.getMutedColor(pal.getLightMutedColor(base)),
                    pal.getDominantColor(base)
                )
                queueTint = base
                halo?.color = blend(blobs[0], Color.WHITE, 0.35f)
                // Barre de lecture et anneau aux couleurs de la pochette
                val accent = pal?.let { p -> p.getLightVibrantColor(p.getVibrantColor(p.getLightMutedColor(Color.WHITE))) } ?: Color.WHITE
                val acc = blend(accent, Color.WHITE, 0.15f)
                seek.setColor(acc)
                ring?.color = acc
                ambient.set(if (Settings.npBlur) bmp else null, base, bottom, blobs)
                if (root.background !== ambient) root.background = ambient
                // Halo coloré sous la pochette (Android 9 et plus)
                if (android.os.Build.VERSION.SDK_INT >= 28) {
                    coverCard.outlineSpotShadowColor = blobs[0]
                    coverCard.outlineAmbientShadowColor = blobs[0]
                }
                // Barres du téléphone assorties au dégradé
                @Suppress("DEPRECATION")
                window.statusBarColor = base
                @Suppress("DEPRECATION")
                window.navigationBarColor = bottom
            }
        }

        // Paroles
        val key = (t?.title ?: "") + "|" + (t?.artist ?: "")
        if (showLyrics && key != lyricsFor) loadLyrics(key, t)
        coverCard.isVisible = !showLyrics
        ring?.isVisible = !showLyrics
        lyricsScroll.isVisible = showLyrics
        lyricsBtn.alpha = if (showLyrics) 1f else 0.7f
        // Chapitres (podcasts, vidéos) : bouton dédié, et le chapitre en cours en haut de l'écran
        val chapters = Playback.currentInfo()?.chapters.orEmpty()
        findViewById<View>(R.id.chaptersBtn).isVisible = chapters.isNotEmpty() && !Music.active
        lyricsBtn.isVisible = Music.active || chapters.isEmpty()
        currentChapter(chapters)?.let { findViewById<TextView>(R.id.context).text = it.second }
        updateProgress()
    }

    private fun blend(a: Int, b: Int, f: Float): Int {
        fun ch(x: Int, y: Int) = (x + (y - x) * f).toInt()
        return Color.rgb(ch(Color.red(a), Color.red(b)), ch(Color.green(a), Color.green(b)), ch(Color.blue(a), Color.blue(b)))
    }

    private fun updateSpeed() {
        SpeedUi.style(findViewById(R.id.speedBtn), player.playbackParameters.speed, Color.WHITE)
    }

    // ——— Pastille « À suivre » : apparaît dans les dernières secondes, un appui passe au suivant ———
    private var nextPill: LinearLayout? = null
    private var nextPillKey: String? = null
    private var nextPillOn = false

    private fun upNextInfo(): Triple<String, String?, String?>? {
        Music.upNext()?.let { return Triple(it.title, it.artist, it.thumb) }
        if (Music.active) return null
        if (player.hasNextMediaItem()) {
            val m = player.getMediaItemAt(player.nextMediaItemIndex).mediaMetadata
            val t = m.title?.toString() ?: return null
            return Triple(t, m.artist?.toString(), m.artworkUri?.toString())
        }
        return null
    }

    private fun updateNextPill(d: Long, p: Long) {
        val d0 = resources.displayMetrics.density
        val left = d - p
        val info = if (!Caster.isCasting && !showLyrics && d > 45_000 && left in 1..18_000) upNextInfo() else null
        val on = info != null
        if (on && nextPill == null) {
            val frame = coverCard.parent as FrameLayout
            val pill = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = android.view.Gravity.CENTER_VERTICAL
                setPadding((6 * d0).toInt(), (6 * d0).toInt(), (16 * d0).toInt(), (6 * d0).toInt())
                background = android.graphics.drawable.GradientDrawable().apply { cornerRadius = 100 * d0; setColor(0xE6141414.toInt()) }
                translationZ = 60 * d0
                alpha = 0f
                visibility = View.GONE
                val img = ImageView(context).apply {
                    scaleType = ImageView.ScaleType.CENTER_CROP
                    outlineProvider = object : android.view.ViewOutlineProvider() {
                        override fun getOutline(v: View, o: android.graphics.Outline) { o.setOval(0, 0, v.width, v.height) }
                    }
                    clipToOutline = true
                    tag = "img"
                }
                addView(img, LinearLayout.LayoutParams((30 * d0).toInt(), (30 * d0).toInt()))
                val tv = TextView(context).apply {
                    setTextColor(Color.WHITE); textSize = 13f; maxLines = 1
                    ellipsize = android.text.TextUtils.TruncateAt.END
                    tag = "txt"
                }
                addView(tv, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { marginStart = (10 * d0).toInt() })
                setOnClickListener {
                    it.performHapticFeedback(android.view.HapticFeedbackConstants.CONTEXT_CLICK)
                    findViewById<View>(R.id.next).performClick()
                }
                contentDescription = "Passer au suivant"
            }
            frame.addView(pill, FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT,
                android.view.Gravity.BOTTOM or android.view.Gravity.CENTER_HORIZONTAL).apply {
                bottomMargin = (10 * d0).toInt(); marginStart = (24 * d0).toInt(); marginEnd = (24 * d0).toInt()
            })
            nextPill = pill
        }
        val pill = nextPill ?: return
        if (info != null) {
            val key = info.first + "|" + info.third
            if (key != nextPillKey) {
                nextPillKey = key
                val tv = pill.findViewWithTag<TextView>("txt")
                val sb = android.text.SpannableStringBuilder("À suivre  ")
                sb.setSpan(android.text.style.ForegroundColorSpan(0x99FFFFFF.toInt()), 0, sb.length, 0)
                val st = sb.length
                sb.append(info.first)
                sb.setSpan(android.text.style.StyleSpan(Typeface.BOLD), st, sb.length, 0)
                info.second?.takeIf { it.isNotBlank() }?.let { sb.append("  ·  ").append(it) }
                tv.text = sb
                val img = pill.findViewWithTag<ImageView>("img")
                img.setImageDrawable(null)
                img.isVisible = info.third != null
                info.third?.let { url -> Thumbs.get(this, url) { bmp -> if (nextPillKey == key) img.setImageBitmap(bmp) } }
            }
        }
        if (on == nextPillOn) return
        nextPillOn = on
        pill.animate().cancel()
        if (on) {
            pill.visibility = View.VISIBLE
            pill.translationY = 24 * d0
            pill.scaleX = 0.9f; pill.scaleY = 0.9f
            pill.animate().alpha(1f).translationY(0f).scaleX(1f).scaleY(1f).setDuration(if (Settings.moving) 420 else 0)
                .setInterpolator(android.view.animation.OvershootInterpolator(1.5f)).start()
        } else {
            pill.animate().alpha(0f).translationY(16 * d0).setDuration(if (Settings.moving) 200 else 0)
                .withEndAction { pill.visibility = View.GONE }.start()
        }
    }

    private fun updateProgress() {
        val d = if (Caster.isCasting) Caster.duration() else player.duration
        val p = if (Caster.isCasting) Caster.position() else player.currentPosition
        updateNextPill(d, p)
        if (d > 0) {
            if (!dragging) {
                seek.progress = (p * 1000 / d).toInt()
                pos.text = fmt(p)
            }
            ring?.progress = p.toFloat() / d
            dur.text = if (showRemaining) "−" + fmt((d - (if (dragging) d * seek.progress / 1000 else p)).coerceAtLeast(0)) else fmt(d)
        }
        // Ligne de paroles en cours
        val synced = lyrics?.synced
        if (showLyrics && synced != null) {
            val line = synced.indexOfLast { it.first <= p }
            if (line != lyricLine) {
                lyricLine = line
                for (i in 0 until lyricsBox.childCount) {
                    val tv = lyricsBox.getChildAt(i) as TextView
                    val on = i == line
                    // Lignes éloignées légèrement floues, la ligne chantée bien nette
                    if (android.os.Build.VERSION.SDK_INT >= 31) {
                        val dist = kotlin.math.abs(i - line).coerceAtMost(4)
                        val r = if (!Settings.moving || on || line < 0) 0f else (0.7f + dist * 0.9f) * resources.displayMetrics.density
                        tv.setRenderEffect(if (r <= 0f) null else android.graphics.RenderEffect.createBlurEffect(r, r, android.graphics.Shader.TileMode.DECAL))
                    }
                    // Ligne chantée : nette et un peu plus grande ; les déjà chantées s'estompent davantage
                    tv.pivotX = 0f
                    tv.animate().alpha(if (on) 1f else if (i < line) 0.3f else 0.5f)
                        .scaleX(if (on) 1.06f else 1f).scaleY(if (on) 1.06f else 1f).setDuration(260).start()
                    tv.setTypeface(tv.typeface, if (on) Typeface.BOLD else Typeface.NORMAL)
                }
                lyricsBox.getChildAt(line.coerceAtLeast(0))?.let { v ->
                    lyricsScroll.smoothScrollTo(0, (v.top - lyricsScroll.height / 3).coerceAtLeast(0))
                }
            }
        }
    }

    private fun loadLyrics(key: String, t: Track?) {
        lyricsFor = key
        lyrics = null
        lyricLine = -1
        lyricsBox.removeAllViews()
        lyricsBox.addView(line("Recherche des paroles…", false))
        lyricsJob?.cancel()
        if (t == null) return
        lyricsJob = lifecycleScope.launch {
            val l = Music.lyrics(t.title, t.artist, (player.duration / 1000).coerceAtLeast(t.duration))
            if (lyricsFor != key) return@launch
            lyrics = l
            lyricsBox.removeAllViews()
            when {
                l == null -> lyricsBox.addView(line("Paroles introuvables pour ce titre.", false))
                l.synced != null -> l.synced.forEach { (ms, text) ->
                    lyricsBox.addView(line(text.ifBlank { "♪" }, true).apply {
                        alpha = 0.45f
                        setOnClickListener { player.seekTo(ms); if (!player.isPlaying) player.play() }
                    })
                }
                else -> lyricsBox.addView(line(l.plain ?: "", false).apply { alpha = 1f })
            }
            Ui.applyFont(lyricsBox)
            updateProgress()
        }
    }

    private fun line(text: String, big: Boolean) = TextView(this).apply {
        this.text = text
        setTextColor(Color.WHITE)
        textSize = if (big) 25f else 17f
        setLineSpacing(0f, 1.15f)
        val d = resources.displayMetrics.density
        setPadding(0, (8 * d).toInt(), 0, (8 * d).toInt())
    }

    /** Couleur de la pochette en cours : fond de la feuille « À suivre ». */
    private var queueTint = 0xFF303030.toInt()

    /**
     * « À suivre » : feuille sombre aux couleurs de la pochette. Le titre en cours en tête,
     * puis les suivants avec leur vignette, l'artiste en dessous et la durée à droite.
     */
    private fun showQueue() {
        val d = resources.displayMetrics.density
        fun dp(x: Float) = (x * d).toInt()
        class Item(val title: String, val sub: String?, val thumb: String?, val dur: Long, val go: (() -> Unit)?,
                   val remove: (() -> Unit)? = null, val toNext: (() -> Unit)? = null)
        val current: Item?
        val items: List<Item>
        if (Music.active) {
            current = Music.tracks.getOrNull(Music.index)?.let { Item(it.title, it.artist, it.thumb, it.duration, null) }
            items = Music.upcoming().take(80).map { (_, t) ->
                Item(t.title, t.artist, t.thumb, t.duration, { Music.indexOfTrack(t).takeIf { it >= 0 }?.let { Music.jumpTo(it) } },
                    remove = { Music.removeUpcoming(t) }, toNext = { Music.moveNext(t) })
            }
        } else {
            current = null
            items = Playback.queue.toList().map { q ->
                Item(q.title, q.artist, q.thumb, 0, null,
                    remove = { Playback.queue.indexOf(q).takeIf { it >= 0 }?.let { Playback.removeFromQueue(it) } },
                    toNext = { Playback.queue.indexOf(q).takeIf { it >= 0 }?.let { Playback.moveToTop(it) } })
            }
        }
        if (items.isEmpty()) {
            Toast.makeText(this, if (Music.active) "Rien après ce titre" else "La file d'attente est vide", Toast.LENGTH_SHORT).show()
            return
        }
        val dlg = com.google.android.material.bottomsheet.BottomSheetDialog(this)
        val bg = blend(queueTint, Color.BLACK, 0.45f)
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(8f), dp(14f), dp(8f), dp(24f))
        }
        val total = items.sumOf { it.dur }
        box.addView(TextView(this).apply {
            text = if (Music.active) "À suivre" else "File d'attente"
            setTextColor(Color.WHITE)
            textSize = 24f
            Ui.title(this, 800)
            setPadding(dp(14f), 0, dp(14f), 0)
        })
        box.addView(TextView(this).apply {
            text = listOfNotNull("${items.size} titre" + if (items.size > 1) "s" else "",
                total.takeIf { it > 0 }?.let { s -> val m = s / 60; if (m >= 60) "${m / 60} h ${"%02d".format(m % 60)}" else "$m min" }).joinToString(" · ")
            setTextColor(0x99FFFFFF.toInt())
            textSize = 13f
            setPadding(dp(14f), dp(2f), dp(14f), dp(10f))
        })
        fun row(it: Item, playing: Boolean, n: Int?): View {
            val r = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = android.view.Gravity.CENTER_VERTICAL
                setPadding(dp(10f), dp(7f), dp(14f), dp(7f))
                val tv = android.util.TypedValue()
                theme.resolveAttribute(android.R.attr.selectableItemBackground, tv, true)
                setBackgroundResource(tv.resourceId)
                if (playing) background = GradientDrawable().apply {
                    cornerRadius = if (Ui.square) 0f else 16 * d
                    setColor(0x1FFFFFFF)
                }
            }
            // Numéro discret, ou barres d'égaliseur pour le titre en cours
            r.addView(TextView(this).apply {
                text = if (playing) "▶" else n?.toString().orEmpty()
                setTextColor(if (playing) Color.WHITE else 0x66FFFFFF)
                textSize = if (playing) 11f else 12f
                gravity = android.view.Gravity.CENTER
            }, LinearLayout.LayoutParams(dp(24f), -2))
            val img = com.google.android.material.imageview.ShapeableImageView(this).apply {
                scaleType = ImageView.ScaleType.CENTER_CROP
                shapeAppearanceModel = shapeAppearanceModel.toBuilder().setAllCornerSizes(if (Ui.square) 0f else 8 * d).build()
                setBackgroundColor(0x22FFFFFF)
            }
            Thumbs.load(img, it.thumb, R.drawable.ic_music)
            r.addView(img, LinearLayout.LayoutParams(dp(46f), dp(46f)).apply { marginStart = dp(4f); marginEnd = dp(12f) })
            val texts = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            texts.addView(TextView(this).apply {
                text = it.title
                setTextColor(Color.WHITE)
                textSize = 15f
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
                Ui.title(this, if (playing) 700 else 500)
            })
            if (!it.sub.isNullOrEmpty()) texts.addView(TextView(this).apply {
                text = it.sub
                setTextColor(0x99FFFFFF.toInt())
                textSize = 12.5f
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
            })
            r.addView(texts, LinearLayout.LayoutParams(0, -2, 1f))
            if (it.dur > 0) r.addView(TextView(this).apply {
                text = Yt.formatDuration(it.dur)
                setTextColor(0x80FFFFFF.toInt())
                textSize = 12f
                setPadding(dp(10f), 0, 0, 0)
            })
            val go = it.go
            if (go != null) r.setOnClickListener { dlg.dismiss(); go() }
            return r
        }
        current?.let {
            box.addView(row(it, true, null))
            box.addView(TextView(this).apply {
                text = "ENSUITE"
                setTextColor(0x80FFFFFF.toInt())
                textSize = 11f
                letterSpacing = 0.12f
                setTypeface(typeface, Typeface.BOLD)
                setPadding(dp(14f), dp(14f), dp(14f), dp(4f))
            })
        }
        items.forEachIndexed { i, it ->
            val v = swipeable(row(it, false, i + 1), it.remove, it.toNext, box)
            box.addView(v)
            if (Settings.moving && i < 12) {
                v.alpha = 0f; v.translationY = dp(10f).toFloat()
                v.animate().alpha(1f).translationY(0f).setStartDelay(25L * i).setDuration(220).start()
            }
        }
        Ui.applyFont(box)
        dlg.setContentView(androidx.core.widget.NestedScrollView(this).apply { addView(box) })
        // Fond de la feuille : la couleur de la pochette, assombrie, coins arrondis en haut
        dlg.setOnShowListener {
            dlg.findViewById<View>(com.google.android.material.R.id.design_bottom_sheet)?.background = GradientDrawable().apply {
                val r = if (Ui.square) 0f else 28 * d
                cornerRadii = floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f)
                setColor(bg)
            }
        }
        dlg.show()
    }

    /**
     * Ligne de la file qu'on fait glisser : vers la gauche « Retirer », vers la droite « Ensuite ».
     * La ligne suit le doigt ; lâchée assez loin, elle part et la liste se resserre.
     */
    @android.annotation.SuppressLint("ClickableViewAccessibility")
    private fun swipeable(row: View, remove: (() -> Unit)?, toNext: (() -> Unit)?, box: LinearLayout): View {
        if (remove == null && toNext == null) return row
        val d = resources.displayMetrics.density
        val wrap = FrameLayout(this)
        fun label(text: String, start: Boolean, color: Int) = TextView(this).apply {
            this.text = text
            setTextColor(color); textSize = 13f
            setTypeface(typeface, Typeface.BOLD)
            gravity = android.view.Gravity.CENTER_VERTICAL or if (start) android.view.Gravity.START else android.view.Gravity.END
            setPadding((22 * d).toInt(), 0, (22 * d).toInt(), 0)
            alpha = 0f
        }
        val left = label("▶  Ensuite", true, 0xFF8FE3A8.toInt())
        val right = label("Retirer  ✕", false, 0xFFFF8A80.toInt())
        wrap.addView(left, FrameLayout.LayoutParams(-1, -1))
        wrap.addView(right, FrameLayout.LayoutParams(-1, -1))
        wrap.addView(row)
        row.isClickable = true // pour recevoir tout le geste, même sans action au toucher
        val slop = android.view.ViewConfiguration.get(this).scaledTouchSlop * 1.3f
        var x0 = 0f; var y0 = 0f; var on = false
        row.setOnTouchListener { v, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> { x0 = e.rawX; y0 = e.rawY; on = false }
                MotionEvent.ACTION_MOVE -> {
                    val dx = e.rawX - x0; val dy = e.rawY - y0
                    if (!on && Math.abs(dx) > slop && Math.abs(dx) > Math.abs(dy) * 1.4f &&
                        ((dx < 0 && remove != null) || (dx > 0 && toNext != null))) {
                        on = true
                        v.parent?.requestDisallowInterceptTouchEvent(true)
                        val c = MotionEvent.obtain(e).apply { action = MotionEvent.ACTION_CANCEL }
                        v.onTouchEvent(c); c.recycle()
                        x0 = e.rawX - dx
                    }
                    if (on) {
                        var t = e.rawX - x0
                        if (t < 0 && remove == null) t = 0f
                        if (t > 0 && toNext == null) t = 0f
                        v.translationX = t
                        val p = (Math.abs(t) / (v.width * 0.35f)).coerceAtMost(1f)
                        left.alpha = if (t > 0) p else 0f
                        right.alpha = if (t < 0) p else 0f
                        v.alpha = 1f - 0.4f * p
                    }
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> if (on) {
                    on = false
                    val t = v.translationX
                    val go = e.actionMasked == MotionEvent.ACTION_UP && Math.abs(t) > v.width * 0.35f
                    if (go && t < 0) {
                        v.performHapticFeedback(android.view.HapticFeedbackConstants.CONTEXT_CLICK)
                        v.animate().translationX(-v.width.toFloat()).alpha(0f).setDuration(160).withEndAction {
                            remove?.invoke()
                            // La liste se resserre
                            val h = wrap.height
                            val a = android.animation.ValueAnimator.ofInt(h, 0)
                            a.duration = 220
                            a.addUpdateListener { wrap.layoutParams = wrap.layoutParams.apply { height = it.animatedValue as Int } }
                            a.addListener(object : android.animation.AnimatorListenerAdapter() {
                                override fun onAnimationEnd(x: android.animation.Animator) { box.removeView(wrap) }
                            })
                            a.start()
                        }.start()
                    } else if (go && t > 0) {
                        v.performHapticFeedback(android.view.HapticFeedbackConstants.CONTEXT_CLICK)
                        toNext?.invoke()
                        // Elle remonte juste sous « Ensuite »
                        v.animate().translationX(0f).alpha(1f).setDuration(220).withEndAction {
                            val at = box.indexOfChild(wrap)
                            val first = (0 until box.childCount).firstOrNull { box.getChildAt(it) is FrameLayout } ?: at
                            if (at > first) {
                                box.removeView(wrap); box.addView(wrap, first)
                                wrap.alpha = 0f; wrap.translationY = -12 * d
                                wrap.animate().alpha(1f).translationY(0f).setDuration(260).start()
                            }
                        }.start()
                        left.animate().alpha(0f).setDuration(200).start()
                    } else {
                        v.animate().translationX(0f).alpha(1f).setDuration(320)
                            .setInterpolator(android.view.animation.OvershootInterpolator(2f)).start()
                        left.animate().alpha(0f).setDuration(200).start()
                        right.animate().alpha(0f).setDuration(200).start()
                    }
                    return@setOnTouchListener true
                }
            }
            on
        }
        return wrap
    }

    private fun sleepDialog() {
        val mins = listOf(10, 15, 30, 45, 60, 90)
        val labels = mins.map { "$it minutes" } + "Fin du titre" + "Désactiver"
        MaterialAlertDialogBuilder(this)
            .setTitle("Minuteur de sommeil")
            .setItems(labels.toTypedArray()) { _, w ->
                when {
                    w < mins.size -> Playback.setSleep(mins[w])
                    w == mins.size -> Playback.setSleepEndOfItem()
                    else -> Playback.cancelSleep()
                }
                refresh()
            }
            .show()
    }

    companion object {
        /** Durée affichée en temps restant (gardé tant que l'appli tourne). */
        var showRemaining = false

        /** Choisir une playlist (ou en créer une) pour y ajouter un titre. */
        fun addToPlaylist(a: Activity, t: Track) {
            val pls = Store.playlists()
            val names = pls.map { "${it.name} (${it.tracks.size})" } + "➕ Nouvelle playlist…"
            MaterialAlertDialogBuilder(a)
                .setTitle("Ajouter à une playlist")
                .setItems(names.toTypedArray()) { _, w ->
                    if (w < pls.size) {
                        Store.addToPlaylist(pls[w].id, t)
                        Toast.makeText(a, "Ajouté à « ${pls[w].name} »", Toast.LENGTH_SHORT).show()
                    } else {
                        askName(a, "Nouvelle playlist", "") { name ->
                            val id = Store.createPlaylist(name)
                            Store.addToPlaylist(id, t)
                            Toast.makeText(a, "Playlist « $name » créée", Toast.LENGTH_SHORT).show()
                        }
                    }
                }
                .show()
        }

        fun askName(a: Activity, title: String, initial: String, done: (String) -> Unit) {
            val d = a.resources.displayMetrics.density
            val input = EditText(a).apply {
                setText(initial)
                hint = "Nom de la playlist"
                inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
                setSingleLine()
            }
            val box = FrameLayout(a).apply {
                setPadding((24 * d).toInt(), (8 * d).toInt(), (24 * d).toInt(), 0)
                addView(input)
            }
            MaterialAlertDialogBuilder(a)
                .setTitle(title)
                .setView(box)
                .setPositiveButton("OK") { _, _ ->
                    input.text.toString().trim().takeIf { it.isNotEmpty() }?.let(done)
                }
                .setNegativeButton("Annuler", null)
                .show()
        }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        refresh()
    }
}

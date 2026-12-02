package fr.lecteur

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.widget.RemoteViews

/** Widget d'écran d'accueil : pochette, titre, et précédent / lecture / suivant. */
class WireWidget : AppWidgetProvider() {

    override fun onUpdate(ctx: Context, mgr: AppWidgetManager, ids: IntArray) = update(ctx)

    override fun onReceive(ctx: Context, intent: Intent) {
        super.onReceive(ctx, intent)
        val p = PlayerHolder.peek()
        when (intent.action) {
            ACTION_PLAY -> when {
                Caster.isCasting -> Caster.togglePlayback()
                p == null || p.mediaItemCount == 0 -> {}
                p.isPlaying -> p.pause()
                else -> p.play()
            }
            ACTION_NEXT -> Playback.skipNext()
            ACTION_PREV -> Playback.skipPrevious()
        }
        update(ctx)
    }

    companion object {
        private const val ACTION_PLAY = "fr.lecteur.widget.PLAY"
        private const val ACTION_NEXT = "fr.lecteur.widget.NEXT"
        private const val ACTION_PREV = "fr.lecteur.widget.PREV"

        private var artFor: String? = null
        private var artBmp: Bitmap? = null

        private fun pending(ctx: Context, action: String, code: Int) = PendingIntent.getBroadcast(
            ctx, code, Intent(ctx, WireWidget::class.java).setAction(action),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        /** Pochette arrondie et réduite (les widgets n'acceptent pas les grosses images). */
        private fun rounded(src: Bitmap, size: Int): Bitmap {
            val scaled = Bitmap.createScaledBitmap(src, size, size, true)
            val out = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
            val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { shader = BitmapShader(scaled, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP) }
            Canvas(out).drawRoundRect(RectF(0f, 0f, size.toFloat(), size.toFloat()), size * 0.18f, size * 0.18f, p)
            return out
        }

        fun update(ctx: Context) {
            val app = ctx.applicationContext
            val mgr = AppWidgetManager.getInstance(app) ?: return
            val ids = try { mgr.getAppWidgetIds(ComponentName(app, WireWidget::class.java)) } catch (_: Exception) { return }
            if (ids.isEmpty()) return
            val p = PlayerHolder.peek()
            val m = p?.mediaMetadata
            val has = p != null && p.mediaItemCount > 0
            val v = RemoteViews(app.packageName, R.layout.widget_player)
            v.setTextViewText(R.id.wTitle, if (has) m?.title ?: "Wire" else "Wire")
            v.setTextViewText(R.id.wSub, if (has) (m?.artist ?: m?.albumTitle ?: "") else "Touchez pour ouvrir")
            v.setImageViewResource(R.id.wPlay, if (p?.isPlaying == true) R.drawable.ic_pause else R.drawable.ic_play)
            val open = PendingIntent.getActivity(
                app, 4, Intent(app, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            // Rien en cours : le bouton lecture ouvre simplement Wire
            v.setOnClickPendingIntent(R.id.wPlay, if (has || Caster.isCasting) pending(app, ACTION_PLAY, 1) else open)
            v.setOnClickPendingIntent(R.id.wNext, pending(app, ACTION_NEXT, 2))
            v.setOnClickPendingIntent(R.id.wPrev, pending(app, ACTION_PREV, 3))
            v.setOnClickPendingIntent(R.id.wRoot, open)
            val art = if (has) m?.artworkUri?.toString() else null
            val bmp = artBmp
            if (art != null && art == artFor && bmp != null) v.setImageViewBitmap(R.id.wArt, bmp)
            else v.setImageViewResource(R.id.wArt, R.drawable.ic_music)
            try { mgr.updateAppWidget(ids, v) } catch (_: Exception) {}
            // Pochette chargée à part, puis widget remis à jour
            if (art != null && art != artFor) {
                artFor = art
                artBmp = null
                Thumbs.get(app, art) { b ->
                    if (b == null || artFor != art) return@get
                    artBmp = try { rounded(b, 160) } catch (_: Exception) { null }
                    update(app)
                }
            }
        }
    }
}

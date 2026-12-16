package com.contour.eq.service

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews
import com.contour.eq.R
import com.contour.eq.data.Repository
import com.contour.eq.ui.MainActivity
import com.contour.eq.ui.tr

/** Home-screen widget: what's playing (any app or Contour Player), controls, and the sound profile. */
class NowPlayingWidget : AppWidgetProvider() {

    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) = updateAll(context)

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        val repo = Repository.get(context)
        when (intent.action) {
            PLAY -> MediaControl.playPause(context)
            NEXT -> MediaControl.next(context)
            PREV -> MediaControl.previous(context)
            PROFILE -> {
                val all = repo.allProfiles()
                val current = repo.activeProfile()
                val next = all[(all.indexOfFirst { it.id == current.id } + 1).mod(all.size)]
                repo.assignDevice(repo.currentDevice.value.key, next.id)
            }
            else -> return
        }
        updateAll(context)
    }

    companion object {
        private const val PLAY = "com.contour.eq.np.PLAY"
        private const val NEXT = "com.contour.eq.np.NEXT"
        private const val PREV = "com.contour.eq.np.PREV"
        private const val PROFILE = "com.contour.eq.np.PROFILE"
        private var lastKey: String? = null

        fun updateAll(context: Context) {
            val manager = AppWidgetManager.getInstance(context)
            val ids = runCatching { manager.getAppWidgetIds(ComponentName(context, NowPlayingWidget::class.java)) }.getOrNull() ?: return
            if (ids.isEmpty()) return
            val repo = Repository.get(context)
            val np = repo.nowPlaying.value
            val profile = if (repo.state.value.enabled) repo.activeProfile().name else tr("Paused")
            val key = "${np?.pkg}|${np?.title}|${np?.artist}|${np?.playing}|${np?.art?.let { System.identityHashCode(it) }}|$profile"
            if (key == lastKey) return
            lastKey = key
            val views = RemoteViews(context.packageName, R.layout.widget_now_playing).apply {
                setTextViewText(R.id.np_title, np?.title?.takeIf { it.isNotBlank() } ?: tr("Nothing playing"))
                setTextViewText(R.id.np_artist, listOfNotNull(np?.artist, np?.appLabel).joinToString(" · "))
                setTextViewText(R.id.np_profile, profile)
                setImageViewResource(R.id.np_play, if (np?.playing == true) android.R.drawable.ic_media_pause else android.R.drawable.ic_media_play)
                if (np?.art != null) setImageViewBitmap(R.id.np_art, np.art) else setImageViewResource(R.id.np_art, R.drawable.ic_eq_glyph)
                setOnClickPendingIntent(R.id.np_play, broadcast(context, PLAY, 20))
                setOnClickPendingIntent(R.id.np_next, broadcast(context, NEXT, 21))
                setOnClickPendingIntent(R.id.np_prev, broadcast(context, PREV, 22))
                setOnClickPendingIntent(R.id.np_profile, broadcast(context, PROFILE, 23))
                setOnClickPendingIntent(
                    R.id.np_root,
                    PendingIntent.getActivity(
                        context, 24, Intent(context, MainActivity::class.java).putExtra(MainActivity.EXTRA_TAB, MainActivity.TAB_MUSIC),
                        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
                    ),
                )
            }
            runCatching { manager.updateAppWidget(ids, views) }
        }

        private fun broadcast(context: Context, action: String, code: Int): PendingIntent =
            PendingIntent.getBroadcast(
                context, code, Intent(context, NowPlayingWidget::class.java).setAction(action),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
    }
}

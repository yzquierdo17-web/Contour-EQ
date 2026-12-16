package com.contour.eq.service

import com.contour.eq.ui.tr

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import android.widget.RemoteViews
import com.contour.eq.R
import com.contour.eq.data.Repository
import com.contour.eq.ui.MainActivity

/** Quick Settings tile: tap to switch the EQ on/off, shows the active profile. */
class ContourTile : TileService() {

    override fun onStartListening() = update()

    override fun onClick() {
        val repo = Repository.get(this)
        repo.setEnabled(!repo.state.value.enabled)
        if (!EqService.running) EqService.start(this)
        update()
    }

    private fun update() {
        val tile = qsTile ?: return
        val repo = Repository.get(this)
        val on = repo.state.value.enabled
        tile.state = if (on) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        tile.label = "Contour EQ"
        if (Build.VERSION.SDK_INT >= 29) tile.subtitle = if (on) repo.activeProfile().name else tr("Off")
        tile.updateTile()
    }

    companion object {
        fun refresh(context: Context) {
            try {
                requestListeningState(context, ComponentName(context, ContourTile::class.java))
            } catch (_: Exception) {
            }
        }
    }
}

/** Home-screen widget: on/off and "next preset" for the current output. */
class ContourWidget : AppWidgetProvider() {

    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) = updateAll(context)

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        val repo = Repository.get(context)
        when (intent.action) {
            ACTION_TOGGLE -> {
                repo.setEnabled(!repo.state.value.enabled)
                if (!EqService.running) EqService.start(context)
            }
            ACTION_NEXT -> {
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
        private const val ACTION_TOGGLE = "com.contour.eq.widget.TOGGLE"
        private const val ACTION_NEXT = "com.contour.eq.widget.NEXT"

        fun updateAll(context: Context) {
            val manager = AppWidgetManager.getInstance(context)
            val ids = manager.getAppWidgetIds(ComponentName(context, ContourWidget::class.java))
            if (ids.isEmpty()) return
            val repo = Repository.get(context)
            val on = repo.state.value.enabled
            val views = RemoteViews(context.packageName, R.layout.widget_contour).apply {
                setTextViewText(R.id.widget_profile, if (on) repo.activeProfile().name else tr("Paused"))
                setTextViewText(R.id.widget_device, repo.currentDevice.value.name)
                setTextViewText(R.id.widget_toggle, if (on) tr("On") else tr("Off"))
                setOnClickPendingIntent(R.id.widget_toggle, broadcast(context, ACTION_TOGGLE, 10))
                setOnClickPendingIntent(R.id.widget_next, broadcast(context, ACTION_NEXT, 11))
                setOnClickPendingIntent(
                    R.id.widget_root,
                    PendingIntent.getActivity(
                        context, 12, Intent(context, MainActivity::class.java),
                        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
                    ),
                )
            }
            manager.updateAppWidget(ids, views)
        }

        private fun broadcast(context: Context, action: String, code: Int) = PendingIntent.getBroadcast(
            context, code, Intent(context, ContourWidget::class.java).setAction(action),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
    }
}

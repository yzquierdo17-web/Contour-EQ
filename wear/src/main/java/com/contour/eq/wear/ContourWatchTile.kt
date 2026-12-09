package com.contour.eq.wear

import android.content.Context
import androidx.wear.protolayout.ActionBuilders
import androidx.wear.protolayout.ColorBuilders.argb
import androidx.wear.protolayout.DimensionBuilders.dp
import androidx.wear.protolayout.DimensionBuilders.sp
import androidx.wear.protolayout.LayoutElementBuilders
import androidx.wear.protolayout.ModifiersBuilders
import androidx.wear.protolayout.ResourceBuilders
import androidx.wear.protolayout.TimelineBuilders
import androidx.wear.tiles.RequestBuilders
import androidx.wear.tiles.TileBuilders
import androidx.wear.tiles.TileService
import com.google.android.gms.wearable.DataEvent
import com.google.android.gms.wearable.DataEventBuffer
import com.google.android.gms.wearable.DataMapItem
import com.google.android.gms.wearable.Wearable
import com.google.android.gms.wearable.WearableListenerService
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture

private const val ACCENT = 0xFF4FD1C5.toInt()
private const val DIM = 0xFF8A90A0.toInt()
private const val WHITE = 0xFFFFFFFF.toInt()
private const val KNOB = 0xFF262A35.toInt()

/** Last status the phone sent, cached on the watch. */
object WatchStatus {
    private fun prefs(c: Context) = c.getSharedPreferences("contour_status", Context.MODE_PRIVATE)
    fun on(c: Context) = prefs(c).getBoolean("on", true)
    fun profile(c: Context) = prefs(c).getString("profile", null) ?: "Open Contour EQ on your phone"
    fun device(c: Context) = prefs(c).getString("device", "") ?: ""
    fun save(c: Context, on: Boolean, profile: String, device: String) =
        prefs(c).edit().putBoolean("on", on).putString("profile", profile).putString("device", device).apply()

    fun sendToPhone(c: Context, path: String) {
        Wearable.getNodeClient(c).connectedNodes.addOnSuccessListener { nodes ->
            nodes.forEach { Wearable.getMessageClient(c).sendMessage(it.id, path, ByteArray(0)) }
        }
    }
}

/** Tile: current profile and output, with previous / on-off / next buttons. */
class ContourWatchTile : TileService() {

    override fun onTileRequest(requestParams: RequestBuilders.TileRequest): ListenableFuture<TileBuilders.Tile> {
        when (requestParams.currentState.lastClickableId) {
            "toggle" -> WatchStatus.sendToPhone(this, "/contour/toggle")
            "next" -> WatchStatus.sendToPhone(this, "/contour/next")
            "prev" -> WatchStatus.sendToPhone(this, "/contour/prev")
        }
        val on = WatchStatus.on(this)
        val root = LayoutElementBuilders.Column.Builder()
            .setHorizontalAlignment(LayoutElementBuilders.HORIZONTAL_ALIGN_CENTER)
            .addContent(text("Contour EQ", 12f, DIM, bold = false))
            .addContent(spacer(4f))
            .addContent(text(if (on) WatchStatus.profile(this) else "Paused", 16f, if (on) WHITE else DIM, bold = true))
            .addContent(text(WatchStatus.device(this), 11f, DIM, bold = false))
            .addContent(spacer(10f))
            .addContent(
                LayoutElementBuilders.Row.Builder()
                    .setVerticalAlignment(LayoutElementBuilders.VERTICAL_ALIGN_CENTER)
                    .addContent(button("prev", "◀", 44f, KNOB, WHITE))
                    .addContent(spacer(8f))
                    .addContent(button("toggle", if (on) "ON" else "OFF", 56f, if (on) ACCENT else KNOB, if (on) 0xFF00201D.toInt() else DIM))
                    .addContent(spacer(8f))
                    .addContent(button("next", "▶", 44f, KNOB, WHITE))
                    .build()
            )
            .build()

        return Futures.immediateFuture(
            TileBuilders.Tile.Builder()
                .setResourcesVersion(RES_VERSION)
                .setTileTimeline(TimelineBuilders.Timeline.fromLayoutElement(root))
                .build()
        )
    }

    override fun onTileResourcesRequest(requestParams: RequestBuilders.ResourcesRequest): ListenableFuture<ResourceBuilders.Resources> =
        Futures.immediateFuture(ResourceBuilders.Resources.Builder().setVersion(RES_VERSION).build())

    private fun text(s: String, size: Float, color: Int, bold: Boolean): LayoutElementBuilders.LayoutElement =
        LayoutElementBuilders.Text.Builder()
            .setText(s)
            .setMaxLines(1)
            .setFontStyle(
                LayoutElementBuilders.FontStyle.Builder()
                    .setSize(sp(size))
                    .setColor(argb(color))
                    .setWeight(if (bold) LayoutElementBuilders.FONT_WEIGHT_BOLD else LayoutElementBuilders.FONT_WEIGHT_NORMAL)
                    .build()
            )
            .build()

    private fun spacer(size: Float): LayoutElementBuilders.LayoutElement =
        LayoutElementBuilders.Spacer.Builder().setWidth(dp(size)).setHeight(dp(size)).build()

    private fun button(id: String, label: String, size: Float, bg: Int, fg: Int): LayoutElementBuilders.LayoutElement =
        LayoutElementBuilders.Box.Builder()
            .setWidth(dp(size))
            .setHeight(dp(size))
            .setHorizontalAlignment(LayoutElementBuilders.HORIZONTAL_ALIGN_CENTER)
            .setVerticalAlignment(LayoutElementBuilders.VERTICAL_ALIGN_CENTER)
            .setModifiers(
                ModifiersBuilders.Modifiers.Builder()
                    .setClickable(
                        ModifiersBuilders.Clickable.Builder()
                            .setId(id)
                            .setOnClick(ActionBuilders.LoadAction.Builder().build())
                            .build()
                    )
                    .setBackground(
                        ModifiersBuilders.Background.Builder()
                            .setColor(argb(bg))
                            .setCorner(ModifiersBuilders.Corner.Builder().setRadius(dp(size / 2)).build())
                            .build()
                    )
                    .build()
            )
            .addContent(text(label, if (label.length > 1) 13f else 16f, fg, bold = true))
            .build()

    companion object {
        private const val RES_VERSION = "1"
    }
}

/** Gets status updates from the phone and refreshes the tile. */
class WatchListener : WearableListenerService() {
    override fun onDataChanged(dataEvents: DataEventBuffer) {
        for (event in dataEvents) {
            if (event.type != DataEvent.TYPE_CHANGED || event.dataItem.uri.path != "/contour/status") continue
            val map = DataMapItem.fromDataItem(event.dataItem).dataMap
            WatchStatus.save(this, map.getBoolean("on"), map.getString("profile") ?: "", map.getString("device") ?: "")
        }
        TileService.getUpdater(this).requestUpdate(ContourWatchTile::class.java)
    }
}

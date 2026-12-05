package com.botbuddy.mobile

import android.app.PendingIntent
import android.content.Intent
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import com.botbuddy.mobile.data.AppGraph

/**
 * R5-04: the Quick Settings tile — the laptop link's state one swipe down from anywhere,
 * and a tap into the app. Reads the SAME connection state flow the shell's offline banner
 * does ([AppGraph.live.conn]); when the app process is alive the value is live truth,
 * when the OS started this service cold it is the process-fresh default (offline), so a
 * stale label is at worst one swipe out of date until the next [onStartListening]
 * (or [onTileAdded], when the owner first pins the tile). That static-refresh model is
 * the locked sprint decision — no tile-specific polling.
 *
 * There is deliberately no pause toggle on the tile: an autonomy pause is a
 * red-banner, in-app action with a confirmation, not a two-second swipe.
 */
class LinkTileService : TileService() {

    override fun onStartListening() {
        super.onStartListening()
        refresh()
    }

    override fun onTileAdded() {
        super.onTileAdded()
        refresh()
    }

    /** Tap opens the app (no extras — the plain reopen-last-chat path). */
    override fun onClick() {
        super.onClick()
        runCatching {
            // minSdk 34: the PendingIntent overload of startActivityAndCollapse is the
            // current API (the plain-Intent one is deprecated and needs the BAL
            // groundwork a pending intent carries for us).
            val intent = Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
            }
            val pending = PendingIntent.getActivity(
                this,
                0,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            startActivityAndCollapse(pending)
        }
        refresh()
    }

    private fun refresh() {
        val tile = qsTile ?: return
        AppGraph.init(applicationContext)
        val live = AppGraph.live.conn.value.live
        tile.label = getString(R.string.tile_label)
        tile.subtitle = linkTileSubtitle(live)
        tile.state = if (live) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        tile.updateTile()
    }

    companion object {
        /** The tile's state word, split out so the JVM tests pin the wording. */
        fun linkTileSubtitle(live: Boolean): String = if (live) "Linked" else "Offline"
    }
}

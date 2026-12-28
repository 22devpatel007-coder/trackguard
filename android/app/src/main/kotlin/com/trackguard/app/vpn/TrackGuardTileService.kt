package com.trackguard.app.vpn

import android.net.VpnService
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import com.trackguard.app.core.PreferencesStore

/**
 * Android Quick Settings Tile for instant 1-tap Pause/Resume without opening the app.
 */
class TrackGuardTileService : TileService() {

    override fun onStartListening() {
        super.onStartListening()
        refreshTile()
    }

    override fun onClick() {
        super.onClick()
        val prefs = PreferencesStore(this)
        if (TrackGuardVpnService.isRunningFlag) {
            if (prefs.pausedUntilMs > System.currentTimeMillis()) {
                TrackGuardVpnService.sendAction(this, TrackGuardVpnService.ACTION_RESUME)
            } else {
                TrackGuardVpnService.sendAction(this, TrackGuardVpnService.ACTION_PAUSE_5M)
            }
        } else {
            val prepareIntent = VpnService.prepare(this)
            if (prepareIntent == null) {
                TrackGuardVpnService.sendAction(this, TrackGuardVpnService.ACTION_START)
            }
        }
        refreshTile()
    }

    private fun refreshTile() {
        val tile = qsTile ?: return
        val prefs = PreferencesStore(this)
        val running = TrackGuardVpnService.isRunningFlag
        val paused = running && prefs.pausedUntilMs > System.currentTimeMillis()
        tile.state = when {
            running && !paused -> Tile.STATE_ACTIVE
            else -> Tile.STATE_INACTIVE
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            tile.subtitle = when {
                paused -> "Paused 5m"
                running -> "Protected"
                else -> "Off"
            }
        }
        tile.label = "TrackGuard"
        tile.updateTile()
    }
}

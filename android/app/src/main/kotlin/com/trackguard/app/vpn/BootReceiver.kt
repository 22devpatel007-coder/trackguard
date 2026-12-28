package com.trackguard.app.vpn

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.VpnService
import com.trackguard.app.core.PreferencesStore

/**
 * Restarts TrackGuard local protection after phone reboot or app update
 * ONLY if the user previously left protection enabled and VPN permission is already granted.
 */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return
        if (action != Intent.ACTION_BOOT_COMPLETED && action != Intent.ACTION_MY_PACKAGE_REPLACED) {
            return
        }
        val prefs = PreferencesStore(context)
        if (!prefs.protectionEnabled) return
        if (VpnService.prepare(context) == null) {
            TrackGuardVpnService.sendAction(context, TrackGuardVpnService.ACTION_START)
        }
    }
}

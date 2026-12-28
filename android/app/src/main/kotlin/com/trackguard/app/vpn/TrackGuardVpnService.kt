package com.trackguard.app.vpn

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.VpnService
import android.os.Build
import android.os.ParcelFileDescriptor
import com.trackguard.app.MainActivity
import com.trackguard.app.R
import com.trackguard.app.core.BlocklistStore
import com.trackguard.app.core.PreferencesStore
import com.trackguard.app.core.RuleEngine
import com.trackguard.app.core.TrafficEvent
import com.trackguard.app.core.TrafficLogStore
import com.trackguard.app.net.KotlinPacketEngine
import com.trackguard.app.net.PacketEngine
import java.net.InetAddress
import java.util.concurrent.CopyOnWriteArraySet

/**
 * 100% On-Device Local VpnService.
 *
 * ZERO-TOUCH GUARANTEE:
 * Every package in [PreferencesStore.getZeroTouchPackages] (all standalone UPI,
 * payment, wallet, and banking apps) plus TrackGuard itself is excluded via
 * VpnService.Builder.addDisallowedApplication() so their traffic NEVER enters
 * the TUN interface.
 */
class TrackGuardVpnService : VpnService() {

    private lateinit var prefs: PreferencesStore
    private lateinit var blocklistStore: BlocklistStore
    lateinit var ruleEngine: RuleEngine
        private set
    lateinit var logStore: TrafficLogStore
        private set

    private var vpnInterface: ParcelFileDescriptor? = null
    private var packetEngine: PacketEngine? = null
    private var networkCallback: ConnectivityManager.NetworkCallback? = null
    private lateinit var connectivityManager: ConnectivityManager

    override fun onCreate() {
        super.onCreate()
        instance = this
        prefs = PreferencesStore(this)
        blocklistStore = BlocklistStore(this)
        logStore = TrafficLogStore(this)
        connectivityManager = getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager

        val loaded = blocklistStore.load()
        ruleEngine = RuleEngine(
            categories = loaded.categories,
            trackerRules = loaded.rules,
            safeAllowlist = loaded.safeAllowlist,
            dohBootstrapIps = loaded.dohBootstrapIps
        )
        syncPolicyToEngine()

        logStore.setBatchListener { batch ->
            for (listener in trafficListeners) {
                try {
                    listener(batch)
                } catch (_: Exception) {
                }
            }
        }

        createNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                prefs.protectionEnabled = false
                prefs.pausedUntilMs = 0L
                stopProtection()
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_PAUSE_5M -> {
                prefs.pausedUntilMs = System.currentTimeMillis() + 5 * 60 * 1000L
                syncPolicyToEngine()
                updateNotification("Paused for 5 min (payment-safe window)")
                notifyStateChanged()
                return START_STICKY
            }
            ACTION_RESUME -> {
                prefs.pausedUntilMs = 0L
                syncPolicyToEngine()
                if (vpnInterface == null) startProtection() else updateNotification(activeStatusText())
                notifyStateChanged()
                return START_STICKY
            }
            ACTION_RELOAD_POLICY -> {
                syncPolicyToEngine()
                if (vpnInterface != null) updateNotification(activeStatusText())
                notifyStateChanged()
                return START_STICKY
            }
            ACTION_REBUILD_TUNNEL -> {
                // Used when Zero-Touch payment app exclusion list or IPv6 setting changes.
                syncPolicyToEngine()
                if (prefs.protectionEnabled) {
                    stopTunnelOnly()
                    startProtection()
                }
                notifyStateChanged()
                return START_STICKY
            }
            ACTION_RELOAD_BLOCKLIST -> {
                val loaded = blocklistStore.load()
                ruleEngine.updateRules(
                    loaded.categories,
                    loaded.rules,
                    loaded.safeAllowlist,
                    loaded.dohBootstrapIps
                )
                syncPolicyToEngine()
                notifyStateChanged()
                return START_STICKY
            }
            else -> {
                prefs.protectionEnabled = true
                prefs.pausedUntilMs = 0L
                startProtection()
                return START_STICKY
            }
        }
    }

    override fun onRevoke() {
        // User turned on another VPN or revoked permission in Android Settings.
        prefs.protectionEnabled = false
        stopProtection()
        super.onRevoke()
    }

    override fun onDestroy() {
        stopProtection()
        logStore.setBatchListener(null)
        logStore.shutdown()
        if (instance === this) instance = null
        super.onDestroy()
    }

    private fun startProtection() {
        startForegroundCompat(buildNotification(activeStatusText()))
        if (vpnInterface != null && packetEngine?.isRunning == true) {
            notifyStateChanged()
            return
        }

        try {
            val builder = Builder()
                .setSession("TrackGuard Local Shield")
                .setMtu(1400)
                .addAddress("10.111.222.1", 32)
                .addRoute("0.0.0.0", 0)
                .addDnsServer("10.111.222.2")

            if (prefs.routeIpv6) {
                try {
                    builder
                        .addAddress("fd11:1111:2222::1", 128)
                        .addRoute("::", 0)
                        .addDnsServer("fd11:1111:2222::2")
                } catch (_: Exception) {
                    // Fallback gracefully on IPv4-only devices.
                }
            }

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                builder.setMetered(false)
            }

            // Exclude TrackGuard itself so our optional HTTPS blocklist updates never loop.
            try {
                builder.addDisallowedApplication(packageName)
            } catch (_: Exception) {
            }

            // HARD ZERO-TOUCH GUARANTEE:
            // Exclude ALL standalone payment, UPI, wallet, and banking apps at OS level.
            for (pkg in prefs.getZeroTouchPackages()) {
                try {
                    builder.addDisallowedApplication(pkg)
                } catch (_: Exception) {
                    // Package simply not installed on this device.
                }
            }

            val pfd = builder.establish()
            if (pfd == null) {
                prefs.protectionEnabled = false
                stopSelf()
                notifyStateChanged()
                return
            }

            vpnInterface = pfd
            val upstreamDns = discoverActiveUpstreamDns()
            val engine = KotlinPacketEngine(
                ruleEngine = ruleEngine,
                prefs = prefs,
                logStore = logStore,
                connectivityManager = connectivityManager,
                packageManager = packageManager,
                protectSocket = { socket -> protect(socket) },
                protectDatagram = { socket -> protect(socket) }
            )
            packetEngine = engine
            engine.start(pfd.fileDescriptor, upstreamDns)
            registerNetworkWatcher()
            isRunningFlag = true
            updateNotification(activeStatusText())
            notifyStateChanged()
        } catch (_: Exception) {
            stopProtection()
            stopSelf()
        }
    }

    private fun stopTunnelOnly() {
        unregisterNetworkWatcher()
        try {
            packetEngine?.stop()
        } catch (_: Exception) {
        }
        packetEngine = null
        try {
            vpnInterface?.close()
        } catch (_: Exception) {
        }
        vpnInterface = null
        isRunningFlag = false
    }

    private fun stopProtection() {
        stopTunnelOnly()
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                stopForeground(STOP_FOREGROUND_REMOVE)
            } else {
                @Suppress("DEPRECATION")
                stopForeground(true)
            }
        } catch (_: Exception) {
        }
        notifyStateChanged()
    }

    private fun syncPolicyToEngine() {
        val allCats = ruleEngine.getCategories().keys
        ruleEngine.updatePolicy(
            globalMode = prefs.globalMode,
            enabledCategories = prefs.getEnabledCategories(allCats),
            userAllowDomains = prefs.getUserAllowDomains(),
            userBlockDomains = prefs.getUserBlockDomains(),
            zeroTouchPackages = prefs.getZeroTouchPackages(),
            perAppModes = prefs.getPerAppModes(),
            pausedUntilMs = prefs.pausedUntilMs
        )
    }

    private fun discoverActiveUpstreamDns(): List<InetAddress> {
        val dnsServers = ArrayList<InetAddress>()
        try {
            val networks = connectivityManager.allNetworks
            for (net in networks) {
                val caps = connectivityManager.getNetworkCapabilities(net) ?: continue
                if (caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) continue
                if (!caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)) continue
                val lp = connectivityManager.getLinkProperties(net) ?: continue
                for (addr in lp.dnsServers) {
                    if (!addr.isLoopbackAddress) dnsServers.add(addr)
                }
            }
        } catch (_: Exception) {
        }
        if (dnsServers.isEmpty()) {
            try {
                dnsServers.add(InetAddress.getByName("1.1.1.1"))
                dnsServers.add(InetAddress.getByName("8.8.8.8"))
                dnsServers.add(InetAddress.getByName("2606:4700:4700::1111"))
            } catch (_: Exception) {
            }
        }
        return dnsServers.distinct()
    }

    private fun registerNetworkWatcher() {
        if (networkCallback != null) return
        try {
            val req = NetworkRequest.Builder()
                .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                .build()
            val cb = object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) {
                    packetEngine?.updateUpstreamDns(discoverActiveUpstreamDns())
                }

                override fun onLost(network: Network) {
                    packetEngine?.updateUpstreamDns(discoverActiveUpstreamDns())
                }
            }
            networkCallback = cb
            connectivityManager.registerNetworkCallback(req, cb)
        } catch (_: Exception) {
        }
    }

    private fun unregisterNetworkWatcher() {
        val cb = networkCallback ?: return
        try {
            connectivityManager.unregisterNetworkCallback(cb)
        } catch (_: Exception) {
        }
        networkCallback = null
    }

    private fun activeStatusText(): String {
        return when {
            ruleEngine.isPaused() -> "Paused temporarily (payment-safe)"
            else -> "Active • ${prefs.globalMode.name} mode • UPI/Banking bypassed"
        }
    }

    private fun startForegroundCompat(notification: Notification) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(NOTIF_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(NOTIF_ID, notification)
        }
    }

    private fun updateNotification(text: String) {
        try {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.notify(NOTIF_ID, buildNotification(text))
        } catch (_: Exception) {
        }
    }

    private fun buildNotification(text: String): Notification {
        val openAppIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val pauseOrResumeAction = if (ruleEngine.isPaused()) {
            val resumePi = PendingIntent.getService(
                this,
                1,
                Intent(this, TrackGuardVpnService::class.java).setAction(ACTION_RESUME),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )
            Notification.Action.Builder(null, "Resume", resumePi).build()
        } else {
            val pausePi = PendingIntent.getService(
                this,
                2,
                Intent(this, TrackGuardVpnService::class.java).setAction(ACTION_PAUSE_5M),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )
            Notification.Action.Builder(null, "Pause 5 min", pausePi).build()
        }

        val stopPi = PendingIntent.getService(
            this,
            3,
            Intent(this, TrackGuardVpnService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, CHANNEL_ID)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
        }

        return builder
            .setSmallIcon(R.drawable.ic_shield)
            .setContentTitle("TrackGuard Shield")
            .setContentText(text)
            .setContentIntent(openAppIntent)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .addAction(pauseOrResumeAction)
            .addAction(Notification.Action.Builder(null, "Stop", stopPi).build())
            .build()
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                getString(R.string.vpn_notification_channel),
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = getString(R.string.vpn_notification_channel_desc)
                setShowBadge(false)
            }
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.createNotificationChannel(channel)
        }
    }

    private fun notifyStateChanged() {
        for (l in stateListeners) {
            try {
                l(isRunningFlag)
            } catch (_: Exception) {
            }
        }
    }

    companion object {
        const val CHANNEL_ID = "trackguard_vpn_status"
        const val NOTIF_ID = 4201

        const val ACTION_START = "com.trackguard.app.ACTION_START"
        const val ACTION_STOP = "com.trackguard.app.ACTION_STOP"
        const val ACTION_PAUSE_5M = "com.trackguard.app.ACTION_PAUSE_5M"
        const val ACTION_RESUME = "com.trackguard.app.ACTION_RESUME"
        const val ACTION_RELOAD_POLICY = "com.trackguard.app.ACTION_RELOAD_POLICY"
        const val ACTION_REBUILD_TUNNEL = "com.trackguard.app.ACTION_REBUILD_TUNNEL"
        const val ACTION_RELOAD_BLOCKLIST = "com.trackguard.app.ACTION_RELOAD_BLOCKLIST"

        @Volatile
        var instance: TrackGuardVpnService? = null
            private set

        @Volatile
        var isRunningFlag: Boolean = false
            private set

        val trafficListeners = CopyOnWriteArraySet<(List<TrafficEvent>) -> Unit>()
        val stateListeners = CopyOnWriteArraySet<(Boolean) -> Unit>()

        fun sendAction(context: Context, action: String) {
            val intent = Intent(context, TrackGuardVpnService::class.java).setAction(action)
            if (action == ACTION_START && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }

        /** Check if another third-party VPN is currently holding Android's single VPN slot. */
        fun isOtherVpnActive(context: Context): Boolean {
            if (isRunningFlag) return false
            val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
            return try {
                cm.allNetworks.any { net ->
                    cm.getNetworkCapabilities(net)?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true
                }
            } catch (_: Exception) {
                false
            }
        }

        /** Detect if Android Private DNS (DoT) is manually configured and may bypass per-app rules. */
        fun getPrivateDnsHost(context: Context): String? {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return null
            val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
            return try {
                for (net in cm.allNetworks) {
                    val caps = cm.getNetworkCapabilities(net) ?: continue
                    if (caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) continue
                    val lp = cm.getLinkProperties(net) ?: continue
                    if (!lp.privateDnsServerName.isNullOrBlank()) {
                        return lp.privateDnsServerName
                    }
                }
                null
            } catch (_: Exception) {
                null
            }
        }
    }
}

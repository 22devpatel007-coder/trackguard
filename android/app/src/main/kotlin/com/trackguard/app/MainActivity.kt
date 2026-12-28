package com.trackguard.app

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.net.VpnService
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings
import com.trackguard.app.core.BlocklistStore
import com.trackguard.app.core.PreferencesStore
import com.trackguard.app.core.ProtectionMode
import com.trackguard.app.core.TrafficEvent
import com.trackguard.app.core.TrafficLogStore
import com.trackguard.app.scanner.AppPermissionScanner
import com.trackguard.app.scanner.DexTrackerScanner
import com.trackguard.app.vpn.TrackGuardVpnService
import io.flutter.embedding.android.FlutterActivity
import io.flutter.embedding.engine.FlutterEngine
import io.flutter.plugin.common.EventChannel
import io.flutter.plugin.common.MethodCall
import io.flutter.plugin.common.MethodChannel
import java.util.concurrent.Executors

/**
 * Flutter <-> Native Kotlin Bridge.
 *
 * MethodChannel ("com.trackguard.app/control"): commands & queries (all heavy work runs off UI thread).
 * EventChannel  ("com.trackguard.app/events"): throttled batched live traffic events & VPN state updates.
 */
class MainActivity : FlutterActivity() {

    private val mainHandler = Handler(Looper.getMainLooper())
    private val worker = Executors.newFixedThreadPool(2) { r ->
        Thread(r, "tg-bridge-worker").apply { isDaemon = true }
    }
    private val scanWorker = Executors.newSingleThreadExecutor { r ->
        Thread(r, "tg-dex-scan").apply {
            isDaemon = true
            priority = Thread.MIN_PRIORITY + 1
        }
    }

    private lateinit var prefs: PreferencesStore
    private lateinit var blocklistStore: BlocklistStore
    private lateinit var localLogStore: TrafficLogStore
    private lateinit var dexScanner: DexTrackerScanner
    private lateinit var appScanner: AppPermissionScanner

    private var eventSink: EventChannel.EventSink? = null
    private var pendingVpnStartResult: MethodChannel.Result? = null

    private val trafficListener: (List<TrafficEvent>) -> Unit = { batch ->
        val sink = eventSink
        if (sink != null && batch.isNotEmpty()) {
            val payload = mapOf(
                "type" to "traffic_batch",
                "events" to batch.take(40).map { it.toMap() }
            )
            mainHandler.post { sink.success(payload) }
        }
    }

    private val stateListener: (Boolean) -> Unit = { isRunning ->
        val sink = eventSink
        if (sink != null) {
            val payload = mapOf(
                "type" to "state",
                "isRunning" to isRunning,
                "pausedUntilMs" to prefs.pausedUntilMs
            )
            mainHandler.post { sink.success(payload) }
        }
    }

    override fun configureFlutterEngine(flutterEngine: FlutterEngine) {
        super.configureFlutterEngine(flutterEngine)
        prefs = PreferencesStore(this)
        blocklistStore = BlocklistStore(this)
        localLogStore = TrafficLogStore(this)
        dexScanner = DexTrackerScanner(this)
        appScanner = AppPermissionScanner(this, prefs, dexScanner)

        MethodChannel(flutterEngine.dartExecutor.binaryMessenger, CONTROL_CHANNEL)
            .setMethodCallHandler { call, result -> handleCall(call, result) }

        EventChannel(flutterEngine.dartExecutor.binaryMessenger, EVENTS_CHANNEL)
            .setStreamHandler(object : EventChannel.StreamHandler {
                override fun onListen(arguments: Any?, events: EventChannel.EventSink?) {
                    eventSink = events
                    TrackGuardVpnService.trafficListeners.add(trafficListener)
                    TrackGuardVpnService.stateListeners.add(stateListener)
                }

                override fun onCancel(arguments: Any?) {
                    TrackGuardVpnService.trafficListeners.remove(trafficListener)
                    TrackGuardVpnService.stateListeners.remove(stateListener)
                    eventSink = null
                }
            })
    }

    override fun onDestroy() {
        TrackGuardVpnService.trafficListeners.remove(trafficListener)
        TrackGuardVpnService.stateListeners.remove(stateListener)
        localLogStore.shutdown()
        worker.shutdownNow()
        scanWorker.shutdownNow()
        super.onDestroy()
    }

    private fun handleCall(call: MethodCall, result: MethodChannel.Result) {
        when (call.method) {
            "getStatus" -> result.success(buildStatusMap())
            "startVpn" -> startVpnFlow(result)
            "stopVpn" -> {
                TrackGuardVpnService.sendAction(this, TrackGuardVpnService.ACTION_STOP)
                result.success(true)
            }
            "pause5m" -> {
                TrackGuardVpnService.sendAction(this, TrackGuardVpnService.ACTION_PAUSE_5M)
                result.success(true)
            }
            "resume" -> {
                TrackGuardVpnService.sendAction(this, TrackGuardVpnService.ACTION_RESUME)
                result.success(true)
            }
            "setGlobalMode" -> {
                val mode = ProtectionMode.fromWire(call.argument<String>("mode"))
                prefs.globalMode = mode
                reloadRunningPolicy()
                result.success(true)
            }
            "setAppMode" -> {
                val pkg = call.argument<String>("packageName") ?: return result.error("ARG", "Missing packageName", null)
                val modeRaw = call.argument<String>("mode")
                val mode = if (modeRaw.isNullOrBlank()) null else ProtectionMode.fromWire(modeRaw)
                prefs.setPerAppMode(pkg, mode)
                reloadRunningPolicy()
                result.success(true)
            }
            "setZeroTouchPackage" -> {
                val pkg = call.argument<String>("packageName") ?: return result.error("ARG", "Missing packageName", null)
                val excluded = call.argument<Boolean>("excluded") ?: true
                prefs.setZeroTouchPackage(pkg, excluded)
                rebuildRunningTunnel()
                result.success(true)
            }
            "setCategoryEnabled" -> {
                val categoryId = call.argument<String>("categoryId") ?: return result.error("ARG", "Missing categoryId", null)
                val enabled = call.argument<Boolean>("enabled") ?: true
                val loaded = blocklistStore.load()
                prefs.setCategoryEnabled(categoryId, enabled, loaded.categories.keys)
                reloadRunningPolicy()
                result.success(true)
            }
            "setEngineOption" -> {
                val key = call.argument<String>("key")
                val value = call.argument<Boolean>("value") ?: true
                when (key) {
                    "blockQuic" -> {
                        prefs.blockQuic = value
                        reloadRunningPolicy()
                    }
                    "blockDotDoh" -> {
                        prefs.blockDotDoh = value
                        reloadRunningPolicy()
                    }
                    "routeIpv6" -> {
                        prefs.routeIpv6 = value
                        rebuildRunningTunnel()
                    }
                }
                result.success(true)
            }
            "allowDomain" -> {
                val domain = call.argument<String>("domain") ?: return result.error("ARG", "Missing domain", null)
                prefs.addUserAllowDomain(domain)
                reloadRunningPolicy()
                result.success(true)
            }
            "blockDomain" -> {
                val domain = call.argument<String>("domain") ?: return result.error("ARG", "Missing domain", null)
                prefs.addUserBlockDomain(domain)
                reloadRunningPolicy()
                result.success(true)
            }
            "removeCustomRule" -> {
                val domain = call.argument<String>("domain") ?: return result.error("ARG", "Missing domain", null)
                prefs.removeUserAllowDomain(domain)
                prefs.removeUserBlockDomain(domain)
                reloadRunningPolicy()
                result.success(true)
            }
            "getCustomRules" -> {
                result.success(
                    mapOf(
                        "allowDomains" to prefs.getUserAllowDomains().sorted(),
                        "blockDomains" to prefs.getUserBlockDomains().sorted(),
                        "zeroTouchPackages" to prefs.getZeroTouchPackages().sorted()
                    )
                )
            }
            "getBlocklistInfo" -> {
                worker.execute {
                    val loaded = blocklistStore.load()
                    val enabled = prefs.getEnabledCategories(loaded.categories.keys)
                    val cats = loaded.categories.values.map { cat ->
                        mapOf(
                            "id" to cat.id,
                            "label" to cat.label,
                            "defaultStrictOnly" to cat.defaultStrictOnly,
                            "enabled" to (cat.id in enabled),
                            "dataCollected" to cat.dataCollected
                        )
                    }
                    val resp = mapOf(
                        "version" to loaded.version,
                        "totalRules" to loaded.rules.size,
                        "externalDomainCount" to loaded.externalDomainCount,
                        "lastUpdatedMs" to prefs.lastBlocklistUpdateMs,
                        "categories" to cats
                    )
                    mainHandler.post { result.success(resp) }
                }
            }
            "refreshBlocklists" -> {
                worker.execute {
                    val res = blocklistStore.refreshFromUrls()
                    if (res.isSuccess) {
                        prefs.lastBlocklistUpdateMs = System.currentTimeMillis()
                        if (TrackGuardVpnService.isRunningFlag) {
                            TrackGuardVpnService.sendAction(this, TrackGuardVpnService.ACTION_RELOAD_BLOCKLIST)
                        }
                        mainHandler.post { result.success(mapOf("ok" to true, "count" to (res.getOrNull() ?: 0))) }
                    } else {
                        mainHandler.post {
                            result.success(
                                mapOf(
                                    "ok" to false,
                                    "error" to (res.exceptionOrNull()?.message ?: "Unable to refresh blocklists")
                                )
                            )
                        }
                    }
                }
            }
            "scanApps" -> {
                val includeSystem = call.argument<Boolean>("includeSystem") ?: false
                val runDexScan = call.argument<Boolean>("runDexScan") ?: true
                val executor = if (runDexScan) scanWorker else worker
                executor.execute {
                    try {
                        val store = activeLogStore()
                        val blockedCounts = try {
                            store.getBlockedCountsByPackage()
                        } catch (_: Throwable) {
                            emptyMap()
                        }
                        val apps = appScanner.scanInstalledApps(includeSystem, runDexScan, blockedCounts)
                        mainHandler.post { result.success(apps) }
                    } catch (t: Throwable) {
                        mainHandler.post {
                            result.error("SCAN_ERROR", t.message ?: t.javaClass.simpleName, null)
                        }
                    }
                }
            }
            "inspectApp" -> {
                val pkg = call.argument<String>("packageName") ?: return result.error("ARG", "Missing packageName", null)
                worker.execute {
                    try {
                        val store = activeLogStore()
                        val blockedCounts = try {
                            store.getBlockedCountsByPackage()
                        } catch (_: Throwable) {
                            emptyMap()
                        }
                        val details = appScanner.inspectSingleApp(pkg, blockedCounts[pkg] ?: 0)
                        val recentBlocked = try {
                            store.getRecentBlockedDomainsForApp(pkg, 10)
                        } catch (_: Throwable) {
                            emptyList()
                        }
                        val payload = if (details != null) {
                            details + mapOf("recentBlockedDomains" to recentBlocked)
                        } else null
                        mainHandler.post { result.success(payload) }
                    } catch (t: Throwable) {
                        mainHandler.post {
                            result.error("INSPECT_ERROR", t.message ?: t.javaClass.simpleName, null)
                        }
                    }
                }
            }
            "getTodayStats" -> {
                worker.execute {
                    try {
                        val stats = activeLogStore().getTodayStats()
                        mainHandler.post { result.success(stats) }
                    } catch (t: Throwable) {
                        mainHandler.post {
                            result.error("STATS_ERROR", t.message ?: t.javaClass.simpleName, null)
                        }
                    }
                }
            }
            "getRecentLogs" -> {
                val limit = call.argument<Int>("limit") ?: 150
                val pkg = call.argument<String>("packageName")
                val action = call.argument<String>("action")
                worker.execute {
                    try {
                        val logs = activeLogStore().getRecentLogs(limit, pkg, action)
                        mainHandler.post { result.success(logs) }
                    } catch (t: Throwable) {
                        mainHandler.post {
                            result.error("LOGS_ERROR", t.message ?: t.javaClass.simpleName, null)
                        }
                    }
                }
            }
            "clearLogs" -> {
                worker.execute {
                    try {
                        activeLogStore().clearAll()
                        mainHandler.post { result.success(true) }
                    } catch (t: Throwable) {
                        mainHandler.post {
                            result.error("CLEAR_ERROR", t.message ?: t.javaClass.simpleName, null)
                        }
                    }
                }
            }
            "openAppSettings" -> {
                val pkg = call.argument<String>("packageName") ?: packageName
                val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                    data = Uri.fromParts("package", pkg, null)
                }
                startActivitySafe(intent)
                result.success(true)
            }
            "openVpnSettings" -> {
                startActivitySafe(Intent(Settings.ACTION_VPN_SETTINGS))
                result.success(true)
            }
            "openPrivacyDashboard" -> {
                val intent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    Intent(Settings.ACTION_PRIVACY_SETTINGS)
                } else {
                    Intent(Settings.ACTION_PRIVACY_SETTINGS)
                }
                startActivitySafe(intent)
                result.success(true)
            }
            "openAdsSettings" -> {
                // Opens Google Advertising ID screen so users can delete/reset cross-app Ad ID.
                val googleAds = Intent("com.google.android.gms.settings.ADS_PRIVACY")
                if (!startActivitySafe(googleAds)) {
                    startActivitySafe(Intent(Settings.ACTION_PRIVACY_SETTINGS))
                }
                result.success(true)
            }
            "openUsageAccessSettings" -> {
                startActivitySafe(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS))
                result.success(true)
            }
            "requestBatteryOptimizationExemption" -> {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                    val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
                    if (!pm.isIgnoringBatteryOptimizations(packageName)) {
                        val intent = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
                            data = Uri.parse("package:$packageName")
                        }
                        if (!startActivitySafe(intent)) {
                            startActivitySafe(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
                        }
                    }
                }
                result.success(true)
            }
            else -> result.notImplemented()
        }
    }

    private fun startVpnFlow(result: MethodChannel.Result) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), REQ_NOTIF)
            }
        }
        val prepareIntent = VpnService.prepare(this)
        if (prepareIntent != null) {
            pendingVpnStartResult = result
            @Suppress("DEPRECATION")
            startActivityForResult(prepareIntent, REQ_VPN_PREPARE)
        } else {
            TrackGuardVpnService.sendAction(this, TrackGuardVpnService.ACTION_START)
            result.success(true)
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQ_VPN_PREPARE) {
            val pending = pendingVpnStartResult
            pendingVpnStartResult = null
            if (resultCode == RESULT_OK) {
                TrackGuardVpnService.sendAction(this, TrackGuardVpnService.ACTION_START)
                pending?.success(true)
            } else {
                pending?.success(false)
            }
        }
    }

    private fun buildStatusMap(): Map<String, Any?> {
        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        val ignoringBattery = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            pm.isIgnoringBatteryOptimizations(packageName)
        } else true

        return mapOf(
            "isRunning" to TrackGuardVpnService.isRunningFlag,
            "isPaused" to (TrackGuardVpnService.isRunningFlag && prefs.pausedUntilMs > System.currentTimeMillis()),
            "pausedUntilMs" to prefs.pausedUntilMs,
            "globalMode" to prefs.globalMode.wireValue,
            "blockQuic" to prefs.blockQuic,
            "blockDotDoh" to prefs.blockDotDoh,
            "routeIpv6" to prefs.routeIpv6,
            "otherVpnActive" to TrackGuardVpnService.isOtherVpnActive(this),
            "privateDnsHost" to TrackGuardVpnService.getPrivateDnsHost(this),
            "ignoringBatteryOptimizations" to ignoringBattery,
            "hasUsageAccess" to appScanner.hasUsageStatsPermission(),
            "zeroTouchCount" to prefs.getZeroTouchPackages().size,
            "manufacturer" to Build.MANUFACTURER,
            "androidVersion" to Build.VERSION.RELEASE
        )
    }

    private fun activeLogStore(): TrafficLogStore {
        return TrackGuardVpnService.instance?.logStore ?: localLogStore
    }

    private fun reloadRunningPolicy() {
        if (TrackGuardVpnService.isRunningFlag) {
            TrackGuardVpnService.sendAction(this, TrackGuardVpnService.ACTION_RELOAD_POLICY)
        }
    }

    private fun rebuildRunningTunnel() {
        if (TrackGuardVpnService.isRunningFlag) {
            TrackGuardVpnService.sendAction(this, TrackGuardVpnService.ACTION_REBUILD_TUNNEL)
        }
    }

    private fun startActivitySafe(intent: Intent): Boolean {
        return try {
            startActivity(intent)
            true
        } catch (_: Exception) {
            false
        }
    }

    companion object {
        private const val CONTROL_CHANNEL = "com.trackguard.app/control"
        private const val EVENTS_CHANNEL = "com.trackguard.app/events"
        private const val REQ_VPN_PREPARE = 9101
        private const val REQ_NOTIF = 9102
    }
}

package com.trackguard.app.scanner

import android.app.AppOpsManager
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.os.Build
import android.os.Process
import com.trackguard.app.core.PreferencesStore
import com.trackguard.app.core.ProtectionMode
import com.trackguard.app.core.SafeBypassDefaults

/**
 * Inspects installed Android apps, granted runtime/install permissions, risk scores,
 * optional UsageStatsManager foreground recency, and Zero-Touch UPI/Banking flags.
 */
class AppPermissionScanner(
    private val context: Context,
    private val prefs: PreferencesStore,
    private val dexScanner: DexTrackerScanner
) {

    data class PermMeta(
        val label: String,
        val risk: String, // high | medium | low
        val weight: Int,
        val detail: String
    )

    private val permCatalog: Map<String, PermMeta> = mapOf(
        "android.permission.CAMERA" to PermMeta("Camera", "high", 14, "Can capture photos & video"),
        "android.permission.RECORD_AUDIO" to PermMeta("Microphone", "high", 16, "Can record surrounding audio"),
        "android.permission.ACCESS_FINE_LOCATION" to PermMeta("Precise Location", "high", 16, "Tracks exact GPS coordinates"),
        "android.permission.ACCESS_BACKGROUND_LOCATION" to PermMeta("Background Location", "high", 20, "Tracks location even when closed"),
        "android.permission.ACCESS_COARSE_LOCATION" to PermMeta("Approximate Location", "medium", 8, "Knows your rough city/area"),
        "android.permission.READ_SMS" to PermMeta("Read SMS", "high", 18, "Can read OTPs & bank alerts"),
        "android.permission.RECEIVE_SMS" to PermMeta("Receive SMS", "high", 16, "Can intercept incoming messages"),
        "android.permission.READ_CALL_LOG" to PermMeta("Call History", "high", 18, "Reads who you called & when"),
        "android.permission.READ_PHONE_STATE" to PermMeta("Phone / Device ID", "medium", 8, "Reads carrier & call status"),
        "android.permission.READ_CONTACTS" to PermMeta("Contacts", "high", 14, "Can read your full contact book"),
        "android.permission.WRITE_CONTACTS" to PermMeta("Modify Contacts", "medium", 8, "Can edit your contacts"),
        "android.permission.READ_CALENDAR" to PermMeta("Calendar", "medium", 8, "Reads events & schedule"),
        "android.permission.READ_EXTERNAL_STORAGE" to PermMeta("Storage", "medium", 8, "Reads files & downloads"),
        "android.permission.MANAGE_EXTERNAL_STORAGE" to PermMeta("All Files Access", "high", 18, "Full access to device storage"),
        "android.permission.READ_MEDIA_IMAGES" to PermMeta("Photos", "medium", 8, "Reads photos & screenshots"),
        "android.permission.READ_MEDIA_VIDEO" to PermMeta("Videos", "medium", 8, "Reads saved videos"),
        "android.permission.READ_MEDIA_AUDIO" to PermMeta("Audio Files", "low", 4, "Reads music & recordings"),
        "android.permission.SYSTEM_ALERT_WINDOW" to PermMeta("Display Over Apps", "high", 14, "Can draw overlays on top of apps"),
        "android.permission.BODY_SENSORS" to PermMeta("Body Sensors", "medium", 8, "Reads health/heart-rate sensors"),
        "android.permission.ACTIVITY_RECOGNITION" to PermMeta("Physical Activity", "medium", 7, "Detects walking, driving, running"),
        "android.permission.NEARBY_WIFI_DEVICES" to PermMeta("Nearby Wi-Fi", "medium", 7, "Scans nearby Wi-Fi devices"),
        "android.permission.BLUETOOTH_SCAN" to PermMeta("Bluetooth Scan", "medium", 7, "Can infer nearby beacons/location"),
        "android.permission.BLUETOOTH_CONNECT" to PermMeta("Bluetooth", "low", 4, "Connects to paired devices"),
        "android.permission.POST_NOTIFICATIONS" to PermMeta("Notifications", "low", 2, "Can send notifications"),
        "android.permission.GET_ACCOUNTS" to PermMeta("Accounts", "medium", 8, "Sees email/accounts on device"),
        "com.google.android.gms.permission.AD_ID" to PermMeta("Advertising ID", "medium", 10, "Cross-app ad tracking identifier"),
        "android.permission.REQUEST_INSTALL_PACKAGES" to PermMeta("Install APKs", "high", 14, "Can prompt to install other apps")
    )

    fun scanInstalledApps(
        includeSystem: Boolean,
        runDexScan: Boolean,
        blockedCounts: Map<String, Int>
    ): List<Map<String, Any>> {
        val pm = context.packageManager
        val packages = loadInstalledPackagesSafe(pm)
        val zeroTouch = prefs.getZeroTouchPackages()
        val perAppModes = prefs.getPerAppModes()
        val usageMap = queryRecentUsageMs()
        val selfPkg = context.packageName

        val results = ArrayList<Map<String, Any>>(packages.size)
        for (pkgInfo in packages) {
            val ai = pkgInfo.applicationInfo ?: continue
            val pkg = pkgInfo.packageName
            if (pkg == selfPkg) continue

            val isSystem = (ai.flags and ApplicationInfo.FLAG_SYSTEM) != 0 &&
                (ai.flags and ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) == 0
            if (isSystem && !includeSystem) continue

            val label = try {
                pm.getApplicationLabel(ai).toString()
            } catch (_: Throwable) {
                pkg
            }

            val grantedPerms = extractGrantedPermissions(pkgInfo)
            val highCount = grantedPerms.count { it["risk"] == "high" }
            val permWeight = grantedPerms.sumOf { (it["weight"] as? Int) ?: 0 }

            val trackers = when {
                isSystem -> emptyList()
                runDexScan -> dexScanner.scanApp(ai, pkgInfo.lastUpdateTime)
                else -> dexScanner.getCachedTrackers(pkg, pkgInfo.lastUpdateTime)
            }

            val blockedCount = blockedCounts[pkg] ?: 0
            val isZeroTouch = pkg in zeroTouch
            val isLikelyPayment = SafeBypassDefaults.isLikelyPaymentOrBankingApp(pkg, label)
            val isHybridShop = SafeBypassDefaults.isHybridShoppingUpi(pkg)
            val effectiveMode = if (isZeroTouch) {
                ProtectionMode.BYPASS.wireValue
            } else {
                (perAppModes[pkg] ?: prefs.globalMode).wireValue
            }

            val hasInternet = pkgInfo.requestedPermissions?.contains("android.permission.INTERNET") == true
            val rawScore = (permWeight + trackers.size * 9 + if (blockedCount > 0) 10 else 0).coerceIn(0, 100)
            val riskLevel = when {
                rawScore >= 55 || highCount >= 4 || trackers.size >= 5 -> "high"
                rawScore >= 25 || highCount >= 2 || trackers.size >= 2 -> "medium"
                else -> "low"
            }

            val dataCategories = LinkedHashSet<String>()
            for (t in trackers) dataCategories.addAll(t.dataCollected)
            for (p in grantedPerms) {
                if (p["risk"] == "high") dataCategories.add(p["label"] as String)
            }

            results.add(
                mapOf(
                    "packageName" to pkg,
                    "appLabel" to label,
                    "versionName" to (pkgInfo.versionName ?: ""),
                    "isSystem" to isSystem,
                    "hasInternet" to hasInternet,
                    "isZeroTouchPayment" to isZeroTouch,
                    "isLikelyPayment" to isLikelyPayment,
                    "isHybridShoppingUpi" to isHybridShop,
                    "effectiveMode" to effectiveMode,
                    "hasCustomMode" to (pkg in perAppModes),
                    "riskScore" to rawScore,
                    "riskLevel" to riskLevel,
                    "highPermCount" to highCount,
                    "grantedPermCount" to grantedPerms.size,
                    "grantedPermissions" to grantedPerms,
                    "trackerCount" to trackers.size,
                    "trackers" to trackers.map { it.toMap() },
                    "dataCategories" to dataCategories.toList().take(8),
                    "blockedCount" to blockedCount,
                    "lastUsedMs" to (usageMap[pkg] ?: 0L)
                )
            )
        }

        if (runDexScan) {
            dexScanner.persistCacheIfDirty()
        }

        // Sort: highest risk/tracker count first, then blocked count, then label.
        results.sortWith(
            compareByDescending<Map<String, Any>> { (it["blockedCount"] as Int) > 0 }
                .thenByDescending { it["riskScore"] as Int }
                .thenByDescending { it["trackerCount"] as Int }
                .thenBy { (it["appLabel"] as String).lowercase() }
        )
        return results
    }

    private fun loadInstalledPackagesSafe(pm: PackageManager): List<PackageInfo> {
        return try {
            pm.getInstalledPackages(PackageManager.GET_PERMISSIONS)
        } catch (_: Throwable) {
            // Fallback for devices with 250+ apps where bulk GET_PERMISSIONS hits TransactionTooLargeException.
            val apps = try {
                pm.getInstalledApplications(0)
            } catch (_: Throwable) {
                return emptyList()
            }
            val list = ArrayList<PackageInfo>(apps.size)
            for (ai in apps) {
                try {
                    list.add(pm.getPackageInfo(ai.packageName, PackageManager.GET_PERMISSIONS))
                } catch (_: Throwable) {
                }
            }
            list
        }
    }

    fun inspectSingleApp(packageName: String, blockedCount: Int): Map<String, Any>? {
        val pm = context.packageManager
        return try {
            val pkgInfo = pm.getPackageInfo(packageName, PackageManager.GET_PERMISSIONS)
            val ai = pkgInfo.applicationInfo ?: return null
            val label = pm.getApplicationLabel(ai).toString()
            val grantedPerms = extractGrantedPermissions(pkgInfo)
            val trackers = dexScanner.scanApp(ai, pkgInfo.lastUpdateTime)
            val zeroTouch = prefs.getZeroTouchPackages()
            val perAppModes = prefs.getPerAppModes()
            val isSystem = (ai.flags and ApplicationInfo.FLAG_SYSTEM) != 0 &&
                (ai.flags and ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) == 0
            val isZeroTouch = packageName in zeroTouch
            val highCount = grantedPerms.count { it["risk"] == "high" }
            val permWeight = grantedPerms.sumOf { (it["weight"] as? Int) ?: 0 }
            val rawScore = (permWeight + trackers.size * 9 + if (blockedCount > 0) 10 else 0).coerceIn(0, 100)
            val riskLevel = when {
                rawScore >= 55 || highCount >= 4 || trackers.size >= 5 -> "high"
                rawScore >= 25 || highCount >= 2 || trackers.size >= 2 -> "medium"
                else -> "low"
            }
            val dataCategories = LinkedHashSet<String>()
            for (t in trackers) dataCategories.addAll(t.dataCollected)
            for (p in grantedPerms) {
                if (p["risk"] == "high") dataCategories.add(p["label"] as String)
            }

            mapOf(
                "packageName" to packageName,
                "appLabel" to label,
                "versionName" to (pkgInfo.versionName ?: ""),
                "isSystem" to isSystem,
                "hasInternet" to (pkgInfo.requestedPermissions?.contains("android.permission.INTERNET") == true),
                "isZeroTouchPayment" to isZeroTouch,
                "isLikelyPayment" to SafeBypassDefaults.isLikelyPaymentOrBankingApp(packageName, label),
                "isHybridShoppingUpi" to SafeBypassDefaults.isHybridShoppingUpi(packageName),
                "effectiveMode" to if (isZeroTouch) ProtectionMode.BYPASS.wireValue else (perAppModes[packageName] ?: prefs.globalMode).wireValue,
                "hasCustomMode" to (packageName in perAppModes),
                "riskScore" to rawScore,
                "riskLevel" to riskLevel,
                "highPermCount" to highCount,
                "grantedPermCount" to grantedPerms.size,
                "grantedPermissions" to grantedPerms,
                "trackerCount" to trackers.size,
                "trackers" to trackers.map { it.toMap() },
                "dataCategories" to dataCategories.toList(),
                "blockedCount" to blockedCount,
                "lastUsedMs" to (queryRecentUsageMs()[packageName] ?: 0L)
            )
        } catch (_: Exception) {
            null
        }
    }

    private fun extractGrantedPermissions(pkgInfo: PackageInfo): List<Map<String, Any>> {
        val requested = pkgInfo.requestedPermissions ?: return emptyList()
        val flags = pkgInfo.requestedPermissionsFlags ?: return emptyList()
        val out = ArrayList<Map<String, Any>>()

        for (i in requested.indices) {
            val perm = requested[i]
            val granted = (flags[i] and PackageInfo.REQUESTED_PERMISSION_GRANTED) != 0
            if (!granted) continue
            val meta = permCatalog[perm] ?: continue
            out.add(
                mapOf(
                    "permission" to perm,
                    "label" to meta.label,
                    "risk" to meta.risk,
                    "weight" to meta.weight,
                    "detail" to meta.detail
                )
            )
        }
        out.sortWith(
            compareBy<Map<String, Any>> {
                when (it["risk"]) {
                    "high" -> 0
                    "medium" -> 1
                    else -> 2
                }
            }.thenBy { it["label"] as String }
        )
        return out
    }

    fun hasUsageStatsPermission(): Boolean {
        return try {
            val appOps = context.getSystemService(Context.APP_OPS_SERVICE) as AppOpsManager
            val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                appOps.unsafeCheckOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), context.packageName)
            } else {
                @Suppress("DEPRECATION")
                appOps.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), context.packageName)
            }
            mode == AppOpsManager.MODE_ALLOWED
        } catch (_: Exception) {
            false
        }
    }

    private fun queryRecentUsageMs(): Map<String, Long> {
        if (!hasUsageStatsPermission()) return emptyMap()
        return try {
            val usm = context.getSystemService(Context.USAGE_STATS_SERVICE) as UsageStatsManager
            val end = System.currentTimeMillis()
            val start = end - 7L * 24L * 60L * 60L * 1000L
            val stats = usm.queryUsageStats(UsageStatsManager.INTERVAL_DAILY, start, end) ?: return emptyMap()
            val out = HashMap<String, Long>()
            for (s in stats) {
                val prev = out[s.packageName] ?: 0L
                if (s.lastTimeUsed > prev) out[s.packageName] = s.lastTimeUsed
            }
            out
        } catch (_: Exception) {
            emptyMap()
        }
    }
}

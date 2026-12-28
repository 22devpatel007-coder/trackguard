package com.trackguard.app.core

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONObject

/**
 * Local SharedPreferences store for TrackGuard policies and settings.
 * Everything stays strictly on-device.
 */
class PreferencesStore(context: Context) {

    private val prefs: SharedPreferences =
        context.getSharedPreferences("trackguard_prefs", Context.MODE_PRIVATE)

    var protectionEnabled: Boolean
        get() = prefs.getBoolean(KEY_ENABLED, false)
        set(value) = prefs.edit().putBoolean(KEY_ENABLED, value).apply()

    var globalMode: ProtectionMode
        get() = ProtectionMode.fromWire(prefs.getString(KEY_GLOBAL_MODE, ProtectionMode.STANDARD.wireValue))
        set(value) = prefs.edit().putString(KEY_GLOBAL_MODE, value.wireValue).apply()

    var pausedUntilMs: Long
        get() = prefs.getLong(KEY_PAUSED_UNTIL, 0L)
        set(value) = prefs.edit().putLong(KEY_PAUSED_UNTIL, value).apply()

    var blockQuic: Boolean
        get() = prefs.getBoolean(KEY_BLOCK_QUIC, true)
        set(value) = prefs.edit().putBoolean(KEY_BLOCK_QUIC, value).apply()

    var blockDotDoh: Boolean
        get() = prefs.getBoolean(KEY_BLOCK_DOT_DOH, true)
        set(value) = prefs.edit().putBoolean(KEY_BLOCK_DOT_DOH, value).apply()

    var routeIpv6: Boolean
        get() = prefs.getBoolean(KEY_ROUTE_IPV6, true)
        set(value) = prefs.edit().putBoolean(KEY_ROUTE_IPV6, value).apply()

    var lastBlocklistUpdateMs: Long
        get() = prefs.getLong(KEY_LAST_BLOCKLIST_UPDATE, 0L)
        set(value) = prefs.edit().putLong(KEY_LAST_BLOCKLIST_UPDATE, value).apply()

    fun getEnabledCategories(defaultAll: Set<String>): Set<String> {
        return prefs.getStringSet(KEY_ENABLED_CATEGORIES, null)?.toSet() ?: defaultAll.toSet()
    }

    fun setCategoryEnabled(categoryId: String, enabled: Boolean, allDefaults: Set<String>) {
        val next = getEnabledCategories(allDefaults).toMutableSet()
        if (enabled) next.add(categoryId) else next.remove(categoryId)
        prefs.edit().putStringSet(KEY_ENABLED_CATEGORIES, next).apply()
    }

    fun getUserAllowDomains(): Set<String> = prefs.getStringSet(KEY_USER_ALLOW, null)?.toSet() ?: emptySet()

    fun addUserAllowDomain(domain: String) {
        val norm = RuleEngine.normalizeDomain(domain)
        if (norm.isEmpty()) return
        val allow = getUserAllowDomains().toMutableSet().apply { add(norm) }
        val block = getUserBlockDomains().toMutableSet().apply { remove(norm) }
        prefs.edit()
            .putStringSet(KEY_USER_ALLOW, allow)
            .putStringSet(KEY_USER_BLOCK, block)
            .apply()
    }

    fun removeUserAllowDomain(domain: String) {
        val norm = RuleEngine.normalizeDomain(domain)
        val allow = getUserAllowDomains().toMutableSet().apply { remove(norm) }
        prefs.edit().putStringSet(KEY_USER_ALLOW, allow).apply()
    }

    fun getUserBlockDomains(): Set<String> = prefs.getStringSet(KEY_USER_BLOCK, null)?.toSet() ?: emptySet()

    fun addUserBlockDomain(domain: String) {
        val norm = RuleEngine.normalizeDomain(domain)
        if (norm.isEmpty()) return
        val block = getUserBlockDomains().toMutableSet().apply { add(norm) }
        val allow = getUserAllowDomains().toMutableSet().apply { remove(norm) }
        prefs.edit()
            .putStringSet(KEY_USER_BLOCK, block)
            .putStringSet(KEY_USER_ALLOW, allow)
            .apply()
    }

    fun removeUserBlockDomain(domain: String) {
        val norm = RuleEngine.normalizeDomain(domain)
        val block = getUserBlockDomains().toMutableSet().apply { remove(norm) }
        prefs.edit().putStringSet(KEY_USER_BLOCK, block).apply()
    }

    /**
     * Complete Zero-Touch Payment/UPI/Banking exclusion list.
     * Merges built-in defaults + user-added exclusions minus any explicit user removals
     * (though payment apps are strongly kept locked by default in the UI).
     */
    fun getZeroTouchPackages(): Set<String> {
        val custom = prefs.getStringSet(KEY_CUSTOM_ZERO_TOUCH, null)?.toSet() ?: emptySet()
        val removed = prefs.getStringSet(KEY_REMOVED_ZERO_TOUCH, null)?.toSet() ?: emptySet()
        return (SafeBypassDefaults.ZERO_TOUCH_PAYMENT_PACKAGES + custom) - removed
    }

    fun setZeroTouchPackage(packageName: String, excluded: Boolean) {
        val custom = (prefs.getStringSet(KEY_CUSTOM_ZERO_TOUCH, null) ?: emptySet()).toMutableSet()
        val removed = (prefs.getStringSet(KEY_REMOVED_ZERO_TOUCH, null) ?: emptySet()).toMutableSet()
        if (excluded) {
            removed.remove(packageName)
            if (packageName !in SafeBypassDefaults.ZERO_TOUCH_PAYMENT_PACKAGES) {
                custom.add(packageName)
            }
        } else {
            custom.remove(packageName)
            if (packageName in SafeBypassDefaults.ZERO_TOUCH_PAYMENT_PACKAGES) {
                removed.add(packageName)
            }
        }
        prefs.edit()
            .putStringSet(KEY_CUSTOM_ZERO_TOUCH, custom)
            .putStringSet(KEY_REMOVED_ZERO_TOUCH, removed)
            .apply()
    }

    fun getPerAppModes(): Map<String, ProtectionMode> {
        val raw = prefs.getString(KEY_PER_APP_MODES, null) ?: return emptyMap()
        val result = HashMap<String, ProtectionMode>()
        try {
            val obj = JSONObject(raw)
            val keys = obj.keys()
            while (keys.hasNext()) {
                val pkg = keys.next()
                result[pkg] = ProtectionMode.fromWire(obj.optString(pkg))
            }
        } catch (_: Exception) {
            return emptyMap()
        }
        return result
    }

    fun setPerAppMode(packageName: String, mode: ProtectionMode?) {
        val obj = try {
            JSONObject(prefs.getString(KEY_PER_APP_MODES, "{}") ?: "{}")
        } catch (_: Exception) {
            JSONObject()
        }
        if (mode == null) obj.remove(packageName) else obj.put(packageName, mode.wireValue)
        prefs.edit().putString(KEY_PER_APP_MODES, obj.toString()).apply()
    }

    fun resetAllCustomRules() {
        prefs.edit()
            .remove(KEY_PER_APP_MODES)
            .remove(KEY_USER_ALLOW)
            .remove(KEY_USER_BLOCK)
            .remove(KEY_CUSTOM_ZERO_TOUCH)
            .remove(KEY_REMOVED_ZERO_TOUCH)
            .apply()
    }

    companion object {
        private const val KEY_ENABLED = "protection_enabled"
        private const val KEY_GLOBAL_MODE = "global_mode"
        private const val KEY_PAUSED_UNTIL = "paused_until_ms"
        private const val KEY_BLOCK_QUIC = "block_quic"
        private const val KEY_BLOCK_DOT_DOH = "block_dot_doh"
        private const val KEY_ROUTE_IPV6 = "route_ipv6"
        private const val KEY_ENABLED_CATEGORIES = "enabled_categories"
        private const val KEY_USER_ALLOW = "user_allow_domains"
        private const val KEY_USER_BLOCK = "user_block_domains"
        private const val KEY_CUSTOM_ZERO_TOUCH = "custom_zero_touch_pkgs"
        private const val KEY_REMOVED_ZERO_TOUCH = "removed_zero_touch_pkgs"
        private const val KEY_PER_APP_MODES = "per_app_modes_json"
        private const val KEY_LAST_BLOCKLIST_UPDATE = "last_blocklist_update_ms"
    }
}

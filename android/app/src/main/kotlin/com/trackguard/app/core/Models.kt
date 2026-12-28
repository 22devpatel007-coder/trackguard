package com.trackguard.app.core

enum class ProtectionMode(val wireValue: String) {
    /** Block Ads, Retargeting, Attribution, Marketing Profiling, Data Brokers & Malware. */
    STANDARD("standard"),

    /** Standard + Analytics, OEM Telemetry, and DoT/DoH bypass blocking. */
    STRICT("strict"),

    /** Block 100% of internet traffic for this app (offline firewall mode). */
    FIREWALL("firewall"),

    /** Do not filter this app's traffic. */
    BYPASS("bypass");

    companion object {
        fun fromWire(value: String?): ProtectionMode {
            return values().firstOrNull { it.wireValue == value } ?: STANDARD
        }
    }
}

enum class RuleAction(val wireValue: String) {
    ALLOW("allow"),
    BLOCK("block"),
    BYPASS_ZERO_TOUCH("bypass_zero_touch")
}

data class CategoryInfo(
    val id: String,
    val label: String,
    val defaultStrictOnly: Boolean,
    val dataCollected: List<String>
)

data class TrackerDomainRule(
    val domain: String,
    val category: String,
    val owner: String,
    val strictOnly: Boolean = false,
    val excludeOwners: Set<String> = emptySet()
)

data class RuleDecision(
    val action: RuleAction,
    val reason: String,
    val matchedDomain: String? = null,
    val category: String = "",
    val categoryLabel: String = "",
    val owner: String = "",
    val dataCollected: List<String> = emptyList(),
    val matchedViaCname: Boolean = false
)

data class TrafficEvent(
    val timestampMs: Long,
    val packageName: String,
    val appLabel: String,
    val domain: String,
    val remoteIp: String,
    val remotePort: Int,
    val protocol: String,
    val action: String,
    val category: String,
    val owner: String,
    val reason: String,
    val dataCollected: String,
    val viaCname: Boolean
) {
    fun toMap(): Map<String, Any> = mapOf(
        "timestampMs" to timestampMs,
        "packageName" to packageName,
        "appLabel" to appLabel,
        "domain" to domain,
        "remoteIp" to remoteIp,
        "remotePort" to remotePort,
        "protocol" to protocol,
        "action" to action,
        "category" to category,
        "owner" to owner,
        "reason" to reason,
        "dataCollected" to dataCollected,
        "viaCname" to viaCname
    )
}

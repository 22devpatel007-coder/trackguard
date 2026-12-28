package com.trackguard.app.core

/**
 * O(k) domain rule evaluation engine (where k = number of labels in the domain).
 * Zero regex execution on the hot packet path.
 *
 * Evaluation precedence:
 * 1. Zero-Touch Payment/UPI bypass (normally already excluded at OS TUN builder level)
 * 2. App mode = BYPASS or global protection paused
 * 3. App mode = FIREWALL (block 100% of network traffic for this app)
 * 4. User custom domain allowlist
 * 5. Safe Push / Connectivity allowlist (FCM, connectivitycheck, NPCI)
 * 6. User custom domain blocklist
 * 7. Active tracker/ad/analytics/malware domain rules (exact + suffix match)
 *    - Checks primary domain first, then any CNAME chain entries (defeats CNAME cloaking!)
 *    - Respects excludeOwners (e.g. graph.facebook.com blocked for Flipkart, allowed for Instagram)
 *    - Respects category toggles and STANDARD vs STRICT mode
 * 8. Default ALLOW
 */
class RuleEngine(
    categories: Map<String, CategoryInfo>,
    trackerRules: List<TrackerDomainRule>,
    safeAllowlist: Set<String>,
    dohBootstrapIps: Set<String>
) {
    @Volatile
    private var snapshot: Snapshot = buildSnapshot(
        categories = categories,
        trackerRules = trackerRules,
        safeAllowlist = safeAllowlist,
        dohBootstrapIps = dohBootstrapIps,
        globalMode = ProtectionMode.STANDARD,
        enabledCategories = categories.keys,
        userAllowDomains = emptySet(),
        userBlockDomains = emptySet(),
        zeroTouchPackages = SafeBypassDefaults.ZERO_TOUCH_PAYMENT_PACKAGES,
        perAppModes = emptyMap(),
        pausedUntilMs = 0L
    )

    private class Snapshot(
        val categories: Map<String, CategoryInfo>,
        val rulesByDomain: Map<String, TrackerDomainRule>,
        val safeAllowDomains: Set<String>,
        val dohBootstrapIps: Set<String>,
        val globalMode: ProtectionMode,
        val enabledCategories: Set<String>,
        val userAllowDomains: Set<String>,
        val userBlockDomains: Set<String>,
        val zeroTouchPackages: Set<String>,
        val perAppModes: Map<String, ProtectionMode>,
        val pausedUntilMs: Long
    )

    fun updateRules(
        categories: Map<String, CategoryInfo>,
        trackerRules: List<TrackerDomainRule>,
        safeAllowlist: Set<String>,
        dohBootstrapIps: Set<String>
    ) {
        val prev = snapshot
        snapshot = buildSnapshot(
            categories = categories,
            trackerRules = trackerRules,
            safeAllowlist = safeAllowlist,
            dohBootstrapIps = dohBootstrapIps,
            globalMode = prev.globalMode,
            enabledCategories = prev.enabledCategories.ifEmpty { categories.keys },
            userAllowDomains = prev.userAllowDomains,
            userBlockDomains = prev.userBlockDomains,
            zeroTouchPackages = prev.zeroTouchPackages,
            perAppModes = prev.perAppModes,
            pausedUntilMs = prev.pausedUntilMs
        )
    }

    fun updatePolicy(
        globalMode: ProtectionMode,
        enabledCategories: Set<String>,
        userAllowDomains: Set<String>,
        userBlockDomains: Set<String>,
        zeroTouchPackages: Set<String>,
        perAppModes: Map<String, ProtectionMode>,
        pausedUntilMs: Long
    ) {
        val prev = snapshot
        snapshot = Snapshot(
            categories = prev.categories,
            rulesByDomain = prev.rulesByDomain,
            safeAllowDomains = prev.safeAllowDomains,
            dohBootstrapIps = prev.dohBootstrapIps,
            globalMode = globalMode,
            enabledCategories = enabledCategories.toSet(),
            userAllowDomains = userAllowDomains.map { normalizeDomain(it) }.filter { it.isNotEmpty() }.toSet(),
            userBlockDomains = userBlockDomains.map { normalizeDomain(it) }.filter { it.isNotEmpty() }.toSet(),
            zeroTouchPackages = zeroTouchPackages.toSet(),
            perAppModes = perAppModes.toMap(),
            pausedUntilMs = pausedUntilMs
        )
    }

    fun isPaused(nowMs: Long = System.currentTimeMillis()): Boolean {
        val until = snapshot.pausedUntilMs
        return until > 0L && nowMs < until
    }

    fun isDohBootstrapIp(ip: String): Boolean = ip in snapshot.dohBootstrapIps

    fun shouldBlockQuic(packageName: String?, nowMs: Long = System.currentTimeMillis()): Boolean {
        val s = snapshot
        if (s.pausedUntilMs > nowMs) return false
        if (packageName != null && packageName in s.zeroTouchPackages) return false
        val mode = effectiveMode(s, packageName)
        return mode != ProtectionMode.BYPASS
    }

    fun shouldBlockDot(packageName: String?, nowMs: Long = System.currentTimeMillis()): Boolean {
        val s = snapshot
        if (s.pausedUntilMs > nowMs) return false
        if (packageName != null && packageName in s.zeroTouchPackages) return false
        val mode = effectiveMode(s, packageName)
        return mode == ProtectionMode.STRICT || mode == ProtectionMode.FIREWALL
    }

    fun effectiveMode(packageName: String?): ProtectionMode = effectiveMode(snapshot, packageName)

    private fun effectiveMode(s: Snapshot, packageName: String?): ProtectionMode {
        if (packageName != null) {
            if (packageName in s.zeroTouchPackages) return ProtectionMode.BYPASS
            s.perAppModes[packageName]?.let { return it }
        }
        return s.globalMode
    }

    /**
     * Evaluate whether a connection/request should be allowed or blocked.
     *
     * @param packageName Android package name attributed via getConnectionOwnerUid(), or null for system/netd DNS.
     * @param primaryDomain Domain from TLS SNI, HTTP Host, or DNS QNAME.
     * @param cnameChain Optional CNAME targets from DNS response (catches CNAME cloaking!).
     * @param isGlobalDnsOnly True when evaluating at DNS layer where UID is netd (0/1052);
     *                        in that case only block if the rule applies universally without per-app exceptions.
     */
    fun evaluate(
        packageName: String?,
        primaryDomain: String?,
        cnameChain: List<String> = emptyList(),
        isGlobalDnsOnly: Boolean = false,
        nowMs: Long = System.currentTimeMillis()
    ): RuleDecision {
        val s = snapshot

        // 1. Hard Zero-Touch safety guarantee
        if (packageName != null && packageName in s.zeroTouchPackages) {
            return RuleDecision(
                action = RuleAction.BYPASS_ZERO_TOUCH,
                reason = "Zero-Touch Payment/UPI bypass"
            )
        }

        // 2. Temporary pause (e.g. "Pause 5 min for payment")
        if (s.pausedUntilMs > nowMs) {
            return RuleDecision(action = RuleAction.ALLOW, reason = "Protection paused")
        }

        val mode = effectiveMode(s, packageName)

        // 3. Per-app Bypass
        if (!isGlobalDnsOnly && mode == ProtectionMode.BYPASS) {
            return RuleDecision(action = RuleAction.ALLOW, reason = "App bypass enabled")
        }

        // 4. Per-app total Firewall Block
        if (!isGlobalDnsOnly && mode == ProtectionMode.FIREWALL) {
            return RuleDecision(
                action = RuleAction.BLOCK,
                reason = "Firewall: all internet blocked for this app",
                matchedDomain = primaryDomain,
                category = "firewall",
                categoryLabel = "Firewall Block",
                owner = "User Rule",
                dataCollected = listOf("All outbound network access blocked")
            )
        }

        val normalizedPrimary = normalizeDomain(primaryDomain)
        val candidates = ArrayList<Pair<String, Boolean>>(1 + cnameChain.size)
        if (normalizedPrimary.isNotEmpty()) candidates.add(normalizedPrimary to false)
        for (cname in cnameChain) {
            val norm = normalizeDomain(cname)
            if (norm.isNotEmpty() && norm != normalizedPrimary) {
                candidates.add(norm to true)
            }
        }

        if (candidates.isEmpty()) {
            return RuleDecision(action = RuleAction.ALLOW, reason = "No domain metadata")
        }

        // 5. User custom Allowlist overrides everything except Firewall
        for ((domain, _) in candidates) {
            matchSuffix(domain, s.userAllowDomains)?.let { matched ->
                return RuleDecision(
                    action = RuleAction.ALLOW,
                    reason = "User allowlist",
                    matchedDomain = matched
                )
            }
        }

        // 6. Safe Push / Connectivity Allowlist (protects WhatsApp, bank OTP alerts, FCM)
        for ((domain, _) in candidates) {
            matchSuffix(domain, s.safeAllowDomains)?.let { matched ->
                return RuleDecision(
                    action = RuleAction.ALLOW,
                    reason = "Safe push / system connectivity",
                    matchedDomain = matched
                )
            }
        }

        // 7. User custom Blocklist
        for ((domain, viaCname) in candidates) {
            matchSuffix(domain, s.userBlockDomains)?.let { matched ->
                if (isGlobalDnsOnly && hasAnyBypassedApps(s)) {
                    return RuleDecision(
                        action = RuleAction.ALLOW,
                        reason = "Deferred to per-app inspection"
                    )
                }
                return RuleDecision(
                    action = RuleAction.BLOCK,
                    reason = if (viaCname) "Custom blocklist (via CNAME $matched)" else "Custom blocklist",
                    matchedDomain = matched,
                    category = "custom",
                    categoryLabel = "Custom Rule",
                    owner = "User Rule",
                    dataCollected = listOf("Blocked by your custom domain rule"),
                    matchedViaCname = viaCname
                )
            }
        }

        // 8. Active tracker/ad/analytics/malware rules (exact + suffix + CNAME chain)
        val isStrict = mode == ProtectionMode.STRICT
        for ((domain, viaCname) in candidates) {
            val rule = matchRuleSuffix(domain, s.rulesByDomain) ?: continue

            // Respect per-app owner exclusions (e.g., graph.facebook.com allowed in Instagram!)
            if (isGlobalDnsOnly && rule.excludeOwners.isNotEmpty()) {
                return RuleDecision(
                    action = RuleAction.ALLOW,
                    reason = "Deferred to per-app UID inspection"
                )
            }
            if (packageName != null && packageName in rule.excludeOwners) {
                return RuleDecision(
                    action = RuleAction.ALLOW,
                    reason = "Required first-party domain for ${rule.owner}",
                    matchedDomain = rule.domain,
                    owner = rule.owner
                )
            }

            // If evaluated at DNS layer and user has ANY per-app bypasses, defer to TCP/UDP UID layer
            if (isGlobalDnsOnly && hasAnyBypassedApps(s)) {
                return RuleDecision(
                    action = RuleAction.ALLOW,
                    reason = "Deferred to per-app UID inspection"
                )
            }

            val cat = s.categories[rule.category]
            if (rule.category !in s.enabledCategories) continue

            val strictOnly = rule.strictOnly || (cat?.defaultStrictOnly == true)
            if (strictOnly && !isStrict) continue

            val label = cat?.label ?: rule.category
            val data = cat?.dataCollected ?: emptyList()
            val reason = buildString {
                append(label)
                if (rule.owner.isNotEmpty()) append(" • ").append(rule.owner)
                if (viaCname) append(" (CNAME cloaking)")
            }

            return RuleDecision(
                action = RuleAction.BLOCK,
                reason = reason,
                matchedDomain = rule.domain,
                category = rule.category,
                categoryLabel = label,
                owner = rule.owner,
                dataCollected = data,
                matchedViaCname = viaCname
            )
        }

        return RuleDecision(action = RuleAction.ALLOW, reason = "No matching block rule")
    }

    /** Quickly check whether a domain matches ANY known tracker (for UI insights even if allowed). */
    fun lookupDomainInfo(domain: String): TrackerDomainRule? {
        val norm = normalizeDomain(domain)
        if (norm.isEmpty()) return null
        return matchRuleSuffix(norm, snapshot.rulesByDomain)
    }

    fun getCategories(): Map<String, CategoryInfo> = snapshot.categories

    fun getRuleCount(): Int = snapshot.rulesByDomain.size

    private fun hasAnyBypassedApps(s: Snapshot): Boolean {
        return s.perAppModes.values.any { it == ProtectionMode.BYPASS }
    }

    private fun matchSuffix(domain: String, set: Set<String>): String? {
        if (set.isEmpty()) return null
        var current = domain
        while (true) {
            if (current in set) return current
            val dot = current.indexOf('.')
            if (dot < 0 || dot >= current.length - 1) return null
            current = current.substring(dot + 1)
        }
    }

    private fun matchRuleSuffix(domain: String, map: Map<String, TrackerDomainRule>): TrackerDomainRule? {
        if (map.isEmpty()) return null
        var current = domain
        while (true) {
            val hit = map[current]
            if (hit != null) return hit
            val dot = current.indexOf('.')
            if (dot < 0 || dot >= current.length - 1) return null
            current = current.substring(dot + 1)
        }
    }

    private fun buildSnapshot(
        categories: Map<String, CategoryInfo>,
        trackerRules: List<TrackerDomainRule>,
        safeAllowlist: Set<String>,
        dohBootstrapIps: Set<String>,
        globalMode: ProtectionMode,
        enabledCategories: Set<String>,
        userAllowDomains: Set<String>,
        userBlockDomains: Set<String>,
        zeroTouchPackages: Set<String>,
        perAppModes: Map<String, ProtectionMode>,
        pausedUntilMs: Long
    ): Snapshot {
        val byDomain = HashMap<String, TrackerDomainRule>(trackerRules.size * 2)
        for (rule in trackerRules) {
            val norm = normalizeDomain(rule.domain)
            if (norm.isNotEmpty()) {
                byDomain[norm] = rule.copy(domain = norm)
            }
        }
        val mergedSafe = HashSet<String>(SafeBypassDefaults.DEFAULT_SAFE_ALLOWLIST.size + safeAllowlist.size)
        for (d in SafeBypassDefaults.DEFAULT_SAFE_ALLOWLIST) mergedSafe.add(normalizeDomain(d))
        for (d in safeAllowlist) {
            val n = normalizeDomain(d)
            if (n.isNotEmpty()) mergedSafe.add(n)
        }
        return Snapshot(
            categories = categories.toMap(),
            rulesByDomain = byDomain,
            safeAllowDomains = mergedSafe,
            dohBootstrapIps = dohBootstrapIps.toSet(),
            globalMode = globalMode,
            enabledCategories = enabledCategories.toSet(),
            userAllowDomains = userAllowDomains.toSet(),
            userBlockDomains = userBlockDomains.toSet(),
            zeroTouchPackages = zeroTouchPackages.toSet(),
            perAppModes = perAppModes.toMap(),
            pausedUntilMs = pausedUntilMs
        )
    }

    companion object {
        fun normalizeDomain(raw: String?): String {
            if (raw.isNullOrBlank()) return ""
            var d = raw.trim().lowercase()
            while (d.endsWith('.')) d = d.dropLast(1)
            while (d.startsWith('.')) d = d.drop(1)
            return d
        }
    }
}

package com.trackguard.app.net

/**
 * Thread-safe LRU TTL cache mapping resolved IPv4/IPv6 addresses to their queried
 * domain name + full CNAME chain.
 *
 * Solves Android's netd shared-DNS attribution trap AND catches CNAME-cloaked trackers.
 * Tracks [isShared] when multiple distinct domains resolve to the same CDN IP so callers
 * can require TLS SNI verification instead of falsely blocking legitimate shared-CDN apps.
 */
class DnsCache(private val maxEntries: Int = 2048) {

    data class CacheEntry(
        val domain: String,
        val cnameChain: List<String>,
        val expiresAtMs: Long,
        val isShared: Boolean
    )

    private val map = object : LinkedHashMap<String, CacheEntry>(256, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, CacheEntry>?): Boolean {
            return size > maxEntries
        }
    }

    @Synchronized
    fun put(ip: String, domain: String, cnameChain: List<String>, ttlSeconds: Long, nowMs: Long = System.currentTimeMillis()) {
        val norm = domain.trim().lowercase().trimEnd('.')
        if (ip.isEmpty() || norm.isEmpty()) return
        val expires = nowMs + (ttlSeconds.coerceIn(30L, 3600L) * 1000L)
        val existing = map[ip]
        val isShared = existing != null &&
            existing.expiresAtMs > nowMs &&
            !existing.domain.equals(norm, ignoreCase = true)
        map[ip] = CacheEntry(
            domain = norm,
            cnameChain = cnameChain.map { it.trim().lowercase().trimEnd('.') }.filter { it.isNotEmpty() },
            expiresAtMs = expires,
            isShared = isShared
        )
    }

    @Synchronized
    fun get(ip: String, nowMs: Long = System.currentTimeMillis()): CacheEntry? {
        val entry = map[ip] ?: return null
        if (entry.expiresAtMs <= nowMs) {
            map.remove(ip)
            return null
        }
        return entry
    }

    @Synchronized
    fun clear() {
        map.clear()
    }

    @Synchronized
    fun size(): Int = map.size
}

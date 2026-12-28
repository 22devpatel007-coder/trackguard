package com.trackguard.app.core

import android.content.Context
import org.json.JSONObject
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL

/**
 * Loads bundled offline tracker rules from assets/blocklists/trackers_core.json
 * and merges optional user-triggered external hosts/domain blocklists atomically.
 *
 * TrackGuard NEVER downloads anything automatically without the user tapping Refresh.
 */
class BlocklistStore(private val context: Context) {

    data class LoadedBlocklist(
        val version: String,
        val categories: Map<String, CategoryInfo>,
        val rules: List<TrackerDomainRule>,
        val safeAllowlist: Set<String>,
        val dohBootstrapIps: Set<String>,
        val externalDomainCount: Int
    )

    private val externalFile: File
        get() = File(File(context.filesDir, "blocklists").apply { mkdirs() }, "external_domains.txt")

    fun load(): LoadedBlocklist {
        val rawJson = context.assets.open("blocklists/trackers_core.json").bufferedReader().use { it.readText() }
        val root = JSONObject(rawJson)
        val version = root.optString("version", "unknown")

        val categories = LinkedHashMap<String, CategoryInfo>()
        val catsObj = root.optJSONObject("categories")
        if (catsObj != null) {
            val keys = catsObj.keys()
            while (keys.hasNext()) {
                val id = keys.next()
                val obj = catsObj.getJSONObject(id)
                val dataArr = obj.optJSONArray("dataCollected")
                val dataList = mutableListOf<String>()
                if (dataArr != null) {
                    for (i in 0 until dataArr.length()) dataList.add(dataArr.getString(i))
                }
                categories[id] = CategoryInfo(
                    id = id,
                    label = obj.optString("label", id),
                    defaultStrictOnly = obj.optBoolean("defaultStrictOnly", false),
                    dataCollected = dataList
                )
            }
        }

        val safeAllow = HashSet<String>()
        val safeArr = root.optJSONArray("safeAllowlist")
        if (safeArr != null) {
            for (i in 0 until safeArr.length()) {
                safeAllow.add(RuleEngine.normalizeDomain(safeArr.getString(i)))
            }
        }

        val dohIps = HashSet<String>()
        val dohArr = root.optJSONArray("dohBootstrapIps")
        if (dohArr != null) {
            for (i in 0 until dohArr.length()) dohIps.add(dohArr.getString(i).trim())
        }

        val rules = ArrayList<TrackerDomainRule>(512)
        val seen = HashSet<String>(512)
        val domainsArr = root.optJSONArray("domains")
        if (domainsArr != null) {
            for (i in 0 until domainsArr.length()) {
                val obj = domainsArr.getJSONObject(i)
                val domain = RuleEngine.normalizeDomain(obj.optString("domain"))
                if (domain.isEmpty()) continue
                val excludeOwners = HashSet<String>()
                val exArr = obj.optJSONArray("excludeOwners")
                if (exArr != null) {
                    for (j in 0 until exArr.length()) excludeOwners.add(exArr.getString(j))
                }
                seen.add(domain)
                rules.add(
                    TrackerDomainRule(
                        domain = domain,
                        category = obj.optString("category", "ads_retargeting"),
                        owner = obj.optString("owner", ""),
                        strictOnly = obj.optBoolean("defaultStrictOnly", false),
                        excludeOwners = excludeOwners
                    )
                )
            }
        }

        var externalCount = 0
        if (externalFile.exists()) {
            try {
                externalFile.forEachLine { line ->
                    val parsed = parseHostsOrDomainLine(line) ?: return@forEachLine
                    if (parsed !in seen && parsed !in safeAllow) {
                        seen.add(parsed)
                        externalCount++
                        rules.add(
                            TrackerDomainRule(
                                domain = parsed,
                                category = "ads_retargeting",
                                owner = "Community List",
                                strictOnly = false
                            )
                        )
                    }
                }
            } catch (_: Exception) {
                // Keep core bundled list intact if external cache is unreadable.
            }
        }

        return LoadedBlocklist(
            version = version,
            categories = categories,
            rules = rules,
            safeAllowlist = safeAllow,
            dohBootstrapIps = dohIps,
            externalDomainCount = externalCount
        )
    }

    /**
     * Optional user-triggered HTTPS blocklist refresh (atomic write; keeps old list on any error).
     * Accepts standard hosts files ("0.0.0.0 tracker.com") or plain domain lists.
     */
    fun refreshFromUrls(urls: List<String> = DEFAULT_UPDATE_URLS): Result<Int> {
        val collected = LinkedHashSet<String>()
        var lastError: Exception? = null

        for (rawUrl in urls) {
            var conn: HttpURLConnection? = null
            try {
                val url = URL(rawUrl)
                if (!url.protocol.equals("https", ignoreCase = true)) {
                    throw SecurityException("Only HTTPS blocklist URLs are permitted")
                }
                conn = (url.openConnection() as HttpURLConnection).apply {
                    connectTimeout = 10_000
                    readTimeout = 20_000
                    requestMethod = "GET"
                    setRequestProperty("User-Agent", "TrackGuard-Android/1.0")
                }
                if (conn.responseCode in 200..299) {
                    BufferedReader(InputStreamReader(conn.inputStream)).use { reader ->
                        var line: String?
                        while (reader.readLine().also { line = it } != null && collected.size < MAX_EXTERNAL_DOMAINS) {
                            parseHostsOrDomainLine(line!!)?.let { collected.add(it) }
                        }
                    }
                }
            } catch (e: Exception) {
                lastError = e
            } finally {
                conn?.disconnect()
            }
        }

        if (collected.size < 100) {
            return Result.failure(lastError ?: IllegalStateException("Downloaded list had too few valid domains (${collected.size})"))
        }

        return try {
            val tmp = File(externalFile.parentFile, "external_domains.txt.tmp")
            tmp.bufferedWriter().use { writer ->
                for (d in collected) {
                    writer.write(d)
                    writer.newLine()
                }
            }
            if (!tmp.renameTo(externalFile)) {
                tmp.copyTo(externalFile, overwrite = true)
                tmp.delete()
            }
            Result.success(collected.size)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    companion object {
        const val MAX_EXTERNAL_DOMAINS = 60_000

        /** Public open-source ad & tracker lists (user-triggered HTTPS only). */
        val DEFAULT_UPDATE_URLS = listOf(
            "https://pgl.yoyo.org/adservers/serverlist.php?hostformat=plain&showintro=0&mimetype=plaintext",
            "https://raw.githubusercontent.com/StevenBlack/hosts/master/hosts"
        )

        private val DOMAIN_REGEX = Regex("^[a-z0-9]([a-z0-9-]{0,61}[a-z0-9])?(\\.[a-z0-9]([a-z0-9-]{0,61}[a-z0-9])?)+$")

        fun parseHostsOrDomainLine(raw: String): String? {
            var line = raw.substringBefore('#').trim()
            if (line.isEmpty()) return null
            if (line.startsWith("0.0.0.0 ") || line.startsWith("127.0.0.1 ") || line.startsWith("0.0.0.0\t") || line.startsWith("127.0.0.1\t")) {
                line = line.split(Regex("\\s+"), limit = 2).getOrNull(1)?.trim() ?: return null
            }
            // Skip comments, adblock syntax headers, and localhost entries
            if (line.startsWith("!") || line.startsWith("[") || line.contains("/") || line.contains("*")) return null
            val norm = RuleEngine.normalizeDomain(line)
            if (norm == "localhost" || norm == "localhost.localdomain" || norm.endsWith(".local")) return null
            return if (DOMAIN_REGEX.matches(norm)) norm else null
        }
    }
}

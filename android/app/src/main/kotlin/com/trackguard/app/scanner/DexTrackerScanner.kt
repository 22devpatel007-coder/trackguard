package com.trackguard.app.scanner

import android.content.Context
import android.content.pm.ApplicationInfo
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.util.concurrent.ConcurrentHashMap
import java.util.zip.ZipFile

/**
 * 100% On-Device Exodus-style static DEX tracker scanner.
 *
 * Inspects classes*.dex string bytes directly inside an installed app's APK
 * (and split APKs if present) without uploading the APK anywhere.
 * Results are cached in memory by (packageName + apkTimestamp).
 */
class DexTrackerScanner(private val context: Context) {

    data class SdkSignature(
        val name: String,
        val prefixBytes: ByteArray,
        val category: String,
        val dataCollected: List<String>
    )

    data class DetectedTracker(
        val name: String,
        val category: String,
        val dataCollected: List<String>
    ) {
        fun toMap(): Map<String, Any> = mapOf(
            "name" to name,
            "category" to category,
            "dataCollected" to dataCollected
        )
    }

    private val signatures: List<SdkSignature> by lazy { loadSignatures() }
    private val cache = ConcurrentHashMap<String, Pair<Long, List<DetectedTracker>>>()

    private fun loadSignatures(): List<SdkSignature> {
        return try {
            val raw = context.assets.open("blocklists/sdk_signatures.json").bufferedReader().use { it.readText() }
            val root = JSONObject(raw)
            val arr = root.optJSONArray("signatures") ?: return emptyList()
            val list = ArrayList<SdkSignature>(arr.length())
            for (i in 0 until arr.length()) {
                val obj = arr.getJSONObject(i)
                val prefix = obj.optString("prefix").trim()
                if (prefix.isEmpty()) continue
                val dataArr = obj.optJSONArray("dataCollected")
                val dataList = ArrayList<String>()
                if (dataArr != null) {
                    for (j in 0 until dataArr.length()) dataList.add(dataArr.getString(j))
                }
                list.add(
                    SdkSignature(
                        name = obj.optString("name", prefix),
                        prefixBytes = prefix.toByteArray(Charsets.US_ASCII),
                        category = obj.optString("category", "Tracker"),
                        dataCollected = dataList
                    )
                )
            }
            list
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun scanApp(appInfo: ApplicationInfo, lastUpdateTime: Long): List<DetectedTracker> {
        val pkg = appInfo.packageName
        cache[pkg]?.let { (ts, cached) ->
            if (ts == lastUpdateTime) return cached
        }

        val apkPaths = ArrayList<String>()
        appInfo.sourceDir?.let { apkPaths.add(it) }
        appInfo.splitSourceDirs?.forEach { apkPaths.add(it) }

        val found = LinkedHashMap<String, DetectedTracker>()
        val remaining = signatures.toMutableList()

        for (path in apkPaths) {
            if (remaining.isEmpty()) break
            try {
                ZipFile(path).use { zip ->
                    val entries = zip.entries()
                    while (entries.hasMoreElements() && remaining.isNotEmpty()) {
                        val entry = entries.nextElement()
                        val name = entry.name
                        if (!name.startsWith("classes") || !name.endsWith(".dex")) continue
                        if (entry.size > MAX_DEX_BYTES) continue

                        val bytes = zip.getInputStream(entry).use { input ->
                            val out = ByteArrayOutputStream(entry.size.coerceAtLeast(1024).toInt().coerceAtMost(MAX_DEX_BYTES.toInt()))
                            val buf = ByteArray(16_384)
                            var total = 0
                            while (true) {
                                val r = input.read(buf)
                                if (r <= 0) break
                                total += r
                                if (total > MAX_DEX_BYTES) break
                                out.write(buf, 0, r)
                            }
                            out.toByteArray()
                        }

                        val it = remaining.iterator()
                        while (it.hasNext()) {
                            val sig = it.next()
                            if (indexOfBytes(bytes, sig.prefixBytes) >= 0) {
                                found[sig.name] = DetectedTracker(
                                    name = sig.name,
                                    category = sig.category,
                                    dataCollected = sig.dataCollected
                                )
                                it.remove()
                            }
                        }
                    }
                }
            } catch (_: Exception) {
                // Skip unreadable split or protected system APKs gracefully.
            }
        }

        val result = found.values.toList()
        cache[pkg] = lastUpdateTime to result
        return result
    }

    /** Fast ASCII byte-sequence search inside DEX binary buffer. */
    private fun indexOfBytes(haystack: ByteArray, needle: ByteArray): Int {
        if (needle.isEmpty()) return 0
        if (needle.size > haystack.size) return -1
        val first = needle[0]
        val max = haystack.size - needle.size
        var i = 0
        while (i <= max) {
            while (i <= max && haystack[i] != first) i++
            if (i <= max) {
                var j = 1
                while (j < needle.size && haystack[i + j] == needle[j]) j++
                if (j == needle.size) return i
                i++
            }
        }
        return -1
    }

    companion object {
        private const val MAX_DEX_BYTES = 20L * 1024L * 1024L // 20 MB cap per dex
    }
}

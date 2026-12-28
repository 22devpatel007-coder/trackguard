package com.trackguard.app.scanner

import android.content.Context
import android.content.pm.ApplicationInfo
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.zip.ZipFile

/**
 * Fast, OOM-safe, 100% On-Device Exodus-style static DEX tracker scanner.
 *
 * Optimizations to prevent UI hangs on real phones with 100+ apps:
 * - Single-pass prefix scan instead of looping 45x over each multi-MB DEX file.
 * - Skips non-code split APKs (ABI/density/language splits like split_config.arm64_v8a.apk).
 * - Caps per-DEX read size (8 MB) and DEX files scanned per app (6).
 * - Catches Throwable (including OutOfMemoryError) per DEX/APK so one huge game never stalls all apps.
 * - Persists scan results on disk keyed by (packageName, lastUpdateTime) so future opens are instant.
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
    private val signaturesByName: Map<String, SdkSignature> by lazy {
        signatures.associateBy { it.name }
    }
    private val cacheFile: File
        get() = File(context.filesDir, "dex_tracker_cache.json")

    private val cache = ConcurrentHashMap<String, Pair<Long, List<DetectedTracker>>>()

    @Volatile
    private var cacheLoaded = false

    @Volatile
    private var cacheDirty = false

    private fun ensureCacheLoaded() {
        if (cacheLoaded) return
        synchronized(this) {
            if (cacheLoaded) return
            cacheLoaded = true
            try {
                if (!cacheFile.exists()) return
                val root = JSONObject(cacheFile.readText())
                val keys = root.keys()
                val byName = signaturesByName
                while (keys.hasNext()) {
                    val pkg = keys.next()
                    val obj = root.optJSONObject(pkg) ?: continue
                    val ts = obj.optLong("ts", 0L)
                    val arr = obj.optJSONArray("t") ?: JSONArray()
                    val list = ArrayList<DetectedTracker>(arr.length())
                    for (i in 0 until arr.length()) {
                        val name = arr.optString(i)
                        val sig = byName[name]
                        if (sig != null) {
                            list.add(DetectedTracker(sig.name, sig.category, sig.dataCollected))
                        }
                    }
                    cache[pkg] = ts to list
                }
            } catch (_: Throwable) {
                // Ignore corrupt cache and rebuild cleanly.
            }
        }
    }

    fun persistCacheIfDirty() {
        if (!cacheDirty) return
        cacheDirty = false
        try {
            val root = JSONObject()
            for ((pkg, pair) in cache) {
                val arr = JSONArray()
                for (t in pair.second) arr.put(t.name)
                val obj = JSONObject()
                obj.put("ts", pair.first)
                obj.put("t", arr)
                root.put(pkg, obj)
            }
            val tmp = File(cacheFile.parentFile, "dex_tracker_cache.json.tmp")
            tmp.writeText(root.toString())
            if (!tmp.renameTo(cacheFile)) {
                tmp.copyTo(cacheFile, overwrite = true)
                tmp.delete()
            }
        } catch (_: Throwable) {
            // Non-critical optimization cache.
        }
    }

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
        } catch (_: Throwable) {
            emptyList()
        }
    }

    fun getCachedTrackers(packageName: String, lastUpdateTime: Long): List<DetectedTracker> {
        ensureCacheLoaded()
        val hit = cache[packageName] ?: return emptyList()
        return if (hit.first == lastUpdateTime) hit.second else emptyList()
    }

    fun scanApp(appInfo: ApplicationInfo, lastUpdateTime: Long): List<DetectedTracker> {
        ensureCacheLoaded()
        val pkg = appInfo.packageName
        cache[pkg]?.let { (ts, cached) ->
            if (ts == lastUpdateTime) return cached
        }

        val apkPaths = ArrayList<String>(4)
        appInfo.sourceDir?.let { apkPaths.add(it) }
        appInfo.splitSourceDirs?.forEach { splitPath ->
            if (isCodeSplitApk(splitPath)) {
                apkPaths.add(splitPath)
            }
        }

        val found = LinkedHashMap<String, DetectedTracker>()
        val allSigs = signatures
        if (allSigs.isEmpty()) return emptyList()

        // Bucket signatures by their first character AFTER "Lcom/" or "Lio/" for fast single-pass lookup.
        val sigByKey = HashMap<Int, MutableList<SdkSignature>>(32)
        val remainingNames = HashSet<String>(allSigs.size * 2)
        for (sig in allSigs) {
            remainingNames.add(sig.name)
            val key = signatureBucketKey(sig.prefixBytes)
            sigByKey.getOrPut(key) { ArrayList() }.add(sig)
        }

        var dexScannedCount = 0
        for (path in apkPaths) {
            if (remainingNames.isEmpty() || dexScannedCount >= MAX_DEX_FILES_PER_APP) break
            try {
                ZipFile(path).use { zip ->
                    val entries = zip.entries()
                    while (entries.hasMoreElements() && remainingNames.isNotEmpty() && dexScannedCount < MAX_DEX_FILES_PER_APP) {
                        val entry = entries.nextElement()
                        val name = entry.name
                        if (!name.startsWith("classes") || !name.endsWith(".dex")) continue
                        if (entry.size > MAX_DEX_BYTES) continue
                        dexScannedCount++

                        val bytes = try {
                            zip.getInputStream(entry).use { input ->
                                val cap = entry.size.coerceIn(1024L, MAX_DEX_BYTES).toInt()
                                val out = ByteArrayOutputStream(cap)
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
                        } catch (_: Throwable) {
                            continue
                        }

                        scanBufferSinglePass(bytes, sigByKey, remainingNames, found)
                    }
                }
            } catch (_: Throwable) {
                // Skip unreadable, protected, or oversized APK/DEX gracefully.
            }
        }

        val result = found.values.toList()
        cache[pkg] = lastUpdateTime to result
        cacheDirty = true
        return result
    }

    /**
     * Single-pass DEX scanner:
     * Only inspects positions starting with "Lcom/" or "Lio/", jumping straight
     * to matching candidate bucket — ~30x faster than scanning 45 times per DEX.
     */
    private fun scanBufferSinglePass(
        buf: ByteArray,
        buckets: Map<Int, MutableList<SdkSignature>>,
        remainingNames: HashSet<String>,
        found: LinkedHashMap<String, DetectedTracker>
    ) {
        val len = buf.size
        var i = 0
        val limit = len - 8
        while (i < limit && remainingNames.isNotEmpty()) {
            if (buf[i] != BYTE_L) {
                i++
                continue
            }
            val b1 = buf[i + 1]
            val bucketKey = when {
                b1 == BYTE_c && buf[i + 2] == BYTE_o && buf[i + 3] == BYTE_m && buf[i + 4] == BYTE_SLASH -> {
                    (BYTE_c.toInt() shl 8) or (buf[i + 5].toInt() and 0xFF)
                }
                b1 == BYTE_i && buf[i + 2] == BYTE_o && buf[i + 3] == BYTE_SLASH -> {
                    (BYTE_i.toInt() shl 8) or (buf[i + 4].toInt() and 0xFF)
                }
                else -> {
                    i++
                    continue
                }
            }

            val candidates = buckets[bucketKey]
            if (candidates != null) {
                for (sig in candidates) {
                    if (sig.name !in remainingNames) continue
                    val needle = sig.prefixBytes
                    if (i + needle.size <= len && matchesAt(buf, i, needle)) {
                        found[sig.name] = DetectedTracker(
                            name = sig.name,
                            category = sig.category,
                            dataCollected = sig.dataCollected
                        )
                        remainingNames.remove(sig.name)
                    }
                }
            }
            i += 4
        }
    }

    private fun signatureBucketKey(prefix: ByteArray): Int {
        return when {
            prefix.size >= 6 && prefix[0] == BYTE_L && prefix[1] == BYTE_c && prefix[2] == BYTE_o && prefix[3] == BYTE_m && prefix[4] == BYTE_SLASH -> {
                (BYTE_c.toInt() shl 8) or (prefix[5].toInt() and 0xFF)
            }
            prefix.size >= 5 && prefix[0] == BYTE_L && prefix[1] == BYTE_i && prefix[2] == BYTE_o && prefix[3] == BYTE_SLASH -> {
                (BYTE_i.toInt() shl 8) or (prefix[4].toInt() and 0xFF)
            }
            else -> 0
        }
    }

    private fun matchesAt(haystack: ByteArray, offset: Int, needle: ByteArray): Boolean {
        for (j in 1 until needle.size) {
            if (haystack[offset + j] != needle[j]) return false
        }
        return true
    }

    /** Skip resource/ABI/language split APKs — they contain no classes*.dex files. */
    private fun isCodeSplitApk(path: String): Boolean {
        val fileName = path.substringAfterLast('/').lowercase()
        if (fileName.startsWith("split_config.")) return false
        return fileName.endsWith(".apk")
    }

    companion object {
        private const val MAX_DEX_BYTES = 8L * 1024L * 1024L // 8 MB safe cap per dex
        private const val MAX_DEX_FILES_PER_APP = 6

        private const val BYTE_L: Byte = 'L'.code.toByte()
        private const val BYTE_c: Byte = 'c'.code.toByte()
        private const val BYTE_o: Byte = 'o'.code.toByte()
        private const val BYTE_m: Byte = 'm'.code.toByte()
        private const val BYTE_i: Byte = 'i'.code.toByte()
        private const val BYTE_SLASH: Byte = '/'.code.toByte()
    }
}

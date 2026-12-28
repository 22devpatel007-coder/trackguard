package com.trackguard.app.core

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * Zero-dependency SQLite log store with background batched writes.
 *
 * Performance rule: NEVER hit SQLite on the VPN packet hot path.
 * Events are enqueued in a lock-free queue and flushed in batches every 1.2s.
 */
class TrafficLogStore(context: Context) :
    SQLiteOpenHelper(context, DB_NAME, null, DB_VERSION) {

    private val writeQueue = ConcurrentLinkedQueue<TrafficEvent>()
    private val pendingCount = AtomicInteger(0)
    private val scheduler: ScheduledExecutorService = Executors.newSingleThreadScheduledExecutor { r ->
        Thread(r, "tg-log-writer").apply { isDaemon = true }
    }

    @Volatile
    private var batchListener: ((List<TrafficEvent>) -> Unit)? = null

    init {
        scheduler.scheduleAtFixedRate(
            { flushSafely() },
            1200L,
            1200L,
            TimeUnit.MILLISECONDS
        )
    }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE logs (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                ts INTEGER NOT NULL,
                pkg TEXT NOT NULL,
                app_label TEXT NOT NULL,
                domain TEXT NOT NULL,
                remote_ip TEXT NOT NULL,
                remote_port INTEGER NOT NULL,
                protocol TEXT NOT NULL,
                action TEXT NOT NULL,
                category TEXT NOT NULL,
                owner TEXT NOT NULL,
                reason TEXT NOT NULL,
                data_collected TEXT NOT NULL,
                via_cname INTEGER NOT NULL
            )
            """.trimIndent()
        )
        db.execSQL("CREATE INDEX idx_logs_ts ON logs(ts DESC)")
        db.execSQL("CREATE INDEX idx_logs_pkg_ts ON logs(pkg, ts DESC)")
        db.execSQL("CREATE INDEX idx_logs_action_ts ON logs(action, ts DESC)")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        db.execSQL("DROP TABLE IF EXISTS logs")
        onCreate(db)
    }

    fun setBatchListener(listener: ((List<TrafficEvent>) -> Unit)?) {
        this.batchListener = listener
    }

    fun enqueue(event: TrafficEvent) {
        // Bound queue size so extreme bursts cannot blow up RAM.
        if (pendingCount.get() > 2000) return
        writeQueue.offer(event)
        pendingCount.incrementAndGet()
    }

    fun flushSafely() {
        if (writeQueue.isEmpty()) return
        val batch = ArrayList<TrafficEvent>(128)
        while (batch.size < 256) {
            val ev = writeQueue.poll() ?: break
            pendingCount.decrementAndGet()
            batch.add(ev)
        }
        if (batch.isEmpty()) return

        try {
            val db = writableDatabase
            db.beginTransaction()
            try {
                val cv = ContentValues(13)
                for (e in batch) {
                    cv.clear()
                    cv.put("ts", e.timestampMs)
                    cv.put("pkg", e.packageName)
                    cv.put("app_label", e.appLabel)
                    cv.put("domain", e.domain)
                    cv.put("remote_ip", e.remoteIp)
                    cv.put("remote_port", e.remotePort)
                    cv.put("protocol", e.protocol)
                    cv.put("action", e.action)
                    cv.put("category", e.category)
                    cv.put("owner", e.owner)
                    cv.put("reason", e.reason)
                    cv.put("data_collected", e.dataCollected)
                    cv.put("via_cname", if (e.viaCname) 1 else 0)
                    db.insert("logs", null, cv)
                }
                db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
            }
            pruneIfNeeded(db)
        } catch (_: Exception) {
            // Never crash background logging.
        }

        // Notify live UI listener ONLY in throttled batches.
        batchListener?.invoke(batch)
    }

    private fun pruneIfNeeded(db: SQLiteDatabase) {
        val cutoff = System.currentTimeMillis() - TimeUnit.DAYS.toMillis(RETENTION_DAYS)
        db.delete("logs", "ts < ?", arrayOf(cutoff.toString()))
        db.execSQL(
            "DELETE FROM logs WHERE id NOT IN (SELECT id FROM logs ORDER BY id DESC LIMIT $MAX_ROWS)"
        )
    }

    fun getRecentLogs(
        limit: Int = 150,
        packageFilter: String? = null,
        actionFilter: String? = null
    ): List<Map<String, Any>> {
        val whereParts = ArrayList<String>(2)
        val args = ArrayList<String>(2)
        if (!packageFilter.isNullOrBlank()) {
            whereParts.add("pkg = ?")
            args.add(packageFilter)
        }
        if (!actionFilter.isNullOrBlank() && actionFilter != "all") {
            whereParts.add("action = ?")
            args.add(actionFilter)
        }
        val where = if (whereParts.isEmpty()) null else whereParts.joinToString(" AND ")
        val out = ArrayList<Map<String, Any>>()
        readableDatabase.query(
            "logs",
            null,
            where,
            if (args.isEmpty()) null else args.toTypedArray(),
            null,
            null,
            "ts DESC",
            limit.coerceIn(1, 500).toString()
        ).use { c ->
            while (c.moveToNext()) {
                out.add(
                    mapOf(
                        "timestampMs" to c.getLong(c.getColumnIndexOrThrow("ts")),
                        "packageName" to c.getString(c.getColumnIndexOrThrow("pkg")),
                        "appLabel" to c.getString(c.getColumnIndexOrThrow("app_label")),
                        "domain" to c.getString(c.getColumnIndexOrThrow("domain")),
                        "remoteIp" to c.getString(c.getColumnIndexOrThrow("remote_ip")),
                        "remotePort" to c.getInt(c.getColumnIndexOrThrow("remote_port")),
                        "protocol" to c.getString(c.getColumnIndexOrThrow("protocol")),
                        "action" to c.getString(c.getColumnIndexOrThrow("action")),
                        "category" to c.getString(c.getColumnIndexOrThrow("category")),
                        "owner" to c.getString(c.getColumnIndexOrThrow("owner")),
                        "reason" to c.getString(c.getColumnIndexOrThrow("reason")),
                        "dataCollected" to c.getString(c.getColumnIndexOrThrow("data_collected")),
                        "viaCname" to (c.getInt(c.getColumnIndexOrThrow("via_cname")) == 1)
                    )
                )
            }
        }
        return out
    }

    /** Last N unique blocked domains for a specific app (powers "My App Broke -> 1-tap Allow"). */
    fun getRecentBlockedDomainsForApp(packageName: String, limit: Int = 10): List<Map<String, Any>> {
        val out = ArrayList<Map<String, Any>>()
        readableDatabase.rawQuery(
            """
            SELECT domain, owner, category, reason, MAX(ts) AS last_ts, COUNT(*) AS hits
            FROM logs
            WHERE pkg = ? AND action = 'block' AND domain != ''
            GROUP BY domain
            ORDER BY last_ts DESC
            LIMIT ?
            """.trimIndent(),
            arrayOf(packageName, limit.coerceIn(1, 50).toString())
        ).use { c ->
            while (c.moveToNext()) {
                out.add(
                    mapOf(
                        "domain" to c.getString(0),
                        "owner" to c.getString(1),
                        "category" to c.getString(2),
                        "reason" to c.getString(3),
                        "lastSeenMs" to c.getLong(4),
                        "hits" to c.getInt(5)
                    )
                )
            }
        }
        return out
    }

    fun getTodayStats(): Map<String, Any> {
        val startOfDay = java.util.Calendar.getInstance().apply {
            set(java.util.Calendar.HOUR_OF_DAY, 0)
            set(java.util.Calendar.MINUTE, 0)
            set(java.util.Calendar.SECOND, 0)
            set(java.util.Calendar.MILLISECOND, 0)
        }.timeInMillis

        val db = readableDatabase
        var blockedToday = 0
        var allowedToday = 0
        var appsTrackedToday = 0
        var cnameCaughtToday = 0

        db.rawQuery(
            """
            SELECT
                SUM(CASE WHEN action = 'block' THEN 1 ELSE 0 END),
                SUM(CASE WHEN action = 'allow' THEN 1 ELSE 0 END),
                COUNT(DISTINCT CASE WHEN action = 'block' THEN pkg END),
                SUM(CASE WHEN action = 'block' AND via_cname = 1 THEN 1 ELSE 0 END)
            FROM logs WHERE ts >= ?
            """.trimIndent(),
            arrayOf(startOfDay.toString())
        ).use { c ->
            if (c.moveToFirst()) {
                blockedToday = c.getInt(0)
                allowedToday = c.getInt(1)
                appsTrackedToday = c.getInt(2)
                cnameCaughtToday = c.getInt(3)
            }
        }

        val topApps = ArrayList<Map<String, Any>>()
        db.rawQuery(
            """
            SELECT pkg, app_label, COUNT(*) AS blocked_count
            FROM logs
            WHERE ts >= ? AND action = 'block'
            GROUP BY pkg
            ORDER BY blocked_count DESC
            LIMIT 5
            """.trimIndent(),
            arrayOf(startOfDay.toString())
        ).use { c ->
            while (c.moveToNext()) {
                topApps.add(
                    mapOf(
                        "packageName" to c.getString(0),
                        "appLabel" to c.getString(1),
                        "blockedCount" to c.getInt(2)
                    )
                )
            }
        }

        val topOwners = ArrayList<Map<String, Any>>()
        db.rawQuery(
            """
            SELECT owner, COUNT(*) AS blocked_count
            FROM logs
            WHERE ts >= ? AND action = 'block' AND owner != ''
            GROUP BY owner
            ORDER BY blocked_count DESC
            LIMIT 5
            """.trimIndent(),
            arrayOf(startOfDay.toString())
        ).use { c ->
            while (c.moveToNext()) {
                topOwners.add(
                    mapOf(
                        "owner" to c.getString(0),
                        "blockedCount" to c.getInt(1)
                    )
                )
            }
        }

        return mapOf(
            "blockedToday" to blockedToday,
            "allowedToday" to allowedToday,
            "appsTrackedToday" to appsTrackedToday,
            "cnameCaughtToday" to cnameCaughtToday,
            "topApps" to topApps,
            "topOwners" to topOwners
        )
    }

    fun getBlockedCountsByPackage(): Map<String, Int> {
        val out = HashMap<String, Int>()
        readableDatabase.rawQuery(
            "SELECT pkg, COUNT(*) FROM logs WHERE action = 'block' GROUP BY pkg",
            null
        ).use { c ->
            while (c.moveToNext()) {
                out[c.getString(0)] = c.getInt(1)
            }
        }
        return out
    }

    fun clearAll() {
        writeQueue.clear()
        pendingCount.set(0)
        writableDatabase.delete("logs", null, null)
    }

    fun shutdown() {
        flushSafely()
        scheduler.shutdownNow()
        close()
    }

    companion object {
        private const val DB_NAME = "trackguard_logs.db"
        private const val DB_VERSION = 1
        private const val RETENTION_DAYS = 7L
        private const val MAX_ROWS = 20_000
    }
}

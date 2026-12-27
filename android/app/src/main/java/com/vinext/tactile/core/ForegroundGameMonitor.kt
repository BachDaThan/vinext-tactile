package com.vinext.tactile.core

import android.app.AppOpsManager
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.os.Build
import android.os.Process

object ForegroundGameMonitor {

    private const val EVENTS_LOOKBACK_MS = 120_000L
    private const val STATS_LOOKBACK_MS = 300_000L

    @Volatile
    private var lastKnownPackage: String? = null

    fun hasUsageStatsPermission(context: Context): Boolean {
        val appOps = context.getSystemService(Context.APP_OPS_SERVICE) as? AppOpsManager ?: return false
        val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            appOps.unsafeCheckOpNoThrow(
                AppOpsManager.OPSTR_GET_USAGE_STATS,
                Process.myUid(),
                context.packageName,
            )
        } else {
            @Suppress("DEPRECATION")
            appOps.checkOpNoThrow(
                AppOpsManager.OPSTR_GET_USAGE_STATS,
                Process.myUid(),
                context.packageName,
            )
        }
        return mode == AppOpsManager.MODE_ALLOWED
    }

    /**
     * Robust foreground package resolver (v2.1.1 Galaxy M51 fix):
     * 1. Scans UsageEvents over a 120s window (not 10s!) for ACTIVITY_RESUMED.
     * 2. Falls back to UsageStatsManager.queryUsageStats(INTERVAL_BEST) when a player
     *    has been inside the same game continuously past the events window.
     * 3. Retains sticky lastKnownPackage (ignoring our own package briefly if not explicit)
     *    so long ranked matches never silently revert to DAILY_READING.
     */
    fun getForegroundPackage(context: Context): String? {
        if (!hasUsageStatsPermission(context)) return lastKnownPackage
        val usm = context.getSystemService(Context.USAGE_STATS_SERVICE) as? UsageStatsManager
            ?: return lastKnownPackage
        val end = System.currentTimeMillis()
        var found: String? = null

        val events = runCatching { usm.queryEvents(end - EVENTS_LOOKBACK_MS, end) }.getOrNull()
        if (events != null) {
            val event = UsageEvents.Event()
            while (events.hasNextEvent()) {
                events.getNextEvent(event)
                if (event.eventType == UsageEvents.Event.ACTIVITY_RESUMED &&
                    !event.packageName.isNullOrEmpty()
                ) {
                    found = event.packageName
                }
            }
        }

        if (found == null) {
            val stats = runCatching {
                usm.queryUsageStats(UsageStatsManager.INTERVAL_BEST, end - STATS_LOOKBACK_MS, end)
            }.getOrNull()
            val mostRecent = stats?.maxByOrNull { it.lastTimeUsed }
            if (mostRecent != null && mostRecent.lastTimeUsed > 0L && mostRecent.packageName.isNotEmpty()) {
                found = mostRecent.packageName
            }
        }

        if (found != null) {
            lastKnownPackage = found
        }
        return lastKnownPackage
    }

    fun clearCacheForTest() {
        lastKnownPackage = null
    }
}

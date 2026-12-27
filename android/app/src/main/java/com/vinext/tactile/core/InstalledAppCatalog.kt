package com.vinext.tactile.core

import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.graphics.drawable.Drawable
import java.text.Normalizer
import java.util.Locale

data class InstalledAppItem(
    val label: String,
    val packageName: String,
    val foldedSearchText: String,
    val icon: Drawable?,
)

/**
 * Installed user app catalog & Vietnamese diacritic-insensitive instant fold() search.
 * Follows the exact pre-folded search pattern proven in vinext-voice VoiceCatalog.kt
 * (< 1 ms filtering across hundreds of apps without allocating regexes per keystroke).
 */
object InstalledAppCatalog {

    private val MARKS_REGEX = Regex("\\p{Mn}+")
    private val SEPARATOR_REGEX = Regex("[^\\p{L}\\p{N}._-]+")

    /** Fold Vietnamese text to lower-case ASCII-like form: "Liên Quân" -> "lien quan", "Đ" -> "d". */
    fun fold(text: String): String {
        if (text.isEmpty()) return ""
        return Normalizer.normalize(text, Normalizer.Form.NFD)
            .replace(MARKS_REGEX, "")
            .replace('đ', 'd')
            .replace('Đ', 'D')
            .lowercase(Locale.ROOT)
            .replace(SEPARATOR_REGEX, " ")
            .trim()
    }

    /** Instant filter over pre-folded items (< 1 ms). */
    fun filter(items: List<InstalledAppItem>, query: String): List<InstalledAppItem> {
        val foldedQuery = fold(query.take(80))
        if (foldedQuery.isEmpty()) return items
        val tokens = foldedQuery.split(' ').filter { it.isNotEmpty() }
        if (tokens.isEmpty()) return items
        return items.filter { item ->
            tokens.all { token -> item.foldedSearchText.contains(token) }
        }
    }

    /** Load launchable user apps sorted alphabetically by display label. */
    fun loadLaunchableApps(context: Context): List<InstalledAppItem> {
        val pm = context.packageManager
        val selfPkg = context.packageName
        val apps = runCatching {
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) {
                pm.getInstalledApplications(PackageManager.ApplicationInfoFlags.of(0))
            } else {
                @Suppress("DEPRECATION")
                pm.getInstalledApplications(0)
            }
        }.getOrDefault(emptyList())

        return apps.asSequence()
            .filter { info ->
                info.packageName != selfPkg &&
                    info.packageName != SubstrateBridgeClient.PLUGIN_PACKAGE &&
                    ((info.flags and ApplicationInfo.FLAG_SYSTEM) == 0 ||
                        pm.getLaunchIntentForPackage(info.packageName) != null)
            }
            .map { info ->
                val label = runCatching { pm.getApplicationLabel(info).toString() }
                    .getOrDefault(info.packageName)
                val icon = runCatching { pm.getApplicationIcon(info) }.getOrNull()
                InstalledAppItem(
                    label = label,
                    packageName = info.packageName,
                    foldedSearchText = "${fold(label)} ${fold(info.packageName)}",
                    icon = icon,
                )
            }
            .distinctBy { it.packageName }
            .sortedBy { it.foldedSearchText }
            .toList()
    }
}

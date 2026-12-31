package com.vinext.tactile.core

import android.content.Context
import android.content.Intent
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

/** Scoped launcher/browser catalog; legacy fold/filter helpers remain independently testable. */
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

    /** Filter pre-folded labels/packages without re-normalizing the catalog. */
    fun filter(items: List<InstalledAppItem>, query: String): List<InstalledAppItem> {
        val foldedQuery = fold(query.take(80))
        if (foldedQuery.isEmpty()) return items
        val tokens = foldedQuery.split(' ').filter { it.isNotEmpty() }
        if (tokens.isEmpty()) return items
        return items.filter { item ->
            tokens.all { token -> item.foldedSearchText.contains(token) }
        }
    }

    /** Manifest LAUNCHER intent visibility; never enumerate all installed packages. */
    @Suppress("DEPRECATION")
    fun loadLaunchableApps(context: Context, loadIcons: Boolean = true): List<InstalledAppItem> {
        val pm = context.packageManager
        return pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
            .asSequence().filter { it.activityInfo.packageName != context.packageName && it.activityInfo.packageName != "com.vinext.tactile.plugin" && it.activityInfo.exported && it.activityInfo.enabled }
            .distinctBy { it.activityInfo.packageName }
            .map { info ->
                val pkg = info.activityInfo.packageName
                val label = runCatching { info.loadLabel(pm).toString() }.getOrDefault(pkg)
                InstalledAppItem(label, pkg, "${fold(label)} ${fold(pkg)}", if (loadIcons) runCatching { info.loadIcon(pm) }.getOrNull() else null)
            }.sortedBy { it.foldedSearchText }.toList()
    }

    /** Only installed handlers for an HTTPS browser intent are offered. */
    @Suppress("DEPRECATION")
    fun browsers(context: Context): List<InstalledAppItem> = context.packageManager.queryIntentActivities(
        Intent(Intent.ACTION_VIEW, android.net.Uri.parse("https://example.com"))
            .addCategory(Intent.CATEGORY_BROWSABLE), PackageManager.GET_RESOLVED_FILTER or PackageManager.MATCH_DEFAULT_ONLY,
    ).filter {
        // Public SDK IntentFilter API: do not rely on hidden ResolveInfo browser fields.
        val filter = it.filter
        filter != null && filter.hasDataScheme("https") && filter.countDataAuthorities() == 0 &&
            it.activityInfo.exported && it.activityInfo.enabled
    }.map { info ->
        val pkg = info.activityInfo.packageName
        val label = runCatching { info.loadLabel(context.packageManager).toString() }.getOrDefault(pkg)
        InstalledAppItem(label, pkg, fold(label), null)
    }.distinctBy { it.packageName }.sortedBy { it.foldedSearchText }
}

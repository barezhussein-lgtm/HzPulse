package com.example.display

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import com.example.model.InstalledAppOption
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.Locale

/**
 * Play-compliant launcher app discovery using Android's `<queries>` ACTION_MAIN/CATEGORY_LAUNCHER
 * manifest declaration (never uses QUERY_ALL_PACKAGES).
 */
object InstalledAppsLoader {

    suspend fun loadLaunchableApps(context: Context): List<InstalledAppOption> = withContext(Dispatchers.IO) {
        runCatching {
            val pm = context.packageManager
            val launcherIntent = Intent(Intent.ACTION_MAIN).apply {
                addCategory(Intent.CATEGORY_LAUNCHER)
            }
            val resolveInfos = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.queryIntentActivities(
                    launcherIntent,
                    PackageManager.ResolveInfoFlags.of(0L)
                )
            } else {
                @Suppress("DEPRECATION")
                pm.queryIntentActivities(launcherIntent, 0)
            }

            val selfPackage = context.packageName
            resolveInfos
                .mapNotNull { info ->
                    val pkg = info.activityInfo?.packageName ?: return@mapNotNull null
                    if (pkg == selfPackage) return@mapNotNull null
                    val label = info.loadLabel(pm)?.toString()?.trim().takeUnless { it.isNullOrBlank() } ?: pkg
                    InstalledAppOption(packageName = pkg, appLabel = label)
                }
                .distinctBy { it.packageName }
                .sortedBy { it.appLabel.lowercase(Locale.getDefault()) }
        }.getOrDefault(emptyList())
    }
}

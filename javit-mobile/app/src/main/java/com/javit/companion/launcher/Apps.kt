package com.javit.companion.launcher

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Drawable
import com.javit.companion.core.agent.Tool
import org.json.JSONArray
import org.json.JSONObject

class AppEntry(val label: String, val component: ComponentName, val icon: Drawable)

private fun launcherIntent() = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)

fun installedApps(context: Context): List<AppEntry> {
    val pm = context.packageManager
    return pm.queryIntentActivities(launcherIntent(), 0)
        .filter { it.activityInfo.packageName != context.packageName }
        .map {
            AppEntry(
                it.loadLabel(pm).toString(),
                ComponentName(it.activityInfo.packageName, it.activityInfo.name),
                it.loadIcon(pm)
            )
        }
        .sortedBy { it.label.lowercase() }
}

fun openApp(context: Context, app: AppEntry): Boolean = try {
    context.startActivity(
        launcherIntent().setComponent(app.component)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
    )
    true
} catch (e: Exception) {
    false
}

fun openAppTool(context: Context) = Tool(
    "open_app",
    "Open an installed app on this phone by its name as shown in the app list.",
    JSONObject("""{"type":"object","properties":{"name":{"type":"string","description":"App name, e.g. 'YouTube', 'LINE'."}},"required":["name"]}""")
) { args ->
    val found = matchApps(installedApps(context), args.optString("name")) { it.label }
    when {
        found.isEmpty() -> JSONObject().put("error", "no app with that name")
        found.size > 1 -> JSONObject().put("error", "several apps match, ask which one")
            .put("candidates", JSONArray(found.take(8).map { it.label }))
        // Android may silently block this if BK is no longer on screen
        openApp(context, found[0]) -> JSONObject().put("requested", found[0].label)
        else -> JSONObject().put("error", "could not open it")
    }
}

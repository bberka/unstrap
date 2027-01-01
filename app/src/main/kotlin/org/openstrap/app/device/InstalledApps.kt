package org.openstrap.app.device

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import androidx.core.graphics.drawable.toBitmap
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** The phone's apps with an icon on the home screen, for choosing how each buzzes (issue #77). */
interface InstalledApps {
    /** The apps' names by package name, without unstrap, which never buzzes for itself. */
    suspend fun names(): Map<String, String>

    /** [app]'s icon, about [px] across, or null when the app isn't on this phone. */
    suspend fun icon(app: String, px: Int): Bitmap?
}

/** The name of the app [packageName] on this phone, or null when it isn't here or has no icon on the home screen. */
fun appLabel(context: Context, packageName: String): String? = try {
    context.packageManager.run { getApplicationInfo(packageName, 0).loadLabel(this).toString() }
} catch (_: PackageManager.NameNotFoundException) {
    null
}

/**
 * [InstalledApps] from the package manager. The manifest's launcher `<queries>` entry is what lets it see them, so no
 * permission to list every package is asked for.
 */
class PhoneInstalledApps(
    private val context: Context,
    // This is where the dispatcher is injected from by default, and a test passes its own.
    @Suppress("InjectDispatcher") private val io: CoroutineDispatcher = Dispatchers.IO,
) : InstalledApps {
    private val packages: PackageManager get() = context.packageManager

    override suspend fun names(): Map<String, String> = withContext(io) {
        val launcher = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        packages.queryIntentActivities(launcher, 0).map { it.activityInfo.applicationInfo }
            .distinctBy { it.packageName }.filter { it.packageName != context.packageName }
            // The app's own name, not the launcher entry's: an app can have several of those.
            .associate { it.packageName to it.loadLabel(packages).toString() }
    }

    override suspend fun icon(app: String, px: Int): Bitmap? = withContext(io) {
        // An icon can fail to load in ways of its own maker's; the letter stands in.
        runCatching { packages.getApplicationIcon(app).toBitmap(px, px) }.getOrNull()
    }
}

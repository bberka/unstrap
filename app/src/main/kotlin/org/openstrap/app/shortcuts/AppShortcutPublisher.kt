package org.openstrap.app.shortcuts

import android.content.Context
import android.content.Intent
import android.graphics.Paint
import android.util.Log
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.launch
import org.openstrap.app.MainActivity
import org.openstrap.app.R
import org.openstrap.app.data.settings.AppShortcuts
import org.openstrap.app.data.settings.SettingsStore
import org.openstrap.app.i18n.Strings
import org.openstrap.app.ui.glow.draw.drawIcon
import org.openstrap.app.ui.glow.draw.renderToBitmap
import org.openstrap.app.ui.theme.AppIcons
import org.openstrap.app.ui.theme.ControlSurface
import org.openstrap.app.ui.theme.SportIcons
import org.openstrap.app.ui.workout.sportFamilyColor
import org.openstrap.app.presentation.StartSport

/**
 * The launcher's long-press menu for the app icon (issue #102): the person's shortcuts, in their order, set as dynamic
 * shortcuts at start and again on each change. A sport opens its ready screen ([MainActivity.EXTRA_READY_SPORT]), Sync
 * now syncs ([MainActivity.EXTRA_SYNC_NOW]). Names come from [StartSport], icons are the sport's own on the app's tile.
 */
object AppShortcutPublisher {
    private const val TAG = "AppShortcuts"

    /** The id of the shortcut that was tapped. */
    private const val EXTRA_SHORTCUT = "shortcut"

    /** Many launchers show only this many characters of a shortcut's short label. */
    const val SHORT_LABEL_MAX = 10

    /** The short label for [name]: itself, or cut to [SHORT_LABEL_MAX] characters with an ellipsis. */
    fun shortLabel(name: String): String =
        if (name.length <= SHORT_LABEL_MAX) name else name.take(SHORT_LABEL_MAX - 1).trimEnd() + "…"

    /** Publishes now, and again whenever the list or the sides you last chose change. */
    fun follow(
        context: Context,
        settings: SettingsStore,
        scope: CoroutineScope,
        work: CoroutineDispatcher = Dispatchers.Default,
    ) {
        val app = context.applicationContext
        scope.launch {
            combine(settings.appShortcuts, settings.workoutSides, ::Pair).flowOn(work).collect { (ids, sides) ->
                runCatching { publish(app, ids, sides) }.onFailure { Log.w(TAG, "shortcuts: not published: $it") }
            }
        }
    }

    /** Tells Android which shortcut [intent] came from, if it came from one, so the launcher knows which ones get used. */
    fun reportUsed(context: Context, intent: Intent) {
        val id = intent.getStringExtra(EXTRA_SHORTCUT)?.takeIf(AppShortcuts::valid) ?: return
        intent.removeExtra(EXTRA_SHORTCUT)
        runCatching { ShortcutManagerCompat.reportShortcutUsed(context, id) }
            .onFailure { Log.w(TAG, "shortcuts: use not reported: $it") }
    }

    private fun publish(context: Context, ids: List<String>, sides: Map<Int, Boolean>) {
        val density = context.resources.displayMetrics.density
        val shortcuts = ids.mapIndexedNotNull { rank, id -> shortcut(context, id, rank, sides, density) }
        ShortcutManagerCompat.setDynamicShortcuts(context, shortcuts)
    }

    internal fun shortcut(
        context: Context,
        id: String,
        rank: Int,
        sides: Map<Int, Boolean>,
        density: Float,
    ): ShortcutInfoCompat? {
        val sport = AppShortcuts.sportOf(id)?.let { StartSport.of(it, sides) }
        if (sport == null && id != AppShortcuts.SYNC_NOW) return null
        val intent = Intent(context, MainActivity::class.java).setAction(Intent.ACTION_VIEW)
            .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP).putExtra(EXTRA_SHORTCUT, id)
        val strings = Strings.app
        val short: String
        val long: String
        val icon: IconCompat
        if (sport != null) {
            intent.putExtra(MainActivity.EXTRA_READY_SPORT, sport.sportType)
            short = shortLabel(sport.shortName)
            long = sport.action
            icon = icon(SportIcons.of(sport.shownType), sportFamilyColor(sport.shownType), density)
        } else {
            intent.putExtra(MainActivity.EXTRA_SYNC_NOW, true)
            long = strings.get(R.string.you_strap_sync_now)
            short = shortLabel(long)
            icon = icon(AppIcons.Refresh04, Color(SYNC_INK), density)
        }
        return ShortcutInfoCompat.Builder(context, id).setShortLabel(short).setLongLabel(long).setIcon(icon)
            .setIntent(intent).setRank(rank).build()
    }

    private const val SYNC_INK = 0xFFCECECE.toInt()

    /** The 108 dp adaptive icon: the app's control grey all over, the glyph in [ink] inside the 72 dp the launcher keeps. */
    private fun icon(glyph: androidx.compose.ui.graphics.vector.ImageVector, ink: Color, density: Float): IconCompat {
        val s = ADAPTIVE_DP * density
        val g = GLYPH_DP * density
        val bitmap = renderToBitmap(s, s) { c ->
            c.drawRect(0f, 0f, s, s, Paint().apply { color = ControlSurface.toArgb() })
            drawIcon(c, glyph, ink, (s - g) / 2, (s - g) / 2, g)
        }
        return IconCompat.createWithAdaptiveBitmap(bitmap)
    }

    private const val ADAPTIVE_DP = 108f
    private const val GLYPH_DP = 40f
}

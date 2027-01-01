package org.openstrap.app.ui.alarms

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.openstrap.app.R
import org.openstrap.app.data.settings.AppBuzz
import org.openstrap.app.data.settings.AppBuzzes
import org.openstrap.app.data.settings.BuzzPattern
import org.openstrap.app.ui.glow.ActionRow
import org.openstrap.app.ui.glow.GlowType
import org.openstrap.app.ui.glow.HaloNote
import org.openstrap.app.ui.glow.HaloPageHeader
import org.openstrap.app.ui.glow.HaloPageList
import org.openstrap.app.ui.glow.HaloRow
import org.openstrap.app.ui.glow.HaloSearchField
import org.openstrap.app.ui.glow.PageGroup
import org.openstrap.app.ui.glow.PageVariant
import org.openstrap.app.ui.glow.RowLead
import org.openstrap.app.ui.glow.RowTrail
import org.openstrap.app.ui.glow.SwitchRow
import org.openstrap.app.ui.theme.AppIcons
import org.openstrap.app.ui.theme.Corner
import org.openstrap.app.ui.theme.IconSize
import org.openstrap.app.ui.theme.Ink
import org.openstrap.app.ui.theme.OnSurface
import java.text.Collator
import java.text.Normalizer

/** An app as its row shows it. [name] is its package name once it's gone from the phone, so it can still be removed. */
@Immutable
data class AppRow(val app: String, val name: String, val choice: AppBuzz = AppBuzz.SAME)

/** Apps with their icons, held together so the page's inputs are stable for Compose. */
@Immutable
data class AppRows(val rows: List<AppRow>)

/** The phone's apps as Add an app takes them: names by package name. */
@Immutable
private data class AppNames(val byApp: Map<String, String>)

/** The listed apps by name, those the person changed and those that follow Buzz pattern. */
internal fun listedApps(apps: AppBuzzes, names: Map<String, String>): Pair<AppRows, AppRows> {
    val (same, changed) = apps.apps.map { (app, choice) -> AppRow(app, names[app] ?: app, choice) }.byName()
        .partition { it.choice == AppBuzz.SAME }
    return AppRows(changed) to AppRows(same)
}

/** The phone's apps that can still be added, by name, those [query] is in: any part of the name, whatever its case. */
internal fun appsToAdd(apps: AppBuzzes, names: Map<String, String>, query: String): List<AppRow> =
    names.filter { (app, name) -> app !in apps.apps && name.contains(query.trim(), ignoreCase = true) }
        .map { (app, name) -> AppRow(app, name) }.byName()

/** By name as the phone's language sorts, É next to E. */
private fun List<AppRow>.byName(): List<AppRow> {
    val collator = Collator.getInstance()
    return sortedWith { a, b -> collator.compare(a.name, b.name) }
}

/** The heading [name] is listed under: its first letter, A to Z without an accent, or # for anything else. */
internal fun appHeading(name: String): Char =
    Normalizer.normalize(name.take(1), Normalizer.Form.NFD).firstOrNull()?.uppercaseChar()?.takeIf { it in 'A'..'Z' } ?: '#'

/**
 * Apps that buzz (issue #77, boards HaloAppBuzz and HaloAppBuzzSheet), opened from Phone alerts: the apps the person
 * added, a sheet for how each one buzzes, and a switch to silence the rest. Add an app opens a search over the
 * phone's apps.
 */
@Composable
fun AppBuzzScreen(vm: AppBuzzViewModel, contentPadding: PaddingValues, onBack: () -> Unit) {
    val stored by vm.apps.collectAsStateWithLifecycle()
    val names by vm.names.collectAsStateWithLifecycle()
    val pattern by vm.pattern.collectAsStateWithLifecycle()
    var adding by rememberSaveable { mutableStateOf(false) }
    var open by rememberSaveable { mutableStateOf<String?>(null) }
    BackHandler { if (adding) adding = false else onBack() }
    LifecycleResumeEffect(Unit) {
        vm.readNames()
        onPauseOrDispose { }
    }
    val apps = stored
    if (adding && apps != null) {
        AddApp(apps, names?.let(::AppNames), vm::icon, contentPadding, onPick = { vm.add(it); adding = false }, onBack = { adding = false })
        return
    }
    HaloPageList(contentPadding, variant = PageVariant.Settings) {
        item { HaloPageHeader(stringResource(R.string.you_apps_title), onBack) }
        // Both are read in a moment, and an app shown by its package name first would jump.
        if (apps == null || names == null) return@HaloPageList
        val (changed, same) = listedApps(apps, names.orEmpty())
        if (apps.apps.isEmpty()) item { HaloNote(stringResource(R.string.you_apps_empty)) }
        else {
            item {
                PageGroup {
                    SwitchRow(
                        stringResource(R.string.you_apps_only), stringResource(R.string.you_apps_only_note), apps.only,
                        { vm.setOnly(it) }, divider = false,
                    )
                }
            }
            val note = R.string.you_apps_note
            if (changed.rows.isNotEmpty()) item {
                AppGroup(
                    stringResource(R.string.you_apps_changed), changed, pattern, vm::icon, onOpen = { open = it },
                    footnote = if (same.rows.isEmpty()) stringResource(note) else null,
                )
            }
            if (same.rows.isNotEmpty()) item {
                AppGroup(
                    stringResource(R.string.you_apps_same), same, pattern, vm::icon, onOpen = { open = it },
                    footnote = stringResource(note),
                )
            }
        }
        item {
            PageGroup {
                ActionRow(stringResource(R.string.you_apps_add), { adding = true }, icon = AppIcons.Plus, divider = false)
            }
        }
    }
    open?.let { app ->
        val choice = apps?.apps?.get(app)
        val connected by vm.connected.collectAsStateWithLifecycle()
        val tryError by vm.tryError.collectAsStateWithLifecycle()
        val close = { open = null; vm.clearTryError() }
        if (choice != null) AppBuzzSheet(
            names?.get(app) ?: app, choice, pattern, connected, tryError,
            onTry = { vm.tryOut(it) }, onSave = { vm.set(app, it); close() }, onRemove = { vm.remove(app); close() }, onDismiss = close,
        )
    }
}

/** Listed apps under a [heading]: icon, name and how each buzzes. */
@Composable
private fun AppGroup(
    heading: String,
    apps: AppRows,
    pattern: BuzzPattern,
    icon: suspend (String, Int) -> ImageBitmap?,
    onOpen: (String) -> Unit,
    footnote: String?,
) {
    PageGroup(heading = heading, footnote = footnote) {
        apps.rows.forEachIndexed { i, row ->
            HaloRow(
                row.name, lead = appIcon(row, icon),
                value = choiceName(if (row.choice == AppBuzz.SAME) pattern.asChoice() else row.choice),
                trail = { RowTrail.Chevron() }, onClick = { onOpen(row.app) }, divider = i > 0,
            )
        }
    }
}

/** The search over the phone's apps: every app under its first letter, or what the search finds. */
@Composable
private fun AddApp(
    apps: AppBuzzes,
    names: AppNames?,
    icon: suspend (String, Int) -> ImageBitmap?,
    contentPadding: PaddingValues,
    onPick: (String) -> Unit,
    onBack: () -> Unit,
) {
    var query by rememberSaveable { mutableStateOf("") }
    val found = remember(apps, names, query) { names?.let { appsToAdd(apps, it.byApp, query) } }
    // A letter or two finds most of the phone's apps. The list draws a card whole, so it grows as its end comes into sight.
    var shown by remember(query) { mutableIntStateOf(FOUND_ROWS) }
    HaloPageList(contentPadding, variant = PageVariant.Settings) {
        item { HaloPageHeader(stringResource(R.string.you_apps_add), onBack) }
        item { HaloSearchField(query, stringResource(R.string.you_apps_search), { query = it }) }
        when {
            found == null -> Unit
            found.isEmpty() -> item { HaloNote(stringResource(R.string.you_apps_no_match)) }
            query.isBlank() -> found.groupBy { appHeading(it.name) }.toSortedMap(compareBy({ it == '#' }, { it }))
                .forEach { (letter, rows) -> pickRows(letter.toString(), AppRows(rows), icon, onPick) }
            else -> {
                pickRows(null, AppRows(found.take(shown)), icon, onPick)
                if (found.size > shown) item(key = shown) { LaunchedEffect(Unit) { shown += FOUND_ROWS } }
            }
        }
    }
}

/** How many of a search's apps are drawn at a time: more than a tall phone shows. */
internal const val FOUND_ROWS = 24

private fun LazyListScope.pickRows(
    heading: String?, apps: AppRows, icon: suspend (String, Int) -> ImageBitmap?, onPick: (String) -> Unit,
) = item(key = heading ?: "found") {
    PageGroup(heading = heading) {
        apps.rows.forEachIndexed { i, row ->
            HaloRow(row.name, lead = appIcon(row, icon), onClick = { onPick(row.app) }, divider = i > 0)
        }
    }
}

/** An app's own icon in the tile's place, its first letter on a tile until it's read or when the app is gone. */
private fun appIcon(row: AppRow, load: suspend (String, Int) -> ImageBitmap?) = RowLead.custom(IconSize.TileS) {
    val px = with(LocalDensity.current) { IconSize.TileS.roundToPx() }
    val icon by produceState<ImageBitmap?>(null, row.app, px) { value = load(row.app, px) }
    // The name beside it says which app it is.
    Box(Modifier.size(IconSize.TileS).clearAndSetSemantics {}, contentAlignment = Alignment.Center) {
        val shown = icon
        if (shown != null) Image(shown, null, Modifier.size(IconSize.TileS).clip(Corner.Pill))
        else Box(Modifier.matchParentSize().clip(Corner.Pill).background(OnSurface.control), contentAlignment = Alignment.Center) {
            Text(row.name.take(1).uppercase(), color = Ink.Strong, style = GlowType.buttonMini, maxLines = 1)
        }
    }
}

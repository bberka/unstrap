package org.openstrap.app.ui.device

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import org.openstrap.app.R
import org.openstrap.app.data.settings.AppShortcuts
import org.openstrap.app.ui.components.HapticEvent
import org.openstrap.app.ui.components.rememberHaptics
import org.openstrap.app.ui.glow.ActionRow
import org.openstrap.app.ui.glow.CardFill
import org.openstrap.app.ui.glow.HaloCard
import org.openstrap.app.ui.glow.HaloNote
import org.openstrap.app.ui.glow.HaloPageHeader
import org.openstrap.app.ui.glow.HaloPageList
import org.openstrap.app.ui.glow.HaloRow
import org.openstrap.app.ui.glow.NavRow
import org.openstrap.app.ui.glow.NoteVariant
import org.openstrap.app.ui.glow.PageGroup
import org.openstrap.app.ui.glow.PageVariant
import org.openstrap.app.ui.glow.RowLead
import org.openstrap.app.ui.glow.SportPicker
import org.openstrap.app.ui.theme.AppIcons
import org.openstrap.app.ui.theme.Ink
import org.openstrap.app.ui.theme.Space
import kotlin.math.roundToInt

/**
 * The App icon shortcuts page (issue #102), under You, App: the shortcuts in the menu the app icon opens on a long
 * press, up to four, in the person's order. A handle drags a row (Move up and Move down for a screen reader), the cross
 * removes it. Add a shortcut opens the sport search with Sync now on top; at four it is replaced by a note.
 * [look] gives a shortcut's name and icon, which follow the side last chosen for sports that have two.
 */
@Composable
fun AppShortcutsPage(
    input: ShortcutList,
    look: (String) -> ShortcutLook,
    contentPadding: PaddingValues,
    onChange: (List<String>) -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(modifier.fillMaxSize()) { AppShortcutsContent(input, look, contentPadding, onChange, onBack) }
}

/** The shortcut ids in order, held so the page's inputs are stable for Compose. */
@Immutable
data class ShortcutList(val ids: List<String>)

@Composable
private fun AppShortcutsContent(
    list: ShortcutList,
    look: (String) -> ShortcutLook,
    contentPadding: PaddingValues,
    onChange: (List<String>) -> Unit,
    onBack: () -> Unit,
) {
    val shortcuts = list.ids
    var picking by rememberSaveable { mutableStateOf(false) }
    BackHandler { if (picking) picking = false else onBack() }
    if (picking) {
        SportPicker(
            selected = -1, recent = emptyList(), contentPadding = contentPadding,
            onPick = { type ->
                onChange(AppShortcuts.add(shortcuts, AppShortcuts.idForSport(type)))
                picking = false
            },
            onBack = { picking = false },
            title = stringResource(R.string.app_shortcuts_add),
            top = {
                if (AppShortcuts.SYNC_NOW !in shortcuts) PageGroup {
                    NavRow(
                        stringResource(R.string.you_strap_sync_now), icon = AppIcons.Refresh04, divider = false,
                        onClick = { onChange(AppShortcuts.add(shortcuts, AppShortcuts.SYNC_NOW)); picking = false },
                    )
                }
            },
        )
        return
    }
    HaloPageList(contentPadding, variant = PageVariant.Settings) {
        item { HaloPageHeader(stringResource(R.string.app_shortcuts_title), onBack) }
        item {
            Column(verticalArrangement = Arrangement.spacedBy(Space.S8)) {
                HaloNote(stringResource(R.string.app_shortcuts_count, shortcuts.size, AppShortcuts.MAX))
                if (shortcuts.isNotEmpty()) ShortcutRows(list, look, onChange)
                HaloNote(
                    stringResource(if (shortcuts.isEmpty()) R.string.app_shortcuts_empty else R.string.app_shortcuts_note),
                    variant = NoteVariant.Footnote,
                )
            }
        }
        item {
            if (AppShortcuts.canAdd(shortcuts)) PageGroup {
                ActionRow(stringResource(R.string.app_shortcuts_add), onClick = { picking = true }, icon = AppIcons.Plus, divider = false)
            } else HaloNote(stringResource(R.string.app_shortcuts_full), variant = NoteVariant.Footnote)
        }
    }
}

/** What a shortcut shows in its row: its name, its icon and the colour that icon takes. */
class ShortcutLook(val name: String, val icon: ImageVector, val color: Color?)

/**
 * The shortcuts in their order. Each row's handle drags it up or down and it lands where it's let go, a row at a time;
 * a screen reader gets Move up and Move down instead (the same as the pinned cards on Edit Today).
 */
@Composable
private fun ShortcutRows(list: ShortcutList, look: (String) -> ShortcutLook, onChange: (List<String>) -> Unit) {
    val shortcuts = list.ids
    var dragged by remember { mutableIntStateOf(-1) }
    var offset by remember { mutableFloatStateOf(0f) }
    var rowHeight by remember { mutableIntStateOf(0) }
    val haptics = rememberHaptics()
    val order by rememberUpdatedState(shortcuts)
    val change by rememberUpdatedState(onChange)
    fun move(from: Int, to: Int) = change(AppShortcuts.move(order, from, to))
    val shift = if (rowHeight > 0) (offset / rowHeight).roundToInt() else 0
    val target = (dragged + shift).coerceIn(0, (shortcuts.size - 1).coerceAtLeast(0))
    val drag = stringResource(R.string.glow_today_drag)
    val up = stringResource(R.string.glow_today_move_up)
    val down = stringResource(R.string.glow_today_move_down)
    HaloCard(fill = CardFill.Rows) {
        Column {
            shortcuts.forEachIndexed { i, id ->
                val shown = look(id)
                val lift = when {
                    dragged < 0 -> 0f
                    i == dragged -> offset
                    i in (dragged + 1)..target -> -rowHeight.toFloat()
                    i in target until dragged -> rowHeight.toFloat()
                    else -> 0f
                }
                Row(
                    Modifier.fillMaxWidth().zIndex(if (i == dragged) 1f else 0f).graphicsLayer { translationY = lift }
                        .onSizeChanged { rowHeight = it.height }
                        .semantics {
                            customActions = listOfNotNull(
                                CustomAccessibilityAction(up) { move(i, i - 1); true }.takeIf { i > 0 },
                                CustomAccessibilityAction(down) { move(i, i + 1); true }.takeIf { i < shortcuts.lastIndex },
                            )
                        },
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        Modifier.size(HANDLE).semantics { contentDescription = drag }
                            .pointerInput(id) {
                                detectVerticalDragGestures(
                                    onDragStart = { dragged = order.indexOf(id); offset = 0f; haptics.perform(HapticEvent.ScrubMark) },
                                    onDragEnd = {
                                        val to = (dragged + (offset / rowHeight.coerceAtLeast(1)).roundToInt()).coerceIn(0, order.lastIndex)
                                        if (to != dragged) move(dragged, to)
                                        dragged = -1; offset = 0f
                                    },
                                    onDragCancel = { dragged = -1; offset = 0f },
                                ) { change, dy ->
                                    change.consume()
                                    val from = dragged
                                    val before = (offset / rowHeight.coerceAtLeast(1)).roundToInt()
                                    // Held to the list: a row can't be dragged past the first or the last place.
                                    val h = rowHeight.toFloat()
                                    offset = (offset + dy).coerceIn(-from * h, (order.lastIndex - from) * h)
                                    if ((offset / rowHeight.coerceAtLeast(1)).roundToInt() != before) haptics.perform(HapticEvent.ScrubStep)
                                }
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(AppIcons.DragDots, null, Modifier.size(Space.S16), tint = Ink.Tertiary)
                    }
                    Box(Modifier.weight(1f)) {
                        val remove = stringResource(R.string.app_shortcuts_remove, shown.name)
                        HaloRow(
                            shown.name, lead = RowLead.tile(shown.icon, shown.color), divider = i > 0,
                            trail = {
                                Box(
                                    Modifier.size(HANDLE).semantics { contentDescription = remove }
                                        .clickable(role = Role.Button) { change(AppShortcuts.remove(order, id)) },
                                    contentAlignment = Alignment.Center,
                                ) { Icon(AppIcons.X, null, Modifier.size(Space.S16), tint = Ink.Secondary) }
                            },
                        )
                    }
                }
            }
        }
    }
}

/** The drag handle's and the remove button's touch target. */
private val HANDLE = 44.dp

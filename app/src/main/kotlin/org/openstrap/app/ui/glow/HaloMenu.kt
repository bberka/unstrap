package org.openstrap.app.ui.glow

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import org.openstrap.app.R
import org.openstrap.app.ui.theme.AppIcons
import org.openstrap.app.ui.theme.Corner
import org.openstrap.app.ui.theme.Greys
import org.openstrap.app.ui.theme.Ink
import org.openstrap.app.ui.theme.MetricColors
import org.openstrap.app.ui.theme.Space

/** The small menu beside what opened it (boards HaloTodayHold, HaloSummaryMenu), holding [HaloMenuItem]s. */
@Composable
internal fun HaloMenu(open: Boolean, onDismiss: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    DropdownMenu(
        expanded = open, onDismissRequest = onDismiss,
        offset = DpOffset(0.dp, 8.dp), shape = Corner.Menu, containerColor = Greys.Control,
        tonalElevation = 0.dp, shadowElevation = 12.dp, border = BorderStroke(1.dp, Ink.Edge),
        content = content,
    )
}

/** One row of a [HaloMenu]: its icon and full words, red when [destructive]. */
@Composable
internal fun HaloMenuItem(
    label: Int, icon: ImageVector, enabled: Boolean = true, destructive: Boolean = false, onClick: () -> Unit,
) {
    val ink: Color = when {
        !enabled -> Ink.Disabled
        destructive -> MetricColors.heartLight
        else -> Ink.Strong
    }
    DropdownMenuItem(
        text = { Text(stringResource(label), style = GlowType.body, color = ink) },
        onClick = onClick, enabled = enabled,
        leadingIcon = { Icon(icon, null, Modifier.size(20.dp), tint = ink) },
        modifier = Modifier.widthIn(min = 220.dp),
    )
}

/**
 * What can be done to a workout, behind three dots in its header (board HaloSummaryMenu): Trim start and end when it has
 * a trimmer ([onTrim]), then Delete workout, which asks first; [deleteNote] says what deleting it does. [onShare] puts
 * Share beside the dots, on a past workout.
 */
@Composable
internal fun WorkoutMenu(
    deleteNote: String, onDelete: () -> Unit, onTrim: (() -> Unit)? = null, onShare: (() -> Unit)? = null,
) {
    var open by rememberSaveable { mutableStateOf(false) }
    var confirmDelete by rememberSaveable { mutableStateOf(false) }
    // Two buttons and their gap are a little wider than the header's side, so they grow toward the title.
    Row(
        Modifier.wrapContentWidth(Alignment.End, unbounded = true),
        horizontalArrangement = Arrangement.spacedBy(Space.S4), verticalAlignment = Alignment.CenterVertically,
    ) {
        if (onShare != null) HaloIconButton(AppIcons.UploadSimple, stringResource(R.string.glow_share), onShare)
        Box {
            HaloIconButton(AppIcons.MoreVertical, stringResource(R.string.glow_more_options), { open = true })
            HaloMenu(open, { open = false }) {
                if (onTrim != null) {
                    HaloMenuItem(R.string.glow_workout_trim_title, AppIcons.Scissors) { open = false; onTrim() }
                }
                HaloMenuItem(R.string.glow_workout_delete, AppIcons.Trash, destructive = true) {
                    open = false
                    confirmDelete = true
                }
            }
        }
    }
    if (confirmDelete) {
        HaloConfirmSheet(
            stringResource(R.string.glow_workout_delete_confirm), deleteNote, stringResource(R.string.glow_delete),
            { confirmDelete = false; onDelete() }, { confirmDelete = false },
            destructive = true,
        )
    }
}

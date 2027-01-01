package org.openstrap.app.ui.root

import android.widget.Toast
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.flow.Flow
import org.openstrap.app.R
import org.openstrap.app.device.SyncSkip

/** Says why a sync the user asked for, from a pull or a Sync now button, sent nothing. Once for the whole app. */
@Composable
internal fun SyncSkippedToast(skipped: Flow<SyncSkip>) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(skipped, lifecycle, context) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            skipped.collect {
                val text = when (it) {
                    SyncSkip.UpToDate -> R.string.day_pull_up_to_date
                    SyncSkip.JustTried -> R.string.day_pull_just_tried
                }
                Toast.makeText(context, text, Toast.LENGTH_SHORT).show()
            }
        }
    }
}

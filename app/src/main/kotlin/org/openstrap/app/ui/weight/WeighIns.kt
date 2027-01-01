package org.openstrap.app.ui.weight

import androidx.compose.runtime.Immutable
import org.openstrap.app.data.db.WeighIn
import java.time.LocalDate

/** The weight log as a screen shows it: the [entries], newest first, in kilos or pounds, seen from [today]. */
@Immutable
data class WeighIns(val entries: List<WeighIn>, val imperial: Boolean, val today: LocalDate)

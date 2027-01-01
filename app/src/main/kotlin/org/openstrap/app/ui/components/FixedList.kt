package org.openstrap.app.ui.components

import androidx.compose.runtime.Immutable

/**
 * A list a composable is given that won't change afterwards. Compose counts a bare `List` as unknown, so a screen given
 * one composes again on every new copy; this one is stable and equal by its values. It reads as the list it wraps.
 */
@Immutable
class FixedList<T>(private val items: List<T> = emptyList()) : List<T> by items {
    override fun equals(other: Any?): Boolean = other is List<*> && items == other

    override fun hashCode(): Int = items.hashCode()

    override fun toString(): String = items.toString()
}

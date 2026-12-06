package org.openstrap.app.data

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import org.openstrap.app.data.db.BodyWeightRow
import org.openstrap.app.data.db.HealthDao
import org.openstrap.app.data.settings.SettingsStore
import java.util.UUID

/**
 * The user's logged body weight: the measurements, and the profile's weight kept in step with the newest one. The
 * weight in the profile is what the calorie model, the VO2max estimate and the strap read, so a weight logged here
 * becomes that too, and deleting a measurement falls back to the newest one left.
 */
class BodyWeightRepository(
    private val dao: HealthDao,
    private val settings: SettingsStore,
    /** Told of a measurement written or deleted, so it can go to Health Connect; never blocks the write. */
    private val onSaved: (BodyWeightRow) -> Unit = {},
    private val onDeleted: (BodyWeightRow) -> Unit = {},
    /** Where a new measurement's id comes from: a UUID, so Health Connect's clientRecordId stays put across edits. */
    private val newId: () -> String = { UUID.randomUUID().toString() },
) {
    /** Every measurement, newest first. */
    val entries: Flow<List<BodyWeightRow>> = dao.bodyWeights()

    /** A measurement of [weightKg] at [timestamp] (epoch seconds), logged by the user. The row written, as stored. */
    suspend fun log(weightKg: Float, timestamp: Long): BodyWeightRow {
        require(weightKg in MIN_WEIGHT_KG..MAX_WEIGHT_KG) { "weight out of range: $weightKg" }
        val row = BodyWeightRow(newId(), timestamp, weightKg, BodyWeightRow.SOURCE_MANUAL)
        dao.upsertBodyWeight(row)
        syncProfileWeight()
        onSaved(row)
        return row
    }

    /** [id]'s measurement moved to [weightKg] and [timestamp], keeping its id so Health Connect updates it. Null if gone. */
    suspend fun update(id: String, weightKg: Float, timestamp: Long): BodyWeightRow? {
        require(weightKg in MIN_WEIGHT_KG..MAX_WEIGHT_KG) { "weight out of range: $weightKg" }
        val existing = dao.bodyWeightOnce(id) ?: return null
        val updated = existing.copy(weightKg = weightKg, timestamp = timestamp)
        dao.upsertBodyWeight(updated)
        val profile = settings.profile.first()
        syncProfileWeight(force = profile.bodyMeasuredAt == existing.timestamp)
        onSaved(updated)
        return updated
    }

    /** [id]'s measurement deleted; the profile falls back to the newest one left. Null if it was already gone. */
    suspend fun delete(id: String): BodyWeightRow? {
        val existing = dao.bodyWeightOnce(id) ?: return null
        dao.deleteBodyWeight(id)
        syncProfileWeight(force = true)
        onDeleted(existing)
        return existing
    }

    /**
     * The profile's weight is the newest measurement's, dated when it was taken, so a backdated one never overwrites a
     * newer reading. A profile with no height keeps the date the user gave it.
     */
    suspend fun syncProfileWeight(force: Boolean = false) {
        val latest = dao.latestBodyWeightOnce() ?: return
        val profile = settings.profile.first()
        if (!force && profile.bodyMeasuredAt != null && latest.timestamp < profile.bodyMeasuredAt) return
        val nextMeasuredAt = if (profile.heightCm != null) latest.timestamp else profile.bodyMeasuredAt
        if (profile.weightKg != latest.weightKg || profile.bodyMeasuredAt != nextMeasuredAt) {
            settings.saveProfile(profile.copy(weightKg = latest.weightKg, bodyMeasuredAt = nextMeasuredAt))
        }
    }

    companion object {
        /** The weights a measurement may hold, in kilograms and in pounds: the profile's own accepted range. */
        const val MIN_WEIGHT_KG = 25f
        const val MAX_WEIGHT_KG = 300f
        const val MIN_WEIGHT_LB = 55f
        const val MAX_WEIGHT_LB = 660f
    }
}

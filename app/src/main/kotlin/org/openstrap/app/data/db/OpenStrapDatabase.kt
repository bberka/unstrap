package org.openstrap.app.data.db

import android.content.Context
import androidx.room.AutoMigration
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.TypeConverters
import androidx.room.migration.Migration
import java.time.ZoneId

@Database(
    entities = [
        HeartRateSample::class,
        ActivityMinute::class,
        SleepSession::class,
        SleepStage::class,
        Spo2Sample::class,
        StressSample::class,
        HrvSample::class,
        RestingHeartRate::class,
        SkinTemperature::class,
        BreathRate::class,
        PaiSample::class,
        HrvSdnnSample::class,
        Workout::class,
        WorkoutHeartRate::class,
        SportEffectRow::class,
        StrapReadinessRow::class,
        SleepSpo2Sample::class,
        OsaEventRow::class,
        OsaResultRow::class,
        DailyMaxHr::class,
        RecoveryHeartRateRow::class,
        ActivityExtendedMinute::class,
        RawRecord::class,
        HealthAlertRow::class,
        CheckInRow::class,
        DayTagRow::class,
        NightMetricsRow::class,
        AppWorkout::class,
        AppWorkoutHeartRate::class,
        DismissedWorkout::class,
        AppWorkoutRoutePoint::class,
        AppWorkoutSet::class,
        WearEventRow::class,
        HabitAgeWeekRow::class,
        DeletedWorkout::class,
        DailyCaloriesRow::class,
        SleepEdit::class,
        AppWorkoutRound::class,
        SavedWorkout::class,
        ExerciseRow::class,
        PersonalBest::class,
        BadgeRow::class,
        WeekResult::class,
        WeighIn::class,
    ],
    version = OpenStrapDatabase.VERSION,
    autoMigrations = [
        AutoMigration(from = 1, to = 2), AutoMigration(from = 2, to = 3), AutoMigration(from = 3, to = 4),
        AutoMigration(from = 4, to = 5), AutoMigration(from = 5, to = 6),
        AutoMigration(from = 6, to = 7), AutoMigration(from = 7, to = 8),
        AutoMigration(from = 8, to = 9), AutoMigration(from = 9, to = 10),
        AutoMigration(from = 10, to = 11), AutoMigration(from = 11, to = 12), AutoMigration(from = 12, to = 13),
        AutoMigration(from = 13, to = 14), AutoMigration(from = 14, to = 15),
        AutoMigration(from = 15, to = 16), AutoMigration(from = 16, to = 17), AutoMigration(from = 17, to = 18),
        AutoMigration(from = 18, to = 19), AutoMigration(from = 19, to = 20),
        AutoMigration(from = 20, to = 21), AutoMigration(from = 21, to = 22), AutoMigration(from = 22, to = 23),
        AutoMigration(from = 23, to = 24),
        AutoMigration(from = 24, to = 25, spec = SleepEditMigration::class),
        AutoMigration(from = 28, to = 29), AutoMigration(from = 29, to = 30),
        AutoMigration(from = 32, to = 33),
    ],
)
@TypeConverters(DayKeyConverter::class)
abstract class OpenStrapDatabase : RoomDatabase() {
    abstract fun healthDao(): HealthDao

    companion object {
        const val VERSION = 34

        /**
         * Migrations Room can't make itself, after the automatic ones above. [zone] is asked for when the day keys are
         * converted ([DayKeyMigration]), so it is the phone's zone when the database first opens after the upgrade.
         */
        fun migrations(zone: () -> ZoneId = ZoneId::systemDefault): Array<Migration> =
            arrayOf(
                WorkoutsMigration,
                IndicesMigration,
                DayKeyMigration(zone),
                MinuteSleepMigration,
                OrphanSleepEditMigration,
                WeighInMigration,
            )

        /** [migrations] in the phone's zone. */
        val MIGRATIONS = migrations()

        fun create(context: Context): OpenStrapDatabase =
            Room.databaseBuilder(context, OpenStrapDatabase::class.java, "openstrap.db").addMigrations(*MIGRATIONS).build()
    }
}

/**
 * Fork v33 had `body_weight`; upstream v33 added `app_workout.name` and v34 replaced the weight table with `weigh_in`.
 * Move any existing fork weigh-ins over and drop the old table so the v34 schema matches upstream.
 */
private val WeighInMigration = object : Migration(33, 34) {
    override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE `app_workout` ADD COLUMN `name` TEXT")
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `weigh_in` (`id` TEXT NOT NULL, `time` INTEGER NOT NULL, " +
                "`kg` REAL NOT NULL, `source` INTEGER NOT NULL DEFAULT 0, `origin` TEXT, " +
                "`updatedAt` INTEGER NOT NULL DEFAULT 0, `deleted` INTEGER NOT NULL DEFAULT 0, PRIMARY KEY(`id`))",
        )
        db.execSQL(
            "INSERT OR IGNORE INTO `weigh_in` (`id`, `time`, `kg`, `source`, `origin`, `updatedAt`, `deleted`) " +
                "SELECT `id`, `timestamp`, `weightKg`, `source`, NULL, 0, 0 FROM `body_weight`",
        )
        db.execSQL("DROP TABLE IF EXISTS `body_weight`")
    }
}

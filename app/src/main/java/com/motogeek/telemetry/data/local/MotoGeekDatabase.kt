package com.motogeek.telemetry.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.motogeek.telemetry.BuildConfig

@Database(
    entities = [
        MotorcycleEntity::class,
        RideSessionEntity::class,
        CornerEventEntity::class,
        TelemetryTrackPointEntity::class,
        MaintenanceTaskEntity::class,
        ServiceLogEntity::class,
        FuelLogEntity::class,
        PartLogEntity::class,
        ReminderEntity::class,
        AppLogEntity::class,
        CloudSyncStateEntity::class,
        ActiveNavigationStateEntity::class,
        PlannedRouteEntity::class,
        SavedWaypointEntity::class,
        DvrDriveUploadSessionEntity::class
    ],
    version = 7,
    exportSchema = true
)
abstract class MotoGeekDatabase : RoomDatabase() {
    abstract fun motoGeekDao(): MotoGeekDao

    fun checkpointForPowerLoss() {
        openHelper.writableDatabase.query("PRAGMA wal_checkpoint(TRUNCATE)").use { it.moveToFirst() }
    }

    companion object {
        @Volatile
        private var INSTANCE: MotoGeekDatabase? = null

        private fun hasColumn(db: SupportSQLiteDatabase, table: String, column: String): Boolean {
            db.query("PRAGMA table_info($table)").use { cursor ->
                val nameIndex = cursor.getColumnIndex("name")
                if (nameIndex == -1) return false
                while (cursor.moveToNext()) {
                    if (cursor.getString(nameIndex) == column) {
                        return true
                    }
                }
            }
            return false
        }

        val MIGRATION_6_7 = object : Migration(6, 7) {
            override fun migrate(db: SupportSQLiteDatabase) {
                if (!hasColumn(db, "telemetry_track_points", "engineLoadPct")) {
                    db.execSQL("ALTER TABLE telemetry_track_points ADD COLUMN engineLoadPct REAL")
                }
                if (!hasColumn(db, "telemetry_track_points", "intakeAirTempC")) {
                    db.execSQL("ALTER TABLE telemetry_track_points ADD COLUMN intakeAirTempC REAL")
                }
                if (!hasColumn(db, "telemetry_track_points", "ecuSpeedKmh")) {
                    db.execSQL("ALTER TABLE telemetry_track_points ADD COLUMN ecuSpeedKmh INTEGER")
                }
                if (!hasColumn(db, "telemetry_track_points", "headingDeg")) {
                    db.execSQL("ALTER TABLE telemetry_track_points ADD COLUMN headingDeg REAL")
                }
            }
        }

        val MIGRATION_5_6 = object : Migration(5, 6) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS dvr_drive_upload_sessions (" +
                        "localPath TEXT NOT NULL PRIMARY KEY, " +
                        "sessionUri TEXT NOT NULL, " +
                        "fileSize INTEGER NOT NULL, " +
                        "confirmedOffset INTEGER NOT NULL, " +
                        "createdAtMs INTEGER NOT NULL)"
                )
            }
        }

        val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                if (!hasColumn(db, "telemetry_track_points", "engineRpm")) {
                    db.execSQL("ALTER TABLE telemetry_track_points ADD COLUMN engineRpm INTEGER")
                }
                if (!hasColumn(db, "telemetry_track_points", "throttlePct")) {
                    db.execSQL("ALTER TABLE telemetry_track_points ADD COLUMN throttlePct REAL")
                }
                if (!hasColumn(db, "telemetry_track_points", "coolantTempC")) {
                    db.execSQL("ALTER TABLE telemetry_track_points ADD COLUMN coolantTempC REAL")
                }
                if (!hasColumn(db, "telemetry_track_points", "estimatedGear")) {
                    db.execSQL("ALTER TABLE telemetry_track_points ADD COLUMN estimatedGear TEXT")
                }
                if (!hasColumn(db, "telemetry_track_points", "batteryVoltageV")) {
                    db.execSQL("ALTER TABLE telemetry_track_points ADD COLUMN batteryVoltageV REAL")
                }
            }
        }

        val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                if (!hasColumn(db, "motorcycles", "vehicleProfileType")) {
                    db.execSQL("ALTER TABLE motorcycles ADD COLUMN vehicleProfileType TEXT NOT NULL DEFAULT 'MOTO_ROAD'")
                }
                if (!hasColumn(db, "motorcycles", "tankCapacityLiters")) {
                    db.execSQL("ALTER TABLE motorcycles ADD COLUMN tankCapacityLiters REAL")
                }
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS active_navigation_state (" +
                        "id TEXT NOT NULL PRIMARY KEY, " +
                        "routeId TEXT, " +
                        "vehicleId TEXT NOT NULL, " +
                        "waypointsJson TEXT NOT NULL, " +
                        "currentWaypointIndex INTEGER NOT NULL, " +
                        "remainingPolylineEncoded TEXT NOT NULL, " +
                        "activeRoutingProfile TEXT NOT NULL, " +
                        "isNavigating INTEGER NOT NULL, " +
                        "updatedAtEpochMs INTEGER NOT NULL)"
                )
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS planned_routes (" +
                        "routeId TEXT NOT NULL PRIMARY KEY, " +
                        "name TEXT NOT NULL, " +
                        "targetVehicleProfile TEXT NOT NULL, " +
                        "routingProfile TEXT NOT NULL, " +
                        "waypointsJson TEXT NOT NULL, " +
                        "shapingPointsJson TEXT NOT NULL, " +
                        "legsJson TEXT NOT NULL, " +
                        "encodedPolyline TEXT NOT NULL, " +
                        "distanceMeters REAL NOT NULL, " +
                        "durationSeconds INTEGER NOT NULL, " +
                        "elevationGainMeters REAL NOT NULL, " +
                        "note TEXT NOT NULL, " +
                        "updatedAtEpochMs INTEGER NOT NULL, " +
                        "isDeleted INTEGER NOT NULL)"
                )
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS saved_waypoints (" +
                        "waypointId TEXT NOT NULL PRIMARY KEY, " +
                        "name TEXT NOT NULL, " +
                        "latitude REAL NOT NULL, " +
                        "longitude REAL NOT NULL, " +
                        "category TEXT NOT NULL, " +
                        "note TEXT NOT NULL, " +
                        "updatedAtEpochMs INTEGER NOT NULL, " +
                        "isDeleted INTEGER NOT NULL)"
                )
            }
        }

        val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("CREATE TABLE IF NOT EXISTS cloud_sync_state (accountEmail TEXT NOT NULL PRIMARY KEY, stateJson TEXT NOT NULL)")
            }
        }


        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                if (!hasColumn(db, "motorcycles", "name")) {
                    db.execSQL("ALTER TABLE motorcycles ADD COLUMN name TEXT NOT NULL DEFAULT ''")
                }
                if (!hasColumn(db, "service_logs", "notes")) {
                    db.execSQL("ALTER TABLE service_logs ADD COLUMN notes TEXT NOT NULL DEFAULT ''")
                }
                if (!hasColumn(db, "ride_sessions", "notes")) {
                    db.execSQL("ALTER TABLE ride_sessions ADD COLUMN notes TEXT")
                }
                db.execSQL("CREATE TABLE IF NOT EXISTS app_logs (logId TEXT NOT NULL, motorcycleId TEXT NOT NULL, timestampEpochMs INTEGER NOT NULL, category TEXT NOT NULL, title TEXT NOT NULL, details TEXT NOT NULL, iconKey TEXT NOT NULL, PRIMARY KEY(logId), FOREIGN KEY(motorcycleId) REFERENCES motorcycles(id) ON UPDATE NO ACTION ON DELETE CASCADE)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_app_logs_motorcycleId ON app_logs (motorcycleId)")
            }
        }

        fun getDatabase(context: Context): MotoGeekDatabase {
            return INSTANCE ?: synchronized(this) {
                val builder = Room.databaseBuilder(
                    context.applicationContext,
                    MotoGeekDatabase::class.java,
                    "motogeek_database"
                )
                    .addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5, MIGRATION_5_6, MIGRATION_6_7)
                if (BuildConfig.IS_DVR_LAUNCHER) {
                    builder.addCallback(object : Callback() {
                        override fun onOpen(db: SupportSQLiteDatabase) {
                            super.onOpen(db)
                            db.query("PRAGMA synchronous = FULL").use { it.moveToFirst() }
                        }
                    })
                }
                val instance = builder.build()
                INSTANCE = instance
                instance
            }
        }
    }
}

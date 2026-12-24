package com.example.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
  entities = [
    StudentEntity::class,
    AttendanceEntity::class,
    SessionDateEntity::class,
    SettingsEntity::class,
    BackupLogEntity::class,
    AuditLogEntity::class,
    CachedProfileEntity::class,
    CachedRoomEntity::class,
    CachedAssignmentEntity::class,
    PendingDeletionEntity::class,
    CachedServerAuditEntity::class,
  ],
  version = 3,
  exportSchema = false,
)
abstract class AppDatabase : RoomDatabase() {
  abstract fun studentDao(): StudentDao
  abstract fun attendanceDao(): AttendanceDao
  abstract fun sessionDateDao(): SessionDateDao
  abstract fun settingsDao(): SettingsDao
  abstract fun backupLogDao(): BackupLogDao
  abstract fun auditLogDao(): AuditLogDao
  abstract fun cachedProfileDao(): CachedProfileDao
  abstract fun cachedRoomDao(): CachedRoomDao
  abstract fun cachedAssignmentDao(): CachedAssignmentDao
  abstract fun pendingDeletionDao(): PendingDeletionDao
  abstract fun cachedServerAuditDao(): CachedServerAuditDao

  companion object {
    const val DB_NAME = "study_prep_attendance.db"

    /**
     * Non-destructive migration preserving 100% of v1 students, attendance, notes,
     * backup history, and settings while adding Supabase sync columns and cache tables.
     */
    val MIGRATION_1_2 = object : Migration(1, 2) {
      override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE students ADD COLUMN remoteId TEXT")
        db.execSQL("ALTER TABLE students ADD COLUMN syncState TEXT NOT NULL DEFAULT 'PENDING'")

        db.execSQL("ALTER TABLE attendance ADD COLUMN remoteId TEXT")
        db.execSQL("ALTER TABLE attendance ADD COLUMN recordedById TEXT NOT NULL DEFAULT ''")
        db.execSQL("ALTER TABLE attendance ADD COLUMN recordedByName TEXT NOT NULL DEFAULT ''")
        db.execSQL("ALTER TABLE attendance ADD COLUMN syncState TEXT NOT NULL DEFAULT 'PENDING'")

        db.execSQL("ALTER TABLE settings ADD COLUMN lastSyncedAt INTEGER NOT NULL DEFAULT 0")
        db.execSQL("ALTER TABLE settings ADD COLUMN lastSyncError TEXT NOT NULL DEFAULT ''")

        db.execSQL(
          """
          CREATE TABLE IF NOT EXISTS `cached_profiles` (
            `id` TEXT NOT NULL,
            `email` TEXT NOT NULL,
            `fullName` TEXT NOT NULL,
            `role` TEXT NOT NULL,
            `isActive` INTEGER NOT NULL,
            `updatedAt` INTEGER NOT NULL,
            PRIMARY KEY(`id`)
          )
          """.trimIndent()
        )
        db.execSQL(
          """
          CREATE TABLE IF NOT EXISTS `cached_rooms` (
            `id` TEXT NOT NULL,
            `roomNumber` TEXT NOT NULL,
            `floor` TEXT NOT NULL,
            `capacity` INTEGER NOT NULL,
            `notes` TEXT NOT NULL,
            `updatedAt` INTEGER NOT NULL,
            PRIMARY KEY(`id`)
          )
          """.trimIndent()
        )
        db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_cached_rooms_roomNumber` ON `cached_rooms` (`roomNumber`)")
        db.execSQL(
          """
          CREATE TABLE IF NOT EXISTS `cached_assignments` (
            `id` TEXT NOT NULL,
            `teacherId` TEXT NOT NULL,
            `studentRemoteId` TEXT,
            `groupName` TEXT NOT NULL,
            `gradeClass` TEXT NOT NULL,
            `room` TEXT NOT NULL,
            PRIMARY KEY(`id`)
          )
          """.trimIndent()
        )
      }
    }

    /**
     * Non-destructive migration adding offline attendance deletion tombstones and
     * cached server-side audit history without altering any existing v2 records.
     */
    val MIGRATION_2_3 = object : Migration(2, 3) {
      override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
          """
          CREATE TABLE IF NOT EXISTS `pending_deletions` (
            `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
            `studentId` INTEGER NOT NULL,
            `studentRemoteId` TEXT NOT NULL,
            `date` TEXT NOT NULL,
            `shift` INTEGER NOT NULL,
            `period` INTEGER NOT NULL,
            `clientUpdatedAt` INTEGER NOT NULL,
            `reason` TEXT NOT NULL
          )
          """.trimIndent()
        )
        db.execSQL(
          "CREATE UNIQUE INDEX IF NOT EXISTS `index_pending_deletions_studentId_date_shift_period` " +
            "ON `pending_deletions` (`studentId`, `date`, `shift`, `period`)"
        )
        db.execSQL(
          """
          CREATE TABLE IF NOT EXISTS `cached_server_audit` (
            `id` TEXT NOT NULL,
            `eventTime` INTEGER NOT NULL,
            `date` TEXT NOT NULL,
            `shift` INTEGER NOT NULL,
            `period` INTEGER NOT NULL,
            `studentName` TEXT NOT NULL,
            `actorName` TEXT NOT NULL,
            `action` TEXT NOT NULL,
            `previousStatus` TEXT NOT NULL,
            `newStatus` TEXT NOT NULL,
            `detail` TEXT NOT NULL,
            PRIMARY KEY(`id`)
          )
          """.trimIndent()
        )
        db.execSQL(
          "CREATE INDEX IF NOT EXISTS `index_cached_server_audit_eventTime` " +
            "ON `cached_server_audit` (`eventTime`)"
        )
      }
    }

    @Volatile private var instance: AppDatabase? = null

    fun getInstance(context: Context): AppDatabase {
      return instance ?: synchronized(this) {
        instance ?: Room.databaseBuilder(
          context.applicationContext,
          AppDatabase::class.java,
          DB_NAME,
        )
          .addMigrations(MIGRATION_1_2, MIGRATION_2_3)
          // Never allow destructive fallback — existing attendance records must never be wiped!
          .setJournalMode(JournalMode.WRITE_AHEAD_LOGGING)
          .build()
          .also { instance = it }
      }
    }

    fun getDatabasePath(context: Context): String {
      return context.applicationContext.getDatabasePath(DB_NAME).absolutePath
    }
  }
}

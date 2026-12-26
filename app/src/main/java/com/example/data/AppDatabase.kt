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
    DepartureScheduleEntity::class,
    DepartureRecordEntity::class,
    DisruptionRecordEntity::class,
    BehaviorCategoryEntity::class,
    BehaviorRecordEntity::class,
    LeaveRecordEntity::class,
    AlertRuleEntity::class,
    AdminNotificationEntity::class,
  ],
  version = 5,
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
  abstract fun departureScheduleDao(): DepartureScheduleDao
  abstract fun departureRecordDao(): DepartureRecordDao
  abstract fun disruptionRecordDao(): DisruptionRecordDao
  abstract fun behaviorCategoryDao(): BehaviorCategoryDao
  abstract fun behaviorRecordDao(): BehaviorRecordDao
  abstract fun leaveRecordDao(): LeaveRecordDao
  abstract fun alertRuleDao(): AlertRuleDao
  abstract fun adminNotificationDao(): AdminNotificationDao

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

    /**
     * Non-destructive migration v3 -> v4 adding departure schedules, morning/evening
     * departure records, study-prep disruption (X) records, finalized lock columns on
     * attendance, and enriched audit history fields.
     */
    val MIGRATION_3_4 = object : Migration(3, 4) {
      override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE attendance ADD COLUMN isFinalized INTEGER NOT NULL DEFAULT 0")
        db.execSQL("ALTER TABLE attendance ADD COLUMN finalizedAt INTEGER NOT NULL DEFAULT 0")
        db.execSQL("ALTER TABLE attendance ADD COLUMN finalizedById TEXT NOT NULL DEFAULT ''")
        db.execSQL("ALTER TABLE attendance ADD COLUMN finalizedByName TEXT NOT NULL DEFAULT ''")
        db.execSQL("ALTER TABLE attendance ADD COLUMN recordedAtLocal INTEGER NOT NULL DEFAULT 0")
        db.execSQL("ALTER TABLE attendance ADD COLUMN serverSyncedAt INTEGER NOT NULL DEFAULT 0")

        db.execSQL("ALTER TABLE cached_server_audit ADD COLUMN recordType TEXT NOT NULL DEFAULT ''")
        db.execSQL("ALTER TABLE cached_server_audit ADD COLUMN recordedValues TEXT NOT NULL DEFAULT ''")
        db.execSQL("ALTER TABLE cached_server_audit ADD COLUMN syncedFromOffline INTEGER NOT NULL DEFAULT 0")

        db.execSQL(
          """
          CREATE TABLE IF NOT EXISTS `departure_schedules` (
            `id` TEXT NOT NULL,
            `dayOfWeek` INTEGER NOT NULL,
            `session` TEXT NOT NULL,
            `scheduledTime` TEXT NOT NULL,
            `updatedAt` INTEGER NOT NULL,
            `updatedByName` TEXT NOT NULL,
            `remoteId` TEXT,
            `syncState` TEXT NOT NULL,
            PRIMARY KEY(`id`)
          )
          """.trimIndent()
        )
        db.execSQL(
          "CREATE UNIQUE INDEX IF NOT EXISTS `index_departure_schedules_dayOfWeek_session` " +
            "ON `departure_schedules` (`dayOfWeek`, `session`)"
        )

        db.execSQL(
          """
          CREATE TABLE IF NOT EXISTS `departure_records` (
            `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
            `clientRecordId` TEXT NOT NULL,
            `studentId` INTEGER NOT NULL,
            `date` TEXT NOT NULL,
            `session` TEXT NOT NULL,
            `scheduledTime` TEXT NOT NULL,
            `actualTime` TEXT NOT NULL,
            `lateMinutes` INTEGER NOT NULL,
            `reason` TEXT NOT NULL,
            `notes` TEXT NOT NULL,
            `recordedById` TEXT NOT NULL,
            `recordedByName` TEXT NOT NULL,
            `recordedAtLocal` INTEGER NOT NULL,
            `serverSyncedAt` INTEGER NOT NULL,
            `isFinalized` INTEGER NOT NULL,
            `finalizedAt` INTEGER NOT NULL,
            `remoteId` TEXT,
            `syncState` TEXT NOT NULL,
            `updatedAt` INTEGER NOT NULL,
            FOREIGN KEY(`studentId`) REFERENCES `students`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE
          )
          """.trimIndent()
        )
        db.execSQL(
          "CREATE UNIQUE INDEX IF NOT EXISTS `index_departure_records_clientRecordId` " +
            "ON `departure_records` (`clientRecordId`)"
        )
        db.execSQL(
          "CREATE INDEX IF NOT EXISTS `index_departure_records_studentId` ON `departure_records` (`studentId`)"
        )
        db.execSQL(
          "CREATE INDEX IF NOT EXISTS `index_departure_records_date_session` ON `departure_records` (`date`, `session`)"
        )

        db.execSQL(
          """
          CREATE TABLE IF NOT EXISTS `disruption_records` (
            `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
            `clientRecordId` TEXT NOT NULL,
            `studentId` INTEGER NOT NULL,
            `date` TEXT NOT NULL,
            `shift` INTEGER NOT NULL,
            `period` INTEGER NOT NULL,
            `reason` TEXT NOT NULL,
            `notes` TEXT NOT NULL,
            `recordedById` TEXT NOT NULL,
            `recordedByName` TEXT NOT NULL,
            `recordedAtLocal` INTEGER NOT NULL,
            `serverSyncedAt` INTEGER NOT NULL,
            `isFinalized` INTEGER NOT NULL,
            `finalizedAt` INTEGER NOT NULL,
            `remoteId` TEXT,
            `syncState` TEXT NOT NULL,
            `updatedAt` INTEGER NOT NULL,
            FOREIGN KEY(`studentId`) REFERENCES `students`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE
          )
          """.trimIndent()
        )
        db.execSQL(
          "CREATE UNIQUE INDEX IF NOT EXISTS `index_disruption_records_clientRecordId` " +
            "ON `disruption_records` (`clientRecordId`)"
        )
        db.execSQL(
          "CREATE INDEX IF NOT EXISTS `index_disruption_records_studentId` ON `disruption_records` (`studentId`)"
        )
        db.execSQL(
          "CREATE INDEX IF NOT EXISTS `index_disruption_records_date_shift_period` " +
            "ON `disruption_records` (`date`, `shift`, `period`)"
        )
      }
    }

    /**
     * Non-destructive migration v4 -> v5 adding optional parent contact columns on students,
     * schedule enable/disable flag, deviceTime/correctionReason on audit cache, and the new
     * behavior journal, leave records, alert rules, and admin notification tables.
     * Existing attendance, students, departure, and disruption data are 100% preserved.
     */
    val MIGRATION_4_5 = object : Migration(4, 5) {
      override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE students ADD COLUMN fatherName TEXT NOT NULL DEFAULT ''")
        db.execSQL("ALTER TABLE students ADD COLUMN fatherPhone TEXT NOT NULL DEFAULT ''")
        db.execSQL("ALTER TABLE students ADD COLUMN motherName TEXT NOT NULL DEFAULT ''")
        db.execSQL("ALTER TABLE students ADD COLUMN motherPhone TEXT NOT NULL DEFAULT ''")
        db.execSQL("ALTER TABLE students ADD COLUMN emergencyContactName TEXT NOT NULL DEFAULT ''")
        db.execSQL("ALTER TABLE students ADD COLUMN emergencyContactPhone TEXT NOT NULL DEFAULT ''")
        db.execSQL("ALTER TABLE students ADD COLUMN emergencyContactRelation TEXT NOT NULL DEFAULT ''")

        db.execSQL("ALTER TABLE departure_schedules ADD COLUMN isEnabled INTEGER NOT NULL DEFAULT 1")

        db.execSQL("ALTER TABLE cached_server_audit ADD COLUMN deviceTime INTEGER NOT NULL DEFAULT 0")
        db.execSQL("ALTER TABLE cached_server_audit ADD COLUMN correctionReason TEXT NOT NULL DEFAULT ''")

        db.execSQL(
          """
          CREATE TABLE IF NOT EXISTS `behavior_categories` (
            `id` TEXT NOT NULL,
            `code` TEXT NOT NULL,
            `nameEn` TEXT NOT NULL,
            `nameTj` TEXT NOT NULL,
            `classification` TEXT NOT NULL,
            `isEnabled` INTEGER NOT NULL,
            `sortOrder` INTEGER NOT NULL,
            `remoteId` TEXT,
            `syncState` TEXT NOT NULL,
            `updatedAt` INTEGER NOT NULL,
            PRIMARY KEY(`id`)
          )
          """.trimIndent()
        )
        db.execSQL(
          "CREATE UNIQUE INDEX IF NOT EXISTS `index_behavior_categories_code` ON `behavior_categories` (`code`)"
        )

        db.execSQL(
          """
          CREATE TABLE IF NOT EXISTS `behavior_records` (
            `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
            `clientRecordId` TEXT NOT NULL,
            `studentId` INTEGER NOT NULL,
            `categoryId` TEXT NOT NULL,
            `categoryLabel` TEXT NOT NULL,
            `classification` TEXT NOT NULL,
            `date` TEXT NOT NULL,
            `incidentTime` TEXT NOT NULL,
            `notes` TEXT NOT NULL,
            `recordedById` TEXT NOT NULL,
            `recordedByName` TEXT NOT NULL,
            `recordedAtLocal` INTEGER NOT NULL,
            `serverSyncedAt` INTEGER NOT NULL,
            `isFinalized` INTEGER NOT NULL,
            `isVoided` INTEGER NOT NULL,
            `voidReason` TEXT NOT NULL,
            `correctionNotes` TEXT NOT NULL,
            `correctedByName` TEXT NOT NULL,
            `correctedAt` INTEGER NOT NULL,
            `remoteId` TEXT,
            `syncState` TEXT NOT NULL,
            `updatedAt` INTEGER NOT NULL,
            FOREIGN KEY(`studentId`) REFERENCES `students`(`id`) ON UPDATE NO ACTION ON DELETE RESTRICT
          )
          """.trimIndent()
        )
        db.execSQL(
          "CREATE UNIQUE INDEX IF NOT EXISTS `index_behavior_records_clientRecordId` ON `behavior_records` (`clientRecordId`)"
        )
        db.execSQL(
          "CREATE INDEX IF NOT EXISTS `index_behavior_records_studentId` ON `behavior_records` (`studentId`)"
        )
        db.execSQL(
          "CREATE INDEX IF NOT EXISTS `index_behavior_records_date_classification` ON `behavior_records` (`date`, `classification`)"
        )

        db.execSQL(
          """
          CREATE TABLE IF NOT EXISTS `leave_records` (
            `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
            `clientRecordId` TEXT NOT NULL,
            `studentId` INTEGER NOT NULL,
            `startDate` TEXT NOT NULL,
            `expectedReturnDate` TEXT NOT NULL,
            `actualReturnDate` TEXT NOT NULL,
            `reason` TEXT NOT NULL,
            `recordedById` TEXT NOT NULL,
            `recordedByName` TEXT NOT NULL,
            `recordedAtLocal` INTEGER NOT NULL,
            `serverSyncedAt` INTEGER NOT NULL,
            `remoteId` TEXT,
            `syncState` TEXT NOT NULL,
            `updatedAt` INTEGER NOT NULL,
            FOREIGN KEY(`studentId`) REFERENCES `students`(`id`) ON UPDATE NO ACTION ON DELETE RESTRICT
          )
          """.trimIndent()
        )
        db.execSQL(
          "CREATE UNIQUE INDEX IF NOT EXISTS `index_leave_records_clientRecordId` ON `leave_records` (`clientRecordId`)"
        )
        db.execSQL(
          "CREATE INDEX IF NOT EXISTS `index_leave_records_studentId` ON `leave_records` (`studentId`)"
        )
        db.execSQL(
          "CREATE INDEX IF NOT EXISTS `index_leave_records_startDate_expectedReturnDate` ON `leave_records` (`startDate`, `expectedReturnDate`)"
        )

        db.execSQL(
          """
          CREATE TABLE IF NOT EXISTS `alert_rules` (
            `id` TEXT NOT NULL,
            `category` TEXT NOT NULL,
            `title` TEXT NOT NULL,
            `threshold` INTEGER NOT NULL,
            `period` TEXT NOT NULL,
            `isEnabled` INTEGER NOT NULL,
            `remoteId` TEXT,
            `syncState` TEXT NOT NULL,
            `updatedAt` INTEGER NOT NULL,
            PRIMARY KEY(`id`)
          )
          """.trimIndent()
        )

        db.execSQL(
          """
          CREATE TABLE IF NOT EXISTS `admin_notifications` (
            `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
            `dedupeKey` TEXT NOT NULL,
            `ruleId` TEXT NOT NULL,
            `studentId` INTEGER NOT NULL,
            `studentName` TEXT NOT NULL,
            `gradeClass` TEXT NOT NULL,
            `room` TEXT NOT NULL,
            `category` TEXT NOT NULL,
            `incidentCount` INTEGER NOT NULL,
            `periodKey` TEXT NOT NULL,
            `message` TEXT NOT NULL,
            `createdAt` INTEGER NOT NULL,
            `isRead` INTEGER NOT NULL,
            `remoteId` TEXT,
            `syncState` TEXT NOT NULL
          )
          """.trimIndent()
        )
        db.execSQL(
          "CREATE UNIQUE INDEX IF NOT EXISTS `index_admin_notifications_dedupeKey` ON `admin_notifications` (`dedupeKey`)"
        )
        db.execSQL(
          "CREATE INDEX IF NOT EXISTS `index_admin_notifications_isRead_createdAt` ON `admin_notifications` (`isRead`, `createdAt`)"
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
          .addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5)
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

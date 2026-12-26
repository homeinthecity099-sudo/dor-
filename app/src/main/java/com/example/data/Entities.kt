package com.example.data

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

object SyncStates {
  const val PENDING = "PENDING"
  const val SYNCED = "SYNCED"
  const val ERROR = "ERROR"
}

@Entity(
  tableName = "students",
  indices = [
    Index(value = ["studentCode"], unique = true),
    Index(value = ["fullName", "gradeClass", "room"]),
  ],
)
data class StudentEntity(
  @PrimaryKey(autoGenerate = true) val id: Long = 0,
  val studentCode: String,
  val fullName: String,
  val gradeClass: String = "",
  val groupName: String = "",
  val room: String = "",
  val dateAdded: String,
  val isArchived: Boolean = false,
  val notes: String = "",
  val createdAt: Long = System.currentTimeMillis(),
  val updatedAt: Long = System.currentTimeMillis(),
  val remoteId: String? = null,
  val syncState: String = SyncStates.PENDING,
  val fatherName: String = "",
  val fatherPhone: String = "",
  val motherName: String = "",
  val motherPhone: String = "",
  val emergencyContactName: String = "",
  val emergencyContactPhone: String = "",
  val emergencyContactRelation: String = "",
)

@Entity(
  tableName = "attendance",
  foreignKeys = [
    ForeignKey(
      entity = StudentEntity::class,
      parentColumns = ["id"],
      childColumns = ["studentId"],
      onDelete = ForeignKey.CASCADE,
    )
  ],
  indices = [
    Index(value = ["studentId", "date", "shift", "period"], unique = true),
    Index(value = ["date", "shift"]),
    Index(value = ["studentId"]),
  ],
)
data class AttendanceEntity(
  @PrimaryKey(autoGenerate = true) val id: Long = 0,
  val studentId: Long,
  val date: String,
  val shift: Int,
  val period: Int,
  val status: String,
  val lateMinutes: Int = 0,
  val reason: String = "",
  val notes: String = "",
  val updatedAt: Long = System.currentTimeMillis(),
  val remoteId: String? = null,
  val recordedById: String = "",
  val recordedByName: String = "",
  val syncState: String = SyncStates.PENDING,
  val isFinalized: Boolean = false,
  val finalizedAt: Long = 0L,
  val finalizedById: String = "",
  val finalizedByName: String = "",
  val recordedAtLocal: Long = 0L,
  val serverSyncedAt: Long = 0L,
)

@Entity(tableName = "session_dates")
data class SessionDateEntity(
  @PrimaryKey val date: String,
  val note: String = "",
  val createdAt: Long = System.currentTimeMillis(),
)

@Entity(tableName = "settings")
data class SettingsEntity(
  @PrimaryKey val id: Int = 1,
  val schoolName: String = "Dormitory Evening Study Prep",
  val teacherName: String = "",
  val shift1Label: String = "Shift 1",
  val shift1Start: String = "17:00",
  val shift1End: String = "17:40",
  val shift2Label: String = "Shift 2",
  val shift2Start: String = "18:30",
  val shift2End: String = "19:45",
  val attnUnexcusedAbsences: Int = 1,
  val attnLateCount: Int = 2,
  val attnLateMinutes: Int = 20,
  val critUnexcusedAbsences: Int = 3,
  val critAbsencesForCombo: Int = 2,
  val critLateForCombo: Int = 2,
  val critLateMinutes: Int = 45,
  val language: String = "en",
  val themeMode: String = "light",
  val backupFolderUri: String = "",
  val lastSavedAt: Long = 0L,
  val lastAutoBackupDate: String = "",
  val lastSyncedAt: Long = 0L,
  val lastSyncError: String = "",
)

@Entity(tableName = "backup_logs")
data class BackupLogEntity(
  @PrimaryKey(autoGenerate = true) val id: Long = 0,
  val fileName: String,
  val filePath: String,
  val createdAt: Long = System.currentTimeMillis(),
  val type: String,
  val studentCount: Int = 0,
  val attendanceCount: Int = 0,
  val sizeBytes: Long = 0L,
  val note: String = "",
)

@Entity(
  tableName = "audit_logs",
  indices = [Index(value = ["timestamp"]), Index(value = ["date"])],
)
data class AuditLogEntity(
  @PrimaryKey(autoGenerate = true) val id: Long = 0,
  val timestamp: Long = System.currentTimeMillis(),
  val date: String,
  val shift: Int = 0,
  val period: Int = 0,
  val studentId: Long = 0,
  val studentName: String = "",
  val action: String,
  val previousStatus: String = "",
  val newStatus: String = "",
  val detail: String = "",
)

@Entity(tableName = "cached_profiles")
data class CachedProfileEntity(
  @PrimaryKey val id: String,
  val email: String,
  val fullName: String,
  val role: String = "teacher",
  val isActive: Boolean = true,
  val updatedAt: Long = System.currentTimeMillis(),
)

@Entity(
  tableName = "cached_rooms",
  indices = [Index(value = ["roomNumber"], unique = true)],
)
data class CachedRoomEntity(
  @PrimaryKey val id: String,
  val roomNumber: String,
  val floor: String = "",
  val capacity: Int = 4,
  val notes: String = "",
  val updatedAt: Long = System.currentTimeMillis(),
)

@Entity(tableName = "cached_assignments")
data class CachedAssignmentEntity(
  @PrimaryKey val id: String,
  val teacherId: String,
  val studentRemoteId: String? = null,
  val groupName: String = "",
  val gradeClass: String = "",
  val room: String = "",
)

@Entity(
  tableName = "pending_deletions",
  indices = [
    Index(value = ["studentId", "date", "shift", "period"], unique = true),
  ],
)
data class PendingDeletionEntity(
  @PrimaryKey(autoGenerate = true) val id: Long = 0,
  val studentId: Long,
  val studentRemoteId: String,
  val date: String,
  val shift: Int,
  val period: Int,
  val clientUpdatedAt: Long = System.currentTimeMillis(),
  val reason: String = "",
)

@Entity(
  tableName = "cached_server_audit",
  indices = [Index(value = ["eventTime"])],
)
data class CachedServerAuditEntity(
  @PrimaryKey val id: String,
  val eventTime: Long = 0L,
  val date: String = "",
  val shift: Int = 0,
  val period: Int = 0,
  val studentName: String = "",
  val actorName: String = "",
  val action: String = "",
  val previousStatus: String = "",
  val newStatus: String = "",
  val detail: String = "",
  val recordType: String = "",
  val recordedValues: String = "",
  val syncedFromOffline: Boolean = false,
  val deviceTime: Long = 0L,
  val correctionReason: String = "",
)

@Entity(
  tableName = "departure_schedules",
  indices = [Index(value = ["dayOfWeek", "session"], unique = true)],
)
data class DepartureScheduleEntity(
  @PrimaryKey val id: String,
  val dayOfWeek: Int, // 1=Monday .. 7=Sunday
  val session: String, // "MORNING" or "EVENING"
  val scheduledTime: String, // "HH:mm"
  val updatedAt: Long = System.currentTimeMillis(),
  val updatedByName: String = "",
  val remoteId: String? = null,
  val syncState: String = SyncStates.PENDING,
  val isEnabled: Boolean = true,
)

@Entity(
  tableName = "departure_records",
  foreignKeys = [
    ForeignKey(
      entity = StudentEntity::class,
      parentColumns = ["id"],
      childColumns = ["studentId"],
      onDelete = ForeignKey.CASCADE,
    )
  ],
  indices = [
    Index(value = ["clientRecordId"], unique = true),
    Index(value = ["studentId"]),
    Index(value = ["date", "session"]),
  ],
)
data class DepartureRecordEntity(
  @PrimaryKey(autoGenerate = true) val id: Long = 0,
  val clientRecordId: String,
  val studentId: Long,
  val date: String,
  val session: String, // "MORNING" or "EVENING"
  val scheduledTime: String, // "HH:mm" snapshot at recording time
  val actualTime: String, // "HH:mm"
  val lateMinutes: Int = 0,
  val reason: String = "",
  val notes: String = "",
  val recordedById: String = "",
  val recordedByName: String = "",
  val recordedAtLocal: Long = System.currentTimeMillis(),
  val serverSyncedAt: Long = 0L,
  val isFinalized: Boolean = false,
  val finalizedAt: Long = 0L,
  val remoteId: String? = null,
  val syncState: String = SyncStates.PENDING,
  val updatedAt: Long = System.currentTimeMillis(),
)

@Entity(
  tableName = "disruption_records",
  foreignKeys = [
    ForeignKey(
      entity = StudentEntity::class,
      parentColumns = ["id"],
      childColumns = ["studentId"],
      onDelete = ForeignKey.CASCADE,
    )
  ],
  indices = [
    Index(value = ["clientRecordId"], unique = true),
    Index(value = ["studentId"]),
    Index(value = ["date", "shift", "period"]),
  ],
)
data class DisruptionRecordEntity(
  @PrimaryKey(autoGenerate = true) val id: Long = 0,
  val clientRecordId: String,
  val studentId: Long,
  val date: String,
  val shift: Int = 1,
  val period: Int = 1,
  val reason: String = "",
  val notes: String = "",
  val recordedById: String = "",
  val recordedByName: String = "",
  val recordedAtLocal: Long = System.currentTimeMillis(),
  val serverSyncedAt: Long = 0L,
  val isFinalized: Boolean = false,
  val finalizedAt: Long = 0L,
  val remoteId: String? = null,
  val syncState: String = SyncStates.PENDING,
  val updatedAt: Long = System.currentTimeMillis(),
)

@Entity(
  tableName = "behavior_categories",
  indices = [Index(value = ["code"], unique = true)],
)
data class BehaviorCategoryEntity(
  @PrimaryKey val id: String,
  val code: String,
  val nameEn: String,
  val nameTj: String,
  val classification: String, // "POSITIVE" or "NEGATIVE"
  val isEnabled: Boolean = true,
  val sortOrder: Int = 0,
  val remoteId: String? = null,
  val syncState: String = SyncStates.PENDING,
  val updatedAt: Long = System.currentTimeMillis(),
)

@Entity(
  tableName = "behavior_records",
  foreignKeys = [
    ForeignKey(
      entity = StudentEntity::class,
      parentColumns = ["id"],
      childColumns = ["studentId"],
      onDelete = ForeignKey.RESTRICT,
    )
  ],
  indices = [
    Index(value = ["clientRecordId"], unique = true),
    Index(value = ["studentId"]),
    Index(value = ["date", "classification"]),
  ],
)
data class BehaviorRecordEntity(
  @PrimaryKey(autoGenerate = true) val id: Long = 0,
  val clientRecordId: String,
  val studentId: Long,
  val categoryId: String,
  val categoryLabel: String, // Snapshot so renaming/disabling categories preserves history
  val classification: String, // "POSITIVE" or "NEGATIVE"
  val date: String,
  val incidentTime: String, // "HH:mm" in Asia/Dushanbe
  val notes: String = "",
  val recordedById: String = "",
  val recordedByName: String = "",
  val recordedAtLocal: Long = System.currentTimeMillis(),
  val serverSyncedAt: Long = 0L,
  val isFinalized: Boolean = true,
  val isVoided: Boolean = false,
  val voidReason: String = "",
  val correctionNotes: String = "",
  val correctedByName: String = "",
  val correctedAt: Long = 0L,
  val remoteId: String? = null,
  val syncState: String = SyncStates.PENDING,
  val updatedAt: Long = System.currentTimeMillis(),
)

@Entity(
  tableName = "leave_records",
  foreignKeys = [
    ForeignKey(
      entity = StudentEntity::class,
      parentColumns = ["id"],
      childColumns = ["studentId"],
      onDelete = ForeignKey.RESTRICT,
    )
  ],
  indices = [
    Index(value = ["clientRecordId"], unique = true),
    Index(value = ["studentId"]),
    Index(value = ["startDate", "expectedReturnDate"]),
  ],
)
data class LeaveRecordEntity(
  @PrimaryKey(autoGenerate = true) val id: Long = 0,
  val clientRecordId: String,
  val studentId: Long,
  val startDate: String,
  val expectedReturnDate: String,
  val actualReturnDate: String = "",
  val reason: String = "",
  val recordedById: String = "",
  val recordedByName: String = "",
  val recordedAtLocal: Long = System.currentTimeMillis(),
  val serverSyncedAt: Long = 0L,
  val remoteId: String? = null,
  val syncState: String = SyncStates.PENDING,
  val updatedAt: Long = System.currentTimeMillis(),
)

@Entity(tableName = "alert_rules")
data class AlertRuleEntity(
  @PrimaryKey val id: String,
  val category: String, // LATE_DEPARTURE_COUNT, LATE_DEPARTURE_MINUTES, DISRUPTION_COUNT, ABSENCE_COUNT, NEGATIVE_BEHAVIOR_COUNT
  val title: String,
  val threshold: Int,
  val period: String, // "DAILY", "WEEKLY", "MONTHLY"
  val isEnabled: Boolean = true,
  val remoteId: String? = null,
  val syncState: String = SyncStates.PENDING,
  val updatedAt: Long = System.currentTimeMillis(),
)

@Entity(
  tableName = "admin_notifications",
  indices = [
    Index(value = ["dedupeKey"], unique = true),
    Index(value = ["isRead", "createdAt"]),
  ],
)
data class AdminNotificationEntity(
  @PrimaryKey(autoGenerate = true) val id: Long = 0,
  val dedupeKey: String,
  val ruleId: String,
  val studentId: Long,
  val studentName: String,
  val gradeClass: String = "",
  val room: String = "",
  val category: String,
  val incidentCount: Int,
  val periodKey: String,
  val message: String,
  val createdAt: Long = System.currentTimeMillis(),
  val isRead: Boolean = false,
  val remoteId: String? = null,
  val syncState: String = SyncStates.PENDING,
)


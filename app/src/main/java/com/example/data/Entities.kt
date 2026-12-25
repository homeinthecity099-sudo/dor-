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

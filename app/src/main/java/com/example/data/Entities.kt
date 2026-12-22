package com.example.data

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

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

package com.example.domain

import com.example.data.AttendanceEntity
import com.example.data.StudentEntity

enum class AttendanceStatus(val code: String) {
  PRESENT("P"),
  LATE("L"),
  ABSENT("A"),
  EXCUSED("E"),
  SICK("S"),
  LEAVE("O"),
  UNMARKED("");

  fun nextQuickCycle(): AttendanceStatus {
    return when (this) {
      UNMARKED -> PRESENT
      PRESENT -> LATE
      LATE -> ABSENT
      ABSENT -> EXCUSED
      EXCUSED -> SICK
      SICK -> LEAVE
      LEAVE -> UNMARKED
    }
  }

  companion object {
    fun fromCode(code: String?): AttendanceStatus {
      val normalized = code?.trim()?.uppercase() ?: ""
      return entries.firstOrNull { it.code == normalized } ?: when (normalized) {
        "PRESENT", "ҲОЗИР", "ПРИСУТСТВУЕТ" -> PRESENT
        "LATE", "ДЕР", "ОПОЗДАЛ" -> LATE
        "ABSENT", "ҒОИБ", "ОТСУТСТВУЕТ" -> ABSENT
        "EXCUSED", "УЗРНОК", "УВАЖ." -> EXCUSED
        "SICK", "БЕМОР", "БОЛЕН" -> SICK
        "LEAVE", "OTHER", "ИҶОЗАТ", "ОТПУСК" -> LEAVE
        else -> UNMARKED
      }
    }
  }
}

enum class StandingLevel {
  NORMAL,
  ATTENTION,
  CRITICAL,
}

enum class ReportRange {
  DAILY,
  WEEKLY,
  MONTHLY,
  YEARLY,
}

enum class AppDestination {
  DASHBOARD,
  ADMIN_OVERVIEW,
  DAILY_SHEET,
  EXCEL_MATRIX,
  SEPARATED_LISTS,
  STUDENTS,
  ADMIN_PANEL,
  REPORTS,
  BACKUP_CENTER,
  SETTINGS,
  RESET_PASSWORD,
}

data class AdminOverviewRow(
  val student: StudentEntity,
  val date: String,
  val shift: Int,
  val period: Int,
  val status: AttendanceStatus,
  val lateMinutes: Int,
  val reason: String,
  val notes: String,
  val teacherId: String,
  val teacherName: String,
  val syncState: String,
)

data class AttendanceKey(
  val studentId: Long,
  val date: String,
  val shift: Int,
  val period: Int,
)

data class PeriodStat(
  val period: Int,
  val present: Int = 0,
  val late: Int = 0,
  val absent: Int = 0,
  val excused: Int = 0,
  val sick: Int = 0,
  val leave: Int = 0,
  val unmarked: Int = 0,
  val lateMinutes: Int = 0,
) {
  val marked: Int get() = present + late + absent + excused + sick + leave
}

data class StudentSummary(
  val student: StudentEntity,
  val presentPeriods: Int,
  val latePeriods: Int,
  val absentPeriods: Int,
  val excusedPeriods: Int,
  val sickPeriods: Int,
  val leavePeriods: Int,
  val totalLateMinutes: Int,
  val totalMarkedPeriods: Int,
  val attendancePercent: Double,
  val standing: StandingLevel,
)

data class DashboardStats(
  val totalStudents: Int,
  val markedStudents: Int,
  val unmarkedStudents: Int,
  val presentStudents: Int,
  val lateStudents: Int,
  val absentStudents: Int,
  val sickStudents: Int,
  val excusedStudents: Int,
  val leaveStudents: Int,
  val attendancePercent: Double,
  val totalLateMinutes: Int,
  val attentionStudents: Int,
  val criticalStudents: Int,
  val periodStats: List<PeriodStat>,
)

data class SeparatedListItem(
  val student: StudentEntity,
  val date: String,
  val shift: Int,
  val period: Int,
  val status: AttendanceStatus,
  val lateMinutes: Int,
  val reason: String,
  val notes: String,
  val totalLateCountForStudent: Int = 0,
  val totalLateMinutesForStudent: Int = 0,
)

data class GroupBreakdown(
  val label: String,
  val studentCount: Int,
  val markedPeriods: Int,
  val presentPeriods: Int,
  val latePeriods: Int,
  val absentPeriods: Int,
  val excusedPeriods: Int,
  val sickPeriods: Int,
  val leavePeriods: Int,
  val lateMinutes: Int,
  val attendancePercent: Double,
  val absencePercent: Double,
)

data class ReportStats(
  val label: String,
  val startDate: String,
  val endDate: String,
  val totalActiveStudents: Int,
  val totalMarkedPeriods: Int,
  val presentPeriods: Int,
  val latePeriods: Int,
  val absentPeriods: Int,
  val excusedPeriods: Int,
  val sickPeriods: Int,
  val leavePeriods: Int,
  val totalLateMinutes: Int,
  val attendancePercent: Double,
  val absencePercent: Double,
  val byClassroom: List<GroupBreakdown>,
  val byRoom: List<GroupBreakdown>,
)

data class DateComparison(
  val dateA: String,
  val dateB: String,
  val statsA: DashboardStats,
  val statsB: DashboardStats,
)

data class UndoSnapshot(
  val description: String,
  val date: String,
  val shift: Int,
  val previousRecords: List<AttendanceEntity>,
  val timestamp: Long = System.currentTimeMillis(),
)

data class ImportCandidate(
  val rowNumber: Int,
  val studentCode: String,
  val fullName: String,
  val gradeClass: String,
  val groupName: String,
  val room: String,
  val notes: String,
  val isDuplicate: Boolean,
  val duplicateReason: String = "",
  val selectedForImport: Boolean = !isDuplicate,
)

data class ImportPreviewResult(
  val sourceName: String,
  val candidates: List<ImportCandidate>,
  val warnings: List<String> = emptyList(),
)

data class BackupPreview(
  val sourceName: String,
  val formatLabel: String,
  val studentCount: Int,
  val attendanceCount: Int,
  val sessionDateCount: Int,
  val createdAt: String,
  val rawJson: String,
  val isLegacyFormat: Boolean,
)

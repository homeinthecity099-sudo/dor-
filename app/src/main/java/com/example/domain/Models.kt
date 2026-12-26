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

enum class DepartureSession(val code: String) {
  MORNING("MORNING"),
  EVENING("EVENING");

  companion object {
    fun fromCode(code: String?): DepartureSession =
      if (code?.trim()?.uppercase() == "EVENING") EVENING else MORNING
  }
}

enum class AppDestination {
  DASHBOARD,
  ADMIN_OVERVIEW,
  DAILY_SHEET,
  EXCEL_MATRIX,
  SEPARATED_LISTS,
  LATE_DEPARTURES,
  BEHAVIOR_JOURNAL,
  NOTIFICATIONS,
  STUDENT_PROFILE,
  STATISTICS,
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

data class StudentAdvancedStats(
  val student: StudentEntity,
  val presentCount: Int,
  val latePrepCount: Int,
  val latePrepMinutes: Int,
  val absentCount: Int,
  val excusedCount: Int,
  val sickCount: Int,
  val leaveCount: Int,
  val totalMarkedPeriods: Int,
  val morningLateDepartures: Int,
  val morningLateMinutes: Int,
  val eveningLateDepartures: Int,
  val eveningLateMinutes: Int,
  val disruptionCount: Int,
  val standing: StandingLevel,
) {
  val totalLateDepartures: Int get() = morningLateDepartures + eveningLateDepartures
  val totalDepartureLateMinutes: Int get() = morningLateMinutes + eveningLateMinutes
  val totalAllLateMinutes: Int get() = latePrepMinutes + totalDepartureLateMinutes
  val attendancePercent: Double get() = AttendanceCalculator.attendancePercentage(presentCount, latePrepCount, totalMarkedPeriods)
}

data class PeriodComparisonSnapshot(
  val label: String,
  val startDate: String,
  val endDate: String,
  val attendancePercent: Double,
  val absences: Int,
  val latePrepCount: Int,
  val lateDepartures: Int,
  val totalLateMinutes: Int,
  val disruptions: Int,
)

data class WeeklyMonthlyComparison(
  val thisWeek: PeriodComparisonSnapshot,
  val lastWeek: PeriodComparisonSnapshot,
  val thisMonth: PeriodComparisonSnapshot,
  val lastMonth: PeriodComparisonSnapshot,
)

enum class BehaviorClassification(val code: String) {
  POSITIVE("POSITIVE"),
  NEGATIVE("NEGATIVE");

  companion object {
    fun fromCode(code: String?): BehaviorClassification =
      if (code?.trim()?.uppercase() == "POSITIVE") POSITIVE else NEGATIVE
  }
}

enum class AlertCategory(val code: String) {
  LATE_DEPARTURE_COUNT("LATE_DEPARTURE_COUNT"),
  LATE_DEPARTURE_MINUTES("LATE_DEPARTURE_MINUTES"),
  DISRUPTION_COUNT("DISRUPTION_COUNT"),
  ABSENCE_COUNT("ABSENCE_COUNT"),
  NEGATIVE_BEHAVIOR_COUNT("NEGATIVE_BEHAVIOR_COUNT");

  companion object {
    fun fromCode(code: String?): AlertCategory =
      entries.firstOrNull { it.code == code?.trim()?.uppercase() } ?: LATE_DEPARTURE_COUNT
  }
}

enum class AlertPeriod(val code: String) {
  DAILY("DAILY"),
  WEEKLY("WEEKLY"),
  MONTHLY("MONTHLY");

  companion object {
    fun fromCode(code: String?): AlertPeriod =
      entries.firstOrNull { it.code == code?.trim()?.uppercase() } ?: WEEKLY
  }
}

enum class LateSeverity {
  ON_TIME,   // 0 min
  MILD,      // 1-5 min (Yellow)
  MODERATE,  // 6-15 min (Orange)
  SEVERE;    // 16+ min (Red)

  companion object {
    fun fromMinutes(minutes: Int): LateSeverity = when {
      minutes <= 0 -> ON_TIME
      minutes <= 5 -> MILD
      minutes <= 15 -> MODERATE
      else -> SEVERE
    }
  }
}

enum class EducatorStatus {
  COMPLETED,       // Green: Анҷом дод
  IN_PROGRESS,     // Orange: Дар ҳоли иҷро
  NOT_STARTED,     // Red: Ҳанӯз оғоз накардааст
  NO_DATA,         // Gray: Маълумоти нав дастрас нест (never treat offline as inactive!)
}

data class EducatorActivityRow(
  val educatorId: String,
  val fullName: String,
  val email: String,
  val shift: Int,
  val assignedClasses: String,
  val assignedGroups: String,
  val assignedRooms: String,
  val assignedStudents: List<StudentEntity>,
  val markedCount: Int,
  val unmarkedStudents: List<StudentEntity>,
  val lastSyncAt: Long,
  val completionTimeAt: Long,
  val status: EducatorStatus,
) {
  val assignedCount: Int get() = assignedStudents.size
  val unmarkedCount: Int get() = unmarkedStudents.size
  val completionPercent: Double
    get() = if (assignedCount == 0) 0.0 else (markedCount.toDouble() / assignedCount.toDouble()) * 100.0
}

enum class DashboardFilterType {
  ALL,
  PRESENT,
  ABSENT,
  ON_LEAVE,
  LATE_STUDENTS,
  DISRUPTIONS,
  POSITIVE_BEHAVIOR,
  NEGATIVE_BEHAVIOR,
  UNMARKED,
  PENDING_SYNC,
}

object PhoneValidator {
  private val e164Regex = Regex("^\\+[1-9][0-9]{7,14}$")
  private val tajikLocalRegex = Regex("^[0-9]{9}$")

  fun normalize(raw: String): String {
    val stripped = raw.trim().replace(Regex("[\\s\\-()]"), "")
    if (stripped.isEmpty()) return ""
    return when {
      stripped.startsWith("00") -> "+${stripped.substring(2)}"
      tajikLocalRegex.matches(stripped) -> "+992$stripped"
      else -> stripped
    }
  }

  fun isValid(raw: String): Boolean {
    val clean = normalize(raw)
    if (clean.isEmpty()) return true // optional field
    return e164Regex.matches(clean)
  }

  fun formatDialUri(raw: String): String? {
    val clean = normalize(raw)
    return if (clean.isNotEmpty() && e164Regex.matches(clean)) "tel:$clean" else null
  }
}



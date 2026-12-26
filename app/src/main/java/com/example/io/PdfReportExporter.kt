package com.example.io

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import com.example.data.AttendanceEntity
import com.example.data.BehaviorRecordEntity
import com.example.data.CachedAssignmentEntity
import com.example.data.CachedProfileEntity
import com.example.data.DepartureRecordEntity
import com.example.data.DisruptionRecordEntity
import com.example.data.SettingsEntity
import com.example.data.StudentEntity
import com.example.domain.AttendanceCalculator
import com.example.domain.AttendanceStatus
import com.example.domain.BehaviorClassification
import com.example.domain.DateUtils
import com.example.domain.EducatorActivityCalculator
import java.io.OutputStream
import java.util.Locale

enum class PdfReportScope(val label: String) {
  SUMMARY("Summary & Breakdown"),
  STATISTICS("All Student Statistics"),
  DEPARTURES("Late Departures (Дермондагон)"),
  BEHAVIOR("Behavior Journal (Дафтари рафтор)"),
  EDUCATOR_ACTIVITY("Educator Activity (Фаъолияти мураббиён)"),
  ABSENCES("Absent Students"),
  DISRUPTIONS("Disruptions (X / Халал)"),
  CLASSROOM("By Class"),
  ROOM("By Room"),
  STUDENT("Individual Student"),
}

data class PdfReportRequest(
  val scope: PdfReportScope,
  val startDate: String,
  val endDate: String,
  val filterValue: String = "",
  val studentId: Long? = null,
)

/**
 * Pure Android native PDF generator (android.graphics.pdf.PdfDocument).
 * Zero external dependencies — supports Latin, Cyrillic, and Tajik text using system fonts,
 * A4 landscape multi-page layout, alternating row shading, and page numbers.
 */
object PdfReportExporter {
  private const val PAGE_WIDTH = 842 // A4 landscape in PostScript points (72 dpi)
  private const val PAGE_HEIGHT = 595
  private const val MARGIN_X = 28f
  private const val MARGIN_TOP = 28f
  private const val MARGIN_BOTTOM = 28f
  private const val CONTENT_WIDTH = PAGE_WIDTH - MARGIN_X * 2
  private const val ROW_HEIGHT = 18f
  private const val HEADER_ROW_HEIGHT = 22f

  private val brandTeal = Color.rgb(15, 92, 92)
  private val textDark = Color.rgb(15, 23, 42)
  private val textMuted = Color.rgb(71, 85, 105)
  private val rowAlt = Color.rgb(248, 250, 252)
  private val borderGray = Color.rgb(203, 213, 225)
  private val accentRed = Color.rgb(153, 27, 27)
  private val accentAmber = Color.rgb(154, 52, 18)

  fun exportPdf(
    outputStream: OutputStream,
    request: PdfReportRequest,
    students: List<StudentEntity>,
    attendance: List<AttendanceEntity>,
    departures: List<DepartureRecordEntity>,
    disruptions: List<DisruptionRecordEntity>,
    settings: SettingsEntity,
    behaviorRecords: List<BehaviorRecordEntity> = emptyList(),
    profiles: List<CachedProfileEntity> = emptyList(),
    assignments: List<CachedAssignmentEntity> = emptyList(),
  ) {
    val activeStudents = students.filter { !it.isArchived }
    val rangedAtt = attendance.filter { it.date in request.startDate..request.endDate }
    val rangedDep = departures.filter { it.date in request.startDate..request.endDate }
    val rangedDis = disruptions.filter { it.date in request.startDate..request.endDate }
    val rangedBeh = behaviorRecords.filter { it.date in request.startDate..request.endDate }
    val studentById = students.associateBy { it.id }

    val table = buildTableData(
      req = request,
      activeStudents = activeStudents,
      studentById = studentById,
      rangedAtt = rangedAtt,
      rangedDep = rangedDep,
      rangedDis = rangedDis,
      rangedBeh = rangedBeh,
      profiles = profiles,
      assignments = assignments,
      settings = settings,
    )

    val document = PdfDocument()
    try {
      renderMultiPageTable(
        document = document,
        title = "${settings.schoolName} — ${table.title}",
        subtitle = table.subtitle,
        headers = table.headers,
        colWeights = table.colWeights,
        rows = table.rows,
        summaryLine = table.summaryLine,
      )
      document.writeTo(outputStream)
    } finally {
      document.close()
    }
  }

  internal data class PdfTableData(
    val title: String,
    val subtitle: String,
    val headers: List<String>,
    val colWeights: List<Float>,
    val rows: List<List<String>>,
    val summaryLine: String,
  )

  internal fun buildTableData(
    req: PdfReportRequest,
    activeStudents: List<StudentEntity>,
    studentById: Map<Long, StudentEntity>,
    rangedAtt: List<AttendanceEntity>,
    rangedDep: List<DepartureRecordEntity>,
    rangedDis: List<DisruptionRecordEntity>,
    rangedBeh: List<BehaviorRecordEntity>,
    profiles: List<CachedProfileEntity>,
    assignments: List<CachedAssignmentEntity>,
    settings: SettingsEntity,
  ): PdfTableData {
    val dateWindow = "${req.startDate} to ${req.endDate}"
    val generated = "Generated: ${DateUtils.formatDisplayDateTime(System.currentTimeMillis())}"
    val activeBeh = rangedBeh.filter { !it.isVoided }
    val posBehTotal = activeBeh.count { it.classification == BehaviorClassification.POSITIVE.name }
    val negBehTotal = activeBeh.count { it.classification == BehaviorClassification.NEGATIVE.name }

    return when (req.scope) {
      PdfReportScope.SUMMARY -> {
        val report = AttendanceCalculator.calculateReportStats(dateWindow, req.startDate, req.endDate, activeStudents, rangedAtt)
        val rows = mutableListOf<List<String>>()
        report.byClassroom.forEach { g ->
          rows.add(
            listOf(
              "Class: ${g.label}", "${g.studentCount}", "${g.markedPeriods}",
              "${g.presentPeriods}", "${g.latePeriods} (${g.lateMinutes}m)",
              "${g.absentPeriods}",
              String.format(Locale.US, "%.1f%%", g.attendancePercent),
              String.format(Locale.US, "%.1f%%", g.absencePercent),
            )
          )
        }
        report.byRoom.forEach { g ->
          rows.add(
            listOf(
              "Room: ${g.label}", "${g.studentCount}", "${g.markedPeriods}",
              "${g.presentPeriods}", "${g.latePeriods} (${g.lateMinutes}m)",
              "${g.absentPeriods}",
              String.format(Locale.US, "%.1f%%", g.attendancePercent),
              String.format(Locale.US, "%.1f%%", g.absencePercent),
            )
          )
        }
        PdfTableData(
          title = "Dormitory Attendance Summary",
          subtitle = "Range: $dateWindow  •  $generated",
          headers = listOf("Group", "Students", "Marked", "Present", "Late (Min)", "Absent", "Att %", "Abs %"),
          colWeights = listOf(2.4f, 0.9f, 0.9f, 0.9f, 1.3f, 0.9f, 0.9f, 0.9f),
          rows = rows,
          summaryLine = "Att ${String.format(Locale.US, "%.1f%%", report.attendancePercent)} • P:${report.presentPeriods} L:${report.latePeriods} (${report.totalLateMinutes}m) A:${report.absentPeriods} • DepLate: ${rangedDep.count { it.lateMinutes > 0 }} • X: ${rangedDis.size} • Beh +$posBehTotal / -$negBehTotal",
        )
      }

      PdfReportScope.STATISTICS -> {
        val stats = AttendanceCalculator.calculateAdvancedStudentStats(
          students = activeStudents,
          attendance = rangedAtt,
          departures = rangedDep,
          disruptions = rangedDis,
          settings = settings,
        )
        val behByStudent = activeBeh.groupBy { it.studentId }
        val rows = stats.map { s ->
          val sb = behByStudent[s.student.id].orEmpty()
          val pb = sb.count { it.classification == BehaviorClassification.POSITIVE.name }
          val nb = sb.count { it.classification == BehaviorClassification.NEGATIVE.name }
          listOf(
            s.student.studentCode,
            s.student.fullName,
            s.student.gradeClass.ifBlank { "-" },
            s.student.room.ifBlank { "-" },
            "${s.presentCount}",
            "${s.absentCount}",
            "${s.latePrepCount}",
            "${s.morningLateDepartures}/${s.eveningLateDepartures}",
            "${s.totalAllLateMinutes}m",
            "${s.disruptionCount}",
            "+$pb/-$nb",
            String.format(Locale.US, "%.0f%%", s.attendancePercent),
          )
        }
        PdfTableData(
          title = "All Students Statistics",
          subtitle = "Range: $dateWindow  •  Students: ${stats.size}  •  $generated",
          headers = listOf("ID", "Full Name", "Class", "Room", "P", "A", "PrepL", "AM/PM", "LateMin", "X", "Beh", "Att %"),
          colWeights = listOf(1.0f, 2.6f, 0.8f, 0.7f, 0.55f, 0.55f, 0.7f, 0.9f, 0.9f, 0.55f, 0.9f, 0.75f),
          rows = rows,
          summaryLine = "Absences: ${stats.sumOf { it.absentCount }} • Late Min: ${stats.sumOf { it.totalAllLateMinutes }}m • X: ${stats.sumOf { it.disruptionCount }} • Beh +$posBehTotal / -$negBehTotal",
        )
      }

      PdfReportScope.DEPARTURES -> {
        val rows = rangedDep
          .sortedWith(compareByDescending<DepartureRecordEntity> { it.date }.thenByDescending { it.lateMinutes })
          .mapNotNull { rec ->
            val st = studentById[rec.studentId] ?: return@mapNotNull null
            listOf(
              rec.date,
              if (rec.session == "EVENING") "Evening" else "Morning",
              st.fullName,
              st.gradeClass.ifBlank { "-" },
              st.room.ifBlank { "-" },
              rec.scheduledTime,
              rec.actualTime,
              "${rec.lateMinutes}m",
              rec.reason.ifBlank { "-" },
              if (rec.isFinalized) "LOCKED" else "Open",
            )
          }
        val lateOnly = rangedDep.count { it.lateMinutes > 0 }
        PdfTableData(
          title = "Morning & Evening Dormitory Departures (Дермондагон)",
          subtitle = "Range: $dateWindow  •  Records: ${rangedDep.size} ($lateOnly late)  •  $generated",
          headers = listOf("Date", "Session", "Full Name", "Class", "Room", "Sched", "Actual", "Late", "Reason", "Lock"),
          colWeights = listOf(1.2f, 0.9f, 2.5f, 0.8f, 0.7f, 0.8f, 0.8f, 0.8f, 1.9f, 0.8f),
          rows = rows,
          summaryLine = "Morning late: ${rangedDep.count { it.session == "MORNING" && it.lateMinutes > 0 }} • Evening late: ${rangedDep.count { it.session == "EVENING" && it.lateMinutes > 0 }} • Total late minutes: ${rangedDep.sumOf { it.lateMinutes.coerceAtLeast(0) }}m",
        )
      }

      PdfReportScope.BEHAVIOR -> {
        val rows = rangedBeh
          .sortedWith(compareByDescending<BehaviorRecordEntity> { it.date }.thenByDescending { it.incidentTime })
          .mapNotNull { b ->
            val st = studentById[b.studentId] ?: return@mapNotNull null
            val typeLbl = if (b.classification == BehaviorClassification.POSITIVE.name) "Positive" else "Negative"
            listOf(
              b.date,
              b.incidentTime,
              st.fullName,
              st.gradeClass.ifBlank { "-" },
              st.room.ifBlank { "-" },
              typeLbl,
              b.categoryLabel,
              b.notes.ifBlank { "-" },
              b.recordedByName.ifBlank { "-" },
              if (b.isVoided) "VOIDED" else "ACTIVE",
            )
          }
        PdfTableData(
          title = "Student Behavior Journal (Дафтари рафтор)",
          subtitle = "Range: $dateWindow  •  Entries: ${rangedBeh.size} (Active +$posBehTotal / -$negBehTotal)  •  $generated",
          headers = listOf("Date", "Time", "Full Name", "Class", "Room", "Type", "Category", "Notes", "Educator", "Status"),
          colWeights = listOf(1.1f, 0.7f, 2.1f, 0.7f, 0.7f, 0.9f, 2.0f, 1.8f, 1.2f, 0.8f),
          rows = rows,
          summaryLine = "Active Positive: $posBehTotal • Active Negative: $negBehTotal • Voided: ${rangedBeh.count { it.isVoided }} (X disruptions reported separately)",
        )
      }

      PdfReportScope.EDUCATOR_ACTIVITY -> {
        val targetDate = req.endDate
        val shift1Rows = EducatorActivityCalculator.compute(
          date = targetDate,
          shift = 1,
          profiles = profiles,
          assignments = assignments,
          students = activeStudents,
          attendance = rangedAtt,
        )
        val shift2Rows = EducatorActivityCalculator.compute(
          date = targetDate,
          shift = 2,
          profiles = profiles,
          assignments = assignments,
          students = activeStudents,
          attendance = rangedAtt,
        )
        val all = (shift1Rows + shift2Rows).map { r ->
          val statusLabel = when (r.status) {
            com.example.domain.EducatorStatus.COMPLETED -> "Анҷом дод"
            com.example.domain.EducatorStatus.IN_PROGRESS -> "Дар ҳоли иҷро"
            com.example.domain.EducatorStatus.NOT_STARTED -> "Ҳанӯз оғоз накардааст"
            com.example.domain.EducatorStatus.NO_DATA -> "Маълумоти нав дастрас нест"
          }
          listOf(
            r.fullName,
            "Shift ${r.shift}",
            "${r.assignedCount}",
            "${r.markedCount}",
            "${r.unmarkedCount}",
            statusLabel,
            if (r.lastSyncAt > 0L) DateUtils.formatDisplayDateTime(r.lastSyncAt) else "—",
          )
        }
        PdfTableData(
          title = "Educator Activity (Фаъолияти мураббиён)",
          subtitle = "Date: $targetDate  •  Offline/local accounts are never marked inactive  •  $generated",
          headers = listOf("Educator", "Shift", "Assigned", "Marked", "Unmarked", "Status", "Last Activity"),
          colWeights = listOf(2.4f, 0.9f, 0.9f, 0.9f, 0.9f, 2.0f, 1.8f),
          rows = all,
          summaryLine = "Educator shift entries: ${all.size} • Shift 1 date: $targetDate • Shift 2 date: $targetDate",
        )
      }

      PdfReportScope.ABSENCES -> {
        val items = AttendanceCalculator.buildSeparatedList(AttendanceStatus.ABSENT, activeStudents, rangedAtt)
        val rows = items.map { item ->
          listOf(
            item.date,
            item.student.studentCode,
            item.student.fullName,
            item.student.gradeClass.ifBlank { "-" },
            item.student.room.ifBlank { "-" },
            "S${item.shift} P${item.period}",
            item.reason.ifBlank { "-" },
            item.notes.ifBlank { "-" },
          )
        }
        PdfTableData(
          title = "Absent Students Report",
          subtitle = "Range: $dateWindow  •  Total absent entries: ${items.size}  •  $generated",
          headers = listOf("Date", "ID", "Full Name", "Class", "Room", "Slot", "Reason", "Notes"),
          colWeights = listOf(1.2f, 1.0f, 2.6f, 0.9f, 0.8f, 0.9f, 1.8f, 1.6f),
          rows = rows,
          summaryLine = "Unique absent students: ${items.map { it.student.id }.distinct().size} • Total absent periods: ${items.size}",
        )
      }

      PdfReportScope.DISRUPTIONS -> {
        val rows = rangedDis
          .sortedByDescending { it.date }
          .mapNotNull { dis ->
            val st = studentById[dis.studentId] ?: return@mapNotNull null
            listOf(
              dis.date,
              st.studentCode,
              st.fullName,
              st.gradeClass.ifBlank { "-" },
              st.room.ifBlank { "-" },
              "S${dis.shift} Соати ${dis.period}",
              dis.reason.ifBlank { "Халал расондан" },
              dis.recordedByName.ifBlank { "-" },
              if (dis.isFinalized) "LOCKED" else "Open",
            )
          }
        PdfTableData(
          title = "Study Prep Disruptions — X (Халал расондан)",
          subtitle = "Range: $dateWindow  •  Total incidents: ${rows.size}  •  $generated",
          headers = listOf("Date", "ID", "Full Name", "Class", "Room", "Slot", "Reason", "Teacher", "Lock"),
          colWeights = listOf(1.1f, 0.9f, 2.3f, 0.8f, 0.7f, 1.2f, 2.0f, 1.3f, 0.7f),
          rows = rows,
          summaryLine = "Unique students with X: ${rangedDis.map { it.studentId }.distinct().size} • Total X incidents: ${rangedDis.size}",
        )
      }

      PdfReportScope.CLASSROOM -> {
        val cls = req.filterValue.trim()
        val scoped = if (cls.isBlank()) activeStudents else activeStudents.filter { it.gradeClass.equals(cls, ignoreCase = true) }
        val stats = AttendanceCalculator.calculateAdvancedStudentStats(scoped, rangedAtt, rangedDep, rangedDis, settings)
        val rows = stats.map { s ->
          listOf(
            s.student.studentCode,
            s.student.fullName,
            s.student.room.ifBlank { "-" },
            "${s.presentCount}",
            "${s.absentCount}",
            "${s.latePrepCount}",
            "${s.morningLateDepartures + s.eveningLateDepartures}",
            "${s.totalAllLateMinutes}m",
            "${s.disruptionCount}",
            String.format(Locale.US, "%.0f%%", s.attendancePercent),
          )
        }
        PdfTableData(
          title = "Class Report: ${cls.ifBlank { "All Classes" }}",
          subtitle = "Range: $dateWindow  •  Students: ${scoped.size}  •  $generated",
          headers = listOf("ID", "Full Name", "Room", "P", "A", "Late", "Dep L", "Late Min", "X", "Att %"),
          colWeights = listOf(1.1f, 2.9f, 0.8f, 0.7f, 0.7f, 0.7f, 0.8f, 1.0f, 0.6f, 0.8f),
          rows = rows,
          summaryLine = "Class totals — Absences: ${stats.sumOf { it.absentCount }} • Late min: ${stats.sumOf { it.totalAllLateMinutes }}m • X: ${stats.sumOf { it.disruptionCount }}",
        )
      }

      PdfReportScope.ROOM -> {
        val rm = req.filterValue.trim()
        val scoped = if (rm.isBlank()) activeStudents else activeStudents.filter { it.room.equals(rm, ignoreCase = true) }
        val stats = AttendanceCalculator.calculateAdvancedStudentStats(scoped, rangedAtt, rangedDep, rangedDis, settings)
        val rows = stats.map { s ->
          listOf(
            s.student.studentCode,
            s.student.fullName,
            s.student.gradeClass.ifBlank { "-" },
            "${s.presentCount}",
            "${s.absentCount}",
            "${s.latePrepCount}",
            "${s.morningLateDepartures + s.eveningLateDepartures}",
            "${s.totalAllLateMinutes}m",
            "${s.disruptionCount}",
            String.format(Locale.US, "%.0f%%", s.attendancePercent),
          )
        }
        PdfTableData(
          title = "Room Report: ${rm.ifBlank { "All Rooms" }}",
          subtitle = "Range: $dateWindow  •  Students: ${scoped.size}  •  $generated",
          headers = listOf("ID", "Full Name", "Class", "P", "A", "Late", "Dep L", "Late Min", "X", "Att %"),
          colWeights = listOf(1.1f, 2.9f, 0.9f, 0.7f, 0.7f, 0.7f, 0.8f, 1.0f, 0.6f, 0.8f),
          rows = rows,
          summaryLine = "Room totals — Absences: ${stats.sumOf { it.absentCount }} • Late min: ${stats.sumOf { it.totalAllLateMinutes }}m • X: ${stats.sumOf { it.disruptionCount }}",
        )
      }

      PdfReportScope.STUDENT -> {
        val st = activeStudents.firstOrNull { it.id == req.studentId } ?: activeStudents.firstOrNull()
        if (st == null) {
          PdfTableData(
            title = "Individual Student Report",
            subtitle = "Range: $dateWindow  •  $generated",
            headers = listOf("Date", "Type", "Slot / Session", "Value", "Reason / Notes"),
            colWeights = listOf(1.2f, 1.2f, 1.4f, 1.2f, 3.0f),
            rows = emptyList(),
            summaryLine = "No student selected.",
          )
        } else {
          val attRows = rangedAtt.filter { it.studentId == st.id }.map { r ->
            val status = AttendanceStatus.fromCode(r.status)
            val valText = if (status == AttendanceStatus.LATE) "${status.code} (${r.lateMinutes}m)" else status.code
            val noteText = listOf(r.reason, r.notes).filter { it.isNotBlank() }.joinToString(" • ").ifBlank { "-" }
            listOf(r.date, "Attendance", "S${r.shift} Соати ${r.period}", valText, noteText)
          }
          val depRows = rangedDep.filter { it.studentId == st.id }.map { d ->
            listOf(d.date, "Departure", if (d.session == "EVENING") "Evening" else "Morning", "${d.scheduledTime}→${d.actualTime} (${d.lateMinutes}m)", d.reason.ifBlank { "-" })
          }
          val disRows = rangedDis.filter { it.studentId == st.id }.map { x ->
            listOf(x.date, "Disruption (X)", "S${x.shift} Соати ${x.period}", "X", x.reason.ifBlank { "Халал расондан" })
          }
          val behRows = rangedBeh.filter { it.studentId == st.id }.map { b ->
            val tag = if (b.classification == BehaviorClassification.POSITIVE.name) "Behavior (+)" else "Behavior (-)"
            val voidTag = if (b.isVoided) " [VOIDED]" else ""
            listOf(b.date, tag, b.incidentTime.ifBlank { "-" }, b.categoryLabel + voidTag, b.notes.ifBlank { "-" })
          }
          val studentActiveBeh = activeBeh.filter { it.studentId == st.id }
          val stPos = studentActiveBeh.count { it.classification == BehaviorClassification.POSITIVE.name }
          val stNeg = studentActiveBeh.count { it.classification == BehaviorClassification.NEGATIVE.name }
          val allRows = (attRows + depRows + disRows + behRows).sortedByDescending { it[0] }
          val summary = AttendanceCalculator.calculateAdvancedStudentStats(listOf(st), rangedAtt, rangedDep, rangedDis, settings).firstOrNull()
          val summaryText = if (summary != null) {
            "Att: ${String.format(Locale.US, "%.1f%%", summary.attendancePercent)} • P:${summary.presentCount} A:${summary.absentCount} • AM/PM Late: ${summary.morningLateDepartures}/${summary.eveningLateDepartures} (${summary.totalAllLateMinutes}m) • X:${summary.disruptionCount} • Beh +$stPos/-$stNeg"
          } else {
            "No records in range."
          }
          PdfTableData(
            title = "Student Report: ${st.fullName}",
            subtitle = "ID: ${st.studentCode} • Class: ${st.gradeClass.ifBlank { "-" }} • Group: ${st.groupName.ifBlank { "-" }} • Room: ${st.room.ifBlank { "-" }} • $dateWindow",
            headers = listOf("Date", "Type", "Slot / Session", "Value", "Reason / Notes"),
            colWeights = listOf(1.2f, 1.3f, 1.4f, 1.5f, 3.0f),
            rows = allRows,
            summaryLine = summaryText,
          )
        }
      }
    }
  }

  private fun renderMultiPageTable(
    document: PdfDocument,
    title: String,
    subtitle: String,
    headers: List<String>,
    colWeights: List<Float>,
    rows: List<List<String>>,
    summaryLine: String,
  ) {
    val totalWeight = colWeights.sum().coerceAtLeast(1f)
    val colWidths = colWeights.map { CONTENT_WIDTH * (it / totalWeight) }

    val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
      color = Color.WHITE
      textSize = 14f
      typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
    }
    val subtitlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
      color = Color.rgb(220, 252, 231)
      textSize = 8.5f
      typeface = Typeface.SANS_SERIF
    }
    val headerTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
      color = Color.WHITE
      textSize = 8.5f
      typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
    }
    val cellPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
      color = textDark
      textSize = 8f
      typeface = Typeface.SANS_SERIF
    }
    val footerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
      color = textMuted
      textSize = 7.5f
      typeface = Typeface.SANS_SERIF
    }
    val fillPaint = Paint().apply { style = Paint.Style.FILL }
    val strokePaint = Paint().apply {
      style = Paint.Style.STROKE
      color = borderGray
      strokeWidth = 0.6f
    }

    val bannerHeight = 46f
    val firstPageStartY = MARGIN_TOP + bannerHeight + 10f
    val nextPageStartY = MARGIN_TOP + 22f
    val summaryBand = 22f
    val footerY = PAGE_HEIGHT - MARGIN_BOTTOM + 12f
    val bottomLimit = PAGE_HEIGHT - MARGIN_BOTTOM - 8f

    // Split rows into pages
    val pages = mutableListOf<List<List<String>>>()
    if (rows.isEmpty()) {
      pages.add(emptyList())
    } else {
      var idx = 0
      var isFirst = true
      while (idx < rows.size) {
        val topY = (if (isFirst) firstPageStartY else nextPageStartY) + HEADER_ROW_HEIGHT
        val usable = (bottomLimit - topY - if (isFirst) summaryBand else 0f).coerceAtLeast(ROW_HEIGHT)
        val count = (usable / ROW_HEIGHT).toInt().coerceAtLeast(1)
        val end = (idx + count).coerceAtMost(rows.size)
        pages.add(rows.subList(idx, end))
        idx = end
        isFirst = false
      }
    }

    pages.forEachIndexed { pageIdx, pageRows ->
      val pageInfo = PdfDocument.PageInfo.Builder(PAGE_WIDTH, PAGE_HEIGHT, pageIdx + 1).create()
      val page = document.startPage(pageInfo)
      val canvas = page.canvas

      var y = MARGIN_TOP
      if (pageIdx == 0) {
        fillPaint.color = brandTeal
        canvas.drawRect(MARGIN_X, y, MARGIN_X + CONTENT_WIDTH, y + bannerHeight, fillPaint)
        canvas.drawText(fitText(title, titlePaint, CONTENT_WIDTH - 20f), MARGIN_X + 10f, y + 20f, titlePaint)
        canvas.drawText(fitText(subtitle, subtitlePaint, CONTENT_WIDTH - 20f), MARGIN_X + 10f, y + 36f, subtitlePaint)
        y += bannerHeight + 10f

        // Summary line strip
        fillPaint.color = Color.rgb(241, 245, 249)
        canvas.drawRect(MARGIN_X, y, MARGIN_X + CONTENT_WIDTH, y + 18f, fillPaint)
        canvas.drawRect(MARGIN_X, y, MARGIN_X + CONTENT_WIDTH, y + 18f, strokePaint)
        val sumPaint = Paint(cellPaint).apply { typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD); color = brandTeal }
        canvas.drawText(fitText(summaryLine, sumPaint, CONTENT_WIDTH - 12f), MARGIN_X + 6f, y + 12f, sumPaint)
        y += 22f
      } else {
        val contPaint = Paint(cellPaint).apply { typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD); color = brandTeal; textSize = 9.5f }
        canvas.drawText(fitText("$title (continued)", contPaint, CONTENT_WIDTH), MARGIN_X, y + 12f, contPaint)
        y += 22f
      }

      // Header row
      fillPaint.color = brandTeal
      canvas.drawRect(MARGIN_X, y, MARGIN_X + CONTENT_WIDTH, y + HEADER_ROW_HEIGHT, fillPaint)
      var x = MARGIN_X
      headers.forEachIndexed { colIdx, h ->
        val w = colWidths[colIdx]
        canvas.drawText(fitText(h, headerTextPaint, w - 6f), x + 3f, y + 14f, headerTextPaint)
        canvas.drawLine(x, y, x, y + HEADER_ROW_HEIGHT, strokePaint)
        x += w
      }
      canvas.drawRect(MARGIN_X, y, MARGIN_X + CONTENT_WIDTH, y + HEADER_ROW_HEIGHT, strokePaint)
      y += HEADER_ROW_HEIGHT

      if (pageRows.isEmpty()) {
        canvas.drawRect(MARGIN_X, y, MARGIN_X + CONTENT_WIDTH, y + 26f, strokePaint)
        canvas.drawText("No records found for this filter and date range.", MARGIN_X + 10f, y + 16f, footerPaint)
      } else {
        pageRows.forEachIndexed { rIdx, row ->
          if (rIdx % 2 == 1) {
            fillPaint.color = rowAlt
            canvas.drawRect(MARGIN_X, y, MARGIN_X + CONTENT_WIDTH, y + ROW_HEIGHT, fillPaint)
          }
          x = MARGIN_X
          row.forEachIndexed { colIdx, value ->
            val w = colWidths.getOrElse(colIdx) { 60f }
            val paint = when {
              value == "LOCKED" -> Paint(cellPaint).apply { color = accentRed; typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD) }
              value == "X" -> Paint(cellPaint).apply { color = accentRed; typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD) }
              value.endsWith("m") && value.length <= 5 && value != "0m" && value.first().isDigit() -> Paint(cellPaint).apply { color = accentAmber }
              else -> cellPaint
            }
            canvas.drawText(fitText(value, paint, w - 6f), x + 3f, y + 12.5f, paint)
            canvas.drawLine(x, y, x, y + ROW_HEIGHT, strokePaint)
            x += w
          }
          canvas.drawRect(MARGIN_X, y, MARGIN_X + CONTENT_WIDTH, y + ROW_HEIGHT, strokePaint)
          y += ROW_HEIGHT
        }
      }

      drawFooter(canvas, footerPaint, footerY, pageIdx + 1, pages.size)
      document.finishPage(page)
    }
  }

  private fun drawFooter(canvas: Canvas, paint: Paint, footerY: Float, pageNum: Int, totalPages: Int) {
    canvas.drawText("Study Prep Attendance — Offline PDF Report", MARGIN_X, footerY, paint)
    val pageText = "Page $pageNum / $totalPages"
    val width = paint.measureText(pageText)
    canvas.drawText(pageText, MARGIN_X + CONTENT_WIDTH - width, footerY, paint)
  }

  private fun fitText(raw: String, paint: Paint, maxWidth: Float): String {
    if (maxWidth <= 4f) return ""
    val clean = raw.replace('\n', ' ').replace('\r', ' ')
    if (paint.measureText(clean) <= maxWidth) return clean
    val ellipsis = "…"
    val ellW = paint.measureText(ellipsis)
    var end = clean.length
    while (end > 0 && paint.measureText(clean, 0, end) + ellW > maxWidth) {
      end--
    }
    return if (end <= 0) ellipsis else clean.substring(0, end) + ellipsis
  }
}

package com.example.io

import com.example.data.AttendanceEntity
import com.example.data.AuditLogEntity
import com.example.data.BehaviorRecordEntity
import com.example.data.DepartureRecordEntity
import com.example.data.DepartureScheduleEntity
import com.example.data.DisruptionRecordEntity
import com.example.data.LeaveRecordEntity
import com.example.data.SettingsEntity
import com.example.data.StudentEntity
import com.example.domain.AttendanceCalculator
import com.example.domain.AttendanceKey
import com.example.domain.AttendanceStatus
import com.example.domain.BehaviorClassification
import com.example.domain.DateUtils
import com.example.domain.StandingLevel
import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Pure-Kotlin OOXML (.xlsx) workbook generator producing a genuine 12-sheet formatted Excel file:
 * 1. Daily Sheet
 * 2. Study Prep Matrix
 * 3. Summary
 * 4. Absent Students
 * 5. Late Students
 * 6. Excused & Sick
 * 7. Daily Log
 * 8. Late Departures (AM/PM)
 * 9. Disruptions (X)
 * 10. Behavior Journal
 * 11. Leave Records
 * 12. Student Statistics
 * Zero external dependencies, 100% offline. Parent phone numbers are NEVER exported.
 */
object XlsxExporter {

  // Style indices matching styles.xml below
  private const val ST_DEFAULT = 0
  private const val ST_TITLE = 1
  private const val ST_HEADER = 2
  private const val ST_CELL = 3
  private const val ST_CELL_CENTER = 4
  private const val ST_PRESENT = 5
  private const val ST_LATE = 6
  private const val ST_ABSENT = 7
  private const val ST_EXCUSED = 8
  private const val ST_SICK = 9
  private const val ST_LEAVE = 10
  private const val ST_PERCENT = 11
  private const val ST_TOTAL = 12
  private const val ST_TOTAL_PCT = 13

  fun exportWorkbook(
    outputStream: OutputStream,
    students: List<StudentEntity>,
    allAttendance: List<AttendanceEntity>,
    auditLogs: List<AuditLogEntity>,
    settings: SettingsEntity,
    focusDate: String,
    startDate: String,
    endDate: String,
    departures: List<DepartureRecordEntity> = emptyList(),
    disruptions: List<DisruptionRecordEntity> = emptyList(),
    schedules: List<DepartureScheduleEntity> = emptyList(),
    behaviorRecords: List<BehaviorRecordEntity> = emptyList(),
    leaveRecords: List<LeaveRecordEntity> = emptyList(),
  ) {
    val activeStudents = students.filter { !it.isArchived }
    val rangedAttendance = allAttendance.filter { it.date >= startDate && it.date <= endDate }
    val rangedDepartures = departures.filter { it.date >= startDate && it.date <= endDate }
    val rangedDisruptions = disruptions.filter { it.date >= startDate && it.date <= endDate }
    val rangedBehavior = behaviorRecords.filter { it.date >= startDate && it.date <= endDate }
    val rangedLeaves = leaveRecords.filter { it.startDate <= endDate && it.expectedReturnDate >= startDate }
    val dates = rangedAttendance.map { it.date }.distinct().sorted().ifEmpty { listOf(focusDate) }
    val attMap = AttendanceCalculator.buildAttendanceMap(rangedAttendance)
    val studentById = students.associateBy { it.id }

    val sheetSpecs = listOf(
      "Daily Sheet" to buildDailySheet(activeStudents, allAttendance, disruptions, settings, focusDate),
      "Study Prep Matrix" to buildMatrixSheet(activeStudents, rangedAttendance, attMap, rangedDisruptions, dates, settings),
      "Summary" to buildSummarySheet(activeStudents, rangedAttendance, settings, startDate, endDate),
      "Absent Students" to buildStatusSheet(
        AttendanceStatus.ABSENT, "Absent Students ($startDate to $endDate)", students, rangedAttendance, false
      ),
      "Late Students" to buildStatusSheet(
        AttendanceStatus.LATE, "Late Students ($startDate to $endDate)", students, rangedAttendance, true
      ),
      "Excused & Sick" to buildExcusedSickSheet(students, rangedAttendance, startDate, endDate),
      "Daily Log" to buildAuditLogSheet(auditLogs, startDate, endDate, studentById),
      "Late Departures" to buildDeparturesSheet(rangedDepartures, studentById, schedules, startDate, endDate),
      "Disruptions (X)" to buildDisruptionsSheet(rangedDisruptions, studentById, startDate, endDate),
      "Behavior Journal" to buildBehaviorSheet(rangedBehavior, studentById, startDate, endDate),
      "Leave Records" to buildLeaveSheet(rangedLeaves, studentById, startDate, endDate),
      "Student Statistics" to buildStudentStatsSheet(activeStudents, rangedAttendance, rangedDepartures, rangedDisruptions, rangedBehavior, settings, startDate, endDate),
    )

    ZipOutputStream(outputStream).use { zip ->
      writeEntry(zip, "[Content_Types].xml", contentTypesXml(sheetSpecs.size))
      writeEntry(zip, "_rels/.rels", rootRelsXml())
      writeEntry(zip, "xl/workbook.xml", workbookXml(sheetSpecs.map { it.first }))
      writeEntry(zip, "xl/_rels/workbook.xml.rels", workbookRelsXml(sheetSpecs.size))
      writeEntry(zip, "xl/styles.xml", stylesXml())
      sheetSpecs.forEachIndexed { idx, (_, xml) ->
        writeEntry(zip, "xl/worksheets/sheet${idx + 1}.xml", xml)
      }
    }
  }

  fun exportTemplate(outputStream: OutputStream) {
    val headers = listOf("Student ID", "Full Name", "Class", "Group", "Room", "Notes")
    val sampleRows = listOf(
      listOf("ST-001", "Алиев Фирдавс", "10A", "Group 1", "204", "Example row - replace or delete"),
      listOf("ST-002", "Раҳимова Мадина", "9B", "Group 2", "108", "Supports Tajik, Russian, English"),
    )
    val sb = StringBuilder()
    sb.append(sheetHeader(listOf(14, 28, 12, 14, 10, 32), landscape = true))
    sb.append("<sheetData>")
    sb.append(rowXml(1, listOf(strCell("A1", "Study Prep Attendance — Student Import Template", ST_TITLE))))
    sb.append(rowXml(2, headers.mapIndexed { i, h -> strCell("${colName(i)}2", h, ST_HEADER) }))
    sampleRows.forEachIndexed { rIdx, row ->
      val rNum = rIdx + 3
      sb.append(rowXml(rNum, row.mapIndexed { i, v -> strCell("${colName(i)}$rNum", v, ST_CELL) }))
    }
    sb.append("</sheetData>")
    sb.append("<pageSetup orientation=\"landscape\" fitToWidth=\"1\" fitToHeight=\"0\"/>")
    sb.append("</worksheet>")

    ZipOutputStream(outputStream).use { zip ->
      writeEntry(zip, "[Content_Types].xml", contentTypesXml(1))
      writeEntry(zip, "_rels/.rels", rootRelsXml())
      writeEntry(zip, "xl/workbook.xml", workbookXml(listOf("Import Template")))
      writeEntry(zip, "xl/_rels/workbook.xml.rels", workbookRelsXml(1))
      writeEntry(zip, "xl/styles.xml", stylesXml())
      writeEntry(zip, "xl/worksheets/sheet1.xml", sb.toString())
    }
  }

  private fun buildDailySheet(
    students: List<StudentEntity>,
    allAttendance: List<AttendanceEntity>,
    allDisruptions: List<DisruptionRecordEntity>,
    settings: SettingsEntity,
    focusDate: String,
  ): String {
    val map = AttendanceCalculator.buildAttendanceMap(allAttendance.filter { it.date == focusDate })
    val dayDisruptions = allDisruptions.filter { it.date == focusDate }.groupBy { it.studentId }
    val sb = StringBuilder()
    val widths = listOf(6, 12, 26, 10, 10, 10, 10, 10, 10, 10, 10, 11, 8, 22)
    sb.append(sheetHeader(widths, landscape = true))
    sb.append("<sheetData>")
    sb.append(rowXml(1, listOf(strCell("A1", "${settings.schoolName} — Daily Sheet ($focusDate)", ST_TITLE))))
    sb.append(
      rowXml(
        2,
        listOf(
          strCell("A2", "Educator: ${settings.teacherName.ifBlank { "—" }}", ST_CELL),
          strCell("D2", "Shift 1: ${settings.shift1Start}-${settings.shift1End}", ST_CELL),
          strCell("H2", "Shift 2: ${settings.shift2Start}-${settings.shift2End}", ST_CELL),
        ),
      )
    )
    val headers = listOf(
      "#", "ID", "Full Name", "Class", "Room",
      "S1 Соати 1", "S1 Соати 2", "S1 Соати 3",
      "S2 Соати 1", "S2 Соати 2", "S2 Соати 3",
      "Late Min", "X", "Notes",
    )
    sb.append(rowXml(3, headers.mapIndexed { i, h -> strCell("${colName(i)}3", h, ST_HEADER) }))

    val firstDataRow = 4
    students.forEachIndexed { idx, s ->
      val r = firstDataRow + idx
      val cells = mutableListOf<String>()
      cells.add(numCell("A$r", idx + 1, ST_CELL_CENTER))
      cells.add(strCell("B$r", s.studentCode, ST_CELL_CENTER))
      cells.add(strCell("C$r", s.fullName, ST_CELL))
      cells.add(strCell("D$r", s.gradeClass, ST_CELL_CENTER))
      cells.add(strCell("E$r", s.room, ST_CELL_CENTER))
      var colIdx = 5
      var lateMins = 0
      val noteParts = mutableListOf<String>()
      for (shift in 1..2) {
        for (period in 1..3) {
          val rec = map[AttendanceKey(s.id, focusDate, shift, period)]
          val st = AttendanceStatus.fromCode(rec?.status)
          cells.add(strCell("${colName(colIdx)}$r", st.code, statusStyle(st)))
          if (st == AttendanceStatus.LATE) lateMins += rec?.lateMinutes ?: 0
          if (!rec?.reason.isNullOrBlank()) noteParts.add("S${shift}P${period}: ${rec?.reason}")
          colIdx++
        }
      }
      val xCount = dayDisruptions[s.id]?.size ?: 0
      cells.add(numCell("L$r", lateMins, ST_CELL_CENTER))
      cells.add(numCell("M$r", xCount, if (xCount > 0) ST_ABSENT else ST_CELL_CENTER))
      cells.add(strCell("N$r", noteParts.joinToString("; "), ST_CELL))
      sb.append(rowXml(r, cells))
    }

    val lastRow = (firstDataRow + students.size - 1).coerceAtLeast(firstDataRow)
    val totalRow = lastRow + 1
    sb.append(
      rowXml(
        totalRow,
        listOf(
          strCell("A$totalRow", "", ST_TOTAL),
          strCell("B$totalRow", "", ST_TOTAL),
          strCell("C$totalRow", "Total Marked (P/L/A/E/S/O)", ST_TOTAL),
          formulaCell("F$totalRow", "COUNTA(F$firstDataRow:F$lastRow)", ST_TOTAL),
          formulaCell("G$totalRow", "COUNTA(G$firstDataRow:G$lastRow)", ST_TOTAL),
          formulaCell("H$totalRow", "COUNTA(H$firstDataRow:H$lastRow)", ST_TOTAL),
          formulaCell("I$totalRow", "COUNTA(I$firstDataRow:I$lastRow)", ST_TOTAL),
          formulaCell("J$totalRow", "COUNTA(J$firstDataRow:J$lastRow)", ST_TOTAL),
          formulaCell("K$totalRow", "COUNTA(K$firstDataRow:K$lastRow)", ST_TOTAL),
          formulaCell("L$totalRow", "SUM(L$firstDataRow:L$lastRow)", ST_TOTAL),
        ),
      )
    )
    sb.append("</sheetData>")
    sb.append(pageSetupXml())
    sb.append("</worksheet>")
    return sb.toString()
  }

  private fun buildMatrixSheet(
    students: List<StudentEntity>,
    rangedAttendance: List<AttendanceEntity>,
    attMap: Map<AttendanceKey, AttendanceEntity>,
    rangedDisruptions: List<DisruptionRecordEntity>,
    dates: List<String>,
    settings: SettingsEntity,
  ): String {
    // Cap matrix export columns to keep Excel responsive if multi-year range selected
    val exportDates = if (dates.size > 60) dates.takeLast(60) else dates
    val disCountByStudent = rangedDisruptions.groupingBy { it.studentId }.eachCount()
    val widths = mutableListOf(5, 24, 9, 8)
    exportDates.forEach { widths.addAll(listOf(4, 4, 4)) }
    widths.addAll(listOf(6, 6, 6, 8, 6, 6, 6, 9, 12))

    val sb = StringBuilder()
    sb.append(sheetHeader(widths, landscape = true))
    sb.append("<sheetData>")
    sb.append(rowXml(1, listOf(strCell("A1", "${settings.schoolName} — Study Prep Matrix", ST_TITLE))))

    val headerRow = mutableListOf<String>()
    headerRow.add(strCell("A2", "#", ST_HEADER))
    headerRow.add(strCell("B2", "Full Name", ST_HEADER))
    headerRow.add(strCell("C2", "Class", ST_HEADER))
    headerRow.add(strCell("D2", "Room", ST_HEADER))
    var c = 4
    for (d in exportDates) {
      val short = d.takeLast(5)
      for (p in 1..3) {
        headerRow.add(strCell("${colName(c)}2", "$short\nP$p", ST_HEADER))
        c++
      }
    }
    val statStartCol = c
    listOf("P", "A", "L", "Min", "E", "S", "X", "%", "Standing").forEach { lbl ->
      headerRow.add(strCell("${colName(c)}2", lbl, ST_HEADER))
      c++
    }
    sb.append(rowXml(2, headerRow))

    val firstDataCol = 4
    val lastDataCol = (statStartCol - 1).coerceAtLeast(firstDataCol)
    val firstRow = 3
    students.forEachIndexed { idx, s ->
      val r = firstRow + idx
      val cells = mutableListOf<String>()
      cells.add(numCell("A$r", idx + 1, ST_CELL_CENTER))
      cells.add(strCell("B$r", s.fullName, ST_CELL))
      cells.add(strCell("C$r", s.gradeClass, ST_CELL_CENTER))
      cells.add(strCell("D$r", s.room, ST_CELL_CENTER))
      var col = 4
      var lateMins = 0
      var pCount = 0; var aCount = 0; var lCount = 0
      for (d in exportDates) {
        for (p in 1..3) {
          // Prefer Shift 1, fallback to Shift 2 if Shift 1 is blank for that date+period
          val rec = attMap[AttendanceKey(s.id, d, 1, p)] ?: attMap[AttendanceKey(s.id, d, 2, p)]
          val st = AttendanceStatus.fromCode(rec?.status)
          cells.add(strCell("${colName(col)}$r", st.code, statusStyle(st)))
          if (st == AttendanceStatus.PRESENT) pCount++
          if (st == AttendanceStatus.ABSENT) aCount++
          if (st == AttendanceStatus.LATE) { lCount++; lateMins += rec?.lateMinutes ?: 0 }
          col++
        }
      }
      val rangeRef = "${colName(firstDataCol)}$r:${colName(lastDataCol)}$r"
      val pCol = colName(statStartCol)
      val aCol = colName(statStartCol + 1)
      val lCol = colName(statStartCol + 2)
      val mCol = colName(statStartCol + 3)
      val eCol = colName(statStartCol + 4)
      val sCol = colName(statStartCol + 5)
      val xCol = colName(statStartCol + 6)
      val pctCol = colName(statStartCol + 7)
      val stCol = colName(statStartCol + 8)
      val xCount = disCountByStudent[s.id] ?: 0
      cells.add(formulaCell("$pCol$r", "COUNTIF($rangeRef,\"P\")", ST_CELL_CENTER))
      cells.add(formulaCell("$aCol$r", "COUNTIF($rangeRef,\"A\")", ST_CELL_CENTER))
      cells.add(formulaCell("$lCol$r", "COUNTIF($rangeRef,\"L\")", ST_CELL_CENTER))
      cells.add(numCell("$mCol$r", lateMins, ST_CELL_CENTER))
      cells.add(formulaCell("$eCol$r", "COUNTIF($rangeRef,\"E\")", ST_CELL_CENTER))
      cells.add(formulaCell("$sCol$r", "COUNTIF($rangeRef,\"S\")", ST_CELL_CENTER))
      cells.add(numCell("$xCol$r", xCount, if (xCount > 0) ST_ABSENT else ST_CELL_CENTER))
      cells.add(
        formulaCell(
          "$pctCol$r",
          "IFERROR(($pCol$r+$lCol$r)/SUM($pCol$r:$aCol$r,$lCol$r,$eCol$r,$sCol$r),0)",
          ST_PERCENT,
        )
      )
      val standing = AttendanceCalculator.computeStanding(aCount, lCount, lateMins, settings)
      val stStyle = when (standing) {
        StandingLevel.CRITICAL -> ST_ABSENT
        StandingLevel.ATTENTION -> ST_LATE
        StandingLevel.NORMAL -> ST_PRESENT
      }
      cells.add(strCell("$stCol$r", standing.name, stStyle))
      sb.append(rowXml(r, cells))
    }

    sb.append("</sheetData>")
    sb.append(pageSetupXml())
    sb.append("</worksheet>")
    return sb.toString()
  }

  private fun buildSummarySheet(
    students: List<StudentEntity>,
    rangedAttendance: List<AttendanceEntity>,
    settings: SettingsEntity,
    startDate: String,
    endDate: String,
  ): String {
    val report = AttendanceCalculator.calculateReportStats(
      "Summary ($startDate to $endDate)", startDate, endDate, students, rangedAttendance
    )
    val sb = StringBuilder()
    sb.append(sheetHeader(listOf(28, 16, 16, 16, 16), landscape = true))
    sb.append("<sheetData>")
    sb.append(rowXml(1, listOf(strCell("A1", "${settings.schoolName} — Summary Report", ST_TITLE))))
    sb.append(rowXml(2, listOf(strCell("A2", "Period: $startDate to $endDate", ST_CELL))))
    sb.append(rowXml(4, listOf(strCell("A4", "Metric", ST_HEADER), strCell("B4", "Value", ST_HEADER))))
    val metrics = listOf(
      "Active Students" to report.totalActiveStudents,
      "Total Marked Periods" to report.totalMarkedPeriods,
      "Present Periods (P)" to report.presentPeriods,
      "Late Periods (L)" to report.latePeriods,
      "Absent Periods (A)" to report.absentPeriods,
      "Excused Periods (E)" to report.excusedPeriods,
      "Sick Periods (S)" to report.sickPeriods,
      "Leave Periods (O)" to report.leavePeriods,
      "Total Late Minutes" to report.totalLateMinutes,
    )
    metrics.forEachIndexed { idx, (label, value) ->
      val r = 5 + idx
      sb.append(rowXml(r, listOf(strCell("A$r", label, ST_CELL), numCell("B$r", value, ST_CELL_CENTER))))
    }
    sb.append(rowXml(14, listOf(strCell("A14", "Attendance %", ST_TOTAL), formulaCell("B14", "IFERROR((B7+B8)/B6,0)", ST_TOTAL_PCT))))
    sb.append(rowXml(15, listOf(strCell("A15", "Absence %", ST_TOTAL), formulaCell("B15", "IFERROR(B9/B6,0)", ST_TOTAL_PCT))))

    var r = 17
    sb.append(
      rowXml(
        r,
        listOf(
          strCell("A$r", "Classroom", ST_HEADER),
          strCell("B$r", "Students", ST_HEADER),
          strCell("C$r", "Marked", ST_HEADER),
          strCell("D$r", "Absent", ST_HEADER),
          strCell("E$r", "Attendance %", ST_HEADER),
        ),
      )
    )
    r++
    for (g in report.byClassroom) {
      sb.append(
        rowXml(
          r,
          listOf(
            strCell("A$r", g.label, ST_CELL),
            numCell("B$r", g.studentCount, ST_CELL_CENTER),
            numCell("C$r", g.markedPeriods, ST_CELL_CENTER),
            numCell("D$r", g.absentPeriods, ST_CELL_CENTER),
            numDoubleCell("E$r", g.attendancePercent / 100.0, ST_PERCENT),
          ),
        )
      )
      r++
    }
    sb.append("</sheetData>")
    sb.append(pageSetupXml())
    sb.append("</worksheet>")
    return sb.toString()
  }

  private fun buildStatusSheet(
    status: AttendanceStatus,
    title: String,
    students: List<StudentEntity>,
    records: List<AttendanceEntity>,
    includeLateMinutes: Boolean,
  ): String {
    val items = AttendanceCalculator.buildSeparatedList(status, students, records)
    val sb = StringBuilder()
    val widths = if (includeLateMinutes) listOf(12, 24, 10, 10, 8, 10, 10, 12, 22, 22) else listOf(12, 24, 10, 10, 8, 10, 24, 24)
    sb.append(sheetHeader(widths, landscape = true))
    sb.append("<sheetData>")
    sb.append(rowXml(1, listOf(strCell("A1", title, ST_TITLE))))
    val headers = if (includeLateMinutes) {
      listOf("Date", "Full Name", "Class", "Room", "Shift", "Period", "Late Min", "Total Late", "Reason", "Notes")
    } else {
      listOf("Date", "Full Name", "Class", "Room", "Shift", "Period", "Reason", "Notes")
    }
    sb.append(rowXml(2, headers.mapIndexed { i, h -> strCell("${colName(i)}2", h, ST_HEADER) }))
    items.forEachIndexed { idx, item ->
      val r = 3 + idx
      val cells = if (includeLateMinutes) {
        listOf(
          strCell("A$r", item.date, ST_CELL_CENTER),
          strCell("B$r", item.student.fullName, ST_CELL),
          strCell("C$r", item.student.gradeClass, ST_CELL_CENTER),
          strCell("D$r", item.student.room, ST_CELL_CENTER),
          numCell("E$r", item.shift, ST_CELL_CENTER),
          strCell("F$r", "Соати ${item.period}", ST_CELL_CENTER),
          numCell("G$r", item.lateMinutes, ST_LATE),
          strCell("H$r", "${item.totalLateCountForStudent}x / ${item.totalLateMinutesForStudent}m", ST_CELL_CENTER),
          strCell("I$r", item.reason, ST_CELL),
          strCell("J$r", item.notes, ST_CELL),
        )
      } else {
        listOf(
          strCell("A$r", item.date, ST_CELL_CENTER),
          strCell("B$r", item.student.fullName, ST_CELL),
          strCell("C$r", item.student.gradeClass, ST_CELL_CENTER),
          strCell("D$r", item.student.room, ST_CELL_CENTER),
          numCell("E$r", item.shift, ST_CELL_CENTER),
          strCell("F$r", "Соати ${item.period}", ST_CELL_CENTER),
          strCell("G$r", item.reason, ST_CELL),
          strCell("H$r", item.notes, ST_CELL),
        )
      }
      sb.append(rowXml(r, cells))
    }
    sb.append("</sheetData>")
    sb.append(pageSetupXml())
    sb.append("</worksheet>")
    return sb.toString()
  }

  private fun buildExcusedSickSheet(
    students: List<StudentEntity>,
    records: List<AttendanceEntity>,
    startDate: String,
    endDate: String,
  ): String {
    val excused = AttendanceCalculator.buildSeparatedList(AttendanceStatus.EXCUSED, students, records)
    val sick = AttendanceCalculator.buildSeparatedList(AttendanceStatus.SICK, students, records)
    val leave = AttendanceCalculator.buildSeparatedList(AttendanceStatus.LEAVE, students, records)
    val combined = (excused + sick + leave).sortedByDescending { it.date }
    val sb = StringBuilder()
    sb.append(sheetHeader(listOf(12, 10, 24, 10, 10, 8, 10, 22, 22), landscape = true))
    sb.append("<sheetData>")
    sb.append(rowXml(1, listOf(strCell("A1", "Excused, Sick & Leave ($startDate to $endDate)", ST_TITLE))))
    val headers = listOf("Date", "Status", "Full Name", "Class", "Room", "Shift", "Period", "Reason", "Notes")
    sb.append(rowXml(2, headers.mapIndexed { i, h -> strCell("${colName(i)}2", h, ST_HEADER) }))
    combined.forEachIndexed { idx, item ->
      val r = 3 + idx
      sb.append(
        rowXml(
          r,
          listOf(
            strCell("A$r", item.date, ST_CELL_CENTER),
            strCell("B$r", item.status.code, statusStyle(item.status)),
            strCell("C$r", item.student.fullName, ST_CELL),
            strCell("D$r", item.student.gradeClass, ST_CELL_CENTER),
            strCell("E$r", item.student.room, ST_CELL_CENTER),
            numCell("F$r", item.shift, ST_CELL_CENTER),
            strCell("G$r", "Соати ${item.period}", ST_CELL_CENTER),
            strCell("H$r", item.reason, ST_CELL),
            strCell("I$r", item.notes, ST_CELL),
          ),
        )
      )
    }
    sb.append("</sheetData>")
    sb.append(pageSetupXml())
    sb.append("</worksheet>")
    return sb.toString()
  }

  private fun buildAuditLogSheet(
    logs: List<AuditLogEntity>,
    startDate: String,
    endDate: String,
    studentById: Map<Long, StudentEntity>,
  ): String {
    val filtered = logs.filter { it.date >= startDate && it.date <= endDate }.take(1000)
    val sb = StringBuilder()
    sb.append(sheetHeader(listOf(18, 12, 22, 14, 10, 10, 10, 28), landscape = true))
    sb.append("<sheetData>")
    sb.append(rowXml(1, listOf(strCell("A1", "Daily Activity Log ($startDate to $endDate)", ST_TITLE))))
    val headers = listOf("Timestamp", "Date", "Student", "Action", "Shift", "Prev", "New", "Detail")
    sb.append(rowXml(2, headers.mapIndexed { i, h -> strCell("${colName(i)}2", h, ST_HEADER) }))
    filtered.forEachIndexed { idx, log ->
      val r = 3 + idx
      val sName = log.studentName.ifBlank { studentById[log.studentId]?.fullName.orEmpty() }
      sb.append(
        rowXml(
          r,
          listOf(
            strCell("A$r", DateUtils.formatDisplayDateTime(log.timestamp), ST_CELL_CENTER),
            strCell("B$r", log.date, ST_CELL_CENTER),
            strCell("C$r", sName, ST_CELL),
            strCell("D$r", log.action, ST_CELL_CENTER),
            numCell("E$r", log.shift, ST_CELL_CENTER),
            strCell("F$r", log.previousStatus, ST_CELL_CENTER),
            strCell("G$r", log.newStatus, ST_CELL_CENTER),
            strCell("H$r", log.detail, ST_CELL),
          ),
        )
      )
    }
    sb.append("</sheetData>")
    sb.append(pageSetupXml())
    sb.append("</worksheet>")
    return sb.toString()
  }

  private fun buildDeparturesSheet(
    departures: List<DepartureRecordEntity>,
    studentById: Map<Long, StudentEntity>,
    schedules: List<DepartureScheduleEntity>,
    startDate: String,
    endDate: String,
  ): String {
    val sb = StringBuilder()
    sb.append(sheetHeader(listOf(12, 10, 11, 24, 9, 10, 9, 10, 10, 10, 10, 22, 16), landscape = true))
    sb.append("<sheetData>")
    sb.append(rowXml(1, listOf(strCell("A1", "Late Students / Dormitory Departure (Дермондагон) — $startDate to $endDate", ST_TITLE))))
    val headers = listOf("Date", "Session", "ID", "Full Name", "Class", "Group", "Room", "Scheduled", "Actual", "Late Min", "Finalized", "Reason", "Recorded By")
    sb.append(rowXml(2, headers.mapIndexed { i, h -> strCell("${colName(i)}2", h, ST_HEADER) }))
    departures.sortedWith(compareByDescending<DepartureRecordEntity> { it.date }.thenByDescending { it.lateMinutes })
      .forEachIndexed { idx, rec ->
        val r = 3 + idx
        val s = studentById[rec.studentId]
        sb.append(
          rowXml(
            r,
            listOf(
              strCell("A$r", rec.date, ST_CELL_CENTER),
              strCell("B$r", rec.session, ST_CELL_CENTER),
              strCell("C$r", s?.studentCode.orEmpty(), ST_CELL_CENTER),
              strCell("D$r", s?.fullName ?: "#${rec.studentId}", ST_CELL),
              strCell("E$r", s?.gradeClass.orEmpty(), ST_CELL_CENTER),
              strCell("F$r", s?.groupName.orEmpty(), ST_CELL_CENTER),
              strCell("G$r", s?.room.orEmpty(), ST_CELL_CENTER),
              strCell("H$r", rec.scheduledTime, ST_CELL_CENTER),
              strCell("I$r", rec.actualTime, ST_CELL_CENTER),
              numCell("J$r", rec.lateMinutes, if (rec.lateMinutes > 0) ST_LATE else ST_PRESENT),
              strCell("K$r", if (rec.isFinalized) "LOCKED" else "Open", ST_CELL_CENTER),
              strCell("L$r", rec.reason, ST_CELL),
              strCell("M$r", rec.recordedByName, ST_CELL),
            ),
          )
        )
      }
    sb.append("</sheetData>")
    sb.append(pageSetupXml())
    sb.append("</worksheet>")
    return sb.toString()
  }

  private fun buildDisruptionsSheet(
    disruptions: List<DisruptionRecordEntity>,
    studentById: Map<Long, StudentEntity>,
    startDate: String,
    endDate: String,
  ): String {
    val sb = StringBuilder()
    sb.append(sheetHeader(listOf(12, 11, 24, 9, 10, 9, 7, 10, 10, 26, 16), landscape = true))
    sb.append("<sheetData>")
    sb.append(rowXml(1, listOf(strCell("A1", "Study Preparation Disruptions — X (Халал расондан) — $startDate to $endDate", ST_TITLE))))
    val headers = listOf("Date", "ID", "Full Name", "Class", "Group", "Room", "Shift", "Period", "Finalized", "Reason", "Recorded By")
    sb.append(rowXml(2, headers.mapIndexed { i, h -> strCell("${colName(i)}2", h, ST_HEADER) }))
    disruptions.sortedByDescending { it.date }.forEachIndexed { idx, dis ->
      val r = 3 + idx
      val s = studentById[dis.studentId]
      sb.append(
        rowXml(
          r,
          listOf(
            strCell("A$r", dis.date, ST_CELL_CENTER),
            strCell("B$r", s?.studentCode.orEmpty(), ST_CELL_CENTER),
            strCell("C$r", s?.fullName ?: "#${dis.studentId}", ST_CELL),
            strCell("D$r", s?.gradeClass.orEmpty(), ST_CELL_CENTER),
            strCell("E$r", s?.groupName.orEmpty(), ST_CELL_CENTER),
            strCell("F$r", s?.room.orEmpty(), ST_CELL_CENTER),
            numCell("G$r", dis.shift, ST_CELL_CENTER),
            strCell("H$r", "Соати ${dis.period}", ST_CELL_CENTER),
            strCell("I$r", if (dis.isFinalized) "LOCKED" else "Open", ST_CELL_CENTER),
            strCell("J$r", dis.reason.ifBlank { "Халал расондан" }, ST_CELL),
            strCell("K$r", dis.recordedByName, ST_CELL),
          ),
        )
      )
    }
    sb.append("</sheetData>")
    sb.append(pageSetupXml())
    sb.append("</worksheet>")
    return sb.toString()
  }

  private fun buildBehaviorSheet(
    records: List<BehaviorRecordEntity>,
    studentById: Map<Long, StudentEntity>,
    startDate: String,
    endDate: String,
  ): String {
    val sb = StringBuilder()
    sb.append(sheetHeader(listOf(12, 8, 11, 24, 9, 10, 9, 11, 26, 26, 16, 10, 22), landscape = true))
    sb.append("<sheetData>")
    sb.append(rowXml(1, listOf(strCell("A1", "Student Behavior Journal (Дафтари рафтор) — $startDate to $endDate", ST_TITLE))))
    val headers = listOf(
      "Date", "Time", "ID", "Full Name", "Class", "Group", "Room",
      "Type", "Category", "Notes", "Recorded By", "Status", "Correction / Void",
    )
    sb.append(rowXml(2, headers.mapIndexed { i, h -> strCell("${colName(i)}2", h, ST_HEADER) }))
    records.sortedWith(compareByDescending<BehaviorRecordEntity> { it.date }.thenByDescending { it.incidentTime })
      .forEachIndexed { idx, rec ->
        val r = 3 + idx
        val s = studentById[rec.studentId]
        val isPos = rec.classification == BehaviorClassification.POSITIVE.name
        val noteAdmin = listOfNotNull(
          rec.voidReason.takeIf(String::isNotBlank)?.let { "Void: $it" },
          rec.correctionNotes.takeIf(String::isNotBlank)?.let { "Note: $it" },
        ).joinToString(" | ")
        sb.append(
          rowXml(
            r,
            listOf(
              strCell("A$r", rec.date, ST_CELL_CENTER),
              strCell("B$r", rec.incidentTime, ST_CELL_CENTER),
              strCell("C$r", s?.studentCode.orEmpty(), ST_CELL_CENTER),
              strCell("D$r", s?.fullName ?: "#${rec.studentId}", ST_CELL),
              strCell("E$r", s?.gradeClass.orEmpty(), ST_CELL_CENTER),
              strCell("F$r", s?.groupName.orEmpty(), ST_CELL_CENTER),
              strCell("G$r", s?.room.orEmpty(), ST_CELL_CENTER),
              strCell("H$r", if (isPos) "POSITIVE" else "NEGATIVE", if (isPos) ST_PRESENT else ST_ABSENT),
              strCell("I$r", rec.categoryLabel, ST_CELL),
              strCell("J$r", rec.notes, ST_CELL),
              strCell("K$r", rec.recordedByName, ST_CELL),
              strCell("L$r", if (rec.isVoided) "VOIDED" else "ACTIVE", if (rec.isVoided) ST_LATE else ST_CELL_CENTER),
              strCell("M$r", noteAdmin, ST_CELL),
            ),
          )
        )
      }
    sb.append("</sheetData>")
    sb.append(pageSetupXml())
    sb.append("</worksheet>")
    return sb.toString()
  }

  private fun buildLeaveSheet(
    leaves: List<LeaveRecordEntity>,
    studentById: Map<Long, StudentEntity>,
    startDate: String,
    endDate: String,
  ): String {
    val sb = StringBuilder()
    sb.append(sheetHeader(listOf(11, 24, 9, 9, 12, 14, 14, 28, 16), landscape = true))
    sb.append("<sheetData>")
    sb.append(rowXml(1, listOf(strCell("A1", "Student Leave Records (Рухсатӣ) — $startDate to $endDate", ST_TITLE))))
    val headers = listOf("ID", "Full Name", "Class", "Room", "Start Date", "Expected Return", "Actual Return", "Reason", "Recorded By")
    sb.append(rowXml(2, headers.mapIndexed { i, h -> strCell("${colName(i)}2", h, ST_HEADER) }))
    leaves.sortedByDescending { it.startDate }.forEachIndexed { idx, lv ->
      val r = 3 + idx
      val s = studentById[lv.studentId]
      sb.append(
        rowXml(
          r,
          listOf(
            strCell("A$r", s?.studentCode.orEmpty(), ST_CELL_CENTER),
            strCell("B$r", s?.fullName ?: "#${lv.studentId}", ST_CELL),
            strCell("C$r", s?.gradeClass.orEmpty(), ST_CELL_CENTER),
            strCell("D$r", s?.room.orEmpty(), ST_CELL_CENTER),
            strCell("E$r", lv.startDate, ST_CELL_CENTER),
            strCell("F$r", lv.expectedReturnDate, ST_CELL_CENTER),
            strCell("G$r", lv.actualReturnDate.ifBlank { "Active" }, if (lv.actualReturnDate.isBlank()) ST_LEAVE else ST_CELL_CENTER),
            strCell("H$r", lv.reason, ST_CELL),
            strCell("I$r", lv.recordedByName, ST_CELL),
          ),
        )
      )
    }
    sb.append("</sheetData>")
    sb.append(pageSetupXml())
    sb.append("</worksheet>")
    return sb.toString()
  }

  private fun buildStudentStatsSheet(
    students: List<StudentEntity>,
    attendance: List<AttendanceEntity>,
    departures: List<DepartureRecordEntity>,
    disruptions: List<DisruptionRecordEntity>,
    behaviorRecords: List<BehaviorRecordEntity>,
    settings: SettingsEntity,
    startDate: String,
    endDate: String,
  ): String {
    val stats = AttendanceCalculator.calculateAdvancedStudentStats(
      students = students,
      attendance = attendance,
      departures = departures,
      disruptions = disruptions,
      settings = settings,
    )
    val activeBehaviorByStudent = behaviorRecords.filter { !it.isVoided }.groupBy { it.studentId }
    val sb = StringBuilder()
    sb.append(sheetHeader(listOf(11, 24, 9, 10, 8, 8, 8, 8, 9, 8, 8, 8, 8, 8, 8, 10, 10, 8, 9, 9, 9, 12), landscape = true))
    sb.append("<sheetData>")
    sb.append(rowXml(1, listOf(strCell("A1", "${settings.schoolName} — Student Statistics ($startDate to $endDate)", ST_TITLE))))
    val headers = listOf(
      "ID", "Full Name", "Class", "Group", "Room",
      "Marked", "Present", "Prep L", "Prep Min", "Absent", "Excused", "Sick", "Leave",
      "AM Late", "PM Late", "Dep Min", "Total Min", "X", "Pos Beh", "Neg Beh", "Att %", "Standing",
    )
    sb.append(rowXml(2, headers.mapIndexed { i, h -> strCell("${colName(i)}2", h, ST_HEADER) }))
    stats.forEachIndexed { idx, s ->
      val r = 3 + idx
      val stStyle = when (s.standing) {
        StandingLevel.CRITICAL -> ST_ABSENT
        StandingLevel.ATTENTION -> ST_LATE
        StandingLevel.NORMAL -> ST_PRESENT
      }
      val beh = activeBehaviorByStudent[s.student.id].orEmpty()
      val posBeh = beh.count { it.classification == BehaviorClassification.POSITIVE.name }
      val negBeh = beh.count { it.classification == BehaviorClassification.NEGATIVE.name }
      sb.append(
        rowXml(
          r,
          listOf(
            strCell("A$r", s.student.studentCode, ST_CELL_CENTER),
            strCell("B$r", s.student.fullName, ST_CELL),
            strCell("C$r", s.student.gradeClass, ST_CELL_CENTER),
            strCell("D$r", s.student.groupName, ST_CELL_CENTER),
            strCell("E$r", s.student.room, ST_CELL_CENTER),
            numCell("F$r", s.totalMarkedPeriods, ST_CELL_CENTER),
            numCell("G$r", s.presentCount, ST_CELL_CENTER),
            numCell("H$r", s.latePrepCount, ST_CELL_CENTER),
            numCell("I$r", s.latePrepMinutes, ST_CELL_CENTER),
            numCell("J$r", s.absentCount, if (s.absentCount > 0) ST_ABSENT else ST_CELL_CENTER),
            numCell("K$r", s.excusedCount, ST_CELL_CENTER),
            numCell("L$r", s.sickCount, ST_CELL_CENTER),
            numCell("M$r", s.leaveCount, ST_CELL_CENTER),
            numCell("N$r", s.morningLateDepartures, ST_CELL_CENTER),
            numCell("O$r", s.eveningLateDepartures, ST_CELL_CENTER),
            numCell("P$r", s.totalDepartureLateMinutes, ST_CELL_CENTER),
            numCell("Q$r", s.totalAllLateMinutes, if (s.totalAllLateMinutes > 0) ST_LATE else ST_CELL_CENTER),
            numCell("R$r", s.disruptionCount, if (s.disruptionCount > 0) ST_ABSENT else ST_CELL_CENTER),
            numCell("S$r", posBeh, if (posBeh > 0) ST_PRESENT else ST_CELL_CENTER),
            numCell("T$r", negBeh, if (negBeh > 0) ST_ABSENT else ST_CELL_CENTER),
            numDoubleCell("U$r", s.attendancePercent / 100.0, ST_PERCENT),
            strCell("V$r", s.standing.name, stStyle),
          ),
        )
      )
    }
    sb.append("</sheetData>")
    sb.append(pageSetupXml())
    sb.append("</worksheet>")
    return sb.toString()
  }

  private fun statusStyle(status: AttendanceStatus): Int = when (status) {
    AttendanceStatus.PRESENT -> ST_PRESENT
    AttendanceStatus.LATE -> ST_LATE
    AttendanceStatus.ABSENT -> ST_ABSENT
    AttendanceStatus.EXCUSED -> ST_EXCUSED
    AttendanceStatus.SICK -> ST_SICK
    AttendanceStatus.LEAVE -> ST_LEAVE
    AttendanceStatus.UNMARKED -> ST_CELL_CENTER
  }

  private fun sheetHeader(widths: List<Int>, landscape: Boolean): String {
    val cols = widths.mapIndexed { idx, w ->
      "<col min=\"${idx + 1}\" max=\"${idx + 1}\" width=\"$w\" customWidth=\"1\"/>"
    }.joinToString("")
    return "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>" +
      "<worksheet xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\">" +
      "<sheetViews><sheetView workbookViewId=\"0\"/></sheetViews>" +
      "<cols>$cols</cols>"
  }

  private fun pageSetupXml(): String = "<pageSetup orientation=\"landscape\" fitToWidth=\"1\" fitToHeight=\"0\"/>"

  private fun rowXml(rowNum: Int, cells: List<String>): String = "<row r=\"$rowNum\">${cells.joinToString("")}</row>"

  private fun strCell(ref: String, value: String, style: Int): String =
    "<c r=\"$ref\" t=\"inlineStr\" s=\"$style\"><is><t xml:space=\"preserve\">${xmlEscape(value)}</t></is></c>"

  private fun numCell(ref: String, value: Int, style: Int): String =
    "<c r=\"$ref\" s=\"$style\"><v>$value</v></c>"

  private fun numDoubleCell(ref: String, value: Double, style: Int): String =
    "<c r=\"$ref\" s=\"$style\"><v>$value</v></c>"

  private fun formulaCell(ref: String, formula: String, style: Int): String =
    "<c r=\"$ref\" s=\"$style\"><f>${xmlEscape(formula)}</f></c>"

  private fun colName(zeroBasedIndex: Int): String {
    var n = zeroBasedIndex + 1
    val sb = StringBuilder()
    while (n > 0) {
      val rem = (n - 1) % 26
      sb.append(('A' + rem))
      n = (n - 1) / 26
    }
    return sb.reverse().toString()
  }

  private fun xmlEscape(input: String): String =
    input.replace("&", "&amp;")
      .replace("<", "&lt;")
      .replace(">", "&gt;")
      .replace("\"", "&quot;")
      .replace("'", "&apos;")

  private fun writeEntry(zip: ZipOutputStream, name: String, content: String) {
    zip.putNextEntry(ZipEntry(name))
    zip.write(content.toByteArray(Charsets.UTF_8))
    zip.closeEntry()
  }

  private fun contentTypesXml(sheetCount: Int): String {
    val overrides = (1..sheetCount).joinToString("") { i ->
      "<Override PartName=\"/xl/worksheets/sheet$i.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml\"/>"
    }
    return "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>" +
      "<Types xmlns=\"http://schemas.openxmlformats.org/package/2006/content-types\">" +
      "<Default Extension=\"rels\" ContentType=\"application/vnd.openxmlformats-package.relationships+xml\"/>" +
      "<Default Extension=\"xml\" ContentType=\"application/xml\"/>" +
      "<Override PartName=\"/xl/workbook.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml\"/>" +
      "<Override PartName=\"/xl/styles.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.styles+xml\"/>" +
      overrides +
      "</Types>"
  }

  private fun rootRelsXml(): String =
    "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>" +
      "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">" +
      "<Relationship Id=\"rId1\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument\" Target=\"xl/workbook.xml\"/>" +
      "</Relationships>"

  private fun workbookXml(sheetNames: List<String>): String {
    val sheets = sheetNames.mapIndexed { i, name ->
      "<sheet name=\"${xmlEscape(name)}\" sheetId=\"${i + 1}\" r:id=\"rId${i + 1}\"/>"
    }.joinToString("")
    return "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>" +
      "<workbook xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\" xmlns:r=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships\">" +
      "<sheets>$sheets</sheets></workbook>"
  }

  private fun workbookRelsXml(sheetCount: Int): String {
    val rels = (1..sheetCount).joinToString("") { i ->
      "<Relationship Id=\"rId$i\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet\" Target=\"worksheets/sheet$i.xml\"/>"
    }
    return "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>" +
      "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">" +
      rels +
      "<Relationship Id=\"rId${sheetCount + 1}\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/styles\" Target=\"styles.xml\"/>" +
      "</Relationships>"
  }

  private fun stylesXml(): String = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<styleSheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">
  <numFmts count="1">
    <numFmt numFmtId="164" formatCode="0.0%"/>
  </numFmts>
  <fonts count="9">
    <font><sz val="10"/><name val="Calibri"/><color rgb="FF1E293B"/></font>
    <font><b/><sz val="14"/><name val="Calibri"/><color rgb="FF0F5C5C"/></font>
    <font><b/><sz val="10"/><name val="Calibri"/><color rgb="FFFFFFFF"/></font>
    <font><b/><sz val="10"/><name val="Calibri"/><color rgb="FF166534"/></font>
    <font><b/><sz val="10"/><name val="Calibri"/><color rgb="FF9A3412"/></font>
    <font><b/><sz val="10"/><name val="Calibri"/><color rgb="FF991B1B"/></font>
    <font><b/><sz val="10"/><name val="Calibri"/><color rgb="FF1E40AF"/></font>
    <font><b/><sz val="10"/><name val="Calibri"/><color rgb="FF334155"/></font>
    <font><b/><sz val="10"/><name val="Calibri"/><color rgb="FF6B21A8"/></font>
  </fonts>
  <fills count="10">
    <fill><patternFill patternType="none"/></fill>
    <fill><patternFill patternType="gray125"/></fill>
    <fill><patternFill patternType="solid"><fgColor rgb="FF0F5C5C"/></patternFill></fill>
    <fill><patternFill patternType="solid"><fgColor rgb="FFDCFCE7"/></patternFill></fill>
    <fill><patternFill patternType="solid"><fgColor rgb="FFFFEDD5"/></patternFill></fill>
    <fill><patternFill patternType="solid"><fgColor rgb="FFFEE2E2"/></patternFill></fill>
    <fill><patternFill patternType="solid"><fgColor rgb="FFDBEAFE"/></patternFill></fill>
    <fill><patternFill patternType="solid"><fgColor rgb="FFE2E8F0"/></patternFill></fill>
    <fill><patternFill patternType="solid"><fgColor rgb="FFF3E8FF"/></patternFill></fill>
    <fill><patternFill patternType="solid"><fgColor rgb="FFF1F5F9"/></patternFill></fill>
  </fills>
  <borders count="2">
    <border><left/><right/><top/><bottom/><diagonal/></border>
    <border>
      <left style="thin"><color rgb="FFCBD5E1"/></left>
      <right style="thin"><color rgb="FFCBD5E1"/></right>
      <top style="thin"><color rgb="FFCBD5E1"/></top>
      <bottom style="thin"><color rgb="FFCBD5E1"/></bottom>
      <diagonal/>
    </border>
  </borders>
  <cellStyleXfs count="1"><xf numFmtId="0" fontId="0" fillId="0" borderId="0"/></cellStyleXfs>
  <cellXfs count="14">
    <xf numFmtId="0" fontId="0" fillId="0" borderId="0" xfId="0"/>
    <xf numFmtId="0" fontId="1" fillId="0" borderId="0" xfId="0" applyFont="1"/>
    <xf numFmtId="0" fontId="2" fillId="2" borderId="1" xfId="0" applyFont="1" applyFill="1" applyBorder="1" applyAlignment="1"><alignment horizontal="center" vertical="center" wrapText="1"/></xf>
    <xf numFmtId="0" fontId="0" fillId="0" borderId="1" xfId="0" applyBorder="1" applyAlignment="1"><alignment vertical="center" wrapText="1"/></xf>
    <xf numFmtId="0" fontId="0" fillId="0" borderId="1" xfId="0" applyBorder="1" applyAlignment="1"><alignment horizontal="center" vertical="center"/></xf>
    <xf numFmtId="0" fontId="3" fillId="3" borderId="1" xfId="0" applyFont="1" applyFill="1" applyBorder="1" applyAlignment="1"><alignment horizontal="center" vertical="center"/></xf>
    <xf numFmtId="0" fontId="4" fillId="4" borderId="1" xfId="0" applyFont="1" applyFill="1" applyBorder="1" applyAlignment="1"><alignment horizontal="center" vertical="center"/></xf>
    <xf numFmtId="0" fontId="5" fillId="5" borderId="1" xfId="0" applyFont="1" applyFill="1" applyBorder="1" applyAlignment="1"><alignment horizontal="center" vertical="center"/></xf>
    <xf numFmtId="0" fontId="6" fillId="6" borderId="1" xfId="0" applyFont="1" applyFill="1" applyBorder="1" applyAlignment="1"><alignment horizontal="center" vertical="center"/></xf>
    <xf numFmtId="0" fontId="7" fillId="7" borderId="1" xfId="0" applyFont="1" applyFill="1" applyBorder="1" applyAlignment="1"><alignment horizontal="center" vertical="center"/></xf>
    <xf numFmtId="0" fontId="8" fillId="8" borderId="1" xfId="0" applyFont="1" applyFill="1" applyBorder="1" applyAlignment="1"><alignment horizontal="center" vertical="center"/></xf>
    <xf numFmtId="164" fontId="0" fillId="0" borderId="1" xfId="0" applyNumberFormat="1" applyBorder="1" applyAlignment="1"><alignment horizontal="center" vertical="center"/></xf>
    <xf numFmtId="0" fontId="7" fillId="9" borderId="1" xfId="0" applyFont="1" applyFill="1" applyBorder="1" applyAlignment="1"><alignment horizontal="center" vertical="center"/></xf>
    <xf numFmtId="164" fontId="7" fillId="9" borderId="1" xfId="0" applyNumberFormat="1" applyFont="1" applyFill="1" applyBorder="1" applyAlignment="1"><alignment horizontal="center" vertical="center"/></xf>
  </cellXfs>
</styleSheet>"""
}

package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CompareArrows
import androidx.compose.material.icons.filled.FileDownload
import androidx.compose.material.icons.filled.PictureAsPdf
import androidx.compose.material.icons.filled.Print
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.domain.AttendanceCalculator
import com.example.domain.BehaviorClassification
import com.example.domain.DateUtils
import com.example.domain.GroupBreakdown
import com.example.domain.InstantSearch
import com.example.domain.ReportRange
import com.example.io.PdfReportRequest
import com.example.io.PdfReportScope
import com.example.io.PrintHelper
import com.example.ui.StudyPrepUiState
import com.example.ui.components.EmptyStatePanel
import com.example.ui.components.InstantSearchBar
import com.example.ui.components.StandingBadge
import com.example.ui.theme.AttendanceColors
import com.example.ui.theme.LocalIsDarkTheme
import java.util.Locale

@Composable
fun ReportsScreen(
  state: StudyPrepUiState,
  onExportExcel: (startDate: String, endDate: String) -> Unit,
  onExportPdf: ((PdfReportRequest) -> Unit)? = null,
  onSharePdf: ((PdfReportRequest) -> Unit)? = null,
  onOpenStudentProfile: (Long) -> Unit = {},
) {
  val strings = state.strings
  val context = LocalContext.current
  val dark = LocalIsDarkTheme.current

  var rangeMode by remember { mutableIntStateOf(2) } // 0=Daily, 1=Weekly, 2=Monthly, 3=Yearly, 4=Custom
  var customStart by remember { mutableStateOf(DateUtils.addDays(state.selectedDate, -30)) }
  var customEnd by remember { mutableStateOf(state.selectedDate) }
  var pdfScope by remember { mutableStateOf(PdfReportScope.SUMMARY) }
  var scopeClassFilter by remember(state.availableClasses) { mutableStateOf(state.availableClasses.firstOrNull().orEmpty()) }
  var scopeRoomFilter by remember(state.availableRooms) { mutableStateOf(state.availableRooms.firstOrNull().orEmpty()) }
  var compareDateA by remember(state.selectedDate) { mutableStateOf(state.selectedDate) }
  var compareDateB by remember(state.allDates, state.selectedDate) {
    mutableStateOf(state.allDates.lastOrNull { it != state.selectedDate } ?: DateUtils.addDays(state.selectedDate, -1))
  }
  var selectedStudentId by remember(state.activeStudents) { mutableStateOf(state.activeStudents.firstOrNull()?.id) }
  var studentQuery by remember { mutableStateOf("") }

  val (startDate, endDate, rangeLabel) = remember(rangeMode, state.selectedDate, customStart, customEnd) {
    when (rangeMode) {
      0 -> Triple(state.selectedDate, state.selectedDate, "${strings.daily}: ${state.selectedDate}")
      1 -> {
        val (s, e) = DateUtils.rangeFor(ReportRange.WEEKLY, state.selectedDate)
        Triple(s, e, "${strings.weekly}: $s – $e")
      }
      2 -> {
        val (s, e) = DateUtils.rangeFor(ReportRange.MONTHLY, state.selectedDate)
        Triple(s, e, "${strings.monthly}: ${DateUtils.monthKey(state.selectedDate)}")
      }
      3 -> {
        val (s, e) = DateUtils.rangeFor(ReportRange.YEARLY, state.selectedDate)
        Triple(s, e, "${strings.yearly}: ${s.take(4)}")
      }
      else -> {
        val s = if (DateUtils.isValidDate(customStart)) customStart else DateUtils.addDays(state.selectedDate, -30)
        val e = if (DateUtils.isValidDate(customEnd)) customEnd else state.selectedDate
        val ordered = if (s <= e) s to e else e to s
        Triple(ordered.first, ordered.second, "${strings.customRange}: ${ordered.first} – ${ordered.second}")
      }
    }
  }

  val currentPdfRequest = remember(pdfScope, startDate, endDate, scopeClassFilter, scopeRoomFilter, selectedStudentId) {
    PdfReportRequest(
      scope = pdfScope,
      startDate = startDate,
      endDate = endDate,
      filterValue = when (pdfScope) {
        PdfReportScope.CLASSROOM -> scopeClassFilter
        PdfReportScope.ROOM -> scopeRoomFilter
        else -> ""
      },
      studentId = if (pdfScope == PdfReportScope.STUDENT) selectedStudentId else null,
    )
  }

  val report = remember(startDate, endDate, rangeLabel, state.students, state.attendance) {
    AttendanceCalculator.calculateReportStats(rangeLabel, startDate, endDate, state.activeStudents, state.attendance)
  }

  val statsA = remember(compareDateA, state.students, state.attendance, state.settings) {
    AttendanceCalculator.calculateDashboardStats(compareDateA, state.activeStudents, state.attendance, state.settings)
  }
  val statsB = remember(compareDateB, state.students, state.attendance, state.settings) {
    AttendanceCalculator.calculateDashboardStats(compareDateB, state.activeStudents, state.attendance, state.settings)
  }

  LazyColumn(
    modifier = Modifier.fillMaxSize(),
    contentPadding = PaddingValues(16.dp),
    verticalArrangement = Arrangement.spacedBy(12.dp),
  ) {
    item {
      SingleChoiceSegmentedButtonRow(
        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
      ) {
        val opts = listOf(strings.daily, strings.weekly, strings.monthly, strings.yearly, strings.customRange)
        opts.forEachIndexed { idx, lbl ->
          SegmentedButton(
            selected = rangeMode == idx,
            onClick = { rangeMode = idx },
            shape = SegmentedButtonDefaults.itemShape(idx, opts.size),
            modifier = Modifier.testTag("reports_range_$idx"),
          ) {
            Text(lbl, maxLines = 1)
          }
        }
      }
    }

    if (rangeMode == 4) {
      item {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          OutlinedTextField(
            value = customStart,
            onValueChange = { customStart = it.take(10) },
            label = { Text("Start (YYYY-MM-DD)") },
            singleLine = true,
            isError = customStart.isNotBlank() && !DateUtils.isValidDate(customStart),
            modifier = Modifier.weight(1f).testTag("reports_custom_start"),
          )
          OutlinedTextField(
            value = customEnd,
            onValueChange = { customEnd = it.take(10) },
            label = { Text("End (YYYY-MM-DD)") },
            singleLine = true,
            isError = customEnd.isNotBlank() && !DateUtils.isValidDate(customEnd),
            modifier = Modifier.weight(1f).testTag("reports_custom_end"),
          )
        }
      }
    }

    // Report Scope Selector for PDF
    item {
      Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("Report Scope (PDF / Excel)", style = MaterialTheme.typography.labelLarge)
        Row(
          modifier = Modifier.horizontalScroll(rememberScrollState()),
          horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
          PdfReportScope.entries.forEach { scope ->
            FilterChip(
              selected = pdfScope == scope,
              onClick = { pdfScope = scope },
              label = { Text(scope.label, maxLines = 1) },
              modifier = Modifier.testTag("pdf_scope_${scope.name.lowercase()}"),
            )
          }
        }
        if (pdfScope == PdfReportScope.CLASSROOM && state.availableClasses.isNotEmpty()) {
          Row(
            modifier = Modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
          ) {
            state.availableClasses.forEach { cls ->
              FilterChip(
                selected = scopeClassFilter == cls,
                onClick = { scopeClassFilter = cls },
                label = { Text("${strings.gradeClass}: $cls") },
              )
            }
          }
        }
        if (pdfScope == PdfReportScope.ROOM && state.availableRooms.isNotEmpty()) {
          Row(
            modifier = Modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
          ) {
            state.availableRooms.forEach { rm ->
              FilterChip(
                selected = scopeRoomFilter == rm,
                onClick = { scopeRoomFilter = rm },
                label = { Text("${strings.room}: $rm") },
              )
            }
          }
        }
      }
    }

    item {
      Row(
        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        OutlinedButton(
          onClick = { onExportExcel(startDate, endDate) },
          modifier = Modifier.testTag("reports_export_excel"),
        ) {
          Icon(Icons.Default.FileDownload, contentDescription = null, modifier = Modifier.size(16.dp))
          Spacer(Modifier.width(4.dp))
          Text(strings.exportExcel)
        }
        if (onExportPdf != null) {
          OutlinedButton(
            onClick = { onExportPdf(currentPdfRequest) },
            modifier = Modifier.testTag("reports_export_pdf"),
          ) {
            Icon(Icons.Default.PictureAsPdf, contentDescription = null, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(4.dp))
            Text(strings.exportPdf)
          }
        }
        if (onSharePdf != null) {
          OutlinedButton(
            onClick = { onSharePdf(currentPdfRequest) },
            modifier = Modifier.testTag("reports_share_pdf"),
          ) {
            Icon(Icons.Default.Share, contentDescription = null, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(4.dp))
            Text("Share PDF")
          }
        }
        if (onExportPdf != null) {
          OutlinedButton(
            onClick = { onExportPdf(PdfReportRequest(PdfReportScope.BEHAVIOR, startDate, endDate)) },
            modifier = Modifier.testTag("reports_export_behavior_pdf"),
          ) {
            Icon(Icons.Default.PictureAsPdf, contentDescription = null, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(4.dp))
            Text("Behavior PDF")
          }
          OutlinedButton(
            onClick = { onExportPdf(PdfReportRequest(PdfReportScope.EDUCATOR_ACTIVITY, startDate, endDate)) },
            modifier = Modifier.testTag("reports_export_educator_pdf"),
          ) {
            Icon(Icons.Default.PictureAsPdf, contentDescription = null, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(4.dp))
            Text("Educators PDF")
          }
        }
        OutlinedButton(
          onClick = {
            val headers = listOf("Group", "Students", "Marked", "Present", "Late", "Absent", "Late Min", "Attendance %", "Absence %")
            val rows = report.byClassroom.map {
              listOf(
                it.label, "${it.studentCount}", "${it.markedPeriods}", "${it.presentPeriods}",
                "${it.latePeriods}", "${it.absentPeriods}", "${it.lateMinutes}m",
                String.format(Locale.US, "%.1f%%", it.attendancePercent),
                String.format(Locale.US, "%.1f%%", it.absencePercent),
              )
            }
            PrintHelper.printTable(
              context = context,
              jobTitle = "Study Prep Report — $rangeLabel",
              subtitle = "${state.settings.schoolName} • Marked: ${report.totalMarkedPeriods} • Attendance: ${String.format(Locale.US, "%.1f%%", report.attendancePercent)}",
              headers = headers,
              rows = rows,
            )
          },
          modifier = Modifier.testTag("reports_print_button"),
        ) {
          Icon(Icons.Default.Print, contentDescription = null, modifier = Modifier.size(16.dp))
          Spacer(Modifier.width(4.dp))
          Text(strings.printReport)
        }
      }
    }

    item {
      Text(
        "Privacy: Parent phone numbers are excluded from all Excel (.xlsx), PDF, and printed reports.",
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
    }

    // Overall Metrics Card
    item {
      Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
      ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
          Text(rangeLabel, style = MaterialTheme.typography.titleMedium)
          Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ReportMetricPill("Attendance", String.format(Locale.US, "%.1f%%", report.attendancePercent), AttendanceColors.present(dark).fg, Modifier.weight(1f))
            ReportMetricPill("Absence", String.format(Locale.US, "%.1f%%", report.absencePercent), AttendanceColors.absent(dark).fg, Modifier.weight(1f))
            ReportMetricPill("Late", "${report.latePeriods}x (${report.totalLateMinutes}m)", AttendanceColors.late(dark).fg, Modifier.weight(1f))
          }
          Text(
            "Marked periods: ${report.totalMarkedPeriods} • P:${report.presentPeriods} L:${report.latePeriods} A:${report.absentPeriods} E:${report.excusedPeriods} S:${report.sickPeriods} O:${report.leavePeriods}",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
      }
    }

    if (report.byClassroom.isEmpty()) {
      item {
        EmptyStatePanel(title = "No report data yet", hint = "Mark attendance on the Daily Sheet to generate statistics.")
      }
    } else {
      item {
        Text(strings.byClassroom, style = MaterialTheme.typography.titleMedium)
      }
      items(report.byClassroom, key = { "cls_${it.label}" }) { group ->
        BreakdownCard(group)
      }
      item {
        Text(strings.byRoom, style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 4.dp))
      }
      items(report.byRoom, key = { "room_${it.label}" }) { group ->
        BreakdownCard(group)
      }
    }

    // Compare Dates Section
    if (state.allDates.size >= 2) {
      item {
        Surface(
          shape = RoundedCornerShape(14.dp),
          color = MaterialTheme.colorScheme.surface,
          border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
        ) {
          Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
              Icon(Icons.Default.CompareArrows, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
              Text(strings.compareDates, style = MaterialTheme.typography.titleMedium)
            }
            Text("Date A:", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
              state.allDates.takeLast(12).forEach { d ->
                FilterChip(selected = compareDateA == d, onClick = { compareDateA = d }, label = { Text(DateUtils.formatShortDate(d)) })
              }
            }
            Text("Date B:", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
              state.allDates.takeLast(12).forEach { d ->
                FilterChip(selected = compareDateB == d, onClick = { compareDateB = d }, label = { Text(DateUtils.formatShortDate(d)) })
              }
            }
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
              Column(modifier = Modifier.weight(1f)) {
                Text(compareDateA, style = MaterialTheme.typography.labelLarge)
                Text("Rate: ${String.format(Locale.US, "%.1f%%", statsA.attendancePercent)}", style = MaterialTheme.typography.bodySmall)
                Text("P:${statsA.presentStudents} L:${statsA.lateStudents} A:${statsA.absentStudents}", style = MaterialTheme.typography.bodySmall)
                Text("Late Min: ${statsA.totalLateMinutes}m", style = MaterialTheme.typography.bodySmall)
              }
              Column(modifier = Modifier.weight(1f)) {
                Text(compareDateB, style = MaterialTheme.typography.labelLarge)
                Text("Rate: ${String.format(Locale.US, "%.1f%%", statsB.attendancePercent)}", style = MaterialTheme.typography.bodySmall)
                Text("P:${statsB.presentStudents} L:${statsB.lateStudents} A:${statsB.absentStudents}", style = MaterialTheme.typography.bodySmall)
                Text("Late Min: ${statsB.totalLateMinutes}m", style = MaterialTheme.typography.bodySmall)
              }
            }
          }
        }
      }
    }

    // Individual Student History Lookup
    if (state.activeStudents.isNotEmpty()) {
      item {
        val matchingStudents = remember(state.activeStudents, studentQuery) {
          state.activeStudents.filter { InstantSearch.matchesStudent(it, studentQuery) }
        }
        val selectedStudent = matchingStudents.firstOrNull { it.id == selectedStudentId }
          ?: matchingStudents.firstOrNull()
          ?: state.activeStudents.first()
        val summary = AttendanceCalculator.calculateStudentSummary(
          selectedStudent,
          state.attendance.filter { it.studentId == selectedStudent.id },
          state.settings,
        )
        val beh = state.behaviorRecords.filter { !it.isVoided && it.studentId == selectedStudent.id }
        val posBeh = beh.count { it.classification == BehaviorClassification.POSITIVE.name }
        val negBeh = beh.count { it.classification == BehaviorClassification.NEGATIVE.name }
        Surface(
          shape = RoundedCornerShape(14.dp),
          color = MaterialTheme.colorScheme.surface,
          border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
        ) {
          Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
              Text("Individual Student Summary", style = MaterialTheme.typography.titleMedium)
              OutlinedButton(onClick = { onOpenStudentProfile(selectedStudent.id) }) {
                Text("Open Profile")
              }
            }
            InstantSearchBar(
              query = studentQuery,
              onQueryChange = { studentQuery = it },
              placeholder = "Search student by name, Cyrillic, Latin, or ID...",
              testTag = "reports_student_search",
            )
            Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
              matchingStudents.take(25).forEach { st ->
                FilterChip(
                  selected = st.id == selectedStudent.id,
                  onClick = { selectedStudentId = st.id },
                  label = { Text(st.fullName, maxLines = 1) },
                )
              }
            }
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
              Column(modifier = Modifier.weight(1f)) {
                Text("${selectedStudent.fullName} (${selectedStudent.studentCode})", style = MaterialTheme.typography.titleSmall)
                Text(
                  "P:${summary.presentPeriods} L:${summary.latePeriods} (${summary.totalLateMinutes}m) A:${summary.absentPeriods} • Beh +$posBeh/-$negBeh",
                  style = MaterialTheme.typography.bodySmall,
                  color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                  "Attendance: ${String.format(Locale.US, "%.1f%%", summary.attendancePercent)}",
                  style = MaterialTheme.typography.labelLarge,
                  color = MaterialTheme.colorScheme.primary,
                )
              }
              StandingBadge(summary.standing, strings)
            }
          }
        }
      }
    }
  }
}

@Composable
private fun ReportMetricPill(
  label: String,
  value: String,
  color: androidx.compose.ui.graphics.Color,
  modifier: Modifier = Modifier,
) {
  Surface(
    modifier = modifier,
    shape = RoundedCornerShape(10.dp),
    color = MaterialTheme.colorScheme.surfaceVariant,
  ) {
    Column(modifier = Modifier.padding(10.dp)) {
      Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
      Text(value, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = color, maxLines = 1)
    }
  }
}

@Composable
private fun BreakdownCard(group: GroupBreakdown) {
  Surface(
    shape = RoundedCornerShape(12.dp),
    color = MaterialTheme.colorScheme.surface,
    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
    modifier = Modifier.fillMaxWidth(),
  ) {
    Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
      Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text("${group.label} (${group.studentCount})", style = MaterialTheme.typography.titleSmall)
        Text(
          String.format(Locale.US, "%.1f%%", group.attendancePercent),
          style = MaterialTheme.typography.titleSmall,
          fontWeight = FontWeight.Bold,
          color = MaterialTheme.colorScheme.primary,
        )
      }
      LinearProgressIndicator(
        progress = { (group.attendancePercent / 100.0).toFloat().coerceIn(0f, 1f) },
        modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp)),
      )
      Text(
        "Marked: ${group.markedPeriods} • P:${group.presentPeriods} L:${group.latePeriods} (${group.lateMinutes}m) A:${group.absentPeriods} • Absence: ${String.format(Locale.US, "%.1f%%", group.absencePercent)}",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
    }
  }
}

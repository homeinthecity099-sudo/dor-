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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.FileDownload
import androidx.compose.material.icons.filled.Print
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.domain.AttendanceCalculator
import com.example.domain.AttendanceStatus
import com.example.domain.StringsI18n
import com.example.io.PrintHelper
import com.example.ui.StudyPrepUiState
import com.example.ui.components.EmptyStatePanel
import com.example.ui.components.StatusCodeBadge
import com.example.ui.components.paletteForStatus

@Composable
fun SeparatedListsScreen(
  state: StudyPrepUiState,
  onExportCsv: (defaultFileName: String, headers: List<String>, rows: List<List<String>>) -> Unit,
  onMessage: (String) -> Unit,
) {
  val strings = state.strings
  val context = LocalContext.current
  val clipboard = LocalClipboardManager.current

  var selectedStatus by remember { mutableStateOf(AttendanceStatus.ABSENT) }
  var filterTodayOnly by remember { mutableStateOf(true) }

  val items = remember(selectedStatus, state.students, state.attendance, filterTodayOnly, state.selectedDate) {
    AttendanceCalculator.buildSeparatedList(
      status = selectedStatus,
      students = state.students,
      records = state.attendance,
      dateFilter = if (filterTodayOnly) state.selectedDate else null,
    )
  }

  val statusTabs = listOf(
    AttendanceStatus.ABSENT,
    AttendanceStatus.LATE,
    AttendanceStatus.PRESENT,
    AttendanceStatus.EXCUSED,
    AttendanceStatus.SICK,
    AttendanceStatus.LEAVE,
  )

  fun buildTableData(): Pair<List<String>, List<List<String>>> {
    val headers = if (selectedStatus == AttendanceStatus.LATE) {
      listOf("Name", "Class", "Room", "Date", "Shift", "Period", "Late Min", "Total Late", "Reason", "Notes")
    } else {
      listOf("Name", "Class", "Room", "Date", "Shift", "Period", "Reason", "Notes")
    }
    val rows = items.map { item ->
      if (selectedStatus == AttendanceStatus.LATE) {
        listOf(
          item.student.fullName,
          item.student.gradeClass,
          item.student.room,
          item.date,
          "S${item.shift}",
          "Соати ${item.period}",
          "${item.lateMinutes}m",
          "${item.totalLateCountForStudent}x (${item.totalLateMinutesForStudent}m)",
          item.reason,
          item.notes,
        )
      } else {
        listOf(
          item.student.fullName,
          item.student.gradeClass,
          item.student.room,
          item.date,
          "S${item.shift}",
          "Соати ${item.period}",
          item.reason,
          item.notes,
        )
      }
    }
    return headers to rows
  }

  LazyColumn(
    modifier = Modifier.fillMaxSize(),
    contentPadding = PaddingValues(16.dp),
    verticalArrangement = Arrangement.spacedBy(10.dp),
  ) {
    item {
      Row(
        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
      ) {
        statusTabs.forEach { st ->
          val palette = paletteForStatus(st)
          FilterChip(
            selected = selectedStatus == st,
            onClick = { selectedStatus = st },
            label = { Text("${st.code} ${StringsI18n.statusLabel(st, strings)}") },
            colors = androidx.compose.material3.FilterChipDefaults.filterChipColors(
              selectedContainerColor = palette.bg,
              selectedLabelColor = palette.fg,
            ),
          )
        }
      }
    }

    item {
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        FilterChip(
          selected = filterTodayOnly,
          onClick = { filterTodayOnly = true },
          label = { Text(state.selectedDate) },
        )
        FilterChip(
          selected = !filterTodayOnly,
          onClick = { filterTodayOnly = false },
          label = { Text("All Dates") },
        )
        Spacer(Modifier.weight(1f))
        Text("${items.size} record(s)", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
      }
    }

    item {
      Row(
        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        OutlinedButton(
          onClick = {
            val (headers, rows) = buildTableData()
            val text = buildString {
              appendLine("${StringsI18n.statusLabel(selectedStatus, strings)} (${if (filterTodayOnly) state.selectedDate else "All Dates"})")
              appendLine(headers.joinToString(" | "))
              rows.forEach { appendLine(it.joinToString(" | ")) }
            }
            clipboard.setText(AnnotatedString(text))
            onMessage("List copied to clipboard.")
          },
          enabled = items.isNotEmpty(),
        ) {
          Icon(Icons.Default.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
          Spacer(Modifier.width(4.dp))
          Text(strings.copyList)
        }
        OutlinedButton(
          onClick = {
            val (headers, rows) = buildTableData()
            val scope = if (filterTodayOnly) state.selectedDate else "all"
            onExportCsv("study_prep_${selectedStatus.name.lowercase()}_$scope.csv", headers, rows)
          },
          enabled = items.isNotEmpty(),
        ) {
          Icon(Icons.Default.FileDownload, contentDescription = null, modifier = Modifier.size(16.dp))
          Spacer(Modifier.width(4.dp))
          Text(strings.exportList)
        }
        OutlinedButton(
          onClick = {
            val (headers, rows) = buildTableData()
            PrintHelper.printTable(
              context = context,
              jobTitle = "${StringsI18n.statusLabel(selectedStatus, strings)} — Study Prep",
              subtitle = "${state.settings.schoolName} • ${if (filterTodayOnly) state.selectedDate else "All Dates"} • ${items.size} record(s)",
              headers = headers,
              rows = rows,
            )
          },
          enabled = items.isNotEmpty(),
        ) {
          Icon(Icons.Default.Print, contentDescription = null, modifier = Modifier.size(16.dp))
          Spacer(Modifier.width(4.dp))
          Text(strings.printList)
        }
      }
    }

    if (items.isEmpty()) {
      item {
        EmptyStatePanel(
          title = "No ${StringsI18n.statusLabel(selectedStatus, strings).lowercase()} records",
          hint = if (filterTodayOnly) "Try switching to 'All Dates' to see previous records." else "Records appear here automatically when marked on the Daily Sheet.",
        )
      }
    } else {
      items(items) { item ->
        Surface(
          shape = RoundedCornerShape(12.dp),
          color = MaterialTheme.colorScheme.surface,
          border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
          modifier = Modifier.fillMaxWidth(),
        ) {
          Row(
            modifier = Modifier.padding(12.dp),
            verticalAlignment = Alignment.Top,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
          ) {
            StatusCodeBadge(item.status)
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
              Text(item.student.fullName, style = MaterialTheme.typography.titleSmall)
              Text(
                "${item.student.gradeClass.ifBlank { "-" }} • Room ${item.student.room.ifBlank { "-" }} • ${item.date} • S${item.shift} • Соати ${item.period}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
              )
              if (item.status == AttendanceStatus.LATE) {
                Text(
                  "This entry: ${item.lateMinutes}m late • Total: ${item.totalLateCountForStudent}x / ${item.totalLateMinutesForStudent}m",
                  style = MaterialTheme.typography.labelMedium,
                  fontWeight = FontWeight.SemiBold,
                  color = paletteForStatus(AttendanceStatus.LATE).fg,
                )
              }
              if (item.reason.isNotBlank()) {
                Text("${strings.reason}: ${item.reason}", style = MaterialTheme.typography.bodySmall)
              }
              if (item.notes.isNotBlank()) {
                Text("${strings.notes}: ${item.notes}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
              }
            }
          }
        }
      }
    }
  }
}

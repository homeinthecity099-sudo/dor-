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
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.ChevronLeft
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.domain.AttendanceCalculator
import com.example.domain.AttendanceStatus
import com.example.domain.DateUtils
import com.example.domain.StringsI18n
import com.example.ui.StudyPrepUiState
import com.example.ui.components.CalendarPickerDialog
import com.example.ui.components.EmptyStatePanel
import com.example.ui.components.StatusCodeBadge
import com.example.ui.components.paletteForStatus
import kotlinx.coroutines.delay

/**
 * Complete Admin Dormitory Overview showing the full names of ALL absent, late, sick,
 * excused, present, leave, AND unmarked students across the entire dormitory, with
 * filtering by date, class, room, teacher, and status plus automatic live refresh.
 */
@Composable
fun AdminOverviewScreen(
  state: StudyPrepUiState,
  onSelectDate: (String) -> Unit,
  onSyncNow: () -> Unit,
) {
  val strings = state.strings
  if (state.session != null && (!state.session.isActive || state.session.role != com.example.cloud.UserRole.ADMIN)) {
    Column(modifier = Modifier.fillMaxSize().padding(16.dp)) {
      EmptyStatePanel(
        title = if (!state.session.isActive) "Pending Admin approval" else "Admin access required",
        hint = if (!state.session.isActive) {
          "Your account must be approved by an Admin before you can view cloud attendance data."
        } else {
          "The full dormitory overview is restricted to active Admin accounts. Use Daily Sheet for your assigned students."
        },
      )
    }
    return
  }

  var searchQuery by remember { mutableStateOf("") }
  var filterStatus by remember { mutableStateOf<AttendanceStatus?>(null) }
  var filterClass by remember { mutableStateOf<String?>(null) }
  var filterRoom by remember { mutableStateOf<String?>(null) }
  var filterTeacher by remember { mutableStateOf<String?>(null) }
  var filterShift by remember { mutableStateOf<Int?>(null) }
  var filterPeriod by remember { mutableStateOf<Int?>(null) }
  var showCalendar by remember { mutableStateOf(false) }

  // Automatically poll Supabase every 25s while Admin is viewing this screen online
  LaunchedEffect(state.session?.userId, state.session?.isActive, state.health.isOnline) {
    if (state.session != null && state.session.isActive && state.health.isOnline) {
      while (true) {
        delay(25_000L)
        onSyncNow()
      }
    }
  }

  val allRows = remember(state.selectedDate, state.allStudentsUnscoped, state.attendance, filterShift, filterPeriod) {
    AttendanceCalculator.buildAdminOverviewRows(
      date = state.selectedDate,
      activeStudents = state.allStudentsUnscoped.filter { !it.isArchived },
      allRecords = state.attendance,
      shiftFilter = filterShift,
      periodFilter = filterPeriod,
    )
  }

  val availableTeachers = remember(allRows) {
    allRows.mapNotNull { it.teacherName.trim().takeIf(String::isNotEmpty) }.distinct().sorted()
  }

  val filteredRows = remember(allRows, searchQuery, filterStatus, filterClass, filterRoom, filterTeacher) {
    val q = searchQuery.trim().lowercase()
    allRows.filter { row ->
      val matchQ = q.isEmpty() ||
        row.student.fullName.lowercase().contains(q) ||
        row.student.gradeClass.lowercase().contains(q) ||
        row.student.room.lowercase().contains(q) ||
        row.teacherName.lowercase().contains(q) ||
        row.reason.lowercase().contains(q)
      val matchStatus = filterStatus == null || row.status == filterStatus
      val matchClass = filterClass == null || row.student.gradeClass == filterClass
      val matchRoom = filterRoom == null || row.student.room == filterRoom
      val matchTeacher = filterTeacher == null || row.teacherName == filterTeacher
      matchQ && matchStatus && matchClass && matchRoom && matchTeacher
    }
  }

  val counts = remember(allRows) {
    AttendanceStatus.entries.associateWith { st -> allRows.count { it.status == st } }
  }

  LazyColumn(
    modifier = Modifier.fillMaxSize(),
    contentPadding = PaddingValues(16.dp),
    verticalArrangement = Arrangement.spacedBy(10.dp),
  ) {
    // Header Date + Auto-Sync Controls
    item {
      Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
      ) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
          Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
          ) {
            IconButton(onClick = { onSelectDate(DateUtils.addDays(state.selectedDate, -1)) }) {
              Icon(Icons.Default.ChevronLeft, contentDescription = "Previous date")
            }
            OutlinedButton(
              onClick = { showCalendar = true },
              modifier = Modifier.weight(1f),
            ) {
              Icon(Icons.Default.CalendarMonth, contentDescription = null, modifier = Modifier.size(18.dp))
              Spacer(Modifier.width(6.dp))
              Text(state.selectedDate)
            }
            IconButton(onClick = { onSelectDate(DateUtils.addDays(state.selectedDate, 1)) }) {
              Icon(Icons.Default.ChevronRight, contentDescription = "Next date")
            }
          }

          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
          ) {
            Text(
              "Last sync: ${DateUtils.formatDisplayTime(state.health.lastSyncedAt)} • ${filteredRows.size} shown",
              style = MaterialTheme.typography.labelMedium,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Button(
              onClick = onSyncNow,
              enabled = !state.health.isSyncing,
              modifier = Modifier.testTag("admin_overview_sync_button"),
            ) {
              if (state.health.isSyncing) {
                CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp, color = MaterialTheme.colorScheme.onPrimary)
              } else {
                Icon(Icons.Default.Sync, contentDescription = null, modifier = Modifier.size(16.dp))
              }
              Spacer(Modifier.width(4.dp))
              Text("Refresh")
            }
          }
        }
      }
    }

    // Status Filter Summary Chips (includes ALL statuses + Unmarked)
    item {
      Row(
        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
      ) {
        FilterChip(
          selected = filterStatus == null,
          onClick = { filterStatus = null },
          label = { Text("${strings.all} (${allRows.size})") },
        )
        listOf(
          AttendanceStatus.ABSENT,
          AttendanceStatus.LATE,
          AttendanceStatus.SICK,
          AttendanceStatus.EXCUSED,
          AttendanceStatus.LEAVE,
          AttendanceStatus.UNMARKED,
          AttendanceStatus.PRESENT,
        ).forEach { st ->
          val palette = paletteForStatus(st)
          FilterChip(
            selected = filterStatus == st,
            onClick = { filterStatus = if (filterStatus == st) null else st },
            label = { Text("${StringsI18n.statusLabel(st, strings)} (${counts[st] ?: 0})") },
            colors = androidx.compose.material3.FilterChipDefaults.filterChipColors(
              selectedContainerColor = palette.bg,
              selectedLabelColor = palette.fg,
            ),
          )
        }
      }
    }

    // Search + Class / Room / Teacher Filter Chips
    item {
      Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        OutlinedTextField(
          value = searchQuery,
          onValueChange = { searchQuery = it },
          placeholder = { Text("Search name, class, room, teacher, reason...") },
          leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
          singleLine = true,
          modifier = Modifier.fillMaxWidth(),
        )
        if (state.availableClasses.isNotEmpty() || state.availableRooms.isNotEmpty() || availableTeachers.isNotEmpty()) {
          Row(
            modifier = Modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
          ) {
            state.availableClasses.forEach { cls ->
              FilterChip(
                selected = filterClass == cls,
                onClick = { filterClass = if (filterClass == cls) null else cls },
                label = { Text("${strings.gradeClass}: $cls") },
              )
            }
            state.availableRooms.forEach { rm ->
              FilterChip(
                selected = filterRoom == rm,
                onClick = { filterRoom = if (filterRoom == rm) null else rm },
                label = { Text("${strings.room}: $rm") },
              )
            }
            availableTeachers.forEach { tName ->
              FilterChip(
                selected = filterTeacher == tName,
                onClick = { filterTeacher = if (filterTeacher == tName) null else tName },
                label = { Text("Teacher: $tName") },
              )
            }
          }
        }
      }
    }

    // Shift & Period Filter Chips
    item {
      Row(
        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
      ) {
        FilterChip(
          selected = filterShift == null,
          onClick = { filterShift = null },
          label = { Text("All Shifts") },
        )
        listOf(1, 2).forEach { sh ->
          FilterChip(
            selected = filterShift == sh,
            onClick = { filterShift = if (filterShift == sh) null else sh },
            label = { Text("Shift $sh") },
          )
        }
        FilterChip(
          selected = filterPeriod == null,
          onClick = { filterPeriod = null },
          label = { Text("All Periods") },
        )
        listOf(1, 2, 3).forEach { pr ->
          FilterChip(
            selected = filterPeriod == pr,
            onClick = { filterPeriod = if (filterPeriod == pr) null else pr },
            label = { Text("Соати $pr") },
          )
        }
      }
    }

    if (filteredRows.isEmpty()) {
      item {
        EmptyStatePanel(
          title = "No attendance records match",
          hint = "Adjust date/status/class/room/teacher filters or tap Refresh to pull synced teacher records.",
        )
      }
    } else {
      items(filteredRows, key = { "${it.student.id}_${it.shift}_${it.period}" }) { row ->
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
            StatusCodeBadge(row.status)
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
              Text(row.student.fullName, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
              Text(
                "${strings.gradeClass}: ${row.student.gradeClass.ifBlank { "-" }} • ${strings.room}: ${row.student.room.ifBlank { "-" }} • ${row.date} • S${row.shift} • Соати ${row.period}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
              )
              if (row.status == AttendanceStatus.LATE && row.lateMinutes > 0) {
                Text(
                  "Late: ${row.lateMinutes} minutes",
                  style = MaterialTheme.typography.labelMedium,
                  color = paletteForStatus(AttendanceStatus.LATE).fg,
                  fontWeight = FontWeight.SemiBold,
                )
              }
              if (row.reason.isNotBlank()) {
                Text("${strings.reason}: ${row.reason}", style = MaterialTheme.typography.bodySmall)
              }
              if (row.notes.isNotBlank()) {
                Text("${strings.notes}: ${row.notes}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
              }
              Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
              ) {
                Icon(
                  Icons.Default.Person,
                  contentDescription = null,
                  tint = MaterialTheme.colorScheme.primary,
                  modifier = Modifier.size(14.dp),
                )
                Text(
                  text = if (row.teacherName.isNotBlank()) "Recorded by: ${row.teacherName}" else "Not yet marked",
                  style = MaterialTheme.typography.labelSmall,
                  color = MaterialTheme.colorScheme.primary,
                )
              }
            }
          }
        }
      }
    }
  }

  if (showCalendar) {
    CalendarPickerDialog(
      selectedDate = state.selectedDate,
      markedDates = state.attendance.map { it.date }.toSet(),
      onDismiss = { showCalendar = false },
      onSelectDate = { d ->
        onSelectDate(d)
        showCalendar = false
      },
    )
  }
}

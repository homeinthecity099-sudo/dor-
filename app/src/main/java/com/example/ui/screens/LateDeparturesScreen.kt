package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.CloudDone
import androidx.compose.material.icons.filled.CloudUpload
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.WbSunny
import androidx.compose.material.icons.filled.WbTwilight
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.DepartureRecordEntity
import com.example.data.StudentEntity
import com.example.data.SyncStates
import com.example.domain.DateUtils
import com.example.domain.DepartureScheduleCalculator
import com.example.domain.DepartureSession
import com.example.domain.InstantSearch
import com.example.ui.StudyPrepUiState
import com.example.ui.components.InstantSearchBar
import com.example.ui.theme.DormColors
import kotlinx.coroutines.delay

/**
 * Dedicated screen: Late Students — Дермондагон.
 * Educators manually record ONLY students who leave late for Morning or Evening departure.
 * Unrecorded students are NEVER automatically marked late.
 * Color scale: 1–5m Yellow, 6–15m Orange, 16+m Red.
 * Live clock runs in Asia/Dushanbe timezone.
 */
@Composable
fun LateDeparturesScreen(
  state: StudyPrepUiState,
  onSelectDate: (String) -> Unit,
  onRecordDeparture: (
    student: StudentEntity,
    date: String,
    session: DepartureSession,
    actualTime: String,
    reason: String,
    notes: String,
    existingId: Long,
    finalizeNow: Boolean,
  ) -> Unit,
  onFinalizeDeparture: (DepartureRecordEntity) -> Unit,
  onDeleteDeparture: (DepartureRecordEntity) -> Unit,
  onOpenStudentProfile: (Long) -> Unit = {},
) {
  val isDark = isSystemInDarkTheme()
  val isAdmin = state.session?.role?.name == "ADMIN" || state.session == null
  var selectedSession by remember { mutableStateOf(DepartureSession.MORNING) }
  var historyTab by remember { mutableIntStateOf(0) } // 0=Today, 1=Weekly, 2=Monthly
  var searchQuery by remember { mutableStateOf("") }
  var filterClass by remember { mutableStateOf("") }
  var filterRoom by remember { mutableStateOf("") }
  var filterGroup by remember { mutableStateOf("") }
  var showRecordDialog by remember { mutableStateOf(false) }
  var editingRecord by remember { mutableStateOf<DepartureRecordEntity?>(null) }
  var showDateDialog by remember { mutableStateOf(false) }
  var liveClock by remember { mutableStateOf(DateUtils.currentHhMmSsDushanbe()) }

  LaunchedEffect(Unit) {
    while (true) {
      liveClock = DateUtils.currentHhMmSsDushanbe()
      delay(1000L)
    }
  }

  val studentsById = remember(state.allStudentsUnscoped) {
    state.allStudentsUnscoped.associateBy { it.id }
  }
  val scheduledTime = remember(state.departureSchedules, state.selectedDate, selectedSession) {
    DepartureScheduleCalculator.findScheduledTime(state.departureSchedules, state.selectedDate, selectedSession)
  }
  val isSessionEnabled = remember(state.departureSchedules, state.selectedDate, selectedSession) {
    DepartureScheduleCalculator.isSessionEnabled(state.departureSchedules, state.selectedDate, selectedSession)
  }

  val weekStart = remember(state.selectedDate) { DateUtils.startOfWeek(state.selectedDate) }
  val weekEnd = remember(weekStart) { DateUtils.addDays(weekStart, 6) }
  val monthStart = remember(state.selectedDate) { DateUtils.startOfMonth(state.selectedDate) }
  val monthEnd = remember(state.selectedDate) { DateUtils.endOfMonth(state.selectedDate) }

  val filteredRecords = remember(
    state.departureRecords,
    state.selectedDate,
    selectedSession,
    historyTab,
    searchQuery,
    filterClass,
    filterRoom,
    filterGroup,
    studentsById,
    weekStart,
    weekEnd,
    monthStart,
    monthEnd,
  ) {
    state.departureRecords.filter { rec ->
      val inRange = when (historyTab) {
        0 -> rec.date == state.selectedDate && rec.session == selectedSession.code
        1 -> rec.date in weekStart..weekEnd && rec.session == selectedSession.code
        else -> rec.date in monthStart..monthEnd && rec.session == selectedSession.code
      }
      if (!inRange) return@filter false
      val student = studentsById[rec.studentId] ?: return@filter false
      if (filterClass.isNotBlank() && student.gradeClass != filterClass) return@filter false
      if (filterRoom.isNotBlank() && student.room != filterRoom) return@filter false
      if (filterGroup.isNotBlank() && student.groupName != filterGroup) return@filter false
      if (searchQuery.isNotBlank() && !InstantSearch.matchesQuery(
          searchQuery,
          student.fullName,
          student.studentCode,
          student.gradeClass,
          student.groupName,
          student.room,
          rec.reason,
          rec.recordedByName,
        )
      ) {
        return@filter false
      }
      true
    }
  }

  val totalLateCount = filteredRecords.count { it.lateMinutes > 0 }
  val totalLateMinutes = filteredRecords.sumOf { it.lateMinutes }
  val periodLabel = when (historyTab) {
    0 -> state.selectedDate
    1 -> "$weekStart – $weekEnd"
    else -> "$monthStart – $monthEnd"
  }

  LazyColumn(
    modifier = Modifier
      .fillMaxSize()
      .testTag("late_departures_screen"),
    contentPadding = PaddingValues(16.dp),
    verticalArrangement = Arrangement.spacedBy(12.dp),
  ) {
    // Live Asia/Dushanbe Header Card
    item {
      Card(
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
        modifier = Modifier.fillMaxWidth(),
      ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
          Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
          ) {
            Column(modifier = Modifier.weight(1f)) {
              Text(
                text = state.strings.lateStudentsLabel,
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onPrimaryContainer,
              )
              Text(
                text = "Asia/Dushanbe • $liveClock",
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.primary,
                fontWeight = FontWeight.SemiBold,
              )
            }
            OutlinedButton(
              onClick = { showDateDialog = true },
              modifier = Modifier
                .heightIn(min = 48.dp)
                .testTag("late_date_picker_button"),
            ) {
              Icon(Icons.Filled.CalendarMonth, contentDescription = null, modifier = Modifier.size(18.dp))
              Spacer(Modifier.width(4.dp))
              Text(DateUtils.formatShortDate(state.selectedDate))
            }
          }

          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
          ) {
            Surface(
              shape = RoundedCornerShape(12.dp),
              color = MaterialTheme.colorScheme.surface.copy(alpha = 0.85f),
              modifier = Modifier.weight(1f),
            ) {
              Column(modifier = Modifier.padding(12.dp)) {
                Text("Scheduled Time", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(
                  text = if (isSessionEnabled) scheduledTime else "Off / Disabled",
                  style = MaterialTheme.typography.titleMedium,
                  fontWeight = FontWeight.Bold,
                  color = if (isSessionEnabled) MaterialTheme.colorScheme.onSurface else DormColors.negativeRed,
                )
              }
            }
            Surface(
              shape = RoundedCornerShape(12.dp),
              color = MaterialTheme.colorScheme.surface.copy(alpha = 0.85f),
              modifier = Modifier.weight(1f),
            ) {
              Column(modifier = Modifier.padding(12.dp)) {
                Text("Late ($periodLabel)", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                  text = "$totalLateCount • ${totalLateMinutes} min",
                  style = MaterialTheme.typography.titleMedium,
                  fontWeight = FontWeight.Bold,
                  color = if (totalLateCount > 0) DormColors.lateOrangeFg else DormColors.positiveGreen,
                )
              }
            }
          }

          if (!isSessionEnabled) {
            Row(
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
              Icon(Icons.Filled.Info, contentDescription = null, tint = DormColors.lateOrangeFg, modifier = Modifier.size(16.dp))
              Text(
                "This departure session is marked disabled by Admin schedule.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onPrimaryContainer,
              )
            }
          }
        }
      }
    }

    // Large Add Late Student Button
    item {
      Button(
        onClick = {
          editingRecord = null
          showRecordDialog = true
        },
        modifier = Modifier
          .fillMaxWidth()
          .heightIn(min = 56.dp)
          .testTag("add_late_student_button"),
        shape = RoundedCornerShape(16.dp),
        colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary),
      ) {
        Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(22.dp))
        Spacer(Modifier.width(8.dp))
        Text(
          text = state.strings.addLateStudentLabel,
          style = MaterialTheme.typography.titleMedium,
          fontWeight = FontWeight.Bold,
        )
      }
    }

    // Morning / Evening selector
    item {
      SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
        SegmentedButton(
          selected = selectedSession == DepartureSession.MORNING,
          onClick = { selectedSession = DepartureSession.MORNING },
          shape = SegmentedButtonDefaults.itemShape(0, 2),
          icon = { Icon(Icons.Filled.WbSunny, contentDescription = null, modifier = Modifier.size(18.dp)) },
          modifier = Modifier.testTag("departure_session_morning"),
        ) {
          Text(state.strings.morningDeparture)
        }
        SegmentedButton(
          selected = selectedSession == DepartureSession.EVENING,
          onClick = { selectedSession = DepartureSession.EVENING },
          shape = SegmentedButtonDefaults.itemShape(1, 2),
          icon = { Icon(Icons.Filled.WbTwilight, contentDescription = null, modifier = Modifier.size(18.dp)) },
          modifier = Modifier.testTag("departure_session_evening"),
        ) {
          Text(state.strings.eveningDeparture)
        }
      }
    }

    // Today / Weekly / Monthly History Tabs
    item {
      SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
        val tabs = listOf("Today", "Weekly", "Monthly")
        tabs.forEachIndexed { idx, label ->
          SegmentedButton(
            selected = historyTab == idx,
            onClick = { historyTab = idx },
            shape = SegmentedButtonDefaults.itemShape(idx, tabs.size),
            modifier = Modifier.testTag("late_history_tab_$idx"),
          ) {
            Text(label)
          }
        }
      }
    }

    // Instant Search + Quick Filters
    item {
      Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        InstantSearchBar(
          query = searchQuery,
          onQueryChange = { searchQuery = it },
          placeholder = "Search student name, ID, class, group, room…",
          testTag = "late_search_input",
        )
        Row(
          modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
          horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          FilterChip(
            selected = filterClass.isEmpty() && filterRoom.isEmpty() && filterGroup.isEmpty(),
            onClick = { filterClass = ""; filterRoom = ""; filterGroup = "" },
            label = { Text(state.strings.all) },
          )
          state.availableClasses.take(6).forEach { cls ->
            FilterChip(
              selected = filterClass == cls,
              onClick = { filterClass = if (filterClass == cls) "" else cls },
              label = { Text(cls) },
            )
          }
          state.availableRooms.take(6).forEach { rm ->
            FilterChip(
              selected = filterRoom == rm,
              onClick = { filterRoom = if (filterRoom == rm) "" else rm },
              label = { Text("Rm $rm") },
            )
          }
        }
      }
    }

    // Color scale legend
    item {
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        SeverityLegendPill("1–5m", 3, isDark)
        SeverityLegendPill("6–15m", 10, isDark)
        SeverityLegendPill("16+m", 20, isDark)
        Spacer(Modifier.weight(1f))
        Text(
          "Only late recorded",
          style = MaterialTheme.typography.labelSmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }
    }

    if (filteredRecords.isEmpty()) {
      item {
        Surface(
          shape = RoundedCornerShape(16.dp),
          color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
          modifier = Modifier.fillMaxWidth(),
        ) {
          Column(
            modifier = Modifier.padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(6.dp),
          ) {
            Icon(Icons.Filled.CheckCircle, contentDescription = null, tint = DormColors.positiveGreen, modifier = Modifier.size(36.dp))
            Text(
              "No late departures recorded for $periodLabel.",
              style = MaterialTheme.typography.titleSmall,
              fontWeight = FontWeight.SemiBold,
            )
            Text(
              "Tap 'Add Late Student' above only when a student leaves late. Unrecorded students remain on time.",
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }
        }
      }
    } else {
      items(filteredRecords, key = { it.id }) { rec ->
        val student = studentsById[rec.studentId] ?: return@items
        val sev = DormColors.lateSeverityPalette(rec.lateMinutes, isDark)
        Card(
          shape = RoundedCornerShape(16.dp),
          colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
          border = BorderStroke(1.dp, sev.border.copy(alpha = 0.7f)),
          modifier = Modifier
            .fillMaxWidth()
            .clickable { onOpenStudentProfile(student.id) }
            .testTag("departure_row_${rec.id}"),
        ) {
          Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(
              modifier = Modifier.fillMaxWidth(),
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.SpaceBetween,
            ) {
              Column(modifier = Modifier.weight(1f)) {
                Text(
                  text = student.fullName,
                  style = MaterialTheme.typography.titleMedium,
                  fontWeight = FontWeight.Bold,
                  maxLines = 1,
                  overflow = TextOverflow.Ellipsis,
                )
                Text(
                  text = "ID: ${student.studentCode} • ${student.gradeClass} • Gr: ${student.groupName.ifBlank { "—" }} • Rm ${student.room.ifBlank { "—" }}",
                  style = MaterialTheme.typography.bodySmall,
                  color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
              }
              Surface(
                shape = RoundedCornerShape(10.dp),
                color = sev.bg,
                border = BorderStroke(1.dp, sev.border),
              ) {
                Text(
                  text = if (rec.lateMinutes > 0) "+${rec.lateMinutes}m" else "On time",
                  style = MaterialTheme.typography.labelLarge,
                  fontWeight = FontWeight.Bold,
                  color = sev.fg,
                  modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                )
              }
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.2f))

            Row(
              modifier = Modifier.fillMaxWidth(),
              horizontalArrangement = Arrangement.SpaceBetween,
              verticalAlignment = Alignment.CenterVertically,
            ) {
              Text(
                text = "${rec.date} • Sched: ${rec.scheduledTime} → Actual: ${rec.actualTime}",
                style = MaterialTheme.typography.bodySmall,
                fontWeight = FontWeight.Medium,
              )
              Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                Icon(
                  imageVector = if (rec.syncState == SyncStates.SYNCED) Icons.Filled.CloudDone else Icons.Filled.CloudUpload,
                  contentDescription = rec.syncState,
                  tint = if (rec.syncState == SyncStates.SYNCED) DormColors.positiveGreen else DormColors.lateOrangeFg,
                  modifier = Modifier.size(16.dp),
                )
                if (rec.isFinalized) {
                  Icon(
                    imageVector = Icons.Filled.Lock,
                    contentDescription = "Finalized",
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(16.dp),
                  )
                }
              }
            }

            Row(
              modifier = Modifier.fillMaxWidth(),
              horizontalArrangement = Arrangement.SpaceBetween,
              verticalAlignment = Alignment.CenterVertically,
            ) {
              Text(
                text = buildString {
                  if (rec.recordedByName.isNotBlank()) append("Educator: ${rec.recordedByName}")
                  if (rec.reason.isNotBlank()) {
                    if (isNotEmpty()) append(" • ")
                    append("Reason: ${rec.reason}")
                  }
                }.ifBlank { "Recorded manually" },
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f),
              )
              if (!rec.isFinalized && isAdmin) {
                Row {
                  IconButton(onClick = { editingRecord = rec; showRecordDialog = true }) {
                    Icon(Icons.Filled.Edit, contentDescription = "Edit", modifier = Modifier.size(18.dp))
                  }
                  IconButton(onClick = { onFinalizeDeparture(rec) }) {
                    Icon(Icons.Filled.Lock, contentDescription = "Finalize", modifier = Modifier.size(18.dp))
                  }
                  IconButton(onClick = { onDeleteDeparture(rec) }) {
                    Icon(Icons.Filled.Delete, contentDescription = "Delete", tint = DormColors.negativeRed, modifier = Modifier.size(18.dp))
                  }
                }
              }
            }
          }
        }
      }
    }
  }

  if (showRecordDialog) {
    RecordLateStudentDialog(
      students = state.activeStudents,
      date = state.selectedDate,
      session = selectedSession,
      scheduledTime = scheduledTime,
      existing = editingRecord,
      alreadyRecordedIds = state.departureRecords
        .filter { it.date == state.selectedDate && it.session == selectedSession.code && it.id != (editingRecord?.id ?: -1L) }
        .map { it.studentId }
        .toSet(),
      onDismiss = { showRecordDialog = false; editingRecord = null },
      onConfirm = { student, actualTime, reason, notes ->
        onRecordDeparture(
          student,
          state.selectedDate,
          selectedSession,
          actualTime,
          reason,
          notes,
          editingRecord?.id ?: 0L,
          true, // finalizeNow = true by default so teachers cannot alter after confirming
        )
        showRecordDialog = false
        editingRecord = null
      },
    )
  }

  if (showDateDialog) {
    DatePickerQuickDialog(
      currentDate = state.selectedDate,
      availableDates = state.allDates,
      onSelect = { d ->
        onSelectDate(d)
        showDateDialog = false
      },
      onDismiss = { showDateDialog = false },
    )
  }
}

@Composable
private fun SeverityLegendPill(label: String, sampleMinutes: Int, dark: Boolean) {
  val palette = DormColors.lateSeverityPalette(sampleMinutes, dark)
  Surface(
    shape = RoundedCornerShape(8.dp),
    color = palette.bg,
    border = BorderStroke(1.dp, palette.border),
  ) {
    Text(
      text = label,
      style = MaterialTheme.typography.labelSmall,
      fontWeight = FontWeight.Bold,
      color = palette.fg,
      modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
    )
  }
}

@Composable
private fun RecordLateStudentDialog(
  students: List<StudentEntity>,
  date: String,
  session: DepartureSession,
  scheduledTime: String,
  existing: DepartureRecordEntity?,
  alreadyRecordedIds: Set<Long>,
  onDismiss: () -> Unit,
  onConfirm: (StudentEntity, String, String, String) -> Unit,
) {
  var studentQuery by remember { mutableStateOf("") }
  var selectedStudent by remember(existing) {
    mutableStateOf(existing?.let { ex -> students.firstOrNull { it.id == ex.studentId } })
  }
  var actualTime by remember(existing) { mutableStateOf(existing?.actualTime ?: DateUtils.currentHhMmDushanbe()) }
  var reason by remember(existing) { mutableStateOf(existing?.reason.orEmpty()) }
  var notes by remember(existing) { mutableStateOf(existing?.notes.orEmpty()) }

  val filteredStudents = remember(students, studentQuery, alreadyRecordedIds) {
    InstantSearch.filterStudents(students, studentQuery)
      .filter { it.id !in alreadyRecordedIds || it.id == existing?.studentId }
      .take(12)
  }
  val previewLate = remember(scheduledTime, actualTime) {
    runCatching { DepartureScheduleCalculator.computeLateMinutes(scheduledTime, actualTime) }.getOrNull()
  }

  AlertDialog(
    onDismissRequest = onDismiss,
    title = {
      Text(
        text = if (existing == null) "Add Late Student (${session.code.lowercase().replaceFirstChar(Char::uppercase)})" else "Edit Departure Record",
        style = MaterialTheme.typography.titleLarge,
        fontWeight = FontWeight.Bold,
      )
    },
    text = {
      Column(
        modifier = Modifier
          .fillMaxWidth()
          .heightIn(max = 460.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
      ) {
        Text(
          "Date: $date • Scheduled: $scheduledTime (Asia/Dushanbe)",
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        if (selectedStudent == null) {
          InstantSearchBar(
            query = studentQuery,
            onQueryChange = { studentQuery = it },
            placeholder = "Search student to record…",
            testTag = "late_dialog_search_input",
          )
          LazyColumn(
            modifier = Modifier
              .fillMaxWidth()
              .heightIn(max = 200.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
          ) {
            items(filteredStudents, key = { it.id }) { s ->
              Surface(
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
                modifier = Modifier
                  .fillMaxWidth()
                  .clickable {
                    selectedStudent = s
                    // Auto-capture current Asia/Dushanbe time on student pick
                    actualTime = DateUtils.currentHhMmDushanbe()
                  }
                  .testTag("pick_late_student_${s.id}"),
              ) {
                Column(modifier = Modifier.padding(12.dp)) {
                  Text(s.fullName, fontWeight = FontWeight.SemiBold)
                  Text(
                    "ID: ${s.studentCode} • ${s.gradeClass} • Rm ${s.room.ifBlank { "—" }}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                  )
                }
              }
            }
          }
        } else {
          Surface(
            shape = RoundedCornerShape(12.dp),
            color = MaterialTheme.colorScheme.primaryContainer,
            modifier = Modifier.fillMaxWidth(),
          ) {
            Row(
              modifier = Modifier.padding(12.dp),
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.SpaceBetween,
            ) {
              Column(modifier = Modifier.weight(1f)) {
                Text(selectedStudent!!.fullName, fontWeight = FontWeight.Bold)
                Text(
                  "ID: ${selectedStudent!!.studentCode} • Rm ${selectedStudent!!.room.ifBlank { "—" }}",
                  style = MaterialTheme.typography.bodySmall,
                )
              }
              if (existing == null) {
                TextButton(onClick = { selectedStudent = null }) { Text("Change") }
              }
            }
          }
          OutlinedTextField(
            value = actualTime,
            onValueChange = { actualTime = it },
            label = { Text("Actual Departure Time (HH:mm)") },
            singleLine = true,
            leadingIcon = { Icon(Icons.Filled.Schedule, contentDescription = null) },
            supportingText = {
              Text(
                when {
                  previewLate == null -> "Use 24h format HH:mm (e.g., 07:23)"
                  previewLate > 0 -> "Calculated lateness: +$previewLate min"
                  else -> "On time (0 min late)"
                }
              )
            },
            modifier = Modifier.fillMaxWidth().testTag("late_actual_time_input"),
          )
          OutlinedTextField(
            value = reason,
            onValueChange = { reason = it },
            label = { Text("Reason (optional)") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth().testTag("late_reason_input"),
          )
          OutlinedTextField(
            value = notes,
            onValueChange = { notes = it },
            label = { Text("Notes (optional)") },
            modifier = Modifier.fillMaxWidth(),
          )
          Text(
            "Confirming locks this record so educators cannot edit or delete it afterward.",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
      }
    },
    confirmButton = {
      Button(
        onClick = { selectedStudent?.let { onConfirm(it, actualTime, reason, notes) } },
        enabled = selectedStudent != null && previewLate != null,
        modifier = Modifier.testTag("confirm_late_departure_button"),
      ) {
        Text("Confirm & Lock")
      }
    },
    dismissButton = {
      TextButton(onClick = onDismiss) { Text("Cancel") }
    },
  )
}

@Composable
private fun DatePickerQuickDialog(
  currentDate: String,
  availableDates: List<String>,
  onSelect: (String) -> Unit,
  onDismiss: () -> Unit,
) {
  var input by remember { mutableStateOf(currentDate) }
  AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text("Select Date (YYYY-MM-DD)") },
    text = {
      Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(
          value = input,
          onValueChange = { input = it },
          singleLine = true,
          label = { Text("Date") },
          modifier = Modifier.fillMaxWidth(),
        )
        Row(
          modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
          horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
          FilterChip(
            selected = input == DateUtils.today(),
            onClick = { input = DateUtils.today() },
            label = { Text("Today") },
          )
          availableDates.take(5).forEach { d ->
            FilterChip(
              selected = input == d,
              onClick = { input = d },
              label = { Text(DateUtils.formatShortDate(d)) },
            )
          }
        }
      }
    },
    confirmButton = {
      Button(
        onClick = { onSelect(input.trim()) },
        enabled = DateUtils.isValidDate(input.trim()),
      ) { Text("Apply") }
    },
    dismissButton = {
      TextButton(onClick = onDismiss) { Text("Cancel") }
    },
  )
}

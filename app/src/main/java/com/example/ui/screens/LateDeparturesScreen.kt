package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.material.icons.filled.CloudDone
import androidx.compose.material.icons.filled.CloudUpload
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.WbSunny
import androidx.compose.material.icons.filled.WbTwilight
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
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
import androidx.compose.runtime.getValue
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
import com.example.domain.DepartureScheduleCalculator
import com.example.domain.DepartureSession
import com.example.domain.InstantSearch
import com.example.ui.StudyPrepUiState
import com.example.ui.components.CalendarPickerDialog
import com.example.ui.components.EmptyStatePanel
import com.example.ui.theme.AttendanceColors
import com.example.ui.theme.LocalIsDarkTheme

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
  onFinalizeRecord: (DepartureRecordEntity) -> Unit,
  onDeleteRecord: (DepartureRecordEntity) -> Unit,
) {
  val strings = state.strings
  val dark = LocalIsDarkTheme.current

  var selectedSession by remember { mutableStateOf(DepartureSession.MORNING) }
  var filterAllSessions by remember { mutableStateOf(false) }
  var searchQuery by remember { mutableStateOf("") }
  var filterClass by remember { mutableStateOf<String?>(null) }
  var filterRoom by remember { mutableStateOf<String?>(null) }
  var filterGroup by remember { mutableStateOf<String?>(null) }
  var showCalendar by remember { mutableStateOf(false) }
  var showRecordDialog by remember { mutableStateOf(false) }
  var editingRecord by remember { mutableStateOf<DepartureRecordEntity?>(null) }
  var confirmFinalize by remember { mutableStateOf<DepartureRecordEntity?>(null) }

  val studentById = remember(state.activeStudents) { state.activeStudents.associateBy { it.id } }
  val activeScheduledTime = remember(state.departureSchedules, state.selectedDate, selectedSession) {
    DepartureScheduleCalculator.findScheduledTime(state.departureSchedules, state.selectedDate, selectedSession)
  }
  val dowName = remember(state.selectedDate, state.settings.language) {
    DepartureScheduleCalculator.dayName(
      DepartureScheduleCalculator.dayOfWeekFromIsoDate(state.selectedDate),
      state.settings.language,
    )
  }

  val filteredRecords = remember(
    state.departureRecords, studentById, state.selectedDate, selectedSession, filterAllSessions,
    searchQuery, filterClass, filterRoom, filterGroup,
  ) {
    state.departureRecords.mapNotNull { rec ->
      val student = studentById[rec.studentId] ?: return@mapNotNull null
      if (rec.date != state.selectedDate) return@mapNotNull null
      if (!filterAllSessions && rec.session != selectedSession.code) return@mapNotNull null
      if (filterClass != null && student.gradeClass != filterClass) return@mapNotNull null
      if (filterRoom != null && student.room != filterRoom) return@mapNotNull null
      if (filterGroup != null && student.groupName != filterGroup) return@mapNotNull null
      val matchSearch = InstantSearch.matchesQuery(
        searchQuery,
        student.fullName,
        student.studentCode,
        student.gradeClass,
        student.groupName,
        student.room,
        rec.reason,
        rec.recordedByName,
      )
      if (!matchSearch) return@mapNotNull null
      rec to student
    }
  }

  val totalLateCount = filteredRecords.count { it.first.lateMinutes > 0 }
  val totalLateMinutes = filteredRecords.sumOf { it.first.lateMinutes }
  val pendingCount = filteredRecords.count { it.first.syncState != SyncStates.SYNCED }

  LazyColumn(
    modifier = Modifier.fillMaxSize(),
    contentPadding = PaddingValues(16.dp),
    verticalArrangement = Arrangement.spacedBy(10.dp),
  ) {
    // Header & Session Picker
    item {
      Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
        modifier = Modifier.fillMaxWidth(),
      ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
          ) {
            Column(modifier = Modifier.weight(1f)) {
              Text(
                strings.lateDeparturesTitle,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
              )
              Text(
                "$dowName • ${strings.scheduledTime}: $activeScheduledTime",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.primary,
              )
            }
            OutlinedButton(
              onClick = { showCalendar = true },
              modifier = Modifier.testTag("departure_date_button"),
            ) {
              Icon(Icons.Default.CalendarMonth, contentDescription = null, modifier = Modifier.size(16.dp))
              Spacer(Modifier.width(4.dp))
              Text(state.selectedDate, maxLines = 1)
            }
          }

          SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
            SegmentedButton(
              selected = !filterAllSessions && selectedSession == DepartureSession.MORNING,
              onClick = { filterAllSessions = false; selectedSession = DepartureSession.MORNING },
              shape = SegmentedButtonDefaults.itemShape(0, 3),
              modifier = Modifier.testTag("departure_morning_tab"),
            ) {
              Icon(Icons.Default.WbSunny, contentDescription = null, modifier = Modifier.size(15.dp))
              Spacer(Modifier.width(4.dp))
              Text(strings.morningDeparture, maxLines = 1)
            }
            SegmentedButton(
              selected = !filterAllSessions && selectedSession == DepartureSession.EVENING,
              onClick = { filterAllSessions = false; selectedSession = DepartureSession.EVENING },
              shape = SegmentedButtonDefaults.itemShape(1, 3),
              modifier = Modifier.testTag("departure_evening_tab"),
            ) {
              Icon(Icons.Default.WbTwilight, contentDescription = null, modifier = Modifier.size(15.dp))
              Spacer(Modifier.width(4.dp))
              Text(strings.eveningDeparture, maxLines = 1)
            }
            SegmentedButton(
              selected = filterAllSessions,
              onClick = { filterAllSessions = true },
              shape = SegmentedButtonDefaults.itemShape(2, 3),
            ) {
              Text(strings.all, maxLines = 1)
            }
          }

          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
          ) {
            MiniStatBadge(
              label = "Recorded",
              value = "${filteredRecords.size}",
              modifier = Modifier.weight(1f),
            )
            MiniStatBadge(
              label = "Late",
              value = "$totalLateCount (${totalLateMinutes}m)",
              isWarning = totalLateCount > 0,
              modifier = Modifier.weight(1f),
            )
            if (pendingCount > 0) {
              MiniStatBadge(
                label = "PENDING",
                value = "$pendingCount",
                isWarning = true,
                modifier = Modifier.weight(0.8f),
              )
            }
          }

          Button(
            onClick = { editingRecord = null; showRecordDialog = true },
            enabled = state.activeStudents.isNotEmpty(),
            modifier = Modifier.fillMaxWidth().height(50.dp).testTag("record_departure_button"),
          ) {
            Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(6.dp))
            Text(strings.recordDeparture, fontWeight = FontWeight.Bold)
          }
        }
      }
    }

    // Search + Filter Chips
    item {
      Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        OutlinedTextField(
          value = searchQuery,
          onValueChange = { searchQuery = it },
          placeholder = { Text("Search name, ID, class, group, room...") },
          leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
          singleLine = true,
          modifier = Modifier.fillMaxWidth().testTag("departure_search_input"),
        )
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
          state.availableGroups.forEach { gp ->
            FilterChip(
              selected = filterGroup == gp,
              onClick = { filterGroup = if (filterGroup == gp) null else gp },
              label = { Text("${strings.group}: $gp") },
            )
          }
        }
      }
    }

    if (filteredRecords.isEmpty()) {
      item {
        EmptyStatePanel(
          title = "No departures recorded for ${state.selectedDate}",
          hint = "Teachers record late dormitory departures manually. No student is ever marked late automatically.",
        )
      }
    } else {
      items(filteredRecords, key = { it.first.clientRecordId }) { (rec, student) ->
        val latePalette = if (rec.lateMinutes > 0) AttendanceColors.late(dark) else AttendanceColors.present(dark)
        val isPending = rec.syncState != SyncStates.SYNCED
        Surface(
          shape = RoundedCornerShape(12.dp),
          color = MaterialTheme.colorScheme.surface,
          border = BorderStroke(
            width = 1.dp,
            color = if (rec.lateMinutes > 0) latePalette.border else MaterialTheme.colorScheme.outline,
          ),
          modifier = Modifier.fillMaxWidth(),
        ) {
          Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(
              modifier = Modifier.fillMaxWidth(),
              horizontalArrangement = Arrangement.SpaceBetween,
              verticalAlignment = Alignment.CenterVertically,
            ) {
              Column(modifier = Modifier.weight(1f)) {
                Text(
                  student.fullName,
                  style = MaterialTheme.typography.titleSmall,
                  fontWeight = FontWeight.SemiBold,
                  maxLines = 1,
                  overflow = TextOverflow.Ellipsis,
                )
                Text(
                  listOfNotNull(
                    student.studentCode,
                    student.gradeClass.takeIf(String::isNotBlank)?.let { "${strings.gradeClass} $it" },
                    student.groupName.takeIf(String::isNotBlank),
                    student.room.takeIf(String::isNotBlank)?.let { "${strings.room} $it" },
                  ).joinToString(" • "),
                  style = MaterialTheme.typography.bodySmall,
                  color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
              }
              Surface(
                shape = RoundedCornerShape(8.dp),
                color = latePalette.bg,
                border = BorderStroke(1.dp, latePalette.border),
              ) {
                Text(
                  if (rec.lateMinutes > 0) "${rec.lateMinutes}m late" else "0m on time",
                  style = MaterialTheme.typography.labelMedium,
                  fontWeight = FontWeight.Bold,
                  color = latePalette.fg,
                  modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                )
              }
            }

            Row(
              modifier = Modifier.fillMaxWidth(),
              horizontalArrangement = Arrangement.spacedBy(10.dp),
              verticalAlignment = Alignment.CenterVertically,
            ) {
              Icon(Icons.Default.Schedule, contentDescription = null, modifier = Modifier.size(15.dp), tint = MaterialTheme.colorScheme.primary)
              Text(
                "${rec.session} • ${strings.scheduledTime}: ${rec.scheduledTime} → ${strings.actualTime}: ${rec.actualTime}",
                style = MaterialTheme.typography.bodySmall,
                fontWeight = FontWeight.Medium,
              )
            }

            if (rec.reason.isNotBlank() || rec.notes.isNotBlank()) {
              Text(
                listOfNotNull(rec.reason.takeIf(String::isNotBlank), rec.notes.takeIf(String::isNotBlank)).joinToString(" — "),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
              )
            }

            Row(
              modifier = Modifier.fillMaxWidth(),
              horizontalArrangement = Arrangement.SpaceBetween,
              verticalAlignment = Alignment.CenterVertically,
            ) {
              Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                Surface(
                  shape = RoundedCornerShape(999.dp),
                  color = if (isPending) AttendanceColors.late(dark).bg else AttendanceColors.present(dark).bg,
                ) {
                  Row(
                    modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(3.dp),
                  ) {
                    Icon(
                      if (isPending) Icons.Default.CloudUpload else Icons.Default.CloudDone,
                      contentDescription = if (isPending) "Pending sync" else "Synced",
                      modifier = Modifier.size(12.dp),
                      tint = if (isPending) AttendanceColors.late(dark).fg else AttendanceColors.present(dark).fg,
                    )
                    Text(
                      if (isPending) "PENDING" else "SYNCED",
                      style = MaterialTheme.typography.labelSmall,
                      color = if (isPending) AttendanceColors.late(dark).fg else AttendanceColors.present(dark).fg,
                      fontWeight = FontWeight.Bold,
                    )
                  }
                }
                if (rec.isFinalized) {
                  Surface(shape = RoundedCornerShape(999.dp), color = MaterialTheme.colorScheme.secondaryContainer) {
                    Row(
                      modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
                      verticalAlignment = Alignment.CenterVertically,
                      horizontalArrangement = Arrangement.spacedBy(3.dp),
                    ) {
                      Icon(Icons.Default.Lock, contentDescription = strings.finalizedLabel, modifier = Modifier.size(12.dp))
                      Text(strings.finalizedLabel, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.SemiBold)
                    }
                  }
                }
                if (rec.recordedByName.isNotBlank()) {
                  Text(rec.recordedByName, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
              }

              if (!rec.isFinalized) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                  IconButton(onClick = { editingRecord = rec; showRecordDialog = true }) {
                    Icon(Icons.Default.Edit, contentDescription = "Edit departure")
                  }
                  IconButton(onClick = { confirmFinalize = rec }) {
                    Icon(Icons.Default.Lock, contentDescription = strings.finalizeLabel, tint = MaterialTheme.colorScheme.primary)
                  }
                  IconButton(onClick = { onDeleteRecord(rec) }) {
                    Icon(Icons.Default.Delete, contentDescription = strings.delete, tint = MaterialTheme.colorScheme.error)
                  }
                }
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
      markedDates = state.departureRecords.map { it.date }.toSet(),
      onDismiss = { showCalendar = false },
      onSelectDate = { d -> onSelectDate(d); showCalendar = false },
    )
  }

  if (showRecordDialog) {
    val existing = editingRecord
    RecordDepartureDialog(
      students = state.activeStudents,
      date = state.selectedDate,
      session = existing?.let { DepartureSession.fromCode(it.session) } ?: selectedSession,
      scheduledTime = existing?.scheduledTime ?: activeScheduledTime,
      existing = existing,
      onDismiss = { showRecordDialog = false; editingRecord = null },
      onSave = { student, sess, actualTime, reason, notes, finalizeNow ->
        onRecordDeparture(student, state.selectedDate, sess, actualTime, reason, notes, existing?.id ?: 0L, finalizeNow)
        showRecordDialog = false
        editingRecord = null
      },
    )
  }

  confirmFinalize?.let { target ->
    AlertDialog(
      onDismissRequest = { confirmFinalize = null },
      title = { Text("Finalize Departure Record?") },
      text = {
        Text("Once finalized, this departure record (${target.scheduledTime} → ${target.actualTime}, ${target.lateMinutes}m) is permanently locked and cannot be edited or deleted.")
      },
      confirmButton = {
        Button(onClick = { onFinalizeRecord(target); confirmFinalize = null }) {
          Icon(Icons.Default.Lock, contentDescription = null, modifier = Modifier.size(16.dp))
          Spacer(Modifier.width(6.dp))
          Text(strings.finalizeLabel)
        }
      },
      dismissButton = {
        TextButton(onClick = { confirmFinalize = null }) { Text(strings.cancel) }
      },
    )
  }
}

@Composable
private fun RecordDepartureDialog(
  students: List<StudentEntity>,
  date: String,
  session: DepartureSession,
  scheduledTime: String,
  existing: DepartureRecordEntity?,
  onDismiss: () -> Unit,
  onSave: (StudentEntity, DepartureSession, String, String, String, Boolean) -> Unit,
) {
  var studentQuery by remember { mutableStateOf("") }
  var selectedStudent by remember(existing) {
    mutableStateOf(
      if (existing != null) students.firstOrNull { it.id == existing.studentId }
      else students.firstOrNull()
    )
  }
  var actualTime by remember(existing) { mutableStateOf(existing?.actualTime ?: DepartureScheduleCalculator.currentHhMm()) }
  var reason by remember(existing) { mutableStateOf(existing?.reason.orEmpty()) }
  var notes by remember(existing) { mutableStateOf(existing?.notes.orEmpty()) }
  var finalizeNow by remember { mutableStateOf(false) }

  val filteredStudents = remember(students, studentQuery) {
    InstantSearch.filterStudents(students, studentQuery).take(25)
  }
  val isValidActual = DepartureScheduleCalculator.isValidTime(actualTime)
  val previewLateMinutes = remember(scheduledTime, actualTime, isValidActual) {
    if (isValidActual) DepartureScheduleCalculator.computeLateMinutes(scheduledTime, actualTime) else 0
  }

  AlertDialog(
    onDismissRequest = onDismiss,
    title = {
      Column {
        Text(if (existing == null) "Record Late Departure" else "Edit Departure")
        Text(
          "$date • ${session.code} • Scheduled: $scheduledTime",
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.primary,
        )
      }
    },
    text = {
      Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (existing == null) {
          OutlinedTextField(
            value = studentQuery,
            onValueChange = { studentQuery = it },
            placeholder = { Text("Search student by name, ID, room...") },
            leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth().testTag("departure_dialog_student_search"),
          )
          LazyColumn(modifier = Modifier.fillMaxWidth().heightIn(max = 140.dp)) {
            items(filteredStudents, key = { it.id }) { st ->
              val isSel = selectedStudent?.id == st.id
              Surface(
                shape = RoundedCornerShape(8.dp),
                color = if (isSel) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, if (isSel) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant),
                modifier = Modifier
                  .fillMaxWidth()
                  .padding(vertical = 2.dp)
                  .clickable { selectedStudent = st },
              ) {
                Text(
                  "${st.fullName} (${st.gradeClass} / R${st.room})",
                  style = MaterialTheme.typography.bodySmall,
                  fontWeight = if (isSel) FontWeight.Bold else FontWeight.Normal,
                  modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                )
              }
            }
          }
        } else {
          Text(
            selectedStudent?.fullName.orEmpty(),
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.Bold,
          )
        }

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
          OutlinedTextField(
            value = actualTime,
            onValueChange = { actualTime = it.take(5) },
            label = { Text("Actual (HH:mm)") },
            placeholder = { Text("07:23") },
            isError = !isValidActual,
            singleLine = true,
            modifier = Modifier.weight(1f).testTag("departure_actual_time_input"),
          )
          Surface(
            shape = RoundedCornerShape(10.dp),
            color = if (previewLateMinutes > 0) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.primaryContainer,
          ) {
            Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
              Text("Late", style = MaterialTheme.typography.labelSmall)
              Text(
                "${previewLateMinutes}m",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
              )
            }
          }
        }

        OutlinedTextField(
          value = reason,
          onValueChange = { reason = it },
          label = { Text("Reason (optional)") },
          singleLine = true,
          modifier = Modifier.fillMaxWidth(),
        )
        OutlinedTextField(
          value = notes,
          onValueChange = { notes = it },
          label = { Text("Notes (optional)") },
          singleLine = true,
          modifier = Modifier.fillMaxWidth(),
        )
        FilterChip(
          selected = finalizeNow,
          onClick = { finalizeNow = !finalizeNow },
          label = { Text("Finalize & Lock immediately") },
          leadingIcon = { Icon(Icons.Default.Lock, contentDescription = null, modifier = Modifier.size(16.dp)) },
        )
      }
    },
    confirmButton = {
      val targetStudent = selectedStudent
      Button(
        onClick = {
          if (targetStudent != null) {
            onSave(targetStudent, session, actualTime.trim(), reason, notes, finalizeNow)
          }
        },
        enabled = targetStudent != null && isValidActual,
        modifier = Modifier.testTag("departure_save_button"),
      ) {
        Text(if (finalizeNow) "Save & Lock" else "Save")
      }
    },
    dismissButton = {
      TextButton(onClick = onDismiss) { Text("Cancel") }
    },
  )
}

@Composable
private fun MiniStatBadge(
  label: String,
  value: String,
  modifier: Modifier = Modifier,
  isWarning: Boolean = false,
) {
  Surface(
    modifier = modifier,
    shape = RoundedCornerShape(8.dp),
    color = if (isWarning) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.surfaceVariant,
  ) {
    Column(modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)) {
      Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
      Text(
        value,
        style = MaterialTheme.typography.labelLarge,
        fontWeight = FontWeight.Bold,
        color = if (isWarning) MaterialTheme.colorScheme.onErrorContainer else MaterialTheme.colorScheme.onSurface,
      )
    }
  }
}

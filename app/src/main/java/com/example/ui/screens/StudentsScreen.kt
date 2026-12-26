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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Archive
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.FileDownload
import androidx.compose.material.icons.filled.FileUpload
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.PersonAdd
import androidx.compose.material.icons.filled.Restore
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.unit.dp
import com.example.data.StudentEntity
import com.example.domain.AttendanceCalculator
import com.example.domain.AttendanceStatus
import com.example.domain.InstantSearch
import com.example.ui.StudyPrepUiState
import com.example.ui.components.AddEditStudentDialog
import com.example.ui.components.EmptyStatePanel
import com.example.ui.components.InstantSearchBar
import com.example.ui.components.StandingBadge
import com.example.ui.components.StatusCodeBadge
import java.util.Locale

@Composable
fun StudentsScreen(
  state: StudyPrepUiState,
  onAddStudent: (String, String, String, String, String, String) -> Unit,
  onUpdateStudent: (StudentEntity) -> Unit,
  onSetArchived: (StudentEntity, Boolean) -> Unit,
  onDeleteStudent: (StudentEntity) -> Unit,
  onOpenImportExcel: () -> Unit,
  onDownloadTemplate: () -> Unit,
  onOpenStudentProfile: (Long) -> Unit = {},
) {
  val strings = state.strings
  var searchQuery by remember { mutableStateOf("") }
  var showArchived by remember { mutableStateOf(false) }
  var filterClass by remember { mutableStateOf<String?>(null) }
  var filterRoom by remember { mutableStateOf<String?>(null) }
  var filterGroup by remember { mutableStateOf<String?>(null) }
  var editingStudent by remember { mutableStateOf<StudentEntity?>(null) }
  var showAddDialog by remember { mutableStateOf(false) }
  var deleteTarget by remember { mutableStateOf<StudentEntity?>(null) }
  var historyStudent by remember { mutableStateOf<StudentEntity?>(null) }

  val summaryById = remember(state.students, state.attendance, state.settings) {
    AttendanceCalculator.calculateAllStudentSummaries(
      state.students, state.attendance, state.settings, includeArchived = true
    ).associateBy { it.student.id }
  }

  val disruptionCountByStudent = remember(state.disruptionRecords) {
    state.disruptionRecords.groupingBy { it.studentId }.eachCount()
  }

  val filtered = remember(state.students, searchQuery, showArchived, filterClass, filterRoom, filterGroup) {
    state.students.filter { st ->
      val matchArchive = st.isArchived == showArchived
      val matchQ = InstantSearch.matchesStudent(st, searchQuery)
      val matchClass = filterClass == null || st.gradeClass == filterClass
      val matchRoom = filterRoom == null || st.room == filterRoom
      val matchGroup = filterGroup == null || st.groupName == filterGroup
      matchArchive && matchQ && matchClass && matchRoom && matchGroup
    }
  }

  LazyColumn(
    modifier = Modifier.fillMaxSize(),
    contentPadding = PaddingValues(16.dp),
    verticalArrangement = Arrangement.spacedBy(10.dp),
  ) {
    item {
      Row(
        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        Button(
          onClick = { showAddDialog = true },
          modifier = Modifier.testTag("students_add_button"),
        ) {
          Icon(Icons.Default.PersonAdd, contentDescription = null, modifier = Modifier.size(18.dp))
          Spacer(Modifier.width(6.dp))
          Text(strings.addStudent)
        }
        OutlinedButton(onClick = onOpenImportExcel) {
          Icon(Icons.Default.FileUpload, contentDescription = null, modifier = Modifier.size(18.dp))
          Spacer(Modifier.width(6.dp))
          Text(strings.importExcel)
        }
        OutlinedButton(onClick = onDownloadTemplate) {
          Icon(Icons.Default.FileDownload, contentDescription = null, modifier = Modifier.size(18.dp))
          Spacer(Modifier.width(6.dp))
          Text(strings.downloadTemplate)
        }
      }
    }

    item {
      Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        InstantSearchBar(
          query = searchQuery,
          onQueryChange = { searchQuery = it },
          placeholder = strings.searchStudents,
          testTag = "students_search_input",
        )
        Row(
          modifier = Modifier.horizontalScroll(rememberScrollState()),
          horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
          FilterChip(
            selected = !showArchived,
            onClick = { showArchived = false },
            label = { Text("${strings.active} (${state.students.count { !it.isArchived }})") },
          )
          FilterChip(
            selected = showArchived,
            onClick = { showArchived = true },
            label = { Text("${strings.archived} (${state.students.count { it.isArchived }})") },
          )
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

    if (filtered.isEmpty()) {
      item {
        EmptyStatePanel(
          title = if (showArchived) "No archived students" else strings.noStudentsTitle,
          hint = if (showArchived) "Archived students preserve full attendance history." else strings.noStudentsHint,
        )
      }
    } else {
      items(filtered, key = { it.id }) { student ->
        val summary = summaryById[student.id]
        Surface(
          shape = RoundedCornerShape(12.dp),
          color = MaterialTheme.colorScheme.surface,
          border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
          modifier = Modifier
            .fillMaxWidth()
            .clickable { onOpenStudentProfile(student.id) }
            .testTag("student_card_${student.id}"),
        ) {
          Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(
              modifier = Modifier.fillMaxWidth(),
              horizontalArrangement = Arrangement.SpaceBetween,
              verticalAlignment = Alignment.CenterVertically,
            ) {
              Column(modifier = Modifier.weight(1f)) {
                Text(student.fullName, style = MaterialTheme.typography.titleSmall)
                Text(
                  "${student.studentCode} • ${strings.gradeClass}: ${student.gradeClass.ifBlank { "-" }} • ${strings.room}: ${student.room.ifBlank { "-" }} • ${strings.dateAdded}: ${student.dateAdded}",
                  style = MaterialTheme.typography.bodySmall,
                  color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (summary != null) {
                  val pct = if (summary.totalMarkedPeriods == 0) "—" else String.format(Locale.US, "%.1f%%", summary.attendancePercent)
                  val xCount = disruptionCountByStudent[student.id] ?: 0
                  val xPart = if (xCount > 0) " X:$xCount" else ""
                  Text(
                    "P:${summary.presentPeriods} L:${summary.latePeriods} (${summary.totalLateMinutes}m) A:${summary.absentPeriods} E:${summary.excusedPeriods} S:${summary.sickPeriods}$xPart • $pct",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary,
                  )
                }
              }
              if (summary != null) {
                Spacer(Modifier.width(6.dp))
                StandingBadge(summary.standing, strings)
              }
            }

            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
              IconButton(onClick = { historyStudent = student }) {
                Icon(Icons.Default.History, contentDescription = strings.history)
              }
              IconButton(onClick = { editingStudent = student }) {
                Icon(Icons.Default.Edit, contentDescription = strings.edit)
              }
              IconButton(onClick = { onSetArchived(student, !student.isArchived) }) {
                Icon(
                  if (student.isArchived) Icons.Default.Restore else Icons.Default.Archive,
                  contentDescription = if (student.isArchived) strings.restore else strings.archive,
                )
              }
              IconButton(onClick = { deleteTarget = student }) {
                Icon(Icons.Default.Delete, contentDescription = strings.delete, tint = MaterialTheme.colorScheme.error)
              }
            }
          }
        }
      }
    }
  }

  if (showAddDialog) {
    AddEditStudentDialog(
      existing = null,
      strings = strings,
      onDismiss = { showAddDialog = false },
      onSave = { code, name, cls, grp, room, notes ->
        onAddStudent(code, name, cls, grp, room, notes)
        showAddDialog = false
      },
    )
  }

  editingStudent?.let { st ->
    AddEditStudentDialog(
      existing = st,
      strings = strings,
      onDismiss = { editingStudent = null },
      onSave = { code, name, cls, grp, room, notes ->
        onUpdateStudent(
          st.copy(
            studentCode = code.trim().ifBlank { st.studentCode },
            fullName = name.trim(),
            gradeClass = cls.trim(),
            groupName = grp.trim(),
            room = room.trim(),
            notes = notes.trim(),
          )
        )
        editingStudent = null
      },
    )
  }

  deleteTarget?.let { st ->
    AlertDialog(
      onDismissRequest = { deleteTarget = null },
      title = { Text("Delete Student?") },
      text = {
        Text("Delete '${st.fullName}' and their attendance records? A safety backup will be created automatically first. Use Archive to keep historical records instead.")
      },
      confirmButton = {
        Button(
          onClick = {
            onDeleteStudent(st)
            deleteTarget = null
          },
          colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
        ) {
          Text(strings.delete)
        }
      },
      dismissButton = {
        TextButton(onClick = { deleteTarget = null }) { Text(strings.cancel) }
      },
    )
  }

  historyStudent?.let { st ->
    val history = remember(st.id, state.attendance) {
      state.attendance.filter { it.studentId == st.id }.sortedWith(compareByDescending<com.example.data.AttendanceEntity> { it.date }.thenBy { it.shift }.thenBy { it.period })
    }
    val disruptions = remember(st.id, state.disruptionRecords) {
      state.disruptionRecords.filter { it.studentId == st.id }.sortedByDescending { it.date }
    }
    AlertDialog(
      onDismissRequest = { historyStudent = null },
      title = { Text("${strings.history}: ${st.fullName}") },
      text = {
        if (history.isEmpty() && disruptions.isEmpty()) {
          Text("No attendance marks or disruptions recorded yet.")
        } else {
          LazyColumn(
            modifier = Modifier.fillMaxWidth().heightIn(max = 360.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
          ) {
            if (disruptions.isNotEmpty()) {
              item {
                Text(
                  "${strings.disruptionTitle} (${disruptions.size})",
                  style = MaterialTheme.typography.labelLarge,
                  color = MaterialTheme.colorScheme.error,
                )
              }
              items(disruptions, key = { "dis_${it.id}" }) { dis ->
                Row(
                  modifier = Modifier.fillMaxWidth(),
                  verticalAlignment = Alignment.CenterVertically,
                  horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                  Surface(
                    shape = RoundedCornerShape(6.dp),
                    color = MaterialTheme.colorScheme.errorContainer,
                  ) {
                    Text(
                      "X",
                      style = MaterialTheme.typography.labelMedium,
                      color = MaterialTheme.colorScheme.onErrorContainer,
                      modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                    )
                  }
                  Column(modifier = Modifier.weight(1f)) {
                    Text("${dis.date} • S${dis.shift} • Соати ${dis.period}", style = MaterialTheme.typography.bodySmall)
                    if (dis.reason.isNotBlank()) {
                      Text(dis.reason, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                  }
                }
              }
            }
            if (history.isNotEmpty()) {
              item {
                Text(
                  "Attendance (${history.size})",
                  style = MaterialTheme.typography.labelLarge,
                  color = MaterialTheme.colorScheme.primary,
                  modifier = Modifier.padding(top = 4.dp),
                )
              }
            }
            items(history) { rec ->
              val status = AttendanceStatus.fromCode(rec.status)
              Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
              ) {
                StatusCodeBadge(status)
                Column(modifier = Modifier.weight(1f)) {
                  val lockLabel = if (rec.isFinalized) " • LOCKED" else ""
                  Text("${rec.date} • S${rec.shift} • Соати ${rec.period}$lockLabel", style = MaterialTheme.typography.bodySmall)
                  val detail = buildString {
                    if (status == AttendanceStatus.LATE && rec.lateMinutes > 0) append("${rec.lateMinutes}m late ")
                    if (rec.reason.isNotBlank()) append(rec.reason)
                    if (rec.notes.isNotBlank()) append(" (${rec.notes})")
                  }.trim()
                  if (detail.isNotEmpty()) {
                    Text(detail, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                  }
                }
              }
            }
          }
        }
      },
      confirmButton = {
        TextButton(onClick = { historyStudent = null }) { Text("Close") }
      },
    )
  }
}

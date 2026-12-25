package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.example.data.AttendanceEntity
import com.example.data.StudentEntity
import com.example.domain.AttendanceStatus
import com.example.domain.ImportPreviewResult
import com.example.domain.StringsI18n
import com.example.domain.UiStrings
import com.example.ui.theme.AttendanceColors
import com.example.ui.theme.LocalIsDarkTheme

@Composable
fun AddEditStudentDialog(
  existing: StudentEntity?,
  strings: UiStrings,
  onDismiss: () -> Unit,
  onSave: (code: String, name: String, gradeClass: String, groupName: String, room: String, notes: String) -> Unit,
) {
  var code by remember(existing) { mutableStateOf(existing?.studentCode.orEmpty()) }
  var fullName by remember(existing) { mutableStateOf(existing?.fullName.orEmpty()) }
  var gradeClass by remember(existing) { mutableStateOf(existing?.gradeClass.orEmpty()) }
  var groupName by remember(existing) { mutableStateOf(existing?.groupName.orEmpty()) }
  var room by remember(existing) { mutableStateOf(existing?.room.orEmpty()) }
  var notes by remember(existing) { mutableStateOf(existing?.notes.orEmpty()) }

  AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text(if (existing == null) strings.addStudent else "${strings.edit}: ${existing.fullName}") },
    text = {
      Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(
          value = fullName,
          onValueChange = { fullName = it },
          label = { Text("${strings.fullName} *") },
          singleLine = true,
          modifier = Modifier.fillMaxWidth().testTag("student_name_input"),
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          OutlinedTextField(
            value = code,
            onValueChange = { code = it },
            label = { Text(strings.studentId) },
            placeholder = { Text("Auto") },
            singleLine = true,
            modifier = Modifier.weight(1f),
          )
          OutlinedTextField(
            value = gradeClass,
            onValueChange = { gradeClass = it },
            label = { Text(strings.gradeClass) },
            placeholder = { Text("10A") },
            singleLine = true,
            modifier = Modifier.weight(1f),
          )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          OutlinedTextField(
            value = room,
            onValueChange = { room = it },
            label = { Text(strings.room) },
            placeholder = { Text("204") },
            singleLine = true,
            modifier = Modifier.weight(1f),
          )
          OutlinedTextField(
            value = groupName,
            onValueChange = { groupName = it },
            label = { Text(strings.group) },
            placeholder = { Text("Group 1") },
            singleLine = true,
            modifier = Modifier.weight(1f),
          )
        }
        OutlinedTextField(
          value = notes,
          onValueChange = { notes = it },
          label = { Text(strings.notes) },
          maxLines = 2,
          modifier = Modifier.fillMaxWidth(),
        )
      }
    },
    confirmButton = {
      Button(
        onClick = { onSave(code, fullName, gradeClass, groupName, room, notes) },
        enabled = fullName.isNotBlank(),
        modifier = Modifier.testTag("student_save_button"),
      ) {
        Text(strings.save)
      }
    },
    dismissButton = {
      TextButton(onClick = onDismiss) { Text(strings.cancel) }
    },
  )
}

@Composable
fun AttendanceCellEditorDialog(
  student: StudentEntity,
  date: String,
  shift: Int,
  period: Int,
  existing: AttendanceEntity?,
  strings: UiStrings,
  disruptionCountForCell: Int = 0,
  onDismiss: () -> Unit,
  onSave: (status: AttendanceStatus, lateMinutes: Int, reason: String, notes: String) -> Unit,
  onFinalize: (() -> Unit)? = null,
  onRecordDisruption: ((reason: String) -> Unit)? = null,
) {
  val isFinalized = existing?.isFinalized == true
  var status by remember(existing) { mutableStateOf(AttendanceStatus.fromCode(existing?.status)) }
  var lateMinutesText by remember(existing) { mutableStateOf(if ((existing?.lateMinutes ?: 0) > 0) existing!!.lateMinutes.toString() else "") }
  var reason by remember(existing) { mutableStateOf(existing?.reason.orEmpty()) }
  var notes by remember(existing) { mutableStateOf(existing?.notes.orEmpty()) }
  var showFinalizeConfirm by remember { mutableStateOf(false) }

  val periodLabel = when (period) {
    1 -> strings.period1
    2 -> strings.period2
    else -> strings.period3
  }

  AlertDialog(
    onDismissRequest = onDismiss,
    title = {
      Column {
        Text(student.fullName, style = MaterialTheme.typography.titleMedium)
        Text(
          "$date • Shift $shift • $periodLabel" + if (disruptionCountForCell > 0) " • X:$disruptionCountForCell" else "",
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }
    },
    text = {
      Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (isFinalized) {
          Surface(
            color = MaterialTheme.colorScheme.secondaryContainer,
            shape = RoundedCornerShape(8.dp),
            modifier = Modifier.fillMaxWidth(),
          ) {
            Text(
              "Finalized & locked — attendance status cannot be edited or deleted.",
              style = MaterialTheme.typography.labelMedium,
              fontWeight = FontWeight.SemiBold,
              modifier = Modifier.padding(10.dp),
            )
          }
        }
        val statuses = listOf(
          AttendanceStatus.PRESENT,
          AttendanceStatus.LATE,
          AttendanceStatus.ABSENT,
          AttendanceStatus.EXCUSED,
          AttendanceStatus.SICK,
          AttendanceStatus.LEAVE,
        )
        statuses.chunked(2).forEach { pair ->
          Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            pair.forEach { st ->
              val selected = status == st
              val palette = paletteForStatus(st)
              FilterChip(
                selected = selected,
                enabled = !isFinalized,
                onClick = { status = st },
                label = { Text("${st.code} — ${StringsI18n.statusLabel(st, strings)}", maxLines = 1) },
                modifier = Modifier.weight(1f),
                colors = androidx.compose.material3.FilterChipDefaults.filterChipColors(
                  selectedContainerColor = palette.bg,
                  selectedLabelColor = palette.fg,
                ),
              )
            }
          }
        }

        if (status == AttendanceStatus.LATE) {
          OutlinedTextField(
            value = lateMinutesText,
            enabled = !isFinalized,
            onValueChange = { txt -> lateMinutesText = txt.filter { it.isDigit() }.take(3) },
            label = { Text(strings.lateMinutes) },
            placeholder = { Text("10") },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            modifier = Modifier.fillMaxWidth().testTag("late_minutes_input"),
          )
        }

        OutlinedTextField(
          value = reason,
          enabled = !isFinalized,
          onValueChange = { reason = it },
          label = { Text(strings.reason) },
          singleLine = true,
          modifier = Modifier.fillMaxWidth(),
        )
        OutlinedTextField(
          value = notes,
          enabled = !isFinalized,
          onValueChange = { notes = it },
          label = { Text(strings.notes) },
          maxLines = 2,
          modifier = Modifier.fillMaxWidth(),
        )

        if (onRecordDisruption != null) {
          OutlinedButton(
            onClick = { onRecordDisruption(reason) },
            modifier = Modifier.fillMaxWidth().testTag("cell_record_disruption_button"),
          ) {
            Text(
              "X — ${strings.disruptionTitle}" + if (disruptionCountForCell > 0) " ($disruptionCountForCell)" else "",
              color = MaterialTheme.colorScheme.error,
              fontWeight = FontWeight.Bold,
            )
          }
        }

        if (!isFinalized && existing != null && onFinalize != null) {
          TextButton(
            onClick = { showFinalizeConfirm = true },
            modifier = Modifier.fillMaxWidth().testTag("cell_finalize_button"),
          ) {
            Text("${strings.finalizeLabel} & Lock Record")
          }
        }
      }
    },
    confirmButton = {
      if (!isFinalized) {
        Button(
          onClick = {
            onSave(
              status,
              lateMinutesText.toIntOrNull() ?: 0,
              reason,
              notes,
            )
          },
          modifier = Modifier.testTag("attendance_save_button"),
        ) {
          Text(strings.save)
        }
      } else {
        Button(onClick = onDismiss) { Text("Close") }
      }
    },
    dismissButton = {
      if (!isFinalized) {
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
          TextButton(onClick = { onSave(AttendanceStatus.UNMARKED, 0, "", "") }) {
            Text(strings.clearMark, color = MaterialTheme.colorScheme.error)
          }
          TextButton(onClick = onDismiss) { Text(strings.cancel) }
        }
      }
    },
  )

  if (showFinalizeConfirm && onFinalize != null) {
    AlertDialog(
      onDismissRequest = { showFinalizeConfirm = false },
      title = { Text("Finalize Attendance?") },
      text = {
        Text("Once finalized, ${student.fullName}'s attendance mark for $date (S$shift • $periodLabel) is permanently locked and cannot be edited or deleted.")
      },
      confirmButton = {
        Button(onClick = { showFinalizeConfirm = false; onFinalize() }) {
          Text(strings.finalizeLabel)
        }
      },
      dismissButton = {
        TextButton(onClick = { showFinalizeConfirm = false }) { Text(strings.cancel) }
      },
    )
  }
}

@Composable
fun ImportPreviewDialog(
  preview: ImportPreviewResult,
  strings: UiStrings,
  onToggleRow: (Int) -> Unit,
  onDismiss: () -> Unit,
  onConfirm: () -> Unit,
) {
  val dark = LocalIsDarkTheme.current
  val selectedCount = preview.candidates.count { it.selectedForImport }
  val dupCount = preview.candidates.count { it.isDuplicate }

  AlertDialog(
    onDismissRequest = onDismiss,
    title = {
      Column {
        Text("Import Preview", style = MaterialTheme.typography.titleMedium)
        Text(
          "${preview.sourceName} • ${preview.candidates.size} rows ($dupCount duplicates skipped by default)",
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }
    },
    text = {
      Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (preview.warnings.isNotEmpty()) {
          Surface(
            color = AttendanceColors.late(dark).bg,
            shape = RoundedCornerShape(8.dp),
            modifier = Modifier.fillMaxWidth(),
          ) {
            Text(
              preview.warnings.take(3).joinToString("\n"),
              style = MaterialTheme.typography.bodySmall,
              color = AttendanceColors.late(dark).fg,
              modifier = Modifier.padding(8.dp),
            )
          }
        }
        LazyColumn(
          modifier = Modifier.fillMaxWidth().heightIn(max = 300.dp),
          verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
          items(preview.candidates, key = { it.rowNumber }) { c ->
            Surface(
              shape = RoundedCornerShape(8.dp),
              color = if (c.isDuplicate) AttendanceColors.late(dark).bg.copy(alpha = 0.5f) else MaterialTheme.colorScheme.surfaceVariant,
              border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
              modifier = Modifier.fillMaxWidth().clickable { onToggleRow(c.rowNumber) },
            ) {
              Row(
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
              ) {
                Checkbox(
                  checked = c.selectedForImport,
                  onCheckedChange = { onToggleRow(c.rowNumber) },
                )
                Column(modifier = Modifier.weight(1f)) {
                  Text(c.fullName, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                  Text(
                    "${c.studentCode} • ${c.gradeClass.ifBlank { "-" }} • Room ${c.room.ifBlank { "-" }}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                  )
                  if (c.isDuplicate) {
                    Row(
                      verticalAlignment = Alignment.CenterVertically,
                      horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                      Icon(
                        Icons.Default.Warning,
                        contentDescription = "Duplicate",
                        tint = AttendanceColors.late(dark).fg,
                        modifier = Modifier.size(13.dp),
                      )
                      Text(c.duplicateReason, style = MaterialTheme.typography.labelSmall, color = AttendanceColors.late(dark).fg)
                    }
                  }
                }
                if (!c.isDuplicate) {
                  Icon(
                    Icons.Default.CheckCircle,
                    contentDescription = "New student",
                    tint = AttendanceColors.present(dark).fg,
                    modifier = Modifier.size(18.dp),
                  )
                }
              }
            }
          }
        }
        Spacer(Modifier.height(2.dp))
        Text(
          "Existing records are preserved and a pre-import backup is saved automatically.",
          style = MaterialTheme.typography.labelSmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }
    },
    confirmButton = {
      Button(onClick = onConfirm, enabled = selectedCount > 0) {
        Text("Merge $selectedCount")
      }
    },
    dismissButton = {
      OutlinedButton(onClick = onDismiss) { Text(strings.cancel) }
    },
  )
}

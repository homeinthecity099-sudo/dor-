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
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.MeetingRoom
import androidx.compose.material.icons.filled.SupervisorAccount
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
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.example.cloud.UserRole
import com.example.data.CachedAssignmentEntity
import com.example.data.CachedProfileEntity
import com.example.data.CachedRoomEntity
import com.example.ui.StudyPrepUiState
import com.example.ui.components.EmptyStatePanel

@Composable
fun AdminPanelScreen(
  state: StudyPrepUiState,
  onSaveRoom: (roomNumber: String, floor: String, capacity: Int, notes: String) -> Unit,
  onDeleteRoom: (CachedRoomEntity) -> Unit,
  onUpdateTeacherRole: (CachedProfileEntity, UserRole, Boolean) -> Unit,
  onCreateAssignment: (teacherId: String, studentRemoteId: String?, gradeClass: String, groupName: String, room: String) -> Unit,
  onDeleteAssignment: (CachedAssignmentEntity) -> Unit,
) {
  var tabIndex by remember { mutableIntStateOf(0) }
  var showRoomDialog by remember { mutableStateOf(false) }
  var showAssignDialog by remember { mutableStateOf(false) }

  val isAdmin = state.session?.role == UserRole.ADMIN
  if (!isAdmin) {
    Column(modifier = Modifier.fillMaxSize().padding(16.dp)) {
      EmptyStatePanel(
        title = "Admin access required",
        hint = "Sign in with an Admin account to manage dormitory rooms, teacher roles, and student assignments.",
      )
    }
    return
  }

  Column(modifier = Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
    SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
      listOf("Teachers", "Assignments", "Rooms").forEachIndexed { idx, label ->
        SegmentedButton(
          selected = tabIndex == idx,
          onClick = { tabIndex = idx },
          shape = SegmentedButtonDefaults.itemShape(idx, 3),
        ) { Text(label, maxLines = 1) }
      }
    }

    when (tabIndex) {
      0 -> LazyColumn(
        modifier = Modifier.weight(1f),
        verticalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        if (state.profiles.isEmpty()) {
          item { EmptyStatePanel(title = "No profiles synced yet", hint = "Teachers appear here automatically after registering and syncing.") }
        } else {
          items(state.profiles, key = { it.id }) { profile ->
            val isSelf = profile.id == state.session?.userId
            val role = UserRole.fromDb(profile.role)
            Surface(
              shape = RoundedCornerShape(12.dp),
              color = MaterialTheme.colorScheme.surface,
              border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
              modifier = Modifier.fillMaxWidth(),
            ) {
              Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(
                  modifier = Modifier.fillMaxWidth(),
                  horizontalArrangement = Arrangement.SpaceBetween,
                  verticalAlignment = Alignment.CenterVertically,
                ) {
                  Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.weight(1f)) {
                    Icon(Icons.Default.SupervisorAccount, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                    Column {
                      Text(profile.fullName.ifBlank { profile.email }, style = MaterialTheme.typography.titleSmall)
                      Text(profile.email, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                  }
                  Text(
                    role.name,
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary,
                    fontWeight = FontWeight.Bold,
                  )
                }
                Row(
                  modifier = Modifier.fillMaxWidth(),
                  horizontalArrangement = Arrangement.SpaceBetween,
                  verticalAlignment = Alignment.CenterVertically,
                ) {
                  Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Active", style = MaterialTheme.typography.bodySmall)
                    Switch(
                      checked = profile.isActive,
                      enabled = !isSelf,
                      onCheckedChange = { active -> onUpdateTeacherRole(profile, role, active) },
                    )
                  }
                  OutlinedButton(
                    onClick = {
                      val next = if (role == UserRole.ADMIN) UserRole.TEACHER else UserRole.ADMIN
                      onUpdateTeacherRole(profile, next, profile.isActive)
                    },
                    enabled = !isSelf,
                  ) {
                    Text(if (role == UserRole.ADMIN) "Make Teacher" else "Make Admin")
                  }
                }
              }
            }
          }
        }
      }

      1 -> Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Button(onClick = { showAssignDialog = true }, enabled = state.profiles.isNotEmpty()) {
          Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(18.dp))
          Spacer(Modifier.width(6.dp))
          Text("Assign Students / Class / Room")
        }
        LazyColumn(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
          if (state.assignments.isEmpty()) {
            item { EmptyStatePanel(title = "No assignments yet", hint = "Assign a class, group, room, or specific student to each Teacher.") }
          } else {
            items(state.assignments, key = { it.id }) { a ->
              val teacher = state.profiles.firstOrNull { it.id == a.teacherId }
              val student = state.allStudentsUnscoped.firstOrNull { it.remoteId == a.studentRemoteId }
              val target = listOfNotNull(
                student?.fullName?.let { "Student: $it" },
                a.gradeClass.takeIf(String::isNotBlank)?.let { "Class: $it" },
                a.groupName.takeIf(String::isNotBlank)?.let { "Group: $it" },
                a.room.takeIf(String::isNotBlank)?.let { "Room: $it" },
              ).joinToString(" • ")
              Surface(
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                modifier = Modifier.fillMaxWidth(),
              ) {
                Row(
                  modifier = Modifier.padding(12.dp),
                  verticalAlignment = Alignment.CenterVertically,
                  horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                  Column(modifier = Modifier.weight(1f)) {
                    Text(teacher?.fullName?.ifBlank { teacher.email } ?: a.teacherId, style = MaterialTheme.typography.titleSmall)
                    Text(target.ifBlank { "All assigned" }, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                  }
                  IconButton(onClick = { onDeleteAssignment(a) }) {
                    Icon(Icons.Default.Delete, contentDescription = "Remove assignment", tint = MaterialTheme.colorScheme.error)
                  }
                }
              }
            }
          }
        }
      }

      2 -> Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Button(onClick = { showRoomDialog = true }) {
          Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(18.dp))
          Spacer(Modifier.width(6.dp))
          Text("Add Room")
        }
        LazyColumn(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
          if (state.rooms.isEmpty()) {
            item { EmptyStatePanel(title = "No dormitory rooms yet", hint = "Add dormitory rooms to organize students and teacher assignments.") }
          } else {
            items(state.rooms, key = { it.id }) { room ->
              Surface(
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                modifier = Modifier.fillMaxWidth(),
              ) {
                Row(
                  modifier = Modifier.padding(12.dp),
                  verticalAlignment = Alignment.CenterVertically,
                  horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                  Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.weight(1f)) {
                    Icon(Icons.Default.MeetingRoom, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                    Column {
                      Text("Room ${room.roomNumber}", style = MaterialTheme.typography.titleSmall)
                      Text(
                        "Floor: ${room.floor.ifBlank { "-" }} • Capacity: ${room.capacity} ${room.notes}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                      )
                    }
                  }
                  IconButton(onClick = { onDeleteRoom(room) }) {
                    Icon(Icons.Default.Delete, contentDescription = "Delete room", tint = MaterialTheme.colorScheme.error)
                  }
                }
              }
            }
          }
        }
      }
    }
  }

  if (showRoomDialog) {
    var num by remember { mutableStateOf("") }
    var floor by remember { mutableStateOf("") }
    var cap by remember { mutableStateOf("4") }
    var notes by remember { mutableStateOf("") }
    AlertDialog(
      onDismissRequest = { showRoomDialog = false },
      title = { Text("Add Dormitory Room") },
      text = {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
          OutlinedTextField(value = num, onValueChange = { num = it }, label = { Text("Room Number *") }, singleLine = true, modifier = Modifier.fillMaxWidth())
          Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(value = floor, onValueChange = { floor = it }, label = { Text("Floor") }, singleLine = true, modifier = Modifier.weight(1f))
            OutlinedTextField(value = cap, onValueChange = { cap = it.filter(Char::isDigit).take(3) }, label = { Text("Capacity") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), singleLine = true, modifier = Modifier.weight(1f))
          }
          OutlinedTextField(value = notes, onValueChange = { notes = it }, label = { Text("Notes") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        }
      },
      confirmButton = {
        Button(onClick = { onSaveRoom(num, floor, cap.toIntOrNull() ?: 4, notes); showRoomDialog = false }, enabled = num.isNotBlank()) {
          Text("Save Room")
        }
      },
      dismissButton = { TextButton(onClick = { showRoomDialog = false }) { Text("Cancel") } },
    )
  }

  if (showAssignDialog) {
    var selectedTeacherId by remember { mutableStateOf(state.profiles.firstOrNull { it.role == "teacher" }?.id ?: state.profiles.firstOrNull()?.id.orEmpty()) }
    var cls by remember { mutableStateOf("") }
    var grp by remember { mutableStateOf("") }
    var room by remember { mutableStateOf("") }
    var selectedStudentRemoteId by remember { mutableStateOf<String?>(null) }

    AlertDialog(
      onDismissRequest = { showAssignDialog = false },
      title = { Text("Create Teacher Assignment") },
      text = {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
          Text("Teacher:", style = MaterialTheme.typography.labelLarge)
          Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            state.profiles.forEach { p ->
              FilterChip(
                selected = selectedTeacherId == p.id,
                onClick = { selectedTeacherId = p.id },
                label = { Text(p.fullName.ifBlank { p.email }) },
              )
            }
          }
          OutlinedTextField(value = cls, onValueChange = { cls = it }, label = { Text("Class (e.g. 10A)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
          OutlinedTextField(value = grp, onValueChange = { grp = it }, label = { Text("Group (e.g. Group 1)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
          OutlinedTextField(value = room, onValueChange = { room = it }, label = { Text("Room (e.g. 204)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
          if (state.allStudentsUnscoped.any { !it.remoteId.isNullOrBlank() }) {
            Text("Or specific student:", style = MaterialTheme.typography.labelSmall)
            Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
              FilterChip(selected = selectedStudentRemoteId == null, onClick = { selectedStudentRemoteId = null }, label = { Text("None") })
              state.allStudentsUnscoped.filter { !it.remoteId.isNullOrBlank() }.take(30).forEach { s ->
                FilterChip(
                  selected = selectedStudentRemoteId == s.remoteId,
                  onClick = { selectedStudentRemoteId = s.remoteId },
                  label = { Text(s.fullName, maxLines = 1) },
                )
              }
            }
          }
        }
      },
      confirmButton = {
        val valid = selectedTeacherId.isNotBlank() && (cls.isNotBlank() || grp.isNotBlank() || room.isNotBlank() || !selectedStudentRemoteId.isNullOrBlank())
        Button(
          onClick = {
            onCreateAssignment(selectedTeacherId, selectedStudentRemoteId, cls, grp, room)
            showAssignDialog = false
          },
          enabled = valid,
        ) { Text("Assign") }
      },
      dismissButton = { TextButton(onClick = { showAssignDialog = false }) { Text("Cancel") } },
    )
  }
}

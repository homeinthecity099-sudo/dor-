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
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.ScrollableTabRow
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.example.cloud.UserRole
import com.example.data.AlertRuleEntity
import com.example.data.BehaviorCategoryEntity
import com.example.data.CachedAssignmentEntity
import com.example.data.CachedProfileEntity
import com.example.data.CachedRoomEntity
import com.example.data.DepartureScheduleEntity
import com.example.domain.AlertPeriod
import com.example.domain.BehaviorClassification
import com.example.domain.DateUtils
import com.example.domain.DepartureScheduleCalculator
import com.example.domain.DepartureSession
import com.example.domain.EducatorActivityCalculator
import com.example.domain.EducatorActivityRow
import com.example.domain.EducatorStatus
import com.example.ui.StudyPrepUiState
import com.example.ui.components.EmptyStatePanel
import com.example.ui.theme.DormColors

/**
 * Upgraded Admin Panel with 8 scrollable tabs:
 * Staff, Assignments, Rooms, Departure Schedule (Ҷадвали баромадан),
 * Behavior Categories, Alert Rules, Educator Activity (Фаъолияти мураббиён), Audit History.
 */
@Composable
fun AdminPanelScreen(
  state: StudyPrepUiState,
  onSaveRoom: (roomNumber: String, floor: String, capacity: Int, notes: String) -> Unit,
  onDeleteRoom: (CachedRoomEntity) -> Unit,
  onUpdateTeacherRole: (CachedProfileEntity, UserRole, Boolean) -> Unit,
  onCreateAssignment: (teacherId: String, studentRemoteId: String?, gradeClass: String, groupName: String, room: String) -> Unit,
  onDeleteAssignment: (CachedAssignmentEntity) -> Unit,
  onSaveDepartureSchedule: ((dayOfWeek: Int, session: DepartureSession, scheduledTime: String) -> Unit)? = null,
  onSaveDepartureScheduleV4: ((dayOfWeek: Int, session: DepartureSession, scheduledTime: String, isEnabled: Boolean) -> Unit)? = null,
  onApplyScheduleToDays: ((days: List<Int>, session: DepartureSession, scheduledTime: String, isEnabled: Boolean) -> Unit)? = null,
  onSaveBehaviorCategory: ((BehaviorCategoryEntity) -> Unit)? = null,
  onSaveAlertRule: ((AlertRuleEntity) -> Unit)? = null,
  onOpenStudentProfile: (Long) -> Unit = {},
) {
  val isAdmin = (state.session == null) || (state.session.role == UserRole.ADMIN && state.session.isActive)
  if (!isAdmin) {
    Column(modifier = Modifier.fillMaxSize().padding(16.dp)) {
      EmptyStatePanel(
        title = "Admin access required",
        hint = "Sign in with an active Admin account to manage staff, departure schedules, behavior categories, alert rules, and audit history.",
      )
    }
    return
  }

  var tabIndex by remember { mutableIntStateOf(0) }
  val tabs = listOf(
    "Staff",
    "Assignments",
    "Rooms",
    "Schedule",
    "Behavior Cat.",
    "Alert Rules",
    "Activity",
    "Audit",
  )

  var showRoomDialog by remember { mutableStateOf(false) }
  var showAssignDialog by remember { mutableStateOf(false) }
  var editingSchedule by remember { mutableStateOf<DepartureScheduleEntity?>(null) }
  var showBulkScheduleDialog by remember { mutableStateOf(false) }
  var editingCategory by remember { mutableStateOf<BehaviorCategoryEntity?>(null) }
  var showAddCategoryDialog by remember { mutableStateOf(false) }
  var editingRule by remember { mutableStateOf<AlertRuleEntity?>(null) }
  var selectedActivityRow by remember { mutableStateOf<EducatorActivityRow?>(null) }
  var activityShift by remember { mutableIntStateOf(state.selectedShift) }

  val educatorRows = remember(state.profiles, state.assignments, state.allStudentsUnscoped, state.attendance, state.selectedDate, activityShift) {
    EducatorActivityCalculator.compute(
      date = state.selectedDate,
      shift = activityShift,
      profiles = state.profiles,
      assignments = state.assignments,
      students = state.allStudentsUnscoped,
      attendance = state.attendance,
    )
  }

  Column(modifier = Modifier.fillMaxSize()) {
    ScrollableTabRow(selectedTabIndex = tabIndex, edgePadding = 12.dp) {
      tabs.forEachIndexed { idx, label ->
        Tab(
          selected = tabIndex == idx,
          onClick = { tabIndex = idx },
          text = { Text(label, fontWeight = if (tabIndex == idx) FontWeight.Bold else FontWeight.Normal) },
          modifier = Modifier.testTag("admin_tab_$idx"),
        )
      }
    }

    LazyColumn(
      modifier = Modifier
        .fillMaxSize()
        .testTag("admin_panel_screen"),
      contentPadding = PaddingValues(16.dp),
      verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
      when (tabIndex) {
        0 -> { // Staff
          item {
            Text(
              "Pending approval: ${state.profiles.count { !it.isActive }} • Total accounts: ${state.profiles.size}",
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }
          if (state.profiles.isEmpty()) {
            item { EmptyStatePanel("No staff accounts cached", "Sign in online as Admin to manage educator accounts.") }
          } else {
            items(state.profiles, key = { it.id }) { prof ->
              Card(shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                  Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Column(modifier = Modifier.weight(1f)) {
                      Text(prof.fullName.ifBlank { prof.email }, fontWeight = FontWeight.Bold)
                      Text("${prof.email} • ${prof.role.uppercase()}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Switch(
                      checked = prof.isActive,
                      onCheckedChange = { active -> onUpdateTeacherRole(prof, UserRole.fromDb(prof.role), active) },
                    )
                  }
                  Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                      onClick = {
                        val nextRole = if (UserRole.fromDb(prof.role) == UserRole.ADMIN) UserRole.TEACHER else UserRole.ADMIN
                        onUpdateTeacherRole(prof, nextRole, prof.isActive)
                      },
                      modifier = Modifier.heightIn(min = 48.dp),
                    ) {
                      Text(if (prof.role.equals("admin", true)) "Switch to Teacher" else "Promote to Admin")
                    }
                  }
                }
              }
            }
          }
        }

        1 -> { // Assignments
          item {
            Button(
              onClick = { showAssignDialog = true },
              modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
            ) {
              Icon(Icons.Filled.Add, contentDescription = null)
              Spacer(Modifier.width(6.dp))
              Text("Assign Class / Group / Room")
            }
          }
          if (state.assignments.isEmpty()) {
            item { EmptyStatePanel("No assignments yet", "Assign educators to classes, groups, or rooms.") }
          } else {
            items(state.assignments, key = { it.id }) { a ->
              val teacher = state.profiles.firstOrNull { it.id == a.teacherId }?.fullName ?: a.teacherId
              Card(shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth()) {
                Row(modifier = Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                  Column(modifier = Modifier.weight(1f)) {
                    Text(teacher, fontWeight = FontWeight.Bold)
                    Text(
                      listOfNotNull(
                        a.gradeClass.takeIf(String::isNotBlank)?.let { "Class $it" },
                        a.groupName.takeIf(String::isNotBlank)?.let { "Gr $it" },
                        a.room.takeIf(String::isNotBlank)?.let { "Rm $it" },
                      ).joinToString(" • ").ifBlank { "Specific student" },
                      style = MaterialTheme.typography.bodySmall,
                    )
                  }
                  IconButton(onClick = { onDeleteAssignment(a) }) {
                    Icon(Icons.Filled.Delete, contentDescription = "Delete assignment", tint = DormColors.negativeRed)
                  }
                }
              }
            }
          }
        }

        2 -> { // Rooms
          item {
            Button(
              onClick = { showRoomDialog = true },
              modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
            ) {
              Icon(Icons.Filled.Add, contentDescription = null)
              Spacer(Modifier.width(6.dp))
              Text("Add Dormitory Room")
            }
          }
          if (state.rooms.isEmpty()) {
            item { EmptyStatePanel("No dormitory rooms", "Add rooms so educators can filter by floor and room.") }
          } else {
            items(state.rooms, key = { it.id }) { room ->
              Card(shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth()) {
                Row(modifier = Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                  Column(modifier = Modifier.weight(1f)) {
                    Text("Room ${room.roomNumber}", fontWeight = FontWeight.Bold)
                    Text("Floor ${room.floor.ifBlank { "—" }} • Capacity ${room.capacity}", style = MaterialTheme.typography.bodySmall)
                  }
                  IconButton(onClick = { onDeleteRoom(room) }) {
                    Icon(Icons.Filled.Delete, contentDescription = "Delete room", tint = DormColors.negativeRed)
                  }
                }
              }
            }
          }
        }

        3 -> { // Departure Schedule — Ҷадвали баромадан
          item {
            Card(shape = RoundedCornerShape(16.dp), modifier = Modifier.fillMaxWidth()) {
              Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(state.strings.departureScheduleTitle, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                Text(
                  "Timezone: Asia/Dushanbe • Changes apply to future entries only and NEVER recalculate previously recorded lateness.",
                  style = MaterialTheme.typography.bodySmall,
                  color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Button(
                  onClick = { showBulkScheduleDialog = true },
                  modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("apply_schedule_bulk_button"),
                ) {
                  Icon(Icons.Filled.Schedule, contentDescription = null, modifier = Modifier.size(18.dp))
                  Spacer(Modifier.width(6.dp))
                  Text("Apply One Time to Multiple Days")
                }
              }
            }
          }
          val grouped = state.departureSchedules.groupBy { it.dayOfWeek }.toSortedMap()
          items(grouped.keys.toList()) { day ->
            val itemsForDay = grouped[day].orEmpty().sortedBy { it.session }
            Card(shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth()) {
              Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(DepartureScheduleCalculator.dayName(day, state.settings.language), fontWeight = FontWeight.Bold)
                itemsForDay.forEach { sched ->
                  Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                  ) {
                    Text(
                      "${sched.session}: ${if (sched.isEnabled) sched.scheduledTime else "Disabled (${sched.scheduledTime})"}",
                      style = MaterialTheme.typography.bodyMedium,
                      color = if (sched.isEnabled) MaterialTheme.colorScheme.onSurface else DormColors.negativeRed,
                      modifier = Modifier.weight(1f),
                    )
                    OutlinedButton(
                      onClick = { editingSchedule = sched },
                      modifier = Modifier.heightIn(min = 48.dp),
                    ) {
                      Icon(Icons.Filled.Edit, contentDescription = null, modifier = Modifier.size(16.dp))
                      Spacer(Modifier.width(4.dp))
                      Text("Edit")
                    }
                  }
                }
              }
            }
          }
        }

        4 -> { // Behavior Categories
          item {
            Button(
              onClick = { editingCategory = null; showAddCategoryDialog = true },
              modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("add_behavior_category_button"),
            ) {
              Icon(Icons.Filled.Add, contentDescription = null)
              Spacer(Modifier.width(6.dp))
              Text("Add Behavior Category")
            }
          }
          items(state.behaviorCategories, key = { it.id }) { cat ->
            val isPos = cat.classification == BehaviorClassification.POSITIVE.code
            val accent = if (isPos) DormColors.positiveGreen else DormColors.negativeRed
            Card(shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth()) {
              Row(
                modifier = Modifier.padding(12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
              ) {
                Column(modifier = Modifier.weight(1f)) {
                  Text(cat.nameTj.ifBlank { cat.nameEn }, fontWeight = FontWeight.Bold, color = accent)
                  Text("${cat.nameEn} • ${cat.classification}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Switch(
                  checked = cat.isEnabled,
                  onCheckedChange = { enabled -> onSaveBehaviorCategory?.invoke(cat.copy(isEnabled = enabled)) },
                )
                IconButton(onClick = { editingCategory = cat; showAddCategoryDialog = true }) {
                  Icon(Icons.Filled.Edit, contentDescription = "Rename category")
                }
              }
            }
          }
        }

        5 -> { // Alert Rules
          item {
            Text(
              "Rules automatically generate deduplicated Tajik alerts for Admins (no duplicate spam in the same period).",
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }
          items(state.alertRules, key = { it.id }) { rule ->
            Card(shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth()) {
              Row(
                modifier = Modifier.padding(14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
              ) {
                Column(modifier = Modifier.weight(1f)) {
                  Text(rule.title, fontWeight = FontWeight.Bold)
                  Text("Threshold: ≥ ${rule.threshold} • Period: ${rule.period}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Switch(
                  checked = rule.isEnabled,
                  onCheckedChange = { onSaveAlertRule?.invoke(rule.copy(isEnabled = it)) },
                )
                IconButton(onClick = { editingRule = rule }) {
                  Icon(Icons.Filled.Edit, contentDescription = "Edit alert rule")
                }
              }
            }
          }
        }

        6 -> { // Educator Activity — Фаъолияти мураббиён
          item {
            Text(state.strings.educatorActivityTitle, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(6.dp))
            SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
              SegmentedButton(
                selected = activityShift == 1,
                onClick = { activityShift = 1 },
                shape = SegmentedButtonDefaults.itemShape(0, 2),
              ) { Text(state.strings.shift1) }
              SegmentedButton(
                selected = activityShift == 2,
                onClick = { activityShift = 2 },
                shape = SegmentedButtonDefaults.itemShape(1, 2),
              ) { Text(state.strings.shift2) }
            }
          }
          if (educatorRows.isEmpty()) {
            item { EmptyStatePanel("No educators found", "Sync staff profiles and assignments to monitor daily completion.") }
          } else {
            items(educatorRows, key = { it.educatorId }) { row ->
              val (statusLabel, color) = when (row.status) {
                EducatorStatus.COMPLETED -> state.strings.statusCompletedTj to DormColors.positiveGreen
                EducatorStatus.IN_PROGRESS -> state.strings.statusInProgressTj to DormColors.lateOrangeFg
                EducatorStatus.NOT_STARTED -> state.strings.statusNotStartedTj to DormColors.negativeRed
                EducatorStatus.NO_DATA -> state.strings.statusNoDataTj to DormColors.neutralGray
              }
              Card(
                shape = RoundedCornerShape(14.dp),
                border = BorderStroke(1.dp, color.copy(alpha = 0.45f)),
                modifier = Modifier
                  .fillMaxWidth()
                  .clickable { selectedActivityRow = row }
                  .testTag("educator_activity_${row.educatorId}"),
              ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                  Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text(row.fullName, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                    Surface(shape = RoundedCornerShape(8.dp), color = color.copy(alpha = 0.14f)) {
                      Text(statusLabel, color = color, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold, modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp))
                    }
                  }
                  Text(
                    "Marked: ${row.markedCount}/${row.assignedCount} (${String.format("%.0f", row.completionPercent)}%) • Unmarked: ${row.unmarkedCount}",
                    style = MaterialTheme.typography.bodySmall,
                  )
                  Text(
                    "Assigned: ${listOf(row.assignedClasses, row.assignedGroups, row.assignedRooms).filter(String::isNotBlank).joinToString(" | ").ifBlank { "None" }}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                  )
                  Text(
                    "Last sync: ${DateUtils.formatDisplayDateTime(row.lastSyncAt)}${if (row.completionTimeAt > 0L) " • Completed: ${DateUtils.formatDisplayTime(row.completionTimeAt)}" else ""}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                  )
                }
              }
            }
          }
        }

        7 -> { // Audit History (enriched with device time, server receipt time, origin, correction reason)
          if (state.serverAuditLogs.isEmpty() && state.auditLogs.isEmpty()) {
            item { EmptyStatePanel("No audit entries yet", "Every record creation, finalization, void, and correction is logged.") }
          } else {
            items(state.serverAuditLogs, key = { "srv_${it.id}" }) { log ->
              Card(shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                  Text("${log.action} • ${log.studentName.ifBlank { log.recordType }}", fontWeight = FontWeight.Bold, style = MaterialTheme.typography.bodySmall)
                  Text("By: ${log.actorName} • Origin: ${if (log.syncedFromOffline) "Offline Sync" else "Online"}", style = MaterialTheme.typography.labelSmall)
                  Text(
                    "Server: ${DateUtils.formatDisplayDateTime(log.eventTime)}${if (log.deviceTime > 0L) " • Device: ${DateUtils.formatDisplayDateTime(log.deviceTime)}" else ""}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                  )
                  if (log.previousStatus.isNotBlank() || log.newStatus.isNotBlank()) {
                    Text("${log.previousStatus.ifBlank { "—" }} → ${log.newStatus.ifBlank { "—" }}", style = MaterialTheme.typography.labelSmall)
                  }
                  if (log.correctionReason.isNotBlank()) {
                    Text("Reason: ${log.correctionReason}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                  } else if (log.detail.isNotBlank()) {
                    Text(log.detail, style = MaterialTheme.typography.labelSmall)
                  }
                }
              }
            }
            items(state.auditLogs.take(50), key = { "loc_${it.id}" }) { log ->
              Card(shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                  Text("[Local] ${log.action} • ${log.studentName}", fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.bodySmall)
                  Text("${DateUtils.formatDisplayDateTime(log.timestamp)} • ${log.detail}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
              }
            }
          }
        }
      }
    }
  }

  // --- Dialogs ---

  editingSchedule?.let { sched ->
    var time by remember { mutableStateOf(sched.scheduledTime) }
    var enabled by remember { mutableStateOf(sched.isEnabled) }
    val valid = DepartureScheduleCalculator.isValidTime(time)
    AlertDialog(
      onDismissRequest = { editingSchedule = null },
      title = { Text("${DepartureScheduleCalculator.dayName(sched.dayOfWeek)} (${sched.session})") },
      text = {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
          Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text("Session Enabled")
            Switch(checked = enabled, onCheckedChange = { enabled = it })
          }
          OutlinedTextField(
            value = time,
            onValueChange = { time = it },
            label = { Text("Scheduled Time (HH:mm, Asia/Dushanbe)") },
            singleLine = true,
            isError = !valid,
            modifier = Modifier.fillMaxWidth(),
          )
        }
      },
      confirmButton = {
        Button(
          onClick = {
            val sess = DepartureSession.fromCode(sched.session)
            if (onSaveDepartureScheduleV4 != null) {
              onSaveDepartureScheduleV4(sched.dayOfWeek, sess, time, enabled)
            } else {
              onSaveDepartureSchedule?.invoke(sched.dayOfWeek, sess, time)
            }
            editingSchedule = null
          },
          enabled = valid,
        ) { Text("Save") }
      },
      dismissButton = { TextButton(onClick = { editingSchedule = null }) { Text("Cancel") } },
    )
  }

  if (showBulkScheduleDialog) {
    var session by remember { mutableStateOf(DepartureSession.MORNING) }
    var time by remember { mutableStateOf("07:00") }
    var enabled by remember { mutableStateOf(true) }
    val selectedDays = remember { mutableStateListOf(1, 2, 3, 4, 5) }
    val valid = DepartureScheduleCalculator.isValidTime(time) && selectedDays.isNotEmpty()
    AlertDialog(
      onDismissRequest = { showBulkScheduleDialog = false },
      title = { Text("Apply Schedule to Multiple Days") },
      text = {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
          SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
            SegmentedButton(selected = session == DepartureSession.MORNING, onClick = { session = DepartureSession.MORNING; time = "07:00" }, shape = SegmentedButtonDefaults.itemShape(0, 2)) { Text("Morning") }
            SegmentedButton(selected = session == DepartureSession.EVENING, onClick = { session = DepartureSession.EVENING; time = "21:00" }, shape = SegmentedButtonDefaults.itemShape(1, 2)) { Text("Evening") }
          }
          OutlinedTextField(value = time, onValueChange = { time = it }, label = { Text("Time (HH:mm)") }, singleLine = true, isError = !DepartureScheduleCalculator.isValidTime(time), modifier = Modifier.fillMaxWidth())
          Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text("Enabled")
            Switch(checked = enabled, onCheckedChange = { enabled = it })
          }
          Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            (1..7).forEach { day ->
              val sel = day in selectedDays
              FilterChip(
                selected = sel,
                onClick = { if (sel) selectedDays.remove(day) else selectedDays.add(day) },
                label = { Text(DepartureScheduleCalculator.dayName(day, "en").take(3)) },
              )
            }
          }
        }
      },
      confirmButton = {
        Button(
          onClick = {
            onApplyScheduleToDays?.invoke(selectedDays.toList(), session, time, enabled)
            showBulkScheduleDialog = false
          },
          enabled = valid,
        ) { Text("Apply") }
      },
      dismissButton = { TextButton(onClick = { showBulkScheduleDialog = false }) { Text("Cancel") } },
    )
  }

  if (showAddCategoryDialog) {
    val existing = editingCategory
    var nameTj by remember(existing) { mutableStateOf(existing?.nameTj.orEmpty()) }
    var nameEn by remember(existing) { mutableStateOf(existing?.nameEn.orEmpty()) }
    var cls by remember(existing) { mutableStateOf(BehaviorClassification.fromCode(existing?.classification)) }
    AlertDialog(
      onDismissRequest = { showAddCategoryDialog = false },
      title = { Text(if (existing == null) "New Behavior Category" else "Rename Behavior Category") },
      text = {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
          if (existing == null) {
            SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
              SegmentedButton(selected = cls == BehaviorClassification.POSITIVE, onClick = { cls = BehaviorClassification.POSITIVE }, shape = SegmentedButtonDefaults.itemShape(0, 2)) { Text("Positive") }
              SegmentedButton(selected = cls == BehaviorClassification.NEGATIVE, onClick = { cls = BehaviorClassification.NEGATIVE }, shape = SegmentedButtonDefaults.itemShape(1, 2)) { Text("Negative") }
            }
          }
          OutlinedTextField(value = nameTj, onValueChange = { nameTj = it }, label = { Text("Tajik Label") }, singleLine = true, modifier = Modifier.fillMaxWidth())
          OutlinedTextField(value = nameEn, onValueChange = { nameEn = it }, label = { Text("English Label") }, singleLine = true, modifier = Modifier.fillMaxWidth())
          Text("Historical records keep their original category label snapshot.", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
      },
      confirmButton = {
        Button(
          onClick = {
            val entity = (existing ?: BehaviorCategoryEntity(
              id = "",
              code = "",
              nameEn = nameEn,
              nameTj = nameTj,
              classification = cls.code,
              sortOrder = 99,
            )).copy(nameTj = nameTj, nameEn = nameEn)
            onSaveBehaviorCategory?.invoke(entity)
            showAddCategoryDialog = false
          },
          enabled = nameTj.isNotBlank() || nameEn.isNotBlank(),
        ) { Text("Save") }
      },
      dismissButton = { TextButton(onClick = { showAddCategoryDialog = false }) { Text("Cancel") } },
    )
  }

  editingRule?.let { rule ->
    var threshold by remember { mutableStateOf(rule.threshold.toString()) }
    var period by remember { mutableStateOf(AlertPeriod.fromCode(rule.period)) }
    val num = threshold.toIntOrNull() ?: 0
    AlertDialog(
      onDismissRequest = { editingRule = null },
      title = { Text(rule.title) },
      text = {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
          OutlinedTextField(
            value = threshold,
            onValueChange = { threshold = it },
            label = { Text("Threshold count/minutes") },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
          )
          SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
            AlertPeriod.entries.forEachIndexed { idx, p ->
              SegmentedButton(selected = period == p, onClick = { period = p }, shape = SegmentedButtonDefaults.itemShape(idx, 3)) {
                Text(p.name.lowercase().replaceFirstChar(Char::uppercase))
              }
            }
          }
        }
      },
      confirmButton = {
        Button(
          onClick = { onSaveAlertRule?.invoke(rule.copy(threshold = num, period = period.code)); editingRule = null },
          enabled = num >= 1,
        ) { Text("Save Rule") }
      },
      dismissButton = { TextButton(onClick = { editingRule = null }) { Text("Cancel") } },
    )
  }

  selectedActivityRow?.let { row ->
    AlertDialog(
      onDismissRequest = { selectedActivityRow = null },
      title = { Text("${row.fullName} — Unmarked (${row.unmarkedCount})") },
      text = {
        if (row.unmarkedStudents.isEmpty()) {
          Text("All assigned students are marked for this shift!")
        } else {
          LazyColumn(modifier = Modifier.heightIn(max = 300.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            items(row.unmarkedStudents, key = { it.id }) { s ->
              Surface(
                shape = RoundedCornerShape(10.dp),
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
                modifier = Modifier
                  .fillMaxWidth()
                  .clickable { selectedActivityRow = null; onOpenStudentProfile(s.id) },
              ) {
                Text("${s.fullName} • ${s.gradeClass} (Rm ${s.room.ifBlank { "—" }})", modifier = Modifier.padding(10.dp))
              }
            }
          }
        }
      },
      confirmButton = { TextButton(onClick = { selectedActivityRow = null }) { Text("Close") } },
    )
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
          OutlinedTextField(value = num, onValueChange = { num = it }, label = { Text("Room Number") }, singleLine = true, modifier = Modifier.fillMaxWidth())
          OutlinedTextField(value = floor, onValueChange = { floor = it }, label = { Text("Floor") }, singleLine = true, modifier = Modifier.fillMaxWidth())
          OutlinedTextField(value = cap, onValueChange = { cap = it }, label = { Text("Capacity") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), singleLine = true, modifier = Modifier.fillMaxWidth())
          OutlinedTextField(value = notes, onValueChange = { notes = it }, label = { Text("Notes") }, modifier = Modifier.fillMaxWidth())
        }
      },
      confirmButton = {
        Button(onClick = { onSaveRoom(num.trim(), floor.trim(), cap.toIntOrNull() ?: 4, notes.trim()); showRoomDialog = false }, enabled = num.isNotBlank()) { Text("Save") }
      },
      dismissButton = { TextButton(onClick = { showRoomDialog = false }) { Text("Cancel") } },
    )
  }

  if (showAssignDialog) {
    var teacherId by remember { mutableStateOf(state.profiles.firstOrNull()?.id.orEmpty()) }
    var cls by remember { mutableStateOf("") }
    var grp by remember { mutableStateOf("") }
    var rm by remember { mutableStateOf("") }
    AlertDialog(
      onDismissRequest = { showAssignDialog = false },
      title = { Text("Assign Educator") },
      text = {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
          Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            state.profiles.forEach { p ->
              FilterChip(selected = teacherId == p.id, onClick = { teacherId = p.id }, label = { Text(p.fullName.ifBlank { p.email }) })
            }
          }
          OutlinedTextField(value = cls, onValueChange = { cls = it }, label = { Text("Grade / Class (optional)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
          OutlinedTextField(value = grp, onValueChange = { grp = it }, label = { Text("Group (optional)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
          OutlinedTextField(value = rm, onValueChange = { rm = it }, label = { Text("Room (optional)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        }
      },
      confirmButton = {
        Button(onClick = { onCreateAssignment(teacherId, null, cls, grp, rm); showAssignDialog = false }, enabled = teacherId.isNotBlank() && (cls.isNotBlank() || grp.isNotBlank() || rm.isNotBlank())) { Text("Assign") }
      },
      dismissButton = { TextButton(onClick = { showAssignDialog = false }) { Text("Cancel") } },
    )
  }
}

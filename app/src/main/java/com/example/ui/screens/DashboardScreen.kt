package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AdminPanelSettings
import androidx.compose.material.icons.filled.Assessment
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.CloudDone
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.CloudUpload
import androidx.compose.material.icons.filled.DirectionsWalk
import androidx.compose.material.icons.filled.EventBusy
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material.icons.filled.HelpOutline
import androidx.compose.material.icons.filled.MenuBook
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.PlaylistAddCheck
import androidx.compose.material.icons.filled.ReportProblem
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.ThumbDown
import androidx.compose.material.icons.filled.ThumbUp
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.domain.AppDestination
import com.example.domain.AttendanceCalculator
import com.example.domain.AttendanceStatus
import com.example.domain.BehaviorClassification
import com.example.domain.DashboardFilterType
import com.example.domain.DateUtils
import com.example.domain.EducatorActivityCalculator
import com.example.domain.EducatorStatus
import com.example.ui.StudyPrepUiState
import com.example.ui.theme.DormColors
import com.example.ui.theme.LocalIsDarkTheme

/**
 * Redesigned Admin & Educator Dashboard — Назорати хобгоҳ.
 * Displays header with live sync state & notification bell badge, prominent
 * Late Students — Дермондагон shortcut, 2-column grid of 10 clickable stat cards
 * (each opens its filtered student list), quick actions, filters, and Educator Activity.
 */
@Composable
fun DashboardScreen(
  state: StudyPrepUiState,
  onNavigate: (AppDestination) -> Unit,
  onOpenAddStudent: () -> Unit,
  onCreateBackup: () -> Unit,
  onOpenStudentProfile: (Long) -> Unit = {},
  onFilterSelected: (DashboardFilterType) -> Unit = {},
) {
  val strings = state.strings
  val dark = LocalIsDarkTheme.current
  val isAdmin = state.session?.role?.name == "ADMIN" || state.session == null
  var shiftFilter by remember { mutableStateOf<Int?>(null) }
  var classFilter by remember { mutableStateOf("") }
  var roomFilter by remember { mutableStateOf("") }
  var groupFilter by remember { mutableStateOf("") }
  var activeStatFilter by remember { mutableStateOf(state.dashboardFilter) }

  val filteredStudents = remember(state.students, classFilter, roomFilter, groupFilter) {
    state.activeStudents.filter { s ->
      (classFilter.isBlank() || s.gradeClass == classFilter) &&
        (roomFilter.isBlank() || s.room == roomFilter) &&
        (groupFilter.isBlank() || s.groupName == groupFilter)
    }
  }
  val filteredIds = remember(filteredStudents) { filteredStudents.map { it.id }.toSet() }

  val stats = remember(state.selectedDate, filteredStudents, state.attendance, state.settings, shiftFilter) {
    AttendanceCalculator.calculateDashboardStats(
      date = state.selectedDate,
      activeStudents = filteredStudents,
      allRecords = state.attendance,
      settings = state.settings,
      shiftFilter = shiftFilter,
    )
  }

  val todayDeps = remember(state.departureRecords, state.selectedDate, filteredIds) {
    state.departureRecords.filter { it.date == state.selectedDate && it.studentId in filteredIds && it.lateMinutes > 0 }
  }
  val todayDis = remember(state.disruptionRecords, state.selectedDate, filteredIds) {
    state.disruptionRecords.filter { it.date == state.selectedDate && it.studentId in filteredIds }
  }
  val todayBehPos = remember(state.behaviorRecords, state.selectedDate, filteredIds) {
    state.behaviorRecords.filter {
      it.date == state.selectedDate && it.studentId in filteredIds && !it.isVoided &&
        it.classification == BehaviorClassification.POSITIVE.code
    }
  }
  val todayBehNeg = remember(state.behaviorRecords, state.selectedDate, filteredIds) {
    state.behaviorRecords.filter {
      it.date == state.selectedDate && it.studentId in filteredIds && !it.isVoided &&
        it.classification == BehaviorClassification.NEGATIVE.code
    }
  }
  val todayOnLeaveIds = remember(state.leaveRecords, state.selectedDate, filteredIds) {
    state.leaveRecords.filter {
      it.studentId in filteredIds &&
        it.startDate <= state.selectedDate &&
        (it.actualReturnDate.isBlank() || it.actualReturnDate > state.selectedDate) &&
        it.expectedReturnDate >= state.selectedDate
    }.map { it.studentId }.toSet()
  }

  val dayAttByStudent = remember(state.attendance, state.selectedDate, shiftFilter) {
    state.attendance
      .filter { it.date == state.selectedDate && (shiftFilter == null || it.shift == shiftFilter) }
      .groupBy { it.studentId }
  }

  val presentIds = remember(dayAttByStudent, filteredIds) {
    dayAttByStudent.filter { (id, list) ->
      id in filteredIds && list.any {
        val st = AttendanceStatus.fromCode(it.status)
        st == AttendanceStatus.PRESENT || st == AttendanceStatus.LATE
      }
    }.keys
  }
  val absentIds = remember(dayAttByStudent, filteredIds) {
    dayAttByStudent.filter { (id, list) ->
      id in filteredIds && list.any { AttendanceStatus.fromCode(it.status) == AttendanceStatus.ABSENT }
    }.keys
  }
  val leaveIds = remember(dayAttByStudent, todayOnLeaveIds, filteredIds) {
    todayOnLeaveIds + dayAttByStudent.filter { (id, list) ->
      id in filteredIds && list.any { AttendanceStatus.fromCode(it.status) == AttendanceStatus.LEAVE }
    }.keys
  }
  val markedIds = remember(dayAttByStudent, filteredIds) {
    dayAttByStudent.filter { (id, list) ->
      id in filteredIds && list.any { AttendanceStatus.fromCode(it.status) != AttendanceStatus.UNMARKED }
    }.keys
  }
  val unmarkedIds = remember(filteredIds, markedIds) { filteredIds - markedIds }

  val pendingSyncIds = remember(state.attendance, state.departureRecords, state.disruptionRecords, state.behaviorRecords, filteredIds) {
    buildSet {
      state.attendance.filter { it.syncState != "SYNCED" && it.studentId in filteredIds }.forEach { add(it.studentId) }
      state.departureRecords.filter { it.syncState != "SYNCED" && it.studentId in filteredIds }.forEach { add(it.studentId) }
      state.disruptionRecords.filter { it.syncState != "SYNCED" && it.studentId in filteredIds }.forEach { add(it.studentId) }
      state.behaviorRecords.filter { it.syncState != "SYNCED" && it.studentId in filteredIds }.forEach { add(it.studentId) }
    }
  }

  val educatorRows = remember(state.profiles, state.assignments, state.allStudentsUnscoped, state.attendance, state.selectedDate, state.selectedShift) {
    EducatorActivityCalculator.compute(
      date = state.selectedDate,
      shift = state.selectedShift,
      profiles = state.profiles,
      assignments = state.assignments,
      students = state.allStudentsUnscoped,
      attendance = state.attendance,
    )
  }

  val filteredPreviewStudents = remember(
    activeStatFilter, filteredStudents, presentIds, absentIds, leaveIds, todayDeps, todayDis, todayBehPos, todayBehNeg, unmarkedIds, pendingSyncIds
  ) {
    when (activeStatFilter) {
      DashboardFilterType.ALL -> emptyList()
      DashboardFilterType.PRESENT -> filteredStudents.filter { it.id in presentIds }
      DashboardFilterType.ABSENT -> filteredStudents.filter { it.id in absentIds }
      DashboardFilterType.ON_LEAVE -> filteredStudents.filter { it.id in leaveIds }
      DashboardFilterType.LATE_STUDENTS -> filteredStudents.filter { s -> todayDeps.any { it.studentId == s.id } }
      DashboardFilterType.DISRUPTIONS -> filteredStudents.filter { s -> todayDis.any { it.studentId == s.id } }
      DashboardFilterType.POSITIVE_BEHAVIOR -> filteredStudents.filter { s -> todayBehPos.any { it.studentId == s.id } }
      DashboardFilterType.NEGATIVE_BEHAVIOR -> filteredStudents.filter { s -> todayBehNeg.any { it.studentId == s.id } }
      DashboardFilterType.UNMARKED -> filteredStudents.filter { it.id in unmarkedIds }
      DashboardFilterType.PENDING_SYNC -> filteredStudents.filter { it.id in pendingSyncIds }
    }
  }

  LazyColumn(
    modifier = Modifier
      .fillMaxSize()
      .testTag("dashboard_screen"),
    contentPadding = PaddingValues(16.dp),
    verticalArrangement = Arrangement.spacedBy(12.dp),
  ) {
    // 1. Header: Назорати хобгоҳ + Admin Name + Online/Offline + Notification Bell
    item {
      Card(
        shape = RoundedCornerShape(22.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
        modifier = Modifier.fillMaxWidth(),
      ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
          ) {
            Column(modifier = Modifier.weight(1f)) {
              Text(
                text = strings.dashboardHeaderTitle,
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onPrimaryContainer,
              )
              Text(
                text = "${state.selectedDate} • ${state.session?.fullName?.ifBlank { state.session.email } ?: state.settings.teacherName.ifBlank { "Local Educator" }}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.85f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
              )
            }
            IconButton(
              onClick = { onNavigate(AppDestination.NOTIFICATIONS) },
              modifier = Modifier.testTag("dashboard_notifications_button"),
            ) {
              BadgedBox(
                badge = {
                  if (state.unreadNotificationsCount > 0) {
                    Badge { Text("${state.unreadNotificationsCount}") }
                  }
                }
              ) {
                Icon(
                  imageVector = Icons.Filled.Notifications,
                  contentDescription = strings.notificationsTitle,
                  tint = MaterialTheme.colorScheme.primary,
                )
              }
            }
          }

          Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
          ) {
            Surface(
              shape = RoundedCornerShape(20.dp),
              color = if (state.health.isOnline) {
                if (dark) DormColors.positiveGreenBgDark else DormColors.positiveGreenBgLight
              } else {
                MaterialTheme.colorScheme.surfaceVariant
              },
            ) {
              Row(
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
              ) {
                Icon(
                  imageVector = if (state.health.isOnline) Icons.Filled.CloudDone else Icons.Filled.CloudOff,
                  contentDescription = null,
                  modifier = Modifier.size(14.dp),
                  tint = if (state.health.isOnline) DormColors.positiveGreen else MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                  text = if (state.health.isOnline) "Online" else "Offline",
                  style = MaterialTheme.typography.labelSmall,
                  fontWeight = FontWeight.SemiBold,
                  color = if (state.health.isOnline) DormColors.positiveGreen else MaterialTheme.colorScheme.onSurfaceVariant,
                )
              }
            }
            Text(
              text = "Sync: ${DateUtils.formatDisplayTime(state.health.lastSyncedAt)}",
              style = MaterialTheme.typography.labelSmall,
              color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.8f),
            )
          }

          LinearProgressIndicator(
            progress = {
              if (filteredStudents.isEmpty()) 0f
              else (markedIds.size.toFloat() / filteredStudents.size.toFloat()).coerceIn(0f, 1f)
            },
            modifier = Modifier
              .fillMaxWidth()
              .height(8.dp)
              .clip(RoundedCornerShape(6.dp)),
          )
          Text(
            text = "${strings.rollCallProgress}: ${markedIds.size}/${filteredStudents.size} • ${String.format("%.1f", stats.attendancePercent)}% attendance",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onPrimaryContainer,
          )
        }
      }
    }

    // 2. Prominent Late Students — Дермондагон & Behavior Journal shortcuts
    item {
      Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Button(
          onClick = { onNavigate(AppDestination.LATE_DEPARTURES) },
          shape = RoundedCornerShape(16.dp),
          modifier = Modifier
            .weight(1f)
            .heightIn(min = 56.dp)
            .testTag("dashboard_late_departures_shortcut"),
        ) {
          Icon(Icons.Filled.DirectionsWalk, contentDescription = null, modifier = Modifier.size(20.dp))
          Spacer(Modifier.width(6.dp))
          Column {
            Text("Late Students", fontWeight = FontWeight.Bold, style = MaterialTheme.typography.labelLarge, maxLines = 1)
            Text("Дермондагон", style = MaterialTheme.typography.labelSmall, maxLines = 1)
          }
        }
        OutlinedButton(
          onClick = { onNavigate(AppDestination.BEHAVIOR_JOURNAL) },
          shape = RoundedCornerShape(16.dp),
          modifier = Modifier
            .weight(1f)
            .heightIn(min = 56.dp)
            .testTag("dashboard_behavior_journal_shortcut"),
        ) {
          Icon(Icons.Filled.MenuBook, contentDescription = null, modifier = Modifier.size(20.dp))
          Spacer(Modifier.width(6.dp))
          Column {
            Text("Behavior", fontWeight = FontWeight.Bold, style = MaterialTheme.typography.labelLarge, maxLines = 1)
            Text("Дафтари рафтор", style = MaterialTheme.typography.labelSmall, maxLines = 1)
          }
        }
      }
    }

    // 3. Filters Row
    item {
      Row(
        modifier = Modifier
          .fillMaxWidth()
          .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        FilterChip(
          selected = shiftFilter == null && classFilter.isBlank() && roomFilter.isBlank() && groupFilter.isBlank(),
          onClick = { shiftFilter = null; classFilter = ""; roomFilter = ""; groupFilter = "" },
          label = { Text(strings.all) },
        )
        FilterChip(selected = shiftFilter == 1, onClick = { shiftFilter = if (shiftFilter == 1) null else 1 }, label = { Text(strings.shift1) })
        FilterChip(selected = shiftFilter == 2, onClick = { shiftFilter = if (shiftFilter == 2) null else 2 }, label = { Text(strings.shift2) })
        state.availableClasses.take(5).forEach { c ->
          FilterChip(selected = classFilter == c, onClick = { classFilter = if (classFilter == c) "" else c }, label = { Text(c) })
        }
        state.availableRooms.take(5).forEach { r ->
          FilterChip(selected = roomFilter == r, onClick = { roomFilter = if (roomFilter == r) "" else r }, label = { Text("Rm $r") })
        }
      }
    }

    // 4. 2-Column Clickable Rounded Stat Cards (10 metrics)
    item {
      val cards = listOf(
        StatTileData("Total Students", "${filteredStudents.size}", DormColors.totalBlue, if (dark) DormColors.totalBlueBgDark else DormColors.totalBlueBgLight, Icons.Filled.Groups, DashboardFilterType.ALL),
        StatTileData("Present", "${presentIds.size}", DormColors.positiveGreen, if (dark) DormColors.positiveGreenBgDark else DormColors.positiveGreenBgLight, Icons.Filled.CheckCircle, DashboardFilterType.PRESENT),
        StatTileData("Absent", "${absentIds.size}", DormColors.negativeRed, if (dark) DormColors.negativeRedBgDark else DormColors.negativeRedBgLight, Icons.Filled.Block, DashboardFilterType.ABSENT),
        StatTileData("On Leave", "${leaveIds.size}", DormColors.leavePurple, if (dark) DormColors.leavePurpleBgDark else DormColors.leavePurpleBgLight, Icons.Filled.EventBusy, DashboardFilterType.ON_LEAVE),
        StatTileData("Late Students", "${todayDeps.size}", DormColors.lateOrangeFg, if (dark) DormColors.lateOrangeBgDark else DormColors.lateOrangeBgLight, Icons.Filled.DirectionsWalk, DashboardFilterType.LATE_STUDENTS),
        StatTileData("Disruptions (X)", "${todayDis.size}", DormColors.lateOrangeFg, if (dark) DormColors.lateYellowBgDark else DormColors.lateYellowBgLight, Icons.Filled.ReportProblem, DashboardFilterType.DISRUPTIONS),
        StatTileData("Positive Behav.", "${todayBehPos.size}", DormColors.positiveGreen, if (dark) DormColors.positiveGreenBgDark else DormColors.positiveGreenBgLight, Icons.Filled.ThumbUp, DashboardFilterType.POSITIVE_BEHAVIOR),
        StatTileData("Negative Behav.", "${todayBehNeg.size}", DormColors.negativeRed, if (dark) DormColors.negativeRedBgDark else DormColors.negativeRedBgLight, Icons.Filled.ThumbDown, DashboardFilterType.NEGATIVE_BEHAVIOR),
        StatTileData("Unmarked", "${unmarkedIds.size}", DormColors.neutralGray, if (dark) DormColors.neutralGrayBgDark else DormColors.neutralGrayBgLight, Icons.Filled.HelpOutline, DashboardFilterType.UNMARKED),
        StatTileData("Pending Sync", "${state.health.pendingSyncCount}", DormColors.lateOrangeFg, if (dark) DormColors.lateOrangeBgDark else DormColors.lateOrangeBgLight, Icons.Filled.CloudUpload, DashboardFilterType.PENDING_SYNC),
      )

      Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        cards.chunked(2).forEach { pair ->
          Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            pair.forEach { card ->
              val isSelected = activeStatFilter == card.filter && card.filter != DashboardFilterType.ALL
              Card(
                shape = RoundedCornerShape(18.dp),
                colors = CardDefaults.cardColors(containerColor = card.bg),
                border = BorderStroke(
                  width = if (isSelected) 2.dp else 1.dp,
                  color = if (isSelected) card.tint else card.tint.copy(alpha = 0.25f),
                ),
                modifier = Modifier
                  .weight(1f)
                  .heightIn(min = 84.dp)
                  .clickable {
                    activeStatFilter = if (activeStatFilter == card.filter) DashboardFilterType.ALL else card.filter
                    onFilterSelected(activeStatFilter)
                    if (card.filter == DashboardFilterType.LATE_STUDENTS && activeStatFilter == card.filter) {
                      // Toggle preview list AND allow user to jump right into Late Students screen
                    }
                  }
                  .testTag("stat_card_${card.filter.name.lowercase()}"),
              ) {
                Row(
                  modifier = Modifier.padding(14.dp),
                  verticalAlignment = Alignment.CenterVertically,
                  horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                  Column(modifier = Modifier.weight(1f)) {
                    Text(
                      text = card.title,
                      style = MaterialTheme.typography.labelSmall,
                      color = card.tint.copy(alpha = 0.9f),
                      maxLines = 1,
                      overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                      text = card.value,
                      style = MaterialTheme.typography.headlineSmall,
                      fontWeight = FontWeight.Bold,
                      color = card.tint,
                    )
                  }
                  Icon(card.icon, contentDescription = null, tint = card.tint, modifier = Modifier.size(26.dp))
                }
              }
            }
          }
        }
      }
    }

    // 5. Filtered Student List Preview when any stat card is tapped
    if (activeStatFilter != DashboardFilterType.ALL) {
      item {
        Card(shape = RoundedCornerShape(18.dp), modifier = Modifier.fillMaxWidth()) {
          Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
              modifier = Modifier.fillMaxWidth(),
              horizontalArrangement = Arrangement.SpaceBetween,
              verticalAlignment = Alignment.CenterVertically,
            ) {
              Text(
                text = "Filtered: ${activeStatFilter.name.replace('_', ' ')} (${filteredPreviewStudents.size})",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
              )
              Text(
                text = "Clear",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier
                  .clickable { activeStatFilter = DashboardFilterType.ALL; onFilterSelected(DashboardFilterType.ALL) }
                  .padding(horizontal = 8.dp, vertical = 4.dp),
              )
            }
            if (filteredPreviewStudents.isEmpty()) {
              Text("No students match this filter on ${state.selectedDate}.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            } else {
              filteredPreviewStudents.take(15).forEach { s ->
                Surface(
                  shape = RoundedCornerShape(10.dp),
                  color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                  modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onOpenStudentProfile(s.id) },
                ) {
                  Row(
                    modifier = Modifier.padding(10.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                  ) {
                    Text("${s.fullName} (${s.studentCode})", style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                    Text("${s.gradeClass} • Rm ${s.room.ifBlank { "—" }}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                  }
                }
              }
            }
          }
        }
      }
    }

    // 6. Quick Actions Row
    item {
      Text("Quick Actions", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
      Spacer(Modifier.height(6.dp))
      Row(
        modifier = Modifier
          .fillMaxWidth()
          .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        QuickActionChip("Take Attendance", Icons.Filled.PlaylistAddCheck) { onNavigate(AppDestination.DAILY_SHEET) }
        QuickActionChip("Add Late Student", Icons.Filled.DirectionsWalk) { onNavigate(AppDestination.LATE_DEPARTURES) }
        QuickActionChip("Record Behavior", Icons.Filled.MenuBook) { onNavigate(AppDestination.BEHAVIOR_JOURNAL) }
        QuickActionChip("Student Search", Icons.Filled.Search) { onNavigate(AppDestination.STUDENTS) }
        QuickActionChip("Reports", Icons.Filled.Assessment) { onNavigate(AppDestination.REPORTS) }
        if (isAdmin) {
          QuickActionChip("Admin Panel", Icons.Filled.AdminPanelSettings) { onNavigate(AppDestination.ADMIN_PANEL) }
        }
      }
    }

    // 7. Educator Activity Summary (Admin Panel preview)
    if (isAdmin && educatorRows.isNotEmpty()) {
      item {
        Card(shape = RoundedCornerShape(18.dp), modifier = Modifier.fillMaxWidth()) {
          Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
              modifier = Modifier.fillMaxWidth(),
              horizontalArrangement = Arrangement.SpaceBetween,
              verticalAlignment = Alignment.CenterVertically,
            ) {
              Text(strings.educatorActivityTitle, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
              Text(
                text = "Details",
                color = MaterialTheme.colorScheme.primary,
                style = MaterialTheme.typography.labelMedium,
                modifier = Modifier
                  .clickable { onNavigate(AppDestination.ADMIN_PANEL) }
                  .padding(4.dp),
              )
            }
            educatorRows.take(5).forEach { row ->
              val (label, color) = when (row.status) {
                EducatorStatus.COMPLETED -> strings.statusCompletedTj to DormColors.positiveGreen
                EducatorStatus.IN_PROGRESS -> strings.statusInProgressTj to DormColors.lateOrangeFg
                EducatorStatus.NOT_STARTED -> strings.statusNotStartedTj to DormColors.negativeRed
                EducatorStatus.NO_DATA -> strings.statusNoDataTj to DormColors.neutralGray
              }
              Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
              ) {
                Column(modifier = Modifier.weight(1f)) {
                  Text(row.fullName, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold)
                  Text(
                    "${row.markedCount}/${row.assignedCount} marked (${String.format("%.0f", row.completionPercent)}%)",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                  )
                }
                Surface(shape = RoundedCornerShape(8.dp), color = color.copy(alpha = 0.14f)) {
                  Text(label, color = color, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold, modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp))
                }
              }
            }
          }
        }
      }
    }

    // 8. Risk Attention Footer
    if (stats.criticalStudents > 0 || stats.attentionStudents > 0) {
      item {
        Card(
          shape = RoundedCornerShape(16.dp),
          colors = CardDefaults.cardColors(
            containerColor = if (dark) DormColors.negativeRedBgDark else DormColors.negativeRedBgLight
          ),
          modifier = Modifier
            .fillMaxWidth()
            .clickable { onNavigate(AppDestination.STATISTICS) },
        ) {
          Row(
            modifier = Modifier.padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
          ) {
            Icon(Icons.Filled.Warning, contentDescription = null, tint = DormColors.negativeRed)
            Column(modifier = Modifier.weight(1f)) {
              Text("${stats.criticalStudents} critical • ${stats.attentionStudents} need attention", fontWeight = FontWeight.Bold, color = DormColors.negativeRed)
              Text("Tap to open Statistics & Reports", style = MaterialTheme.typography.labelSmall)
            }
          }
        }
      }
    }
  }
}

private data class StatTileData(
  val title: String,
  val value: String,
  val tint: Color,
  val bg: Color,
  val icon: ImageVector,
  val filter: DashboardFilterType,
)

@Composable
private fun QuickActionChip(label: String, icon: ImageVector, onClick: () -> Unit) {
  Surface(
    shape = RoundedCornerShape(14.dp),
    color = MaterialTheme.colorScheme.surface,
    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.35f)),
    modifier = Modifier
      .heightIn(min = 48.dp)
      .clickable(onClick = onClick),
  ) {
    Row(
      modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
      Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
      Text(label, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
    }
  }
}

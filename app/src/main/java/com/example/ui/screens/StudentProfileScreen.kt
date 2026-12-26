package com.example.ui.screens

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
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
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.EventBusy
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Phone
import androidx.compose.material.icons.filled.ThumbDown
import androidx.compose.material.icons.filled.ThumbUp
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.ScrollableTabRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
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
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.data.StudentEntity
import com.example.domain.AttendanceStatus
import com.example.domain.BehaviorClassification
import com.example.domain.DateUtils
import com.example.domain.PhoneValidator
import com.example.ui.StudyPrepUiState
import com.example.ui.theme.DormColors

/**
 * Individual Student Profile screen with 7 tabs:
 * Overview, Attendance, Late Departures, Behavior, Disruptions, Contacts, History.
 * Parent contact call buttons strictly use Intent.ACTION_DIAL (no CALL_PHONE permission!).
 */
@Composable
fun StudentProfileScreen(
  state: StudyPrepUiState,
  onBack: () -> Unit,
  onUpdateParentContacts: (
    studentId: Long,
    fatherName: String,
    fatherPhone: String,
    motherName: String,
    motherPhone: String,
    emergencyName: String,
    emergencyPhone: String,
    emergencyRelation: String,
  ) -> Unit,
  onRecordLeave: (StudentEntity, String, String, String) -> Unit,
  onMarkLeaveReturned: (Long, String) -> Unit,
) {
  BackHandler { onBack() }

  val context = LocalContext.current
  val isDark = isSystemInDarkTheme()
  val isAdmin = state.session?.role?.name == "ADMIN" || state.session == null
  val student = state.students.firstOrNull { it.id == state.selectedProfileStudentId }
    ?: state.allStudentsUnscoped.firstOrNull { it.id == state.selectedProfileStudentId && isAdmin }

  if (student == null) {
    Column(
      modifier = Modifier
        .fillMaxSize()
        .padding(24.dp),
      verticalArrangement = Arrangement.Center,
      horizontalAlignment = Alignment.CenterHorizontally,
    ) {
      Text("Student profile unavailable.", style = MaterialTheme.typography.titleMedium)
      Spacer(Modifier.height(12.dp))
      Button(onClick = onBack) { Text("Back") }
    }
    return
  }

  var tabIndex by remember { mutableIntStateOf(0) }
  val tabs = listOf("Overview", "Attendance", "Late Dep.", "Behavior", "Disruptions", "Contacts", "History")
  var rangeFilter by remember { mutableIntStateOf(3) } // 0=Today, 1=Week, 2=Month, 3=All
  var showEditContacts by remember { mutableStateOf(false) }
  var showLeaveDialog by remember { mutableStateOf(false) }

  val weekStart = remember(state.selectedDate) { DateUtils.startOfWeek(state.selectedDate) }
  val weekEnd = remember(weekStart) { DateUtils.addDays(weekStart, 6) }
  val monthStart = remember(state.selectedDate) { DateUtils.startOfMonth(state.selectedDate) }
  val monthEnd = remember(state.selectedDate) { DateUtils.endOfMonth(state.selectedDate) }

  fun inRange(date: String): Boolean = when (rangeFilter) {
    0 -> date == state.selectedDate
    1 -> date in weekStart..weekEnd
    2 -> date in monthStart..monthEnd
    else -> true
  }

  val attRecords = remember(state.attendance, student.id, rangeFilter, state.selectedDate) {
    state.attendance.filter { it.studentId == student.id && inRange(it.date) }
      .sortedWith(compareByDescending<com.example.data.AttendanceEntity> { it.date }.thenByDescending { it.shift }.thenByDescending { it.period })
  }
  val depRecords = remember(state.departureRecords, student.id, rangeFilter, state.selectedDate) {
    state.departureRecords.filter { it.studentId == student.id && inRange(it.date) }
      .sortedByDescending { it.date + it.actualTime }
  }
  val behRecords = remember(state.behaviorRecords, student.id, rangeFilter, state.selectedDate) {
    state.behaviorRecords.filter { it.studentId == student.id && inRange(it.date) }
      .sortedByDescending { it.date + it.incidentTime }
  }
  val disRecords = remember(state.disruptionRecords, student.id, rangeFilter, state.selectedDate) {
    state.disruptionRecords.filter { it.studentId == student.id && inRange(it.date) }
      .sortedByDescending { it.recordedAtLocal }
  }
  val timeline = remember(attRecords, depRecords, behRecords, disRecords) {
    buildList {
      attRecords.forEach { add(Triple(it.date + " " + it.period, "Attendance: ${AttendanceStatus.fromCode(it.status).name}", it.recordedByName)) }
      depRecords.forEach { add(Triple(it.date + " " + it.actualTime, "Late Departure: +${it.lateMinutes}m (${it.session})", it.recordedByName)) }
      behRecords.forEach { add(Triple(it.date + " " + it.incidentTime, "Behavior (${it.classification}): ${it.categoryLabel}${if (it.isVoided) " [VOIDED]" else ""}", it.recordedByName)) }
      disRecords.forEach { add(Triple(it.date + " " + DateUtils.formatDisplayTime(it.recordedAtLocal), "Disruption (X): ${it.reason.ifBlank { "Study prep" }}", it.recordedByName)) }
    }.sortedByDescending { it.first }
  }
  val leaveList = remember(state.leaveRecords, student.id) {
    state.leaveRecords.filter { it.studentId == student.id }.sortedByDescending { it.startDate }
  }

  val presentCount = attRecords.count { AttendanceStatus.fromCode(it.status) == AttendanceStatus.PRESENT }
  val lateAttCount = attRecords.count { AttendanceStatus.fromCode(it.status) == AttendanceStatus.LATE }
  val absentCount = attRecords.count { AttendanceStatus.fromCode(it.status) == AttendanceStatus.ABSENT }
  val lateDepCount = depRecords.count { it.lateMinutes > 0 }
  val lateDepMinutes = depRecords.sumOf { it.lateMinutes }
  val posBeh = behRecords.count { !it.isVoided && it.classification == BehaviorClassification.POSITIVE.code }
  val negBeh = behRecords.count { !it.isVoided && it.classification == BehaviorClassification.NEGATIVE.code }
  val disCount = disRecords.size

  val canViewContacts = isAdmin || (state.session?.isActive == true && state.students.any { it.id == student.id })

  LazyColumn(
    modifier = Modifier
      .fillMaxSize()
      .testTag("student_profile_screen"),
    contentPadding = PaddingValues(bottom = 24.dp),
    verticalArrangement = Arrangement.spacedBy(10.dp),
  ) {
    // Header
    item {
      Surface(
        color = MaterialTheme.colorScheme.primaryContainer,
        modifier = Modifier.fillMaxWidth(),
      ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
          Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack, modifier = Modifier.testTag("profile_back_button")) {
              Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
            }
            Column(modifier = Modifier.weight(1f)) {
              Text(
                text = student.fullName,
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
              )
              Text(
                text = "ID: ${student.studentCode} • ${student.gradeClass} • Gr: ${student.groupName.ifBlank { "—" }} • Rm ${student.room.ifBlank { "—" }}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.85f),
              )
            }
          }
          Row(
            modifier = Modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
          ) {
            listOf("Today", "Week", "Month", "All").forEachIndexed { idx, label ->
              FilterChip(
                selected = rangeFilter == idx,
                onClick = { rangeFilter = idx },
                label = { Text(label) },
              )
            }
            OutlinedButton(
              onClick = { showLeaveDialog = true },
              modifier = Modifier.heightIn(min = 48.dp),
            ) {
              Icon(Icons.Filled.EventBusy, contentDescription = null, modifier = Modifier.size(16.dp))
              Spacer(Modifier.width(4.dp))
              Text("Record Leave")
            }
          }
        }
      }
    }

    // 7 Scrollable Tabs
    item {
      ScrollableTabRow(selectedTabIndex = tabIndex, edgePadding = 12.dp) {
        tabs.forEachIndexed { idx, label ->
          Tab(
            selected = tabIndex == idx,
            onClick = { tabIndex = idx },
            text = { Text(label, fontWeight = if (tabIndex == idx) FontWeight.Bold else FontWeight.Normal) },
            modifier = Modifier.testTag("profile_tab_$idx"),
          )
        }
      }
    }

    when (tabIndex) {
      0 -> { // Overview
        item {
          Column(
            modifier = Modifier.padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
          ) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
              MiniKpiTile("Present", "$presentCount", DormColors.positiveGreen, Modifier.weight(1f))
              MiniKpiTile("Absent", "$absentCount", DormColors.negativeRed, Modifier.weight(1f))
              MiniKpiTile("Late Dep.", "$lateDepCount (${lateDepMinutes}m)", DormColors.lateOrangeFg, Modifier.weight(1f))
            }
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
              MiniKpiTile("Disrupt. (X)", "$disCount", DormColors.lateOrangeFg, Modifier.weight(1f))
              MiniKpiTile("Pos. Behav.", "$posBeh", DormColors.positiveGreen, Modifier.weight(1f))
              MiniKpiTile("Neg. Behav.", "$negBeh", DormColors.negativeRed, Modifier.weight(1f))
            }

            // Mini Canvas Bar Chart
            Card(shape = RoundedCornerShape(16.dp), modifier = Modifier.fillMaxWidth()) {
              Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Activity Comparison", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                val bars = listOf(
                  Triple("Present", presentCount, DormColors.positiveGreen),
                  Triple("Absent", absentCount, DormColors.negativeRed),
                  Triple("Late Dep", lateDepCount, DormColors.lateOrangeFg),
                  Triple("X", disCount, DormColors.lateYellowBorder),
                  Triple("+Beh", posBeh, DormColors.positiveGreen),
                  Triple("-Beh", negBeh, DormColors.negativeRed),
                )
                val maxVal = (bars.maxOfOrNull { it.second } ?: 1).coerceAtLeast(1)
                Canvas(
                  modifier = Modifier
                    .fillMaxWidth()
                    .height(110.dp),
                ) {
                  val barWidth = size.width / (bars.size * 1.8f)
                  val gap = (size.width - barWidth * bars.size) / (bars.size + 1)
                  bars.forEachIndexed { idx, (_, value, color) ->
                    val ratio = value.toFloat() / maxVal.toFloat()
                    val h = (size.height - 12f) * ratio
                    val x = gap + idx * (barWidth + gap)
                    drawRoundRect(
                      color = color.copy(alpha = 0.85f),
                      topLeft = Offset(x, size.height - h),
                      size = Size(barWidth, h.coerceAtLeast(4f)),
                      cornerRadius = CornerRadius(8f, 8f),
                    )
                  }
                }
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                  bars.forEach { (label, value, _) ->
                    Text("$label\n$value", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                  }
                }
              }
            }

            if (leaveList.isNotEmpty()) {
              Card(shape = RoundedCornerShape(16.dp), modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                  Text("Leave History", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                  leaveList.take(5).forEach { lv ->
                    Row(
                      modifier = Modifier.fillMaxWidth(),
                      horizontalArrangement = Arrangement.SpaceBetween,
                      verticalAlignment = Alignment.CenterVertically,
                    ) {
                      Column(modifier = Modifier.weight(1f)) {
                        Text("${lv.startDate} → ${lv.expectedReturnDate}", fontWeight = FontWeight.Medium, style = MaterialTheme.typography.bodySmall)
                        if (lv.reason.isNotBlank()) {
                          Text(lv.reason, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                      }
                      if (lv.actualReturnDate.isBlank()) {
                        OutlinedButton(
                          onClick = { onMarkLeaveReturned(lv.id, DateUtils.today()) },
                          modifier = Modifier.heightIn(min = 48.dp),
                        ) { Text("Returned") }
                      } else {
                        Text("Ret: ${lv.actualReturnDate}", style = MaterialTheme.typography.labelSmall, color = DormColors.positiveGreen)
                      }
                    }
                  }
                }
              }
            }
          }
        }
      }

      1 -> { // Attendance
        if (attRecords.isEmpty()) {
          item { EmptyTabNote("No attendance records in this period.") }
        } else {
          items(attRecords, key = { it.id }) { att ->
            ProfileRowCard(
              title = "${att.date} • Shift ${att.shift} • Соати ${att.period}",
              subtitle = "Status: ${AttendanceStatus.fromCode(att.status).name}${if (att.lateMinutes > 0) " (${att.lateMinutes}m)" else ""} • ${att.recordedByName.ifBlank { "Educator" }}",
              note = att.reason.ifBlank { att.notes },
              locked = att.isFinalized,
            )
          }
        }
      }

      2 -> { // Late Departures
        if (depRecords.isEmpty()) {
          item { EmptyTabNote("No late departures recorded in this period.") }
        } else {
          items(depRecords, key = { it.id }) { dep ->
            val sev = DormColors.lateSeverityPalette(dep.lateMinutes, isDark)
            Card(
              shape = RoundedCornerShape(14.dp),
              border = BorderStroke(1.dp, sev.border),
              modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
            ) {
              Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("${dep.date} • ${dep.session} • +${dep.lateMinutes} min", fontWeight = FontWeight.Bold, color = sev.fg)
                Text("Sched: ${dep.scheduledTime} → Actual: ${dep.actualTime}", style = MaterialTheme.typography.bodySmall)
                if (dep.reason.isNotBlank()) Text("Reason: ${dep.reason}", style = MaterialTheme.typography.labelSmall)
              }
            }
          }
        }
      }

      3 -> { // Behavior
        if (behRecords.isEmpty()) {
          item { EmptyTabNote("No behavior journal entries in this period.") }
        } else {
          items(behRecords, key = { it.id }) { beh ->
            val isPos = beh.classification == BehaviorClassification.POSITIVE.code
            val accent = if (isPos) DormColors.positiveGreen else DormColors.negativeRed
            Card(
              shape = RoundedCornerShape(14.dp),
              border = BorderStroke(1.dp, accent.copy(alpha = 0.5f)),
              modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
            ) {
              Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                  Icon(
                    if (isPos) Icons.Filled.ThumbUp else Icons.Filled.ThumbDown,
                    contentDescription = null,
                    tint = accent,
                    modifier = Modifier.size(16.dp),
                  )
                  Text(
                    "${beh.categoryLabel}${if (beh.isVoided) " (VOIDED)" else ""}",
                    fontWeight = FontWeight.Bold,
                    color = accent,
                  )
                }
                Text("${beh.date} • ${beh.incidentTime} • ${beh.recordedByName}", style = MaterialTheme.typography.bodySmall)
                if (beh.notes.isNotBlank()) Text(beh.notes, style = MaterialTheme.typography.labelSmall)
                if (beh.correctionNotes.isNotBlank()) {
                  Text("Admin note: ${beh.correctionNotes}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                }
              }
            }
          }
        }
      }

      4 -> { // Disruptions (X)
        if (disRecords.isEmpty()) {
          item { EmptyTabNote("No study preparation disruptions (X) in this period.") }
        } else {
          items(disRecords, key = { it.id }) { dis ->
            ProfileRowCard(
              title = "X — ${dis.date} • Shift ${dis.shift} • Соати ${dis.period}",
              subtitle = "Time: ${DateUtils.formatDisplayTime(dis.recordedAtLocal)} • ${dis.recordedByName.ifBlank { "Educator" }}",
              note = dis.reason.ifBlank { dis.notes },
              locked = dis.isFinalized,
            )
          }
        }
      }

      5 -> { // Parent Contacts (Телефони волидайн)
        item {
          Column(
            modifier = Modifier.padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
          ) {
            if (!canViewContacts) {
              Surface(
                shape = RoundedCornerShape(14.dp),
                color = MaterialTheme.colorScheme.surfaceVariant,
                modifier = Modifier.fillMaxWidth(),
              ) {
                Text(
                  "Parent contacts are visible only to administrators and assigned educators.",
                  modifier = Modifier.padding(16.dp),
                  style = MaterialTheme.typography.bodySmall,
                )
              }
            } else {
              Text(
                state.strings.parentContactsTitle,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
              )
              Text(
                "Protected: phone numbers are never exported in general attendance reports or notification previews.",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
              )
              ContactCallCard("Father", student.fatherName, student.fatherPhone) { uri ->
                context.startActivity(Intent(Intent.ACTION_DIAL, Uri.parse(uri)))
              }
              ContactCallCard("Mother", student.motherName, student.motherPhone) { uri ->
                context.startActivity(Intent(Intent.ACTION_DIAL, Uri.parse(uri)))
              }
              ContactCallCard(
                label = "Emergency${if (student.emergencyContactRelation.isNotBlank()) " (${student.emergencyContactRelation})" else ""}",
                name = student.emergencyContactName,
                phone = student.emergencyContactPhone,
              ) { uri ->
                context.startActivity(Intent(Intent.ACTION_DIAL, Uri.parse(uri)))
              }
              if (isAdmin) {
                Button(
                  onClick = { showEditContacts = true },
                  modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 50.dp)
                    .testTag("edit_parent_contacts_button"),
                ) {
                  Icon(Icons.Filled.Edit, contentDescription = null, modifier = Modifier.size(18.dp))
                  Spacer(Modifier.width(6.dp))
                  Text("Edit Parent Contacts (Admin)")
                }
              }
            }
          }
        }
      }

      6 -> { // Chronological Unified History Timeline
        if (timeline.isEmpty()) {
          item { EmptyTabNote("No timeline events recorded yet.") }
        } else {
          items(timeline) { (stamp, label, actor) ->
            ProfileRowCard(title = label, subtitle = "$stamp • ${actor.ifBlank { "Staff" }}", note = "", locked = true)
          }
        }
      }
    }
  }

  if (showEditContacts) {
    var fatherName by remember { mutableStateOf(student.fatherName) }
    var fatherPhone by remember { mutableStateOf(student.fatherPhone) }
    var motherName by remember { mutableStateOf(student.motherName) }
    var motherPhone by remember { mutableStateOf(student.motherPhone) }
    var emergName by remember { mutableStateOf(student.emergencyContactName) }
    var emergPhone by remember { mutableStateOf(student.emergencyContactPhone) }
    var emergRel by remember { mutableStateOf(student.emergencyContactRelation) }

    val valid = PhoneValidator.isValid(fatherPhone) && PhoneValidator.isValid(motherPhone) && PhoneValidator.isValid(emergPhone)

    AlertDialog(
      onDismissRequest = { showEditContacts = false },
      title = { Text("Edit Parent Contacts") },
      text = {
        LazyColumn(
          modifier = Modifier.heightIn(max = 380.dp),
          verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          item {
            OutlinedTextField(value = fatherName, onValueChange = { fatherName = it }, label = { Text("Father Name") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            Spacer(Modifier.height(6.dp))
            OutlinedTextField(value = fatherPhone, onValueChange = { fatherPhone = it }, label = { Text("Father Phone (+992...)") }, singleLine = true, isError = !PhoneValidator.isValid(fatherPhone), modifier = Modifier.fillMaxWidth())
            Spacer(Modifier.height(10.dp))
            OutlinedTextField(value = motherName, onValueChange = { motherName = it }, label = { Text("Mother Name") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            Spacer(Modifier.height(6.dp))
            OutlinedTextField(value = motherPhone, onValueChange = { motherPhone = it }, label = { Text("Mother Phone (+992...)") }, singleLine = true, isError = !PhoneValidator.isValid(motherPhone), modifier = Modifier.fillMaxWidth())
            Spacer(Modifier.height(10.dp))
            OutlinedTextField(value = emergName, onValueChange = { emergName = it }, label = { Text("Emergency Contact Name") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            Spacer(Modifier.height(6.dp))
            OutlinedTextField(value = emergPhone, onValueChange = { emergPhone = it }, label = { Text("Emergency Phone (+992...)") }, singleLine = true, isError = !PhoneValidator.isValid(emergPhone), modifier = Modifier.fillMaxWidth())
            Spacer(Modifier.height(6.dp))
            OutlinedTextField(value = emergRel, onValueChange = { emergRel = it }, label = { Text("Relationship (e.g. Uncle)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
          }
        }
      },
      confirmButton = {
        Button(
          onClick = {
            onUpdateParentContacts(student.id, fatherName, fatherPhone, motherName, motherPhone, emergName, emergPhone, emergRel)
            showEditContacts = false
          },
          enabled = valid,
        ) { Text("Save") }
      },
      dismissButton = { TextButton(onClick = { showEditContacts = false }) { Text("Cancel") } },
    )
  }

  if (showLeaveDialog) {
    var start by remember { mutableStateOf(state.selectedDate) }
    var expected by remember { mutableStateOf(DateUtils.addDays(state.selectedDate, 2)) }
    var reason by remember { mutableStateOf("") }
    AlertDialog(
      onDismissRequest = { showLeaveDialog = false },
      title = { Text("Record Student Leave") },
      text = {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
          OutlinedTextField(value = start, onValueChange = { start = it }, label = { Text("Start Date (YYYY-MM-DD)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
          OutlinedTextField(value = expected, onValueChange = { expected = it }, label = { Text("Expected Return (YYYY-MM-DD)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
          OutlinedTextField(value = reason, onValueChange = { reason = it }, label = { Text("Reason (optional)") }, modifier = Modifier.fillMaxWidth())
        }
      },
      confirmButton = {
        Button(
          onClick = { onRecordLeave(student, start.trim(), expected.trim(), reason); showLeaveDialog = false },
          enabled = DateUtils.isValidDate(start.trim()) && DateUtils.isValidDate(expected.trim()) && expected.trim() >= start.trim(),
        ) { Text("Save Leave") }
      },
      dismissButton = { TextButton(onClick = { showLeaveDialog = false }) { Text("Cancel") } },
    )
  }
}

@Composable
private fun MiniKpiTile(label: String, value: String, color: androidx.compose.ui.graphics.Color, modifier: Modifier = Modifier) {
  Card(shape = RoundedCornerShape(14.dp), modifier = modifier) {
    Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
      Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
      Text(value, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = color, maxLines = 1)
    }
  }
}

@Composable
private fun ContactCallCard(label: String, name: String, phone: String, onDial: (String) -> Unit) {
  val dialUri = remember(phone) { PhoneValidator.formatDialUri(phone) }
  Card(shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth()) {
    Row(
      modifier = Modifier.padding(14.dp),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.SpaceBetween,
    ) {
      Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold)
        Text(name.ifBlank { "Not specified" }, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
          Icon(Icons.Filled.Phone, contentDescription = null, modifier = Modifier.size(14.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
          Text(phone.ifBlank { "No phone number" }, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
      }
      if (dialUri != null) {
        Button(
          onClick = { onDial(dialUri) },
          modifier = Modifier.heightIn(min = 48.dp).testTag("dial_${label.lowercase().replace(" ", "_")}"),
        ) {
          Icon(Icons.Filled.Call, contentDescription = "Dial $label", modifier = Modifier.size(18.dp))
          Spacer(Modifier.width(6.dp))
          Text("Call")
        }
      }
    }
  }
}

@Composable
private fun ProfileRowCard(title: String, subtitle: String, note: String, locked: Boolean) {
  Card(shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
    Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
      Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
        Text(title, fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
        if (locked) Icon(Icons.Filled.Lock, contentDescription = "Finalized", modifier = Modifier.size(15.dp), tint = MaterialTheme.colorScheme.primary)
      }
      Text(subtitle, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
      if (note.isNotBlank()) {
        HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.2f))
        Text(note, style = MaterialTheme.typography.bodySmall)
      }
    }
  }
}

@Composable
private fun EmptyTabNote(text: String) {
  Surface(
    shape = RoundedCornerShape(14.dp),
    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
  ) {
    Text(
      text = text,
      style = MaterialTheme.typography.bodySmall,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
      modifier = Modifier.padding(20.dp),
    )
  }
}

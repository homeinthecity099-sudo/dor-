package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.ChevronLeft
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.DoneAll
import androidx.compose.material.icons.filled.FileUpload
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.PersonAdd
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.AttendanceEntity
import com.example.data.StudentEntity
import com.example.domain.AttendanceCalculator
import com.example.domain.AttendanceKey
import com.example.domain.AttendanceStatus
import com.example.domain.DateUtils
import com.example.domain.InstantSearch
import com.example.domain.StringsI18n
import com.example.ui.StudyPrepUiState
import com.example.ui.components.AttendanceCellEditorDialog
import com.example.ui.components.CalendarPickerDialog
import androidx.compose.runtime.mutableLongStateOf
import com.example.domain.ReportRange
import com.example.ui.components.EmptyStatePanel
import com.example.ui.components.InstantSearchBar
import com.example.ui.components.StandingBadge
import com.example.ui.components.paletteForStatus

@Composable
fun DailySheetScreen(
  state: StudyPrepUiState,
  onSelectDate: (String) -> Unit,
  onCreateNewDate: (String, String) -> Unit,
  onSelectShift: (Int) -> Unit,
  onSaveCell: (StudentEntity, Int, AttendanceStatus, Int, String, String) -> Unit,
  onMarkAllPresent: () -> Unit,
  onUndo: () -> Unit,
  onOpenAddStudent: () -> Unit,
  onOpenImportExcel: () -> Unit,
  onMessage: (String) -> Unit,
  onFinalizeCell: ((StudentEntity, Int) -> Unit)? = null,
  onRecordDisruption: ((StudentEntity, Int, String) -> Unit)? = null,
  onOpenStudentProfile: (Long) -> Unit = {},
) {
  val strings = state.strings
  val clipboard = LocalClipboardManager.current

  var searchQuery by remember { mutableStateOf("") }
  var filterStatus by remember { mutableStateOf<AttendanceStatus?>(null) }
  var filterClass by remember { mutableStateOf<String?>(null) }
  var filterRoom by remember { mutableStateOf<String?>(null) }
  var filterGroup by remember { mutableStateOf<String?>(null) }
  var showCalendar by remember { mutableStateOf(false) }
  var showNewDateDialog by remember { mutableStateOf(false) }
  var editingTarget by remember { mutableStateOf<Pair<StudentEntity, Int>?>(null) }
  var disruptionTarget by remember { mutableStateOf<StudentEntity?>(null) }
  var lastDisruptTapMs by remember { mutableLongStateOf(0L) }
  val (weekStart, weekEnd) = remember(state.selectedDate) { DateUtils.rangeFor(ReportRange.WEEKLY, state.selectedDate) }
  val (monthStart, monthEnd) = remember(state.selectedDate) { DateUtils.rangeFor(ReportRange.MONTHLY, state.selectedDate) }

  val stats = remember(state.selectedDate, state.selectedShift, state.students, state.attendance, state.settings) {
    AttendanceCalculator.calculateDashboardStats(
      date = state.selectedDate,
      activeStudents = state.activeStudents,
      allRecords = state.attendance,
      settings = state.settings,
      shiftFilter = state.selectedShift,
    )
  }

  val summaryById = remember(state.students, state.attendance, state.settings) {
    AttendanceCalculator.calculateAllStudentSummaries(state.activeStudents, state.attendance, state.settings)
      .associateBy { it.student.id }
  }

  val filteredStudents = remember(state.students, state.attendanceMap, state.selectedDate, state.selectedShift, searchQuery, filterStatus, filterClass, filterRoom, filterGroup) {
    state.activeStudents.filter { st ->
      val matchQ = InstantSearch.matchesStudent(st, searchQuery)
      val matchClass = filterClass == null || st.gradeClass == filterClass
      val matchRoom = filterRoom == null || st.room == filterRoom
      val matchGroup = filterGroup == null || st.groupName == filterGroup
      val matchStatus = filterStatus == null || run {
        val statuses = (1..3).map { p ->
          AttendanceStatus.fromCode(state.attendanceMap[AttendanceKey(st.id, state.selectedDate, state.selectedShift, p)]?.status)
        }
        if (filterStatus == AttendanceStatus.UNMARKED) {
          statuses.all { it == AttendanceStatus.UNMARKED }
        } else {
          filterStatus in statuses
        }
      }
      matchQ && matchClass && matchRoom && matchGroup && matchStatus
    }
  }

  fun copyAttendanceReport() {
    val sb = StringBuilder()
    sb.appendLine("${state.settings.schoolName} — ${state.selectedDate} (Shift ${state.selectedShift})")
    sb.appendLine("Marked: ${stats.markedStudents}/${stats.totalStudents} | P:${stats.presentStudents} L:${stats.lateStudents} (${stats.totalLateMinutes}m) A:${stats.absentStudents} E:${stats.excusedStudents} S:${stats.sickStudents} O:${stats.leaveStudents}")
    sb.appendLine("---")
    for (s in filteredStudents) {
      val marks = (1..3).joinToString(" | ") { p ->
        val rec = state.attendanceMap[AttendanceKey(s.id, state.selectedDate, state.selectedShift, p)]
        val st = AttendanceStatus.fromCode(rec?.status)
        val extra = if (st == AttendanceStatus.LATE && (rec?.lateMinutes ?: 0) > 0) "(${rec!!.lateMinutes}m)" else ""
        "Соати $p: ${if (st == AttendanceStatus.UNMARKED) "-" else st.code}$extra"
      }
      sb.appendLine("${s.fullName} [${s.gradeClass}/R${s.room}] -> $marks")
    }
    clipboard.setText(AnnotatedString(sb.toString()))
    onMessage("Attendance report copied.")
  }

  LazyColumn(
    modifier = Modifier.fillMaxSize(),
    contentPadding = PaddingValues(16.dp),
    verticalArrangement = Arrangement.spacedBy(10.dp),
  ) {
    // Date & Shift Controls
    item {
      Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
      ) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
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
              modifier = Modifier.weight(1f).testTag("daily_date_picker_button"),
            ) {
              Icon(Icons.Default.CalendarMonth, contentDescription = null, modifier = Modifier.size(18.dp))
              Spacer(Modifier.width(6.dp))
              Text(state.selectedDate, style = MaterialTheme.typography.titleSmall)
            }
            IconButton(onClick = { onSelectDate(DateUtils.addDays(state.selectedDate, 1)) }) {
              Icon(Icons.Default.ChevronRight, contentDescription = "Next date")
            }
            IconButton(onClick = { showNewDateDialog = true }) {
              Icon(Icons.Default.Add, contentDescription = strings.newDate)
            }
          }

          SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
            SegmentedButton(
              selected = state.selectedShift == 1,
              onClick = { onSelectShift(1) },
              shape = SegmentedButtonDefaults.itemShape(0, 2),
            ) {
              Text("${strings.shift1} (${state.settings.shift1Start}-${state.settings.shift1End})", maxLines = 1)
            }
            SegmentedButton(
              selected = state.selectedShift == 2,
              onClick = { onSelectShift(2) },
              shape = SegmentedButtonDefaults.itemShape(1, 2),
            ) {
              Text("${strings.shift2} (${state.settings.shift2Start}-${state.settings.shift2End})", maxLines = 1)
            }
          }

          // Roll Call Progress
          val progress = if (stats.totalStudents == 0) 0f else stats.markedStudents.toFloat() / stats.totalStudents.toFloat()
          LinearProgressIndicator(
            progress = { progress },
            modifier = Modifier.fillMaxWidth().height(7.dp).clip(RoundedCornerShape(4.dp)),
          )
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
          ) {
            Text(
              "${strings.marked}: ${stats.markedStudents}/${stats.totalStudents}",
              style = MaterialTheme.typography.labelMedium,
              color = MaterialTheme.colorScheme.primary,
            )
            Text(
              "${strings.unmarked}: ${stats.unmarkedStudents} • P:${stats.presentStudents} L:${stats.lateStudents} A:${stats.absentStudents}",
              style = MaterialTheme.typography.labelMedium,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }
        }
      }
    }

    // Prominent "Ҳамаро ҳозир кун" Button
    item {
      Button(
        onClick = onMarkAllPresent,
        enabled = state.activeStudents.isNotEmpty(),
        modifier = Modifier.fillMaxWidth().height(52.dp).testTag("mark_all_present_button"),
        colors = ButtonDefaults.buttonColors(
          containerColor = MaterialTheme.colorScheme.primary,
          contentColor = MaterialTheme.colorScheme.onPrimary,
        ),
        shape = RoundedCornerShape(12.dp),
      ) {
        Icon(Icons.Default.DoneAll, contentDescription = null, modifier = Modifier.size(22.dp))
        Spacer(Modifier.width(8.dp))
        Text(
          "${strings.markAllPresent} (${strings.shift1.take(0)}${if (state.selectedShift == 1) strings.shift1 else strings.shift2})",
          style = MaterialTheme.typography.titleSmall,
          fontWeight = FontWeight.Bold,
        )
      }
    }

    // Toolbar Actions (Undo, Copy, Add, Import)
    item {
      Row(
        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        OutlinedButton(onClick = onUndo, enabled = state.canUndo, modifier = Modifier.testTag("undo_button")) {
          Icon(Icons.AutoMirrored.Filled.Undo, contentDescription = null, modifier = Modifier.size(16.dp))
          Spacer(Modifier.width(4.dp))
          Text(strings.undo)
        }
        OutlinedButton(onClick = { copyAttendanceReport() }) {
          Icon(Icons.Default.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
          Spacer(Modifier.width(4.dp))
          Text(strings.copyReport)
        }
        OutlinedButton(onClick = onOpenAddStudent) {
          Icon(Icons.Default.PersonAdd, contentDescription = null, modifier = Modifier.size(16.dp))
          Spacer(Modifier.width(4.dp))
          Text(strings.addStudent)
        }
        OutlinedButton(onClick = onOpenImportExcel) {
          Icon(Icons.Default.FileUpload, contentDescription = null, modifier = Modifier.size(16.dp))
          Spacer(Modifier.width(4.dp))
          Text(strings.importExcel)
        }
      }
    }

    // Search + Filter Chips
    item {
      Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        InstantSearchBar(
          query = searchQuery,
          onQueryChange = { searchQuery = it },
          placeholder = strings.searchStudents,
          testTag = "daily_search_input",
        )
        Row(
          modifier = Modifier.horizontalScroll(rememberScrollState()),
          horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
          FilterChip(
            selected = filterStatus == null,
            onClick = { filterStatus = null },
            label = { Text(strings.all) },
          )
          AttendanceStatus.entries.forEach { st ->
            FilterChip(
              selected = filterStatus == st,
              onClick = { filterStatus = if (filterStatus == st) null else st },
              label = { Text(if (st == AttendanceStatus.UNMARKED) strings.unmarked else "${st.code}") },
            )
          }
        }
        if (state.availableClasses.isNotEmpty() || state.availableRooms.isNotEmpty() || state.availableGroups.isNotEmpty()) {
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
    }

    if (state.activeStudents.isEmpty()) {
      item {
        EmptyStatePanel(
          title = strings.noStudentsTitle,
          hint = strings.noStudentsHint,
          action = {
            Button(onClick = onOpenAddStudent) { Text(strings.addStudent) }
          },
        )
      }
    } else if (filteredStudents.isEmpty()) {
      item {
        EmptyStatePanel(
          title = "No matching students",
          hint = "Try clearing search or filter chips.",
        )
      }
    } else {
      items(filteredStudents, key = { it.id }) { student ->
        val summary = summaryById[student.id]
        val records = (1..3).map { p ->
          state.attendanceMap[AttendanceKey(student.id, state.selectedDate, state.selectedShift, p)]
        }
        val studentDis = state.disruptionRecords.filter { it.studentId == student.id }
        val dayDisruptions = studentDis.count { it.date == state.selectedDate }
        val weekDisruptions = studentDis.count { it.date in weekStart..weekEnd }
        val monthDisruptions = studentDis.count { it.date in monthStart..monthEnd }
        val totalDisruptions = studentDis.size
        StudentAttendanceRowCard(
          student = student,
          records = records,
          standing = summary?.standing,
          strings = strings,
          dayDisruptionCount = dayDisruptions,
          weekDisruptionCount = weekDisruptions,
          monthDisruptionCount = monthDisruptions,
          totalDisruptionCount = totalDisruptions,
          onOpenProfile = { onOpenStudentProfile(student.id) },
          onQuickToggle = { period ->
            val existing = records[period - 1]
            if (existing?.isFinalized == true) {
              onMessage("This attendance cell is finalized and locked.")
            } else {
              val current = AttendanceStatus.fromCode(existing?.status)
              val next = current.nextQuickCycle()
              onSaveCell(student, period, next, if (next == AttendanceStatus.LATE) 5 else 0, existing?.reason.orEmpty(), existing?.notes.orEmpty())
            }
          },
          onOpenEditor = { period ->
            editingTarget = student to period
          },
          onQuickDisruption = if (onRecordDisruption != null) {
            {
              val now = System.currentTimeMillis()
              if (now - lastDisruptTapMs >= 600L) {
                lastDisruptTapMs = now
                disruptionTarget = student
              }
            }
          } else null,
        )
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

  if (showNewDateDialog) {
    CreateNewDateDialog(
      defaultDate = DateUtils.today(),
      onDismiss = { showNewDateDialog = false },
      onCreate = { dateStr, note ->
        onCreateNewDate(dateStr, note)
        showNewDateDialog = false
      },
    )
  }

  editingTarget?.let { (student, period) ->
    val existing = state.attendanceMap[AttendanceKey(student.id, state.selectedDate, state.selectedShift, period)]
    val cellDisCount = state.disruptionRecords.count {
      it.studentId == student.id && it.date == state.selectedDate && it.shift == state.selectedShift && it.period == period
    }
    AttendanceCellEditorDialog(
      student = student,
      date = state.selectedDate,
      shift = state.selectedShift,
      period = period,
      existing = existing,
      strings = strings,
      disruptionCountForCell = cellDisCount,
      onDismiss = { editingTarget = null },
      onSave = { st, mins, reason, notes ->
        onSaveCell(student, period, st, mins, reason, notes)
        editingTarget = null
      },
      onFinalize = if (onFinalizeCell != null) {
        {
          onFinalizeCell(student, period)
          editingTarget = null
        }
      } else null,
      onRecordDisruption = if (onRecordDisruption != null) {
        { reason ->
          onRecordDisruption(student, period, reason)
        }
      } else null,
    )
  }

  disruptionTarget?.let { student ->
    if (onRecordDisruption != null) {
      QuickDisruptionDialog(
        student = student,
        date = state.selectedDate,
        shift = state.selectedShift,
        strings = strings,
        onDismiss = { disruptionTarget = null },
        onSave = { period, reason ->
          onRecordDisruption(student, period, reason)
          disruptionTarget = null
        },
      )
    }
  }
}

@Composable
private fun StudentAttendanceRowCard(
  student: StudentEntity,
  records: List<AttendanceEntity?>,
  standing: com.example.domain.StandingLevel?,
  strings: com.example.domain.UiStrings,
  dayDisruptionCount: Int = 0,
  weekDisruptionCount: Int = 0,
  monthDisruptionCount: Int = 0,
  totalDisruptionCount: Int = 0,
  onOpenProfile: () -> Unit = {},
  onQuickToggle: (Int) -> Unit,
  onOpenEditor: (Int) -> Unit,
  onQuickDisruption: (() -> Unit)? = null,
) {
  Surface(
    shape = RoundedCornerShape(12.dp),
    color = MaterialTheme.colorScheme.surface,
    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
    modifier = Modifier.fillMaxWidth(),
  ) {
    Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
      Row(
        modifier = Modifier
          .fillMaxWidth()
          .clickable { onOpenProfile() },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
      ) {
        Column(modifier = Modifier.weight(1f)) {
          Text(
            student.fullName,
            style = MaterialTheme.typography.titleSmall,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
          )
          Text(
            listOfNotNull(
              student.studentCode,
              student.gradeClass.takeIf(String::isNotBlank)?.let { "${strings.gradeClass} $it" },
              student.room.takeIf(String::isNotBlank)?.let { "${strings.room} $it" },
              student.groupName.takeIf(String::isNotBlank),
            ).joinToString(" • "),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
          )
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
          if (totalDisruptionCount > 0) {
            Surface(
              shape = RoundedCornerShape(6.dp),
              color = MaterialTheme.colorScheme.errorContainer,
            ) {
              Text(
                "X $dayDisruptionCount/$weekDisruptionCount/$monthDisruptionCount/$totalDisruptionCount",
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onErrorContainer,
                modifier = Modifier.padding(horizontal = 6.dp, vertical = 3.dp),
              )
            }
          }
          if (standing != null) {
            StandingBadge(standing, strings)
          }
        }
      }

      // Three independent period cells: Соати 1, Соати 2, Соати 3
      Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        listOf(strings.period1, strings.period2, strings.period3).forEachIndexed { idx, label ->
          val period = idx + 1
          val rec = records[idx]
          val st = AttendanceStatus.fromCode(rec?.status)
          val palette = paletteForStatus(st)
          val extra = when {
            st == AttendanceStatus.LATE && (rec?.lateMinutes ?: 0) > 0 -> "${rec!!.lateMinutes}m"
            !rec?.reason.isNullOrBlank() -> "note"
            else -> ""
          }
          Surface(
            shape = RoundedCornerShape(10.dp),
            color = palette.bg,
            border = BorderStroke(1.dp, palette.border),
            modifier = Modifier
              .weight(1f)
              .height(56.dp)
              .clip(RoundedCornerShape(10.dp))
              .clickable { onOpenEditor(period) }
              .testTag("cell_${student.id}_p$period"),
          ) {
            Column(
              modifier = Modifier.fillMaxSize().padding(horizontal = 6.dp, vertical = 4.dp),
              horizontalAlignment = Alignment.CenterHorizontally,
              verticalArrangement = Arrangement.Center,
            ) {
              Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(label, style = MaterialTheme.typography.labelSmall, color = palette.fg.copy(alpha = 0.85f), maxLines = 1)
                if (rec?.isFinalized == true) {
                  Icon(Icons.Default.Lock, contentDescription = "Finalized", tint = palette.fg, modifier = Modifier.size(11.dp))
                }
              }
              Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
              ) {
                Text(
                  text = if (st == AttendanceStatus.UNMARKED) "—" else st.code,
                  style = MaterialTheme.typography.titleSmall,
                  fontWeight = FontWeight.Bold,
                  color = palette.fg,
                )
                if (extra.isNotEmpty()) {
                  Text(extra, style = MaterialTheme.typography.labelSmall, color = palette.fg)
                }
              }
            }
          }
        }
      }

      // Quick one-tap status row hint
      val hasAnyReason = records.any { !it?.reason.isNullOrBlank() || !it?.notes.isNullOrBlank() }
      if (hasAnyReason) {
        val summaryNote = records.mapIndexedNotNull { idx, r ->
          val txt = listOfNotNull(r?.reason?.takeIf(String::isNotBlank), r?.notes?.takeIf(String::isNotBlank)).joinToString(" - ")
          if (txt.isEmpty()) null else "Соати ${idx + 1}: $txt"
        }.joinToString(" | ")
        Text(summaryNote, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2)
      }
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
      ) {
        listOf(1, 2, 3).forEach { p ->
          val rec = records[p - 1]
          val st = AttendanceStatus.fromCode(rec?.status)
          val locked = rec?.isFinalized == true
          val nextLabel = if (locked) "🔒" else if (st == AttendanceStatus.UNMARKED) "P" else st.nextQuickCycle().code.ifEmpty { "—" }
          Box(
            modifier = Modifier
              .weight(1f)
              .height(48.dp)
              .clip(RoundedCornerShape(8.dp))
              .background(MaterialTheme.colorScheme.surfaceVariant)
              .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(8.dp))
              .clickable(enabled = !locked) { onQuickToggle(p) }
              .padding(horizontal = 4.dp),
            contentAlignment = Alignment.Center,
          ) {
            Text(
              "С$p → $nextLabel",
              style = MaterialTheme.typography.labelMedium,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
              maxLines = 1,
            )
          }
        }
        if (onQuickDisruption != null) {
          Box(
            modifier = Modifier
              .width(52.dp)
              .height(48.dp)
              .clip(RoundedCornerShape(8.dp))
              .background(MaterialTheme.colorScheme.errorContainer)
              .border(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.5f), RoundedCornerShape(8.dp))
              .clickable { onQuickDisruption() }
              .testTag("disruption_btn_${student.id}"),
            contentAlignment = Alignment.Center,
          ) {
            Text(
              "X",
              style = MaterialTheme.typography.titleSmall,
              fontWeight = FontWeight.ExtraBold,
              color = MaterialTheme.colorScheme.onErrorContainer,
            )
          }
        }
      }
    }
  }
}

@Composable
private fun QuickDisruptionDialog(
  student: StudentEntity,
  date: String,
  shift: Int,
  strings: com.example.domain.UiStrings,
  onDismiss: () -> Unit,
  onSave: (period: Int, reason: String) -> Unit,
) {
  var period by remember { mutableStateOf(1) }
  var reason by remember { mutableStateOf("") }
  AlertDialog(
    onDismissRequest = onDismiss,
    title = {
      Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Icon(Icons.Default.Warning, contentDescription = null, tint = MaterialTheme.colorScheme.error)
        Column {
          Text(strings.disruptionTitle, style = MaterialTheme.typography.titleMedium)
          Text("${student.fullName} • $date • Shift $shift", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
      }
    },
    text = {
      Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(
          "Records a separate study-prep disruption incident without changing attendance status.",
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
          listOf(1, 2, 3).forEach { p ->
            FilterChip(
              selected = period == p,
              onClick = { period = p },
              label = { Text("Соати $p") },
              modifier = Modifier.weight(1f),
            )
          }
        }
        OutlinedTextField(
          value = reason,
          onValueChange = { reason = it },
          label = { Text("Reason (optional)") },
          placeholder = { Text("Talking, phone, leaving seat...") },
          singleLine = true,
          modifier = Modifier.fillMaxWidth().testTag("disruption_reason_input"),
        )
      }
    },
    confirmButton = {
      Button(
        onClick = { onSave(period, reason.trim()) },
        colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
        modifier = Modifier.testTag("disruption_save_button"),
      ) {
        Text("Record X")
      }
    },
    dismissButton = {
      TextButton(onClick = onDismiss) { Text(strings.cancel) }
    },
  )
}

@Composable
private fun CreateNewDateDialog(
  defaultDate: String,
  onDismiss: () -> Unit,
  onCreate: (String, String) -> Unit,
) {
  var dateText by remember { mutableStateOf(defaultDate) }
  var noteText by remember { mutableStateOf("") }
  val valid = DateUtils.isValidDate(dateText)

  AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text("Create New Date") },
    text = {
      Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(
          value = dateText,
          onValueChange = { dateText = it },
          label = { Text("Date (YYYY-MM-DD)") },
          isError = !valid,
          singleLine = true,
          modifier = Modifier.fillMaxWidth(),
        )
        OutlinedTextField(
          value = noteText,
          onValueChange = { noteText = it },
          label = { Text("Session note (optional)") },
          singleLine = true,
          modifier = Modifier.fillMaxWidth(),
        )
      }
    },
    confirmButton = {
      Button(onClick = { onCreate(dateText.trim(), noteText.trim()) }, enabled = valid) {
        Text("Open Date")
      }
    },
    dismissButton = {
      TextButton(onClick = onDismiss) { Text("Cancel") }
    },
  )
}

package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.domain.AttendanceCalculator
import com.example.domain.BehaviorClassification
import com.example.domain.DateUtils
import com.example.domain.EducatorActivityCalculator
import com.example.domain.InstantSearch
import com.example.domain.PeriodComparisonSnapshot
import com.example.domain.ReportRange
import com.example.domain.StudentAdvancedStats
import com.example.ui.StudyPrepUiState
import com.example.ui.components.EmptyStatePanel
import com.example.ui.components.InstantSearchBar
import com.example.ui.components.StandingBadge
import com.example.ui.theme.AttendanceColors
import com.example.ui.theme.DormColors
import com.example.ui.theme.LocalIsDarkTheme
import java.util.Locale

@Composable
fun StatisticsScreen(
  state: StudyPrepUiState,
  onOpenStudentProfile: (Long) -> Unit = {},
) {
  val strings = state.strings
  val dark = LocalIsDarkTheme.current

  var searchQuery by remember { mutableStateOf("") }
  var filterClass by remember { mutableStateOf<String?>(null) }
  var filterRoom by remember { mutableStateOf<String?>(null) }
  var filterGroup by remember { mutableStateOf<String?>(null) }
  var filterEducatorId by remember { mutableStateOf<String?>(null) }
  var rangeMode by remember { mutableIntStateOf(0) } // 0=All, 1=Day, 2=Week, 3=Month, 4=Custom
  var customStart by remember { mutableStateOf(DateUtils.addDays(state.selectedDate, -30)) }
  var customEnd by remember { mutableStateOf(state.selectedDate) }
  var sortTab by remember { mutableIntStateOf(0) } // 0=Absences, 1=LateMin, 2=DepLate, 3=X, 4=PosBeh, 5=NegBeh

  val (activeStart, activeEnd) = remember(rangeMode, state.selectedDate, customStart, customEnd) {
    when (rangeMode) {
      1 -> state.selectedDate to state.selectedDate
      2 -> DateUtils.rangeFor(ReportRange.WEEKLY, state.selectedDate)
      3 -> DateUtils.rangeFor(ReportRange.MONTHLY, state.selectedDate)
      4 -> (customStart.takeIf(DateUtils::isValidDate) ?: "") to (customEnd.takeIf(DateUtils::isValidDate) ?: "")
      else -> "" to ""
    }
  }

  val filteredStudents = remember(state.activeStudents, state.assignments, searchQuery, filterClass, filterRoom, filterGroup, filterEducatorId) {
    val educatorAssigned = filterEducatorId?.let { edId ->
      state.assignments.filter { it.teacherId == edId }
    }
    state.activeStudents.filter { st ->
      val matchCls = filterClass == null || st.gradeClass == filterClass
      val matchRoom = filterRoom == null || st.room == filterRoom
      val matchGrp = filterGroup == null || st.groupName == filterGroup
      val matchEdu = educatorAssigned == null || educatorAssigned.any { a ->
        (!a.studentRemoteId.isNullOrBlank() && a.studentRemoteId == st.remoteId) ||
          (a.gradeClass.isNotBlank() && a.gradeClass == st.gradeClass) ||
          (a.groupName.isNotBlank() && a.groupName == st.groupName) ||
          (a.room.isNotBlank() && a.room == st.room)
      }
      matchCls && matchRoom && matchGrp && matchEdu && InstantSearch.matchesStudent(st, searchQuery)
    }
  }

  val rangedBehavior = remember(state.behaviorRecords, activeStart, activeEnd) {
    state.behaviorRecords.filter { b ->
      !b.isVoided &&
        (activeStart.isBlank() || b.date >= activeStart) &&
        (activeEnd.isBlank() || b.date <= activeEnd)
    }
  }
  val posBehByStudent = remember(rangedBehavior) {
    rangedBehavior.filter { it.classification == BehaviorClassification.POSITIVE.name }
      .groupingBy { it.studentId }.eachCount()
  }
  val negBehByStudent = remember(rangedBehavior) {
    rangedBehavior.filter { it.classification == BehaviorClassification.NEGATIVE.name }
      .groupingBy { it.studentId }.eachCount()
  }

  val advancedStats = remember(
    filteredStudents, state.attendance, state.departureRecords, state.disruptionRecords,
    state.settings, activeStart, activeEnd,
  ) {
    AttendanceCalculator.calculateAdvancedStudentStats(
      students = filteredStudents,
      attendance = state.attendance,
      departures = state.departureRecords,
      disruptions = state.disruptionRecords,
      settings = state.settings,
      startDate = activeStart.takeIf(String::isNotBlank),
      endDate = activeEnd.takeIf(String::isNotBlank),
    )
  }

  val comparisons = remember(
    state.selectedDate, filteredStudents, state.attendance, state.departureRecords, state.disruptionRecords,
  ) {
    AttendanceCalculator.calculateWeeklyMonthlyComparison(
      anchorDate = state.selectedDate,
      activeStudentIds = filteredStudents.map { it.id }.toSet(),
      attendance = state.attendance,
      departures = state.departureRecords,
      disruptions = state.disruptionRecords,
    )
  }

  val sortedStats = remember(advancedStats, sortTab, posBehByStudent, negBehByStudent) {
    when (sortTab) {
      0 -> advancedStats.sortedWith(compareByDescending<StudentAdvancedStats> { it.absentCount }.thenByDescending { it.totalAllLateMinutes })
      1 -> advancedStats.sortedWith(compareByDescending<StudentAdvancedStats> { it.totalAllLateMinutes }.thenByDescending { it.absentCount })
      2 -> advancedStats.sortedWith(compareByDescending<StudentAdvancedStats> { it.totalLateDepartures }.thenByDescending { it.totalDepartureLateMinutes })
      3 -> advancedStats.sortedWith(compareByDescending<StudentAdvancedStats> { it.disruptionCount }.thenByDescending { it.absentCount })
      4 -> advancedStats.sortedWith(compareByDescending<StudentAdvancedStats> { posBehByStudent[it.student.id] ?: 0 }.thenByDescending { it.attendancePercent })
      else -> advancedStats.sortedWith(compareByDescending<StudentAdvancedStats> { negBehByStudent[it.student.id] ?: 0 }.thenByDescending { it.disruptionCount })
    }
  }

  val totalAbsences = advancedStats.sumOf { it.absentCount }
  val totalLatePrep = advancedStats.sumOf { it.latePrepCount }
  val totalMorningDep = advancedStats.sumOf { it.morningLateDepartures }
  val totalEveningDep = advancedStats.sumOf { it.eveningLateDepartures }
  val totalDisruptions = advancedStats.sumOf { it.disruptionCount }
  val totalPosBeh = filteredStudents.sumOf { posBehByStudent[it.id] ?: 0 }
  val totalNegBeh = filteredStudents.sumOf { negBehByStudent[it.id] ?: 0 }
  val totalAllLateMin = advancedStats.sumOf { it.totalAllLateMinutes }

  LazyColumn(
    modifier = Modifier.fillMaxSize(),
    contentPadding = PaddingValues(16.dp),
    verticalArrangement = Arrangement.spacedBy(10.dp),
  ) {
    // Search & Date Range Controls
    item {
      Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        InstantSearchBar(
          query = searchQuery,
          onQueryChange = { searchQuery = it },
          placeholder = "Search student, ID, class, group, room...",
          testTag = "stats_search_input",
        )
        SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())) {
          val labels = listOf(strings.all, strings.daily, strings.weekly, strings.monthly, strings.customRange)
          labels.forEachIndexed { idx, lbl ->
            SegmentedButton(
              selected = rangeMode == idx,
              onClick = { rangeMode = idx },
              shape = SegmentedButtonDefaults.itemShape(idx, labels.size),
            ) { Text(lbl, maxLines = 1) }
          }
        }
        if (rangeMode == 4) {
          Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(
              value = customStart,
              onValueChange = { customStart = it.take(10) },
              label = { Text("Start (YYYY-MM-DD)") },
              singleLine = true,
              modifier = Modifier.weight(1f),
            )
            OutlinedTextField(
              value = customEnd,
              onValueChange = { customEnd = it.take(10) },
              label = { Text("End (YYYY-MM-DD)") },
              singleLine = true,
              modifier = Modifier.weight(1f),
            )
          }
        }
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
          state.profiles.filter { it.isActive }.forEach { ed ->
            FilterChip(
              selected = filterEducatorId == ed.id,
              onClick = { filterEducatorId = if (filterEducatorId == ed.id) null else ed.id },
              label = { Text("Edu: ${ed.fullName.ifBlank { ed.email }}", maxLines = 1) },
            )
          }
        }
      }
    }

    // Overview Chart Card (Compose Canvas bar chart — zero extra dependencies)
    item {
      val absentColor = AttendanceColors.absent(dark).fg
      val lateColor = AttendanceColors.late(dark).fg
      val morningColor = Color(0xFF0284C7)
      val eveningColor = Color(0xFF7C3AED)
      val disColor = Color(0xFFDC2626)
      val posColor = DormColors.positiveGreen
      val negColor = DormColors.negativeRed

      val bars = listOf(
        Triple("Absent", totalAbsences, absentColor),
        Triple("Prep L", totalLatePrep, lateColor),
        Triple("AM", totalMorningDep, morningColor),
        Triple("PM", totalEveningDep, eveningColor),
        Triple("X", totalDisruptions, disColor),
        Triple("Beh+", totalPosBeh, posColor),
        Triple("Beh-", totalNegBeh, negColor),
      )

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
            Text("Summary Breakdown", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            Text(
              "Total Late: ${totalAllLateMin}m",
              style = MaterialTheme.typography.labelLarge,
              color = lateColor,
              fontWeight = FontWeight.Bold,
            )
          }
          val maxVal = (bars.maxOfOrNull { it.second } ?: 1).coerceAtLeast(1)
          Canvas(modifier = Modifier.fillMaxWidth().height(130.dp)) {
            val barSlot = size.width / bars.size
            val barW = barSlot * 0.56f
            bars.forEachIndexed { idx, (_, value, color) ->
              val hRatio = value.toFloat() / maxVal.toFloat()
              val barH = (size.height - 16f) * hRatio
              val x = idx * barSlot + (barSlot - barW) / 2f
              val y = size.height - barH - 4f
              drawRoundRect(
                color = color.copy(alpha = 0.14f),
                topLeft = Offset(x, 8f),
                size = Size(barW, size.height - 12f),
                cornerRadius = CornerRadius(10f, 10f),
              )
              if (value > 0) {
                drawRoundRect(
                  color = color,
                  topLeft = Offset(x, y),
                  size = Size(barW, barH.coerceAtLeast(6f)),
                  cornerRadius = CornerRadius(10f, 10f),
                )
              }
            }
          }
          Row(modifier = Modifier.fillMaxWidth()) {
            bars.forEach { (lbl, value, color) ->
              Column(modifier = Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                Text("$value", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold, color = color)
                Text(lbl, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
              }
            }
          }
        }
      }
    }

    // Weekly & Monthly Comparisons
    item {
      Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Weekly & Monthly Comparisons", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
          ComparisonCard(comparisons.thisWeek, Modifier.weight(1f))
          ComparisonCard(comparisons.lastWeek, Modifier.weight(1f))
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
          ComparisonCard(comparisons.thisMonth, Modifier.weight(1f))
          ComparisonCard(comparisons.lastMonth, Modifier.weight(1f))
        }
      }
    }

    // Educator Activity Comparison
    if (state.profiles.isNotEmpty()) {
      item {
        val eduRows = remember(state.selectedDate, state.selectedShift, state.profiles, state.assignments, state.activeStudents, state.attendance) {
          EducatorActivityCalculator.compute(
            date = state.selectedDate,
            shift = state.selectedShift,
            profiles = state.profiles,
            assignments = state.assignments,
            students = state.activeStudents,
            attendance = state.attendance,
          )
        }
        Surface(
          shape = RoundedCornerShape(14.dp),
          color = MaterialTheme.colorScheme.surface,
          border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
          modifier = Modifier.fillMaxWidth(),
        ) {
          Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
              "Educator Activity (${state.selectedDate} • S${state.selectedShift})",
              style = MaterialTheme.typography.titleSmall,
              fontWeight = FontWeight.Bold,
            )
            eduRows.forEach { r ->
              val statusLabel = when (r.status) {
                com.example.domain.EducatorStatus.COMPLETED -> "Анҷом дод"
                com.example.domain.EducatorStatus.IN_PROGRESS -> "Дар ҳоли иҷро"
                com.example.domain.EducatorStatus.NOT_STARTED -> "Ҳанӯз оғоз накардааст"
                com.example.domain.EducatorStatus.NO_DATA -> "Маълумоти нав дастрас нест"
              }
              Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
              ) {
                Text(r.fullName, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                Text(
                  "${r.markedCount}/${r.assignedCount} • $statusLabel",
                  style = MaterialTheme.typography.labelSmall,
                  color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
              }
            }
          }
        }
      }
    }

    // Ranking Tabs
    item {
      Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("Student Rankings (${sortedStats.size})", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        Row(
          modifier = Modifier.horizontalScroll(rememberScrollState()),
          horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
          val tabs = listOf("Absences", "Late Min", "Dep. Late", "X Disr.", "Pos Beh +", "Neg Beh -")
          tabs.forEachIndexed { idx, lbl ->
            FilterChip(
              selected = sortTab == idx,
              onClick = { sortTab = idx },
              label = { Text(lbl, maxLines = 1) },
            )
          }
        }
      }
    }

    if (sortedStats.isEmpty()) {
      item {
        EmptyStatePanel(
          title = "No matching students",
          hint = "Try clearing filters or adding students first.",
        )
      }
    } else {
      itemsIndexed(sortedStats, key = { _, s -> s.student.id }) { idx, st ->
        val posBeh = posBehByStudent[st.student.id] ?: 0
        val negBeh = negBehByStudent[st.student.id] ?: 0
        Surface(
          shape = RoundedCornerShape(12.dp),
          color = MaterialTheme.colorScheme.surface,
          border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
          modifier = Modifier
            .fillMaxWidth()
            .clickable { onOpenStudentProfile(st.student.id) }
            .testTag("stats_student_${st.student.id}"),
        ) {
          Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(
              modifier = Modifier.fillMaxWidth(),
              horizontalArrangement = Arrangement.SpaceBetween,
              verticalAlignment = Alignment.CenterVertically,
            ) {
              Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                Text(
                  "#${idx + 1}",
                  style = MaterialTheme.typography.labelLarge,
                  fontWeight = FontWeight.Bold,
                  color = MaterialTheme.colorScheme.primary,
                )
                Spacer(Modifier.width(8.dp))
                Column(modifier = Modifier.weight(1f)) {
                  Text(
                    st.student.fullName,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                  )
                  Text(
                    "${st.student.studentCode} • ${st.student.gradeClass.ifBlank { "-" }} • R${st.student.room.ifBlank { "-" }}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                  )
                }
              }
              StandingBadge(st.standing, strings)
            }
            Text(
              "Att: ${String.format(Locale.US, "%.0f%%", st.attendancePercent)} • A:${st.absentCount} • PrepL:${st.latePrepCount} (${st.latePrepMinutes}m) • DepAM:${st.morningLateDepartures} DepPM:${st.eveningLateDepartures} (${st.totalDepartureLateMinutes}m) • X:${st.disruptionCount} • Beh +$posBeh/-$negBeh",
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }
        }
      }
    }
  }
}

@Composable
private fun ComparisonCard(snap: PeriodComparisonSnapshot, modifier: Modifier = Modifier) {
  Surface(
    modifier = modifier,
    shape = RoundedCornerShape(12.dp),
    color = MaterialTheme.colorScheme.surface,
    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
  ) {
    Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
      Text(snap.label, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
      Text(
        "${snap.startDate} → ${snap.endDate}",
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        maxLines = 1,
      )
      Text(
        "Att: ${String.format(Locale.US, "%.0f%%", snap.attendancePercent)} • A:${snap.absences}",
        style = MaterialTheme.typography.bodySmall,
        fontWeight = FontWeight.SemiBold,
      )
      Text(
        "Late: ${snap.latePrepCount + snap.lateDepartures} (${snap.totalLateMinutes}m) • X:${snap.disruptions}",
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
    }
  }
}

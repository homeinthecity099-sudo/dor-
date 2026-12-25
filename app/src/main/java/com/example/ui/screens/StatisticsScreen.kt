package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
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
import com.example.domain.DateUtils
import com.example.domain.InstantSearch
import com.example.domain.PeriodComparisonSnapshot
import com.example.domain.ReportRange
import com.example.domain.StudentAdvancedStats
import com.example.ui.StudyPrepUiState
import com.example.ui.components.EmptyStatePanel
import com.example.ui.components.StandingBadge
import com.example.ui.theme.AttendanceColors
import com.example.ui.theme.LocalIsDarkTheme
import java.util.Locale

@Composable
fun StatisticsScreen(state: StudyPrepUiState) {
  val strings = state.strings
  val dark = LocalIsDarkTheme.current

  var searchQuery by remember { mutableStateOf("") }
  var filterClass by remember { mutableStateOf<String?>(null) }
  var filterRoom by remember { mutableStateOf<String?>(null) }
  var filterGroup by remember { mutableStateOf<String?>(null) }
  var rangeMode by remember { mutableIntStateOf(0) } // 0=All, 1=Week, 2=Month, 3=Custom
  var customStart by remember { mutableStateOf(DateUtils.addDays(state.selectedDate, -30)) }
  var customEnd by remember { mutableStateOf(state.selectedDate) }
  var sortTab by remember { mutableIntStateOf(0) } // 0=Absences, 1=LateMin, 2=Departures, 3=Disruptions

  val (activeStart, activeEnd) = remember(rangeMode, state.selectedDate, customStart, customEnd) {
    when (rangeMode) {
      1 -> DateUtils.rangeFor(ReportRange.WEEKLY, state.selectedDate)
      2 -> DateUtils.rangeFor(ReportRange.MONTHLY, state.selectedDate)
      3 -> (customStart.takeIf(DateUtils::isValidDate) ?: "") to (customEnd.takeIf(DateUtils::isValidDate) ?: "")
      else -> "" to ""
    }
  }

  val filteredStudents = remember(state.activeStudents, searchQuery, filterClass, filterRoom, filterGroup) {
    state.activeStudents.filter { st ->
      val matchCls = filterClass == null || st.gradeClass == filterClass
      val matchRoom = filterRoom == null || st.room == filterRoom
      val matchGrp = filterGroup == null || st.groupName == filterGroup
      matchCls && matchRoom && matchGrp && InstantSearch.matchesStudent(st, searchQuery)
    }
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

  val sortedStats = remember(advancedStats, sortTab) {
    when (sortTab) {
      0 -> advancedStats.sortedWith(compareByDescending<StudentAdvancedStats> { it.absentCount }.thenByDescending { it.totalAllLateMinutes })
      1 -> advancedStats.sortedWith(compareByDescending<StudentAdvancedStats> { it.totalAllLateMinutes }.thenByDescending { it.absentCount })
      2 -> advancedStats.sortedWith(compareByDescending<StudentAdvancedStats> { it.totalLateDepartures }.thenByDescending { it.totalDepartureLateMinutes })
      else -> advancedStats.sortedWith(compareByDescending<StudentAdvancedStats> { it.disruptionCount }.thenByDescending { it.absentCount })
    }
  }

  val totalAbsences = advancedStats.sumOf { it.absentCount }
  val totalLatePrep = advancedStats.sumOf { it.latePrepCount }
  val totalMorningDep = advancedStats.sumOf { it.morningLateDepartures }
  val totalEveningDep = advancedStats.sumOf { it.eveningLateDepartures }
  val totalDisruptions = advancedStats.sumOf { it.disruptionCount }
  val totalExcused = advancedStats.sumOf { it.excusedCount }
  val totalAllLateMin = advancedStats.sumOf { it.totalAllLateMinutes }

  LazyColumn(
    modifier = Modifier.fillMaxSize(),
    contentPadding = PaddingValues(16.dp),
    verticalArrangement = Arrangement.spacedBy(10.dp),
  ) {
    // Search & Date Range Controls
    item {
      Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(
          value = searchQuery,
          onValueChange = { searchQuery = it },
          placeholder = { Text("Search student, ID, class, group, room...") },
          leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
          singleLine = true,
          modifier = Modifier.fillMaxWidth().testTag("stats_search_input"),
        )
        SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
          val labels = listOf(strings.all, strings.weekly, strings.monthly, strings.customRange)
          labels.forEachIndexed { idx, lbl ->
            SegmentedButton(
              selected = rangeMode == idx,
              onClick = { rangeMode = idx },
              shape = SegmentedButtonDefaults.itemShape(idx, labels.size),
            ) { Text(lbl, maxLines = 1) }
          }
        }
        if (rangeMode == 3) {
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
        }
      }
    }

    // Overview Chart Card (Compose Canvas bar chart — zero extra dependencies)
    item {
      val absentColor = AttendanceColors.absent(dark).fg
      val lateColor = AttendanceColors.late(dark).fg
      val excusedColor = AttendanceColors.excused(dark).fg
      val morningColor = Color(0xFF0284C7)
      val eveningColor = Color(0xFF7C3AED)
      val disColor = Color(0xFFDC2626)

      val bars = listOf(
        Triple("Absent", totalAbsences, absentColor),
        Triple("Prep Late", totalLatePrep, lateColor),
        Triple("AM Dep", totalMorningDep, morningColor),
        Triple("PM Dep", totalEveningDep, eveningColor),
        Triple("Excused", totalExcused, excusedColor),
        Triple("X Disr.", totalDisruptions, disColor),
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

    // Ranking Tabs
    item {
      Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("Student Rankings (${sortedStats.size})", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
          val tabs = listOf("Absences", "Late Min", "Dep. Late", "X Disr.")
          tabs.forEachIndexed { idx, lbl ->
            SegmentedButton(
              selected = sortTab == idx,
              onClick = { sortTab = idx },
              shape = SegmentedButtonDefaults.itemShape(idx, tabs.size),
            ) { Text(lbl, maxLines = 1) }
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
        Surface(
          shape = RoundedCornerShape(12.dp),
          color = MaterialTheme.colorScheme.surface,
          border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
          modifier = Modifier.fillMaxWidth(),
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
              "Att: ${String.format(Locale.US, "%.0f%%", st.attendancePercent)} • A:${st.absentCount} • E:${st.excusedCount} • PrepL:${st.latePrepCount} (${st.latePrepMinutes}m) • DepAM:${st.morningLateDepartures} DepPM:${st.eveningLateDepartures} (${st.totalDepartureLateMinutes}m) • X:${st.disruptionCount}",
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

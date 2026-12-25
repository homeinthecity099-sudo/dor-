package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccessTime
import androidx.compose.material.icons.filled.Backup
import androidx.compose.material.icons.filled.BarChart
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.DirectionsWalk
import androidx.compose.material.icons.filled.EventBusy
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material.icons.filled.MedicalServices
import androidx.compose.material.icons.filled.Percent
import androidx.compose.material.icons.filled.PersonAdd
import androidx.compose.material.icons.filled.PlaylistAddCheck
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.TableChart
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.domain.AppDestination
import com.example.domain.AttendanceCalculator
import com.example.domain.StandingLevel
import com.example.ui.StudyPrepUiState
import com.example.ui.components.EmptyStatePanel
import com.example.ui.components.StandingBadge
import com.example.ui.theme.AttendanceColors
import com.example.ui.theme.LocalIsDarkTheme
import java.util.Locale

@Composable
fun DashboardScreen(
  state: StudyPrepUiState,
  onNavigate: (AppDestination) -> Unit,
  onOpenAddStudent: () -> Unit,
  onCreateBackup: () -> Unit,
) {
  val strings = state.strings
  val dark = LocalIsDarkTheme.current
  val stats = remember(state.selectedDate, state.students, state.attendance, state.settings) {
    AttendanceCalculator.calculateDashboardStats(
      date = state.selectedDate,
      activeStudents = state.activeStudents,
      allRecords = state.attendance,
      settings = state.settings,
      shiftFilter = null,
    )
  }
  val flaggedStudents = remember(state.students, state.attendance, state.settings) {
    AttendanceCalculator.calculateAllStudentSummaries(state.activeStudents, state.attendance, state.settings)
      .filter { it.standing != StandingLevel.NORMAL }
      .sortedWith(compareByDescending<com.example.domain.StudentSummary> { it.standing.ordinal }.thenByDescending { it.absentPeriods }.thenByDescending { it.totalLateMinutes })
  }
  val activeIds = remember(state.students) { state.activeStudents.map { it.id }.toSet() }
  val todayDeparturesLate = remember(state.departureRecords, state.selectedDate, activeIds) {
    state.departureRecords.filter { it.date == state.selectedDate && it.studentId in activeIds && it.lateMinutes > 0 }
  }
  val todayDisruptions = remember(state.disruptionRecords, state.selectedDate, activeIds) {
    state.disruptionRecords.filter { it.date == state.selectedDate && it.studentId in activeIds }
  }

  LazyColumn(
    modifier = Modifier.fillMaxSize(),
    contentPadding = PaddingValues(16.dp),
    verticalArrangement = Arrangement.spacedBy(12.dp),
  ) {
    // Summary Hero Strip
    item {
      Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.fillMaxWidth(),
      ) {
        Column(modifier = Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
          ) {
            Column(modifier = Modifier.weight(1f)) {
              Text(
                state.settings.schoolName,
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onPrimary,
              )
              Text(
                "${state.selectedDate} • ${strings.shift1} ${state.settings.shift1Start}-${state.settings.shift1End} / ${strings.shift2} ${state.settings.shift2Start}-${state.settings.shift2End}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onPrimary.copy(alpha = 0.85f),
              )
            }
            Text(
              String.format(Locale.US, "%.0f%%", stats.attendancePercent),
              style = MaterialTheme.typography.headlineLarge,
              color = MaterialTheme.colorScheme.onPrimary,
            )
          }
          val progress = if (stats.totalStudents == 0) 0f else stats.markedStudents.toFloat() / stats.totalStudents.toFloat()
          LinearProgressIndicator(
            progress = { progress },
            modifier = Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(4.dp)),
            color = MaterialTheme.colorScheme.onPrimary,
            trackColor = MaterialTheme.colorScheme.onPrimary.copy(alpha = 0.25f),
          )
          Text(
            "${strings.rollCallProgress}: ${stats.markedStudents}/${stats.totalStudents} ${strings.marked.lowercase()} (${stats.unmarkedStudents} ${strings.unmarked.lowercase()})",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onPrimary.copy(alpha = 0.9f),
          )
        }
      }
    }

    // Quick Actions
    item {
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        Button(
          onClick = { onNavigate(AppDestination.DAILY_SHEET) },
          modifier = Modifier.weight(1f).testTag("dash_open_daily_button"),
        ) {
          Icon(Icons.Default.PlaylistAddCheck, contentDescription = null, modifier = Modifier.size(18.dp))
          Spacer(Modifier.width(6.dp))
          Text(strings.navDaily, maxLines = 1)
        }
        OutlinedButton(
          onClick = onOpenAddStudent,
          modifier = Modifier.weight(1f).testTag("dash_add_student_button"),
        ) {
          Icon(Icons.Default.PersonAdd, contentDescription = null, modifier = Modifier.size(18.dp))
          Spacer(Modifier.width(6.dp))
          Text(strings.addStudent, maxLines = 1)
        }
      }
    }

    // KPI Grid (all 10 required metrics)
    item {
      Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
          KpiCard(
            label = strings.totalStudents,
            value = stats.totalStudents.toString(),
            icon = Icons.Default.Groups,
            bg = MaterialTheme.colorScheme.surface,
            accent = MaterialTheme.colorScheme.primary,
            modifier = Modifier.weight(1f),
          )
          KpiCard(
            label = strings.attendanceRate,
            value = if (stats.markedStudents == 0) "—" else String.format(Locale.US, "%.1f%%", stats.attendancePercent),
            icon = Icons.Default.Percent,
            bg = MaterialTheme.colorScheme.surface,
            accent = MaterialTheme.colorScheme.primary,
            modifier = Modifier.weight(1f),
          )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
          KpiCard(
            label = strings.present,
            value = stats.presentStudents.toString(),
            icon = Icons.Default.CheckCircle,
            bg = AttendanceColors.present(dark).bg,
            accent = AttendanceColors.present(dark).fg,
            modifier = Modifier.weight(1f),
          )
          KpiCard(
            label = strings.late,
            value = stats.lateStudents.toString(),
            icon = Icons.Default.AccessTime,
            bg = AttendanceColors.late(dark).bg,
            accent = AttendanceColors.late(dark).fg,
            modifier = Modifier.weight(1f),
          )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
          KpiCard(
            label = strings.absent,
            value = stats.absentStudents.toString(),
            icon = Icons.Default.EventBusy,
            bg = AttendanceColors.absent(dark).bg,
            accent = AttendanceColors.absent(dark).fg,
            modifier = Modifier.weight(1f),
          )
          KpiCard(
            label = strings.sick,
            value = stats.sickStudents.toString(),
            icon = Icons.Default.MedicalServices,
            bg = AttendanceColors.sick(dark).bg,
            accent = AttendanceColors.sick(dark).fg,
            modifier = Modifier.weight(1f),
          )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
          KpiCard(
            label = strings.excused,
            value = stats.excusedStudents.toString(),
            icon = Icons.Default.VerifiedUser,
            bg = AttendanceColors.excused(dark).bg,
            accent = AttendanceColors.excused(dark).fg,
            modifier = Modifier.weight(1f),
          )
          KpiCard(
            label = strings.leave,
            value = stats.leaveStudents.toString(),
            icon = Icons.Default.DirectionsWalk,
            bg = AttendanceColors.leave(dark).bg,
            accent = AttendanceColors.leave(dark).fg,
            modifier = Modifier.weight(1f),
          )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
          KpiCard(
            label = strings.lateMinutesLost,
            value = "${stats.totalLateMinutes}m",
            icon = Icons.Default.Timer,
            bg = MaterialTheme.colorScheme.surface,
            accent = AttendanceColors.late(dark).fg,
            modifier = Modifier.weight(1f),
          )
          KpiCard(
            label = strings.needsAttention,
            value = "${stats.attentionStudents + stats.criticalStudents}",
            icon = Icons.Default.Warning,
            bg = if (stats.criticalStudents > 0) AttendanceColors.absent(dark).bg else MaterialTheme.colorScheme.surface,
            accent = if (stats.criticalStudents > 0) AttendanceColors.absent(dark).fg else AttendanceColors.late(dark).fg,
            modifier = Modifier.weight(1f),
            subLabel = "${stats.criticalStudents} ${strings.critical.lowercase()} • ${stats.attentionStudents} ${strings.attention.lowercase()}",
          )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
          KpiCard(
            label = strings.navLateDepartures,
            value = "${todayDeparturesLate.size}",
            icon = Icons.Default.Schedule,
            bg = if (todayDeparturesLate.isNotEmpty()) AttendanceColors.late(dark).bg else MaterialTheme.colorScheme.surface,
            accent = AttendanceColors.late(dark).fg,
            modifier = Modifier.weight(1f).clickable { onNavigate(AppDestination.LATE_DEPARTURES) },
            subLabel = "${todayDeparturesLate.sumOf { it.lateMinutes }}m total",
          )
          KpiCard(
            label = strings.disruptionShort,
            value = "${todayDisruptions.size}",
            icon = Icons.Default.Block,
            bg = if (todayDisruptions.isNotEmpty()) AttendanceColors.absent(dark).bg else MaterialTheme.colorScheme.surface,
            accent = AttendanceColors.absent(dark).fg,
            modifier = Modifier.weight(1f).clickable { onNavigate(AppDestination.STATISTICS) },
            subLabel = strings.disruptionTitle,
          )
        }
      }
    }

    // Secondary Shortcuts
    item {
      Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
          OutlinedButton(
            onClick = { onNavigate(AppDestination.LATE_DEPARTURES) },
            modifier = Modifier.weight(1f).testTag("dash_departures_button"),
          ) {
            Icon(Icons.Default.Schedule, contentDescription = null, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(4.dp))
            Text(strings.navLateDepartures, maxLines = 1)
          }
          OutlinedButton(
            onClick = { onNavigate(AppDestination.STATISTICS) },
            modifier = Modifier.weight(1f).testTag("dash_statistics_button"),
          ) {
            Icon(Icons.Default.BarChart, contentDescription = null, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(4.dp))
            Text(strings.navStatistics, maxLines = 1)
          }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
          OutlinedButton(onClick = { onNavigate(AppDestination.ADMIN_OVERVIEW) }, modifier = Modifier.weight(1f).testTag("dash_admin_overview_button")) {
            Text("Dorm Overview", maxLines = 1)
          }
          OutlinedButton(onClick = { onNavigate(AppDestination.EXCEL_MATRIX) }, modifier = Modifier.weight(1f)) {
            Icon(Icons.Default.TableChart, contentDescription = null, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(6.dp))
            Text(strings.navMatrix, maxLines = 1)
          }
          OutlinedButton(onClick = onCreateBackup, modifier = Modifier.weight(1f)) {
            Icon(Icons.Default.Backup, contentDescription = null, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(4.dp))
            Text("Backup", maxLines = 1)
          }
        }
      }
    }

    // Students Requiring Attention List or Empty State
    if (state.activeStudents.isEmpty()) {
      item {
        EmptyStatePanel(
          title = strings.noStudentsTitle,
          hint = strings.noStudentsHint,
          action = {
            Button(onClick = onOpenAddStudent) {
              Icon(Icons.Default.PersonAdd, contentDescription = null, modifier = Modifier.size(18.dp))
              Spacer(Modifier.width(6.dp))
              Text(strings.addStudent)
            }
          },
        )
      }
    } else if (flaggedStudents.isNotEmpty()) {
      item {
        Text(
          "${strings.needsAttention} (${flaggedStudents.size})",
          style = MaterialTheme.typography.titleMedium,
          color = MaterialTheme.colorScheme.onBackground,
          modifier = Modifier.padding(top = 4.dp),
        )
      }
      items(flaggedStudents.take(10), key = { it.student.id }) { summary ->
        Surface(
          shape = RoundedCornerShape(12.dp),
          color = MaterialTheme.colorScheme.surface,
          border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
          modifier = Modifier.fillMaxWidth().clickable { onNavigate(AppDestination.DAILY_SHEET) },
        ) {
          Row(
            modifier = Modifier.padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
          ) {
            Column(modifier = Modifier.weight(1f)) {
              Text(summary.student.fullName, style = MaterialTheme.typography.titleSmall)
              Text(
                "${summary.student.gradeClass.ifBlank { "-" }} • Room ${summary.student.room.ifBlank { "-" }} • ${summary.absentPeriods}A / ${summary.latePeriods}L (${summary.totalLateMinutes}m)",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
              )
            }
            Spacer(Modifier.width(8.dp))
            StandingBadge(summary.standing, strings)
          }
        }
      }
    }
  }
}

@Composable
private fun KpiCard(
  label: String,
  value: String,
  icon: ImageVector,
  bg: Color,
  accent: Color,
  modifier: Modifier = Modifier,
  subLabel: String? = null,
) {
  Surface(
    modifier = modifier,
    shape = RoundedCornerShape(12.dp),
    color = bg,
    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
  ) {
    Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Text(
          label,
          style = MaterialTheme.typography.labelMedium,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          maxLines = 1,
          modifier = Modifier.weight(1f),
        )
        Box(modifier = Modifier.size(20.dp), contentAlignment = Alignment.Center) {
          Icon(icon, contentDescription = label, tint = accent, modifier = Modifier.size(18.dp))
        }
      }
      Text(
        value,
        style = MaterialTheme.typography.headlineSmall,
        fontWeight = FontWeight.Bold,
        color = accent,
      )
      if (!subLabel.isNullOrBlank()) {
        Text(
          subLabel,
          style = MaterialTheme.typography.labelSmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          maxLines = 1,
        )
      }
    }
  }
}

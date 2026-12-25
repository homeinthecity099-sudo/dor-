package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ChevronLeft
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.FileDownload
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.example.data.StudentEntity
import com.example.domain.AttendanceCalculator
import com.example.domain.AttendanceKey
import com.example.domain.AttendanceStatus
import com.example.domain.DateUtils
import com.example.domain.StandingLevel
import com.example.ui.StudyPrepUiState
import com.example.ui.components.EmptyStatePanel
import com.example.ui.components.paletteForStatus
import com.example.ui.theme.AttendanceColors
import com.example.ui.theme.LocalIsDarkTheme
import java.util.Locale

@Composable
fun ExcelMatrixScreen(
  state: StudyPrepUiState,
  onSelectShift: (Int) -> Unit,
  onCycleCell: (StudentEntity, String, Int) -> Unit,
  onExportExcel: (startDate: String, endDate: String) -> Unit,
) {
  val strings = state.strings
  val dark = LocalIsDarkTheme.current

  var monthlyMode by remember { mutableStateOf(true) }
  var selectedMonth by remember { mutableStateOf(DateUtils.monthKey(state.selectedDate)) }
  val hScroll = rememberScrollState()

  val visibleDates = remember(state.allDates, monthlyMode, selectedMonth) {
    if (monthlyMode) {
      state.allDates.filter { DateUtils.monthKey(it) == selectedMonth }.ifEmpty { listOf(state.selectedDate) }
    } else {
      state.allDates.takeLast(14).ifEmpty { listOf(state.selectedDate) }
    }
  }

  val startDate = visibleDates.firstOrNull() ?: state.selectedDate
  val endDate = visibleDates.lastOrNull() ?: state.selectedDate

  val summaryById = remember(state.students, state.attendance, state.settings, visibleDates, state.selectedShift) {
    val shiftRecords = state.attendance.filter { it.shift == state.selectedShift && it.date in visibleDates }
    AttendanceCalculator.calculateAllStudentSummaries(state.activeStudents, shiftRecords, state.settings)
      .associateBy { it.student.id }
  }

  val disruptionByStudent = remember(state.disruptionRecords, visibleDates, state.selectedShift) {
    state.disruptionRecords
      .filter { it.shift == state.selectedShift && it.date in visibleDates }
      .groupingBy { it.studentId }
      .eachCount()
  }

  val disruptionByCell = remember(state.disruptionRecords, visibleDates, state.selectedShift) {
    state.disruptionRecords
      .filter { it.shift == state.selectedShift && it.date in visibleDates }
      .groupingBy { AttendanceKey(it.studentId, it.date, it.shift, it.period) }
      .eachCount()
  }

  Column(modifier = Modifier.fillMaxSize().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
    // Controls Bar
    Surface(
      shape = RoundedCornerShape(12.dp),
      color = MaterialTheme.colorScheme.surface,
      border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
      modifier = Modifier.fillMaxWidth(),
    ) {
      Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
          modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
          FilterChip(selected = state.selectedShift == 1, onClick = { onSelectShift(1) }, label = { Text(strings.shift1) })
          FilterChip(selected = state.selectedShift == 2, onClick = { onSelectShift(2) }, label = { Text(strings.shift2) })
          FilterChip(selected = monthlyMode, onClick = { monthlyMode = true }, label = { Text(strings.monthly) })
          FilterChip(selected = !monthlyMode, onClick = { monthlyMode = false }, label = { Text("Recent 14d") })
          OutlinedButton(onClick = { onExportExcel(startDate, endDate) }) {
            Icon(Icons.Default.FileDownload, contentDescription = null, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(4.dp))
            Text(strings.exportExcel, maxLines = 1)
          }
        }
        if (monthlyMode) {
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
          ) {
            IconButton(onClick = {
              val prev = DateUtils.addDays("$selectedMonth-01", -1)
              selectedMonth = DateUtils.monthKey(prev)
            }) { Icon(Icons.Default.ChevronLeft, contentDescription = "Previous month") }
            Text(
              "$selectedMonth • ${visibleDates.size} date(s) • Shift ${state.selectedShift}",
              style = MaterialTheme.typography.titleSmall,
            )
            IconButton(onClick = {
              val next = DateUtils.addDays(DateUtils.endOfMonth("$selectedMonth-01"), 1)
              selectedMonth = DateUtils.monthKey(next)
            }) { Icon(Icons.Default.ChevronRight, contentDescription = "Next month") }
          }
        }
        Text(
          "Tap any period cell to cycle status: — → P → L → A → E → S → O. Student names stay pinned on the left.",
          style = MaterialTheme.typography.labelSmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }
    }

    if (state.activeStudents.isEmpty()) {
      EmptyStatePanel(title = strings.noStudentsTitle, hint = strings.noStudentsHint)
      return@Column
    }

    val borderColor = MaterialTheme.colorScheme.outline
    val headerBg = MaterialTheme.colorScheme.primary
    val headerFg = MaterialTheme.colorScheme.onPrimary

    // Spreadsheet Container with sticky left student column and synced horizontal scroll
    Surface(
      shape = RoundedCornerShape(10.dp),
      border = BorderStroke(1.dp, borderColor),
      color = MaterialTheme.colorScheme.surface,
      modifier = Modifier.weight(1f).fillMaxWidth(),
    ) {
      Column {
        // Header Row
        Row(modifier = Modifier.fillMaxWidth().background(headerBg)) {
          // Sticky Left Header
          Row(modifier = Modifier.width(196.dp).border(0.5.dp, headerFg.copy(alpha = 0.25f))) {
            MatrixHeaderCell("#", 28.dp, headerFg)
            MatrixHeaderCell(strings.fullName, 108.dp, headerFg, TextAlign.Start)
            MatrixHeaderCell("C/R", 60.dp, headerFg)
          }
          // Scrollable Date + Period + Summary Headers
          Row(modifier = Modifier.horizontalScroll(hScroll)) {
            visibleDates.forEach { d ->
              Column(
                modifier = Modifier.border(0.5.dp, headerFg.copy(alpha = 0.25f)),
                horizontalAlignment = Alignment.CenterHorizontally,
              ) {
                Text(
                  text = DateUtils.formatShortDate(d),
                  style = MaterialTheme.typography.labelSmall,
                  fontWeight = FontWeight.Bold,
                  color = headerFg,
                  modifier = Modifier.width(108.dp).padding(top = 3.dp),
                  textAlign = TextAlign.Center,
                  maxLines = 1,
                )
                Row {
                  listOf("1", "2", "3").forEach { p ->
                    Text(
                      text = "С$p",
                      style = MaterialTheme.typography.labelSmall,
                      color = headerFg.copy(alpha = 0.9f),
                      modifier = Modifier.width(36.dp).padding(bottom = 3.dp),
                      textAlign = TextAlign.Center,
                    )
                  }
                }
              }
            }
            listOf("P" to 34.dp, "A" to 34.dp, "L" to 34.dp, "Min" to 42.dp, "E" to 34.dp, "S" to 34.dp, "X" to 34.dp, "%" to 48.dp, "Risk" to 74.dp).forEach { (lbl, w) ->
              MatrixHeaderCell(lbl, w, headerFg)
            }
          }
        }

        // Data Rows
        LazyColumn(modifier = Modifier.fillMaxSize()) {
          itemsIndexed(state.activeStudents, key = { _, s -> s.id }) { idx, student ->
            val summary = summaryById[student.id]
            Row(
              modifier = Modifier.fillMaxWidth().height(48.dp),
              verticalAlignment = Alignment.CenterVertically,
            ) {
              // Sticky Left Student Info
              Row(
                modifier = Modifier
                  .width(196.dp)
                  .height(48.dp)
                  .background(if (idx % 2 == 0) MaterialTheme.colorScheme.surface else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f))
                  .border(0.5.dp, borderColor),
                verticalAlignment = Alignment.CenterVertically,
              ) {
                Text(
                  "${idx + 1}",
                  style = MaterialTheme.typography.labelSmall,
                  modifier = Modifier.width(28.dp),
                  textAlign = TextAlign.Center,
                  color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                  student.fullName,
                  style = MaterialTheme.typography.bodySmall,
                  fontWeight = FontWeight.Medium,
                  maxLines = 2,
                  overflow = TextOverflow.Ellipsis,
                  modifier = Modifier.width(108.dp).padding(end = 4.dp),
                )
                Text(
                  "${student.gradeClass.ifBlank { "-" }}/${student.room.ifBlank { "-" }}",
                  style = MaterialTheme.typography.labelSmall,
                  color = MaterialTheme.colorScheme.onSurfaceVariant,
                  maxLines = 1,
                  textAlign = TextAlign.Center,
                  modifier = Modifier.width(60.dp),
                )
              }

              // Scrollable Attendance & Total Cells
              Row(
                modifier = Modifier.horizontalScroll(hScroll),
                verticalAlignment = Alignment.CenterVertically,
              ) {
                visibleDates.forEach { d ->
                  for (p in 1..3) {
                    val key = AttendanceKey(student.id, d, state.selectedShift, p)
                    val rec = state.attendanceMap[key]
                    val st = AttendanceStatus.fromCode(rec?.status)
                    val palette = paletteForStatus(st)
                    val cellDis = disruptionByCell[key] ?: 0
                    val locked = rec?.isFinalized == true
                    Box(
                      modifier = Modifier
                        .width(36.dp)
                        .height(48.dp)
                        .background(palette.bg)
                        .border(0.5.dp, borderColor)
                        .clickable(enabled = !locked) { onCycleCell(student, d, p) },
                      contentAlignment = Alignment.Center,
                    ) {
                      Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(
                          text = if (st == AttendanceStatus.UNMARKED) "·" else st.code,
                          style = MaterialTheme.typography.labelMedium,
                          fontWeight = FontWeight.Bold,
                          color = palette.fg,
                        )
                        if (cellDis > 0 || locked) {
                          Text(
                            text = buildString {
                              if (cellDis > 0) append("X")
                              if (locked) append("•")
                            },
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.ExtraBold,
                            color = if (cellDis > 0) MaterialTheme.colorScheme.error else palette.fg,
                          )
                        }
                      }
                    }
                  }
                }

                MatrixStatCell("${summary?.presentPeriods ?: 0}", 34.dp, borderColor, AttendanceColors.present(dark).fg)
                MatrixStatCell("${summary?.absentPeriods ?: 0}", 34.dp, borderColor, AttendanceColors.absent(dark).fg)
                MatrixStatCell("${summary?.latePeriods ?: 0}", 34.dp, borderColor, AttendanceColors.late(dark).fg)
                MatrixStatCell("${summary?.totalLateMinutes ?: 0}", 42.dp, borderColor, MaterialTheme.colorScheme.onSurface)
                MatrixStatCell("${summary?.excusedPeriods ?: 0}", 34.dp, borderColor, AttendanceColors.excused(dark).fg)
                MatrixStatCell("${summary?.sickPeriods ?: 0}", 34.dp, borderColor, AttendanceColors.sick(dark).fg)
                MatrixStatCell("${disruptionByStudent[student.id] ?: 0}", 34.dp, borderColor, MaterialTheme.colorScheme.error, bold = (disruptionByStudent[student.id] ?: 0) > 0)
                val pctStr = if ((summary?.totalMarkedPeriods ?: 0) == 0) "—" else String.format(Locale.US, "%.0f%%", summary!!.attendancePercent)
                MatrixStatCell(pctStr, 48.dp, borderColor, MaterialTheme.colorScheme.primary, bold = true)
                val standing = summary?.standing ?: StandingLevel.NORMAL
                val stPalette = when (standing) {
                  StandingLevel.CRITICAL -> AttendanceColors.absent(dark)
                  StandingLevel.ATTENTION -> AttendanceColors.late(dark)
                  StandingLevel.NORMAL -> AttendanceColors.present(dark)
                }
                Box(
                  modifier = Modifier
                    .width(74.dp)
                    .height(48.dp)
                    .background(stPalette.bg)
                    .border(0.5.dp, borderColor),
                  contentAlignment = Alignment.Center,
                ) {
                  Text(
                    standing.name.lowercase().replaceFirstChar { it.uppercase() },
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Bold,
                    color = stPalette.fg,
                    maxLines = 1,
                  )
                }
              }
            }
          }
        }
      }
    }
  }
}

@Composable
private fun MatrixHeaderCell(
  text: String,
  width: Dp,
  fg: Color,
  align: TextAlign = TextAlign.Center,
) {
  Box(
    modifier = Modifier.width(width).height(42.dp).padding(horizontal = 3.dp),
    contentAlignment = if (align == TextAlign.Start) Alignment.CenterStart else Alignment.Center,
  ) {
    Text(
      text = text,
      style = MaterialTheme.typography.labelSmall,
      fontWeight = FontWeight.Bold,
      color = fg,
      maxLines = 1,
      textAlign = align,
    )
  }
}

@Composable
private fun MatrixStatCell(
  text: String,
  width: Dp,
  borderColor: Color,
  fg: Color,
  bold: Boolean = false,
) {
  Box(
    modifier = Modifier
      .width(width)
      .height(48.dp)
      .border(0.5.dp, borderColor),
    contentAlignment = Alignment.Center,
  ) {
    Text(
      text = text,
      style = MaterialTheme.typography.labelSmall,
      fontWeight = if (bold) FontWeight.Bold else FontWeight.Medium,
      color = fg,
      maxLines = 1,
    )
  }
}

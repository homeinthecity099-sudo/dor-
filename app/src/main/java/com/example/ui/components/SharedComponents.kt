package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ChevronLeft
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.DatabaseHealth
import com.example.domain.AttendanceStatus
import com.example.domain.DateUtils
import com.example.domain.StandingLevel
import com.example.domain.StringsI18n
import com.example.domain.UiStrings
import com.example.ui.theme.AttendanceColors
import com.example.ui.theme.LocalIsDarkTheme
import com.example.ui.theme.StatusPalette
import java.util.Calendar

@Composable
fun paletteForStatus(status: AttendanceStatus): StatusPalette {
  val dark = LocalIsDarkTheme.current
  return when (status) {
    AttendanceStatus.PRESENT -> AttendanceColors.present(dark)
    AttendanceStatus.LATE -> AttendanceColors.late(dark)
    AttendanceStatus.ABSENT -> AttendanceColors.absent(dark)
    AttendanceStatus.EXCUSED -> AttendanceColors.excused(dark)
    AttendanceStatus.SICK -> AttendanceColors.sick(dark)
    AttendanceStatus.LEAVE -> AttendanceColors.leave(dark)
    AttendanceStatus.UNMARKED -> AttendanceColors.unmarked(dark)
  }
}

@Composable
fun SaveStatusPill(
  health: DatabaseHealth,
  strings: UiStrings,
  modifier: Modifier = Modifier,
) {
  val dark = LocalIsDarkTheme.current
  val hasError = health.saveError != null
  val bg = when {
    hasError -> AttendanceColors.absent(dark).bg
    health.isSaving -> AttendanceColors.excused(dark).bg
    else -> AttendanceColors.present(dark).bg
  }
  val fg = when {
    hasError -> AttendanceColors.absent(dark).fg
    health.isSaving -> AttendanceColors.excused(dark).fg
    else -> AttendanceColors.present(dark).fg
  }
  val icon = when {
    hasError -> Icons.Default.ErrorOutline
    health.isSaving -> Icons.Default.Sync
    else -> Icons.Default.CheckCircle
  }
  val label = when {
    hasError -> strings.saveFailed
    health.isSaving -> strings.saving
    health.lastSavedAt > 0L -> "${strings.savedAt} ${DateUtils.formatDisplayTime(health.lastSavedAt)}"
    else -> strings.offlineBadge
  }

  Surface(
    modifier = modifier,
    shape = RoundedCornerShape(999.dp),
    color = bg,
    border = BorderStroke(1.dp, fg.copy(alpha = 0.25f)),
  ) {
    Row(
      modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
      Icon(icon, contentDescription = label, tint = fg, modifier = Modifier.size(14.dp))
      Text(
        text = label,
        style = MaterialTheme.typography.labelSmall,
        color = fg,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
      )
    }
  }
}

@Composable
fun StandingBadge(
  level: StandingLevel,
  strings: UiStrings,
  modifier: Modifier = Modifier,
) {
  val dark = LocalIsDarkTheme.current
  val palette = when (level) {
    StandingLevel.NORMAL -> AttendanceColors.present(dark)
    StandingLevel.ATTENTION -> AttendanceColors.late(dark)
    StandingLevel.CRITICAL -> AttendanceColors.absent(dark)
  }
  Surface(
    modifier = modifier,
    shape = RoundedCornerShape(6.dp),
    color = palette.bg,
    border = BorderStroke(1.dp, palette.border),
  ) {
    Row(
      modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
      if (level != StandingLevel.NORMAL) {
        Icon(
          Icons.Default.Warning,
          contentDescription = StringsI18n.standingLabel(level, strings),
          tint = palette.fg,
          modifier = Modifier.size(12.dp),
        )
      } else {
        Box(
          modifier = Modifier
            .size(7.dp)
            .clip(CircleShape)
            .background(palette.fg)
        )
      }
      Text(
        text = StringsI18n.standingLabel(level, strings),
        style = MaterialTheme.typography.labelSmall,
        fontWeight = FontWeight.SemiBold,
        color = palette.fg,
        maxLines = 1,
      )
    }
  }
}

@Composable
fun StatusCodeBadge(
  status: AttendanceStatus,
  modifier: Modifier = Modifier,
  showEmptyDash: Boolean = true,
) {
  val palette = paletteForStatus(status)
  Box(
    modifier = modifier
      .clip(RoundedCornerShape(6.dp))
      .background(palette.bg)
      .border(1.dp, palette.border, RoundedCornerShape(6.dp))
      .padding(horizontal = 8.dp, vertical = 4.dp),
    contentAlignment = Alignment.Center,
  ) {
    Text(
      text = if (status == AttendanceStatus.UNMARKED && showEmptyDash) "—" else status.code,
      style = MaterialTheme.typography.labelMedium,
      fontWeight = FontWeight.Bold,
      color = palette.fg,
    )
  }
}

@Composable
fun EmptyStatePanel(
  title: String,
  hint: String,
  modifier: Modifier = Modifier,
  action: (@Composable () -> Unit)? = null,
) {
  Surface(
    modifier = modifier.fillMaxWidth(),
    shape = RoundedCornerShape(16.dp),
    color = MaterialTheme.colorScheme.surface,
    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
  ) {
    Column(
      modifier = Modifier.padding(28.dp),
      horizontalAlignment = Alignment.CenterHorizontally,
      verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
      Surface(
        shape = CircleShape,
        color = MaterialTheme.colorScheme.primaryContainer,
        modifier = Modifier.size(56.dp),
      ) {
        Box(contentAlignment = Alignment.Center) {
          Icon(
            Icons.Default.Storage,
            contentDescription = title,
            tint = MaterialTheme.colorScheme.onPrimaryContainer,
            modifier = Modifier.size(28.dp),
          )
        }
      }
      Text(title, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface)
      Text(
        hint,
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        textAlign = TextAlign.Center,
      )
      if (action != null) {
        Spacer(Modifier.height(4.dp))
        action()
      }
    }
  }
}

@Composable
fun CalendarPickerDialog(
  selectedDate: String,
  markedDates: Set<String>,
  onDismiss: () -> Unit,
  onSelectDate: (String) -> Unit,
) {
  val initialCal = remember(selectedDate) {
    Calendar.getInstance().apply { time = DateUtils.parseDate(selectedDate) ?: time }
  }
  var year by remember { mutableIntStateOf(initialCal.get(Calendar.YEAR)) }
  var month by remember { mutableIntStateOf(initialCal.get(Calendar.MONTH)) }

  val days = remember(year, month) { DateUtils.daysInMonth(year, month) }
  val offset = remember(year, month) { DateUtils.firstDayOffsetMonday(year, month) }
  val today = remember { DateUtils.today() }

  AlertDialog(
    onDismissRequest = onDismiss,
    title = {
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        IconButton(onClick = {
          if (month == 0) { month = 11; year-- } else month--
        }) {
          Icon(Icons.Default.ChevronLeft, contentDescription = "Previous month")
        }
        Text(
          DateUtils.formatMonthYear(year, month),
          style = MaterialTheme.typography.titleMedium,
        )
        IconButton(onClick = {
          if (month == 11) { month = 0; year++ } else month++
        }) {
          Icon(Icons.Default.ChevronRight, contentDescription = "Next month")
        }
      }
    },
    text = {
      Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(modifier = Modifier.fillMaxWidth()) {
          listOf("M", "T", "W", "T", "F", "S", "S").forEach { d ->
            Text(
              text = d,
              modifier = Modifier.weight(1f),
              textAlign = TextAlign.Center,
              style = MaterialTheme.typography.labelSmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }
        }
        val cells = List(offset) { "" } + days
        cells.chunked(7).forEach { week ->
          Row(modifier = Modifier.fillMaxWidth()) {
            for (i in 0 until 7) {
              val dateStr = week.getOrNull(i).orEmpty()
              if (dateStr.isEmpty()) {
                Spacer(Modifier.weight(1f).height(40.dp))
              } else {
                val isSelected = dateStr == selectedDate
                val isToday = dateStr == today
                val hasMarks = dateStr in markedDates
                val dayNum = dateStr.takeLast(2).toIntOrNull()?.toString() ?: dateStr
                Box(
                  modifier = Modifier
                    .weight(1f)
                    .height(48.dp)
                    .padding(2.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(
                      when {
                        isSelected -> MaterialTheme.colorScheme.primary
                        isToday -> MaterialTheme.colorScheme.primaryContainer
                        else -> Color.Transparent
                      }
                    )
                    .clickable { onSelectDate(dateStr) },
                  contentAlignment = Alignment.Center,
                ) {
                  Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                      text = dayNum,
                      style = MaterialTheme.typography.labelMedium,
                      fontWeight = if (isSelected || isToday) FontWeight.Bold else FontWeight.Normal,
                      color = when {
                        isSelected -> MaterialTheme.colorScheme.onPrimary
                        isToday -> MaterialTheme.colorScheme.onPrimaryContainer
                        else -> MaterialTheme.colorScheme.onSurface
                      },
                    )
                    if (hasMarks) {
                      Box(
                        modifier = Modifier
                          .size(4.dp)
                          .clip(CircleShape)
                          .background(
                            if (isSelected) MaterialTheme.colorScheme.onPrimary
                            else MaterialTheme.colorScheme.primary
                          )
                      )
                    }
                  }
                }
              }
            }
          }
        }
      }
    },
    confirmButton = {
      TextButton(onClick = { onSelectDate(today) }) {
        Text("Today")
      }
    },
    dismissButton = {
      TextButton(onClick = onDismiss) {
        Text("Close")
      }
    },
  )
}

@Composable
fun SectionHeaderRow(
  title: String,
  subtitle: String? = null,
  trailing: (@Composable () -> Unit)? = null,
) {
  Row(
    modifier = Modifier.fillMaxWidth(),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.SpaceBetween,
  ) {
    Column(modifier = Modifier.weight(1f)) {
      Text(title, style = MaterialTheme.typography.headlineSmall, color = MaterialTheme.colorScheme.onBackground)
      if (!subtitle.isNullOrBlank()) {
        Text(
          subtitle,
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }
    }
    if (trailing != null) {
      Spacer(Modifier.width(8.dp))
      trailing()
    }
  }
}

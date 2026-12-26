package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DoneAll
import androidx.compose.material.icons.filled.MarkEmailRead
import androidx.compose.material.icons.filled.MarkEmailUnread
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.domain.DateUtils
import com.example.ui.StudyPrepUiState
import com.example.ui.theme.DormColors

/**
 * Automatic Admin Alerts — Огоҳиҳо.
 * Displays deduplicated Tajik alerts generated from configurable rules.
 * Never displays parent phone numbers inside alerts or previews.
 */
@Composable
fun NotificationsScreen(
  state: StudyPrepUiState,
  onSetRead: (Long, Boolean) -> Unit,
  onMarkAllRead: () -> Unit,
  onEvaluateNow: () -> Unit,
  onOpenStudentProfile: (Long) -> Unit,
) {
  var showUnreadOnly by remember { mutableStateOf(false) }
  val alerts = remember(state.adminNotifications, showUnreadOnly) {
    if (showUnreadOnly) state.adminNotifications.filter { !it.isRead } else state.adminNotifications
  }

  LazyColumn(
    modifier = Modifier
      .fillMaxSize()
      .testTag("notifications_screen"),
    contentPadding = PaddingValues(16.dp),
    verticalArrangement = Arrangement.spacedBy(12.dp),
  ) {
    item {
      Card(
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
        modifier = Modifier.fillMaxWidth(),
      ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
          Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Icon(Icons.Filled.Notifications, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
            Text(
              text = state.strings.notificationsTitle,
              style = MaterialTheme.typography.titleLarge,
              fontWeight = FontWeight.Bold,
            )
          }
          Text(
            "Unread: ${state.unreadNotificationsCount} • Lock-screen alerts stay private (no student phones shown).",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.85f),
          )
          Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(
              onClick = onEvaluateNow,
              modifier = Modifier.heightIn(min = 48.dp).testTag("evaluate_alerts_button"),
            ) {
              Icon(Icons.Filled.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
              Spacer(Modifier.width(6.dp))
              Text("Check Rules")
            }
            if (state.unreadNotificationsCount > 0) {
              Button(
                onClick = onMarkAllRead,
                modifier = Modifier.heightIn(min = 48.dp).testTag("mark_all_alerts_read_button"),
              ) {
                Icon(Icons.Filled.DoneAll, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("Mark All Read")
              }
            }
          }
        }
      }
    }

    item {
      Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        FilterChip(
          selected = !showUnreadOnly,
          onClick = { showUnreadOnly = false },
          label = { Text("All (${state.adminNotifications.size})") },
        )
        FilterChip(
          selected = showUnreadOnly,
          onClick = { showUnreadOnly = true },
          label = { Text("Unread (${state.unreadNotificationsCount})") },
        )
      }
    }

    if (alerts.isEmpty()) {
      item {
        Surface(
          shape = RoundedCornerShape(16.dp),
          color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
          modifier = Modifier.fillMaxWidth(),
        ) {
          Column(
            modifier = Modifier.padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(6.dp),
          ) {
            Icon(Icons.Filled.Notifications, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(32.dp))
            Text("No alerts right now.", fontWeight = FontWeight.SemiBold)
            Text(
              "Automatic alerts trigger when a student crosses any threshold configured in Admin Panel → Alert Rules.",
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }
        }
      }
    } else {
      items(alerts, key = { it.id }) { alert ->
        Card(
          shape = RoundedCornerShape(16.dp),
          colors = CardDefaults.cardColors(
            containerColor = if (alert.isRead) MaterialTheme.colorScheme.surface else MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.35f),
          ),
          border = BorderStroke(
            width = if (alert.isRead) 1.dp else 1.5.dp,
            color = if (alert.isRead) MaterialTheme.colorScheme.outline.copy(alpha = 0.4f) else DormColors.lateOrangeBorder,
          ),
          modifier = Modifier.fillMaxWidth().testTag("alert_card_${alert.id}"),
        ) {
          Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
              modifier = Modifier.fillMaxWidth(),
              horizontalArrangement = Arrangement.SpaceBetween,
              verticalAlignment = Alignment.CenterVertically,
            ) {
              Text(
                text = alert.studentName,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.weight(1f),
              )
              Text(
                text = DateUtils.formatDisplayDateTime(alert.createdAt),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
              )
            }
            Text(
              text = alert.message,
              style = MaterialTheme.typography.bodyMedium,
              fontWeight = if (alert.isRead) FontWeight.Normal else FontWeight.Medium,
            )
            Text(
              text = "Class: ${alert.gradeClass.ifBlank { "—" }} • Room: ${alert.room.ifBlank { "—" }} • Count: ${alert.incidentCount}",
              style = MaterialTheme.typography.labelSmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
              if (alert.studentId > 0L) {
                Button(
                  onClick = {
                    onSetRead(alert.id, true)
                    onOpenStudentProfile(alert.studentId)
                  },
                  modifier = Modifier.heightIn(min = 48.dp),
                ) {
                  Icon(Icons.Filled.Visibility, contentDescription = null, modifier = Modifier.size(16.dp))
                  Spacer(Modifier.width(6.dp))
                  Text("View Details")
                }
              }
              OutlinedButton(
                onClick = { onSetRead(alert.id, !alert.isRead) },
                modifier = Modifier.heightIn(min = 48.dp),
              ) {
                Icon(
                  if (alert.isRead) Icons.Filled.MarkEmailUnread else Icons.Filled.MarkEmailRead,
                  contentDescription = null,
                  modifier = Modifier.size(16.dp),
                )
                Spacer(Modifier.width(6.dp))
                Text(if (alert.isRead) "Unread" else "Read")
              }
            }
          }
        }
      }
    }
  }
}

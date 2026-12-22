package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CloudDone
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.Logout
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.example.cloud.SupabaseConfig
import com.example.cloud.UserRole
import com.example.cloud.UserSession
import com.example.data.DatabaseHealth
import com.example.domain.DateUtils
import com.example.ui.theme.AttendanceColors
import com.example.ui.theme.LocalIsDarkTheme

@Composable
fun SyncStatusPill(
  health: DatabaseHealth,
  session: UserSession?,
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val dark = LocalIsDarkTheme.current
  val hasError = health.syncError != null
  val bg = when {
    session == null -> MaterialTheme.colorScheme.surfaceVariant
    hasError -> AttendanceColors.absent(dark).bg
    health.isSyncing -> AttendanceColors.excused(dark).bg
    !health.isOnline -> AttendanceColors.late(dark).bg
    health.pendingSyncCount > 0 -> AttendanceColors.late(dark).bg
    else -> AttendanceColors.present(dark).bg
  }
  val fg = when {
    session == null -> MaterialTheme.colorScheme.onSurfaceVariant
    hasError -> AttendanceColors.absent(dark).fg
    health.isSyncing -> AttendanceColors.excused(dark).fg
    !health.isOnline -> AttendanceColors.late(dark).fg
    health.pendingSyncCount > 0 -> AttendanceColors.late(dark).fg
    else -> AttendanceColors.present(dark).fg
  }
  val icon = when {
    session == null || !health.isOnline -> Icons.Default.CloudOff
    health.isSyncing -> Icons.Default.Sync
    else -> Icons.Default.CloudDone
  }
  val text = when {
    session == null -> "Sign In"
    health.isSyncing -> "Syncing..."
    !health.isOnline -> if (health.pendingSyncCount > 0) "${health.pendingSyncCount} offline" else "Offline"
    health.pendingSyncCount > 0 -> "${health.pendingSyncCount} pending"
    hasError -> "Sync err"
    else -> session.role.name.lowercase().replaceFirstChar { it.uppercase() }
  }

  Surface(
    onClick = onClick,
    modifier = modifier.testTag("account_sync_pill"),
    shape = RoundedCornerShape(999.dp),
    color = bg,
    border = BorderStroke(1.dp, fg.copy(alpha = 0.25f)),
  ) {
    Row(
      modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
      Icon(icon, contentDescription = text, tint = fg, modifier = Modifier.size(15.dp))
      Text(text, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.SemiBold, color = fg, maxLines = 1)
    }
  }
}

@Composable
fun AccountAuthDialog(
  session: UserSession?,
  health: DatabaseHealth,
  authLoading: Boolean,
  authError: String?,
  onDismiss: () -> Unit,
  onSignIn: (email: String, password: String) -> Unit,
  onSignUpTeacher: (fullName: String, email: String, password: String) -> Unit,
  onSyncNow: () -> Unit,
  onSignOut: () -> Unit,
) {
  var isSignUp by remember { mutableStateOf(false) }
  var fullName by remember { mutableStateOf("") }
  var email by remember { mutableStateOf("") }
  var password by remember { mutableStateOf("") }
  val dark = LocalIsDarkTheme.current

  AlertDialog(
    onDismissRequest = onDismiss,
    title = {
      Text(
        if (session != null) "Supabase Account" else if (isSignUp) "Create Teacher Account" else "Sign In",
        style = MaterialTheme.typography.titleMedium,
      )
    },
    text = {
      Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (!SupabaseConfig.isConfigured) {
          Surface(
            color = AttendanceColors.late(dark).bg,
            shape = RoundedCornerShape(8.dp),
            modifier = Modifier.fillMaxWidth(),
          ) {
            Text(
              "Supabase key not yet configured. Add SUPABASE_PUBLISHABLE_KEY in AI Studio → Secrets. Local Room SQLite continues working offline.",
              style = MaterialTheme.typography.bodySmall,
              color = AttendanceColors.late(dark).fg,
              modifier = Modifier.padding(8.dp),
            )
          }
        }

        if (session != null) {
          Surface(
            shape = RoundedCornerShape(10.dp),
            color = MaterialTheme.colorScheme.surfaceVariant,
            modifier = Modifier.fillMaxWidth(),
          ) {
            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
              Text(session.fullName.ifBlank { session.email }, style = MaterialTheme.typography.titleSmall)
              Text(session.email, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
              Text(
                "Role: ${if (session.role == UserRole.ADMIN) "ADMIN (Full Dormitory Access)" else "TEACHER (Assigned Students Only)"}",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary,
                fontWeight = FontWeight.Bold,
              )
              Text(
                "Pending sync: ${health.pendingSyncCount} • Last synced: ${DateUtils.formatDisplayDateTime(health.lastSyncedAt)}",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
              )
              if (health.syncError != null) {
                Text(
                  health.syncError,
                  style = MaterialTheme.typography.labelSmall,
                  color = MaterialTheme.colorScheme.error,
                )
              }
            }
          }
          Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            Button(
              onClick = onSyncNow,
              enabled = !health.isSyncing && SupabaseConfig.isConfigured,
              modifier = Modifier.weight(1f).testTag("sync_now_button"),
            ) {
              if (health.isSyncing) {
                CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp, color = MaterialTheme.colorScheme.onPrimary)
              } else {
                Icon(Icons.Default.Sync, contentDescription = null, modifier = Modifier.size(16.dp))
              }
              Spacer(Modifier.width(6.dp))
              Text("Sync Now")
            }
            OutlinedButton(onClick = onSignOut, modifier = Modifier.weight(1f)) {
              Icon(Icons.Default.Logout, contentDescription = null, modifier = Modifier.size(16.dp))
              Spacer(Modifier.width(6.dp))
              Text("Sign Out")
            }
          }
        } else {
          SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
            SegmentedButton(
              selected = !isSignUp,
              onClick = { isSignUp = false },
              shape = SegmentedButtonDefaults.itemShape(0, 2),
            ) { Text("Sign In") }
            SegmentedButton(
              selected = isSignUp,
              onClick = { isSignUp = true },
              shape = SegmentedButtonDefaults.itemShape(1, 2),
            ) { Text("Register") }
          }

          if (isSignUp) {
            OutlinedTextField(
              value = fullName,
              onValueChange = { fullName = it },
              label = { Text("Full Name") },
              singleLine = true,
              modifier = Modifier.fillMaxWidth(),
            )
            Text(
              "New accounts always start as Teacher. Only an Admin can assign Admin access in Supabase or the Admin Panel.",
              style = MaterialTheme.typography.labelSmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }

          OutlinedTextField(
            value = email,
            onValueChange = { email = it },
            label = { Text("Email") },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
            modifier = Modifier.fillMaxWidth().testTag("auth_email_input"),
          )
          OutlinedTextField(
            value = password,
            onValueChange = { password = it },
            label = { Text("Password") },
            singleLine = true,
            visualTransformation = PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
            modifier = Modifier.fillMaxWidth().testTag("auth_password_input"),
          )

          if (!authError.isNullOrBlank()) {
            Text(authError, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
          }
        }
      }
    },
    confirmButton = {
      if (session == null) {
        Button(
          onClick = {
            if (isSignUp) onSignUpTeacher(fullName, email, password)
            else onSignIn(email, password)
          },
          enabled = !authLoading && email.isNotBlank() && password.length >= 6 && (!isSignUp || fullName.isNotBlank()),
          modifier = Modifier.testTag("auth_submit_button"),
        ) {
          if (authLoading) {
            CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp, color = MaterialTheme.colorScheme.onPrimary)
          } else {
            Text(if (isSignUp) "Create Account" else "Sign In")
          }
        }
      } else {
        TextButton(onClick = onDismiss) { Text("Close") }
      }
    },
    dismissButton = {
      if (session == null) {
        TextButton(onClick = onDismiss) { Text("Work Offline") }
      }
    },
  )
}

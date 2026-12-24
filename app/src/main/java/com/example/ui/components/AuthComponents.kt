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
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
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
  val isPendingApproval = session != null && !session.isActive
  val bg = when {
    session == null -> MaterialTheme.colorScheme.surfaceVariant
    isPendingApproval -> AttendanceColors.late(dark).bg
    hasError -> AttendanceColors.absent(dark).bg
    health.isSyncing -> AttendanceColors.excused(dark).bg
    !health.isOnline -> AttendanceColors.late(dark).bg
    health.pendingSyncCount > 0 -> AttendanceColors.late(dark).bg
    else -> AttendanceColors.present(dark).bg
  }
  val fg = when {
    session == null -> MaterialTheme.colorScheme.onSurfaceVariant
    isPendingApproval -> AttendanceColors.late(dark).fg
    hasError -> AttendanceColors.absent(dark).fg
    health.isSyncing -> AttendanceColors.excused(dark).fg
    !health.isOnline -> AttendanceColors.late(dark).fg
    health.pendingSyncCount > 0 -> AttendanceColors.late(dark).fg
    else -> AttendanceColors.present(dark).fg
  }
  val icon = when {
    session == null || !health.isOnline -> Icons.Default.CloudOff
    isPendingApproval -> Icons.Default.CloudOff
    health.isSyncing -> Icons.Default.Sync
    else -> Icons.Default.CloudDone
  }
  val text = when {
    session == null -> "Sign In"
    isPendingApproval -> "Pending"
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
  authSuccess: String?,
  initialForgotMode: Boolean = false,
  initialEmail: String = "",
  onDismiss: () -> Unit,
  onClearMessages: () -> Unit,
  onSignIn: (email: String, password: String) -> Unit,
  onSignUpTeacher: (fullName: String, email: String, password: String, confirmPassword: String) -> Unit,
  onRequestPasswordReset: (email: String) -> Unit,
  onOpenResetScreen: (email: String, forCurrentUser: Boolean) -> Unit,
  onSyncNow: () -> Unit,
  onSignOut: () -> Unit,
) {
  // 0 = Sign In, 1 = Register, 2 = Forgot Password
  var mode by remember(initialForgotMode) { mutableStateOf(if (initialForgotMode) 2 else 0) }
  var fullName by remember { mutableStateOf("") }
  var email by remember(initialEmail) { mutableStateOf(initialEmail) }
  var password by remember { mutableStateOf("") }
  var confirmPassword by remember { mutableStateOf("") }
  var showPassword by remember { mutableStateOf(false) }
  var showConfirmPassword by remember { mutableStateOf(false) }
  val dark = LocalIsDarkTheme.current

  val registerMismatch = mode == 1 && confirmPassword.isNotEmpty() && password != confirmPassword
  val validEmail = com.example.cloud.AuthRedirectParser.isValidEmail(email)

  AlertDialog(
    onDismissRequest = onDismiss,
    title = {
      Text(
        when {
          session != null -> "Supabase Account"
          mode == 1 -> "Create Teacher Account"
          mode == 2 -> "Forgot Password"
          else -> "Sign In"
        },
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
          if (!session.isActive) {
            Surface(
              shape = RoundedCornerShape(8.dp),
              color = AttendanceColors.late(dark).bg,
              border = BorderStroke(1.dp, AttendanceColors.late(dark).fg.copy(alpha = 0.35f)),
              modifier = Modifier.fillMaxWidth().testTag("pending_approval_banner"),
            ) {
              Text(
                "Pending Admin Approval: Your Teacher account cannot sync or view cloud student records until an Admin activates your account in the Admin Panel.",
                style = MaterialTheme.typography.bodySmall,
                color = AttendanceColors.late(dark).fg,
                fontWeight = FontWeight.Medium,
                modifier = Modifier.padding(10.dp),
              )
            }
          }
          Surface(
            shape = RoundedCornerShape(10.dp),
            color = MaterialTheme.colorScheme.surfaceVariant,
            modifier = Modifier.fillMaxWidth(),
          ) {
            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
              Text(session.fullName.ifBlank { session.email }, style = MaterialTheme.typography.titleSmall)
              Text(session.email, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
              Text(
                "Role: ${if (session.role == UserRole.ADMIN) "ADMIN (Full Dormitory Access)" else "TEACHER (Assigned Students Only)"} • ${if (session.isActive) "Active" else "Pending Approval"}",
                style = MaterialTheme.typography.labelMedium,
                color = if (session.isActive) MaterialTheme.colorScheme.primary else AttendanceColors.late(dark).fg,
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
          TextButton(
            onClick = { onOpenResetScreen(session.email, true) },
            modifier = Modifier.align(Alignment.End).testTag("change_password_button"),
          ) {
            Text("Change Password")
          }
        } else {
          SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
            SegmentedButton(
              selected = mode == 0,
              onClick = { mode = 0; onClearMessages() },
              shape = SegmentedButtonDefaults.itemShape(0, 2),
              modifier = Modifier.testTag("auth_tab_signin"),
            ) { Text("Sign In") }
            SegmentedButton(
              selected = mode == 1,
              onClick = { mode = 1; onClearMessages() },
              shape = SegmentedButtonDefaults.itemShape(1, 2),
              modifier = Modifier.testTag("auth_tab_register"),
            ) { Text("Register") }
          }

          if (mode == 1) {
            OutlinedTextField(
              value = fullName,
              onValueChange = { fullName = it },
              label = { Text("Full Name") },
              singleLine = true,
              modifier = Modifier.fillMaxWidth().testTag("auth_fullname_input"),
            )
            Text(
              "Your password is saved securely with Supabase Auth. New accounts start as pending Teacher accounts until approved by an Admin.",
              style = MaterialTheme.typography.labelSmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }

          if (mode == 2) {
            Text(
              "Enter your account email and we will send a password reset link pointing to this app (never localhost).",
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }

          OutlinedTextField(
            value = email,
            onValueChange = { email = it },
            label = { Text("Email") },
            singleLine = true,
            isError = email.isNotBlank() && !validEmail,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
            modifier = Modifier.fillMaxWidth().testTag("auth_email_input"),
          )

          if (mode != 2) {
            OutlinedTextField(
              value = password,
              onValueChange = { password = it },
              label = { Text("Password") },
              singleLine = true,
              visualTransformation = if (showPassword) androidx.compose.ui.text.input.VisualTransformation.None else PasswordVisualTransformation(),
              keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
              trailingIcon = {
                androidx.compose.material3.IconButton(onClick = { showPassword = !showPassword }) {
                  Icon(
                    imageVector = if (showPassword) androidx.compose.material.icons.Icons.Default.VisibilityOff else androidx.compose.material.icons.Icons.Default.Visibility,
                    contentDescription = if (showPassword) "Hide password" else "Show password",
                  )
                }
              },
              modifier = Modifier.fillMaxWidth().testTag("auth_password_input"),
            )
          }

          if (mode == 1) {
            OutlinedTextField(
              value = confirmPassword,
              onValueChange = { confirmPassword = it },
              label = { Text("Confirm Password") },
              singleLine = true,
              isError = registerMismatch,
              visualTransformation = if (showConfirmPassword) androidx.compose.ui.text.input.VisualTransformation.None else PasswordVisualTransformation(),
              keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
              trailingIcon = {
                androidx.compose.material3.IconButton(onClick = { showConfirmPassword = !showConfirmPassword }) {
                  Icon(
                    imageVector = if (showConfirmPassword) androidx.compose.material.icons.Icons.Default.VisibilityOff else androidx.compose.material.icons.Icons.Default.Visibility,
                    contentDescription = if (showConfirmPassword) "Hide confirm password" else "Show confirm password",
                  )
                }
              },
              supportingText = {
                if (registerMismatch) {
                  Text("Passwords do not match.", color = MaterialTheme.colorScheme.error)
                }
              },
              modifier = Modifier.fillMaxWidth().testTag("auth_confirm_password_input"),
            )
          }

          if (mode == 0) {
            TextButton(
              onClick = { mode = 2; onClearMessages() },
              modifier = Modifier.align(Alignment.End).testTag("forgot_password_button"),
            ) {
              Text("Forgot Password?")
            }
          }

          if (mode == 2) {
            Row(
              modifier = Modifier.fillMaxWidth(),
              horizontalArrangement = Arrangement.SpaceBetween,
            ) {
              TextButton(onClick = { mode = 0; onClearMessages() }) {
                Text("Back to Sign In")
              }
              TextButton(
                onClick = { onOpenResetScreen(email, false) },
                modifier = Modifier.testTag("have_reset_code_button"),
              ) {
                Text("Enter Code / Link")
              }
            }
          }

          if (!authSuccess.isNullOrBlank()) {
            Surface(
              shape = RoundedCornerShape(8.dp),
              color = AttendanceColors.present(dark).bg,
              modifier = Modifier.fillMaxWidth().testTag("auth_success_banner"),
            ) {
              Text(
                authSuccess,
                style = MaterialTheme.typography.bodySmall,
                color = AttendanceColors.present(dark).fg,
                fontWeight = FontWeight.Medium,
                modifier = Modifier.padding(10.dp),
              )
            }
          }

          if (!authError.isNullOrBlank()) {
            Text(
              authError,
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.error,
              modifier = Modifier.testTag("auth_error_text"),
            )
          }
        }
      }
    },
    confirmButton = {
      if (session == null) {
        val enabled = when (mode) {
          1 -> !authLoading && fullName.isNotBlank() && validEmail && password.length >= 6 && password == confirmPassword
          2 -> !authLoading && validEmail && SupabaseConfig.isConfigured
          else -> !authLoading && validEmail && password.isNotEmpty()
        }
        Button(
          onClick = {
            when (mode) {
              1 -> onSignUpTeacher(fullName, email, password, confirmPassword)
              2 -> onRequestPasswordReset(email)
              else -> onSignIn(email, password)
            }
          },
          enabled = enabled,
          modifier = Modifier.testTag("auth_submit_button"),
        ) {
          if (authLoading) {
            CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp, color = MaterialTheme.colorScheme.onPrimary)
          } else {
            Text(
              when (mode) {
                1 -> "Create Account"
                2 -> "Send Reset Link"
                else -> "Sign In"
              }
            )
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

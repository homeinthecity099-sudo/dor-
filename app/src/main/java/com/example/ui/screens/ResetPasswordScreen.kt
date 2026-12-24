package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.LockReset
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.example.cloud.AuthRedirectParser
import com.example.ui.PasswordResetState
import com.example.ui.theme.AttendanceColors
import com.example.ui.theme.LocalIsDarkTheme

@Composable
fun ResetPasswordScreen(
  resetState: PasswordResetState,
  onSubmitReset: (
    newPassword: String,
    confirmPassword: String,
    manualEmail: String,
    manualCode: String,
    pastedLink: String,
  ) -> Unit,
  onRequestNewLink: (email: String) -> Unit,
  onBack: () -> Unit,
) {
  val dark = LocalIsDarkTheme.current
  val hasVerifiedToken = !resetState.recoveryAccessToken.isNullOrBlank()

  var manualMode by remember { mutableIntStateOf(0) } // 0 = OTP code, 1 = Paste link
  var manualEmail by remember(resetState.email) { mutableStateOf(resetState.email) }
  var manualCode by remember { mutableStateOf("") }
  var pastedLink by remember { mutableStateOf("") }
  var newPassword by remember { mutableStateOf("") }
  var confirmPassword by remember { mutableStateOf("") }
  var showNewPassword by remember { mutableStateOf(false) }
  var showConfirmPassword by remember { mutableStateOf(false) }

  val validationError = remember(newPassword, confirmPassword) {
    if (newPassword.isEmpty() && confirmPassword.isEmpty()) null
    else AuthRedirectParser.validateNewPassword(newPassword, confirmPassword)
  }

  val manualReady = hasVerifiedToken ||
    (manualMode == 0 && AuthRedirectParser.isValidEmail(manualEmail) && manualCode.trim().length >= 4) ||
    (manualMode == 1 && pastedLink.isNotBlank())

  val canSubmit = !resetState.isLoading &&
    manualReady &&
    newPassword.length >= 6 &&
    newPassword == confirmPassword

  Column(
    modifier = Modifier
      .fillMaxSize()
      .verticalScroll(rememberScrollState())
      .padding(16.dp),
    horizontalAlignment = Alignment.CenterHorizontally,
    verticalArrangement = Arrangement.spacedBy(14.dp),
  ) {
    Surface(
      shape = RoundedCornerShape(16.dp),
      color = MaterialTheme.colorScheme.surface,
      border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
      modifier = Modifier.fillMaxWidth().widthIn(max = 520.dp),
    ) {
      Column(
        modifier = Modifier.padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
      ) {
        Row(
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
          Icon(
            Icons.Default.LockReset,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(28.dp),
          )
          Column {
            Text(
              text = if (resetState.isSignedInChangePassword) "Change Password" else "Reset Password",
              style = MaterialTheme.typography.titleLarge,
              fontWeight = FontWeight.Bold,
            )
            Text(
              text = if (resetState.email.isNotBlank()) resetState.email else "Choose a new password for your Supabase account",
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }
        }

        if (hasVerifiedToken) {
          val okPalette = AttendanceColors.present(dark)
          Surface(
            shape = RoundedCornerShape(10.dp),
            color = okPalette.bg,
            border = BorderStroke(1.dp, okPalette.fg.copy(alpha = 0.35f)),
            modifier = Modifier.fillMaxWidth(),
          ) {
            Row(
              modifier = Modifier.padding(10.dp),
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
              Icon(Icons.Default.CheckCircle, contentDescription = null, tint = okPalette.fg, modifier = Modifier.size(18.dp))
              Text(
                text = if (resetState.isSignedInChangePassword) {
                  "Signed-in session verified. Enter your new password below."
                } else {
                  "Recovery link verified. Enter and confirm your new password below."
                },
                style = MaterialTheme.typography.bodySmall,
                color = okPalette.fg,
                fontWeight = FontWeight.Medium,
              )
            }
          }
        } else {
          Text(
            text = "Opened the reset email on another device? Paste the recovery link or enter the verification code from your email.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
          SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
            SegmentedButton(
              selected = manualMode == 0,
              onClick = { manualMode = 0 },
              shape = SegmentedButtonDefaults.itemShape(0, 2),
              modifier = Modifier.testTag("reset_mode_code"),
            ) { Text("Email Code") }
            SegmentedButton(
              selected = manualMode == 1,
              onClick = { manualMode = 1 },
              shape = SegmentedButtonDefaults.itemShape(1, 2),
              modifier = Modifier.testTag("reset_mode_link"),
            ) { Text("Paste Link") }
          }

          if (manualMode == 0) {
            OutlinedTextField(
              value = manualEmail,
              onValueChange = { manualEmail = it },
              label = { Text("Account Email") },
              singleLine = true,
              keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
              modifier = Modifier.fillMaxWidth().testTag("reset_email_input"),
            )
            OutlinedTextField(
              value = manualCode,
              onValueChange = { manualCode = it.trim() },
              label = { Text("Recovery Code (from email)") },
              singleLine = true,
              keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
              modifier = Modifier.fillMaxWidth().testTag("reset_code_input"),
            )
          } else {
            OutlinedTextField(
              value = pastedLink,
              onValueChange = { pastedLink = it },
              label = { Text("Full Recovery URL") },
              placeholder = { Text("studyprep://auth/reset-password#access_token=...") },
              minLines = 2,
              maxLines = 4,
              modifier = Modifier.fillMaxWidth().testTag("reset_link_input"),
            )
          }
        }

        OutlinedTextField(
          value = newPassword,
          onValueChange = { newPassword = it },
          label = { Text("New Password") },
          singleLine = true,
          visualTransformation = if (showNewPassword) VisualTransformation.None else PasswordVisualTransformation(),
          keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
          trailingIcon = {
            IconButton(onClick = { showNewPassword = !showNewPassword }) {
              Icon(
                imageVector = if (showNewPassword) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                contentDescription = if (showNewPassword) "Hide new password" else "Show new password",
              )
            }
          },
          supportingText = { Text("Minimum 6 characters (8+ recommended).") },
          modifier = Modifier.fillMaxWidth().testTag("reset_new_password_input"),
        )

        OutlinedTextField(
          value = confirmPassword,
          onValueChange = { confirmPassword = it },
          label = { Text("Confirm Password") },
          singleLine = true,
          isError = confirmPassword.isNotEmpty() && newPassword != confirmPassword,
          visualTransformation = if (showConfirmPassword) VisualTransformation.None else PasswordVisualTransformation(),
          keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
          trailingIcon = {
            IconButton(onClick = { showConfirmPassword = !showConfirmPassword }) {
              Icon(
                imageVector = if (showConfirmPassword) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                contentDescription = if (showConfirmPassword) "Hide confirm password" else "Show confirm password",
              )
            }
          },
          supportingText = {
            if (confirmPassword.isNotEmpty() && newPassword != confirmPassword) {
              Text("Passwords do not match.", color = MaterialTheme.colorScheme.error)
            }
          },
          modifier = Modifier.fillMaxWidth().testTag("reset_confirm_password_input"),
        )

        val displayError = resetState.error ?: validationError
        if (!displayError.isNullOrBlank()) {
          val errPalette = AttendanceColors.absent(dark)
          Surface(
            shape = RoundedCornerShape(10.dp),
            color = errPalette.bg,
            border = BorderStroke(1.dp, errPalette.fg.copy(alpha = 0.35f)),
            modifier = Modifier.fillMaxWidth().testTag("reset_error_banner"),
          ) {
            Row(
              modifier = Modifier.padding(10.dp),
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
              Icon(Icons.Default.ErrorOutline, contentDescription = null, tint = errPalette.fg, modifier = Modifier.size(18.dp))
              Text(displayError, style = MaterialTheme.typography.bodySmall, color = errPalette.fg)
            }
          }
        }

        if (!resetState.successMessage.isNullOrBlank()) {
          val okPalette = AttendanceColors.present(dark)
          Surface(
            shape = RoundedCornerShape(10.dp),
            color = okPalette.bg,
            modifier = Modifier.fillMaxWidth(),
          ) {
            Text(
              text = resetState.successMessage,
              style = MaterialTheme.typography.bodySmall,
              color = okPalette.fg,
              fontWeight = FontWeight.Medium,
              modifier = Modifier.padding(10.dp),
            )
          }
        }

        Button(
          onClick = {
            onSubmitReset(
              newPassword,
              confirmPassword,
              manualEmail,
              if (manualMode == 0) manualCode else "",
              if (manualMode == 1) pastedLink else "",
            )
          },
          enabled = canSubmit,
          modifier = Modifier.fillMaxWidth().testTag("reset_submit_button"),
        ) {
          if (resetState.isLoading) {
            CircularProgressIndicator(
              modifier = Modifier.size(18.dp),
              strokeWidth = 2.dp,
              color = MaterialTheme.colorScheme.onPrimary,
            )
            Spacer(Modifier.width(8.dp))
            Text("Updating Password...")
          } else {
            Text(if (hasVerifiedToken) "Update Password" else "Verify & Update Password")
          }
        }

        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically,
        ) {
          OutlinedButton(
            onClick = onBack,
            enabled = !resetState.isLoading,
            modifier = Modifier.testTag("reset_back_button"),
          ) {
            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = null, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(6.dp))
            Text("Back")
          }

          if (!resetState.isSignedInChangePassword) {
            TextButton(
              onClick = { onRequestNewLink(manualEmail) },
              enabled = !resetState.isLoading,
              modifier = Modifier.testTag("reset_request_new_link_button"),
            ) {
              Text("Request New Link")
            }
          }
        }
      }
    }
  }
}

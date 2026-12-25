package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.SystemUpdate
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
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.heightIn
import androidx.compose.ui.Alignment
import com.example.BuildConfig
import com.example.cloud.AppUpdateUiState
import com.example.data.SettingsEntity
import com.example.ui.StudyPrepUiState

@Composable
fun SettingsScreen(
  state: StudyPrepUiState,
  onSaveSettings: (SettingsEntity) -> Unit,
  onSelectBackupFolder: () -> Unit,
  onCheckForUpdates: () -> Unit,
  onPauseUpdateDownload: () -> Unit = {},
  onResumeUpdateDownload: (com.example.cloud.AppReleaseInfo) -> Unit = {},
  onCancelUpdateDownload: (com.example.cloud.AppReleaseInfo?) -> Unit = {},
  onShowUpdateDialog: () -> Unit = {},
) {
  val strings = state.strings
  val s = state.settings

  var schoolName by remember(s) { mutableStateOf(s.schoolName) }
  var teacherName by remember(s) { mutableStateOf(s.teacherName) }
  var shift1Start by remember(s) { mutableStateOf(s.shift1Start) }
  var shift1End by remember(s) { mutableStateOf(s.shift1End) }
  var shift2Start by remember(s) { mutableStateOf(s.shift2Start) }
  var shift2End by remember(s) { mutableStateOf(s.shift2End) }
  var attnAbs by remember(s) { mutableStateOf(s.attnUnexcusedAbsences.toString()) }
  var attnLate by remember(s) { mutableStateOf(s.attnLateCount.toString()) }
  var attnMin by remember(s) { mutableStateOf(s.attnLateMinutes.toString()) }
  var critAbs by remember(s) { mutableStateOf(s.critUnexcusedAbsences.toString()) }
  var critComboAbs by remember(s) { mutableStateOf(s.critAbsencesForCombo.toString()) }
  var critComboLate by remember(s) { mutableStateOf(s.critLateForCombo.toString()) }
  var critMin by remember(s) { mutableStateOf(s.critLateMinutes.toString()) }
  var language by remember(s) { mutableStateOf(s.language) }
  var themeMode by remember(s) { mutableStateOf(s.themeMode) }

  LazyColumn(
    modifier = Modifier.fillMaxSize(),
    contentPadding = PaddingValues(16.dp),
    verticalArrangement = Arrangement.spacedBy(12.dp),
  ) {
    // Institution Info
    item {
      SettingsCard(title = strings.schoolName) {
        OutlinedTextField(
          value = schoolName,
          onValueChange = { schoolName = it },
          label = { Text(strings.schoolName) },
          singleLine = true,
          modifier = Modifier.fillMaxWidth(),
        )
        OutlinedTextField(
          value = teacherName,
          onValueChange = { teacherName = it },
          label = { Text(strings.teacherName) },
          singleLine = true,
          modifier = Modifier.fillMaxWidth(),
        )
      }
    }

    // Language & Theme
    item {
      SettingsCard(title = "${strings.language} & ${strings.theme}") {
        Text(strings.language, style = MaterialTheme.typography.labelLarge)
        SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
          val langs = listOf("en" to "English", "ru" to "Русский", "tg" to "Тоҷикӣ")
          langs.forEachIndexed { idx, (code, label) ->
            SegmentedButton(
              selected = language == code,
              onClick = {
                language = code
                onSaveSettings(s.copy(language = code, themeMode = themeMode))
              },
              shape = SegmentedButtonDefaults.itemShape(idx, langs.size),
            ) {
              Text(label, maxLines = 1)
            }
          }
        }
        Text(strings.theme, style = MaterialTheme.typography.labelLarge)
        SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
          val themes = listOf("light" to strings.light, "dark" to strings.dark, "system" to strings.system)
          themes.forEachIndexed { idx, (code, label) ->
            SegmentedButton(
              selected = themeMode == code,
              onClick = {
                themeMode = code
                onSaveSettings(s.copy(language = language, themeMode = code))
              },
              shape = SegmentedButtonDefaults.itemShape(idx, themes.size),
            ) {
              Text(label, maxLines = 1)
            }
          }
        }
      }
    }

    // Shift Times
    item {
      SettingsCard(title = strings.shiftTimes) {
        Text(strings.shift1, style = MaterialTheme.typography.labelLarge)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          OutlinedTextField(value = shift1Start, onValueChange = { shift1Start = it }, label = { Text("Start") }, singleLine = true, modifier = Modifier.weight(1f))
          OutlinedTextField(value = shift1End, onValueChange = { shift1End = it }, label = { Text("End") }, singleLine = true, modifier = Modifier.weight(1f))
        }
        Text(strings.shift2, style = MaterialTheme.typography.labelLarge)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          OutlinedTextField(value = shift2Start, onValueChange = { shift2Start = it }, label = { Text("Start") }, singleLine = true, modifier = Modifier.weight(1f))
          OutlinedTextField(value = shift2End, onValueChange = { shift2End = it }, label = { Text("End") }, singleLine = true, modifier = Modifier.weight(1f))
        }
      }
    }

    // Warning Thresholds
    item {
      SettingsCard(title = strings.warningThresholds) {
        Text("${strings.attention} (Orange)", style = MaterialTheme.typography.labelLarge)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          NumField(attnAbs, { attnAbs = it }, "Absences", Modifier.weight(1f))
          NumField(attnLate, { attnLate = it }, "Late #", Modifier.weight(1f))
          NumField(attnMin, { attnMin = it }, "Late Min", Modifier.weight(1f))
        }
        Text("${strings.critical} (Red)", style = MaterialTheme.typography.labelLarge)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          NumField(critAbs, { critAbs = it }, "Absences", Modifier.weight(1f))
          NumField(critMin, { critMin = it }, "Late Min", Modifier.weight(1f))
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          NumField(critComboAbs, { critComboAbs = it }, "Combo Abs", Modifier.weight(1f))
          NumField(critComboLate, { critComboLate = it }, "Combo Late", Modifier.weight(1f))
        }
      }
    }

    // Backup Folder Shortcut
    item {
      SettingsCard(title = strings.selectBackupFolder) {
        Text(
          if (s.backupFolderUri.isNotBlank()) "External backup folder connected." else "Choose an external folder (Documents, SD card, or USB drive) for automatic mirror backups.",
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        OutlinedButton(
          onClick = onSelectBackupFolder,
          modifier = Modifier.heightIn(min = 48.dp),
        ) {
          Icon(Icons.Default.FolderOpen, contentDescription = null, modifier = Modifier.size(16.dp))
          Spacer(Modifier.width(6.dp))
          Text(strings.selectBackupFolder)
        }
      }
    }

    // App Updates (Supabase private storage, no Google Play / Firebase)
    item {
      val updateState = state.updateState
      val isChecking = updateState is AppUpdateUiState.Checking
      val isDownloading = updateState is AppUpdateUiState.Downloading
      val isPaused = updateState is AppUpdateUiState.Paused
      val isVerifying = updateState is AppUpdateUiState.Verifying
      val validator = com.example.cloud.AppUpdateValidator
      val statusText = when (updateState) {
        AppUpdateUiState.Idle -> "Check for new signed versions published for this school."
        AppUpdateUiState.Checking -> "Checking Supabase for a newer version…"
        is AppUpdateUiState.UpToDate -> "You are on the latest version."
        is AppUpdateUiState.Available -> if (updateState.resumeBytes > 0L) {
          "Update v${updateState.release.versionName} (${validator.formatBytesMb(updateState.resumeBytes)} saved) ready to resume."
        } else {
          "Update available: v${updateState.release.versionName} (${updateState.release.versionCode})"
        }
        is AppUpdateUiState.Downloading -> {
          val pct = (updateState.progress * 100f).toInt().coerceIn(0, 100)
          val size = if (updateState.totalBytes > 0L) {
            "${validator.formatBytesMb(updateState.bytesRead)} / ${validator.formatBytesMb(updateState.totalBytes)}"
          } else {
            validator.formatBytesMb(updateState.bytesRead)
          }
          if (updateState.isRetrying) {
            "Retrying (${updateState.retryAttempt}/${updateState.maxRetries}) at $size ($pct%)…"
          } else {
            "Downloading v${updateState.release.versionName}: $size ($pct%) • ${validator.formatSpeed(updateState.speedBytesPerSec)} • ${validator.formatEta(updateState.etaSeconds)}"
          }
        }
        is AppUpdateUiState.Paused -> {
          val pct = (updateState.progress * 100f).toInt().coerceIn(0, 100)
          val size = if (updateState.totalBytes > 0L) {
            "${validator.formatBytesMb(updateState.bytesRead)} / ${validator.formatBytesMb(updateState.totalBytes)}"
          } else {
            validator.formatBytesMb(updateState.bytesRead)
          }
          if (updateState.waitingForNetwork) {
            "Waiting for internet — $size ($pct%) saved. Will auto-resume when connected."
          } else {
            "Paused — $size ($pct%) saved."
          }
        }
        is AppUpdateUiState.Verifying -> "Verifying APK checksum and signing certificate…"
        is AppUpdateUiState.ReadyToInstall -> "Verified update v${updateState.release.versionName} is ready to install."
        is AppUpdateUiState.Error -> updateState.message
      }
      SettingsCard(title = "App Updates") {
        Text(
          text = "Installed version: v${BuildConfig.VERSION_NAME} (code ${BuildConfig.VERSION_CODE})",
          style = MaterialTheme.typography.bodyMedium,
        )
        Text(
          text = statusText,
          style = MaterialTheme.typography.bodySmall,
          color = if (updateState is AppUpdateUiState.Error) {
            MaterialTheme.colorScheme.error
          } else {
            MaterialTheme.colorScheme.onSurfaceVariant
          },
        )
        if (isDownloading) {
          val progress = (updateState as AppUpdateUiState.Downloading).progress.coerceIn(0f, 1f)
          androidx.compose.material3.LinearProgressIndicator(
            progress = { progress },
            modifier = Modifier.fillMaxWidth(),
          )
        } else if (isPaused) {
          val progress = (updateState as AppUpdateUiState.Paused).progress.coerceIn(0f, 1f)
          androidx.compose.material3.LinearProgressIndicator(
            progress = { progress },
            modifier = Modifier.fillMaxWidth(),
          )
        }
        Row(
          horizontalArrangement = Arrangement.spacedBy(8.dp),
          modifier = Modifier.fillMaxWidth(),
        ) {
          when {
            isDownloading -> {
              OutlinedButton(
                onClick = onPauseUpdateDownload,
                modifier = Modifier.heightIn(min = 48.dp).testTag("settings_pause_update_button"),
              ) { Text("Pause") }
              OutlinedButton(
                onClick = onShowUpdateDialog,
                modifier = Modifier.heightIn(min = 48.dp).testTag("settings_show_update_button"),
              ) { Text("Details") }
            }
            isPaused -> {
              val paused = updateState as AppUpdateUiState.Paused
              Button(
                onClick = { onResumeUpdateDownload(paused.release) },
                modifier = Modifier.heightIn(min = 48.dp).testTag("settings_resume_update_button"),
              ) { Text("Resume") }
              OutlinedButton(
                onClick = { onCancelUpdateDownload(paused.release) },
                modifier = Modifier.heightIn(min = 48.dp).testTag("settings_cancel_update_button"),
              ) { Text("Cancel") }
            }
            updateState is AppUpdateUiState.ReadyToInstall -> {
              Button(
                onClick = onShowUpdateDialog,
                modifier = Modifier.heightIn(min = 48.dp).testTag("settings_install_update_button"),
              ) { Text("Install") }
            }
            else -> {
              OutlinedButton(
                onClick = onCheckForUpdates,
                enabled = !isChecking && !isVerifying,
                modifier = Modifier.heightIn(min = 48.dp).testTag("settings_check_updates_button"),
              ) {
                if (isChecking) {
                  CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                } else {
                  Icon(Icons.Default.SystemUpdate, contentDescription = null, modifier = Modifier.size(18.dp))
                }
                Spacer(Modifier.width(8.dp))
                Text(if (isChecking) "Checking…" else "Check for Updates")
              }
            }
          }
        }
      }
    }

    item {
      Button(
        onClick = {
          onSaveSettings(
            s.copy(
              schoolName = schoolName.trim().ifBlank { "Dormitory Evening Study Prep" },
              teacherName = teacherName.trim(),
              shift1Start = shift1Start.trim().ifBlank { "17:00" },
              shift1End = shift1End.trim().ifBlank { "17:40" },
              shift2Start = shift2Start.trim().ifBlank { "18:30" },
              shift2End = shift2End.trim().ifBlank { "19:45" },
              attnUnexcusedAbsences = attnAbs.toIntOrNull()?.coerceAtLeast(1) ?: 1,
              attnLateCount = attnLate.toIntOrNull()?.coerceAtLeast(1) ?: 2,
              attnLateMinutes = attnMin.toIntOrNull()?.coerceAtLeast(1) ?: 20,
              critUnexcusedAbsences = critAbs.toIntOrNull()?.coerceAtLeast(1) ?: 3,
              critAbsencesForCombo = critComboAbs.toIntOrNull()?.coerceAtLeast(1) ?: 2,
              critLateForCombo = critComboLate.toIntOrNull()?.coerceAtLeast(1) ?: 2,
              critLateMinutes = critMin.toIntOrNull()?.coerceAtLeast(1) ?: 45,
              language = language,
              themeMode = themeMode,
            )
          )
        },
        modifier = Modifier.fillMaxWidth().testTag("settings_save_button"),
      ) {
        Icon(Icons.Default.Save, contentDescription = null, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(8.dp))
        Text(strings.save)
      }
    }
  }
}

@Composable
private fun SettingsCard(title: String, content: @Composable () -> Unit) {
  Surface(
    shape = RoundedCornerShape(14.dp),
    color = MaterialTheme.colorScheme.surface,
    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
    modifier = Modifier.fillMaxWidth(),
  ) {
    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
      Text(title, style = MaterialTheme.typography.titleMedium)
      content()
    }
  }
}

@Composable
private fun NumField(
  value: String,
  onValueChange: (String) -> Unit,
  label: String,
  modifier: Modifier = Modifier,
) {
  OutlinedTextField(
    value = value,
    onValueChange = { onValueChange(it.filter(Char::isDigit).take(4)) },
    label = { Text(label) },
    singleLine = true,
    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
    modifier = modifier,
  )
}

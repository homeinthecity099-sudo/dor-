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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Backup
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.FileDownload
import androidx.compose.material.icons.filled.FileUpload
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Restore
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.unit.dp
import com.example.data.BackupLogEntity
import com.example.domain.BackupPreview
import com.example.domain.DateUtils
import com.example.ui.StudyPrepUiState
import com.example.ui.components.EmptyStatePanel

@Composable
fun BackupCenterScreen(
  state: StudyPrepUiState,
  onCreateBackupNow: () -> Unit,
  onSelectBackupFolder: () -> Unit,
  onExportJson: () -> Unit,
  onImportJson: () -> Unit,
  onExportExcelFull: () -> Unit,
  onShareBackup: (BackupLogEntity?) -> Unit,
  onShareExcelFull: () -> Unit,
  onRestoreLog: (BackupLogEntity, Boolean) -> Unit,
  onDeleteLog: (BackupLogEntity) -> Unit,
  onConfirmBackupPreview: (Boolean) -> Unit,
  onDismissBackupPreview: () -> Unit,
) {
  val strings = state.strings
  var restoreDialogLog by remember { mutableStateOf<BackupLogEntity?>(null) }

  LazyColumn(
    modifier = Modifier.fillMaxSize(),
    contentPadding = PaddingValues(16.dp),
    verticalArrangement = Arrangement.spacedBy(12.dp),
  ) {
    // Database Health & Path Card
    item {
      Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
      ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
          Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Icon(Icons.Default.Storage, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
            Text(strings.dbLocation, style = MaterialTheme.typography.titleMedium)
          }
          Text(
            state.health.dbPath.ifBlank { "study_prep_attendance.db" },
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
          Text(
            "SQLite WAL Mode • ${formatBytes(state.health.dbSizeBytes)} • ${state.students.size} students • ${state.attendance.size} marks",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.primary,
          )
          Text(
            "Last Successful Save: ${DateUtils.formatDisplayDateTime(state.health.lastSavedAt)}",
            style = MaterialTheme.typography.bodySmall,
          )
          Text(
            "Auto-backups also saved to: Documents/StudyPrep/Backups",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.primary,
          )
          if (state.settings.backupFolderUri.isNotBlank()) {
            Text(
              "Extra SAF mirror folder connected",
              style = MaterialTheme.typography.labelSmall,
              color = MaterialTheme.colorScheme.primary,
            )
          }
          if (state.health.saveError != null) {
            Text(
              "Warning: ${state.health.saveError}",
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.error,
              fontWeight = FontWeight.Bold,
            )
          }
        }
      }
    }

    // Actions Grid
    item {
      Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Button(
          onClick = onCreateBackupNow,
          modifier = Modifier.fillMaxWidth().testTag("backup_create_now_button"),
        ) {
          Icon(Icons.Default.Backup, contentDescription = null, modifier = Modifier.size(18.dp))
          Spacer(Modifier.width(8.dp))
          Text(strings.createBackupNow)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
          OutlinedButton(onClick = onExportJson, modifier = Modifier.weight(1f)) {
            Icon(Icons.Default.FileDownload, contentDescription = null, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(4.dp))
            Text(strings.exportJson, maxLines = 1)
          }
          OutlinedButton(onClick = onImportJson, modifier = Modifier.weight(1f)) {
            Icon(Icons.Default.FileUpload, contentDescription = null, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(4.dp))
            Text(strings.importJson, maxLines = 1)
          }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
          OutlinedButton(onClick = { onShareBackup(null) }, modifier = Modifier.weight(1f).testTag("backup_transfer_phone_button")) {
            Icon(Icons.Default.Share, contentDescription = null, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(4.dp))
            Text("Transfer Phone", maxLines = 1)
          }
          OutlinedButton(onClick = onShareExcelFull, modifier = Modifier.weight(1f)) {
            Icon(Icons.Default.Share, contentDescription = null, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(4.dp))
            Text("Share .XLSX", maxLines = 1)
          }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
          OutlinedButton(onClick = onSelectBackupFolder, modifier = Modifier.weight(1f)) {
            Icon(Icons.Default.FolderOpen, contentDescription = null, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(4.dp))
            Text("SAF Folder", maxLines = 1)
          }
          OutlinedButton(onClick = onExportExcelFull, modifier = Modifier.weight(1f)) {
            Icon(Icons.Default.FileDownload, contentDescription = null, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(4.dp))
            Text("Save .XLSX", maxLines = 1)
          }
        }
        Text(
          "Supports validating and recovering previous Study Prep Attendance JSON exports. Pre-import, pre-delete, and pre-restore backups are created automatically and never silently overwritten.",
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }
    }

    item {
      Text("${strings.backupHistory} (${state.backupLogs.size})", style = MaterialTheme.typography.titleMedium)
    }

    if (state.backupLogs.isEmpty()) {
      item {
        EmptyStatePanel(
          title = "No backups created yet",
          hint = "Tap 'Create Backup Now' to save a validated snapshot of your SQLite database.",
        )
      }
    } else {
      items(state.backupLogs, key = { it.id }) { log ->
        Surface(
          shape = RoundedCornerShape(12.dp),
          color = MaterialTheme.colorScheme.surface,
          border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
          modifier = Modifier.fillMaxWidth(),
        ) {
          Row(
            modifier = Modifier.padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
          ) {
            Column(modifier = Modifier.weight(1f)) {
              Text("[${log.type}] ${log.fileName}", style = MaterialTheme.typography.titleSmall, maxLines = 1)
              Text(
                "${DateUtils.formatDisplayDateTime(log.createdAt)} • ${log.studentCount} students • ${log.attendanceCount} marks • ${formatBytes(log.sizeBytes)}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
              )
              if (log.note.isNotBlank()) {
                Text(log.note, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
              }
            }
            IconButton(onClick = { onShareBackup(log) }) {
              Icon(Icons.Default.Share, contentDescription = "Share backup", tint = MaterialTheme.colorScheme.primary)
            }
            IconButton(onClick = { restoreDialogLog = log }) {
              Icon(Icons.Default.Restore, contentDescription = strings.restoreBackup, tint = MaterialTheme.colorScheme.primary)
            }
            IconButton(onClick = { onDeleteLog(log) }) {
              Icon(Icons.Default.Delete, contentDescription = strings.delete, tint = MaterialTheme.colorScheme.error)
            }
          }
        }
      }
    }
  }

  restoreDialogLog?.let { log ->
    AlertDialog(
      onDismissRequest = { restoreDialogLog = null },
      title = { Text("Restore Backup") },
      text = {
        Text("Restore '${log.fileName}' (${log.studentCount} students, ${log.attendanceCount} marks)? A safety PRE_RESTORE backup will be saved automatically first.")
      },
      confirmButton = {
        Button(onClick = {
          onRestoreLog(log, true)
          restoreDialogLog = null
        }) {
          Text("Merge Safely")
        }
      },
      dismissButton = {
        Row {
          TextButton(onClick = {
            onRestoreLog(log, false)
            restoreDialogLog = null
          }) {
            Text("Replace All", color = MaterialTheme.colorScheme.error)
          }
          TextButton(onClick = { restoreDialogLog = null }) { Text(strings.cancel) }
        }
      },
    )
  }

  state.backupPreview?.let { preview: BackupPreview ->
    AlertDialog(
      onDismissRequest = onDismissBackupPreview,
      title = { Text("Validated Backup Preview") },
      text = {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
          Text("File: ${preview.sourceName}", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
          Text("Format: ${preview.formatLabel}", style = MaterialTheme.typography.bodySmall)
          Text("Created: ${preview.createdAt}", style = MaterialTheme.typography.bodySmall)
          Text(
            "Found: ${preview.studentCount} student(s), ${preview.attendanceCount} attendance mark(s), ${preview.sessionDateCount} date(s)",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.primary,
          )
          if (preview.isLegacyFormat) {
            Text(
              "Legacy Study Prep export detected — ready to migrate safely into permanent SQLite!",
              style = MaterialTheme.typography.labelSmall,
              color = MaterialTheme.colorScheme.primary,
            )
          }
        }
      },
      confirmButton = {
        Button(onClick = { onConfirmBackupPreview(true) }) { Text("Merge Safely") }
      },
      dismissButton = {
        Row {
          TextButton(onClick = { onConfirmBackupPreview(false) }) {
            Text("Replace All", color = MaterialTheme.colorScheme.error)
          }
          TextButton(onClick = onDismissBackupPreview) { Text(strings.cancel) }
        }
      },
    )
  }
}

private fun formatBytes(bytes: Long): String = when {
  bytes < 1024L -> "$bytes B"
  bytes < 1024L * 1024L -> "${bytes / 1024L} KB"
  else -> String.format(java.util.Locale.US, "%.1f MB", bytes / (1024.0 * 1024.0))
}

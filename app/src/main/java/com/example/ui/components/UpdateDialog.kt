package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.cloud.AppReleaseInfo
import com.example.cloud.AppUpdateUiState
import com.example.cloud.AppUpdateValidator

@Composable
fun UpdateDialog(
  updateState: AppUpdateUiState,
  onStartDownload: (AppReleaseInfo) -> Unit,
  onInstallApk: (AppUpdateUiState.ReadyToInstall) -> Unit,
  onOpenUnknownSourcesSettings: () -> Unit,
  onRetryCheck: () -> Unit,
  onDismiss: () -> Unit,
) {
  val isBusyDownloading = updateState is AppUpdateUiState.Downloading || updateState is AppUpdateUiState.Verifying

  when (updateState) {
    is AppUpdateUiState.Available -> {
      AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(Icons.Default.SystemUpdate, contentDescription = "App update available") },
        title = { Text("Update Available") },
        text = {
          ReleaseDetailsBody(
            release = updateState.release,
            installedVersionCode = updateState.installedVersionCode,
            installedVersionName = updateState.installedVersionName,
          )
        },
        confirmButton = {
          Button(
            onClick = { onStartDownload(updateState.release) },
            modifier = Modifier.heightIn(min = 48.dp).testTag("update_now_button"),
          ) {
            Icon(Icons.Default.Download, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
            Text("Update Now")
          }
        },
        dismissButton = {
          TextButton(
            onClick = onDismiss,
            modifier = Modifier.heightIn(min = 48.dp).testTag("update_later_button"),
          ) {
            Text("Later")
          }
        },
      )
    }

    is AppUpdateUiState.Downloading -> {
      val percent = (updateState.progress * 100f).toInt().coerceIn(0, 100)
      val sizeText = if (updateState.totalBytes > 0L) {
        "${AppUpdateValidator.formatBytesMb(updateState.bytesRead)} / ${AppUpdateValidator.formatBytesMb(updateState.totalBytes)}"
      } else {
        AppUpdateValidator.formatBytesMb(updateState.bytesRead)
      }
      AlertDialog(
        onDismissRequest = { /* Keep open while downloading */ },
        icon = { Icon(Icons.Default.Download, contentDescription = "Downloading update") },
        title = { Text("Downloading v${updateState.release.versionName}") },
        text = {
          Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(
              "Downloading signed update package from private storage...",
              style = MaterialTheme.typography.bodyMedium,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (updateState.totalBytes > 0L) {
              LinearProgressIndicator(
                progress = { updateState.progress.coerceIn(0f, 1f) },
                modifier = Modifier.fillMaxWidth().height(8.dp).testTag("update_progress_bar"),
              )
            } else {
              LinearProgressIndicator(
                modifier = Modifier.fillMaxWidth().height(8.dp).testTag("update_progress_bar"),
              )
            }
            Row(
              modifier = Modifier.fillMaxWidth(),
              horizontalArrangement = Arrangement.SpaceBetween,
            ) {
              Text(sizeText, style = MaterialTheme.typography.labelMedium)
              if (updateState.totalBytes > 0L) {
                Text("$percent%", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
              }
            }
          }
        },
        confirmButton = {
          TextButton(
            onClick = {},
            enabled = !isBusyDownloading,
            modifier = Modifier.heightIn(min = 48.dp),
          ) {
            Text("Please wait…")
          }
        },
      )
    }

    is AppUpdateUiState.Verifying -> {
      AlertDialog(
        onDismissRequest = { /* Keep open while verifying */ },
        icon = { Icon(Icons.Default.Security, contentDescription = "Verifying update") },
        title = { Text("Verifying Update") },
        text = {
          Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(
              "Checking SHA-256 checksum, package name, and signing certificate before installation…",
              style = MaterialTheme.typography.bodyMedium,
            )
            LinearProgressIndicator(modifier = Modifier.fillMaxWidth().height(8.dp))
          }
        },
        confirmButton = {},
      )
    }

    is AppUpdateUiState.ReadyToInstall -> {
      AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(Icons.Default.VerifiedUser, contentDescription = "Verified update ready") },
        title = {
          Text(
            if (updateState.needsUnknownSourcesPermission) {
              "Allow App Installs"
            } else {
              "Ready to Install"
            }
          )
        },
        text = {
          Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(
              if (updateState.needsUnknownSourcesPermission) {
                "Version ${updateState.release.versionName} (${updateState.release.versionCode}) passed all security checks. " +
                  "Enable \"Install unknown apps\" for Study Prep Attendance, then return and tap Install Update."
              } else {
                "Version ${updateState.release.versionName} (${updateState.release.versionCode}) passed SHA-256, package name, " +
                  "and signing certificate verification. Android will update the app in place without removing your saved records."
              },
              style = MaterialTheme.typography.bodyMedium,
            )
          }
        },
        confirmButton = {
          if (updateState.needsUnknownSourcesPermission) {
            Button(
              onClick = onOpenUnknownSourcesSettings,
              modifier = Modifier.heightIn(min = 48.dp).testTag("update_allow_sources_button"),
            ) {
              Text("Open Settings")
            }
          } else {
            Button(
              onClick = { onInstallApk(updateState) },
              modifier = Modifier.heightIn(min = 48.dp).testTag("update_install_button"),
            ) {
              Text("Install Update")
            }
          }
        },
        dismissButton = {
          TextButton(
            onClick = {
              if (updateState.needsUnknownSourcesPermission) {
                onInstallApk(updateState)
              } else {
                onDismiss()
              }
            },
            modifier = Modifier.heightIn(min = 48.dp).testTag("update_later_button"),
          ) {
            Text(if (updateState.needsUnknownSourcesPermission) "Try Install" else "Later")
          }
        },
      )
    }

    is AppUpdateUiState.Error -> {
      if (updateState.showDialog) {
        AlertDialog(
          onDismissRequest = onDismiss,
          icon = {
            Icon(
              Icons.Default.ErrorOutline,
              contentDescription = "Update error",
              tint = MaterialTheme.colorScheme.error,
            )
          },
          title = { Text("Update Failed") },
          text = {
            Text(
              updateState.message,
              style = MaterialTheme.typography.bodyMedium,
              color = MaterialTheme.colorScheme.onSurface,
            )
          },
          confirmButton = {
            Button(
              onClick = {
                val rel = updateState.release
                if (rel != null) onStartDownload(rel) else onRetryCheck()
              },
              modifier = Modifier.heightIn(min = 48.dp).testTag("update_retry_button"),
            ) {
              Text("Retry")
            }
          },
          dismissButton = {
            TextButton(
              onClick = onDismiss,
              modifier = Modifier.heightIn(min = 48.dp).testTag("update_later_button"),
            ) {
              Text("Later")
            }
          },
        )
      }
    }

    else -> Unit
  }
}

@Composable
private fun ReleaseDetailsBody(
  release: AppReleaseInfo,
  installedVersionCode: Int,
  installedVersionName: String,
) {
  Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
    Surface(
      shape = RoundedCornerShape(10.dp),
      color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f),
      modifier = Modifier.fillMaxWidth(),
    ) {
      Row(
        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
      ) {
        Text(
          text = "v$installedVersionName ($installedVersionCode) → v${release.versionName} (${release.versionCode})",
          style = MaterialTheme.typography.labelLarge,
          fontWeight = FontWeight.SemiBold,
          color = MaterialTheme.colorScheme.onPrimaryContainer,
        )
        if (release.fileSizeBytes > 0L) {
          Text(
            text = AppUpdateValidator.formatBytesMb(release.fileSizeBytes),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onPrimaryContainer,
          )
        }
      }
    }

    Text("What's new", style = MaterialTheme.typography.labelLarge)
    Surface(
      shape = RoundedCornerShape(10.dp),
      color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
      border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
      modifier = Modifier.fillMaxWidth().heightIn(max = 180.dp),
    ) {
      Text(
        text = release.releaseNotes.ifBlank { "Bug fixes, stability improvements, and updates." },
        style = MaterialTheme.typography.bodySmall,
        modifier = Modifier.verticalScroll(rememberScrollState()).padding(12.dp),
      )
    }

    Row(
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
      Icon(
        Icons.Default.VerifiedUser,
        contentDescription = null,
        tint = MaterialTheme.colorScheme.primary,
        modifier = Modifier.size(16.dp),
      )
      Text(
        "SHA-256 & signing key verified before install. Your data stays intact.",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
    }
  }
}

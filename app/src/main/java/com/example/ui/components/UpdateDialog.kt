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
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.SignalCellularAlt
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material.icons.filled.WifiOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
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
  onPauseDownload: () -> Unit,
  onResumeDownload: (AppReleaseInfo) -> Unit,
  onCancelDownload: (AppReleaseInfo?) -> Unit,
  onHideDialog: () -> Unit,
  onInstallApk: (AppUpdateUiState.ReadyToInstall) -> Unit,
  onOpenUnknownSourcesSettings: () -> Unit,
  onRetryCheck: () -> Unit,
  onDismiss: () -> Unit,
) {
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
            resumeBytes = updateState.resumeBytes,
          )
        },
        confirmButton = {
          Button(
            onClick = { onStartDownload(updateState.release) },
            modifier = Modifier.heightIn(min = 48.dp).testTag("update_now_button"),
          ) {
            Icon(
              if (updateState.resumeBytes > 0L) Icons.Default.PlayArrow else Icons.Default.Download,
              contentDescription = null,
              modifier = Modifier.size(18.dp),
            )
            Spacer(Modifier.width(6.dp))
            Text(if (updateState.resumeBytes > 0L) "Resume Update" else "Update Now")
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
      if (!updateState.showDialog) return
      val percent = (updateState.progress * 100f).toInt().coerceIn(0, 100)
      val sizeText = if (updateState.totalBytes > 0L) {
        "${AppUpdateValidator.formatBytesMb(updateState.bytesRead)} / ${AppUpdateValidator.formatBytesMb(updateState.totalBytes)}"
      } else {
        AppUpdateValidator.formatBytesMb(updateState.bytesRead)
      }
      val speedText = if (updateState.isRetrying) {
        "Retry ${updateState.retryAttempt}/${updateState.maxRetries}"
      } else {
        AppUpdateValidator.formatSpeed(updateState.speedBytesPerSec)
      }
      val etaText = if (updateState.isRetrying) {
        "Waiting to resume"
      } else {
        AppUpdateValidator.formatEta(updateState.etaSeconds)
      }

      AlertDialog(
        onDismissRequest = onHideDialog,
        icon = {
          Icon(
            if (updateState.isRetrying) Icons.Default.WifiOff else Icons.Default.Download,
            contentDescription = "Downloading update",
            tint = if (updateState.isRetrying) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.primary,
          )
        },
        title = { Text("Downloading v${updateState.release.versionName}") },
        text = {
          Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(
              text = updateState.statusMessage.ifBlank {
                "Downloading signed update package from private storage…"
              },
              style = MaterialTheme.typography.bodySmall,
              color = if (updateState.isRetrying) {
                MaterialTheme.colorScheme.tertiary
              } else {
                MaterialTheme.colorScheme.onSurfaceVariant
              },
            )

            if (updateState.totalBytes > 0L) {
              LinearProgressIndicator(
                progress = { updateState.progress.coerceIn(0f, 1f) },
                modifier = Modifier
                  .fillMaxWidth()
                  .height(10.dp)
                  .clip(RoundedCornerShape(5.dp))
                  .testTag("update_progress_bar"),
              )
            } else {
              LinearProgressIndicator(
                modifier = Modifier
                  .fillMaxWidth()
                  .height(10.dp)
                  .clip(RoundedCornerShape(5.dp))
                  .testTag("update_progress_bar"),
              )
            }

            Row(
              modifier = Modifier.fillMaxWidth(),
              horizontalArrangement = Arrangement.SpaceBetween,
              verticalAlignment = Alignment.CenterVertically,
            ) {
              Text(
                text = sizeText,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.Medium,
                modifier = Modifier.testTag("update_size_text"),
              )
              if (updateState.totalBytes > 0L) {
                Text(
                  text = "$percent%",
                  style = MaterialTheme.typography.labelLarge,
                  fontWeight = FontWeight.Bold,
                  color = MaterialTheme.colorScheme.primary,
                  modifier = Modifier.testTag("update_percent_text"),
                )
              }
            }

            Surface(
              shape = RoundedCornerShape(10.dp),
              color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
              modifier = Modifier.fillMaxWidth(),
            ) {
              Row(
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
              ) {
                Column {
                  Text("Speed", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                  Text(
                    speedText,
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.testTag("update_speed_text"),
                  )
                }
                Column(horizontalAlignment = Alignment.End) {
                  Text("Remaining", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                  Text(
                    etaText,
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.testTag("update_eta_text"),
                  )
                }
              }
            }

            if (updateState.isMeteredNetwork) {
              Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
              ) {
                Icon(
                  Icons.Default.SignalCellularAlt,
                  contentDescription = null,
                  tint = MaterialTheme.colorScheme.onSurfaceVariant,
                  modifier = Modifier.size(16.dp),
                )
                Text(
                  "Using mobile data. Progress auto-saves if the signal drops.",
                  style = MaterialTheme.typography.labelSmall,
                  color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
              }
            }

            Row(
              modifier = Modifier.fillMaxWidth(),
              horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
              OutlinedButton(
                onClick = { onCancelDownload(updateState.release) },
                modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("update_cancel_button"),
              ) {
                Icon(Icons.Default.Close, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(4.dp))
                Text("Cancel")
              }
              TextButton(
                onClick = onHideDialog,
                modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("update_hide_button"),
              ) {
                Text("Background")
              }
            }
          }
        },
        confirmButton = {
          Button(
            onClick = onPauseDownload,
            modifier = Modifier.heightIn(min = 48.dp).testTag("update_pause_button"),
          ) {
            Icon(Icons.Default.Pause, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
            Text("Pause")
          }
        },
      )
    }

    is AppUpdateUiState.Paused -> {
      if (!updateState.showDialog) return
      val percent = (updateState.progress * 100f).toInt().coerceIn(0, 100)
      val sizeText = if (updateState.totalBytes > 0L) {
        "${AppUpdateValidator.formatBytesMb(updateState.bytesRead)} / ${AppUpdateValidator.formatBytesMb(updateState.totalBytes)}"
      } else {
        AppUpdateValidator.formatBytesMb(updateState.bytesRead)
      }

      AlertDialog(
        onDismissRequest = onHideDialog,
        icon = {
          Icon(
            if (updateState.waitingForNetwork) Icons.Default.WifiOff else Icons.Default.Pause,
            contentDescription = if (updateState.waitingForNetwork) "Waiting for network" else "Download paused",
          )
        },
        title = {
          Text(
            if (updateState.waitingForNetwork) "Waiting for Internet" else "Download Paused"
          )
        },
        text = {
          Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(
              text = updateState.message.ifBlank {
                if (updateState.waitingForNetwork) {
                  "Progress is saved on your device. Download will resume automatically when internet returns."
                } else {
                  "Progress is safely saved. Resume anytime to continue from where you left off."
                }
              },
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            LinearProgressIndicator(
              progress = { updateState.progress.coerceIn(0f, 1f) },
              modifier = Modifier
                .fillMaxWidth()
                .height(10.dp)
                .clip(RoundedCornerShape(5.dp))
                .testTag("update_progress_bar"),
            )
            Row(
              modifier = Modifier.fillMaxWidth(),
              horizontalArrangement = Arrangement.SpaceBetween,
            ) {
              Text("$sizeText saved", style = MaterialTheme.typography.labelLarge)
              if (updateState.totalBytes > 0L) {
                Text("$percent%", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
              }
            }
            Row(
              modifier = Modifier.fillMaxWidth(),
              horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
              OutlinedButton(
                onClick = { onCancelDownload(updateState.release) },
                modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("update_cancel_button"),
              ) {
                Icon(Icons.Default.Close, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(4.dp))
                Text("Cancel")
              }
              TextButton(
                onClick = onHideDialog,
                modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("update_later_button"),
              ) {
                Text("Later")
              }
            }
          }
        },
        confirmButton = {
          Button(
            onClick = { onResumeDownload(updateState.release) },
            modifier = Modifier.heightIn(min = 48.dp).testTag("update_resume_button"),
          ) {
            Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
            Text("Resume")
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
        val hasResume = updateState.hasPartialFile && updateState.release != null && updateState.bytesRead > 0L
        AlertDialog(
          onDismissRequest = onDismiss,
          icon = {
            Icon(
              Icons.Default.ErrorOutline,
              contentDescription = "Update error",
              tint = MaterialTheme.colorScheme.error,
            )
          },
          title = { Text(if (hasResume) "Download Interrupted" else "Update Failed") },
          text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
              Text(
                updateState.message,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface,
              )
              if (hasResume && updateState.totalBytes > 0L) {
                val pct = ((updateState.bytesRead.toFloat() / updateState.totalBytes.toFloat()) * 100f)
                  .toInt()
                  .coerceIn(0, 100)
                LinearProgressIndicator(
                  progress = { (updateState.bytesRead.toFloat() / updateState.totalBytes.toFloat()).coerceIn(0f, 1f) },
                  modifier = Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(4.dp)),
                )
                Text(
                  "Saved: ${AppUpdateValidator.formatBytesMb(updateState.bytesRead)} / ${AppUpdateValidator.formatBytesMb(updateState.totalBytes)} ($pct%)",
                  style = MaterialTheme.typography.labelMedium,
                  color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
              }
            }
          },
          confirmButton = {
            Button(
              onClick = {
                val rel = updateState.release
                if (rel != null) onResumeDownload(rel) else onRetryCheck()
              },
              modifier = Modifier.heightIn(min = 48.dp).testTag("update_retry_button"),
            ) {
              Text(if (hasResume) "Resume" else "Retry")
            }
          },
          dismissButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
              if (hasResume) {
                TextButton(
                  onClick = { onCancelDownload(updateState.release) },
                  modifier = Modifier.heightIn(min = 48.dp).testTag("update_cancel_button"),
                ) {
                  Text("Cancel")
                }
              }
              TextButton(
                onClick = onDismiss,
                modifier = Modifier.heightIn(min = 48.dp).testTag("update_later_button"),
              ) {
                Text("Later")
              }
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
  resumeBytes: Long = 0L,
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

    if (resumeBytes > 0L && release.fileSizeBytes > 0L) {
      val pct = ((resumeBytes.toFloat() / release.fileSizeBytes.toFloat()) * 100f).toInt().coerceIn(0, 100)
      Text(
        text = "Previously downloaded ${AppUpdateValidator.formatBytesMb(resumeBytes)} ($pct%). Download will resume where it left off.",
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.primary,
      )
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
        "Resumable download. SHA-256 & signing key verified before install.",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
    }
  }
}

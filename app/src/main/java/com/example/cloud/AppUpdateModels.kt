package com.example.cloud

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileInputStream
import java.security.MessageDigest
import java.util.ArrayDeque
import java.util.Locale
import kotlin.math.pow

data class AppReleaseInfo(
  val versionCode: Int,
  val versionName: String,
  val apkPath: String,
  val sha256: String,
  val releaseNotes: String,
  val publishedAt: String,
  val fileSizeBytes: Long = 0L,
)

enum class SavedDownloadStatus {
  DOWNLOADING,
  PAUSED,
  WAITING_FOR_NETWORK,
  ERROR,
  READY,
}

data class SavedDownloadState(
  val release: AppReleaseInfo,
  val expectedTotalBytes: Long,
  val bytesDownloaded: Long,
  val etag: String = "",
  val lastModified: String = "",
  val status: SavedDownloadStatus = SavedDownloadStatus.PAUSED,
  val userPaused: Boolean = false,
  val lastError: String = "",
  val updatedAtMillis: Long = 0L,
) {
  fun matchesRelease(other: AppReleaseInfo): Boolean {
    return release.versionCode == other.versionCode &&
      release.apkPath == other.apkPath &&
      release.sha256.equals(other.sha256, ignoreCase = true)
  }
}

data class ContentRangeInfo(
  val unit: String,
  val start: Long?,
  val end: Long?,
  val total: Long?,
)

data class DownloadProgressMetrics(
  val progress: Float,
  val bytesRead: Long,
  val totalBytes: Long,
  val speedBytesPerSec: Long = 0L,
  val etaSeconds: Long = -1L,
  val retryAttempt: Int = 0,
  val maxRetries: Int = AppUpdateValidator.MAX_RETRY_ATTEMPTS,
  val statusMessage: String = "",
  val isRetrying: Boolean = false,
)

sealed interface AppUpdateUiState {
  data object Idle : AppUpdateUiState
  data object Checking : AppUpdateUiState
  data class UpToDate(val checkedAtMillis: Long) : AppUpdateUiState
  data class Available(
    val release: AppReleaseInfo,
    val installedVersionCode: Int,
    val installedVersionName: String,
    val resumeBytes: Long = 0L,
  ) : AppUpdateUiState

  data class Downloading(
    val release: AppReleaseInfo,
    val installedVersionCode: Int,
    val installedVersionName: String,
    val progress: Float,
    val bytesRead: Long,
    val totalBytes: Long,
    val speedBytesPerSec: Long = 0L,
    val etaSeconds: Long = -1L,
    val retryAttempt: Int = 0,
    val maxRetries: Int = AppUpdateValidator.MAX_RETRY_ATTEMPTS,
    val statusMessage: String = "",
    val isRetrying: Boolean = false,
    val showDialog: Boolean = true,
    val isMeteredNetwork: Boolean = false,
  ) : AppUpdateUiState

  data class Paused(
    val release: AppReleaseInfo,
    val installedVersionCode: Int,
    val installedVersionName: String,
    val progress: Float,
    val bytesRead: Long,
    val totalBytes: Long,
    val waitingForNetwork: Boolean = false,
    val message: String = "",
    val showDialog: Boolean = true,
  ) : AppUpdateUiState

  data class Verifying(
    val release: AppReleaseInfo,
    val installedVersionCode: Int,
    val installedVersionName: String,
  ) : AppUpdateUiState

  data class ReadyToInstall(
    val release: AppReleaseInfo,
    val installedVersionCode: Int,
    val installedVersionName: String,
    val apkFile: File,
    val needsUnknownSourcesPermission: Boolean = false,
  ) : AppUpdateUiState

  data class Error(
    val message: String,
    val release: AppReleaseInfo? = null,
    val installedVersionCode: Int = 0,
    val installedVersionName: String = "",
    val showDialog: Boolean = true,
    val bytesRead: Long = 0L,
    val totalBytes: Long = 0L,
    val hasPartialFile: Boolean = false,
    val canAutoResumeOnNetwork: Boolean = false,
  ) : AppUpdateUiState
}

sealed interface InstallLaunchResult {
  data object Launched : InstallLaunchResult
  data object NeedsUnknownSourcesPermission : InstallLaunchResult
  data class Failed(val message: String) : InstallLaunchResult
}

data class ApkVerificationResult(
  val isValid: Boolean,
  val errorMessage: String? = null,
)

/**
 * Rolling time-window download speed & ETA estimator.
 * Handles resumes cleanly without inflating or distorting speed after pauses/retries.
 */
class DownloadSpeedEstimator(
  private val windowMillis: Long = 5_000L,
  private val minElapsedMillis: Long = 250L,
) {
  private data class Sample(val timeMs: Long, val totalBytes: Long)

  private val samples = ArrayDeque<Sample>()
  private var smoothedBytesPerSec: Double = 0.0

  fun reset(timeMs: Long, currentBytes: Long) {
    samples.clear()
    smoothedBytesPerSec = 0.0
    samples.addLast(Sample(timeMs, currentBytes))
  }

  fun record(timeMs: Long, currentBytes: Long) {
    if (samples.isEmpty() || currentBytes < samples.last().totalBytes) {
      reset(timeMs, currentBytes)
      return
    }
    samples.addLast(Sample(timeMs, currentBytes))
    while (samples.size > 2 && timeMs - samples.first().timeMs > windowMillis) {
      samples.removeFirst()
    }
    val oldest = samples.first()
    val elapsedMs = timeMs - oldest.timeMs
    if (elapsedMs >= minElapsedMillis) {
      val instantRate = ((currentBytes - oldest.totalBytes).coerceAtLeast(0L) * 1000.0) / elapsedMs.toDouble()
      smoothedBytesPerSec = if (smoothedBytesPerSec <= 0.0) {
        instantRate
      } else {
        (0.35 * instantRate) + (0.65 * smoothedBytesPerSec)
      }
    }
  }

  fun bytesPerSecond(): Long = smoothedBytesPerSec.toLong().coerceAtLeast(0L)

  fun etaSeconds(bytesDownloaded: Long, totalBytes: Long): Long {
    if (totalBytes <= 0L) return -1L
    val remaining = (totalBytes - bytesDownloaded).coerceAtLeast(0L)
    if (remaining == 0L) return 0L
    val rate = bytesPerSecond()
    if (rate <= 0L) return -1L
    return (remaining + rate - 1L) / rate
  }
}

object AppUpdateValidator {
  private val apkPathRegex = Regex("^releases/[A-Za-z0-9._-]+\\.apk$")
  private val sha256Regex = Regex("^[0-9a-f]{64}$")
  private val contentRangeFullRegex = Regex("^bytes\\s+(\\d+)-(\\d+)/(\\d+|\\*)$", RegexOption.IGNORE_CASE)
  private val contentRangeUnsatisfiedRegex = Regex("^bytes\\s+\\*/(\\d+|\\*)$", RegexOption.IGNORE_CASE)

  const val MAX_APK_BYTES: Long = 150L * 1024L * 1024L
  const val MIN_FREE_BUFFER_BYTES: Long = 15L * 1024L * 1024L
  const val FALLBACK_ESTIMATED_APK_BYTES: Long = 20L * 1024L * 1024L
  const val MAX_RETRY_ATTEMPTS: Int = 5
  const val MAX_RANGE_RESTARTS: Int = 2

  fun isUpdateAvailable(installedVersionCode: Int, latest: AppReleaseInfo?): Boolean {
    return latest != null && latest.versionCode > installedVersionCode
  }

  fun isValidApkPath(rawPath: String): Boolean {
    val path = rawPath.trim()
    return path.isNotEmpty() &&
      !path.contains("..") &&
      !path.startsWith("/") &&
      !path.contains("\\") &&
      apkPathRegex.matches(path)
  }

  fun isValidSha256Hex(rawHash: String): Boolean {
    return sha256Regex.matches(rawHash.trim().lowercase())
  }

  fun requiredFreeBytes(expectedContentLength: Long): Long {
    val apkEstimate = if (expectedContentLength > 0L) expectedContentLength else FALLBACK_ESTIMATED_APK_BYTES
    return apkEstimate + MIN_FREE_BUFFER_BYTES
  }

  fun hasSufficientStorage(availableBytes: Long, expectedContentLength: Long): Boolean {
    return availableBytes >= requiredFreeBytes(expectedContentLength)
  }

  fun signingCertDigestsMatch(installedDigests: Set<String>, candidateDigests: Set<String>): Boolean {
    val normInstalled = installedDigests.map { it.trim().lowercase() }.filter { it.isNotEmpty() }.toSet()
    val normCandidate = candidateDigests.map { it.trim().lowercase() }.filter { it.isNotEmpty() }.toSet()
    if (normInstalled.isEmpty() || normCandidate.isEmpty()) return false
    return normInstalled == normCandidate
  }

  fun parseContentRange(header: String?): ContentRangeInfo? {
    val clean = header?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    contentRangeFullRegex.matchEntire(clean)?.let { m ->
      val start = m.groupValues[1].toLongOrNull() ?: return null
      val end = m.groupValues[2].toLongOrNull() ?: return null
      if (end < start) return null
      val total = m.groupValues[3].takeIf { it != "*" }?.toLongOrNull()
      if (total != null && (total <= 0L || end >= total)) return null
      return ContentRangeInfo(unit = "bytes", start = start, end = end, total = total)
    }
    contentRangeUnsatisfiedRegex.matchEntire(clean)?.let { m ->
      val total = m.groupValues[1].takeIf { it != "*" }?.toLongOrNull()
      return ContentRangeInfo(unit = "bytes", start = null, end = null, total = total)
    }
    return null
  }

  fun isStrongEtag(etag: String?): Boolean {
    val clean = etag?.trim().orEmpty()
    return clean.startsWith("\"") && clean.endsWith("\"") && clean.length >= 2
  }

  fun isExpiredAuthOrUrlError(httpCode: Int, body: String): Boolean {
    if (httpCode == 401) return true
    if (httpCode != 400 && httpCode != 403) return false
    val low = body.lowercase(Locale.US)
    return low.contains("jwt") ||
      low.contains("expired") ||
      low.contains("invalid token") ||
      low.contains("invalid signature") ||
      low.contains("token is invalid") ||
      low.contains("\"exp\"")
  }

  fun isRetryableHttpStatus(httpCode: Int): Boolean {
    return httpCode == 408 || httpCode == 429 || httpCode in 500..504
  }

  /**
   * Computes exponential backoff delay for retry attempt (1-based):
   * 1 -> 1s, 2 -> 2s, 3 -> 4s, 4 -> 8s, 5 -> 16s (capped at maxDelayMs).
   */
  fun backoffDelayMillis(
    attempt: Int,
    baseDelayMs: Long = 1_000L,
    maxDelayMs: Long = 30_000L,
  ): Long {
    val safeAttempt = attempt.coerceAtLeast(1)
    val multiplier = 2.0.pow((safeAttempt - 1).toDouble()).toLong().coerceAtLeast(1L)
    return (baseDelayMs * multiplier).coerceAtMost(maxDelayMs)
  }

  fun computeSha256Hex(bytes: ByteArray): String {
    val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
    return digest.toHexLower()
  }

  fun computeSha256Hex(file: File): String {
    val md = MessageDigest.getInstance("SHA-256")
    val buffer = ByteArray(64 * 1024)
    FileInputStream(file).use { input ->
      var read = input.read(buffer)
      while (read != -1) {
        md.update(buffer, 0, read)
        read = input.read(buffer)
      }
    }
    return md.digest().toHexLower()
  }

  fun parseLatestReleaseJson(rawBody: String): AppReleaseInfo? {
    val trimmed = rawBody.trim()
    if (trimmed.isEmpty() || trimmed == "null" || trimmed == "[]") return null
    val obj = when {
      trimmed.startsWith("[") -> {
        val arr = JSONArray(trimmed)
        if (arr.length() == 0) return null
        arr.getJSONObject(0)
      }
      trimmed.startsWith("{") -> JSONObject(trimmed)
      else -> throw IllegalArgumentException("Unexpected release metadata format.")
    }

    val versionCode = obj.optInt("version_code", 0)
    val versionName = obj.optString("version_name", "").trim()
    val apkPath = obj.optString("apk_path", "").trim()
    val sha256 = obj.optString("sha256", "").trim().lowercase()
    val releaseNotes = obj.optString("release_notes", "").trim()
    val publishedAt = obj.optString("published_at", "").trim()
    val fileSizeBytes = obj.optLong("file_size_bytes", 0L).coerceAtLeast(0L)

    if (versionCode <= 0) {
      throw IllegalArgumentException("Invalid release version_code from server.")
    }
    if (versionName.isEmpty() || versionName.length > 64) {
      throw IllegalArgumentException("Invalid release version_name from server.")
    }
    if (!isValidApkPath(apkPath)) {
      throw IllegalArgumentException("Unsafe APK storage path rejected.")
    }
    if (!isValidSha256Hex(sha256)) {
      throw IllegalArgumentException("Invalid SHA-256 checksum in release metadata.")
    }

    return AppReleaseInfo(
      versionCode = versionCode,
      versionName = versionName,
      apkPath = apkPath,
      sha256 = sha256,
      releaseNotes = releaseNotes,
      publishedAt = publishedAt,
      fileSizeBytes = fileSizeBytes,
    )
  }

  fun encodeStorageObjectPath(apkPath: String): String {
    return apkPath.split("/").joinToString("/") { segment ->
      java.net.URLEncoder.encode(segment, "UTF-8").replace("+", "%20")
    }
  }

  fun formatBytesMb(bytes: Long): String {
    if (bytes <= 0L) return "0.0 MB"
    val mb = bytes.toDouble() / (1024.0 * 1024.0)
    return String.format(Locale.US, "%.1f MB", mb)
  }

  fun formatSpeed(bytesPerSec: Long): String {
    return when {
      bytesPerSec <= 0L -> "Calculating…"
      bytesPerSec < 1024L -> "$bytesPerSec B/s"
      bytesPerSec < 1024L * 1024L -> String.format(Locale.US, "%.0f KB/s", bytesPerSec / 1024.0)
      else -> String.format(Locale.US, "%.2f MB/s", bytesPerSec / (1024.0 * 1024.0))
    }
  }

  fun formatEta(etaSeconds: Long): String {
    if (etaSeconds < 0L) return "Calculating…"
    if (etaSeconds == 0L) return "Finishing…"
    val hours = etaSeconds / 3600L
    val mins = (etaSeconds % 3600L) / 60L
    val secs = etaSeconds % 60L
    return when {
      hours > 0L -> String.format(Locale.US, "%dh %02dm left", hours, mins)
      mins > 0L -> String.format(Locale.US, "%dm %02ds left", mins, secs)
      else -> "${secs}s left"
    }
  }

  internal fun ByteArray.toHexLower(): String {
    val hexChars = "0123456789abcdef"
    val out = CharArray(size * 2)
    for (i in indices) {
      val v = this[i].toInt() and 0xFF
      out[i * 2] = hexChars[v ushr 4]
      out[i * 2 + 1] = hexChars[v and 0x0F]
    }
    return String(out)
  }
}

package com.example.cloud

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileInputStream
import java.security.MessageDigest

data class AppReleaseInfo(
  val versionCode: Int,
  val versionName: String,
  val apkPath: String,
  val sha256: String,
  val releaseNotes: String,
  val publishedAt: String,
  val fileSizeBytes: Long = 0L,
)

sealed interface AppUpdateUiState {
  data object Idle : AppUpdateUiState
  data object Checking : AppUpdateUiState
  data class UpToDate(val checkedAtMillis: Long) : AppUpdateUiState
  data class Available(
    val release: AppReleaseInfo,
    val installedVersionCode: Int,
    val installedVersionName: String,
  ) : AppUpdateUiState

  data class Downloading(
    val release: AppReleaseInfo,
    val installedVersionCode: Int,
    val installedVersionName: String,
    val progress: Float,
    val bytesRead: Long,
    val totalBytes: Long,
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

object AppUpdateValidator {
  private val apkPathRegex = Regex("^releases/[A-Za-z0-9._-]+\\.apk$")
  private val sha256Regex = Regex("^[0-9a-f]{64}$")
  const val MAX_APK_BYTES: Long = 150L * 1024L * 1024L
  const val MIN_FREE_BUFFER_BYTES: Long = 15L * 1024L * 1024L
  const val FALLBACK_ESTIMATED_APK_BYTES: Long = 20L * 1024L * 1024L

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

  fun computeSha256Hex(bytes: ByteArray): String {
    val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
    return digest.toHexLower()
  }

  fun computeSha256Hex(file: File): String {
    val md = MessageDigest.getInstance("SHA-256")
    val buffer = ByteArray(16 * 1024)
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
    return String.format(java.util.Locale.US, "%.1f MB", mb)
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

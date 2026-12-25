package com.example.cloud

import android.content.Context
import org.json.JSONObject

/**
 * Isolated persistent storage for resumable APK download metadata.
 * Kept strictly separate from Room SQLite attendance data and Supabase session storage
 * so update downloads can safely survive app minimizes/restarts without ever touching user data.
 */
class AppUpdateDownloadStore(context: Context) {
  private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

  fun save(state: SavedDownloadState) {
    val json = JSONObject()
      .put("version_code", state.release.versionCode)
      .put("version_name", state.release.versionName)
      .put("apk_path", state.release.apkPath)
      .put("sha256", state.release.sha256.lowercase())
      .put("release_notes", state.release.releaseNotes)
      .put("published_at", state.release.publishedAt)
      .put("file_size_bytes", state.release.fileSizeBytes)
      .put("expected_total_bytes", state.expectedTotalBytes)
      .put("bytes_downloaded", state.bytesDownloaded)
      .put("etag", state.etag)
      .put("last_modified", state.lastModified)
      .put("status", state.status.name)
      .put("user_paused", state.userPaused)
      .put("last_error", state.lastError)
      .put("updated_at_millis", state.updatedAtMillis)
    prefs.edit().putString(KEY_STATE, json.toString()).apply()
  }

  fun load(): SavedDownloadState? {
    val raw = prefs.getString(KEY_STATE, null) ?: return null
    return try {
      val json = JSONObject(raw)
      val release = AppReleaseInfo(
        versionCode = json.optInt("version_code", 0),
        versionName = json.optString("version_name", ""),
        apkPath = json.optString("apk_path", ""),
        sha256 = json.optString("sha256", "").lowercase(),
        releaseNotes = json.optString("release_notes", ""),
        publishedAt = json.optString("published_at", ""),
        fileSizeBytes = json.optLong("file_size_bytes", 0L).coerceAtLeast(0L),
      )
      if (release.versionCode <= 0 ||
        release.versionName.isBlank() ||
        !AppUpdateValidator.isValidApkPath(release.apkPath) ||
        !AppUpdateValidator.isValidSha256Hex(release.sha256)
      ) {
        clear()
        return null
      }
      val statusName = json.optString("status", SavedDownloadStatus.PAUSED.name)
      val status = runCatching { SavedDownloadStatus.valueOf(statusName) }
        .getOrDefault(SavedDownloadStatus.PAUSED)
      SavedDownloadState(
        release = release,
        expectedTotalBytes = json.optLong("expected_total_bytes", 0L).coerceAtLeast(0L),
        bytesDownloaded = json.optLong("bytes_downloaded", 0L).coerceAtLeast(0L),
        etag = json.optString("etag", ""),
        lastModified = json.optString("last_modified", ""),
        status = status,
        userPaused = json.optBoolean("user_paused", false),
        lastError = json.optString("last_error", ""),
        updatedAtMillis = json.optLong("updated_at_millis", 0L),
      )
    } catch (_: Exception) {
      clear()
      null
    }
  }

  fun clear() {
    prefs.edit().remove(KEY_STATE).apply()
  }

  companion object {
    private const val PREFS_NAME = "study_prep_app_update_download"
    private const val KEY_STATE = "active_download_json"
  }
}

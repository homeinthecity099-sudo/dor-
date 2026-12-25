package com.example.cloud

import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.StatFs
import android.provider.Settings
import androidx.core.content.FileProvider
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.ConnectionPool
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

class AppUpdateManager(
  private val context: Context,
  private val httpClient: OkHttpClient = buildDefaultHttpClient(),
  private val baseUrlProvider: () -> String = { SupabaseConfig.url },
  private val apiKeyProvider: () -> String = { SupabaseConfig.publishableKey },
  private val availableBytesProvider: (File) -> Long = ::defaultAvailableBytes,
  private val apkVerifier: (File, AppReleaseInfo, Int) -> ApkVerificationResult = { file, release, installedCode ->
    verifyArchiveMetadataAndSignature(context, file, release, installedCode)
  },
  private val downloadStore: AppUpdateDownloadStore = AppUpdateDownloadStore(context),
  private val delayProvider: suspend (Long) -> Unit = { delay(it) },
  private val clockProvider: () -> Long = System::currentTimeMillis,
  private val retryBaseDelayMs: Long = 1_000L,
  private val maxRetries: Int = AppUpdateValidator.MAX_RETRY_ATTEMPTS,
  private val signedUrlFetcher: (suspend (apkPath: String, accessToken: String) -> Result<String>)? = null,
) {
  private val activeCallRef = AtomicReference<Call?>(null)
  private val cancelRequested = AtomicBoolean(false)
  private val jsonMedia = "application/json; charset=utf-8".toMediaType()

  val updatesDir: File
    get() = File(context.cacheDir, "updates").also { if (!it.exists()) it.mkdirs() }

  fun isConfigured(): Boolean {
    val url = baseUrlProvider().trim().trimEnd('/')
    val key = apiKeyProvider().trim()
    return url.startsWith("https://") &&
      key.isNotEmpty() &&
      key != "YOUR_SUPABASE_PUBLISHABLE_KEY" &&
      !key.contains("service_role", ignoreCase = true)
  }

  /**
   * Drops stale pooled sockets immediately when the device switches between Wi-Fi and
   * mobile data (or reconnects after a drop) so the next Range request opens a fresh link.
   */
  fun onNetworkChanged() {
    runCatching { httpClient.connectionPool.evictAll() }
  }

  /**
   * Immediately aborts the active blocking HTTP read so Pause/Cancel responds instantly.
   * Does NOT delete the .part file (caller decides whether to keep or delete it).
   */
  fun abortActiveCall() {
    runCatching { activeCallRef.getAndSet(null)?.cancel() }
  }

  fun cancelDownload(release: AppReleaseInfo? = null) {
    cancelRequested.set(true)
    abortActiveCall()
    val saved = downloadStore.load()
    val targetVersion = release?.versionCode ?: saved?.release?.versionCode
    if (targetVersion != null) {
      safeChildFile(updatesDir, partFileName(targetVersion))?.delete()
      safeChildFile(updatesDir, finalFileName(targetVersion))?.delete()
    } else {
      cleanOldUpdates(keepFileName = null)
    }
    downloadStore.clear()
  }

  fun markPaused(
    release: AppReleaseInfo,
    expectedTotalBytes: Long,
    userPaused: Boolean,
    message: String = "",
    waitingForNetwork: Boolean = false,
  ): SavedDownloadState? {
    val partFile = safeChildFile(updatesDir, partFileName(release.versionCode)) ?: return null
    val actualBytes = if (partFile.exists()) partFile.length() else 0L
    val existing = downloadStore.load()?.takeIf { it.matchesRelease(release) }
    val resolvedTotal = maxOf(expectedTotalBytes, existing?.expectedTotalBytes ?: 0L, release.fileSizeBytes)
    val state = SavedDownloadState(
      release = release,
      expectedTotalBytes = resolvedTotal,
      bytesDownloaded = actualBytes,
      etag = existing?.etag.orEmpty(),
      lastModified = existing?.lastModified.orEmpty(),
      status = if (waitingForNetwork) SavedDownloadStatus.WAITING_FOR_NETWORK else SavedDownloadStatus.PAUSED,
      userPaused = userPaused,
      lastError = message,
      updatedAtMillis = clockProvider(),
    )
    if (actualBytes > 0L || existing != null) {
      downloadStore.save(state)
    }
    return state
  }

  /**
   * Restores persisted update download state after app minimize or cold restart.
   * Automatically removes completed update files once the app has upgraded to that version.
   */
  fun restorePersistedState(installedVersionCode: Int): SavedDownloadState? {
    val saved = downloadStore.load() ?: return null
    if (saved.release.versionCode <= installedVersionCode) {
      cancelDownload(saved.release)
      return null
    }
    val finalFile = safeChildFile(updatesDir, finalFileName(saved.release.versionCode))
    if (saved.status == SavedDownloadStatus.READY && finalFile != null && finalFile.exists() && finalFile.length() > 0L) {
      return saved.copy(bytesDownloaded = finalFile.length())
    }
    val partFile = safeChildFile(updatesDir, partFileName(saved.release.versionCode))
    if (partFile != null && partFile.exists() && partFile.length() > 0L) {
      val reconciled = saved.copy(
        bytesDownloaded = partFile.length(),
        expectedTotalBytes = maxOf(saved.expectedTotalBytes, saved.release.fileSizeBytes),
        status = if (saved.status == SavedDownloadStatus.DOWNLOADING) SavedDownloadStatus.PAUSED else saved.status,
      )
      downloadStore.save(reconciled)
      return reconciled
    }
    downloadStore.clear()
    return null
  }

  fun getReadyApkFile(release: AppReleaseInfo): File? {
    val file = safeChildFile(updatesDir, finalFileName(release.versionCode)) ?: return null
    return file.takeIf { it.exists() && it.length() > 0L }
  }

  fun getPartialBytes(release: AppReleaseInfo): Long {
    val saved = downloadStore.load() ?: return 0L
    if (!saved.matchesRelease(release)) return 0L
    val partFile = safeChildFile(updatesDir, partFileName(release.versionCode)) ?: return 0L
    return if (partFile.exists()) partFile.length() else 0L
  }

  suspend fun fetchLatestRelease(accessToken: String): Result<AppReleaseInfo?> = withContext(Dispatchers.IO) {
    runCatching {
      if (!isConfigured()) {
        throw IllegalStateException("Supabase connection is not configured in this build.")
      }
      val token = accessToken.trim()
      if (token.isEmpty()) {
        throw IllegalStateException("Sign in to check for app updates.")
      }
      val baseUrl = baseUrlProvider().trim().trimEnd('/')
      val apiKey = apiKeyProvider().trim()

      // Call the least-privilege RPC so only active authenticated users get published releases.
      val request = Request.Builder()
        .url("$baseUrl/rest/v1/rpc/get_latest_app_release")
        .post(ByteArray(0).toRequestBody(null))
        .addHeader("apikey", apiKey)
        .addHeader("Authorization", "Bearer $token")
        .addHeader("Accept", "application/json")
        .build()

      httpClient.newCall(request).execute().use { response ->
        val body = response.body?.string().orEmpty()
        if (!response.isSuccessful) {
          throw IOException(friendlyHttpError(response.code, body, "Could not check for updates"))
        }
        AppUpdateValidator.parseLatestReleaseJson(body)
      }
    }
  }

  /**
   * Requests a short-lived signed download URL from the private Supabase `app-updates` bucket.
   * Requires an authenticated, active user JWT (the bucket stays strictly private).
   */
  suspend fun createSignedDownloadUrl(
    apkPath: String,
    accessToken: String,
    expiresInSeconds: Int = 3600,
  ): Result<String> = withContext(Dispatchers.IO) {
    runCatching {
      if (!isConfigured()) throw IllegalStateException("Supabase connection is not configured.")
      if (!AppUpdateValidator.isValidApkPath(apkPath)) {
        throw SecurityException("Rejected unsafe APK path.")
      }
      val token = accessToken.trim()
      if (token.isEmpty()) throw IllegalStateException("Sign in to download updates.")

      val baseUrl = baseUrlProvider().trim().trimEnd('/')
      val apiKey = apiKeyProvider().trim()
      val encodedPath = AppUpdateValidator.encodeStorageObjectPath(apkPath)
      val payload = JSONObject().put("expiresIn", expiresInSeconds.coerceIn(60, 86_400))

      val req = Request.Builder()
        .url("$baseUrl/storage/v1/object/sign/app-updates/$encodedPath")
        .post(payload.toString().toRequestBody(jsonMedia))
        .addHeader("apikey", apiKey)
        .addHeader("Authorization", "Bearer $token")
        .addHeader("Accept", "application/json")
        .build()

      httpClient.newCall(req).execute().use { response ->
        val body = response.body?.string().orEmpty()
        if (!response.isSuccessful) {
          throw HttpStatusException(response.code, body, friendlyHttpError(response.code, body, "Could not sign download URL"))
        }
        val json = JSONObject(body)
        val rawSigned = json.optString("signedURL", json.optString("signedUrl", "")).trim()
        if (rawSigned.isEmpty()) throw IOException("Server did not return a signed download URL.")
        when {
          rawSigned.startsWith("https://") -> rawSigned
          rawSigned.startsWith("/storage/v1/") -> "$baseUrl$rawSigned"
          rawSigned.startsWith("/") -> "$baseUrl/storage/v1$rawSigned"
          else -> "$baseUrl/storage/v1/$rawSigned"
        }
      }
    }
  }

  /** Backward-compatible overload preserved for existing callers and unit tests. */
  suspend fun downloadAndVerifyApk(
    release: AppReleaseInfo,
    accessToken: String,
    installedVersionCode: Int,
    onProgress: (progress: Float, bytesRead: Long, totalBytes: Long) -> Unit,
    onVerifying: () -> Unit,
  ): Result<File> = downloadAndVerifyApkWithMetrics(
    release = release,
    accessToken = accessToken,
    installedVersionCode = installedVersionCode,
    onMetrics = { m -> onProgress(m.progress, m.bytesRead, m.totalBytes) },
    onVerifying = onVerifying,
  )

  /**
   * Resumable, streaming APK downloader backed by persistent `.part` files, HTTP Range
   * requests, Content-Range/ETag validation, exponential backoff retries (up to 5),
   * automatic JWT & signed URL refresh, speed/ETA tracking, and full SHA-256 + package
   * + signing certificate verification before installation.
   */
  suspend fun downloadAndVerifyApkWithMetrics(
    release: AppReleaseInfo,
    accessToken: String,
    installedVersionCode: Int,
    onMetrics: (DownloadProgressMetrics) -> Unit,
    onVerifying: () -> Unit,
    tokenRefresher: (suspend () -> Result<String>)? = null,
    initialSignedUrl: String? = null,
  ): Result<File> = withContext(Dispatchers.IO) {
    val dir = updatesDir
    val partFile = safeChildFile(dir, partFileName(release.versionCode))
      ?: return@withContext Result.failure(SecurityException("Invalid update file path."))
    val finalFile = safeChildFile(dir, finalFileName(release.versionCode))
      ?: return@withContext Result.failure(SecurityException("Invalid update file path."))

    try {
      cancelRequested.set(false)
      if (!isConfigured()) {
        throw IllegalStateException("Supabase connection is not configured.")
      }
      if (!AppUpdateValidator.isValidApkPath(release.apkPath)) {
        throw SecurityException("Rejected unsafe APK path in release metadata.")
      }
      if (!AppUpdateValidator.isValidSha256Hex(release.sha256)) {
        throw SecurityException("Rejected invalid SHA-256 checksum in release metadata.")
      }
      if (release.versionCode <= installedVersionCode) {
        throw IllegalStateException("This version is not newer than the installed app.")
      }
      var currentToken = accessToken.trim()
      if (currentToken.isEmpty()) {
        throw IllegalStateException("Sign in to download app updates.")
      }

      // Clean stale files from OTHER versions while keeping this release's .part file
      val savedExisting = downloadStore.load()
      val isMatchingResume = savedExisting != null && savedExisting.matchesRelease(release)
      cleanOldUpdates(keepFileNames = setOf(partFile.name, finalFile.name))

      // Never mix bytes from an unverified or different release sharing the same versionCode
      if (!isMatchingResume) {
        if (partFile.exists()) partFile.delete()
        if (finalFile.exists()) finalFile.delete()
      } else if (savedExisting?.status == SavedDownloadStatus.READY && finalFile.exists() && finalFile.length() > 0L) {
        // Re-verify cached APK before handing it to the installer
        onVerifying()
        if (verifyCompleteFile(finalFile, release, installedVersionCode)) {
          return@withContext Result.success(finalFile)
        } else {
          finalFile.delete()
          partFile.delete()
          downloadStore.clear()
        }
      }

      var expectedTotal = maxOf(
        if (isMatchingResume) savedExisting?.expectedTotalBytes ?: 0L else 0L,
        release.fileSizeBytes,
      )
      var storedEtag = if (isMatchingResume) savedExisting?.etag.orEmpty() else ""
      var storedLastModified = if (isMatchingResume) savedExisting?.lastModified.orEmpty() else ""
      var existingBytes = if (partFile.exists()) partFile.length() else 0L

      // If existingBytes somehow exceeds known release size, safely restart
      if (expectedTotal > 0L && existingBytes > expectedTotal) {
        partFile.delete()
        existingBytes = 0L
        storedEtag = ""
        storedLastModified = ""
      }

      // Pre-flight storage check uses remaining bytes when resuming
      val remainingEstimate = if (expectedTotal > 0L) (expectedTotal - existingBytes).coerceAtLeast(0L) else release.fileSizeBytes
      val availableBefore = availableBytesProvider(dir)
      if (!AppUpdateValidator.hasSufficientStorage(availableBefore, remainingEstimate)) {
        val neededMb = AppUpdateValidator.formatBytesMb(AppUpdateValidator.requiredFreeBytes(remainingEstimate))
        val freeMb = AppUpdateValidator.formatBytesMb(availableBefore)
        throw StorageSpaceException("Not enough storage space. Need at least $neededMb free (currently $freeMb).")
      }

      val baseUrl = baseUrlProvider().trim().trimEnd('/')
      val apiKey = apiKeyProvider().trim()
      val encodedPath = AppUpdateValidator.encodeStorageObjectPath(release.apkPath)
      val authenticatedUrl = "$baseUrl/storage/v1/object/authenticated/app-updates/$encodedPath"
      var activeSignedUrl = initialSignedUrl?.takeIf { it.startsWith("https://") }
      var useSignedUrlMode = activeSignedUrl != null

      val speedEstimator = DownloadSpeedEstimator()
      var retryCount = 0
      var restartCount = 0
      var authRefreshCount = 0
      var downloadComplete = false

      fun persistState(status: SavedDownloadStatus, bytes: Long, error: String = "", userPaused: Boolean = false) {
        downloadStore.save(
          SavedDownloadState(
            release = release,
            expectedTotalBytes = expectedTotal,
            bytesDownloaded = bytes,
            etag = storedEtag,
            lastModified = storedLastModified,
            status = status,
            userPaused = userPaused,
            lastError = error,
            updatedAtMillis = clockProvider(),
          )
        )
      }

      fun resetPartialFile(reason: String) {
        partFile.delete()
        existingBytes = 0L
        storedEtag = ""
        storedLastModified = ""
        expectedTotal = release.fileSizeBytes
        persistState(SavedDownloadStatus.DOWNLOADING, 0L, reason)
      }

      persistState(SavedDownloadStatus.DOWNLOADING, existingBytes)
      onMetrics(
        DownloadProgressMetrics(
          progress = if (expectedTotal > 0L) (existingBytes.toFloat() / expectedTotal.toFloat()).coerceIn(0f, 1f) else 0f,
          bytesRead = existingBytes,
          totalBytes = expectedTotal,
          statusMessage = if (existingBytes > 0L) {
            "Resuming from ${AppUpdateValidator.formatBytesMb(existingBytes)}…"
          } else {
            "Connecting to private update server…"
          },
        )
      )

      while (!downloadComplete) {
        currentCoroutineContext().ensureActive()
        existingBytes = if (partFile.exists()) partFile.length() else 0L

        // Already have full file? Skip straight to verification!
        if (expectedTotal > 0L && existingBytes == expectedTotal) {
          downloadComplete = true
          break
        }

        val targetUrl = activeSignedUrl ?: authenticatedUrl
        val reqBuilder = Request.Builder()
          .url(targetUrl)
          .get()
          .addHeader("Accept-Encoding", "identity")
          .addHeader("Cache-Control", "no-cache")

        if (!useSignedUrlMode) {
          reqBuilder
            .addHeader("apikey", apiKey)
            .addHeader("Authorization", "Bearer $currentToken")
        }

        if (existingBytes > 0L) {
          reqBuilder.addHeader("Range", "bytes=$existingBytes-")
          if (AppUpdateValidator.isStrongEtag(storedEtag)) {
            reqBuilder.addHeader("If-Range", storedEtag)
          }
        }

        val call = httpClient.newCall(reqBuilder.build())
        activeCallRef.set(call)

        try {
          call.execute().use { response ->
            val code = response.code

            // Handle expired Supabase JWT or expired signed URL seamlessly without losing .part
            if (AppUpdateValidator.isExpiredAuthOrUrlError(code, "")) {
              val bodyPreview = runCatching { response.body?.string().orEmpty() }.getOrDefault("")
              if (authRefreshCount < 2) {
                var refreshedSomething = false
                if (tokenRefresher != null) {
                  val refreshedToken = tokenRefresher().getOrNull()?.trim().orEmpty()
                  if (refreshedToken.isNotEmpty() && refreshedToken != currentToken) {
                    currentToken = refreshedToken
                    refreshedSomething = true
                  } else if (refreshedToken.isNotEmpty()) {
                    currentToken = refreshedToken
                    refreshedSomething = true
                  }
                }
                if (useSignedUrlMode) {
                  val signer = signedUrlFetcher ?: { path, tok -> createSignedDownloadUrl(path, tok) }
                  val newUrl = signer(release.apkPath, currentToken).getOrNull()
                  if (!newUrl.isNullOrBlank()) {
                    activeSignedUrl = newUrl
                    refreshedSomething = true
                  }
                }
                if (refreshedSomething) {
                  authRefreshCount++
                  onMetrics(
                    DownloadProgressMetrics(
                      progress = progressFraction(existingBytes, expectedTotal),
                      bytesRead = existingBytes,
                      totalBytes = expectedTotal,
                      statusMessage = "Session refreshed — resuming download…",
                    )
                  )
                  continue
                }
              }
              throw AuthExpiredException(friendlyHttpError(code, bodyPreview, "Session expired while downloading APK"))
            }

            // Handle 400/403 whose body reports expired JWT / signed URL
            if (code == 400 || code == 403) {
              val errBody = runCatching { response.body?.string().orEmpty() }.getOrDefault("")
              if (AppUpdateValidator.isExpiredAuthOrUrlError(code, errBody) && authRefreshCount < 2) {
                var refreshedSomething = false
                if (tokenRefresher != null) {
                  tokenRefresher().onSuccess { tok ->
                    if (tok.isNotBlank()) {
                      currentToken = tok.trim()
                      refreshedSomething = true
                    }
                  }
                }
                if (useSignedUrlMode) {
                  val signer = signedUrlFetcher ?: { path, tok -> createSignedDownloadUrl(path, tok) }
                  val newUrl = signer(release.apkPath, currentToken).getOrNull()
                  if (!newUrl.isNullOrBlank()) {
                    activeSignedUrl = newUrl
                    refreshedSomething = true
                  }
                }
                if (refreshedSomething) {
                  authRefreshCount++
                  onMetrics(
                    DownloadProgressMetrics(
                      progress = progressFraction(existingBytes, expectedTotal),
                      bytesRead = existingBytes,
                      totalBytes = expectedTotal,
                      statusMessage = "Refreshing download link — resuming…",
                    )
                  )
                  continue
                }
              }
              throw NonRetryableHttpException(code, friendlyHttpError(code, errBody, "Failed to download APK"))
            }

            // 416 Range Not Satisfiable: either already complete or remote file changed
            if (code == 416) {
              val rangeInfo = AppUpdateValidator.parseContentRange(response.header("Content-Range"))
              if (rangeInfo?.total != null && rangeInfo.total > 0L && existingBytes == rangeInfo.total) {
                expectedTotal = rangeInfo.total
                downloadComplete = true
                break
              }
              if (restartCount < AppUpdateValidator.MAX_RANGE_RESTARTS) {
                restartCount++
                resetPartialFile("Remote file changed — restarting from 0 MB")
                onMetrics(
                  DownloadProgressMetrics(
                    progress = 0f,
                    bytesRead = 0L,
                    totalBytes = expectedTotal,
                    statusMessage = "Server range mismatch — restarting safely…",
                  )
                )
                continue
              }
              throw IOException("Server rejected resume offset (HTTP 416).")
            }

            // Transient HTTP failures (408, 429, 500-504) -> retry with backoff
            if (AppUpdateValidator.isRetryableHttpStatus(code)) {
              val errBody = runCatching { response.body?.string().orEmpty() }.getOrDefault("")
              throw IOException(friendlyHttpError(code, errBody, "Update server temporarily unavailable"))
            }

            if (!response.isSuccessful) {
              val errBody = runCatching { response.body?.string().orEmpty() }.getOrDefault("")
              throw NonRetryableHttpException(code, friendlyHttpError(code, errBody, "Failed to download APK"))
            }

            // Reset auth refresh counter once we receive a valid 200/206 response
            authRefreshCount = 0

            val body = response.body ?: throw IOException("Empty download response from server.")
            val responseEtag = response.header("ETag")?.trim().orEmpty()
            val responseLastModified = response.header("Last-Modified")?.trim().orEmpty()
            var appendMode = false

            if (code == 206) {
              val contentRange = AppUpdateValidator.parseContentRange(response.header("Content-Range"))
              if (contentRange == null || contentRange.start == null || contentRange.end == null) {
                if (restartCount < AppUpdateValidator.MAX_RANGE_RESTARTS) {
                  restartCount++
                  resetPartialFile("Invalid Content-Range header — restarting safely")
                  continue
                }
                throw IOException("Invalid HTTP 206 Content-Range response from server.")
              }
              if (contentRange.start != existingBytes) {
                if (restartCount < AppUpdateValidator.MAX_RANGE_RESTARTS) {
                  restartCount++
                  resetPartialFile("Resume offset mismatch — restarting safely")
                  continue
                }
                throw IOException("Server returned unexpected Content-Range start byte.")
              }
              val remoteTotal = contentRange.total ?: -1L
              val etagChanged = storedEtag.isNotBlank() && responseEtag.isNotBlank() && storedEtag != responseEtag
              val lastModChanged = storedEtag.isBlank() &&
                storedLastModified.isNotBlank() &&
                responseLastModified.isNotBlank() &&
                storedLastModified != responseLastModified
              val totalChanged = expectedTotal > 0L && remoteTotal > 0L && remoteTotal != expectedTotal

              if (etagChanged || lastModChanged || totalChanged) {
                if (restartCount < AppUpdateValidator.MAX_RANGE_RESTARTS) {
                  restartCount++
                  resetPartialFile("Update file changed on server — restarting download")
                  onMetrics(
                    DownloadProgressMetrics(
                      progress = 0f,
                      bytesRead = 0L,
                      totalBytes = if (remoteTotal > 0L) remoteTotal else release.fileSizeBytes,
                      statusMessage = "Update file changed — restarting from beginning…",
                    )
                  )
                  continue
                }
                throw IOException("Remote APK changed repeatedly during download.")
              }

              if (remoteTotal > 0L) expectedTotal = remoteTotal
              appendMode = existingBytes > 0L
            } else {
              // HTTP 200 OK
              val fullLength = body.contentLength()
              if (fullLength > AppUpdateValidator.MAX_APK_BYTES) {
                throw NonRetryableHttpException(code, "APK file exceeds maximum allowed size.")
              }
              if (existingBytes > 0L) {
                // Server ignored our Range header -> safely truncate & restart from byte 0
                partFile.delete()
                existingBytes = 0L
                onMetrics(
                  DownloadProgressMetrics(
                    progress = 0f,
                    bytesRead = 0L,
                    totalBytes = if (fullLength > 0L) fullLength else release.fileSizeBytes,
                    statusMessage = "Server restarted full download…",
                  )
                )
              }
              if (fullLength > 0L) expectedTotal = fullLength
              appendMode = false
            }

            if (expectedTotal > AppUpdateValidator.MAX_APK_BYTES) {
              throw NonRetryableHttpException(code, "APK file exceeds maximum allowed size.")
            }

            if (responseEtag.isNotBlank()) storedEtag = responseEtag
            if (responseLastModified.isNotBlank()) storedLastModified = responseLastModified

            val remainingNow = if (expectedTotal > 0L) (expectedTotal - existingBytes).coerceAtLeast(0L) else expectedTotal
            val availableNow = availableBytesProvider(dir)
            if (!AppUpdateValidator.hasSufficientStorage(availableNow, remainingNow)) {
              val neededMb = AppUpdateValidator.formatBytesMb(AppUpdateValidator.requiredFreeBytes(remainingNow))
              val freeMb = AppUpdateValidator.formatBytesMb(availableNow)
              throw StorageSpaceException("Not enough storage space to download update. Need $neededMb free (currently $freeMb).")
            }

            // Stream buffered 64 KB chunks directly to persistent .part file (never buffer APK in RAM)
            val buffer = ByteArray(64 * 1024)
            var bytesReadTotal = existingBytes
            var bytesSinceSync = 0L
            var lastUiReportMs = 0L
            var lastReportedPct = -1
            val startNowMs = clockProvider()
            speedEstimator.reset(startNowMs, bytesReadTotal)
            persistState(SavedDownloadStatus.DOWNLOADING, bytesReadTotal)

            FileOutputStream(partFile, appendMode).use { output ->
              try {
                body.byteStream().use { input ->
                  while (true) {
                    currentCoroutineContext().ensureActive()
                    val read = input.read(buffer)
                    if (read == -1) break
                    bytesReadTotal += read
                    if (bytesReadTotal > AppUpdateValidator.MAX_APK_BYTES) {
                      throw NonRetryableHttpException(200, "Downloaded file exceeded maximum allowed APK size.")
                    }
                    output.write(buffer, 0, read)
                    bytesSinceSync += read

                    val nowMs = clockProvider()
                    speedEstimator.record(nowMs, bytesReadTotal)

                    if (bytesSinceSync >= SYNC_INTERVAL_BYTES) {
                      output.flush()
                      runCatching { output.fd.sync() }
                      persistState(SavedDownloadStatus.DOWNLOADING, bytesReadTotal)
                      bytesSinceSync = 0L
                    }

                    val progress = progressFraction(bytesReadTotal, expectedTotal)
                    val pct = (progress * 100f).toInt()
                    if (pct != lastReportedPct || (nowMs - lastUiReportMs) >= UI_THROTTLE_MS) {
                      lastReportedPct = pct
                      lastUiReportMs = nowMs
                      onMetrics(
                        DownloadProgressMetrics(
                          progress = progress,
                          bytesRead = bytesReadTotal,
                          totalBytes = expectedTotal,
                          speedBytesPerSec = speedEstimator.bytesPerSecond(),
                          etaSeconds = speedEstimator.etaSeconds(bytesReadTotal, expectedTotal),
                          statusMessage = "Downloading securely from private storage…",
                        )
                      )
                    }
                  }
                }
              } finally {
                runCatching { output.flush() }
                runCatching { output.fd.sync() }
                if (!cancelRequested.get() && partFile.exists() && partFile.length() > 0L) {
                  persistState(SavedDownloadStatus.DOWNLOADING, partFile.length())
                }
              }
            }

            existingBytes = if (partFile.exists()) partFile.length() else 0L
            if (expectedTotal > 0L && existingBytes < expectedTotal) {
              throw IOException(
                "Connection ended early at ${AppUpdateValidator.formatBytesMb(existingBytes)} / ${AppUpdateValidator.formatBytesMb(expectedTotal)}."
              )
            }
            if (expectedTotal <= 0L) expectedTotal = existingBytes
            downloadComplete = true
            onMetrics(
              DownloadProgressMetrics(
                progress = 1f,
                bytesRead = existingBytes,
                totalBytes = expectedTotal,
                speedBytesPerSec = speedEstimator.bytesPerSecond(),
                etaSeconds = 0L,
                statusMessage = "Download complete — verifying…",
              )
            )
          }
        } catch (ce: CancellationException) {
          if (!cancelRequested.get() && partFile.exists() && partFile.length() > 0L) {
            persistState(SavedDownloadStatus.PAUSED, partFile.length(), "Download paused", userPaused = true)
          }
          throw ce
        } catch (e: StorageSpaceException) {
          val actualLen = if (partFile.exists()) partFile.length() else existingBytes
          persistState(SavedDownloadStatus.ERROR, actualLen, e.message ?: "Not enough storage space.")
          throw e
        } catch (e: AuthExpiredException) {
          val actualLen = if (partFile.exists()) partFile.length() else existingBytes
          persistState(SavedDownloadStatus.ERROR, actualLen, e.message ?: "Session expired.")
          throw e
        } catch (e: NonRetryableHttpException) {
          val actualLen = if (partFile.exists()) partFile.length() else existingBytes
          persistState(SavedDownloadStatus.ERROR, actualLen, e.message ?: "Download failed.")
          throw IOException(e.message, e)
        } catch (e: IOException) {
          if (cancelRequested.get()) {
            throw CancellationException("Download cancelled.")
          }
          val actualLen = if (partFile.exists()) partFile.length() else existingBytes
          if (isOutOfSpaceError(e)) {
            val msg = e.message ?: "Not enough storage space to save the update APK."
            persistState(SavedDownloadStatus.ERROR, actualLen, msg)
            throw StorageSpaceException(msg, e)
          }
          // Transient connection failure (e.g. "Software caused connection abort", timeout, Wi-Fi <-> mobile switch)
          // Keep .part file intact and retry with exponential backoff up to maxRetries!
          if (retryCount >= maxRetries) {
            val friendly = "Connection interrupted (${e.message ?: "network error"}). Progress saved at ${AppUpdateValidator.formatBytesMb(actualLen)} — tap Resume or reconnect to continue."
            persistState(SavedDownloadStatus.WAITING_FOR_NETWORK, actualLen, friendly)
            throw RetryExhaustedException(friendly, actualLen, expectedTotal, e)
          }
          retryCount++
          val delayMs = AppUpdateValidator.backoffDelayMillis(retryCount, retryBaseDelayMs)
          val waitSec = ((delayMs + 999L) / 1000L).coerceAtLeast(1L)
          onNetworkChanged() // Drop stale aborted socket before retrying
          persistState(
            SavedDownloadStatus.DOWNLOADING,
            actualLen,
            "Connection lost — retrying ($retryCount/$maxRetries) in ${waitSec}s…",
          )
          onMetrics(
            DownloadProgressMetrics(
              progress = progressFraction(actualLen, expectedTotal),
              bytesRead = actualLen,
              totalBytes = expectedTotal,
              retryAttempt = retryCount,
              maxRetries = maxRetries,
              isRetrying = true,
              statusMessage = "Connection interrupted — resuming from ${AppUpdateValidator.formatBytesMb(actualLen)} (attempt $retryCount/$maxRetries in ${waitSec}s)…",
            )
          )
          delayProvider(delayMs)
        } finally {
          activeCallRef.set(null)
        }
      }

      // All bytes received: verify integrity, package ID, versionCode, and signing certificate
      onVerifying()

      val computedSha256 = AppUpdateValidator.computeSha256Hex(partFile)
      if (computedSha256 != release.sha256.lowercase()) {
        partFile.delete()
        finalFile.delete()
        downloadStore.clear()
        throw SecurityException("Download verification failed: SHA-256 checksum mismatch. The file was removed for safety.")
      }

      val verification = apkVerifier(partFile, release, installedVersionCode)
      if (!verification.isValid) {
        partFile.delete()
        finalFile.delete()
        downloadStore.clear()
        throw SecurityException(
          verification.errorMessage
            ?: "Update rejected: APK package name or signing certificate does not match the installed app."
        )
      }

      if (finalFile.exists()) finalFile.delete()
      if (!partFile.renameTo(finalFile)) {
        partFile.copyTo(finalFile, overwrite = true)
        partFile.delete()
      }

      downloadStore.save(
        SavedDownloadState(
          release = release,
          expectedTotalBytes = finalFile.length(),
          bytesDownloaded = finalFile.length(),
          etag = storedEtag,
          lastModified = storedLastModified,
          status = SavedDownloadStatus.READY,
          userPaused = false,
          lastError = "",
          updatedAtMillis = clockProvider(),
        )
      )
      Result.success(finalFile)
    } catch (ce: CancellationException) {
      throw ce
    } catch (e: SecurityException) {
      Result.failure(e)
    } catch (e: Throwable) {
      Result.failure(e)
    } finally {
      activeCallRef.set(null)
    }
  }

  private fun verifyCompleteFile(file: File, release: AppReleaseInfo, installedVersionCode: Int): Boolean {
    return runCatching {
      val sha = AppUpdateValidator.computeSha256Hex(file)
      sha == release.sha256.lowercase() && apkVerifier(file, release, installedVersionCode).isValid
    }.getOrDefault(false)
  }

  private fun progressFraction(bytesRead: Long, totalBytes: Long): Float {
    return if (totalBytes > 0L) {
      (bytesRead.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f)
    } else {
      0f
    }
  }

  private fun isOutOfSpaceError(e: IOException): Boolean {
    val msg = e.message.orEmpty()
    return msg.contains("ENOSPC", ignoreCase = true) ||
      msg.contains("No space left", ignoreCase = true) ||
      msg.contains("storage space", ignoreCase = true)
  }

  fun canRequestPackageInstalls(): Boolean {
    return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
      context.packageManager.canRequestPackageInstalls()
    } else {
      true
    }
  }

  fun createUnknownSourcesSettingsIntent(): Intent? {
    return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
      Intent(
        Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
        Uri.parse("package:${context.packageName}"),
      ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    } else {
      null
    }
  }

  /**
   * Launches the standard Android package installer so the user confirms the in-place upgrade.
   * Never uninstalls the existing app, preserving all Room database records and sessions.
   */
  fun launchInstaller(apkFile: File): InstallLaunchResult {
    return try {
      val dirCanonical = updatesDir.canonicalPath + File.separator
      if (!apkFile.exists() || !apkFile.canonicalPath.startsWith(dirCanonical)) {
        return InstallLaunchResult.Failed("Update file is missing or invalid. Please download again.")
      }
      if (!canRequestPackageInstalls()) {
        return InstallLaunchResult.NeedsUnknownSourcesPermission
      }
      val authority = "${context.packageName}.fileprovider"
      val contentUri = FileProvider.getUriForFile(context, authority, apkFile)
      val intent = Intent(Intent.ACTION_VIEW).apply {
        setDataAndType(contentUri, "application/vnd.android.package-archive")
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
      }
      context.startActivity(intent)
      InstallLaunchResult.Launched
    } catch (e: Exception) {
      InstallLaunchResult.Failed("Could not open Android installer: ${e.message ?: "unknown error"}")
    }
  }

  fun cleanOldUpdates(keepFileName: String? = null) {
    val keep = if (keepFileName == null) emptySet() else setOf(keepFileName)
    cleanOldUpdates(keepFileNames = keep)
  }

  fun cleanOldUpdates(keepFileNames: Set<String>) {
    runCatching {
      updatesDir.listFiles()?.forEach { child ->
        if (child.name !in keepFileNames) {
          child.delete()
        }
      }
    }
  }

  private fun partFileName(versionCode: Int): String = "study_prep_v$versionCode.apk.part"
  private fun finalFileName(versionCode: Int): String = "study_prep_v$versionCode.apk"

  private fun safeChildFile(dir: File, fileName: String): File? {
    val candidate = File(dir, fileName)
    return try {
      val dirCanonical = dir.canonicalPath + File.separator
      if (candidate.canonicalPath.startsWith(dirCanonical)) candidate else null
    } catch (_: IOException) {
      null
    }
  }

  private fun friendlyHttpError(code: Int, body: String, fallback: String): String {
    return when (code) {
      401 -> "Your sign-in session expired. Please sign in again to continue downloading."
      403 -> "Access denied. Your account must be approved by an Admin to download updates."
      404 -> "Update file or release metadata was not found on the server."
      416 -> "Server could not resume from the saved offset."
      in 500..599 -> "Update server error (HTTP $code). Please try again later."
      else -> {
        val hint = body.take(180).trim().takeIf { it.isNotEmpty() && !it.startsWith("<") }
        if (hint != null) "$fallback (HTTP $code): $hint" else "$fallback (HTTP $code)."
      }
    }
  }

  class StorageSpaceException(message: String, cause: Throwable? = null) : IOException(message, cause)
  class AuthExpiredException(message: String) : IOException(message)
  class HttpStatusException(val code: Int, val body: String, message: String) : IOException(message)
  class NonRetryableHttpException(val code: Int, message: String) : IOException(message)
  class RetryExhaustedException(
    message: String,
    val bytesRead: Long,
    val totalBytes: Long,
    cause: Throwable? = null,
  ) : IOException(message, cause)

  companion object {
    private const val SYNC_INTERVAL_BYTES = 512L * 1024L
    private const val UI_THROTTLE_MS = 200L

    fun buildDefaultHttpClient(): OkHttpClient = OkHttpClient.Builder()
      .connectTimeout(30, TimeUnit.SECONDS)
      .readTimeout(60, TimeUnit.SECONDS)
      .writeTimeout(30, TimeUnit.SECONDS)
      .callTimeout(0, TimeUnit.MILLISECONDS) // No global timeout so slow networks finish 14+ MB APKs
      .retryOnConnectionFailure(true)
      .connectionPool(ConnectionPool(4, 2, TimeUnit.MINUTES))
      .build()

    private fun defaultAvailableBytes(dir: File): Long {
      return try {
        val stat = StatFs(dir.absolutePath)
        stat.availableBlocksLong * stat.blockSizeLong
      } catch (_: Exception) {
        Long.MAX_VALUE
      }
    }

    @Suppress("DEPRECATION")
    fun verifyArchiveMetadataAndSignature(
      context: Context,
      apkFile: File,
      release: AppReleaseInfo,
      installedVersionCode: Int,
    ): ApkVerificationResult {
      val pm = context.packageManager
      val signingFlag = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
        PackageManager.GET_SIGNING_CERTIFICATES
      } else {
        PackageManager.GET_SIGNATURES
      }

      val archiveInfo = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        pm.getPackageArchiveInfo(apkFile.absolutePath, PackageManager.PackageInfoFlags.of(signingFlag.toLong()))
      } else {
        pm.getPackageArchiveInfo(apkFile.absolutePath, signingFlag)
      } ?: return ApkVerificationResult(false, "Downloaded file is not a valid Android APK package.")

      // Check package name matches exactly
      if (archiveInfo.packageName != context.packageName) {
        return ApkVerificationResult(
          false,
          "Package name mismatch: expected ${context.packageName} but found ${archiveInfo.packageName}.",
        )
      }

      // Check archive versionCode is strictly newer than installed and matches release metadata
      val archiveVersionCode = extractVersionCode(archiveInfo)
      if (archiveVersionCode <= installedVersionCode) {
        return ApkVerificationResult(
          false,
          "APK version ($archiveVersionCode) is not newer than installed version ($installedVersionCode).",
        )
      }
      if (archiveVersionCode != release.versionCode) {
        return ApkVerificationResult(
          false,
          "APK version ($archiveVersionCode) does not match published metadata (${release.versionCode}).",
        )
      }

      // Extract installed & archive signing certificate SHA-256 digests and require exact match
      val installedInfo = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        pm.getPackageInfo(context.packageName, PackageManager.PackageInfoFlags.of(signingFlag.toLong()))
      } else {
        pm.getPackageInfo(context.packageName, signingFlag)
      }

      val installedDigests = extractSigningCertSha256Digests(installedInfo)
      val archiveDigests = extractSigningCertSha256Digests(archiveInfo)
      if (!AppUpdateValidator.signingCertDigestsMatch(installedDigests, archiveDigests)) {
        return ApkVerificationResult(
          false,
          "Signing certificate mismatch! The downloaded APK was not signed with the same key as this app and was deleted.",
        )
      }

      return ApkVerificationResult(true)
    }

    @Suppress("DEPRECATION")
    private fun extractVersionCode(info: PackageInfo): Int {
      return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
        info.longVersionCode.toInt()
      } else {
        info.versionCode
      }
    }

    @Suppress("DEPRECATION")
    private fun extractSigningCertSha256Digests(info: PackageInfo): Set<String> {
      val signatures = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
        val signingInfo = info.signingInfo
        when {
          signingInfo == null -> null
          signingInfo.hasMultipleSigners() -> signingInfo.apkContentsSigners
          else -> signingInfo.signingCertificateHistory
        }
      } else {
        info.signatures
      }
      if (signatures.isNullOrEmpty()) return emptySet()
      return signatures.map { sig ->
        AppUpdateValidator.computeSha256Hex(sig.toByteArray())
      }.toSet()
    }
  }
}

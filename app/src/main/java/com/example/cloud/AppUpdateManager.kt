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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

class AppUpdateManager(
  private val context: Context,
  private val httpClient: OkHttpClient = OkHttpClient.Builder()
    .connectTimeout(15, TimeUnit.SECONDS)
    .readTimeout(90, TimeUnit.SECONDS)
    .callTimeout(180, TimeUnit.SECONDS)
    .build(),
  private val baseUrlProvider: () -> String = { SupabaseConfig.url },
  private val apiKeyProvider: () -> String = { SupabaseConfig.publishableKey },
  private val availableBytesProvider: (File) -> Long = ::defaultAvailableBytes,
  private val apkVerifier: (File, AppReleaseInfo, Int) -> ApkVerificationResult = { file, release, installedCode ->
    verifyArchiveMetadataAndSignature(context, file, release, installedCode)
  },
) {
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

  suspend fun downloadAndVerifyApk(
    release: AppReleaseInfo,
    accessToken: String,
    installedVersionCode: Int,
    onProgress: (progress: Float, bytesRead: Long, totalBytes: Long) -> Unit,
    onVerifying: () -> Unit,
  ): Result<File> = withContext(Dispatchers.IO) {
    val dir = updatesDir
    val partFile = safeChildFile(dir, "study_prep_v${release.versionCode}.apk.part")
      ?: return@withContext Result.failure(SecurityException("Invalid update file path."))
    val finalFile = safeChildFile(dir, "study_prep_v${release.versionCode}.apk")
      ?: return@withContext Result.failure(SecurityException("Invalid update file path."))

    // Clear stale temp files from older attempts before downloading
    cleanOldUpdates(keepFileName = null)

    try {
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
      val token = accessToken.trim()
      if (token.isEmpty()) {
        throw IllegalStateException("Sign in to download app updates.")
      }

      val initialEstimate = release.fileSizeBytes
      val availableBefore = availableBytesProvider(dir)
      if (!AppUpdateValidator.hasSufficientStorage(availableBefore, initialEstimate)) {
        val neededMb = AppUpdateValidator.formatBytesMb(AppUpdateValidator.requiredFreeBytes(initialEstimate))
        val freeMb = AppUpdateValidator.formatBytesMb(availableBefore)
        throw IOException("Not enough storage space. Need at least $neededMb free (currently $freeMb).")
      }

      val baseUrl = baseUrlProvider().trim().trimEnd('/')
      val apiKey = apiKeyProvider().trim()
      val encodedPath = AppUpdateValidator.encodeStorageObjectPath(release.apkPath)
      val downloadUrl = "$baseUrl/storage/v1/object/authenticated/app-updates/$encodedPath"

      val request = Request.Builder()
        .url(downloadUrl)
        .get()
        .addHeader("apikey", apiKey)
        .addHeader("Authorization", "Bearer $token")
        .build()

      val computedSha256: String
      httpClient.newCall(request).execute().use { response ->
        if (!response.isSuccessful) {
          val errBody = response.body?.string().orEmpty()
          throw IOException(friendlyHttpError(response.code, errBody, "Failed to download APK"))
        }
        val body = response.body ?: throw IOException("Empty download response from server.")
        val headerLength = body.contentLength()
        val expectedTotal = when {
          headerLength > 0L -> headerLength
          release.fileSizeBytes > 0L -> release.fileSizeBytes
          else -> -1L
        }
        if (headerLength > AppUpdateValidator.MAX_APK_BYTES) {
          throw IOException("APK file exceeds maximum allowed size.")
        }

        val availableNow = availableBytesProvider(dir)
        if (!AppUpdateValidator.hasSufficientStorage(availableNow, expectedTotal)) {
          val neededMb = AppUpdateValidator.formatBytesMb(AppUpdateValidator.requiredFreeBytes(expectedTotal))
          val freeMb = AppUpdateValidator.formatBytesMb(availableNow)
          throw IOException("Not enough storage space to download update. Need $neededMb free (currently $freeMb).")
        }

        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(32 * 1024)
        var bytesRead = 0L
        var lastReportedPercent = -1

        body.byteStream().use { input ->
          FileOutputStream(partFile).use { output ->
            var read = input.read(buffer)
            while (read != -1) {
              bytesRead += read
              if (bytesRead > AppUpdateValidator.MAX_APK_BYTES) {
                throw IOException("Downloaded file exceeded maximum allowed APK size.")
              }
              output.write(buffer, 0, read)
              digest.update(buffer, 0, read)

              val progress = if (expectedTotal > 0L) {
                (bytesRead.toFloat() / expectedTotal.toFloat()).coerceIn(0f, 1f)
              } else {
                0f
              }
              val pct = (progress * 100f).toInt()
              if (pct != lastReportedPercent) {
                lastReportedPercent = pct
                onProgress(progress, bytesRead, expectedTotal)
              }
              read = input.read(buffer)
            }
            output.flush()
          }
        }
        computedSha256 = with(AppUpdateValidator) { digest.digest().toHexLower() }
        onProgress(1f, bytesRead, if (expectedTotal > 0L) expectedTotal else bytesRead)
      }

      onVerifying()

      // 1. Verify SHA-256 checksum matches published metadata
      if (computedSha256 != release.sha256.lowercase()) {
        partFile.delete()
        throw SecurityException("Download verification failed: SHA-256 checksum mismatch. The file was removed for safety.")
      }

      // 2. Verify APK package name, version code, and signing certificate match installed app
      val verification = apkVerifier(partFile, release, installedVersionCode)
      if (!verification.isValid) {
        partFile.delete()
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
      Result.success(finalFile)
    } catch (e: IOException) {
      partFile.delete()
      finalFile.delete()
      val msg = if (e.message?.contains("ENOSPC", ignoreCase = true) == true ||
        e.message?.contains("space", ignoreCase = true) == true
      ) {
        e.message ?: "Not enough storage space to save the update APK."
      } else {
        e.message ?: "Network error while downloading the update."
      }
      Result.failure(IOException(msg, e))
    } catch (e: Throwable) {
      partFile.delete()
      finalFile.delete()
      Result.failure(e)
    }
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
    runCatching {
      updatesDir.listFiles()?.forEach { child ->
        if (keepFileName == null || child.name != keepFileName) {
          child.delete()
        }
      }
    }
  }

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
      401 -> "Your sign-in session expired. Please sign in again to check for updates."
      403 -> "Access denied. Your account must be approved by an Admin to download updates."
      404 -> "Update file or release metadata was not found on the server."
      in 500..599 -> "Update server error (HTTP $code). Please try again later."
      else -> {
        val hint = body.take(180).trim().takeIf { it.isNotEmpty() && !it.startsWith("<") }
        if (hint != null) "$fallback (HTTP $code): $hint" else "$fallback (HTTP $code)."
      }
    }
  }

  companion object {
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

package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.cloud.ApkVerificationResult
import com.example.cloud.AppReleaseInfo
import com.example.cloud.AppUpdateDownloadStore
import com.example.cloud.AppUpdateManager
import com.example.cloud.AppUpdateValidator
import com.example.cloud.DownloadProgressMetrics
import com.example.cloud.DownloadSpeedEstimator
import com.example.cloud.SavedDownloadState
import com.example.cloud.SavedDownloadStatus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import okio.BufferedSource
import okio.Source
import okio.Timeout
import okio.buffer
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.io.IOException
import java.util.concurrent.atomic.AtomicInteger

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ResumableAppUpdateTest {

  private lateinit var context: Context

  @Before
  fun setUp() {
    context = ApplicationProvider.getApplicationContext()
    // Isolate each test from any leftover update files or saved download state
    val store = AppUpdateDownloadStore(context)
    store.clear()
    File(context.cacheDir, "updates").listFiles()?.forEach { it.delete() }
  }

  private fun buildPayload(sizeBytes: Int = 256 * 1024): ByteArray {
    return ByteArray(sizeBytes) { i -> ((i * 31 + 17) and 0xFF).toByte() }
  }

  private fun makeRelease(
    payload: ByteArray,
    versionCode: Int = 5,
    versionName: String = "3.2",
    apkPath: String = "releases/study-prep-v5.apk",
  ): AppReleaseInfo {
    return AppReleaseInfo(
      versionCode = versionCode,
      versionName = versionName,
      apkPath = apkPath,
      sha256 = AppUpdateValidator.computeSha256Hex(payload),
      releaseNotes = "Resumable downloader update",
      publishedAt = "2026-12-25T00:00:00Z",
      fileSizeBytes = payload.size.toLong(),
    )
  }

  private fun failingStreamBody(
    data: ByteArray,
    startOffset: Int,
    failAfterBytes: Int,
    errorMessage: String = "Software caused connection abort",
    chunkSize: Int = 16 * 1024,
    onChunkRead: ((Long) -> Unit)? = null,
  ): okhttp3.ResponseBody {
    val totalLength = (data.size - startOffset).coerceAtLeast(0)
    val source = object : Source {
      private var pos = startOffset
      private var emitted = 0

      override fun read(sink: Buffer, byteCount: Long): Long {
        if (pos >= data.size) return -1L
        if (emitted >= failAfterBytes) {
          throw IOException(errorMessage)
        }
        val maxAllowed = minOf(
          byteCount.toInt(),
          chunkSize,
          failAfterBytes - emitted,
          data.size - pos,
        )
        sink.write(data, pos, maxAllowed)
        pos += maxAllowed
        emitted += maxAllowed
        onChunkRead?.invoke(pos.toLong())
        return maxAllowed.toLong()
      }

      override fun timeout(): Timeout = Timeout.NONE
      override fun close() = Unit
    }
    return object : okhttp3.ResponseBody() {
      override fun contentType() = "application/vnd.android.package-archive".toMediaType()
      override fun contentLength(): Long = totalLength.toLong()
      override fun source(): BufferedSource = source.buffer()
    }
  }

  private fun chunkedStreamBody(
    data: ByteArray,
    startOffset: Int,
    chunkSize: Int = 8 * 1024,
    onChunkRead: (() -> Unit)? = null,
  ): okhttp3.ResponseBody {
    val totalLength = (data.size - startOffset).coerceAtLeast(0)
    val source = object : Source {
      private var pos = startOffset
      override fun read(sink: Buffer, byteCount: Long): Long {
        if (pos >= data.size) return -1L
        val toRead = minOf(byteCount.toInt(), chunkSize, data.size - pos)
        sink.write(data, pos, toRead)
        pos += toRead
        onChunkRead?.invoke()
        return toRead.toLong()
      }

      override fun timeout(): Timeout = Timeout.NONE
      override fun close() = Unit
    }
    return object : okhttp3.ResponseBody() {
      override fun contentType() = "application/vnd.android.package-archive".toMediaType()
      override fun contentLength(): Long = totalLength.toLong()
      override fun source(): BufferedSource = source.buffer()
    }
  }

  private fun parseRangeStart(header: String?): Int {
    if (header == null) return 0
    val match = Regex("^bytes=(\\d+)-$").matchEntire(header.trim()) ?: return 0
    return match.groupValues[1].toInt()
  }

  @Test
  fun versionAndHttpClientTimeoutsAreConfiguredProperly() {
    assertEquals(4, BuildConfig.VERSION_CODE)
    assertEquals("3.1", BuildConfig.VERSION_NAME)

    val client = AppUpdateManager.buildDefaultHttpClient()
    assertEquals(30_000, client.connectTimeoutMillis)
    assertEquals(60_000, client.readTimeoutMillis)
    assertEquals(30_000, client.writeTimeoutMillis)
    assertEquals(0, client.callTimeoutMillis)
    assertTrue(client.retryOnConnectionFailure)
  }

  @Test
  fun contentRangeParserAndHelperValidatorsWorkAccurately() {
    val full = AppUpdateValidator.parseContentRange("bytes 100-199/500")
    assertNotNull(full)
    assertEquals(100L, full!!.start)
    assertEquals(199L, full.end)
    assertEquals(500L, full.total)

    val unknownTotal = AppUpdateValidator.parseContentRange("bytes 100-199/*")
    assertNotNull(unknownTotal)
    assertEquals(100L, unknownTotal!!.start)
    assertEquals(199L, unknownTotal.end)
    assertNull(unknownTotal.total)

    val unsatisfied = AppUpdateValidator.parseContentRange("bytes */500")
    assertNotNull(unsatisfied)
    assertNull(unsatisfied!!.start)
    assertNull(unsatisfied.end)
    assertEquals(500L, unsatisfied.total)

    // Invalid / reversed / out-of-bounds ranges rejected
    assertNull(AppUpdateValidator.parseContentRange("bytes 200-100/500"))
    assertNull(AppUpdateValidator.parseContentRange("bytes 0-500/500"))
    assertNull(AppUpdateValidator.parseContentRange("bytes 0-10/0"))
    assertNull(AppUpdateValidator.parseContentRange("items 0-10/50"))
    assertNull(AppUpdateValidator.parseContentRange(null))

    assertTrue(AppUpdateValidator.isStrongEtag("\"abc-123\""))
    assertFalse(AppUpdateValidator.isStrongEtag("W/\"abc-123\""))
    assertFalse(AppUpdateValidator.isStrongEtag(""))

    assertTrue(AppUpdateValidator.isExpiredAuthOrUrlError(401, ""))
    assertTrue(AppUpdateValidator.isExpiredAuthOrUrlError(400, """{"error":"JWT expired"}"""))
    assertTrue(AppUpdateValidator.isExpiredAuthOrUrlError(403, "Invalid signature"))
    assertFalse(AppUpdateValidator.isExpiredAuthOrUrlError(403, "Account disabled by admin"))
    assertFalse(AppUpdateValidator.isExpiredAuthOrUrlError(404, "Not found JWT"))

    assertTrue(AppUpdateValidator.isRetryableHttpStatus(408))
    assertTrue(AppUpdateValidator.isRetryableHttpStatus(429))
    assertTrue(AppUpdateValidator.isRetryableHttpStatus(500))
    assertTrue(AppUpdateValidator.isRetryableHttpStatus(503))
    assertFalse(AppUpdateValidator.isRetryableHttpStatus(404))
    assertFalse(AppUpdateValidator.isRetryableHttpStatus(403))

    assertEquals(1_000L, AppUpdateValidator.backoffDelayMillis(1))
    assertEquals(2_000L, AppUpdateValidator.backoffDelayMillis(2))
    assertEquals(4_000L, AppUpdateValidator.backoffDelayMillis(3))
    assertEquals(8_000L, AppUpdateValidator.backoffDelayMillis(4))
    assertEquals(16_000L, AppUpdateValidator.backoffDelayMillis(5))

    assertEquals("Calculating…", AppUpdateValidator.formatSpeed(0))
    assertEquals("512 B/s", AppUpdateValidator.formatSpeed(512))
    assertEquals("100 KB/s", AppUpdateValidator.formatSpeed(100 * 1024))
    assertEquals("1.50 MB/s", AppUpdateValidator.formatSpeed((1.5 * 1024 * 1024).toLong()))

    assertEquals("Calculating…", AppUpdateValidator.formatEta(-1))
    assertEquals("Finishing…", AppUpdateValidator.formatEta(0))
    assertEquals("45s left", AppUpdateValidator.formatEta(45))
    assertEquals("2m 05s left", AppUpdateValidator.formatEta(125))
    assertEquals("1h 02m left", AppUpdateValidator.formatEta(3720))

    val estimator = DownloadSpeedEstimator(windowMillis = 5_000L, minElapsedMillis = 250L)
    estimator.reset(0L, 1_000_000L)
    estimator.record(1_000L, 1_512_000L)
    val speed = estimator.bytesPerSecond()
    assertTrue("Expected ~512 KB/s, got $speed", speed in 450_000L..550_000L)
    val eta = estimator.etaSeconds(1_512_000L, 2_536_000L)
    assertEquals(2L, eta)
    // Reset on resume must not carry stale speed
    estimator.reset(60_000L, 1_512_000L)
    assertEquals(0L, estimator.bytesPerSecond())
  }

  @Test
  fun interruptedDownloadResumesFromLastByteWithRangeAndAssemblesExactApk() = runTest {
    val payload = buildPayload(256 * 1024)
    val release = makeRelease(payload)
    val seenRanges = mutableListOf<String?>()
    val seenIfRanges = mutableListOf<String?>()
    val seenEncodings = mutableListOf<String?>()
    val recordedDelays = mutableListOf<Long>()
    val attempt = AtomicInteger(0)

    val client = OkHttpClient.Builder()
      .addInterceptor { chain ->
        val req = chain.request()
        seenRanges += req.header("Range")
        seenIfRanges += req.header("If-Range")
        seenEncodings += req.header("Accept-Encoding")
        val callIdx = attempt.incrementAndGet()
        val offset = parseRangeStart(req.header("Range"))
        when (callIdx) {
          1 -> Response.Builder()
            .request(req).protocol(Protocol.HTTP_1_1)
            .code(200).message("OK")
            .header("ETag", "\"etag-v5\"")
            .body(failingStreamBody(payload, offset, failAfterBytes = 90_000))
            .build()
          2 -> Response.Builder()
            .request(req).protocol(Protocol.HTTP_1_1)
            .code(206).message("Partial Content")
            .header("ETag", "\"etag-v5\"")
            .header("Content-Range", "bytes $offset-${payload.size - 1}/${payload.size}")
            .body(failingStreamBody(payload, offset, failAfterBytes = 80_000))
            .build()
          else -> Response.Builder()
            .request(req).protocol(Protocol.HTTP_1_1)
            .code(206).message("Partial Content")
            .header("ETag", "\"etag-v5\"")
            .header("Content-Range", "bytes $offset-${payload.size - 1}/${payload.size}")
            .body(chunkedStreamBody(payload, offset))
            .build()
        }
      }
      .build()

    val manager = AppUpdateManager(
      context = context,
      httpClient = client,
      baseUrlProvider = { "https://example.supabase.co" },
      apiKeyProvider = { "sb_publishable_test" },
      availableBytesProvider = { 200L * 1024L * 1024L },
      apkVerifier = { _, _, _ -> ApkVerificationResult(true) },
      delayProvider = { recordedDelays += it },
    )

    val metrics = mutableListOf<DownloadProgressMetrics>()
    val result = manager.downloadAndVerifyApkWithMetrics(
      release = release,
      accessToken = "jwt_valid",
      installedVersionCode = 4,
      onMetrics = { metrics += it },
      onVerifying = {},
    ).getOrThrow()

    assertArrayEquals(payload, result.readBytes())
    assertEquals(listOf(null, "bytes=90000-", "bytes=170000-"), seenRanges)
    assertEquals(listOf(null, "\"etag-v5\"", "\"etag-v5\""), seenIfRanges)
    assertTrue(seenEncodings.all { it == "identity" })
    assertEquals(listOf(1_000L, 2_000L), recordedDelays)
    assertTrue(metrics.any { it.isRetrying && it.retryAttempt == 1 })
    assertTrue(metrics.any { it.isRetrying && it.retryAttempt == 2 })
    assertTrue(metrics.last().progress == 1f)
  }

  @Test
  fun slowInternetCompletesWithoutTimeoutAndReportsSpeedAndEta() = runTest {
    val payload = buildPayload(320 * 1024)
    val release = makeRelease(payload)
    var fakeClock = 0L

    val client = OkHttpClient.Builder()
      .addInterceptor { chain ->
        val req = chain.request()
        Response.Builder()
          .request(req).protocol(Protocol.HTTP_1_1)
          .code(200).message("OK")
          .body(chunkedStreamBody(payload, 0, chunkSize = 8 * 1024) {
            fakeClock += 5_000L // ~1.6 KB/s simulated slow link -> total ~200s (> old 180s callTimeout)
          })
          .build()
      }
      .build()

    val manager = AppUpdateManager(
      context = context,
      httpClient = client,
      baseUrlProvider = { "https://example.supabase.co" },
      apiKeyProvider = { "sb_publishable_test" },
      availableBytesProvider = { 200L * 1024L * 1024L },
      apkVerifier = { _, _, _ -> ApkVerificationResult(true) },
      clockProvider = { fakeClock },
    )

    val metrics = mutableListOf<DownloadProgressMetrics>()
    val apk = manager.downloadAndVerifyApkWithMetrics(
      release = release,
      accessToken = "jwt_valid",
      installedVersionCode = 4,
      onMetrics = { metrics += it },
      onVerifying = {},
    ).getOrThrow()

    assertArrayEquals(payload, apk.readBytes())
    assertTrue("Simulated duration should exceed old 180s timeout", fakeClock > 180_000L)
    assertTrue(metrics.any { it.speedBytesPerSec > 0L && it.etaSeconds >= 0L })
    assertEquals(payload.size.toLong(), metrics.last().bytesRead)
  }

  @Test
  fun retryExhaustionStopsAfterFiveAttemptsPreservesPartAndPersistsWaitingState() = runTest {
    val payload = buildPayload(200 * 1024)
    val release = makeRelease(payload)
    val recordedDelays = mutableListOf<Long>()
    val attempt = AtomicInteger(0)

    val client = OkHttpClient.Builder()
      .addInterceptor { chain ->
        val req = chain.request()
        val callIdx = attempt.incrementAndGet()
        if (callIdx == 1) {
          Response.Builder()
            .request(req).protocol(Protocol.HTTP_1_1)
            .code(200).message("OK")
            .body(failingStreamBody(payload, 0, failAfterBytes = 64_000))
            .build()
        } else {
          throw IOException("Software caused connection abort")
        }
      }
      .build()

    val store = AppUpdateDownloadStore(context)
    val manager = AppUpdateManager(
      context = context,
      httpClient = client,
      baseUrlProvider = { "https://example.supabase.co" },
      apiKeyProvider = { "sb_publishable_test" },
      availableBytesProvider = { 200L * 1024L * 1024L },
      apkVerifier = { _, _, _ -> ApkVerificationResult(true) },
      downloadStore = store,
      delayProvider = { recordedDelays += it },
    )

    val result = manager.downloadAndVerifyApkWithMetrics(
      release = release,
      accessToken = "jwt_valid",
      installedVersionCode = 4,
      onMetrics = {},
      onVerifying = {},
    )

    assertTrue(result.isFailure)
    val ex = result.exceptionOrNull()
    assertTrue("Expected RetryExhaustedException, got $ex", ex is AppUpdateManager.RetryExhaustedException)
    assertEquals(6, attempt.get()) // 1 initial + 5 retries
    assertEquals(listOf(1_000L, 2_000L, 4_000L, 8_000L, 16_000L), recordedDelays)

    val partFile = File(manager.updatesDir, "study_prep_v5.apk.part")
    assertTrue(partFile.exists())
    assertEquals(64_000L, partFile.length())

    val saved = store.load()
    assertNotNull(saved)
    assertEquals(SavedDownloadStatus.WAITING_FOR_NETWORK, saved!!.status)
    assertEquals(64_000L, saved.bytesDownloaded)
    assertFalse(saved.userPaused)
  }

  @Test
  fun serverIgnoringRangeWith200SafelyRestartsFromZeroWithoutCorruption() = runTest {
    val payload = buildPayload(128 * 1024)
    val release = makeRelease(payload)
    val attempt = AtomicInteger(0)

    val client = OkHttpClient.Builder()
      .addInterceptor { chain ->
        val req = chain.request()
        if (attempt.incrementAndGet() == 1) {
          Response.Builder()
            .request(req).protocol(Protocol.HTTP_1_1)
            .code(200).message("OK")
            .body(failingStreamBody(payload, 0, failAfterBytes = 40_000))
            .build()
        } else {
          // Server ignores Range and replies 200 with full file
          Response.Builder()
            .request(req).protocol(Protocol.HTTP_1_1)
            .code(200).message("OK")
            .body(payload.toResponseBody("application/vnd.android.package-archive".toMediaType()))
            .build()
        }
      }
      .build()

    val manager = AppUpdateManager(
      context = context,
      httpClient = client,
      baseUrlProvider = { "https://example.supabase.co" },
      apiKeyProvider = { "sb_publishable_test" },
      availableBytesProvider = { 200L * 1024L * 1024L },
      apkVerifier = { _, _, _ -> ApkVerificationResult(true) },
      delayProvider = {},
    )

    val apk = manager.downloadAndVerifyApkWithMetrics(
      release = release,
      accessToken = "jwt_valid",
      installedVersionCode = 4,
      onMetrics = {},
      onVerifying = {},
    ).getOrThrow()

    assertArrayEquals(payload, apk.readBytes())
  }

  @Test
  fun changedEtagAndBadContentRangeTriggerSafeRestart() = runTest {
    val payload = buildPayload(128 * 1024)
    val release = makeRelease(payload)
    val attempt = AtomicInteger(0)

    val client = OkHttpClient.Builder()
      .addInterceptor { chain ->
        val req = chain.request()
        when (attempt.incrementAndGet()) {
          1 -> Response.Builder()
            .request(req).protocol(Protocol.HTTP_1_1)
            .code(200).message("OK")
            .header("ETag", "\"etag-old\"")
            .body(failingStreamBody(payload, 0, failAfterBytes = 32_000))
            .build()
          2 -> Response.Builder()
            .request(req).protocol(Protocol.HTTP_1_1)
            .code(206).message("Partial Content")
            .header("ETag", "\"etag-new\"")
            .header("Content-Range", "bytes 32000-${payload.size - 1}/${payload.size}")
            .body(chunkedStreamBody(payload, 32_000))
            .build()
          else -> Response.Builder()
            .request(req).protocol(Protocol.HTTP_1_1)
            .code(200).message("OK")
            .header("ETag", "\"etag-new\"")
            .body(payload.toResponseBody("application/vnd.android.package-archive".toMediaType()))
            .build()
        }
      }
      .build()

    val manager = AppUpdateManager(
      context = context,
      httpClient = client,
      baseUrlProvider = { "https://example.supabase.co" },
      apiKeyProvider = { "sb_publishable_test" },
      availableBytesProvider = { 200L * 1024L * 1024L },
      apkVerifier = { _, _, _ -> ApkVerificationResult(true) },
      delayProvider = {},
    )

    val apk = manager.downloadAndVerifyApkWithMetrics(
      release = release,
      accessToken = "jwt_valid",
      installedVersionCode = 4,
      onMetrics = {},
      onVerifying = {},
    ).getOrThrow()

    assertEquals(3, attempt.get())
    assertArrayEquals(payload, apk.readBytes())
  }

  @Test
  fun wrongContentRangeStartByteOn206TriggersSafeRestart() = runTest {
    val payload = buildPayload(96 * 1024)
    val release = makeRelease(payload)
    val attempt = AtomicInteger(0)

    val client = OkHttpClient.Builder()
      .addInterceptor { chain ->
        val req = chain.request()
        when (attempt.incrementAndGet()) {
          1 -> Response.Builder()
            .request(req).protocol(Protocol.HTTP_1_1)
            .code(200).message("OK")
            .body(failingStreamBody(payload, 0, failAfterBytes = 32_000))
            .build()
          2 -> Response.Builder()
            .request(req).protocol(Protocol.HTTP_1_1)
            .code(206).message("Partial Content")
            .header("Content-Range", "bytes 1000-${payload.size - 1}/${payload.size}") // Wrong start!
            .body(chunkedStreamBody(payload, 1_000))
            .build()
          else -> Response.Builder()
            .request(req).protocol(Protocol.HTTP_1_1)
            .code(200).message("OK")
            .body(payload.toResponseBody("application/vnd.android.package-archive".toMediaType()))
            .build()
        }
      }
      .build()

    val manager = AppUpdateManager(
      context = context,
      httpClient = client,
      baseUrlProvider = { "https://example.supabase.co" },
      apiKeyProvider = { "sb_publishable_test" },
      availableBytesProvider = { 200L * 1024L * 1024L },
      apkVerifier = { _, _, _ -> ApkVerificationResult(true) },
      delayProvider = {},
    )

    val apk = manager.downloadAndVerifyApkWithMetrics(
      release = release,
      accessToken = "jwt_valid",
      installedVersionCode = 4,
      onMetrics = {},
      onVerifying = {},
    ).getOrThrow()

    assertEquals(3, attempt.get())
    assertArrayEquals(payload, apk.readBytes())
  }

  @Test
  fun http416MatchingTotalVerifiesDirectlyAndMismatched416RestartsSafely() = runTest {
    val payload = buildPayload(64 * 1024)
    val release = makeRelease(payload)
    val store = AppUpdateDownloadStore(context)
    val partFile = File(context.cacheDir, "updates/study_prep_v5.apk.part").apply {
      parentFile?.mkdirs()
      writeBytes(payload)
    }
    store.save(
      SavedDownloadState(
        release = release.copy(fileSizeBytes = 0L),
        expectedTotalBytes = 0L,
        bytesDownloaded = partFile.length(),
        status = SavedDownloadStatus.PAUSED,
      )
    )

    val matching416Client = OkHttpClient.Builder()
      .addInterceptor { chain ->
        Response.Builder()
          .request(chain.request()).protocol(Protocol.HTTP_1_1)
          .code(416).message("Range Not Satisfiable")
          .header("Content-Range", "bytes */${payload.size}")
          .body("".toResponseBody(null))
          .build()
      }
      .build()

    val manager1 = AppUpdateManager(
      context = context,
      httpClient = matching416Client,
      baseUrlProvider = { "https://example.supabase.co" },
      apiKeyProvider = { "sb_publishable_test" },
      availableBytesProvider = { 200L * 1024L * 1024L },
      apkVerifier = { _, _, _ -> ApkVerificationResult(true) },
      downloadStore = store,
    )
    val apk1 = manager1.downloadAndVerifyApkWithMetrics(
      release = release.copy(fileSizeBytes = 0L),
      accessToken = "jwt_valid",
      installedVersionCode = 4,
      onMetrics = {},
      onVerifying = {},
    ).getOrThrow()
    assertArrayEquals(payload, apk1.readBytes())

    // Now test mismatched 416 -> reset and restart cleanly
    setUp()
    val mismatchedPart = File(context.cacheDir, "updates/study_prep_v5.apk.part").apply {
      parentFile?.mkdirs()
      writeBytes(ByteArray(12_345))
    }
    store.save(
      SavedDownloadState(
        release = release,
        expectedTotalBytes = payload.size.toLong(),
        bytesDownloaded = mismatchedPart.length(),
        status = SavedDownloadStatus.PAUSED,
      )
    )
    val attempt = AtomicInteger(0)
    val mismatchClient = OkHttpClient.Builder()
      .addInterceptor { chain ->
        if (attempt.incrementAndGet() == 1) {
          Response.Builder()
            .request(chain.request()).protocol(Protocol.HTTP_1_1)
            .code(416).message("Range Not Satisfiable")
            .header("Content-Range", "bytes */${payload.size}")
            .body("".toResponseBody(null))
            .build()
        } else {
          Response.Builder()
            .request(chain.request()).protocol(Protocol.HTTP_1_1)
            .code(200).message("OK")
            .body(payload.toResponseBody("application/vnd.android.package-archive".toMediaType()))
            .build()
        }
      }
      .build()

    val manager2 = AppUpdateManager(
      context = context,
      httpClient = mismatchClient,
      baseUrlProvider = { "https://example.supabase.co" },
      apiKeyProvider = { "sb_publishable_test" },
      availableBytesProvider = { 200L * 1024L * 1024L },
      apkVerifier = { _, _, _ -> ApkVerificationResult(true) },
      downloadStore = store,
    )
    val apk2 = manager2.downloadAndVerifyApkWithMetrics(
      release = release,
      accessToken = "jwt_valid",
      installedVersionCode = 4,
      onMetrics = {},
      onVerifying = {},
    ).getOrThrow()
    assertEquals(2, attempt.get())
    assertArrayEquals(payload, apk2.readBytes())
  }

  @Test
  fun expiredJwt401RefreshesTokenAndResumesFromSavedOffset() = runTest {
    val payload = buildPayload(128 * 1024)
    val release = makeRelease(payload)
    val seenAuth = mutableListOf<String?>()
    val seenRanges = mutableListOf<String?>()
    var refreshCalls = 0
    val attempt = AtomicInteger(0)

    val client = OkHttpClient.Builder()
      .addInterceptor { chain ->
        val req = chain.request()
        seenAuth += req.header("Authorization")
        seenRanges += req.header("Range")
        when (attempt.incrementAndGet()) {
          1 -> Response.Builder()
            .request(req).protocol(Protocol.HTTP_1_1)
            .code(200).message("OK")
            .body(failingStreamBody(payload, 0, failAfterBytes = 50_000))
            .build()
          2 -> Response.Builder()
            .request(req).protocol(Protocol.HTTP_1_1)
            .code(401).message("Unauthorized")
            .body("""{"message":"JWT expired"}""".toResponseBody("application/json".toMediaType()))
            .build()
          else -> {
            val offset = parseRangeStart(req.header("Range"))
            Response.Builder()
              .request(req).protocol(Protocol.HTTP_1_1)
              .code(206).message("Partial Content")
              .header("Content-Range", "bytes $offset-${payload.size - 1}/${payload.size}")
              .body(chunkedStreamBody(payload, offset))
              .build()
          }
        }
      }
      .build()

    val manager = AppUpdateManager(
      context = context,
      httpClient = client,
      baseUrlProvider = { "https://example.supabase.co" },
      apiKeyProvider = { "sb_publishable_test" },
      availableBytesProvider = { 200L * 1024L * 1024L },
      apkVerifier = { _, _, _ -> ApkVerificationResult(true) },
      delayProvider = {},
    )

    val apk = manager.downloadAndVerifyApkWithMetrics(
      release = release,
      accessToken = "old_jwt",
      installedVersionCode = 4,
      onMetrics = {},
      onVerifying = {},
      tokenRefresher = {
        refreshCalls++
        Result.success("fresh_jwt")
      },
    ).getOrThrow()

    assertArrayEquals(payload, apk.readBytes())
    assertEquals(1, refreshCalls)
    assertEquals("Bearer fresh_jwt", seenAuth.last())
    assertEquals("bytes=50000-", seenRanges.last())
  }

  @Test
  fun expiredSignedUrlRefreshesTokenAndUrlThenResumesFromSavedOffset() = runTest {
    val payload = buildPayload(128 * 1024)
    val release = makeRelease(payload)
    val seenUrls = mutableListOf<String>()
    var refreshCalls = 0
    var signCalls = 0
    val attempt = AtomicInteger(0)

    val client = OkHttpClient.Builder()
      .addInterceptor { chain ->
        val req = chain.request()
        seenUrls += req.url.toString()
        when (attempt.incrementAndGet()) {
          1 -> Response.Builder()
            .request(req).protocol(Protocol.HTTP_1_1)
            .code(200).message("OK")
            .body(failingStreamBody(payload, 0, failAfterBytes = 44_000))
            .build()
          2 -> Response.Builder()
            .request(req).protocol(Protocol.HTTP_1_1)
            .code(400).message("Bad Request")
            .body("""{"statusCode":"403","error":"InvalidJWT","message":"exp claim timestamp check failed"}""".toResponseBody("application/json".toMediaType()))
            .build()
          else -> {
            val offset = parseRangeStart(req.header("Range"))
            Response.Builder()
              .request(req).protocol(Protocol.HTTP_1_1)
              .code(206).message("Partial Content")
              .header("Content-Range", "bytes $offset-${payload.size - 1}/${payload.size}")
              .body(chunkedStreamBody(payload, offset))
              .build()
          }
        }
      }
      .build()

    val manager = AppUpdateManager(
      context = context,
      httpClient = client,
      baseUrlProvider = { "https://example.supabase.co" },
      apiKeyProvider = { "sb_publishable_test" },
      availableBytesProvider = { 200L * 1024L * 1024L },
      apkVerifier = { _, _, _ -> ApkVerificationResult(true) },
      delayProvider = {},
      signedUrlFetcher = { _, token ->
        signCalls++
        assertEquals("fresh_jwt", token)
        Result.success("https://example.supabase.co/storage/v1/object/sign/app-updates/releases/study-prep-v5.apk?token=new_sig")
      },
    )

    val apk = manager.downloadAndVerifyApkWithMetrics(
      release = release,
      accessToken = "old_jwt",
      installedVersionCode = 4,
      onMetrics = {},
      onVerifying = {},
      tokenRefresher = {
        refreshCalls++
        Result.success("fresh_jwt")
      },
      initialSignedUrl = "https://example.supabase.co/storage/v1/object/sign/app-updates/releases/study-prep-v5.apk?token=expired_sig",
    ).getOrThrow()

    assertArrayEquals(payload, apk.readBytes())
    assertEquals(1, refreshCalls)
    assertEquals(1, signCalls)
    assertTrue(seenUrls.last().contains("token=new_sig"))
  }

  @Test
  fun pauseResumeAcrossRestartAndCancelCleanlyRemovesPartAndMetadata() = runTest {
    val payload = buildPayload(160 * 1024)
    val release = makeRelease(payload)

    val store1 = AppUpdateDownloadStore(context)
    val manager1 = AppUpdateManager(
      context = context,
      baseUrlProvider = { "https://example.supabase.co" },
      apiKeyProvider = { "sb_publishable_test" },
      downloadStore = store1,
    )
    // Simulate a partially written file saved before app restart
    val partFile = File(manager1.updatesDir, "study_prep_v5.apk.part").apply {
      parentFile?.mkdirs()
      writeBytes(payload.copyOfRange(0, 75_000))
    }
    manager1.markPaused(release, payload.size.toLong(), userPaused = true, message = "Paused by user")

    // Brand-new store & manager simulate cold restart
    val store2 = AppUpdateDownloadStore(context)
    val client = OkHttpClient.Builder()
      .addInterceptor { chain ->
        val req = chain.request()
        val offset = parseRangeStart(req.header("Range"))
        Response.Builder()
          .request(req).protocol(Protocol.HTTP_1_1)
          .code(206).message("Partial Content")
          .header("Content-Range", "bytes $offset-${payload.size - 1}/${payload.size}")
          .body(chunkedStreamBody(payload, offset))
          .build()
      }
      .build()

    val manager2 = AppUpdateManager(
      context = context,
      httpClient = client,
      baseUrlProvider = { "https://example.supabase.co" },
      apiKeyProvider = { "sb_publishable_test" },
      availableBytesProvider = { 200L * 1024L * 1024L },
      apkVerifier = { _, _, _ -> ApkVerificationResult(true) },
      downloadStore = store2,
    )

    val restored = manager2.restorePersistedState(installedVersionCode = 4)
    assertNotNull(restored)
    assertEquals(SavedDownloadStatus.PAUSED, restored!!.status)
    assertEquals(75_000L, restored.bytesDownloaded)
    assertTrue(restored.userPaused)
    assertEquals(75_000L, manager2.getPartialBytes(release))

    // Network switching call should not affect saved progress
    manager2.onNetworkChanged()
    assertEquals(75_000L, partFile.length())

    val apk = manager2.downloadAndVerifyApkWithMetrics(
      release = release,
      accessToken = "jwt_valid",
      installedVersionCode = 4,
      onMetrics = {},
      onVerifying = {},
    ).getOrThrow()
    assertArrayEquals(payload, apk.readBytes())

    // Test Cancel removes .part and clears metadata
    manager2.cancelDownload(release)
    assertFalse(partFile.exists())
    assertFalse(apk.exists())
    assertNull(store2.load())

    // Test restoring an already-installed version cleans up automatically
    partFile.writeBytes(ByteArray(1024))
    store2.save(
      SavedDownloadState(
        release = release,
        expectedTotalBytes = payload.size.toLong(),
        bytesDownloaded = 1024L,
        status = SavedDownloadStatus.PAUSED,
      )
    )
    assertNull(manager2.restorePersistedState(installedVersionCode = 5))
    assertFalse(partFile.exists())
    assertNull(store2.load())
  }

  @Test
  fun securityChecksChecksumCertMismatchStorageAndPathTraversalRemainEnforced() = runTest {
    val payload = buildPayload(96 * 1024)
    val release = makeRelease(payload)
    val client = OkHttpClient.Builder()
      .addInterceptor { chain ->
        Response.Builder()
          .request(chain.request()).protocol(Protocol.HTTP_1_1)
          .code(200).message("OK")
          .body(payload.toResponseBody("application/vnd.android.package-archive".toMediaType()))
          .build()
      }
      .build()

    // 1. Path traversal rejected
    val badManager = AppUpdateManager(
      context = context,
      httpClient = client,
      baseUrlProvider = { "https://example.supabase.co" },
      apiKeyProvider = { "sb_publishable_test" },
      availableBytesProvider = { 200L * 1024L * 1024L },
    )
    val badPath = badManager.downloadAndVerifyApkWithMetrics(
      release = release.copy(apkPath = "releases/../evil.apk"),
      accessToken = "jwt",
      installedVersionCode = 4,
      onMetrics = {},
      onVerifying = {},
    )
    assertTrue(badPath.isFailure)
    assertTrue(badPath.exceptionOrNull() is SecurityException)

    // 2. SHA-256 mismatch deletes .part and clears store
    val badShaResult = badManager.downloadAndVerifyApkWithMetrics(
      release = release.copy(sha256 = "a".repeat(64)),
      accessToken = "jwt",
      installedVersionCode = 4,
      onMetrics = {},
      onVerifying = {},
    )
    assertTrue(badShaResult.isFailure)
    assertTrue(badShaResult.exceptionOrNull()?.message?.contains("checksum mismatch", ignoreCase = true) == true)
    assertEquals(0, badManager.updatesDir.listFiles()?.size ?: 0)
    assertNull(AppUpdateDownloadStore(context).load())

    // 3. Cert mismatch deletes .part and clears store
    val badCertManager = AppUpdateManager(
      context = context,
      httpClient = client,
      baseUrlProvider = { "https://example.supabase.co" },
      apiKeyProvider = { "sb_publishable_test" },
      availableBytesProvider = { 200L * 1024L * 1024L },
      apkVerifier = { _, _, _ -> ApkVerificationResult(false, "Signing certificate mismatch!") },
    )
    val badCertResult = badCertManager.downloadAndVerifyApkWithMetrics(
      release = release,
      accessToken = "jwt",
      installedVersionCode = 4,
      onMetrics = {},
      onVerifying = {},
    )
    assertTrue(badCertResult.isFailure)
    assertTrue(badCertResult.exceptionOrNull()?.message?.contains("certificate mismatch", ignoreCase = true) == true)
    assertEquals(0, badCertManager.updatesDir.listFiles()?.size ?: 0)

    // 4. Resume checks remaining storage bytes accurately
    val resumeRelease = makeRelease(ByteArray(20 * 1024 * 1024))
    val part = File(context.cacheDir, "updates/study_prep_v5.apk.part").apply {
      parentFile?.mkdirs()
      writeBytes(ByteArray(19 * 1024 * 1024))
    }
    AppUpdateDownloadStore(context).save(
      SavedDownloadState(
        release = resumeRelease,
        expectedTotalBytes = 20L * 1024L * 1024L,
        bytesDownloaded = part.length(),
        status = SavedDownloadStatus.PAUSED,
      )
    )
    val tightSpaceManager = AppUpdateManager(
      context = context,
      httpClient = client,
      baseUrlProvider = { "https://example.supabase.co" },
      apiKeyProvider = { "sb_publishable_test" },
      availableBytesProvider = { 10L * 1024L * 1024L }, // Less than 1 MB remaining + 15 MB buffer
    )
    val noSpaceResult = tightSpaceManager.downloadAndVerifyApkWithMetrics(
      release = resumeRelease,
      accessToken = "jwt",
      installedVersionCode = 4,
      onMetrics = {},
      onVerifying = {},
    )
    assertTrue(noSpaceResult.isFailure)
    assertTrue(noSpaceResult.exceptionOrNull() is AppUpdateManager.StorageSpaceException)
  }

  @Test
  fun cancelRequestedPreventsStalePausedStateOnIoException() = runTest {
    val payload = buildPayload(64 * 1024)
    val release = makeRelease(payload)
    val store = AppUpdateDownloadStore(context)
    lateinit var manager: AppUpdateManager

    val client = OkHttpClient.Builder()
      .addInterceptor { chain ->
        manager.cancelDownload(release)
        throw IOException("Canceled")
      }
      .build()

    manager = AppUpdateManager(
      context = context,
      httpClient = client,
      baseUrlProvider = { "https://example.supabase.co" },
      apiKeyProvider = { "sb_publishable_test" },
      availableBytesProvider = { 200L * 1024L * 1024L },
      downloadStore = store,
    )

    var threwCancellation = false
    try {
      manager.downloadAndVerifyApkWithMetrics(
        release = release,
        accessToken = "jwt",
        installedVersionCode = 4,
        onMetrics = {},
        onVerifying = {},
      )
    } catch (_: CancellationException) {
      threwCancellation = true
    }

    assertTrue(threwCancellation)
    assertNull(store.load())
    assertEquals(0, manager.updatesDir.listFiles()?.size ?: 0)
  }
}

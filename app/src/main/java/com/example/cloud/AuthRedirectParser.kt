package com.example.cloud

import java.net.URI
import java.net.URLDecoder
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Locale

data class PkcePair(
  val codeVerifier: String,
  val codeChallenge: String,
)

/**
 * Pure-JVM, API 24-safe parser & PKCE helper for Supabase Auth redirect links.
 * Strictly allowlists deep-link schemes and deployed HTTPS hosts to block untrusted
 * redirects and localhost links.
 */
object AuthRedirectParser {
  private const val BASE64_URL_ALPHABET =
    "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_"

  private val EMAIL_REGEX = Regex("^[A-Za-z0-9._%+\\-]+@[A-Za-z0-9.\\-]+\\.[A-Za-z]{2,}$")

  fun isValidEmail(email: String): Boolean = EMAIL_REGEX.matches(email.trim())

  fun normalizeEmail(email: String): String = email.trim().lowercase(Locale.US)

  fun validateNewPassword(newPassword: String, confirmPassword: String): String? {
    return when {
      newPassword.isEmpty() -> "Enter a new password."
      newPassword.length < 6 -> "Password must be at least 6 characters."
      confirmPassword.isEmpty() -> "Confirm your new password."
      newPassword != confirmPassword -> "Passwords do not match."
      else -> null
    }
  }

  /**
   * Generates a 64-byte cryptographic PKCE verifier and its S256 challenge.
   */
  fun generatePkcePair(): PkcePair {
    val bytes = ByteArray(48)
    SecureRandom().nextBytes(bytes)
    val verifier = base64UrlEncodeNoPad(bytes)
    val digest = MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray(Charsets.US_ASCII))
    val challenge = base64UrlEncodeNoPad(digest)
    return PkcePair(codeVerifier = verifier, codeChallenge = challenge)
  }

  /**
   * Checks that an outgoing redirect URL is safe to send to Supabase Auth.
   * Blocks http://, localhost, 127.0.0.1, javascript:, and unknown custom schemes.
   */
  fun isSafeRedirectTarget(rawUrl: String): Boolean {
    val trimmed = rawUrl.trim()
    if (trimmed.isEmpty()) return false
    val uri = runCatching { URI(trimmed) }.getOrNull() ?: return false
    val scheme = uri.scheme?.lowercase(Locale.US) ?: return false
    val host = uri.host?.lowercase(Locale.US) ?: return false
    if (host == "localhost" || host == "127.0.0.1" || host == "0.0.0.0") return false
    return when (scheme) {
      "studyprep" -> host == "auth"
      "https" -> {
        val configuredHost = runCatching { URI(SupabaseConfig.webAppUrl).host?.lowercase(Locale.US) }.getOrNull()
        host in SupabaseConfig.allowedWebHosts || (configuredHost != null && host == configuredHost)
      }
      else -> false
    }
  }

  /**
   * Parses an incoming Android deep link OR a user-pasted recovery link into a typed payload.
   * Supports:
   * - Hash fragment implicit recovery (`#access_token=...&refresh_token=...&type=recovery`)
   * - Token hash links (`?token_hash=...&type=recovery`)
   * - PKCE auth code links (`?code=...`)
   * - Error links (`#error_code=otp_expired&error_description=...`)
   */
  fun parseRedirectUri(rawUri: String, allowPastedFallback: Boolean = false): AuthRedirectPayload? {
    val trimmed = rawUri.trim()
    if (trimmed.isEmpty()) return null
    val uri = runCatching { URI(trimmed) }.getOrNull() ?: return null

    if (!allowPastedFallback && !isSafeRedirectTarget(trimmed)) {
      val host = uri.host?.lowercase(Locale.US).orEmpty()
      if (host == "localhost" || host == "127.0.0.1") {
        return AuthRedirectPayload.Error(
          code = "localhost_redirect",
          message = "This recovery link points to localhost. Update Site URL and Redirect URLs in Supabase Auth settings, then request a new link.",
        )
      }
      return null
    }

    // Never accept untrusted localhost/javascript schemes even in pasted text unless extracting token from a valid Supabase redirect
    val scheme = uri.scheme?.lowercase(Locale.US).orEmpty()
    if (scheme != "studyprep" && scheme != "https" && !(allowPastedFallback && scheme == "http")) {
      return AuthRedirectPayload.Error(
        code = "invalid_scheme",
        message = "Unsupported recovery link format.",
      )
    }

    val params = linkedMapOf<String, String>()
    uri.rawQuery?.let { parseKeyValuePairs(it, params) }
    uri.rawFragment?.let { parseKeyValuePairs(it, params) }

    val errorCode = params["error_code"].orEmpty()
    val errorDesc = params["error_description"] ?: params["error"].orEmpty()
    if (errorCode.isNotEmpty() || errorDesc.isNotEmpty()) {
      val friendly = when {
        errorCode.contains("expired", ignoreCase = true) || errorDesc.contains("expired", ignoreCase = true) ->
          "This reset link has expired. Please request a new password reset email."
        else -> errorDesc.ifBlank { "Password reset link is invalid." }
      }
      return AuthRedirectPayload.Error(message = friendly, code = errorCode)
    }

    val type = params["type"]?.lowercase(Locale.US).orEmpty()
    val accessToken = params["access_token"].orEmpty()
    val refreshToken = params["refresh_token"].orEmpty()
    val expiresIn = params["expires_in"]?.toLongOrNull() ?: 3600L
    val tokenHash = params["token_hash"].orEmpty()
    val code = params["code"].orEmpty()
    val path = uri.path?.lowercase(Locale.US).orEmpty()

    if (accessToken.isNotBlank()) {
      return if (type == "recovery" || path.contains("reset")) {
        AuthRedirectPayload.RecoverySession(
          accessToken = accessToken,
          refreshToken = refreshToken,
          expiresInSeconds = expiresIn,
        )
      } else {
        AuthRedirectPayload.EmailConfirmed(
          accessToken = accessToken,
          refreshToken = refreshToken.ifBlank { null },
        )
      }
    }

    if (tokenHash.isNotBlank()) {
      return if (type == "recovery" || path.contains("reset")) {
        AuthRedirectPayload.RecoveryTokenHash(
          tokenHash = tokenHash,
          email = params["email"].orEmpty(),
        )
      } else {
        AuthRedirectPayload.EmailConfirmed(tokenHash = tokenHash)
      }
    }

    if (code.isNotBlank()) {
      return AuthRedirectPayload.RecoveryPkceCode(code = code)
    }

    return null
  }

  private fun parseKeyValuePairs(raw: String, out: MutableMap<String, String>) {
    raw.split('&').forEach { part ->
      if (part.isBlank()) return@forEach
      val idx = part.indexOf('=')
      val key = if (idx >= 0) part.substring(0, idx) else part
      val value = if (idx >= 0) part.substring(idx + 1) else ""
      val decodedKey = decodeComponent(key)
      val decodedValue = decodeComponent(value)
      if (decodedKey.isNotEmpty() && decodedKey !in out) {
        out[decodedKey] = decodedValue
      }
    }
  }

  private fun decodeComponent(raw: String): String {
    return try {
      URLDecoder.decode(raw, "UTF-8")
    } catch (_: Exception) {
      raw
    }
  }

  /**
   * API 24-safe RFC 4648 base64url encoder without padding.
   */
  internal fun base64UrlEncodeNoPad(data: ByteArray): String {
    val sb = StringBuilder((data.size * 4 + 2) / 3)
    var i = 0
    while (i < data.size) {
      val b0 = data[i].toInt() and 0xFF
      val hasB1 = i + 1 < data.size
      val hasB2 = i + 2 < data.size
      val b1 = if (hasB1) data[i + 1].toInt() and 0xFF else 0
      val b2 = if (hasB2) data[i + 2].toInt() and 0xFF else 0

      sb.append(BASE64_URL_ALPHABET[b0 ushr 2])
      sb.append(BASE64_URL_ALPHABET[((b0 and 0x03) shl 4) or (b1 ushr 4)])
      if (hasB1) {
        sb.append(BASE64_URL_ALPHABET[((b1 and 0x0F) shl 2) or (b2 ushr 6)])
      }
      if (hasB2) {
        sb.append(BASE64_URL_ALPHABET[b2 and 0x3F])
      }
      i += 3
    }
    return sb.toString()
  }
}

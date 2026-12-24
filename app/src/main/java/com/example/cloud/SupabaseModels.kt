package com.example.cloud

import com.example.BuildConfig

object SupabaseConfig {
  const val DEFAULT_ANDROID_RECOVERY_REDIRECT = "studyprep://auth/reset-password"
  const val DEFAULT_WEB_SHARED_URL = "https://ais-pre-lzwwnwf5f4ah2razed5xfr-907793319153.asia-northeast1.run.app"
  const val DEFAULT_WEB_DEV_URL = "https://ais-dev-lzwwnwf5f4ah2razed5xfr-907793319153.asia-northeast1.run.app"

  val allowedWebHosts: Set<String> = setOf(
    "ais-pre-lzwwnwf5f4ah2razed5xfr-907793319153.asia-northeast1.run.app",
    "ais-dev-lzwwnwf5f4ah2razed5xfr-907793319153.asia-northeast1.run.app",
  )

  val url: String
    get() = BuildConfig.SUPABASE_URL.trim().trimEnd('/')

  val publishableKey: String
    get() = BuildConfig.SUPABASE_PUBLISHABLE_KEY.trim()

  val webAppUrl: String
    get() {
      val configured = BuildConfig.SUPABASE_WEB_APP_URL.trim().trimEnd('/')
      return if (isSafeHttpsUrl(configured) && !isLocalhostUrl(configured)) {
        configured
      } else {
        DEFAULT_WEB_SHARED_URL
      }
    }

  val webRecoveryRedirectUrl: String
    get() = "$webAppUrl/reset-password"

  /**
   * Safe redirect target sent to Supabase Auth on Android. Never returns localhost or http://.
   */
  val recoveryRedirectUrl: String
    get() {
      val configured = BuildConfig.SUPABASE_AUTH_REDIRECT_URL.trim()
      return when {
        configured.startsWith("studyprep://auth/") && !isLocalhostUrl(configured) -> configured
        isSafeHttpsUrl(configured) && !isLocalhostUrl(configured) -> configured
        else -> DEFAULT_ANDROID_RECOVERY_REDIRECT
      }
    }

  val isConfigured: Boolean
    get() = url.startsWith("https://") &&
      publishableKey.isNotEmpty() &&
      publishableKey != "YOUR_SUPABASE_PUBLISHABLE_KEY" &&
      !publishableKey.contains("service_role", ignoreCase = true)

  private fun isSafeHttpsUrl(raw: String): Boolean = raw.startsWith("https://") && raw.length > 10

  private fun isLocalhostUrl(raw: String): Boolean {
    val lower = raw.lowercase()
    return lower.contains("localhost") || lower.contains("127.0.0.1") || lower.contains("0.0.0.0")
  }
}

enum class UserRole(val dbValue: String) {
  ADMIN("admin"),
  TEACHER("teacher");

  companion object {
    fun fromDb(raw: String?): UserRole =
      if (raw?.trim()?.lowercase() == "admin") ADMIN else TEACHER
  }
}

data class UserSession(
  val userId: String,
  val email: String,
  val fullName: String,
  val role: UserRole,
  val isActive: Boolean,
  val accessToken: String,
  val refreshToken: String,
  val expiresAtEpochSeconds: Long,
) {
  val isExpired: Boolean
    get() = System.currentTimeMillis() / 1000L >= (expiresAtEpochSeconds - 60L)
}

sealed interface SignUpResult {
  data class SignedIn(val session: UserSession) : SignUpResult
  data class EmailConfirmationRequired(val email: String) : SignUpResult
  data class AlreadyRegistered(val email: String) : SignUpResult
}

sealed interface AuthRedirectPayload {
  data class RecoverySession(
    val accessToken: String,
    val refreshToken: String,
    val expiresInSeconds: Long,
  ) : AuthRedirectPayload

  data class RecoveryTokenHash(
    val tokenHash: String,
    val email: String = "",
  ) : AuthRedirectPayload

  data class RecoveryPkceCode(
    val code: String,
  ) : AuthRedirectPayload

  data class EmailConfirmed(
    val accessToken: String? = null,
    val refreshToken: String? = null,
    val tokenHash: String? = null,
  ) : AuthRedirectPayload

  data class Error(
    val message: String,
    val code: String = "",
  ) : AuthRedirectPayload
}

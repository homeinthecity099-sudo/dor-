package com.example.cloud

import com.example.BuildConfig

object SupabaseConfig {
  val url: String
    get() = BuildConfig.SUPABASE_URL.trim().trimEnd('/')

  val publishableKey: String
    get() = BuildConfig.SUPABASE_PUBLISHABLE_KEY.trim()

  val isConfigured: Boolean
    get() = url.startsWith("https://") &&
      publishableKey.isNotEmpty() &&
      publishableKey != "YOUR_SUPABASE_PUBLISHABLE_KEY" &&
      !publishableKey.contains("service_role", ignoreCase = true)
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

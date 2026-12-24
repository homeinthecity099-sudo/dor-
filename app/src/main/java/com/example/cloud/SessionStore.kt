package com.example.cloud

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Persists the signed-in Supabase session inside app-private storage (MODE_PRIVATE,
 * excluded from cloud backups). Never logs tokens or passwords.
 */
class SessionStore(context: Context) {
  private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

  private val _session = MutableStateFlow(readFromPrefs())
  val session: StateFlow<UserSession?> = _session.asStateFlow()

  fun getCurrent(): UserSession? = _session.value

  fun save(session: UserSession) {
    prefs.edit()
      .putString(KEY_USER_ID, session.userId)
      .putString(KEY_EMAIL, session.email)
      .putString(KEY_FULL_NAME, session.fullName)
      .putString(KEY_ROLE, session.role.dbValue)
      .putBoolean(KEY_ACTIVE, session.isActive)
      .putString(KEY_ACCESS_TOKEN, session.accessToken)
      .putString(KEY_REFRESH_TOKEN, session.refreshToken)
      .putLong(KEY_EXPIRES_AT, session.expiresAtEpochSeconds)
      .apply()
    _session.value = session
  }

  fun updateProfile(fullName: String, role: UserRole, isActive: Boolean) {
    val cur = _session.value ?: return
    save(cur.copy(fullName = fullName, role = role, isActive = isActive))
  }

  fun clear() {
    prefs.edit().clear().apply()
    _session.value = null
  }

  fun savePkceRecoveryState(verifier: String, email: String) {
    prefs.edit()
      .putString(KEY_PKCE_VERIFIER, verifier)
      .putString(KEY_RECOVERY_EMAIL, email)
      .apply()
  }

  fun getPkceVerifier(): String? = prefs.getString(KEY_PKCE_VERIFIER, null)?.takeIf { it.isNotBlank() }

  fun getPendingRecoveryEmail(): String = prefs.getString(KEY_RECOVERY_EMAIL, "").orEmpty()

  fun clearPkceRecoveryState() {
    prefs.edit()
      .remove(KEY_PKCE_VERIFIER)
      .remove(KEY_RECOVERY_EMAIL)
      .apply()
  }

  private fun readFromPrefs(): UserSession? {
    val uid = prefs.getString(KEY_USER_ID, null) ?: return null
    val token = prefs.getString(KEY_ACCESS_TOKEN, null) ?: return null
    val refresh = prefs.getString(KEY_REFRESH_TOKEN, null) ?: return null
    return UserSession(
      userId = uid,
      email = prefs.getString(KEY_EMAIL, "").orEmpty(),
      fullName = prefs.getString(KEY_FULL_NAME, "").orEmpty(),
      role = UserRole.fromDb(prefs.getString(KEY_ROLE, "teacher")),
      isActive = prefs.getBoolean(KEY_ACTIVE, false),
      accessToken = token,
      refreshToken = refresh,
      expiresAtEpochSeconds = prefs.getLong(KEY_EXPIRES_AT, 0L),
    )
  }

  companion object {
    private const val PREFS_NAME = "study_prep_supabase_session"
    private const val KEY_USER_ID = "user_id"
    private const val KEY_EMAIL = "email"
    private const val KEY_FULL_NAME = "full_name"
    private const val KEY_ROLE = "role"
    private const val KEY_ACTIVE = "is_active"
    private const val KEY_ACCESS_TOKEN = "access_token"
    private const val KEY_REFRESH_TOKEN = "refresh_token"
    private const val KEY_EXPIRES_AT = "expires_at"
    private const val KEY_PKCE_VERIFIER = "pkce_recovery_verifier"
    private const val KEY_RECOVERY_EMAIL = "pkce_recovery_email"
  }
}

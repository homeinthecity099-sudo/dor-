package com.example.cloud

import com.example.data.AttendanceEntity
import com.example.data.CachedAssignmentEntity
import com.example.data.CachedProfileEntity
import com.example.data.CachedRoomEntity
import com.example.data.CachedServerAuditEntity
import com.example.data.StudentEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.TimeUnit

data class RemoteAttendanceRow(
  val id: String,
  val studentRemoteId: String,
  val date: String,
  val shift: Int,
  val period: Int,
  val status: String,
  val lateMinutes: Int,
  val reason: String,
  val notes: String,
  val recordedById: String,
  val recordedByName: String,
  val clientUpdatedAtMillis: Long,
  val isFinalized: Boolean = false,
  val finalizedAtMillis: Long = 0L,
  val finalizedById: String = "",
  val finalizedByName: String = "",
  val recordedAtLocalMillis: Long = 0L,
  val serverSyncedAtMillis: Long = 0L,
)

data class DeleteAttendanceResult(
  val deleted: Boolean,
  val conflict: Boolean,
  val winner: RemoteAttendanceRow? = null,
)

data class RemoteAdminOverviewRow(
  val studentRemoteId: String,
  val studentCode: String,
  val studentName: String,
  val gradeClass: String,
  val groupName: String,
  val room: String,
  val date: String,
  val shift: Int,
  val period: Int,
  val status: String,
  val lateMinutes: Int,
  val reason: String,
  val notes: String,
  val recordedById: String,
  val teacherName: String,
  val updatedAtMillis: Long,
)

/**
 * Lightweight HTTPS REST client for Supabase Auth (GoTrue) & PostgreSQL (PostgREST).
 * Uses ONLY the publishable key + signed-in user JWT. Never embeds DB password or service_role key.
 */
class SupabaseClient(
  private val httpClient: OkHttpClient = OkHttpClient.Builder()
    .connectTimeout(15, TimeUnit.SECONDS)
    .readTimeout(25, TimeUnit.SECONDS)
    .writeTimeout(25, TimeUnit.SECONDS)
    .build(),
  private val baseUrlProvider: () -> String = { SupabaseConfig.url },
  private val apiKeyProvider: () -> String = {
    check(SupabaseConfig.isConfigured) {
      "Supabase publishable key is not configured yet. Add SUPABASE_PUBLISHABLE_KEY in AI Studio Secrets."
    }
    SupabaseConfig.publishableKey
  },
) {
  private val jsonMedia = "application/json; charset=utf-8".toMediaType()

  internal fun baseUrl(): String {
    val u = baseUrlProvider().trim().trimEnd('/')
    check(u.startsWith("https://")) { "Supabase URL must use HTTPS." }
    return u
  }

  internal fun key(): String = apiKeyProvider()

  internal fun jsonMediaType() = jsonMedia

  internal fun execObj(request: Request): JSONObject = executeJsonObject(request)
  internal fun execArr(request: Request): JSONArray = executeJsonArray(request)

  suspend fun signIn(email: String, password: String): Result<UserSession> = withContext(Dispatchers.IO) {
    runCatching {
      val cleanEmail = AuthRedirectParser.normalizeEmail(email)
      require(AuthRedirectParser.isValidEmail(cleanEmail)) { "Enter a valid email address." }
      require(password.isNotEmpty()) { "Enter your password." }

      val payload = JSONObject()
        .put("email", cleanEmail)
        .put("password", password)
      val req = Request.Builder()
        .url("${baseUrl()}/auth/v1/token?grant_type=password")
        .header("apikey", key())
        .header("Content-Type", "application/json")
        .post(payload.toString().toRequestBody(jsonMedia))
        .build()
      val json = executeJsonObject(req)
      val partial = parseAuthSession(json, fallbackEmail = cleanEmail)
      val profile = fetchOwnProfileInternal(partial.accessToken, partial.userId)
      partial.copy(
        fullName = profile?.fullName?.ifBlank { partial.fullName } ?: partial.fullName,
        role = profile?.role ?: UserRole.TEACHER,
        isActive = profile?.isActive ?: false,
      )
    }
  }

  /**
   * Registers a new teacher account through Supabase Auth so passwords are securely
   * hashed in auth.users. Never sends a role field — database trigger always assigns
   * 'teacher' with is_active = false (Admin approval required).
   */
  suspend fun signUpTeacher(
    email: String,
    password: String,
    fullName: String,
    redirectTo: String = SupabaseConfig.recoveryRedirectUrl,
  ): Result<SignUpResult> = withContext(Dispatchers.IO) {
    runCatching {
      val cleanEmail = AuthRedirectParser.normalizeEmail(email)
      val cleanName = fullName.trim()
      require(cleanName.isNotEmpty()) { "Enter your full name." }
      require(AuthRedirectParser.isValidEmail(cleanEmail)) { "Enter a valid email address." }
      require(password.length >= 6) { "Password must be at least 6 characters." }
      val safeRedirect = if (AuthRedirectParser.isSafeRedirectTarget(redirectTo)) {
        redirectTo
      } else {
        SupabaseConfig.DEFAULT_ANDROID_RECOVERY_REDIRECT
      }

      val payload = JSONObject()
        .put("email", cleanEmail)
        .put("password", password)
        .put("data", JSONObject().put("full_name", cleanName))
      val req = Request.Builder()
        .url("${baseUrl()}/auth/v1/signup?redirect_to=${enc(safeRedirect)}")
        .header("apikey", key())
        .header("Content-Type", "application/json")
        .post(payload.toString().toRequestBody(jsonMedia))
        .build()
      val json = executeJsonObject(req)

      // When email confirmation is enabled and the email already exists, Supabase
      // returns HTTP 200 with an empty `identities` array and no access_token.
      val hasAccessToken = json.has("access_token") && !json.isNull("access_token")
      val userObj = json.optJSONObject("user") ?: json
      val identities = userObj.optJSONArray("identities")
      if (!hasAccessToken && identities != null && identities.length() == 0) {
        SignUpResult.AlreadyRegistered(cleanEmail)
      } else if (!hasAccessToken) {
        SignUpResult.EmailConfirmationRequired(cleanEmail)
      } else {
        val partial = parseAuthSession(json, fallbackEmail = cleanEmail, fallbackName = cleanName)
        val profile = runCatching { fetchOwnProfileInternal(partial.accessToken, partial.userId) }.getOrNull()
        SignUpResult.SignedIn(
          partial.copy(
            fullName = profile?.fullName?.ifBlank { partial.fullName } ?: partial.fullName,
            role = profile?.role ?: UserRole.TEACHER,
            isActive = profile?.isActive ?: false,
          )
        )
      }
    }
  }

  /**
   * Sends a Supabase password recovery email with an explicit, validated non-localhost
   * redirect_to URL and optional S256 PKCE code challenge.
   */
  suspend fun sendPasswordResetEmail(
    email: String,
    redirectTo: String = SupabaseConfig.recoveryRedirectUrl,
    codeChallenge: String? = null,
  ): Result<Unit> = withContext(Dispatchers.IO) {
    runCatching {
      val cleanEmail = AuthRedirectParser.normalizeEmail(email)
      require(AuthRedirectParser.isValidEmail(cleanEmail)) { "Enter a valid email address." }
      val safeRedirect = if (AuthRedirectParser.isSafeRedirectTarget(redirectTo)) {
        redirectTo
      } else {
        SupabaseConfig.DEFAULT_ANDROID_RECOVERY_REDIRECT
      }
      val payload = JSONObject().put("email", cleanEmail)
      if (!codeChallenge.isNullOrBlank()) {
        payload.put("code_challenge", codeChallenge)
        payload.put("code_challenge_method", "s256")
      }
      val req = Request.Builder()
        .url("${baseUrl()}/auth/v1/recover?redirect_to=${enc(safeRedirect)}")
        .header("apikey", key())
        .header("Content-Type", "application/json")
        .post(payload.toString().toRequestBody(jsonMedia))
        .build()
      executeOk(req)
    }
  }

  /**
   * Verifies a recovery token_hash link OR email + 6-8 digit OTP recovery code.
   * Returns a short-lived UserSession whose accessToken can call PUT /auth/v1/user.
   */
  suspend fun verifyRecoveryOtp(
    email: String = "",
    token: String = "",
    tokenHash: String = "",
  ): Result<UserSession> = withContext(Dispatchers.IO) {
    runCatching {
      val payload = JSONObject().put("type", "recovery")
      if (tokenHash.isNotBlank()) {
        payload.put("token_hash", tokenHash.trim())
      } else {
        val cleanEmail = AuthRedirectParser.normalizeEmail(email)
        require(AuthRedirectParser.isValidEmail(cleanEmail)) { "Enter a valid email address." }
        require(token.trim().isNotEmpty()) { "Enter the recovery code from your email." }
        payload.put("email", cleanEmail)
        payload.put("token", token.trim())
      }
      val req = Request.Builder()
        .url("${baseUrl()}/auth/v1/verify")
        .header("apikey", key())
        .header("Content-Type", "application/json")
        .post(payload.toString().toRequestBody(jsonMedia))
        .build()
      val json = executeJsonObject(req)
      val partial = parseAuthSession(json, fallbackEmail = AuthRedirectParser.normalizeEmail(email))
      val profile = runCatching { fetchOwnProfileInternal(partial.accessToken, partial.userId) }.getOrNull()
      partial.copy(
        fullName = profile?.fullName?.ifBlank { partial.fullName } ?: partial.fullName,
        role = profile?.role ?: UserRole.TEACHER,
        isActive = profile?.isActive ?: false,
      )
    }
  }

  /**
   * Exchanges a PKCE authorization code returned in a recovery redirect URL.
   */
  suspend fun exchangePkceCode(
    authCode: String,
    codeVerifier: String,
  ): Result<UserSession> = withContext(Dispatchers.IO) {
    runCatching {
      require(authCode.isNotBlank()) { "Missing recovery code." }
      require(codeVerifier.isNotBlank()) {
        "Recovery session was started on another device or expired. Request a new reset email from this app, or paste the 6-digit code."
      }
      val payload = JSONObject()
        .put("auth_code", authCode.trim())
        .put("code_verifier", codeVerifier.trim())
      val req = Request.Builder()
        .url("${baseUrl()}/auth/v1/token?grant_type=pkce")
        .header("apikey", key())
        .header("Content-Type", "application/json")
        .post(payload.toString().toRequestBody(jsonMedia))
        .build()
      val json = executeJsonObject(req)
      val partial = parseAuthSession(json, fallbackEmail = "")
      val profile = runCatching { fetchOwnProfileInternal(partial.accessToken, partial.userId) }.getOrNull()
      partial.copy(
        fullName = profile?.fullName?.ifBlank { partial.fullName } ?: partial.fullName,
        role = profile?.role ?: UserRole.TEACHER,
        isActive = profile?.isActive ?: false,
      )
    }
  }

  /**
   * Updates the authenticated user's password via Supabase Auth (PUT /auth/v1/user).
   * Works for both password-recovery sessions and signed-in users changing their password.
   */
  suspend fun updatePassword(
    accessToken: String,
    newPassword: String,
  ): Result<Unit> = withContext(Dispatchers.IO) {
    runCatching {
      require(accessToken.isNotBlank()) { "Open a valid password reset link first." }
      require(newPassword.length >= 6) { "Password must be at least 6 characters." }
      val payload = JSONObject().put("password", newPassword)
      val req = Request.Builder()
        .url("${baseUrl()}/auth/v1/user")
        .header("apikey", key())
        .header("Authorization", "Bearer $accessToken")
        .header("Content-Type", "application/json")
        .put(payload.toString().toRequestBody(jsonMedia))
        .build()
      executeOk(req)
    }
  }

  suspend fun refreshSession(refreshToken: String, current: UserSession): Result<UserSession> =
    withContext(Dispatchers.IO) {
      runCatching {
        val payload = JSONObject().put("refresh_token", refreshToken)
        val req = Request.Builder()
          .url("${baseUrl()}/auth/v1/token?grant_type=refresh_token")
          .header("apikey", key())
          .header("Content-Type", "application/json")
          .post(payload.toString().toRequestBody(jsonMedia))
          .build()
        val json = executeJsonObject(req)
        val refreshed = parseAuthSession(json, fallbackEmail = current.email, fallbackName = current.fullName)
        val profile = fetchOwnProfileInternal(refreshed.accessToken, refreshed.userId)
        refreshed.copy(
          fullName = profile?.fullName?.ifBlank { current.fullName } ?: current.fullName,
          role = profile?.role ?: current.role,
          isActive = profile?.isActive ?: current.isActive,
        )
      }
    }

  suspend fun signOut(accessToken: String): Result<Unit> = withContext(Dispatchers.IO) {
    runCatching {
      val req = Request.Builder()
        .url("${baseUrl()}/auth/v1/logout")
        .header("apikey", key())
        .header("Authorization", "Bearer $accessToken")
        .post("{}".toRequestBody(jsonMedia))
        .build()
      httpClient.newCall(req).execute().use { /* ignore status on logout */ }
    }
  }

  suspend fun fetchOwnProfile(accessToken: String, userId: String): Result<CachedProfileEntity?> =
    withContext(Dispatchers.IO) {
      runCatching {
        fetchOwnProfileInternal(accessToken, userId)?.let {
          CachedProfileEntity(it.id, it.email, it.fullName, it.role.dbValue, it.isActive)
        }
      }
    }

  private fun fetchOwnProfileInternal(accessToken: String, userId: String): ProfileDto? {
    val encodedId = enc(userId)
    val req = Request.Builder()
      .url("${baseUrl()}/rest/v1/profiles?id=eq.$encodedId&select=id,email,full_name,role,is_active&limit=1")
      .header("apikey", key())
      .header("Authorization", "Bearer $accessToken")
      .get()
      .build()
    val arr = executeJsonArray(req)
    val obj = arr.optJSONObject(0) ?: return null
    return ProfileDto(
      id = obj.optString("id"),
      email = obj.optString("email"),
      fullName = obj.optString("full_name"),
      role = UserRole.fromDb(obj.optString("role")),
      isActive = obj.optBoolean("is_active", false),
    )
  }

  suspend fun fetchAllProfiles(accessToken: String): Result<List<CachedProfileEntity>> =
    withContext(Dispatchers.IO) {
      runCatching {
        val req = Request.Builder()
          .url("${baseUrl()}/rest/v1/profiles?select=id,email,full_name,role,is_active&order=role.asc,full_name.asc")
          .header("apikey", key())
          .header("Authorization", "Bearer $accessToken")
          .get()
          .build()
        val arr = executeJsonArray(req)
        (0 until arr.length()).mapNotNull { i ->
          val o = arr.optJSONObject(i) ?: return@mapNotNull null
          CachedProfileEntity(
            id = o.optString("id"),
            email = o.optString("email"),
            fullName = o.optString("full_name"),
            role = o.optString("role", "teacher"),
            isActive = o.optBoolean("is_active", false),
          )
        }
      }
    }

  suspend fun updateUserRoleOrActive(
    accessToken: String,
    profileId: String,
    role: UserRole,
    isActive: Boolean,
  ): Result<Unit> = withContext(Dispatchers.IO) {
    runCatching {
      val payload = JSONObject()
        .put("role", role.dbValue)
        .put("is_active", isActive)
      val req = Request.Builder()
        .url("${baseUrl()}/rest/v1/profiles?id=eq.${enc(profileId)}")
        .header("apikey", key())
        .header("Authorization", "Bearer $accessToken")
        .header("Content-Type", "application/json")
        .patch(payload.toString().toRequestBody(jsonMedia))
        .build()
      executeOk(req)
    }
  }

  suspend fun fetchRooms(accessToken: String): Result<List<CachedRoomEntity>> = withContext(Dispatchers.IO) {
    runCatching {
      val req = Request.Builder()
        .url("${baseUrl()}/rest/v1/rooms?select=id,room_number,floor,capacity,notes&order=room_number.asc")
        .header("apikey", key())
        .header("Authorization", "Bearer $accessToken")
        .get()
        .build()
      val arr = executeJsonArray(req)
      (0 until arr.length()).mapNotNull { i ->
        val o = arr.optJSONObject(i) ?: return@mapNotNull null
        CachedRoomEntity(
          id = o.optString("id"),
          roomNumber = o.optString("room_number"),
          floor = o.optString("floor"),
          capacity = o.optInt("capacity", 4),
          notes = o.optString("notes"),
        )
      }
    }
  }

  suspend fun upsertRoom(
    accessToken: String,
    roomNumber: String,
    floor: String,
    capacity: Int,
    notes: String,
  ): Result<CachedRoomEntity> = withContext(Dispatchers.IO) {
    runCatching {
      val payload = JSONObject()
        .put("room_number", roomNumber.trim())
        .put("floor", floor.trim())
        .put("capacity", capacity.coerceAtLeast(0))
        .put("notes", notes.trim())
      val req = Request.Builder()
        .url("${baseUrl()}/rest/v1/rooms?on_conflict=room_number")
        .header("apikey", key())
        .header("Authorization", "Bearer $accessToken")
        .header("Prefer", "resolution=merge-duplicates,return=representation")
        .header("Content-Type", "application/json")
        .post(payload.toString().toRequestBody(jsonMedia))
        .build()
      val arr = executeJsonArray(req)
      val o = arr.getJSONObject(0)
      CachedRoomEntity(
        id = o.optString("id"),
        roomNumber = o.optString("room_number"),
        floor = o.optString("floor"),
        capacity = o.optInt("capacity", 4),
        notes = o.optString("notes"),
      )
    }
  }

  suspend fun deleteRoom(accessToken: String, roomId: String): Result<Unit> = withContext(Dispatchers.IO) {
    runCatching {
      val req = Request.Builder()
        .url("${baseUrl()}/rest/v1/rooms?id=eq.${enc(roomId)}")
        .header("apikey", key())
        .header("Authorization", "Bearer $accessToken")
        .delete()
        .build()
      executeOk(req)
    }
  }

  suspend fun fetchAssignments(accessToken: String): Result<List<CachedAssignmentEntity>> =
    withContext(Dispatchers.IO) {
      runCatching {
        val req = Request.Builder()
          .url("${baseUrl()}/rest/v1/teacher_assignments?select=id,teacher_id,student_id,group_name,grade_class,room")
          .header("apikey", key())
          .header("Authorization", "Bearer $accessToken")
          .get()
          .build()
        val arr = executeJsonArray(req)
        (0 until arr.length()).mapNotNull { i ->
          val o = arr.optJSONObject(i) ?: return@mapNotNull null
          CachedAssignmentEntity(
            id = o.optString("id"),
            teacherId = o.optString("teacher_id"),
            studentRemoteId = if (o.isNull("student_id")) null else o.optString("student_id").takeIf(String::isNotBlank),
            groupName = o.optString("group_name"),
            gradeClass = o.optString("grade_class"),
            room = o.optString("room"),
          )
        }
      }
    }

  suspend fun createAssignment(
    accessToken: String,
    teacherId: String,
    studentRemoteId: String?,
    gradeClass: String,
    groupName: String,
    room: String,
  ): Result<CachedAssignmentEntity> = withContext(Dispatchers.IO) {
    runCatching {
      val payload = JSONObject()
        .put("teacher_id", teacherId)
        .put("grade_class", gradeClass.trim())
        .put("group_name", groupName.trim())
        .put("room", room.trim())
      if (!studentRemoteId.isNullOrBlank()) {
        payload.put("student_id", studentRemoteId)
      }
      val req = Request.Builder()
        .url("${baseUrl()}/rest/v1/teacher_assignments")
        .header("apikey", key())
        .header("Authorization", "Bearer $accessToken")
        .header("Prefer", "return=representation")
        .header("Content-Type", "application/json")
        .post(payload.toString().toRequestBody(jsonMedia))
        .build()
      val o = executeJsonArray(req).getJSONObject(0)
      CachedAssignmentEntity(
        id = o.optString("id"),
        teacherId = o.optString("teacher_id"),
        studentRemoteId = if (o.isNull("student_id")) null else o.optString("student_id").takeIf(String::isNotBlank),
        groupName = o.optString("group_name"),
        gradeClass = o.optString("grade_class"),
        room = o.optString("room"),
      )
    }
  }

  suspend fun deleteAssignment(accessToken: String, assignmentId: String): Result<Unit> =
    withContext(Dispatchers.IO) {
      runCatching {
        val req = Request.Builder()
          .url("${baseUrl()}/rest/v1/teacher_assignments?id=eq.${enc(assignmentId)}")
          .header("apikey", key())
          .header("Authorization", "Bearer $accessToken")
          .delete()
          .build()
        executeOk(req)
      }
    }

  suspend fun upsertStudent(accessToken: String, student: StudentEntity): Result<String> =
    withContext(Dispatchers.IO) {
      runCatching {
        val basePayload = JSONObject()
          .put("student_code", student.studentCode)
          .put("full_name", student.fullName)
          .put("grade_class", student.gradeClass)
          .put("group_name", student.groupName)
          .put("room", student.room)
          .put("date_added", student.dateAdded)
          .put("is_archived", student.isArchived)
          .put("notes", student.notes)
        val v4Payload = JSONObject(basePayload.toString())
          .put("father_name", student.fatherName)
          .put("father_phone", student.fatherPhone)
          .put("mother_name", student.motherName)
          .put("mother_phone", student.motherPhone)
          .put("emergency_contact_name", student.emergencyContactName)
          .put("emergency_contact_phone", student.emergencyContactPhone)
          .put("emergency_contact_relation", student.emergencyContactRelation)

        val arr = try {
          val req = Request.Builder()
            .url("${baseUrl()}/rest/v1/students?on_conflict=student_code")
            .header("apikey", key())
            .header("Authorization", "Bearer $accessToken")
            .header("Prefer", "resolution=merge-duplicates,return=representation")
            .header("Content-Type", "application/json")
            .post(v4Payload.toString().toRequestBody(jsonMedia))
            .build()
          executeJsonArray(req)
        } catch (e: Exception) {
          val msg = e.message.orEmpty()
          if (msg.contains("column", ignoreCase = true) || msg.contains("father_", ignoreCase = true)) {
            val req = Request.Builder()
              .url("${baseUrl()}/rest/v1/students?on_conflict=student_code")
              .header("apikey", key())
              .header("Authorization", "Bearer $accessToken")
              .header("Prefer", "resolution=merge-duplicates,return=representation")
              .header("Content-Type", "application/json")
              .post(basePayload.toString().toRequestBody(jsonMedia))
              .build()
            executeJsonArray(req)
          } else {
            throw e
          }
        }
        arr.getJSONObject(0).getString("id")
      }
    }

  suspend fun fetchStudents(accessToken: String): Result<List<StudentEntity>> = withContext(Dispatchers.IO) {
    runCatching {
      val v4Req = Request.Builder()
        .url(
          "${baseUrl()}/rest/v1/students?select=id,student_code,full_name,grade_class,group_name,room,date_added,is_archived,notes,updated_at,father_name,father_phone,mother_name,mother_phone,emergency_contact_name,emergency_contact_phone,emergency_contact_relation&order=full_name.asc"
        )
        .header("apikey", key())
        .header("Authorization", "Bearer $accessToken")
        .get()
        .build()
      val arr = try {
        executeJsonArray(v4Req)
      } catch (e: Exception) {
        val msg = e.message.orEmpty()
        if (msg.contains("column", ignoreCase = true) || msg.contains("father_", ignoreCase = true)) {
          val baseReq = Request.Builder()
            .url("${baseUrl()}/rest/v1/students?select=id,student_code,full_name,grade_class,group_name,room,date_added,is_archived,notes,updated_at&order=full_name.asc")
            .header("apikey", key())
            .header("Authorization", "Bearer $accessToken")
            .get()
            .build()
          executeJsonArray(baseReq)
        } else {
          throw e
        }
      }
      (0 until arr.length()).mapNotNull { i ->
        val o = arr.optJSONObject(i) ?: return@mapNotNull null
        StudentEntity(
          id = 0L,
          studentCode = o.optString("student_code"),
          fullName = o.optString("full_name"),
          gradeClass = o.optString("grade_class"),
          groupName = o.optString("group_name"),
          room = o.optString("room"),
          dateAdded = o.optString("date_added").take(10),
          isArchived = o.optBoolean("is_archived", false),
          notes = o.optString("notes"),
          updatedAt = parseIsoTimestamp(o.optString("updated_at")),
          remoteId = o.optString("id"),
          syncState = "SYNCED",
          fatherName = o.optString("father_name"),
          fatherPhone = o.optString("father_phone"),
          motherName = o.optString("mother_name"),
          motherPhone = o.optString("mother_phone"),
          emergencyContactName = o.optString("emergency_contact_name"),
          emergencyContactPhone = o.optString("emergency_contact_phone"),
          emergencyContactRelation = o.optString("emergency_contact_relation"),
        )
      }
    }
  }

  suspend fun upsertAttendanceViaRpc(
    accessToken: String,
    studentRemoteId: String,
    record: AttendanceEntity,
  ): Result<RemoteAttendanceRow> = withContext(Dispatchers.IO) {
    runCatching {
      val localTs = record.recordedAtLocal.takeIf { it > 0L } ?: record.updatedAt
      val v2Payload = JSONObject()
        .put("p_student_id", studentRemoteId)
        .put("p_date", record.date)
        .put("p_shift", record.shift)
        .put("p_period", record.period)
        .put("p_status", record.status)
        .put("p_late_minutes", record.lateMinutes.coerceAtLeast(0))
        .put("p_reason", record.reason)
        .put("p_notes", record.notes)
        .put("p_client_updated_at", formatIsoTimestamp(record.updatedAt))
        .put("p_is_finalized", record.isFinalized)
        .put("p_recorded_at_local", formatIsoTimestamp(localTs))
      val req = Request.Builder()
        .url("${baseUrl()}/rest/v1/rpc/upsert_attendance_record")
        .header("apikey", key())
        .header("Authorization", "Bearer $accessToken")
        .header("Content-Type", "application/json")
        .post(v2Payload.toString().toRequestBody(jsonMedia))
        .build()
      val o = try {
        executeJsonObject(req)
      } catch (e: Exception) {
        val msg = e.message.orEmpty()
        if (msg.contains("function", ignoreCase = true) || msg.contains("p_is_finalized", ignoreCase = true)) {
          // Graceful backward-compatibility fallback before supabase_upgrade_v2.sql is run
          val v1Payload = JSONObject()
            .put("p_student_id", studentRemoteId)
            .put("p_date", record.date)
            .put("p_shift", record.shift)
            .put("p_period", record.period)
            .put("p_status", record.status)
            .put("p_late_minutes", record.lateMinutes.coerceAtLeast(0))
            .put("p_reason", record.reason)
            .put("p_notes", record.notes)
            .put("p_client_updated_at", formatIsoTimestamp(record.updatedAt))
          executeJsonObject(
            Request.Builder()
              .url("${baseUrl()}/rest/v1/rpc/upsert_attendance_record")
              .header("apikey", key())
              .header("Authorization", "Bearer $accessToken")
              .header("Content-Type", "application/json")
              .post(v1Payload.toString().toRequestBody(jsonMedia))
              .build()
          )
        } else throw e
      }
      parseRemoteAttendance(o)
    }
  }

  suspend fun fetchAttendanceRecords(accessToken: String): Result<List<RemoteAttendanceRow>> =
    withContext(Dispatchers.IO) {
      runCatching {
        val v2Select = "id,student_id,date,shift,period,status,late_minutes,reason,notes,recorded_by,recorded_by_name,client_updated_at,updated_at,is_finalized,finalized_at,finalized_by,finalized_by_name,recorded_at_local,server_synced_at"
        val v1Select = "id,student_id,date,shift,period,status,late_minutes,reason,notes,recorded_by,recorded_by_name,client_updated_at,updated_at"
        val arr = try {
          executeJsonArray(
            Request.Builder()
              .url("${baseUrl()}/rest/v1/attendance_records?select=$v2Select&order=date.desc")
              .header("apikey", key())
              .header("Authorization", "Bearer $accessToken")
              .get()
              .build()
          )
        } catch (_: Exception) {
          executeJsonArray(
            Request.Builder()
              .url("${baseUrl()}/rest/v1/attendance_records?select=$v1Select&order=date.desc")
              .header("apikey", key())
              .header("Authorization", "Bearer $accessToken")
              .get()
              .build()
          )
        }
        (0 until arr.length()).mapNotNull { i ->
          val o = arr.optJSONObject(i) ?: return@mapNotNull null
          parseRemoteAttendance(o)
        }
      }
    }

  suspend fun deleteAttendanceViaRpc(
    accessToken: String,
    studentRemoteId: String,
    date: String,
    shift: Int,
    period: Int,
    clientUpdatedAtMillis: Long,
    reason: String,
  ): Result<DeleteAttendanceResult> = withContext(Dispatchers.IO) {
    runCatching {
      val payload = JSONObject()
        .put("p_student_id", studentRemoteId)
        .put("p_date", date)
        .put("p_shift", shift)
        .put("p_period", period)
        .put("p_client_updated_at", formatIsoTimestamp(clientUpdatedAtMillis))
        .put("p_reason", reason)
      val req = Request.Builder()
        .url("${baseUrl()}/rest/v1/rpc/delete_attendance_record")
        .header("apikey", key())
        .header("Authorization", "Bearer $accessToken")
        .header("Content-Type", "application/json")
        .post(payload.toString().toRequestBody(jsonMedia))
        .build()
      val o = executeJsonObject(req)
      val winnerObj = o.optJSONObject("winner")
      DeleteAttendanceResult(
        deleted = o.optBoolean("deleted", false),
        conflict = o.optBoolean("conflict", false),
        winner = winnerObj?.let(::parseRemoteAttendance),
      )
    }
  }

  suspend fun fetchAuditLogs(
    accessToken: String,
    limit: Int = 200,
  ): Result<List<CachedServerAuditEntity>> = withContext(Dispatchers.IO) {
    runCatching {
      val safeLimit = limit.coerceIn(1, 500)
      val v2Select = "id,event_time,date,shift,period,student_name,actor_name,action,previous_status,new_status,detail,record_type,recorded_values,synced_from_offline"
      val v1Select = "id,event_time,date,shift,period,student_name,actor_name,action,previous_status,new_status,detail"
      val arr = try {
        executeJsonArray(
          Request.Builder()
            .url("${baseUrl()}/rest/v1/audit_logs?select=$v2Select&order=event_time.desc&limit=$safeLimit")
            .header("apikey", key())
            .header("Authorization", "Bearer $accessToken")
            .get()
            .build()
        )
      } catch (_: Exception) {
        executeJsonArray(
          Request.Builder()
            .url("${baseUrl()}/rest/v1/audit_logs?select=$v1Select&order=event_time.desc&limit=$safeLimit")
            .header("apikey", key())
            .header("Authorization", "Bearer $accessToken")
            .get()
            .build()
        )
      }
      (0 until arr.length()).mapNotNull { i ->
        val o = arr.optJSONObject(i) ?: return@mapNotNull null
        CachedServerAuditEntity(
          id = o.optString("id"),
          eventTime = parseIsoTimestamp(o.optString("event_time")),
          date = o.optString("date").take(10),
          shift = o.optInt("shift", 0),
          period = o.optInt("period", 0),
          studentName = o.optString("student_name"),
          actorName = o.optString("actor_name"),
          action = o.optString("action"),
          previousStatus = o.optString("previous_status"),
          newStatus = o.optString("new_status"),
          detail = o.optString("detail"),
          recordType = o.optString("record_type"),
          recordedValues = o.optString("recorded_values"),
          syncedFromOffline = o.optBoolean("synced_from_offline", false),
        )
      }
    }
  }

  suspend fun fetchAdminDailyOverview(
    accessToken: String,
    date: String,
    shift: Int? = null,
    period: Int? = null,
  ): Result<List<RemoteAdminOverviewRow>> = withContext(Dispatchers.IO) {
    runCatching {
      val payload = JSONObject().put("p_date", date)
      if (shift != null) payload.put("p_shift", shift)
      if (period != null) payload.put("p_period", period)
      val req = Request.Builder()
        .url("${baseUrl()}/rest/v1/rpc/get_admin_daily_overview")
        .header("apikey", key())
        .header("Authorization", "Bearer $accessToken")
        .header("Content-Type", "application/json")
        .post(payload.toString().toRequestBody(jsonMedia))
        .build()
      val arr = executeJsonArray(req)
      (0 until arr.length()).mapNotNull { i ->
        val o = arr.optJSONObject(i) ?: return@mapNotNull null
        RemoteAdminOverviewRow(
          studentRemoteId = o.optString("student_id"),
          studentCode = o.optString("student_code"),
          studentName = o.optString("student_name"),
          gradeClass = o.optString("grade_class"),
          groupName = o.optString("group_name"),
          room = o.optString("room"),
          date = o.optString("date").take(10),
          shift = o.optInt("shift", 1),
          period = o.optInt("period", 1),
          status = o.optString("status", "UNMARKED"),
          lateMinutes = o.optInt("late_minutes", 0),
          reason = o.optString("reason"),
          notes = o.optString("notes"),
          recordedById = if (o.isNull("recorded_by")) "" else o.optString("recorded_by"),
          teacherName = o.optString("teacher_name"),
          updatedAtMillis = parseIsoTimestamp(o.optString("updated_at")),
        )
      }
    }
  }

  private fun parseRemoteAttendance(o: JSONObject): RemoteAttendanceRow = RemoteAttendanceRow(
    id = o.optString("id"),
    studentRemoteId = o.optString("student_id"),
    date = o.optString("date").take(10),
    shift = o.optInt("shift", 1),
    period = o.optInt("period", 1),
    status = o.optString("status"),
    lateMinutes = o.optInt("late_minutes", 0),
    reason = o.optString("reason"),
    notes = o.optString("notes"),
    recordedById = o.optString("recorded_by"),
    recordedByName = o.optString("recorded_by_name"),
    clientUpdatedAtMillis = parseIsoTimestamp(
      o.optString("client_updated_at").ifBlank { o.optString("updated_at") }
    ),
    isFinalized = o.optBoolean("is_finalized", false),
    finalizedAtMillis = parseIsoTimestamp(o.optString("finalized_at")),
    finalizedById = if (o.isNull("finalized_by")) "" else o.optString("finalized_by"),
    finalizedByName = o.optString("finalized_by_name"),
    recordedAtLocalMillis = parseIsoTimestamp(o.optString("recorded_at_local")),
    serverSyncedAtMillis = parseIsoTimestamp(o.optString("server_synced_at")),
  )

  private fun parseAuthSession(
    json: JSONObject,
    fallbackEmail: String,
    fallbackName: String = "",
  ): UserSession {
    val user = json.optJSONObject("user") ?: JSONObject()
    val meta = user.optJSONObject("user_metadata") ?: JSONObject()
    val expiresIn = json.optLong("expires_in", 3600L)
    val expiresAt = json.optLong("expires_at", (System.currentTimeMillis() / 1000L) + expiresIn)
    return UserSession(
      userId = user.optString("id"),
      email = user.optString("email").ifBlank { fallbackEmail },
      fullName = meta.optString("full_name").ifBlank { fallbackName }.ifBlank { fallbackEmail.substringBefore('@') },
      role = UserRole.TEACHER,
      isActive = false,
      accessToken = json.getString("access_token"),
      refreshToken = json.getString("refresh_token"),
      expiresAtEpochSeconds = expiresAt,
    )
  }

  private fun executeJsonObject(request: Request): JSONObject {
    httpClient.newCall(request).execute().use { resp ->
      val body = resp.body?.string().orEmpty()
      if (!resp.isSuccessful) throw IllegalStateException(extractErrorMessage(body, resp.code))
      return if (body.isBlank()) JSONObject() else JSONObject(body)
    }
  }

  private fun executeJsonArray(request: Request): JSONArray {
    httpClient.newCall(request).execute().use { resp ->
      val body = resp.body?.string().orEmpty()
      if (!resp.isSuccessful) throw IllegalStateException(extractErrorMessage(body, resp.code))
      return if (body.isBlank()) JSONArray() else JSONArray(body)
    }
  }

  private fun executeOk(request: Request) {
    httpClient.newCall(request).execute().use { resp ->
      val body = resp.body?.string().orEmpty()
      if (!resp.isSuccessful) throw IllegalStateException(extractErrorMessage(body, resp.code))
    }
  }

  private fun extractErrorMessage(body: String, code: Int): String {
    return try {
      val obj = JSONObject(body)
      val errCode = obj.optString("error_code")
      val raw = obj.optString("error_description")
        .ifBlank { obj.optString("msg") }
        .ifBlank { obj.optString("message") }
        .ifBlank { "HTTP $code" }
      when {
        errCode == "same_password" || raw.contains("different from the old password", ignoreCase = true) ->
          "New password must be different from your current password."
        errCode == "otp_expired" || raw.contains("expired", ignoreCase = true) ->
          "This reset link or code has expired. Please request a new one."
        errCode == "over_email_send_rate_limit" || code == 429 ->
          "Too many email requests. Please wait a minute before trying again."
        errCode == "weak_password" ->
          "Password is too weak. Choose a stronger password with at least 6 characters."
        errCode == "email_not_confirmed" || raw.contains("Email not confirmed", ignoreCase = true) ->
          "Please confirm your email address before signing in."
        errCode == "invalid_credentials" || raw.contains("Invalid login credentials", ignoreCase = true) ->
          "Incorrect email or password."
        else -> raw
      }
    } catch (_: Exception) {
      "HTTP $code"
    }
  }

  private fun enc(value: String): String = URLEncoder.encode(value, "UTF-8")

  private data class ProfileDto(
    val id: String,
    val email: String,
    val fullName: String,
    val role: UserRole,
    val isActive: Boolean,
  )

  companion object {
    fun formatIsoTimestamp(millis: Long): String {
      val sdf = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US)
      sdf.timeZone = TimeZone.getTimeZone("UTC")
      return sdf.format(Date(millis.coerceAtLeast(1L)))
    }

    fun parseIsoTimestamp(raw: String?): Long {
      if (raw.isNullOrBlank()) return 0L
      val cleaned = raw.trim().replace(" ", "T").substringBefore('+').substringBefore('Z')
      val patterns = listOf(
        "yyyy-MM-dd'T'HH:mm:ss.SSS",
        "yyyy-MM-dd'T'HH:mm:ss",
        "yyyy-MM-dd",
      )
      for (p in patterns) {
        try {
          val sdf = SimpleDateFormat(p, Locale.US)
          sdf.timeZone = TimeZone.getTimeZone("UTC")
          // Truncate microseconds if present (Postgres returns 6 fractional digits)
          val normalized = if (p.endsWith("SSS") && cleaned.contains('.')) {
            val parts = cleaned.split('.')
            "${parts[0]}.${parts[1].take(3).padEnd(3, '0')}"
          } else cleaned.substringBefore('.')
          val parsed = sdf.parse(normalized)
          if (parsed != null) return parsed.time
        } catch (_: Exception) {
          // continue
        }
      }
      return 0L
    }
  }
}

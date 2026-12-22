package com.example.cloud

import com.example.data.AttendanceEntity
import com.example.data.CachedAssignmentEntity
import com.example.data.CachedProfileEntity
import com.example.data.CachedRoomEntity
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
) {
  private val jsonMedia = "application/json; charset=utf-8".toMediaType()

  private fun baseUrl(): String {
    val u = SupabaseConfig.url
    check(u.startsWith("https://")) { "Supabase URL must use HTTPS." }
    return u
  }

  private fun key(): String {
    check(SupabaseConfig.isConfigured) {
      "Supabase publishable key is not configured yet. Add SUPABASE_PUBLISHABLE_KEY in AI Studio Secrets."
    }
    return SupabaseConfig.publishableKey
  }

  suspend fun signIn(email: String, password: String): Result<UserSession> = withContext(Dispatchers.IO) {
    runCatching {
      val payload = JSONObject()
        .put("email", email.trim())
        .put("password", password)
      val req = Request.Builder()
        .url("${baseUrl()}/auth/v1/token?grant_type=password")
        .header("apikey", key())
        .header("Content-Type", "application/json")
        .post(payload.toString().toRequestBody(jsonMedia))
        .build()
      val json = executeJsonObject(req)
      val partial = parseAuthSession(json, fallbackEmail = email.trim())
      val profile = fetchOwnProfileInternal(partial.accessToken, partial.userId)
      partial.copy(
        fullName = profile?.fullName?.ifBlank { partial.fullName } ?: partial.fullName,
        role = profile?.role ?: UserRole.TEACHER,
        isActive = profile?.isActive ?: true,
      )
    }
  }

  /**
   * Registers a new account. Never sends a role field — Supabase trigger ALWAYS
   * assigns 'teacher' so self-registration can never grant Admin privileges.
   */
  suspend fun signUpTeacher(email: String, password: String, fullName: String): Result<UserSession?> =
    withContext(Dispatchers.IO) {
      runCatching {
        val payload = JSONObject()
          .put("email", email.trim())
          .put("password", password)
          .put("data", JSONObject().put("full_name", fullName.trim()))
        val req = Request.Builder()
          .url("${baseUrl()}/auth/v1/signup")
          .header("apikey", key())
          .header("Content-Type", "application/json")
          .post(payload.toString().toRequestBody(jsonMedia))
          .build()
        val json = executeJsonObject(req)
        // If email confirmation is required, Supabase returns user without access_token
        if (!json.has("access_token") || json.isNull("access_token")) {
          null
        } else {
          parseAuthSession(json, fallbackEmail = email.trim(), fallbackName = fullName.trim())
        }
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
      isActive = obj.optBoolean("is_active", true),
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
            isActive = o.optBoolean("is_active", true),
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
        val payload = JSONObject()
          .put("student_code", student.studentCode)
          .put("full_name", student.fullName)
          .put("grade_class", student.gradeClass)
          .put("group_name", student.groupName)
          .put("room", student.room)
          .put("date_added", student.dateAdded)
          .put("is_archived", student.isArchived)
          .put("notes", student.notes)
        val req = Request.Builder()
          .url("${baseUrl()}/rest/v1/students?on_conflict=student_code")
          .header("apikey", key())
          .header("Authorization", "Bearer $accessToken")
          .header("Prefer", "resolution=merge-duplicates,return=representation")
          .header("Content-Type", "application/json")
          .post(payload.toString().toRequestBody(jsonMedia))
          .build()
        val arr = executeJsonArray(req)
        arr.getJSONObject(0).getString("id")
      }
    }

  suspend fun fetchStudents(accessToken: String): Result<List<StudentEntity>> = withContext(Dispatchers.IO) {
    runCatching {
      val req = Request.Builder()
        .url("${baseUrl()}/rest/v1/students?select=id,student_code,full_name,grade_class,group_name,room,date_added,is_archived,notes,updated_at&order=full_name.asc")
        .header("apikey", key())
        .header("Authorization", "Bearer $accessToken")
        .get()
        .build()
      val arr = executeJsonArray(req)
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
      val payload = JSONObject()
        .put("p_student_id", studentRemoteId)
        .put("p_date", record.date)
        .put("p_shift", record.shift)
        .put("p_period", record.period)
        .put("p_status", record.status)
        .put("p_late_minutes", record.lateMinutes.coerceAtLeast(0))
        .put("p_reason", record.reason)
        .put("p_notes", record.notes)
        .put("p_client_updated_at", formatIsoTimestamp(record.updatedAt))
      val req = Request.Builder()
        .url("${baseUrl()}/rest/v1/rpc/upsert_attendance_record")
        .header("apikey", key())
        .header("Authorization", "Bearer $accessToken")
        .header("Content-Type", "application/json")
        .post(payload.toString().toRequestBody(jsonMedia))
        .build()
      val o = executeJsonObject(req)
      parseRemoteAttendance(o)
    }
  }

  suspend fun fetchAttendanceRecords(accessToken: String): Result<List<RemoteAttendanceRow>> =
    withContext(Dispatchers.IO) {
      runCatching {
        val req = Request.Builder()
          .url("${baseUrl()}/rest/v1/attendance_records?select=id,student_id,date,shift,period,status,late_minutes,reason,notes,recorded_by,recorded_by_name,client_updated_at,updated_at&order=date.desc")
          .header("apikey", key())
          .header("Authorization", "Bearer $accessToken")
          .get()
          .build()
        val arr = executeJsonArray(req)
        (0 until arr.length()).mapNotNull { i ->
          val o = arr.optJSONObject(i) ?: return@mapNotNull null
          parseRemoteAttendance(o)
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
      isActive = true,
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
      obj.optString("error_description")
        .ifBlank { obj.optString("msg") }
        .ifBlank { obj.optString("message") }
        .ifBlank { "HTTP $code" }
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

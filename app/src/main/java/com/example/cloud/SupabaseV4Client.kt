package com.example.cloud

import com.example.data.AdminNotificationEntity
import com.example.data.AlertRuleEntity
import com.example.data.BehaviorCategoryEntity
import com.example.data.BehaviorRecordEntity
import com.example.data.LeaveRecordEntity
import com.example.data.StudentEntity
import com.example.data.SyncStates
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject

data class RemoteBehaviorRow(
  val id: String,
  val clientRecordId: String,
  val studentRemoteId: String,
  val categoryId: String,
  val categoryLabel: String,
  val classification: String,
  val date: String,
  val incidentTime: String,
  val notes: String,
  val recordedById: String,
  val recordedByName: String,
  val recordedAtLocalMillis: Long,
  val serverSyncedAtMillis: Long,
  val isFinalized: Boolean,
  val isVoided: Boolean,
  val voidReason: String,
  val correctionNotes: String,
  val correctedByName: String,
  val correctedAtMillis: Long,
  val updatedAtMillis: Long,
)

data class RemoteLeaveRow(
  val id: String,
  val clientRecordId: String,
  val studentRemoteId: String,
  val startDate: String,
  val expectedReturnDate: String,
  val actualReturnDate: String,
  val reason: String,
  val recordedById: String,
  val recordedByName: String,
  val recordedAtLocalMillis: Long,
  val serverSyncedAtMillis: Long,
  val updatedAtMillis: Long,
)

data class RemoteAlertRow(
  val id: String,
  val dedupeKey: String,
  val ruleId: String,
  val studentRemoteId: String,
  val studentName: String,
  val gradeClass: String,
  val room: String,
  val category: String,
  val incidentCount: Int,
  val periodKey: String,
  val message: String,
  val createdAtMillis: Long,
  val isRead: Boolean,
)

/**
 * REST/RPC client for supabase_upgrade_v4.sql features.
 * All calls degrade gracefully if the v4 SQL migration has not yet been applied.
 */
class SupabaseV4Client(private val client: SupabaseClient) {

  suspend fun updateStudentParentContacts(
    accessToken: String,
    student: StudentEntity,
  ): Result<Unit> = withContext(Dispatchers.IO) {
    runCatching {
      val remoteId = student.remoteId ?: error("Student not synced yet.")
      val payload = JSONObject()
        .put("father_name", student.fatherName)
        .put("father_phone", student.fatherPhone)
        .put("mother_name", student.motherName)
        .put("mother_phone", student.motherPhone)
        .put("emergency_contact_name", student.emergencyContactName)
        .put("emergency_contact_phone", student.emergencyContactPhone)
        .put("emergency_contact_relation", student.emergencyContactRelation)
      val req = Request.Builder()
        .url("${client.baseUrl()}/rest/v1/students?id=eq.${java.net.URLEncoder.encode(remoteId, "UTF-8")}")
        .header("apikey", client.key())
        .header("Authorization", "Bearer $accessToken")
        .header("Content-Type", "application/json")
        .patch(payload.toString().toRequestBody(client.jsonMediaType()))
        .build()
      client.execArr(req)
      Unit
    }
  }

  suspend fun fetchBehaviorCategories(accessToken: String): Result<List<BehaviorCategoryEntity>> =
    withContext(Dispatchers.IO) {
      runCatching {
        val req = Request.Builder()
          .url("${client.baseUrl()}/rest/v1/behavior_categories?select=id,code,name_en,name_tj,classification,is_enabled,sort_order,updated_at&order=classification.asc,sort_order.asc")
          .header("apikey", client.key())
          .header("Authorization", "Bearer $accessToken")
          .get()
          .build()
        val arr = client.execArr(req)
        (0 until arr.length()).mapNotNull { i ->
          val o = arr.optJSONObject(i) ?: return@mapNotNull null
          BehaviorCategoryEntity(
            id = o.optString("id"),
            code = o.optString("code"),
            nameEn = o.optString("name_en"),
            nameTj = o.optString("name_tj"),
            classification = o.optString("classification", "NEGATIVE"),
            isEnabled = o.optBoolean("is_enabled", true),
            sortOrder = o.optInt("sort_order", 0),
            remoteId = o.optString("id"),
            syncState = SyncStates.SYNCED,
            updatedAt = SupabaseClient.parseIsoTimestamp(o.optString("updated_at")),
          )
        }
      }
    }

  suspend fun upsertBehaviorCategory(
    accessToken: String,
    category: BehaviorCategoryEntity,
  ): Result<BehaviorCategoryEntity> = withContext(Dispatchers.IO) {
    runCatching {
      val payload = JSONObject()
        .put("id", category.id)
        .put("code", category.code)
        .put("name_en", category.nameEn)
        .put("name_tj", category.nameTj)
        .put("classification", category.classification)
        .put("is_enabled", category.isEnabled)
        .put("sort_order", category.sortOrder)
      val req = Request.Builder()
        .url("${client.baseUrl()}/rest/v1/behavior_categories?on_conflict=id")
        .header("apikey", client.key())
        .header("Authorization", "Bearer $accessToken")
        .header("Prefer", "resolution=merge-duplicates,return=representation")
        .header("Content-Type", "application/json")
        .post(payload.toString().toRequestBody(client.jsonMediaType()))
        .build()
      val arr = client.execArr(req)
      val o = arr.optJSONObject(0) ?: return@runCatching category.copy(syncState = SyncStates.SYNCED)
      category.copy(
        remoteId = o.optString("id"),
        syncState = SyncStates.SYNCED,
        updatedAt = SupabaseClient.parseIsoTimestamp(o.optString("updated_at")),
      )
    }
  }

  suspend fun fetchBehaviorRecords(accessToken: String): Result<List<RemoteBehaviorRow>> =
    withContext(Dispatchers.IO) {
      runCatching {
        val req = Request.Builder()
          .url(
            "${client.baseUrl()}/rest/v1/behavior_records" +
              "?select=id,client_record_id,student_id,category_id,category_label,classification,date,incident_time,notes,recorded_by,recorded_by_name,recorded_at_local,server_synced_at,is_finalized,is_voided,void_reason,correction_notes,corrected_by_name,corrected_at,updated_at" +
              "&order=date.desc"
          )
          .header("apikey", client.key())
          .header("Authorization", "Bearer $accessToken")
          .get()
          .build()
        val arr = client.execArr(req)
        (0 until arr.length()).mapNotNull { i ->
          val o = arr.optJSONObject(i) ?: return@mapNotNull null
          parseBehavior(o)
        }
      }
    }

  suspend fun recordBehaviorViaRpc(
    accessToken: String,
    studentRemoteId: String,
    record: BehaviorRecordEntity,
  ): Result<RemoteBehaviorRow> = withContext(Dispatchers.IO) {
    runCatching {
      val payload = JSONObject()
        .put("p_client_record_id", record.clientRecordId)
        .put("p_student_id", studentRemoteId)
        .put("p_category_id", record.categoryId)
        .put("p_category_label", record.categoryLabel)
        .put("p_classification", record.classification)
        .put("p_date", record.date)
        .put("p_incident_time", record.incidentTime)
        .put("p_notes", record.notes)
        .put("p_recorded_at_local", SupabaseClient.formatIsoTimestamp(record.recordedAtLocal))
      val req = Request.Builder()
        .url("${client.baseUrl()}/rest/v1/rpc/record_behavior")
        .header("apikey", client.key())
        .header("Authorization", "Bearer $accessToken")
        .header("Content-Type", "application/json")
        .post(payload.toString().toRequestBody(client.jsonMediaType()))
        .build()
      parseBehavior(client.execObj(req))
    }
  }

  suspend fun adminUpdateBehaviorViaRpc(
    accessToken: String,
    record: BehaviorRecordEntity,
  ): Result<RemoteBehaviorRow> = withContext(Dispatchers.IO) {
    runCatching {
      val payload = JSONObject()
        .put("p_client_record_id", record.clientRecordId)
        .put("p_is_voided", record.isVoided)
        .put("p_void_reason", record.voidReason)
        .put("p_correction_notes", record.correctionNotes)
      val req = Request.Builder()
        .url("${client.baseUrl()}/rest/v1/rpc/admin_amend_behavior")
        .header("apikey", client.key())
        .header("Authorization", "Bearer $accessToken")
        .header("Content-Type", "application/json")
        .post(payload.toString().toRequestBody(client.jsonMediaType()))
        .build()
      parseBehavior(client.execObj(req))
    }
  }

  suspend fun fetchLeaveRecords(accessToken: String): Result<List<RemoteLeaveRow>> =
    withContext(Dispatchers.IO) {
      runCatching {
        val req = Request.Builder()
          .url(
            "${client.baseUrl()}/rest/v1/leave_records" +
              "?select=id,client_record_id,student_id,start_date,expected_return_date,actual_return_date,reason,recorded_by,recorded_by_name,recorded_at_local,server_synced_at,updated_at" +
              "&order=start_date.desc"
          )
          .header("apikey", client.key())
          .header("Authorization", "Bearer $accessToken")
          .get()
          .build()
        val arr = client.execArr(req)
        (0 until arr.length()).mapNotNull { i ->
          val o = arr.optJSONObject(i) ?: return@mapNotNull null
          RemoteLeaveRow(
            id = o.optString("id"),
            clientRecordId = o.optString("client_record_id"),
            studentRemoteId = o.optString("student_id"),
            startDate = o.optString("start_date").take(10),
            expectedReturnDate = o.optString("expected_return_date").take(10),
            actualReturnDate = if (o.isNull("actual_return_date")) "" else o.optString("actual_return_date").take(10),
            reason = o.optString("reason"),
            recordedById = if (o.isNull("recorded_by")) "" else o.optString("recorded_by"),
            recordedByName = o.optString("recorded_by_name"),
            recordedAtLocalMillis = SupabaseClient.parseIsoTimestamp(o.optString("recorded_at_local")),
            serverSyncedAtMillis = SupabaseClient.parseIsoTimestamp(o.optString("server_synced_at")),
            updatedAtMillis = SupabaseClient.parseIsoTimestamp(o.optString("updated_at")),
          )
        }
      }
    }

  suspend fun upsertLeaveRecord(
    accessToken: String,
    studentRemoteId: String,
    record: LeaveRecordEntity,
  ): Result<String> = withContext(Dispatchers.IO) {
    runCatching {
      val payload = JSONObject()
        .put("client_record_id", record.clientRecordId)
        .put("student_id", studentRemoteId)
        .put("start_date", record.startDate)
        .put("expected_return_date", record.expectedReturnDate)
        .put("reason", record.reason)
        .put("recorded_by_name", record.recordedByName)
        .put("recorded_at_local", SupabaseClient.formatIsoTimestamp(record.recordedAtLocal))
      if (record.actualReturnDate.isNotBlank()) {
        payload.put("actual_return_date", record.actualReturnDate)
      }
      val req = Request.Builder()
        .url("${client.baseUrl()}/rest/v1/leave_records?on_conflict=client_record_id")
        .header("apikey", client.key())
        .header("Authorization", "Bearer $accessToken")
        .header("Prefer", "resolution=merge-duplicates,return=representation")
        .header("Content-Type", "application/json")
        .post(payload.toString().toRequestBody(client.jsonMediaType()))
        .build()
      val arr = client.execArr(req)
      arr.getJSONObject(0).getString("id")
    }
  }

  suspend fun fetchAlertRules(accessToken: String): Result<List<AlertRuleEntity>> =
    withContext(Dispatchers.IO) {
      runCatching {
        val req = Request.Builder()
          .url("${client.baseUrl()}/rest/v1/alert_rules?select=id,category,title,threshold,period,is_enabled,updated_at")
          .header("apikey", client.key())
          .header("Authorization", "Bearer $accessToken")
          .get()
          .build()
        val arr = client.execArr(req)
        (0 until arr.length()).mapNotNull { i ->
          val o = arr.optJSONObject(i) ?: return@mapNotNull null
          AlertRuleEntity(
            id = o.optString("id"),
            category = o.optString("category"),
            title = o.optString("title"),
            threshold = o.optInt("threshold", 3),
            period = o.optString("period", "WEEKLY"),
            isEnabled = o.optBoolean("is_enabled", true),
            remoteId = o.optString("id"),
            syncState = SyncStates.SYNCED,
            updatedAt = SupabaseClient.parseIsoTimestamp(o.optString("updated_at")),
          )
        }
      }
    }

  suspend fun upsertAlertRule(
    accessToken: String,
    rule: AlertRuleEntity,
  ): Result<AlertRuleEntity> = withContext(Dispatchers.IO) {
    runCatching {
      val payload = JSONObject()
        .put("id", rule.id)
        .put("category", rule.category)
        .put("title", rule.title)
        .put("threshold", rule.threshold)
        .put("period", rule.period)
        .put("is_enabled", rule.isEnabled)
      val req = Request.Builder()
        .url("${client.baseUrl()}/rest/v1/alert_rules?on_conflict=id")
        .header("apikey", client.key())
        .header("Authorization", "Bearer $accessToken")
        .header("Prefer", "resolution=merge-duplicates,return=representation")
        .header("Content-Type", "application/json")
        .post(payload.toString().toRequestBody(client.jsonMediaType()))
        .build()
      val arr = client.execArr(req)
      val o = arr.optJSONObject(0) ?: return@runCatching rule.copy(syncState = SyncStates.SYNCED)
      rule.copy(
        remoteId = o.optString("id"),
        syncState = SyncStates.SYNCED,
        updatedAt = SupabaseClient.parseIsoTimestamp(o.optString("updated_at")),
      )
    }
  }

  suspend fun fetchAdminNotifications(accessToken: String): Result<List<RemoteAlertRow>> =
    withContext(Dispatchers.IO) {
      runCatching {
        val req = Request.Builder()
          .url(
            "${client.baseUrl()}/rest/v1/admin_notifications" +
              "?select=id,dedupe_key,rule_id,student_id,student_name,grade_class,room,category,incident_count,period_key,message,created_at,is_read" +
              "&order=created_at.desc&limit=200"
          )
          .header("apikey", client.key())
          .header("Authorization", "Bearer $accessToken")
          .get()
          .build()
        val arr = client.execArr(req)
        (0 until arr.length()).mapNotNull { i ->
          val o = arr.optJSONObject(i) ?: return@mapNotNull null
          RemoteAlertRow(
            id = o.optString("id"),
            dedupeKey = o.optString("dedupe_key"),
            ruleId = o.optString("rule_id"),
            studentRemoteId = if (o.isNull("student_id")) "" else o.optString("student_id"),
            studentName = o.optString("student_name"),
            gradeClass = o.optString("grade_class"),
            room = o.optString("room"),
            category = o.optString("category"),
            incidentCount = o.optInt("incident_count", 0),
            periodKey = o.optString("period_key"),
            message = o.optString("message"),
            createdAtMillis = SupabaseClient.parseIsoTimestamp(o.optString("created_at")),
            isRead = o.optBoolean("is_read", false),
          )
        }
      }
    }

  suspend fun upsertAdminNotification(
    accessToken: String,
    studentRemoteId: String?,
    alert: AdminNotificationEntity,
  ): Result<String> = withContext(Dispatchers.IO) {
    runCatching {
      val payload = JSONObject()
        .put("dedupe_key", alert.dedupeKey)
        .put("rule_id", alert.ruleId)
        .put("student_name", alert.studentName)
        .put("grade_class", alert.gradeClass)
        .put("room", alert.room)
        .put("category", alert.category)
        .put("incident_count", alert.incidentCount)
        .put("period_key", alert.periodKey)
        .put("message", alert.message)
        .put("is_read", alert.isRead)
      if (!studentRemoteId.isNullOrBlank()) {
        payload.put("student_id", studentRemoteId)
      }
      val req = Request.Builder()
        .url("${client.baseUrl()}/rest/v1/admin_notifications?on_conflict=dedupe_key")
        .header("apikey", client.key())
        .header("Authorization", "Bearer $accessToken")
        .header("Prefer", "resolution=merge-duplicates,return=representation")
        .header("Content-Type", "application/json")
        .post(payload.toString().toRequestBody(client.jsonMediaType()))
        .build()
      val arr = client.execArr(req)
      arr.getJSONObject(0).getString("id")
    }
  }

  private fun parseBehavior(o: JSONObject): RemoteBehaviorRow = RemoteBehaviorRow(
    id = o.optString("id"),
    clientRecordId = o.optString("client_record_id"),
    studentRemoteId = o.optString("student_id"),
    categoryId = o.optString("category_id"),
    categoryLabel = o.optString("category_label"),
    classification = o.optString("classification", "NEGATIVE"),
    date = o.optString("date").take(10),
    incidentTime = o.optString("incident_time", "00:00"),
    notes = o.optString("notes"),
    recordedById = if (o.isNull("recorded_by")) "" else o.optString("recorded_by"),
    recordedByName = o.optString("recorded_by_name"),
    recordedAtLocalMillis = SupabaseClient.parseIsoTimestamp(o.optString("recorded_at_local")),
    serverSyncedAtMillis = SupabaseClient.parseIsoTimestamp(o.optString("server_synced_at")),
    isFinalized = o.optBoolean("is_finalized", true),
    isVoided = o.optBoolean("is_voided", false),
    voidReason = o.optString("void_reason"),
    correctionNotes = o.optString("correction_notes"),
    correctedByName = o.optString("corrected_by_name"),
    correctedAtMillis = SupabaseClient.parseIsoTimestamp(o.optString("corrected_at")),
    updatedAtMillis = SupabaseClient.parseIsoTimestamp(o.optString("updated_at")),
  )
}

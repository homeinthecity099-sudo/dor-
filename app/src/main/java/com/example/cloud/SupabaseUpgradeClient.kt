package com.example.cloud

import com.example.data.DepartureRecordEntity
import com.example.data.DepartureScheduleEntity
import com.example.data.DisruptionRecordEntity
import com.example.data.SyncStates
import com.example.domain.DepartureScheduleCalculator
import com.example.domain.DepartureSession
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject

data class RemoteDepartureRow(
  val id: String,
  val clientRecordId: String,
  val studentRemoteId: String,
  val date: String,
  val session: String,
  val scheduledTime: String,
  val actualTime: String,
  val lateMinutes: Int,
  val reason: String,
  val notes: String,
  val recordedById: String,
  val recordedByName: String,
  val recordedAtLocalMillis: Long,
  val serverSyncedAtMillis: Long,
  val isFinalized: Boolean,
  val finalizedAtMillis: Long,
  val updatedAtMillis: Long,
)

data class RemoteDisruptionRow(
  val id: String,
  val clientRecordId: String,
  val studentRemoteId: String,
  val date: String,
  val shift: Int,
  val period: Int,
  val reason: String,
  val notes: String,
  val recordedById: String,
  val recordedByName: String,
  val recordedAtLocalMillis: Long,
  val serverSyncedAtMillis: Long,
  val isFinalized: Boolean,
  val finalizedAtMillis: Long,
  val updatedAtMillis: Long,
)

/**
 * Extension REST/RPC client for supabase_upgrade_v2.sql features:
 * departure_schedules, departure_records, and disruption_records (X).
 */
class SupabaseUpgradeClient(private val client: SupabaseClient) {

  suspend fun fetchDepartureSchedules(accessToken: String): Result<List<DepartureScheduleEntity>> =
    withContext(Dispatchers.IO) {
      runCatching {
        val v4Req = Request.Builder()
          .url("${client.baseUrl()}/rest/v1/departure_schedules?select=id,day_of_week,session,scheduled_time,is_enabled,updated_by_name,updated_at&order=day_of_week.asc")
          .header("apikey", client.key())
          .header("Authorization", "Bearer $accessToken")
          .get()
          .build()
        val arr = try {
          client.execArr(v4Req)
        } catch (e: Exception) {
          val msg = e.message.orEmpty()
          if (msg.contains("is_enabled", ignoreCase = true) || msg.contains("column", ignoreCase = true)) {
            val req = Request.Builder()
              .url("${client.baseUrl()}/rest/v1/departure_schedules?select=id,day_of_week,session,scheduled_time,updated_by_name,updated_at&order=day_of_week.asc")
              .header("apikey", client.key())
              .header("Authorization", "Bearer $accessToken")
              .get()
              .build()
            client.execArr(req)
          } else {
            throw e
          }
        }
        (0 until arr.length()).mapNotNull { i ->
          val o = arr.optJSONObject(i) ?: return@mapNotNull null
          val dow = o.optInt("day_of_week", 1)
          val sess = DepartureSession.fromCode(o.optString("session"))
          DepartureScheduleEntity(
            id = DepartureScheduleCalculator.scheduleId(dow, sess),
            dayOfWeek = dow,
            session = sess.code,
            scheduledTime = o.optString("scheduled_time", "07:00"),
            updatedAt = SupabaseClient.parseIsoTimestamp(o.optString("updated_at")),
            updatedByName = o.optString("updated_by_name"),
            remoteId = o.optString("id"),
            syncState = SyncStates.SYNCED,
            isEnabled = o.optBoolean("is_enabled", true),
          )
        }
      }
    }

  suspend fun upsertDepartureSchedule(
    accessToken: String,
    schedule: DepartureScheduleEntity,
  ): Result<DepartureScheduleEntity> = withContext(Dispatchers.IO) {
    runCatching {
      val v4Payload = JSONObject()
        .put("p_day_of_week", schedule.dayOfWeek)
        .put("p_session", schedule.session)
        .put("p_scheduled_time", schedule.scheduledTime)
        .put("p_is_enabled", schedule.isEnabled)
      val o = try {
        val req = Request.Builder()
          .url("${client.baseUrl()}/rest/v1/rpc/upsert_departure_schedule")
          .header("apikey", client.key())
          .header("Authorization", "Bearer $accessToken")
          .header("Content-Type", "application/json")
          .post(v4Payload.toString().toRequestBody(client.jsonMediaType()))
          .build()
        client.execObj(req)
      } catch (e: Exception) {
        val msg = e.message.orEmpty()
        if (msg.contains("p_is_enabled", ignoreCase = true) || msg.contains("function", ignoreCase = true)) {
          val v2Payload = JSONObject()
            .put("p_day_of_week", schedule.dayOfWeek)
            .put("p_session", schedule.session)
            .put("p_scheduled_time", schedule.scheduledTime)
          val req = Request.Builder()
            .url("${client.baseUrl()}/rest/v1/rpc/upsert_departure_schedule")
            .header("apikey", client.key())
            .header("Authorization", "Bearer $accessToken")
            .header("Content-Type", "application/json")
            .post(v2Payload.toString().toRequestBody(client.jsonMediaType()))
            .build()
          client.execObj(req)
        } else {
          throw e
        }
      }
      val dow = o.optInt("day_of_week", schedule.dayOfWeek)
      val sess = DepartureSession.fromCode(o.optString("session"))
      schedule.copy(
        id = DepartureScheduleCalculator.scheduleId(dow, sess),
        scheduledTime = o.optString("scheduled_time", schedule.scheduledTime),
        updatedAt = SupabaseClient.parseIsoTimestamp(o.optString("updated_at")),
        updatedByName = o.optString("updated_by_name"),
        remoteId = o.optString("id"),
        syncState = SyncStates.SYNCED,
        isEnabled = o.optBoolean("is_enabled", schedule.isEnabled),
      )
    }
  }

  suspend fun fetchDepartureRecords(accessToken: String): Result<List<RemoteDepartureRow>> =
    withContext(Dispatchers.IO) {
      runCatching {
        val req = Request.Builder()
          .url(
            "${client.baseUrl()}/rest/v1/departure_records" +
              "?select=id,client_record_id,student_id,date,session,scheduled_time,actual_time,late_minutes,reason,notes,recorded_by,recorded_by_name,recorded_at_local,server_synced_at,is_finalized,finalized_at,updated_at" +
              "&order=date.desc"
          )
          .header("apikey", client.key())
          .header("Authorization", "Bearer $accessToken")
          .get()
          .build()
        val arr = client.execArr(req)
        (0 until arr.length()).mapNotNull { i ->
          val o = arr.optJSONObject(i) ?: return@mapNotNull null
          parseDeparture(o)
        }
      }
    }

  suspend fun recordDepartureViaRpc(
    accessToken: String,
    studentRemoteId: String,
    record: DepartureRecordEntity,
  ): Result<RemoteDepartureRow> = withContext(Dispatchers.IO) {
    runCatching {
      val payload = JSONObject()
        .put("p_client_record_id", record.clientRecordId)
        .put("p_student_id", studentRemoteId)
        .put("p_date", record.date)
        .put("p_session", record.session)
        .put("p_scheduled_time", record.scheduledTime)
        .put("p_actual_time", record.actualTime)
        .put("p_reason", record.reason)
        .put("p_notes", record.notes)
        .put("p_recorded_at_local", SupabaseClient.formatIsoTimestamp(record.recordedAtLocal))
        .put("p_is_finalized", record.isFinalized)
      val req = Request.Builder()
        .url("${client.baseUrl()}/rest/v1/rpc/record_departure")
        .header("apikey", client.key())
        .header("Authorization", "Bearer $accessToken")
        .header("Content-Type", "application/json")
        .post(payload.toString().toRequestBody(client.jsonMediaType()))
        .build()
      parseDeparture(client.execObj(req))
    }
  }

  suspend fun fetchDisruptionRecords(accessToken: String): Result<List<RemoteDisruptionRow>> =
    withContext(Dispatchers.IO) {
      runCatching {
        val req = Request.Builder()
          .url(
            "${client.baseUrl()}/rest/v1/disruption_records" +
              "?select=id,client_record_id,student_id,date,shift,period,reason,notes,recorded_by,recorded_by_name,recorded_at_local,server_synced_at,is_finalized,finalized_at,updated_at" +
              "&order=date.desc"
          )
          .header("apikey", client.key())
          .header("Authorization", "Bearer $accessToken")
          .get()
          .build()
        val arr = client.execArr(req)
        (0 until arr.length()).mapNotNull { i ->
          val o = arr.optJSONObject(i) ?: return@mapNotNull null
          parseDisruption(o)
        }
      }
    }

  suspend fun recordDisruptionViaRpc(
    accessToken: String,
    studentRemoteId: String,
    record: DisruptionRecordEntity,
  ): Result<RemoteDisruptionRow> = withContext(Dispatchers.IO) {
    runCatching {
      val payload = JSONObject()
        .put("p_client_record_id", record.clientRecordId)
        .put("p_student_id", studentRemoteId)
        .put("p_date", record.date)
        .put("p_shift", record.shift)
        .put("p_period", record.period)
        .put("p_reason", record.reason)
        .put("p_notes", record.notes)
        .put("p_recorded_at_local", SupabaseClient.formatIsoTimestamp(record.recordedAtLocal))
        .put("p_is_finalized", record.isFinalized)
      val req = Request.Builder()
        .url("${client.baseUrl()}/rest/v1/rpc/record_disruption")
        .header("apikey", client.key())
        .header("Authorization", "Bearer $accessToken")
        .header("Content-Type", "application/json")
        .post(payload.toString().toRequestBody(client.jsonMediaType()))
        .build()
      parseDisruption(client.execObj(req))
    }
  }

  private fun parseDeparture(o: JSONObject): RemoteDepartureRow = RemoteDepartureRow(
    id = o.optString("id"),
    clientRecordId = o.optString("client_record_id"),
    studentRemoteId = o.optString("student_id"),
    date = o.optString("date").take(10),
    session = o.optString("session", DepartureSession.MORNING.code),
    scheduledTime = o.optString("scheduled_time", "07:00"),
    actualTime = o.optString("actual_time", "07:00"),
    lateMinutes = o.optInt("late_minutes", 0),
    reason = o.optString("reason"),
    notes = o.optString("notes"),
    recordedById = if (o.isNull("recorded_by")) "" else o.optString("recorded_by"),
    recordedByName = o.optString("recorded_by_name"),
    recordedAtLocalMillis = SupabaseClient.parseIsoTimestamp(o.optString("recorded_at_local")),
    serverSyncedAtMillis = SupabaseClient.parseIsoTimestamp(o.optString("server_synced_at")),
    isFinalized = o.optBoolean("is_finalized", false),
    finalizedAtMillis = SupabaseClient.parseIsoTimestamp(o.optString("finalized_at")),
    updatedAtMillis = SupabaseClient.parseIsoTimestamp(o.optString("updated_at")),
  )

  private fun parseDisruption(o: JSONObject): RemoteDisruptionRow = RemoteDisruptionRow(
    id = o.optString("id"),
    clientRecordId = o.optString("client_record_id"),
    studentRemoteId = o.optString("student_id"),
    date = o.optString("date").take(10),
    shift = o.optInt("shift", 1),
    period = o.optInt("period", 1),
    reason = o.optString("reason"),
    notes = o.optString("notes"),
    recordedById = if (o.isNull("recorded_by")) "" else o.optString("recorded_by"),
    recordedByName = o.optString("recorded_by_name"),
    recordedAtLocalMillis = SupabaseClient.parseIsoTimestamp(o.optString("recorded_at_local")),
    serverSyncedAtMillis = SupabaseClient.parseIsoTimestamp(o.optString("server_synced_at")),
    isFinalized = o.optBoolean("is_finalized", false),
    finalizedAtMillis = SupabaseClient.parseIsoTimestamp(o.optString("finalized_at")),
    updatedAtMillis = SupabaseClient.parseIsoTimestamp(o.optString("updated_at")),
  )
}

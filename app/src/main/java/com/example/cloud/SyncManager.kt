package com.example.cloud

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import androidx.room.withTransaction
import com.example.data.AdminNotificationEntity
import com.example.data.AppDatabase
import com.example.data.AttendanceEntity
import com.example.data.BehaviorRecordEntity
import com.example.data.DepartureRecordEntity
import com.example.data.DisruptionRecordEntity
import com.example.data.LeaveRecordEntity
import com.example.data.SessionDateEntity
import com.example.data.SettingsEntity
import com.example.data.SyncStates
import com.example.util.LocalNotificationHelper
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

data class SyncStatus(
  val isOnline: Boolean = false,
  val isSyncing: Boolean = false,
  val lastSyncedAt: Long = 0L,
  val lastError: String? = null,
)

/**
 * Coordinates automatic offline-first synchronization between local Room SQLite
 * and Supabase PostgreSQL with Last-Write-Wins conflict resolution and duplicate prevention.
 */
class SyncManager(
  private val context: Context,
  private val database: AppDatabase,
  private val supabase: SupabaseClient,
  private val sessionStore: SessionStore,
  private val scope: CoroutineScope,
) {
  private val syncMutex = Mutex()
  private val upgradeClient = SupabaseUpgradeClient(supabase)
  private val v4Client = SupabaseV4Client(supabase)
  private val connectivityManager =
    context.applicationContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager

  private val _status = MutableStateFlow(SyncStatus(isOnline = checkIsOnline()))
  val status: StateFlow<SyncStatus> = _status.asStateFlow()

  private var callbackRegistered = false
  private val networkCallback = object : ConnectivityManager.NetworkCallback() {
    override fun onAvailable(network: Network) {
      _status.value = _status.value.copy(isOnline = true)
      if (sessionStore.getCurrent() != null && SupabaseConfig.isConfigured) {
        scope.launch { syncNow() }
      }
    }

    override fun onLost(network: Network) {
      _status.value = _status.value.copy(isOnline = checkIsOnline())
    }
  }

  fun startMonitoring() {
    if (callbackRegistered || connectivityManager == null) return
    try {
      val request = NetworkRequest.Builder()
        .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        .build()
      connectivityManager.registerNetworkCallback(request, networkCallback)
      callbackRegistered = true
      _status.value = _status.value.copy(isOnline = checkIsOnline())
    } catch (_: Exception) {
      // Safe fallback on restricted test runners
    }
  }

  fun stopMonitoring() {
    if (!callbackRegistered || connectivityManager == null) return
    try {
      connectivityManager.unregisterNetworkCallback(networkCallback)
      callbackRegistered = false
    } catch (_: Exception) {
      // Ignore
    }
  }

  private fun checkIsOnline(): Boolean {
    val cm = connectivityManager ?: return false
    val active = cm.activeNetwork ?: return false
    val caps = cm.getNetworkCapabilities(active) ?: return false
    return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
  }

  suspend fun getValidSession(): Result<UserSession> {
    val current = sessionStore.getCurrent() ?: return Result.failure(IllegalStateException("Not signed in."))
    if (!current.isExpired) return Result.success(current)
    return supabase.refreshSession(current.refreshToken, current)
      .onSuccess { refreshed -> sessionStore.save(refreshed) }
  }

  suspend fun forceRefreshSession(): Result<UserSession> {
    val current = sessionStore.getCurrent() ?: return Result.failure(IllegalStateException("Not signed in."))
    return supabase.refreshSession(current.refreshToken, current)
      .onSuccess { refreshed -> sessionStore.save(refreshed) }
  }

  suspend fun syncNow(): Result<String> = syncMutex.withLock {
    if (!SupabaseConfig.isConfigured) {
      val msg = "Add SUPABASE_PUBLISHABLE_KEY in AI Studio Secrets to enable cloud sync."
      _status.value = _status.value.copy(lastError = msg, isSyncing = false)
      return@withLock Result.failure(IllegalStateException(msg))
    }
    val online = checkIsOnline()
    _status.value = _status.value.copy(isOnline = online)
    if (!online) {
      val msg = "Offline — changes saved locally and will sync automatically."
      _status.value = _status.value.copy(isSyncing = false, lastError = null)
      return@withLock Result.success(msg)
    }

    val session = getValidSession().getOrElse { err ->
      _status.value = _status.value.copy(isSyncing = false, lastError = err.message)
      return@withLock Result.failure(err)
    }

    _status.value = _status.value.copy(isSyncing = true, lastError = null)

    return@withLock withContext(Dispatchers.IO) {
      runCatching {
        val studentDao = database.studentDao()
        val attendanceDao = database.attendanceDao()
        val sessionDateDao = database.sessionDateDao()
        val settingsDao = database.settingsDao()
        val pendingDeletionDao = database.pendingDeletionDao()

        // 0. Refresh own profile/role/approval state from server (server is source of truth!)
        supabase.fetchOwnProfile(session.accessToken, session.userId).getOrNull()?.let { prof ->
          sessionStore.updateProfile(prof.fullName, UserRole.fromDb(prof.role), prof.isActive)
        }
        val activeSession = sessionStore.getCurrent() ?: session

        // Gate all cloud reads/writes when account is pending Admin approval or deactivated
        if (!activeSession.isActive) {
          val pendingMsg = "Account pending Admin approval. Local data remains available offline."
          _status.value = _status.value.copy(isOnline = true, isSyncing = false, lastError = pendingMsg)
          return@runCatching pendingMsg
        }

        // 1. Push pending students (Admin only; teachers cannot create/edit master students per RLS)
        var pushedStudents = 0
        if (activeSession.role == UserRole.ADMIN) {
          for (student in studentDao.getPendingSync()) {
            val remoteId = supabase.upsertStudent(activeSession.accessToken, student).getOrThrow()
            studentDao.markSyncResult(student.id, remoteId, SyncStates.SYNCED)
            pushedStudents++
          }
        }

        // 2. Pull authorized students (RLS automatically limits teachers to assigned students!)
        val remoteStudents = supabase.fetchStudents(activeSession.accessToken).getOrThrow()
        database.withTransaction {
          for (rs in remoteStudents) {
            val local = studentDao.getByRemoteId(rs.remoteId.orEmpty())
              ?: studentDao.getByCode(rs.studentCode)
            if (local == null) {
              studentDao.insertIgnore(rs)
            } else if (local.syncState == SyncStates.SYNCED || rs.updatedAt >= local.updatedAt) {
              studentDao.update(
                local.copy(
                  fullName = rs.fullName,
                  gradeClass = rs.gradeClass,
                  groupName = rs.groupName,
                  room = rs.room,
                  dateAdded = rs.dateAdded,
                  isArchived = rs.isArchived,
                  notes = rs.notes,
                  updatedAt = rs.updatedAt,
                  remoteId = rs.remoteId,
                  syncState = SyncStates.SYNCED,
                  fatherName = rs.fatherName.ifBlank { local.fatherName },
                  fatherPhone = rs.fatherPhone.ifBlank { local.fatherPhone },
                  motherName = rs.motherName.ifBlank { local.motherName },
                  motherPhone = rs.motherPhone.ifBlank { local.motherPhone },
                  emergencyContactName = rs.emergencyContactName.ifBlank { local.emergencyContactName },
                  emergencyContactPhone = rs.emergencyContactPhone.ifBlank { local.emergencyContactPhone },
                  emergencyContactRelation = rs.emergencyContactRelation.ifBlank { local.emergencyContactRelation },
                )
              )
            }
          }
        }

        // 3a. Push pending offline deletions (tombstones) via audited LWW RPC
        var pushedDeletions = 0
        var restoredConflicts = 0
        val pendingDeletes = pendingDeletionDao.getAllOnce()
        for (del in pendingDeletes) {
          val delResult = supabase.deleteAttendanceViaRpc(
            accessToken = activeSession.accessToken,
            studentRemoteId = del.studentRemoteId,
            date = del.date,
            shift = del.shift,
            period = del.period,
            clientUpdatedAtMillis = del.clientUpdatedAt,
            reason = del.reason,
          )
          if (delResult.isSuccess) {
            val outcome = delResult.getOrThrow()
            database.withTransaction {
              pendingDeletionDao.deleteById(del.id)
              if (outcome.conflict && outcome.winner != null) {
                val w = outcome.winner
                sessionDateDao.insertIgnore(SessionDateEntity(date = w.date))
                attendanceDao.upsert(
                  AttendanceEntity(
                    id = 0L,
                    studentId = del.studentId,
                    date = w.date,
                    shift = w.shift,
                    period = w.period,
                    status = w.status,
                    lateMinutes = w.lateMinutes,
                    reason = w.reason,
                    notes = w.notes,
                    updatedAt = w.clientUpdatedAtMillis,
                    remoteId = w.id,
                    recordedById = w.recordedById,
                    recordedByName = w.recordedByName,
                    syncState = SyncStates.SYNCED,
                  )
                )
                restoredConflicts++
              }
            }
            if (outcome.deleted) pushedDeletions++
          }
        }

        // Snapshot remaining tombstones (e.g. deletions that failed temporarily due to transient errors)
        val remainingDeletesBySlot = pendingDeletionDao.getAllOnce()
          .associateBy { "${it.studentId}_${it.date}_${it.shift}_${it.period}" }

        // 3b. Push pending local attendance via conflict-safe LWW RPC
        var pushedAttendance = 0
        for (att in attendanceDao.getPendingSync()) {
          val slotKey = "${att.studentId}_${att.date}_${att.shift}_${att.period}"
          val newerDelete = remainingDeletesBySlot[slotKey]
          if (newerDelete != null && newerDelete.clientUpdatedAt >= att.updatedAt) {
            continue
          }
          val student = studentDao.getById(att.studentId) ?: continue
          val sRemoteId = student.remoteId ?: continue // skip until Admin uploads this student
          val rpcResult = supabase.upsertAttendanceViaRpc(activeSession.accessToken, sRemoteId, att)
          if (rpcResult.isSuccess) {
            val winner = rpcResult.getOrThrow()
            database.withTransaction {
              attendanceDao.upsert(
                att.copy(
                  status = winner.status,
                  lateMinutes = winner.lateMinutes,
                  reason = winner.reason,
                  notes = winner.notes,
                  updatedAt = winner.clientUpdatedAtMillis.coerceAtLeast(att.updatedAt),
                  remoteId = winner.id,
                  recordedById = winner.recordedById,
                  recordedByName = winner.recordedByName,
                  syncState = SyncStates.SYNCED,
                  isFinalized = att.isFinalized || winner.isFinalized,
                  finalizedAt = maxOf(att.finalizedAt, winner.finalizedAtMillis),
                  finalizedById = winner.finalizedById.ifBlank { att.finalizedById },
                  finalizedByName = winner.finalizedByName.ifBlank { att.finalizedByName },
                  recordedAtLocal = winner.recordedAtLocalMillis.takeIf { it > 0L } ?: att.recordedAtLocal,
                  serverSyncedAt = winner.serverSyncedAtMillis.takeIf { it > 0L } ?: System.currentTimeMillis(),
                )
              )
            }
            pushedAttendance++
          }
        }

        // 4. Pull remote attendance records & merge cleanly with local DB (Last-Write-Wins)
        val remoteAttendance = supabase.fetchAttendanceRecords(activeSession.accessToken).getOrThrow()
        var pulledAttendance = 0
        database.withTransaction {
          for (ra in remoteAttendance) {
            val student = studentDao.getByRemoteId(ra.studentRemoteId) ?: continue
            val slotKey = "${student.id}_${ra.date}_${ra.shift}_${ra.period}"
            val pendingDelete = remainingDeletesBySlot[slotKey]
            if (!ra.isFinalized && pendingDelete != null && pendingDelete.clientUpdatedAt >= ra.clientUpdatedAtMillis) {
              continue
            }
            val local = attendanceDao.getRecord(student.id, ra.date, ra.shift, ra.period)
            val shouldOverwriteLocal = local == null ||
              (ra.isFinalized && !local.isFinalized) ||
              (local.syncState == SyncStates.SYNCED && ra.clientUpdatedAtMillis >= local.updatedAt) ||
              ra.clientUpdatedAtMillis > local.updatedAt
            if (shouldOverwriteLocal) {
              sessionDateDao.insertIgnore(SessionDateEntity(date = ra.date))
              attendanceDao.upsert(
                AttendanceEntity(
                  id = local?.id ?: 0L,
                  studentId = student.id,
                  date = ra.date,
                  shift = ra.shift,
                  period = ra.period,
                  status = ra.status,
                  lateMinutes = ra.lateMinutes,
                  reason = ra.reason,
                  notes = ra.notes,
                  updatedAt = ra.clientUpdatedAtMillis,
                  remoteId = ra.id,
                  recordedById = ra.recordedById,
                  recordedByName = ra.recordedByName,
                  syncState = SyncStates.SYNCED,
                  isFinalized = (local?.isFinalized == true) || ra.isFinalized,
                  finalizedAt = maxOf(local?.finalizedAt ?: 0L, ra.finalizedAtMillis),
                  finalizedById = ra.finalizedById.ifBlank { local?.finalizedById.orEmpty() },
                  finalizedByName = ra.finalizedByName.ifBlank { local?.finalizedByName.orEmpty() },
                  recordedAtLocal = ra.recordedAtLocalMillis.takeIf { it > 0L } ?: (local?.recordedAtLocal ?: 0L),
                  serverSyncedAt = ra.serverSyncedAtMillis.takeIf { it > 0L } ?: System.currentTimeMillis(),
                )
              )
              pulledAttendance++
            }
          }
        }

        // 5. Pull rooms, assignments, server audit logs, and profiles
        supabase.fetchRooms(activeSession.accessToken).getOrNull()?.let { rooms ->
          database.withTransaction {
            database.cachedRoomDao().clearAll()
            database.cachedRoomDao().upsertAll(rooms)
          }
        }
        supabase.fetchAssignments(activeSession.accessToken).getOrNull()?.let { assignments ->
          database.withTransaction {
            database.cachedAssignmentDao().clearAll()
            database.cachedAssignmentDao().upsertAll(assignments)
          }
        }
        supabase.fetchAuditLogs(activeSession.accessToken).getOrNull()?.let { auditRows ->
          database.withTransaction {
            database.cachedServerAuditDao().clearAll()
            database.cachedServerAuditDao().upsertAll(auditRows)
          }
        }
        if (activeSession.role == UserRole.ADMIN) {
          supabase.fetchAllProfiles(activeSession.accessToken).getOrNull()?.let { profiles ->
            database.withTransaction {
              database.cachedProfileDao().clearAll()
              database.cachedProfileDao().upsertAll(profiles)
            }
          }
        }

        // 6. Push/Pull v2 tables (graceful no-op if supabase_upgrade_v2.sql is not run yet)
        val scheduleDao = database.departureScheduleDao()
        val depDao = database.departureRecordDao()
        val disDao = database.disruptionRecordDao()
        var pushedDep = 0
        var pushedDis = 0

        if (activeSession.role == UserRole.ADMIN) {
          for (sched in scheduleDao.getPendingSync()) {
            upgradeClient.upsertDepartureSchedule(activeSession.accessToken, sched).onSuccess { saved ->
              scheduleDao.upsert(saved)
            }
          }
        }
        upgradeClient.fetchDepartureSchedules(activeSession.accessToken).getOrNull()?.let { remoteSchedules ->
          if (remoteSchedules.isNotEmpty()) {
            database.withTransaction {
              for (rs in remoteSchedules) {
                val local = scheduleDao.getForDayAndSession(rs.dayOfWeek, rs.session)
                if (local == null || local.syncState == SyncStates.SYNCED || rs.updatedAt >= local.updatedAt) {
                  scheduleDao.upsert(rs)
                }
              }
            }
          }
        }

        // Push pending departures (idempotent via clientRecordId; never deleted on failure!)
        for (dep in depDao.getPendingSync()) {
          val sRemoteId = studentDao.getById(dep.studentId)?.remoteId ?: continue
          upgradeClient.recordDepartureViaRpc(activeSession.accessToken, sRemoteId, dep).onSuccess { winner ->
            depDao.markSyncResult(
              id = dep.id,
              remoteId = winner.id,
              syncState = SyncStates.SYNCED,
              serverSyncedAt = winner.serverSyncedAtMillis.takeIf { it > 0L } ?: System.currentTimeMillis(),
              lateMinutes = winner.lateMinutes,
              recordedById = winner.recordedById,
              recordedByName = winner.recordedByName,
            )
            pushedDep++
          }
        }
        upgradeClient.fetchDepartureRecords(activeSession.accessToken).getOrNull()?.let { remoteDeps ->
          database.withTransaction {
            for (rd in remoteDeps) {
              val student = studentDao.getByRemoteId(rd.studentRemoteId) ?: continue
              val local = depDao.getByClientId(rd.clientRecordId)
              if (local == null || (rd.isFinalized && !local.isFinalized) ||
                (local.syncState == SyncStates.SYNCED && rd.updatedAtMillis >= local.updatedAt)
              ) {
                depDao.upsert(
                  DepartureRecordEntity(
                    id = local?.id ?: 0L,
                    clientRecordId = rd.clientRecordId,
                    studentId = student.id,
                    date = rd.date,
                    session = rd.session,
                    scheduledTime = rd.scheduledTime,
                    actualTime = rd.actualTime,
                    lateMinutes = rd.lateMinutes,
                    reason = rd.reason,
                    notes = rd.notes,
                    recordedById = rd.recordedById,
                    recordedByName = rd.recordedByName,
                    recordedAtLocal = rd.recordedAtLocalMillis.takeIf { it > 0L } ?: (local?.recordedAtLocal ?: 0L),
                    serverSyncedAt = rd.serverSyncedAtMillis.takeIf { it > 0L } ?: System.currentTimeMillis(),
                    isFinalized = (local?.isFinalized == true) || rd.isFinalized,
                    finalizedAt = maxOf(local?.finalizedAt ?: 0L, rd.finalizedAtMillis),
                    remoteId = rd.id,
                    syncState = SyncStates.SYNCED,
                    updatedAt = rd.updatedAtMillis,
                  )
                )
              }
            }
          }
        }

        // Push pending disruptions (X) idempotently via clientRecordId
        for (dis in disDao.getPendingSync()) {
          val sRemoteId = studentDao.getById(dis.studentId)?.remoteId ?: continue
          upgradeClient.recordDisruptionViaRpc(activeSession.accessToken, sRemoteId, dis).onSuccess { winner ->
            disDao.markSyncResult(
              id = dis.id,
              remoteId = winner.id,
              syncState = SyncStates.SYNCED,
              serverSyncedAt = winner.serverSyncedAtMillis.takeIf { it > 0L } ?: System.currentTimeMillis(),
              recordedById = winner.recordedById,
              recordedByName = winner.recordedByName,
            )
            pushedDis++
          }
        }
        upgradeClient.fetchDisruptionRecords(activeSession.accessToken).getOrNull()?.let { remoteDis ->
          database.withTransaction {
            for (rx in remoteDis) {
              val student = studentDao.getByRemoteId(rx.studentRemoteId) ?: continue
              val local = disDao.getByClientId(rx.clientRecordId)
              if (local == null || (rx.isFinalized && !local.isFinalized) ||
                (local.syncState == SyncStates.SYNCED && rx.updatedAtMillis >= local.updatedAt)
              ) {
                disDao.upsert(
                  DisruptionRecordEntity(
                    id = local?.id ?: 0L,
                    clientRecordId = rx.clientRecordId,
                    studentId = student.id,
                    date = rx.date,
                    shift = rx.shift,
                    period = rx.period,
                    reason = rx.reason,
                    notes = rx.notes,
                    recordedById = rx.recordedById,
                    recordedByName = rx.recordedByName,
                    recordedAtLocal = rx.recordedAtLocalMillis.takeIf { it > 0L } ?: (local?.recordedAtLocal ?: 0L),
                    serverSyncedAt = rx.serverSyncedAtMillis.takeIf { it > 0L } ?: System.currentTimeMillis(),
                    isFinalized = (local?.isFinalized == true) || rx.isFinalized,
                    finalizedAt = maxOf(local?.finalizedAt ?: 0L, rx.finalizedAtMillis),
                    remoteId = rx.id,
                    syncState = SyncStates.SYNCED,
                    updatedAt = rx.updatedAtMillis,
                  )
                )
              }
            }
          }
        }

        // 7. Push/Pull v4 tables (graceful no-op if supabase_upgrade_v4.sql is not run yet)
        val behaviorCatDao = database.behaviorCategoryDao()
        val behaviorDao = database.behaviorRecordDao()
        val leaveDao = database.leaveRecordDao()
        val alertRuleDao = database.alertRuleDao()
        val notificationDao = database.adminNotificationDao()
        var pushedBeh = 0
        var pushedLeaves = 0

        if (activeSession.role == UserRole.ADMIN) {
          for (cat in behaviorCatDao.getPendingSync()) {
            v4Client.upsertBehaviorCategory(activeSession.accessToken, cat).onSuccess { saved ->
              behaviorCatDao.upsert(saved)
            }
          }
          for (rule in alertRuleDao.getPendingSync()) {
            v4Client.upsertAlertRule(activeSession.accessToken, rule).onSuccess { saved ->
              alertRuleDao.upsert(saved)
            }
          }
        }
        v4Client.fetchBehaviorCategories(activeSession.accessToken).getOrNull()?.let { cats ->
          if (cats.isNotEmpty()) {
            database.withTransaction {
              for (c in cats) {
                val local = behaviorCatDao.getById(c.id)
                if (local == null || local.syncState == SyncStates.SYNCED || c.updatedAt >= local.updatedAt) {
                  behaviorCatDao.upsert(c)
                }
              }
            }
          }
        }
        v4Client.fetchAlertRules(activeSession.accessToken).getOrNull()?.let { rules ->
          if (rules.isNotEmpty()) {
            database.withTransaction {
              alertRuleDao.upsertAll(rules)
            }
          }
        }

        for (beh in behaviorDao.getPendingSync()) {
          val sRemoteId = studentDao.getById(beh.studentId)?.remoteId ?: continue
          val result = if (beh.remoteId != null && (beh.isVoided || beh.correctionNotes.isNotBlank()) &&
            activeSession.role == UserRole.ADMIN
          ) {
            v4Client.adminUpdateBehaviorViaRpc(activeSession.accessToken, beh)
          } else {
            v4Client.recordBehaviorViaRpc(activeSession.accessToken, sRemoteId, beh)
          }
          result.onSuccess { winner ->
            behaviorDao.markSyncResult(
              id = beh.id,
              remoteId = winner.id,
              syncState = SyncStates.SYNCED,
              serverSyncedAt = winner.serverSyncedAtMillis.takeIf { it > 0L } ?: System.currentTimeMillis(),
              recordedById = winner.recordedById,
              recordedByName = winner.recordedByName,
            )
            pushedBeh++
          }
        }
        v4Client.fetchBehaviorRecords(activeSession.accessToken).getOrNull()?.let { remoteBeh ->
          database.withTransaction {
            for (rb in remoteBeh) {
              val student = studentDao.getByRemoteId(rb.studentRemoteId) ?: continue
              val local = behaviorDao.getByClientId(rb.clientRecordId)
              if (local == null || (local.syncState == SyncStates.SYNCED && rb.updatedAtMillis >= local.updatedAt)) {
                behaviorDao.upsert(
                  BehaviorRecordEntity(
                    id = local?.id ?: 0L,
                    clientRecordId = rb.clientRecordId,
                    studentId = student.id,
                    categoryId = rb.categoryId,
                    categoryLabel = rb.categoryLabel,
                    classification = rb.classification,
                    date = rb.date,
                    incidentTime = rb.incidentTime,
                    notes = rb.notes,
                    recordedById = rb.recordedById,
                    recordedByName = rb.recordedByName,
                    recordedAtLocal = rb.recordedAtLocalMillis.takeIf { it > 0L } ?: (local?.recordedAtLocal ?: 0L),
                    serverSyncedAt = rb.serverSyncedAtMillis.takeIf { it > 0L } ?: System.currentTimeMillis(),
                    isFinalized = rb.isFinalized,
                    isVoided = rb.isVoided,
                    voidReason = rb.voidReason,
                    correctionNotes = rb.correctionNotes,
                    correctedByName = rb.correctedByName,
                    correctedAt = rb.correctedAtMillis,
                    remoteId = rb.id,
                    syncState = SyncStates.SYNCED,
                    updatedAt = rb.updatedAtMillis,
                  )
                )
              }
            }
          }
        }

        for (lv in leaveDao.getPendingSync()) {
          val sRemoteId = studentDao.getById(lv.studentId)?.remoteId ?: continue
          v4Client.upsertLeaveRecord(activeSession.accessToken, sRemoteId, lv).onSuccess { remoteId ->
            leaveDao.markSyncResult(lv.id, remoteId, SyncStates.SYNCED, System.currentTimeMillis())
            pushedLeaves++
          }
        }
        v4Client.fetchLeaveRecords(activeSession.accessToken).getOrNull()?.let { remoteLeaves ->
          database.withTransaction {
            for (rl in remoteLeaves) {
              val student = studentDao.getByRemoteId(rl.studentRemoteId) ?: continue
              val local = leaveDao.getByClientId(rl.clientRecordId)
              if (local == null || (local.syncState == SyncStates.SYNCED && rl.updatedAtMillis >= local.updatedAt)) {
                leaveDao.upsert(
                  LeaveRecordEntity(
                    id = local?.id ?: 0L,
                    clientRecordId = rl.clientRecordId,
                    studentId = student.id,
                    startDate = rl.startDate,
                    expectedReturnDate = rl.expectedReturnDate,
                    actualReturnDate = rl.actualReturnDate,
                    reason = rl.reason,
                    recordedById = rl.recordedById,
                    recordedByName = rl.recordedByName,
                    recordedAtLocal = rl.recordedAtLocalMillis.takeIf { it > 0L } ?: (local?.recordedAtLocal ?: 0L),
                    serverSyncedAt = rl.serverSyncedAtMillis.takeIf { it > 0L } ?: System.currentTimeMillis(),
                    remoteId = rl.id,
                    syncState = SyncStates.SYNCED,
                    updatedAt = rl.updatedAtMillis,
                  )
                )
              }
            }
          }
        }

        if (activeSession.role == UserRole.ADMIN) {
          for (alert in notificationDao.getPendingSync()) {
            val sRemoteId = studentDao.getById(alert.studentId)?.remoteId
            v4Client.upsertAdminNotification(activeSession.accessToken, sRemoteId, alert).onSuccess { remoteId ->
              notificationDao.markSyncResult(alert.id, remoteId, SyncStates.SYNCED)
            }
          }
          v4Client.fetchAdminNotifications(activeSession.accessToken).getOrNull()?.let { remoteAlerts ->
            val freshAlerts = mutableListOf<AdminNotificationEntity>()
            database.withTransaction {
              for (ra in remoteAlerts) {
                val existing = notificationDao.getByDedupeKey(ra.dedupeKey)
                val student = if (ra.studentRemoteId.isNotBlank()) studentDao.getByRemoteId(ra.studentRemoteId) else null
                if (existing == null) {
                  val entity = AdminNotificationEntity(
                    dedupeKey = ra.dedupeKey,
                    ruleId = ra.ruleId,
                    studentId = student?.id ?: 0L,
                    studentName = ra.studentName,
                    gradeClass = ra.gradeClass,
                    room = ra.room,
                    category = ra.category,
                    incidentCount = ra.incidentCount,
                    periodKey = ra.periodKey,
                    message = ra.message,
                    createdAt = ra.createdAtMillis.takeIf { it > 0L } ?: System.currentTimeMillis(),
                    isRead = ra.isRead,
                    remoteId = ra.id,
                    syncState = SyncStates.SYNCED,
                  )
                  val id = notificationDao.insertIgnore(entity)
                  if (id > 0L && !ra.isRead) {
                    freshAlerts.add(entity.copy(id = id))
                  }
                }
              }
            }
            freshAlerts.take(3).forEach { LocalNotificationHelper.showAlert(context, it) }
          }
        }

        val now = System.currentTimeMillis()
        val s = settingsDao.getOnce() ?: SettingsEntity()
        settingsDao.save(s.copy(lastSyncedAt = now, lastSyncError = ""))
        _status.value = SyncStatus(isOnline = true, isSyncing = false, lastSyncedAt = now, lastError = null)
        buildString {
          append("Synced (↑${pushedStudents}s/${pushedAttendance}a")
          if (pushedDep > 0) append("/${pushedDep}dep")
          if (pushedDis > 0) append("/${pushedDis}x")
          if (pushedBeh > 0) append("/${pushedBeh}b")
          if (pushedLeaves > 0) append("/${pushedLeaves}lv")
          if (pushedDeletions > 0) append("/-${pushedDeletions}d")
          append(", ↓${remoteStudents.size}s/${pulledAttendance}a")
          if (restoredConflicts > 0) append(", ${restoredConflicts} kept newer")
          append(")")
        }
      }.onFailure { err ->
        val settings = database.settingsDao().getOnce() ?: SettingsEntity()
        database.settingsDao().save(settings.copy(lastSyncError = err.message ?: "Sync failed"))
        _status.value = _status.value.copy(isSyncing = false, lastError = err.message)
      }
    }
  }
}

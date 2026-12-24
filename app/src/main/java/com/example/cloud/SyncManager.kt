package com.example.cloud

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import androidx.room.withTransaction
import com.example.data.AppDatabase
import com.example.data.AttendanceEntity
import com.example.data.SessionDateEntity
import com.example.data.SettingsEntity
import com.example.data.SyncStates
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
            if (pendingDelete != null && pendingDelete.clientUpdatedAt >= ra.clientUpdatedAtMillis) {
              continue
            }
            val local = attendanceDao.getRecord(student.id, ra.date, ra.shift, ra.period)
            val shouldOverwriteLocal = local == null ||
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

        val now = System.currentTimeMillis()
        val s = settingsDao.getOnce() ?: SettingsEntity()
        settingsDao.save(s.copy(lastSyncedAt = now, lastSyncError = ""))
        _status.value = SyncStatus(isOnline = true, isSyncing = false, lastSyncedAt = now, lastError = null)
        buildString {
          append("Synced (↑${pushedStudents}s/${pushedAttendance}a")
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

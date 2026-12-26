package com.example.data

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.DocumentsContract
import android.provider.MediaStore
import androidx.core.content.FileProvider
import androidx.room.withTransaction
import com.example.domain.AlertEvaluator
import com.example.domain.AttendanceStatus
import com.example.domain.BehaviorClassification
import com.example.domain.DateUtils
import com.example.domain.DepartureScheduleCalculator
import com.example.domain.DepartureSession
import com.example.domain.ImportCandidate
import com.example.domain.PhoneValidator
import com.example.domain.UndoSnapshot
import com.example.domain.V4Defaults
import com.example.io.BackupJsonCodec
import com.example.io.XlsxExporter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

class StudyPrepRepository(
  private val context: Context,
  private val database: AppDatabase,
) {
  private val studentDao = database.studentDao()
  private val attendanceDao = database.attendanceDao()
  private val sessionDateDao = database.sessionDateDao()
  private val settingsDao = database.settingsDao()
  private val backupLogDao = database.backupLogDao()
  private val auditLogDao = database.auditLogDao()
  private val pendingDeletionDao = database.pendingDeletionDao()
  private val cachedServerAuditDao = database.cachedServerAuditDao()
  private val departureScheduleDao = database.departureScheduleDao()
  private val departureRecordDao = database.departureRecordDao()
  private val disruptionRecordDao = database.disruptionRecordDao()
  private val behaviorCategoryDao = database.behaviorCategoryDao()
  private val behaviorRecordDao = database.behaviorRecordDao()
  private val leaveRecordDao = database.leaveRecordDao()
  private val alertRuleDao = database.alertRuleDao()
  private val adminNotificationDao = database.adminNotificationDao()

  val students: Flow<List<StudentEntity>> = studentDao.observeAll()
  val attendance: Flow<List<AttendanceEntity>> = attendanceDao.observeAll()
  val sessionDates: Flow<List<SessionDateEntity>> = sessionDateDao.observeAll()
  val settings: Flow<SettingsEntity> = settingsDao.observe().map { it ?: SettingsEntity() }
  val backupLogs: Flow<List<BackupLogEntity>> = backupLogDao.observeAll()
  val auditLogs: Flow<List<AuditLogEntity>> = auditLogDao.observeRecent()
  val cachedProfiles: Flow<List<CachedProfileEntity>> = database.cachedProfileDao().observeAll()
  val cachedRooms: Flow<List<CachedRoomEntity>> = database.cachedRoomDao().observeAll()
  val cachedAssignments: Flow<List<CachedAssignmentEntity>> = database.cachedAssignmentDao().observeAll()
  val pendingDeletionsCount: Flow<Int> = pendingDeletionDao.observeCount()
  val serverAuditLogs: Flow<List<CachedServerAuditEntity>> = cachedServerAuditDao.observeRecent()
  val departureSchedules: Flow<List<DepartureScheduleEntity>> = departureScheduleDao.observeAll()
  val departureRecords: Flow<List<DepartureRecordEntity>> = departureRecordDao.observeAll()
  val disruptionRecords: Flow<List<DisruptionRecordEntity>> = disruptionRecordDao.observeAll()
  val behaviorCategories: Flow<List<BehaviorCategoryEntity>> = behaviorCategoryDao.observeAll()
  val behaviorRecords: Flow<List<BehaviorRecordEntity>> = behaviorRecordDao.observeAll()
  val leaveRecords: Flow<List<LeaveRecordEntity>> = leaveRecordDao.observeAll()
  val alertRules: Flow<List<AlertRuleEntity>> = alertRuleDao.observeAll()
  val adminNotifications: Flow<List<AdminNotificationEntity>> = adminNotificationDao.observeAll()
  val unreadNotificationsCount: Flow<Int> = adminNotificationDao.observeUnreadCount()

  private val backupDir: File = File(context.applicationContext.filesDir, "backups").apply { mkdirs() }

  private val _health = MutableStateFlow(
    DatabaseHealth(
      dbPath = AppDatabase.getDatabasePath(context),
      dbSizeBytes = getDatabaseSizeBytes(),
    )
  )
  val health: StateFlow<DatabaseHealth> = _health.asStateFlow()

  private val undoStack = ArrayDeque<UndoSnapshot>()
  private val _canUndo = MutableStateFlow(false)
  val canUndo: StateFlow<Boolean> = _canUndo.asStateFlow()

  suspend fun ensureInitialized() {
    withContext(Dispatchers.IO) {
      val existing = settingsDao.getOnce()
      if (existing == null) {
        settingsDao.save(SettingsEntity(lastSavedAt = 0L))
      } else {
        _health.update { it.copy(lastSavedAt = existing.lastSavedAt, dbSizeBytes = getDatabaseSizeBytes()) }
      }
      sessionDateDao.insertIgnore(SessionDateEntity(date = DateUtils.today()))
      // Seed default Mon–Sun morning/evening departure schedules ONLY where missing
      departureScheduleDao.insertAllIgnore(DepartureScheduleCalculator.defaultSchedules())
      // Seed default 6 negative + 6 positive behavior categories ONLY where missing
      behaviorCategoryDao.insertAllIgnore(V4Defaults.defaultBehaviorCategories())
      // Seed default 5 automatic alert rules ONLY where missing
      alertRuleDao.insertAllIgnore(V4Defaults.defaultAlertRules())
      checkAndRunDailyBackup()
    }
  }

  private fun getDatabaseSizeBytes(): Long {
    val dbFile = context.applicationContext.getDatabasePath(AppDatabase.DB_NAME)
    val walFile = File("${dbFile.absolutePath}-wal")
    return (if (dbFile.exists()) dbFile.length() else 0L) + (if (walFile.exists()) walFile.length() else 0L)
  }

  private suspend fun <T> runWriteTransaction(block: suspend () -> T): Result<T> {
    _health.update { it.copy(isSaving = true, saveError = null) }
    return try {
      val result = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        database.withTransaction {
          val value = block()
          val s = settingsDao.getOnce() ?: SettingsEntity()
          settingsDao.save(s.copy(lastSavedAt = now))
          value
        }.also {
          _health.update {
            it.copy(
              isSaving = false,
              lastSavedAt = now,
              saveError = null,
              dbSizeBytes = getDatabaseSizeBytes(),
            )
          }
        }
      }
      Result.success(result)
    } catch (e: Exception) {
      _health.update {
        it.copy(
          isSaving = false,
          saveError = e.message ?: "Database write failed.",
        )
      }
      Result.failure(e)
    }
  }

  suspend fun createSessionDate(date: String, note: String = ""): Result<Unit> {
    if (!DateUtils.isValidDate(date)) return Result.failure(IllegalArgumentException("Invalid date format (use YYYY-MM-DD)."))
    return runWriteTransaction {
      sessionDateDao.insertIgnore(SessionDateEntity(date = date, note = note.trim()))
      auditLogDao.insert(AuditLogEntity(date = date, action = "DATE_CREATED", detail = note.trim()))
    }
  }

  suspend fun saveAttendanceCell(
    student: StudentEntity,
    date: String,
    shift: Int,
    period: Int,
    status: AttendanceStatus,
    lateMinutes: Int = 0,
    reason: String = "",
    notes: String = "",
    recordedById: String = "",
    recordedByName: String = "",
  ): Result<Unit> {
    return runWriteTransaction {
      val previous = attendanceDao.getRecord(student.id, date, shift, period)
      if (previous?.isFinalized == true) {
        error("This attendance record is finalized and cannot be edited or deleted.")
      }
      val now = System.currentTimeMillis()
      pushUndo(
        UndoSnapshot(
          description = "${student.fullName} • Соати $period",
          date = date,
          shift = shift,
          previousRecords = listOfNotNull(previous),
        )
      )
      sessionDateDao.insertIgnore(SessionDateEntity(date = date))
      if (status == AttendanceStatus.UNMARKED) {
        attendanceDao.deleteRecord(student.id, date, shift, period)
        val remoteStudentId = student.remoteId
        if (!remoteStudentId.isNullOrBlank() && previous?.remoteId != null) {
          pendingDeletionDao.upsert(
            PendingDeletionEntity(
              studentId = student.id,
              studentRemoteId = remoteStudentId,
              date = date,
              shift = shift,
              period = period,
              clientUpdatedAt = now,
              reason = reason.trim().ifBlank { "Cleared by user" },
            )
          )
        }
      } else {
        // Re-marking a slot cancels any queued offline deletion for that same slot
        pendingDeletionDao.deleteBySlot(student.id, date, shift, period)
        attendanceDao.upsert(
          AttendanceEntity(
            id = previous?.id ?: 0L,
            studentId = student.id,
            date = date,
            shift = shift,
            period = period,
            status = status.code,
            lateMinutes = if (status == AttendanceStatus.LATE) lateMinutes.coerceAtLeast(0) else 0,
            reason = reason.trim(),
            notes = notes.trim(),
            updatedAt = now,
            remoteId = previous?.remoteId,
            recordedById = recordedById.ifBlank { previous?.recordedById.orEmpty() },
            recordedByName = recordedByName.ifBlank { previous?.recordedByName.orEmpty() },
            syncState = SyncStates.PENDING,
            isFinalized = false,
            finalizedAt = 0L,
            finalizedById = "",
            finalizedByName = "",
            recordedAtLocal = previous?.recordedAtLocal?.takeIf { it > 0L } ?: now,
            serverSyncedAt = previous?.serverSyncedAt ?: 0L,
          )
        )
      }
      auditLogDao.insert(
        AuditLogEntity(
          date = date,
          shift = shift,
          period = period,
          studentId = student.id,
          studentName = student.fullName,
          action = if (status == AttendanceStatus.UNMARKED) "MARK_CLEARED" else "MARK_UPDATED",
          previousStatus = previous?.status.orEmpty(),
          newStatus = status.code,
          detail = buildString {
            if (status == AttendanceStatus.LATE && lateMinutes > 0) append("${lateMinutes}m ")
            if (reason.isNotBlank()) append(reason.trim())
          }.trim(),
        )
      )
    }
  }

  suspend fun finalizeAttendanceCell(
    student: StudentEntity,
    date: String,
    shift: Int,
    period: Int,
    actorId: String = "",
    actorName: String = "",
  ): Result<Unit> {
    return runWriteTransaction {
      val existing = attendanceDao.getRecord(student.id, date, shift, period)
        ?: error("Save an attendance status before finalizing.")
      if (existing.isFinalized) return@runWriteTransaction
      val now = System.currentTimeMillis()
      attendanceDao.finalizeRecord(
        studentId = student.id,
        date = date,
        shift = shift,
        period = period,
        finalizedAt = now,
        finalizedById = actorId,
        finalizedByName = actorName,
        updatedAt = now,
      )
      auditLogDao.insert(
        AuditLogEntity(
          date = date,
          shift = shift,
          period = period,
          studentId = student.id,
          studentName = student.fullName,
          action = "ATTENDANCE_FINALIZED",
          previousStatus = existing.status,
          newStatus = existing.status,
          detail = "Locked permanently by ${actorName.ifBlank { "teacher" }}",
        )
      )
    }
  }

  suspend fun markAllPresent(
    students: List<StudentEntity>,
    date: String,
    shift: Int,
    recordedById: String = "",
    recordedByName: String = "",
  ): Result<Int> {
    val eligible = students.filter { !it.isArchived }
    if (eligible.isEmpty()) return Result.success(0)
    return runWriteTransaction {
      val existing = attendanceDao.getForDateAndShift(date, shift)
      pushUndo(
        UndoSnapshot(
          description = "Ҳамаро ҳозир кун ($date • Shift $shift)",
          date = date,
          shift = shift,
          previousRecords = existing,
        )
      )
      sessionDateDao.insertIgnore(SessionDateEntity(date = date))
      val existingByKey = existing.associateBy { "${it.studentId}_${it.period}" }
      val now = System.currentTimeMillis()
      val batch = mutableListOf<AttendanceEntity>()
      for (student in eligible) {
        for (period in 1..3) {
          val prev = existingByKey["${student.id}_$period"]
          // Never modify finalized records!
          if (prev?.isFinalized == true) continue
          // Preserve explicitly marked Excused/Sick/Leave; mark Unmarked or overwrite Present/Late/Absent to P
          val prevStatus = AttendanceStatus.fromCode(prev?.status)
          if (prevStatus == AttendanceStatus.EXCUSED || prevStatus == AttendanceStatus.SICK || prevStatus == AttendanceStatus.LEAVE) {
            continue
          }
          pendingDeletionDao.deleteBySlot(student.id, date, shift, period)
          batch.add(
            AttendanceEntity(
              id = prev?.id ?: 0L,
              studentId = student.id,
              date = date,
              shift = shift,
              period = period,
              status = AttendanceStatus.PRESENT.code,
              lateMinutes = 0,
              reason = "",
              notes = prev?.notes.orEmpty(),
              updatedAt = now,
              remoteId = prev?.remoteId,
              recordedById = recordedById.ifBlank { prev?.recordedById.orEmpty() },
              recordedByName = recordedByName.ifBlank { prev?.recordedByName.orEmpty() },
              syncState = SyncStates.PENDING,
              recordedAtLocal = prev?.recordedAtLocal?.takeIf { it > 0L } ?: now,
              serverSyncedAt = prev?.serverSyncedAt ?: 0L,
            )
          )
        }
      }
      if (batch.isNotEmpty()) attendanceDao.upsertAll(batch)
      auditLogDao.insert(
        AuditLogEntity(
          date = date,
          shift = shift,
          action = "MARK_ALL_PRESENT",
          newStatus = "P",
          detail = "Marked ${eligible.size} students (${batch.size} period cells)",
        )
      )
      batch.size
    }
  }

  suspend fun undoLastChange(): Result<String> {
    val snapshot = undoStack.removeLastOrNull() ?: return Result.failure(IllegalStateException("Nothing to undo."))
    _canUndo.value = undoStack.isNotEmpty()
    return runWriteTransaction {
      val currentBeforeUndo = attendanceDao.getForDateAndShift(snapshot.date, snapshot.shift)
      val restoredKeys = snapshot.previousRecords.map { "${it.studentId}_${it.period}" }.toSet()
      val undoTime = System.currentTimeMillis()
      for (cur in currentBeforeUndo) {
        val key = "${cur.studentId}_${cur.period}"
        if (key !in restoredKeys && cur.remoteId != null) {
          val student = studentDao.getById(cur.studentId)
          if (!student?.remoteId.isNullOrBlank()) {
            pendingDeletionDao.upsert(
              PendingDeletionEntity(
                studentId = cur.studentId,
                studentRemoteId = student!!.remoteId!!,
                date = cur.date,
                shift = cur.shift,
                period = cur.period,
                clientUpdatedAt = undoTime,
                reason = "Undo: ${snapshot.description}",
              )
            )
          }
        }
      }
      attendanceDao.deleteForDateAndShift(snapshot.date, snapshot.shift)
      if (snapshot.previousRecords.isNotEmpty()) {
        snapshot.previousRecords.forEach { prev ->
          pendingDeletionDao.deleteBySlot(prev.studentId, prev.date, prev.shift, prev.period)
        }
        // Re-insert previous state cleanly and mark PENDING so corrections sync to server
        attendanceDao.upsertAll(
          snapshot.previousRecords.map {
            it.copy(id = 0L, updatedAt = undoTime, syncState = SyncStates.PENDING)
          }
        )
      }
      auditLogDao.insert(
        AuditLogEntity(
          date = snapshot.date,
          shift = snapshot.shift,
          action = "UNDO",
          detail = snapshot.description,
        )
      )
      snapshot.description
    }
  }

  private fun pushUndo(snapshot: UndoSnapshot) {
    undoStack.addLast(snapshot)
    if (undoStack.size > 20) undoStack.removeFirst()
    _canUndo.value = true
  }

  suspend fun addStudent(
    studentCode: String,
    fullName: String,
    gradeClass: String,
    groupName: String,
    room: String,
    notes: String,
  ): Result<Long> {
    val cleanName = fullName.trim()
    if (cleanName.isBlank()) return Result.failure(IllegalArgumentException("Full name is required."))
    return runWriteTransaction {
      val existingList = studentDao.getAllOnce()
      val code = studentCode.trim().ifBlank {
        var n = existingList.size + 1
        while (existingList.any { it.studentCode.equals("ST-${n.toString().padStart(3, '0')}", ignoreCase = true) }) n++
        "ST-${n.toString().padStart(3, '0')}"
      }
      if (studentDao.getByCode(code) != null) {
        error("Student ID '$code' already exists.")
      }
      val dupIdentity = studentDao.getByIdentity(cleanName, gradeClass.trim(), room.trim())
      if (dupIdentity != null) {
        error("Duplicate student already exists: $cleanName ($gradeClass, Room $room).")
      }
      val now = System.currentTimeMillis()
      val id = studentDao.insert(
        StudentEntity(
          studentCode = code,
          fullName = cleanName,
          gradeClass = gradeClass.trim(),
          groupName = groupName.trim(),
          room = room.trim(),
          dateAdded = DateUtils.today(),
          notes = notes.trim(),
          createdAt = now,
          updatedAt = now,
        )
      )
      auditLogDao.insert(
        AuditLogEntity(
          date = DateUtils.today(),
          studentId = id,
          studentName = cleanName,
          action = "STUDENT_ADDED",
          detail = "$code • $gradeClass • Room $room",
        )
      )
      id
    }
  }

  suspend fun updateStudent(student: StudentEntity): Result<Unit> {
    if (student.fullName.isBlank()) return Result.failure(IllegalArgumentException("Full name is required."))
    return runWriteTransaction {
      val otherWithCode = studentDao.getByCode(student.studentCode)
      if (otherWithCode != null && otherWithCode.id != student.id) {
        error("Student ID '${student.studentCode}' is already used by ${otherWithCode.fullName}.")
      }
      studentDao.update(student.copy(updatedAt = System.currentTimeMillis(), syncState = SyncStates.PENDING))
      auditLogDao.insert(
        AuditLogEntity(
          date = DateUtils.today(),
          studentId = student.id,
          studentName = student.fullName,
          action = "STUDENT_UPDATED",
          detail = "${student.studentCode} • ${student.gradeClass} • Room ${student.room}",
        )
      )
    }
  }

  suspend fun setStudentArchived(student: StudentEntity, archived: Boolean): Result<Unit> {
    return runWriteTransaction {
      studentDao.setArchived(student.id, archived, System.currentTimeMillis())
      auditLogDao.insert(
        AuditLogEntity(
          date = DateUtils.today(),
          studentId = student.id,
          studentName = student.fullName,
          action = if (archived) "STUDENT_ARCHIVED" else "STUDENT_RESTORED",
        )
      )
    }
  }

  suspend fun deleteStudent(student: StudentEntity): Result<Unit> {
    // Always create a safety backup BEFORE deleting records
    createBackupFile(type = "PRE_DELETE", note = "Before deleting ${student.fullName}")
    return runWriteTransaction {
      studentDao.deleteById(student.id)
      auditLogDao.insert(
        AuditLogEntity(
          date = DateUtils.today(),
          studentId = student.id,
          studentName = student.fullName,
          action = "STUDENT_DELETED",
          detail = student.studentCode,
        )
      )
    }
  }

  suspend fun importStudents(candidates: List<ImportCandidate>): Result<Int> {
    val selected = candidates.filter { it.selectedForImport }
    if (selected.isEmpty()) return Result.success(0)
    // Always create a safety backup BEFORE importing records
    createBackupFile(type = "PRE_IMPORT", note = "Before importing ${selected.size} students")
    return runWriteTransaction {
      val now = System.currentTimeMillis()
      val today = DateUtils.today()
      var inserted = 0
      for (c in selected) {
        if (studentDao.getByCode(c.studentCode) != null) continue
        if (studentDao.getByIdentity(c.fullName, c.gradeClass, c.room) != null) continue
        val id = studentDao.insertIgnore(
          StudentEntity(
            studentCode = c.studentCode.trim(),
            fullName = c.fullName.trim(),
            gradeClass = c.gradeClass.trim(),
            groupName = c.groupName.trim(),
            room = c.room.trim(),
            dateAdded = today,
            notes = c.notes.trim(),
            createdAt = now,
            updatedAt = now,
          )
        )
        if (id > 0L) inserted++
      }
      auditLogDao.insert(
        AuditLogEntity(
          date = today,
          action = "EXCEL_IMPORT",
          detail = "Imported $inserted new student(s) (merged safely)",
        )
      )
      inserted
    }
  }

  suspend fun saveSettings(updated: SettingsEntity): Result<Unit> {
    return runWriteTransaction {
      settingsDao.save(updated.copy(id = 1))
      auditLogDao.insert(
        AuditLogEntity(
          date = DateUtils.today(),
          action = "SETTINGS_SAVED",
          detail = "Lang: ${updated.language}, Theme: ${updated.themeMode}",
        )
      )
    }
  }

  suspend fun exportCurrentJson(): String = withContext(Dispatchers.IO) {
    BackupJsonCodec.encode(
      students = studentDao.getAllOnce(),
      attendance = attendanceDao.getAllOnce(),
      sessionDates = sessionDateDao.getAllOnce(),
      settings = settingsDao.getOnce() ?: SettingsEntity(),
      auditLogs = auditLogDao.getAllOnce(),
    )
  }

  suspend fun createBackupFile(type: String = "MANUAL", note: String = ""): Result<BackupLogEntity> {
    return withContext(Dispatchers.IO) {
      runCatching {
        val students = studentDao.getAllOnce()
        val attendance = attendanceDao.getAllOnce()
        val sessionDates = sessionDateDao.getAllOnce()
        val settings = settingsDao.getOnce() ?: SettingsEntity()
        val logs = auditLogDao.getAllOnce()

        val json = BackupJsonCodec.encode(students, attendance, sessionDates, settings, logs, reason = type)
        val ts = DateUtils.formatTimestampForFile()
        var fileName = "study_prep_${type.lowercase()}_$ts.json"
        var file = File(backupDir, fileName)
        var suffix = 1
        while (file.exists()) {
          fileName = "study_prep_${type.lowercase()}_${ts}_$suffix.json"
          file = File(backupDir, fileName)
          suffix++
        }
        file.writeText(json, Charsets.UTF_8)

        // Always mirror to public Documents/StudyPrep/Backups (Android 10+ scoped storage, zero permissions)
        val locations = mutableListOf<String>()
        val publicDocUri = writeToDocumentsBackups(fileName, json)
        if (publicDocUri != null) {
          locations.add("Documents/StudyPrep/Backups")
        }

        // Also mirror to user-selected SAF backup folder if configured
        if (settings.backupFolderUri.isNotBlank()) {
          val mirrored = writeToSafFolder(Uri.parse(settings.backupFolderUri), fileName, json)
          if (mirrored != null) locations.add("SAF folder")
        }

        val savedPath = if (locations.isEmpty()) {
          file.absolutePath
        } else {
          "${file.absolutePath} (+ ${locations.joinToString(", ")})"
        }

        val entry = BackupLogEntity(
          fileName = fileName,
          filePath = savedPath,
          createdAt = System.currentTimeMillis(),
          type = type,
          studentCount = students.size,
          attendanceCount = attendance.size,
          sizeBytes = file.length(),
          note = note,
        )
        backupLogDao.insert(entry)
        entry
      }
    }
  }

  private fun writeToDocumentsBackups(fileName: String, content: String): Uri? {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return null
    return try {
      val values = ContentValues().apply {
        put(MediaStore.MediaColumns.DISPLAY_NAME, fileName)
        put(MediaStore.MediaColumns.MIME_TYPE, "application/json")
        put(
          MediaStore.MediaColumns.RELATIVE_PATH,
          "${Environment.DIRECTORY_DOCUMENTS}/StudyPrep/Backups",
        )
        put(MediaStore.MediaColumns.IS_PENDING, 1)
      }
      val collection = MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
      val uri = context.contentResolver.insert(collection, values) ?: return null
      context.contentResolver.openOutputStream(uri)?.use { os ->
        os.write(content.toByteArray(Charsets.UTF_8))
      }
      val finalizeValues = ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }
      context.contentResolver.update(uri, finalizeValues, null, null)
      uri
    } catch (_: Exception) {
      null
    }
  }

  suspend fun prepareShareableBackupUri(existingLog: BackupLogEntity? = null): Result<Pair<Uri, String>> {
    return withContext(Dispatchers.IO) {
      runCatching {
        val targetFile: File
        if (existingLog != null) {
          val cleanPath = existingLog.filePath.substringBefore(" (+ ").trim()
          val candidate = File(cleanPath)
          if (candidate.exists()) {
            targetFile = candidate
          } else {
            val fresh = createBackupFile(type = "TRANSFER", note = "Created for phone-to-phone transfer").getOrThrow()
            targetFile = File(fresh.filePath.substringBefore(" (+ ").trim())
          }
        } else {
          val fresh = createBackupFile(type = "TRANSFER", note = "Created for phone-to-phone transfer").getOrThrow()
          targetFile = File(fresh.filePath.substringBefore(" (+ ").trim())
        }
        val uri = FileProvider.getUriForFile(
          context,
          "${context.packageName}.fileprovider",
          targetFile,
        )
        uri to targetFile.name
      }
    }
  }

  suspend fun prepareShareableExcelUri(startDate: String, endDate: String, focusDate: String): Result<Pair<Uri, String>> {
    return withContext(Dispatchers.IO) {
      runCatching {
        val exportsDir = File(context.cacheDir, "exports").apply { mkdirs() }
        val fileName = "StudyPrep_${startDate}_to_$endDate.xlsx"
        val outFile = File(exportsDir, fileName)
        outFile.outputStream().use { os ->
          XlsxExporter.exportWorkbook(
            outputStream = os,
            students = studentDao.getAllOnce(),
            allAttendance = attendanceDao.getAllOnce(),
            auditLogs = auditLogDao.getAllOnce(),
            settings = settingsDao.getOnce() ?: SettingsEntity(),
            focusDate = focusDate,
            startDate = startDate,
            endDate = endDate,
            departures = departureRecordDao.getAllOnce(),
            disruptions = disruptionRecordDao.getAllOnce(),
            schedules = departureScheduleDao.getAllOnce(),
            behaviorRecords = behaviorRecordDao.getAllOnce(),
            leaveRecords = leaveRecordDao.getAllOnce(),
          )
        }
        val uri = FileProvider.getUriForFile(
          context,
          "${context.packageName}.fileprovider",
          outFile,
        )
        uri to fileName
      }
    }
  }

  private fun writeToSafFolder(treeUri: Uri, fileName: String, content: String): Uri? {
    return try {
      val docId = DocumentsContract.getTreeDocumentId(treeUri)
      val parentUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, docId)
      val newUri = DocumentsContract.createDocument(
        context.contentResolver, parentUri, "application/json", fileName
      ) ?: return null
      context.contentResolver.openOutputStream(newUri)?.use { os ->
        os.write(content.toByteArray(Charsets.UTF_8))
      }
      newUri
    } catch (_: Exception) {
      null
    }
  }

  suspend fun checkAndRunDailyBackup() {
    val today = DateUtils.today()
    val settings = settingsDao.getOnce() ?: SettingsEntity()
    if (settings.lastAutoBackupDate != today) {
      val students = studentDao.getAllOnce()
      if (students.isNotEmpty() || attendanceDao.getAllOnce().isNotEmpty()) {
        createBackupFile(type = "DAILY", note = "Automatic daily backup ($today)")
      }
      settingsDao.save(settings.copy(lastAutoBackupDate = today))
    }
  }

  suspend fun restoreFromBackupJson(rawJson: String, mergeOnly: Boolean): Result<Pair<Int, Int>> {
    val parsed = BackupJsonCodec.decode(rawJson).getOrElse { return Result.failure(it) }
    // Always protect current data with a PRE_RESTORE backup before modifying anything
    createBackupFile(type = "PRE_RESTORE", note = if (mergeOnly) "Before merge restore" else "Before full restore")
    return runWriteTransaction {
      if (!mergeOnly) {
        attendanceDao.deleteAll()
        studentDao.deleteAll()
        sessionDateDao.deleteAll()
        auditLogDao.deleteAll()
      }

      val idMap = mutableMapOf<Long, Long>()
      var addedStudents = 0
      for (st in parsed.students) {
        val byCode = studentDao.getByCode(st.studentCode)
        val byIdentity = studentDao.getByIdentity(st.fullName, st.gradeClass, st.room)
        val existing = byCode ?: byIdentity
        if (existing != null) {
          idMap[st.id] = existing.id
        } else {
          val newId = studentDao.insert(st.copy(id = 0L))
          idMap[st.id] = newId
          addedStudents++
        }
      }

      var restoredAttendance = 0
      val batch = mutableListOf<AttendanceEntity>()
      for (att in parsed.attendance) {
        val mappedId = idMap[att.studentId] ?: run {
          val code = parsed.studentCodeByBackupId[att.studentId]
          if (!code.isNullOrBlank()) studentDao.getByCode(code)?.id else null
        } ?: continue
        batch.add(att.copy(id = 0L, studentId = mappedId))
        restoredAttendance++
      }
      if (batch.isNotEmpty()) {
        attendanceDao.upsertAll(batch)
      }

      parsed.sessionDates.forEach { sessionDateDao.insertIgnore(it) }
      if (!mergeOnly && parsed.settings != null) {
        val cur = settingsDao.getOnce() ?: SettingsEntity()
        settingsDao.save(parsed.settings.copy(id = 1, backupFolderUri = cur.backupFolderUri))
      }
      if (parsed.auditLogs.isNotEmpty()) {
        auditLogDao.insertAll(parsed.auditLogs)
      }
      auditLogDao.insert(
        AuditLogEntity(
          date = DateUtils.today(),
          action = if (mergeOnly) "BACKUP_MERGED" else "BACKUP_RESTORED",
          detail = "Students +$addedStudents, Attendance $restoredAttendance",
        )
      )
      addedStudents to restoredAttendance
    }
  }

  suspend fun restoreFromBackupLog(log: BackupLogEntity, mergeOnly: Boolean): Result<Pair<Int, Int>> {
    return withContext(Dispatchers.IO) {
      val cleanPath = log.filePath.substringBefore(" (+ ").trim()
      val file = File(cleanPath)
      if (!file.exists()) {
        return@withContext Result.failure(IllegalStateException("Backup file not found: ${log.fileName}"))
      }
      restoreFromBackupJson(file.readText(Charsets.UTF_8), mergeOnly)
    }
  }

  suspend fun deleteBackupLog(log: BackupLogEntity) {
    withContext(Dispatchers.IO) {
      val cleanPath = log.filePath.substringBefore(" (+ ").trim()
      File(cleanPath).takeIf { it.exists() }?.delete()
      backupLogDao.deleteById(log.id)
    }
  }

  // --- Departure Schedules (Admin-controlled, Mon–Sun Morning/Evening) ---

  suspend fun saveDepartureSchedule(
    dayOfWeek: Int,
    session: DepartureSession,
    scheduledTime: String,
    updatedByName: String,
    isEnabled: Boolean = true,
  ): Result<DepartureScheduleEntity> {
    val cleanTime = scheduledTime.trim()
    if (!DepartureScheduleCalculator.isValidTime(cleanTime)) {
      return Result.failure(IllegalArgumentException("Use 24-hour time format HH:mm (e.g., 07:10)."))
    }
    if (dayOfWeek !in 1..7) {
      return Result.failure(IllegalArgumentException("Day of week must be 1 (Mon) to 7 (Sun)."))
    }
    return runWriteTransaction {
      val existing = departureScheduleDao.getForDayAndSession(dayOfWeek, session.code)
      val entity = DepartureScheduleEntity(
        id = DepartureScheduleCalculator.scheduleId(dayOfWeek, session),
        dayOfWeek = dayOfWeek,
        session = session.code,
        scheduledTime = cleanTime,
        updatedAt = System.currentTimeMillis(),
        updatedByName = updatedByName,
        remoteId = existing?.remoteId,
        syncState = SyncStates.PENDING,
        isEnabled = isEnabled,
      )
      departureScheduleDao.upsert(entity)
      auditLogDao.insert(
        AuditLogEntity(
          date = DateUtils.today(),
          action = "DEPARTURE_SCHEDULE_UPDATED",
          previousStatus = "${existing?.scheduledTime.orEmpty()} (${if (existing?.isEnabled != false) "on" else "off"})",
          newStatus = "$cleanTime (${if (isEnabled) "on" else "off"})",
          detail = "${DepartureScheduleCalculator.dayName(dayOfWeek)} ${session.code} -> $cleanTime",
        )
      )
      entity
    }
  }

  suspend fun applyDepartureScheduleToDays(
    daysOfWeek: List<Int>,
    session: DepartureSession,
    scheduledTime: String,
    isEnabled: Boolean,
    updatedByName: String,
  ): Result<Int> {
    val cleanTime = scheduledTime.trim()
    if (!DepartureScheduleCalculator.isValidTime(cleanTime)) {
      return Result.failure(IllegalArgumentException("Use 24-hour time format HH:mm (e.g., 07:10)."))
    }
    val validDays = daysOfWeek.filter { it in 1..7 }.distinct()
    if (validDays.isEmpty()) {
      return Result.failure(IllegalArgumentException("Select at least one day."))
    }
    return runWriteTransaction {
      val now = System.currentTimeMillis()
      for (day in validDays) {
        val existing = departureScheduleDao.getForDayAndSession(day, session.code)
        departureScheduleDao.upsert(
          DepartureScheduleEntity(
            id = DepartureScheduleCalculator.scheduleId(day, session),
            dayOfWeek = day,
            session = session.code,
            scheduledTime = cleanTime,
            updatedAt = now,
            updatedByName = updatedByName,
            remoteId = existing?.remoteId,
            syncState = SyncStates.PENDING,
            isEnabled = isEnabled,
          )
        )
      }
      auditLogDao.insert(
        AuditLogEntity(
          date = DateUtils.today(),
          action = "DEPARTURE_SCHEDULE_BULK_UPDATED",
          newStatus = "$cleanTime (${if (isEnabled) "on" else "off"})",
          detail = "${session.code} applied to days ${validDays.joinToString(",")}",
        )
      )
      validDays.size
    }
  }

  // --- Morning & Evening Dormitory Departure Records (Дермондагон) ---

  suspend fun recordDeparture(
    student: StudentEntity,
    date: String,
    session: DepartureSession,
    actualTime: String,
    reason: String = "",
    notes: String = "",
    recordedById: String = "",
    recordedByName: String = "",
    existingId: Long = 0L,
    finalizeNow: Boolean = true,
  ): Result<DepartureRecordEntity> {
    val cleanActual = actualTime.trim()
    if (!DateUtils.isValidDate(date)) {
      return Result.failure(IllegalArgumentException("Invalid date format (YYYY-MM-DD)."))
    }
    if (!DepartureScheduleCalculator.isValidTime(cleanActual)) {
      return Result.failure(IllegalArgumentException("Use 24-hour time format HH:mm (e.g., 07:23)."))
    }
    return runWriteTransaction {
      val existing = if (existingId > 0L) departureRecordDao.getById(existingId) else null
      if (existing?.isFinalized == true) {
        error("This departure record is finalized and cannot be edited or deleted.")
      }
      // Enforce NO duplicate departure records for same (studentId, date, session)
      if (existing == null) {
        val dup = departureRecordDao.getByStudentDateSession(student.id, date, session.code)
        if (dup != null) {
          error("${student.fullName} is already recorded for ${session.code.lowercase()} departure on $date.")
        }
      }
      // Snapshot scheduled time at initial creation so future schedule edits NEVER alter history!
      val scheduledSnapshot = existing?.scheduledTime ?: run {
        val dow = DepartureScheduleCalculator.dayOfWeekFromIsoDate(date)
        departureScheduleDao.getForDayAndSession(dow, session.code)?.scheduledTime
          ?: if (session == DepartureSession.MORNING) "07:00" else "21:00"
      }
      val lateMins = DepartureScheduleCalculator.computeLateMinutes(scheduledSnapshot, cleanActual)
      val now = System.currentTimeMillis()
      val entity = DepartureRecordEntity(
        id = existing?.id ?: 0L,
        clientRecordId = existing?.clientRecordId ?: UUID.randomUUID().toString(),
        studentId = student.id,
        date = date,
        session = session.code,
        scheduledTime = scheduledSnapshot,
        actualTime = cleanActual,
        lateMinutes = lateMins,
        reason = reason.trim(),
        notes = notes.trim(),
        recordedById = recordedById.ifBlank { existing?.recordedById.orEmpty() },
        recordedByName = recordedByName.ifBlank { existing?.recordedByName.orEmpty() },
        recordedAtLocal = existing?.recordedAtLocal ?: now,
        serverSyncedAt = existing?.serverSyncedAt ?: 0L,
        isFinalized = finalizeNow,
        finalizedAt = if (finalizeNow) now else 0L,
        remoteId = existing?.remoteId,
        syncState = SyncStates.PENDING,
        updatedAt = now,
      )
      val insertedId = departureRecordDao.upsert(entity)
      auditLogDao.insert(
        AuditLogEntity(
          date = date,
          studentId = student.id,
          studentName = student.fullName,
          action = if (finalizeNow) "DEPARTURE_FINALIZED" else "DEPARTURE_RECORDED",
          newStatus = "${lateMins}m",
          detail = "${session.code} sched=$scheduledSnapshot actual=$cleanActual (${lateMins}m) ${reason.trim()}".trim(),
        )
      )
      entity.copy(id = if (entity.id > 0L) entity.id else insertedId)
    }
  }

  suspend fun finalizeDepartureRecord(record: DepartureRecordEntity): Result<Unit> {
    return runWriteTransaction {
      val current = departureRecordDao.getById(record.id) ?: error("Departure record not found.")
      if (current.isFinalized) return@runWriteTransaction
      val now = System.currentTimeMillis()
      departureRecordDao.finalizeById(current.id, now, now)
      auditLogDao.insert(
        AuditLogEntity(
          date = current.date,
          studentId = current.studentId,
          action = "DEPARTURE_FINALIZED",
          detail = "${current.session} actual=${current.actualTime} late=${current.lateMinutes}m",
        )
      )
    }
  }

  suspend fun deleteDepartureRecord(record: DepartureRecordEntity): Result<Unit> {
    return runWriteTransaction {
      val current = departureRecordDao.getById(record.id) ?: return@runWriteTransaction
      if (current.isFinalized) {
        error("This departure record is finalized and cannot be deleted.")
      }
      departureRecordDao.deleteUnfinalizedById(current.id)
      auditLogDao.insert(
        AuditLogEntity(
          date = current.date,
          studentId = current.studentId,
          action = "DEPARTURE_DELETED",
          detail = "${current.session} actual=${current.actualTime}",
        )
      )
    }
  }

  // --- Study Preparation Disruptions: X (Халал расондан) ---
  // Strictly separate from attendance status; a present student CAN receive X!

  suspend fun recordDisruption(
    student: StudentEntity,
    date: String,
    shift: Int,
    period: Int,
    reason: String = "",
    notes: String = "",
    recordedById: String = "",
    recordedByName: String = "",
    finalizeNow: Boolean = false,
  ): Result<DisruptionRecordEntity> {
    if (!DateUtils.isValidDate(date)) {
      return Result.failure(IllegalArgumentException("Invalid date format (YYYY-MM-DD)."))
    }
    return runWriteTransaction {
      val now = System.currentTimeMillis()
      val entity = DisruptionRecordEntity(
        clientRecordId = UUID.randomUUID().toString(),
        studentId = student.id,
        date = date,
        shift = shift.coerceIn(1, 2),
        period = period.coerceIn(1, 3),
        reason = reason.trim(),
        notes = notes.trim(),
        recordedById = recordedById,
        recordedByName = recordedByName,
        recordedAtLocal = now,
        isFinalized = finalizeNow,
        finalizedAt = if (finalizeNow) now else 0L,
        syncState = SyncStates.PENDING,
        updatedAt = now,
      )
      val id = disruptionRecordDao.upsert(entity)
      auditLogDao.insert(
        AuditLogEntity(
          date = date,
          shift = shift,
          period = period,
          studentId = student.id,
          studentName = student.fullName,
          action = if (finalizeNow) "DISRUPTION_FINALIZED" else "DISRUPTION_RECORDED",
          newStatus = "X",
          detail = reason.trim().ifBlank { "Study prep disruption (Халал расондан)" },
        )
      )
      entity.copy(id = id)
    }
  }

  suspend fun finalizeDisruptionRecord(record: DisruptionRecordEntity): Result<Unit> {
    return runWriteTransaction {
      val current = disruptionRecordDao.getById(record.id) ?: error("Disruption record not found.")
      if (current.isFinalized) return@runWriteTransaction
      val now = System.currentTimeMillis()
      disruptionRecordDao.finalizeById(current.id, now, now)
      auditLogDao.insert(
        AuditLogEntity(
          date = current.date,
          shift = current.shift,
          period = current.period,
          studentId = current.studentId,
          action = "DISRUPTION_FINALIZED",
          newStatus = "X",
          detail = current.reason.ifBlank { "Disruption finalized" },
        )
      )
    }
  }

  suspend fun deleteDisruptionRecord(record: DisruptionRecordEntity): Result<Unit> {
    return runWriteTransaction {
      val current = disruptionRecordDao.getById(record.id) ?: return@runWriteTransaction
      if (current.isFinalized) {
        error("This disruption record is finalized and cannot be deleted.")
      }
      disruptionRecordDao.deleteUnfinalizedById(current.id)
      auditLogDao.insert(
        AuditLogEntity(
          date = current.date,
          shift = current.shift,
          period = current.period,
          studentId = current.studentId,
          action = "DISRUPTION_DELETED",
          previousStatus = "X",
        )
      )
    }
  }

  // --- Parent Contacts (Admin-only edit, never exported in general reports) ---

  suspend fun updateStudentParentContacts(
    studentId: Long,
    fatherName: String,
    fatherPhone: String,
    motherName: String,
    motherPhone: String,
    emergencyContactName: String,
    emergencyContactPhone: String,
    emergencyContactRelation: String,
    isAdmin: Boolean,
  ): Result<Unit> {
    if (!isAdmin) {
      return Result.failure(SecurityException("Only administrators can edit parent contact information."))
    }
    if (!PhoneValidator.isValid(fatherPhone) ||
      !PhoneValidator.isValid(motherPhone) ||
      !PhoneValidator.isValid(emergencyContactPhone)
    ) {
      return Result.failure(IllegalArgumentException("Enter valid phone numbers (e.g., +992901234567)."))
    }
    return runWriteTransaction {
      val now = System.currentTimeMillis()
      studentDao.updateParentContacts(
        id = studentId,
        fatherName = fatherName.trim(),
        fatherPhone = PhoneValidator.normalize(fatherPhone),
        motherName = motherName.trim(),
        motherPhone = PhoneValidator.normalize(motherPhone),
        emergencyContactName = emergencyContactName.trim(),
        emergencyContactPhone = PhoneValidator.normalize(emergencyContactPhone),
        emergencyContactRelation = emergencyContactRelation.trim(),
        updatedAt = now,
      )
      // Audit log intentionally omits phone numbers to prevent PII leakage
      auditLogDao.insert(
        AuditLogEntity(
          date = DateUtils.today(),
          studentId = studentId,
          action = "PARENT_CONTACTS_UPDATED",
          detail = "Emergency/parent contact metadata updated by Admin",
        )
      )
    }
  }

  // --- Student Behavior Journal (Дафтари рафтор) ---

  suspend fun saveBehaviorCategory(
    category: BehaviorCategoryEntity,
    isAdmin: Boolean,
  ): Result<BehaviorCategoryEntity> {
    if (!isAdmin) {
      return Result.failure(SecurityException("Only administrators can manage behavior categories."))
    }
    if (category.nameEn.isBlank() && category.nameTj.isBlank()) {
      return Result.failure(IllegalArgumentException("Category name is required."))
    }
    return runWriteTransaction {
      val clean = category.copy(
        id = category.id.ifBlank { "custom_${UUID.randomUUID().toString().take(8)}" },
        code = category.code.trim().uppercase().ifBlank { "CAT_${System.currentTimeMillis() % 10000}" },
        nameEn = category.nameEn.trim().ifBlank { category.nameTj.trim() },
        nameTj = category.nameTj.trim().ifBlank { category.nameEn.trim() },
        classification = BehaviorClassification.fromCode(category.classification).code,
        syncState = SyncStates.PENDING,
        updatedAt = System.currentTimeMillis(),
      )
      behaviorCategoryDao.upsert(clean)
      auditLogDao.insert(
        AuditLogEntity(
          date = DateUtils.today(),
          action = "BEHAVIOR_CATEGORY_SAVED",
          newStatus = if (clean.isEnabled) "ENABLED" else "DISABLED",
          detail = "${clean.classification}: ${clean.nameTj}",
        )
      )
      clean
    }
  }

  suspend fun recordBehavior(
    student: StudentEntity,
    category: BehaviorCategoryEntity,
    date: String,
    incidentTime: String,
    notes: String = "",
    recordedById: String = "",
    recordedByName: String = "",
  ): Result<BehaviorRecordEntity> {
    if (!DateUtils.isValidDate(date)) {
      return Result.failure(IllegalArgumentException("Invalid date format (YYYY-MM-DD)."))
    }
    val cleanTime = incidentTime.trim().ifBlank { DateUtils.currentHhMmDushanbe() }
    if (!DepartureScheduleCalculator.isValidTime(cleanTime)) {
      return Result.failure(IllegalArgumentException("Use 24-hour time format HH:mm."))
    }
    return runWriteTransaction {
      val now = System.currentTimeMillis()
      val labelSnapshot = category.nameTj.ifBlank { category.nameEn }
      val record = BehaviorRecordEntity(
        clientRecordId = UUID.randomUUID().toString(),
        studentId = student.id,
        categoryId = category.id,
        categoryLabel = labelSnapshot,
        classification = BehaviorClassification.fromCode(category.classification).code,
        date = date,
        incidentTime = cleanTime,
        notes = notes.trim(),
        recordedById = recordedById,
        recordedByName = recordedByName,
        recordedAtLocal = now,
        isFinalized = true, // Teachers cannot edit/delete finalized behavior records
        syncState = SyncStates.PENDING,
        updatedAt = now,
      )
      val id = behaviorRecordDao.upsert(record)
      auditLogDao.insert(
        AuditLogEntity(
          date = date,
          studentId = student.id,
          studentName = student.fullName,
          action = "BEHAVIOR_RECORDED",
          newStatus = record.classification,
          detail = "$labelSnapshot @ $cleanTime ${notes.trim()}".trim(),
        )
      )
      record.copy(id = id)
    }
  }

  suspend fun adminVoidBehaviorRecord(
    recordId: Long,
    reason: String,
    adminName: String,
    isAdmin: Boolean,
  ): Result<Unit> {
    if (!isAdmin) {
      return Result.failure(SecurityException("Only administrators can void behavior records."))
    }
    if (reason.trim().length < 3) {
      return Result.failure(IllegalArgumentException("Please enter a reason for voiding this record."))
    }
    return runWriteTransaction {
      val current = behaviorRecordDao.getById(recordId) ?: error("Behavior record not found.")
      val now = System.currentTimeMillis()
      behaviorRecordDao.voidRecord(recordId, reason.trim(), adminName, now, now)
      auditLogDao.insert(
        AuditLogEntity(
          date = current.date,
          studentId = current.studentId,
          action = "BEHAVIOR_VOIDED",
          previousStatus = current.categoryLabel,
          newStatus = "VOIDED",
          detail = "Reason: ${reason.trim()} (by $adminName)",
        )
      )
    }
  }

  suspend fun adminAddBehaviorCorrection(
    recordId: Long,
    correctionNotes: String,
    adminName: String,
    isAdmin: Boolean,
  ): Result<Unit> {
    if (!isAdmin) {
      return Result.failure(SecurityException("Only administrators can add documented corrections."))
    }
    if (correctionNotes.trim().length < 3) {
      return Result.failure(IllegalArgumentException("Correction note cannot be empty."))
    }
    return runWriteTransaction {
      val current = behaviorRecordDao.getById(recordId) ?: error("Behavior record not found.")
      val now = System.currentTimeMillis()
      val merged = if (current.correctionNotes.isBlank()) {
        correctionNotes.trim()
      } else {
        "${current.correctionNotes}\n• ${correctionNotes.trim()}"
      }
      behaviorRecordDao.addCorrection(recordId, merged, adminName, now, now)
      auditLogDao.insert(
        AuditLogEntity(
          date = current.date,
          studentId = current.studentId,
          action = "BEHAVIOR_CORRECTED",
          previousStatus = current.categoryLabel,
          newStatus = "CORRECTED",
          detail = "${correctionNotes.trim()} (by $adminName)",
        )
      )
    }
  }

  // --- Student Leave Recording (On Leave status tracking) ---

  suspend fun recordLeave(
    student: StudentEntity,
    startDate: String,
    expectedReturnDate: String,
    reason: String = "",
    recordedById: String = "",
    recordedByName: String = "",
  ): Result<LeaveRecordEntity> {
    if (!DateUtils.isValidDate(startDate) || !DateUtils.isValidDate(expectedReturnDate)) {
      return Result.failure(IllegalArgumentException("Use valid YYYY-MM-DD dates."))
    }
    if (expectedReturnDate < startDate) {
      return Result.failure(IllegalArgumentException("Expected return date cannot be before start date."))
    }
    return runWriteTransaction {
      val now = System.currentTimeMillis()
      val entity = LeaveRecordEntity(
        clientRecordId = UUID.randomUUID().toString(),
        studentId = student.id,
        startDate = startDate,
        expectedReturnDate = expectedReturnDate,
        reason = reason.trim(),
        recordedById = recordedById,
        recordedByName = recordedByName,
        recordedAtLocal = now,
        syncState = SyncStates.PENDING,
        updatedAt = now,
      )
      val id = leaveRecordDao.upsert(entity)
      auditLogDao.insert(
        AuditLogEntity(
          date = startDate,
          studentId = student.id,
          studentName = student.fullName,
          action = "LEAVE_RECORDED",
          newStatus = "LEAVE",
          detail = "$startDate -> $expectedReturnDate ${reason.trim()}".trim(),
        )
      )
      entity.copy(id = id)
    }
  }

  suspend fun markLeaveReturned(leaveId: Long, actualReturnDate: String): Result<Unit> {
    if (!DateUtils.isValidDate(actualReturnDate)) {
      return Result.failure(IllegalArgumentException("Use valid YYYY-MM-DD return date."))
    }
    return runWriteTransaction {
      val current = leaveRecordDao.getById(leaveId) ?: error("Leave record not found.")
      leaveRecordDao.markReturned(leaveId, actualReturnDate, System.currentTimeMillis())
      auditLogDao.insert(
        AuditLogEntity(
          date = actualReturnDate,
          studentId = current.studentId,
          action = "LEAVE_RETURNED",
          newStatus = "RETURNED",
          detail = "Returned on $actualReturnDate",
        )
      )
    }
  }

  // --- Alert Rules & Automatic Admin Notifications (Огоҳиҳо) ---

  suspend fun saveAlertRule(rule: AlertRuleEntity, isAdmin: Boolean): Result<AlertRuleEntity> {
    if (!isAdmin) {
      return Result.failure(SecurityException("Only administrators can configure alert rules."))
    }
    if (rule.threshold < 1) {
      return Result.failure(IllegalArgumentException("Threshold must be at least 1."))
    }
    return runWriteTransaction {
      val updated = rule.copy(
        syncState = SyncStates.PENDING,
        updatedAt = System.currentTimeMillis(),
      )
      alertRuleDao.upsert(updated)
      auditLogDao.insert(
        AuditLogEntity(
          date = DateUtils.today(),
          action = "ALERT_RULE_UPDATED",
          newStatus = if (updated.isEnabled) "ON" else "OFF",
          detail = "${updated.title}: >=${updated.threshold} (${updated.period})",
        )
      )
      updated
    }
  }

  suspend fun evaluateAlertsNow(anchorDate: String = DateUtils.today()): List<AdminNotificationEntity> {
    return withContext(Dispatchers.IO) {
      val rules = alertRuleDao.getAllOnce()
      val students = studentDao.getAllOnce()
      val attendance = attendanceDao.getAllOnce()
      val departures = departureRecordDao.getAllOnce()
      val disruptions = disruptionRecordDao.getAllOnce()
      val behaviors = behaviorRecordDao.getAllOnce()

      val candidates = AlertEvaluator.evaluateAlerts(
        anchorDate = anchorDate,
        rules = rules,
        students = students,
        attendance = attendance,
        departures = departures,
        disruptions = disruptions,
        behaviors = behaviors,
      )
      val newlyInserted = mutableListOf<AdminNotificationEntity>()
      for (candidate in candidates) {
        val insertedId = adminNotificationDao.insertIgnore(candidate)
        if (insertedId > 0L) {
          newlyInserted.add(candidate.copy(id = insertedId))
        }
      }
      newlyInserted
    }
  }

  suspend fun setNotificationRead(id: Long, isRead: Boolean) {
    withContext(Dispatchers.IO) {
      adminNotificationDao.setRead(id, isRead)
    }
  }

  suspend fun markAllNotificationsRead() {
    withContext(Dispatchers.IO) {
      adminNotificationDao.markAllRead()
    }
  }

  /**
   * Clears cached sensitive student/profile/notification data on sign-out or account switch
   * ONLY when there are no unsynced local mutations that would be lost.
   * Returns true if cache was wiped, or false if pending local edits were preserved safely.
   */
  suspend fun clearCachedAccountDataSafely(): Boolean = withContext(Dispatchers.IO) {
    val hasPending = studentDao.getPendingSync().isNotEmpty() ||
      attendanceDao.getPendingSync().isNotEmpty() ||
      departureRecordDao.getPendingSync().isNotEmpty() ||
      disruptionRecordDao.getPendingSync().isNotEmpty() ||
      behaviorRecordDao.getPendingSync().isNotEmpty() ||
      leaveRecordDao.getPendingSync().isNotEmpty()

    database.cachedProfileDao().clearAll()
    database.cachedAssignmentDao().clearAll()
    database.cachedRoomDao().clearAll()
    database.cachedServerAuditDao().clearAll()
    if (!hasPending) {
      adminNotificationDao.deleteAll()
    }
    !hasPending
  }
}


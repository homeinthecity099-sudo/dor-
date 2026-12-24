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
import com.example.domain.AttendanceStatus
import com.example.domain.DateUtils
import com.example.domain.ImportCandidate
import com.example.domain.UndoSnapshot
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
              clientUpdatedAt = System.currentTimeMillis(),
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
            updatedAt = System.currentTimeMillis(),
            remoteId = previous?.remoteId,
            recordedById = recordedById.ifBlank { previous?.recordedById.orEmpty() },
            recordedByName = recordedByName.ifBlank { previous?.recordedByName.orEmpty() },
            syncState = SyncStates.PENDING,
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
}

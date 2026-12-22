package com.example.ui

import android.app.Application
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.cloud.SessionStore
import com.example.cloud.SupabaseClient
import com.example.cloud.SyncManager
import com.example.cloud.UserRole
import com.example.cloud.UserSession
import com.example.data.AppDatabase
import com.example.data.AttendanceEntity
import com.example.data.AuditLogEntity
import com.example.data.BackupLogEntity
import com.example.data.CachedAssignmentEntity
import com.example.data.CachedProfileEntity
import com.example.data.CachedRoomEntity
import com.example.data.DatabaseHealth
import com.example.data.SessionDateEntity
import com.example.data.SettingsEntity
import com.example.data.StudentEntity
import com.example.data.StudyPrepRepository
import com.example.data.SyncStates
import com.example.domain.AppDestination
import com.example.domain.AttendanceCalculator
import com.example.domain.AttendanceKey
import com.example.domain.AttendanceStatus
import com.example.domain.BackupPreview
import com.example.domain.DateUtils
import com.example.domain.ImportCandidate
import com.example.domain.ImportPreviewResult
import com.example.domain.StringsI18n
import com.example.domain.UiStrings
import com.example.io.BackupJsonCodec
import com.example.io.SpreadsheetImporter
import com.example.io.XlsxExporter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class StudyPrepUiState(
  val destination: AppDestination = AppDestination.DASHBOARD,
  val selectedDate: String = DateUtils.today(),
  val selectedShift: Int = 1,
  val students: List<StudentEntity> = emptyList(),
  val allStudentsUnscoped: List<StudentEntity> = emptyList(),
  val attendance: List<AttendanceEntity> = emptyList(),
  val attendanceMap: Map<AttendanceKey, AttendanceEntity> = emptyMap(),
  val sessionDates: List<SessionDateEntity> = emptyList(),
  val allDates: List<String> = listOf(DateUtils.today()),
  val settings: SettingsEntity = SettingsEntity(),
  val backupLogs: List<BackupLogEntity> = emptyList(),
  val auditLogs: List<AuditLogEntity> = emptyList(),
  val health: DatabaseHealth = DatabaseHealth(),
  val canUndo: Boolean = false,
  val strings: UiStrings = StringsI18n.english,
  val importPreview: ImportPreviewResult? = null,
  val backupPreview: BackupPreview? = null,
  val session: UserSession? = null,
  val profiles: List<CachedProfileEntity> = emptyList(),
  val rooms: List<CachedRoomEntity> = emptyList(),
  val assignments: List<CachedAssignmentEntity> = emptyList(),
  val authLoading: Boolean = false,
  val authError: String? = null,
) {
  val activeStudents: List<StudentEntity>
    get() = students.filter { !it.isArchived }

  val isTeacherRestricted: Boolean
    get() = session != null && session.role == UserRole.TEACHER

  val availableClasses: List<String>
    get() = allStudentsUnscoped.mapNotNull { it.gradeClass.trim().takeIf(String::isNotEmpty) }.distinct().sorted()

  val availableRooms: List<String>
    get() = (allStudentsUnscoped.mapNotNull { it.room.trim().takeIf(String::isNotEmpty) } + rooms.map { it.roomNumber })
      .distinct().sorted()

  val availableGroups: List<String>
    get() = allStudentsUnscoped.mapNotNull { it.groupName.trim().takeIf(String::isNotEmpty) }.distinct().sorted()
}

class StudyPrepViewModel(application: Application) : AndroidViewModel(application) {
  private val database = AppDatabase.getInstance(application)
  private val repository = StudyPrepRepository(application, database)
  private val supabase = SupabaseClient()
  private val sessionStore = SessionStore(application)
  private val syncManager = SyncManager(application, database, supabase, sessionStore, viewModelScope)

  private val _destination = MutableStateFlow(AppDestination.DASHBOARD)
  private val _selectedDate = MutableStateFlow(DateUtils.today())
  private val _selectedShift = MutableStateFlow(1)
  private val _importPreview = MutableStateFlow<ImportPreviewResult?>(null)
  private val _backupPreview = MutableStateFlow<BackupPreview?>(null)
  private val _authLoading = MutableStateFlow(false)
  private val _authError = MutableStateFlow<String?>(null)

  private val _messages = MutableSharedFlow<String>(extraBufferCapacity = 10)
  val messages: SharedFlow<String> = _messages.asSharedFlow()

  private val baseData = combine(
    repository.students,
    repository.attendance,
    repository.sessionDates,
    repository.settings,
  ) { students, attendance, dates, settings ->
    Quad(students, attendance, dates, settings)
  }

  private val metaData = combine(
    repository.backupLogs,
    repository.auditLogs,
    repository.health,
    repository.canUndo,
  ) { backupLogs, auditLogs, health, canUndo ->
    QuadMeta(backupLogs, auditLogs, health, canUndo)
  }

  private val cloudData = combine(
    sessionStore.session,
    syncManager.status,
    repository.cachedProfiles,
    repository.cachedRooms,
    repository.cachedAssignments,
  ) { session, syncStatus, profiles, rooms, assignments ->
    CloudState(session, syncStatus, profiles, rooms, assignments)
  }

  private val navData = combine(
    _destination,
    _selectedDate,
    _selectedShift,
    _importPreview,
    _backupPreview,
  ) { dest, date, shift, importPrev, backupPrev ->
    NavState(dest, date, shift, importPrev, backupPrev)
  }

  private val authUiData = combine(_authLoading, _authError) { loading, err -> loading to err }

  val uiState: StateFlow<StudyPrepUiState> = combine(baseData, metaData, cloudData, navData, authUiData) { base, meta, cloud, nav, authUi ->
    val allDates = AttendanceCalculator.collectDistinctDates(
      sessionDates = base.dates.map { it.date },
      records = base.attendance,
      fallbackDate = nav.date,
    )
    // Role-based scoping: Teachers see only assigned students; Admins and offline local users see all.
    val visibleStudents = if (cloud.session != null && cloud.session.role == UserRole.TEACHER) {
      AttendanceCalculator.filterStudentsForTeacher(base.students, cloud.assignments, cloud.session.userId)
    } else {
      base.students
    }
    val pendingCount = base.students.count { it.syncState != SyncStates.SYNCED } +
      base.attendance.count { it.syncState != SyncStates.SYNCED }

    val enrichedHealth = meta.health.copy(
      isSyncing = cloud.syncStatus.isSyncing,
      isOnline = cloud.syncStatus.isOnline,
      pendingSyncCount = pendingCount,
      lastSyncedAt = maxOf(cloud.syncStatus.lastSyncedAt, base.settings.lastSyncedAt),
      syncError = cloud.syncStatus.lastError ?: base.settings.lastSyncError.takeIf(String::isNotBlank),
    )

    StudyPrepUiState(
      destination = nav.dest,
      selectedDate = nav.date,
      selectedShift = nav.shift,
      students = visibleStudents,
      allStudentsUnscoped = base.students,
      attendance = base.attendance,
      attendanceMap = AttendanceCalculator.buildAttendanceMap(base.attendance),
      sessionDates = base.dates,
      allDates = allDates,
      settings = base.settings,
      backupLogs = meta.backupLogs,
      auditLogs = meta.auditLogs,
      health = enrichedHealth,
      canUndo = meta.canUndo,
      strings = StringsI18n.forLanguage(base.settings.language),
      importPreview = nav.importPreview,
      backupPreview = nav.backupPreview,
      session = cloud.session,
      profiles = cloud.profiles,
      rooms = cloud.rooms,
      assignments = cloud.assignments,
      authLoading = authUi.first,
      authError = authUi.second,
    )
  }.stateIn(
    scope = viewModelScope,
    started = SharingStarted.WhileSubscribed(5000),
    initialValue = StudyPrepUiState(),
  )

  init {
    viewModelScope.launch {
      repository.ensureInitialized()
      syncManager.startMonitoring()
      if (sessionStore.getCurrent() != null) {
        syncManager.syncNow()
      }
    }
  }

  override fun onCleared() {
    syncManager.stopMonitoring()
    super.onCleared()
  }

  fun navigateTo(destination: AppDestination) {
    _destination.value = destination
  }

  fun selectDate(date: String) {
    if (DateUtils.isValidDate(date)) {
      _selectedDate.value = date
      viewModelScope.launch { repository.createSessionDate(date) }
    }
  }

  fun selectShift(shift: Int) {
    _selectedShift.value = shift.coerceIn(1, 2)
  }

  fun createNewDate(date: String, note: String = "") {
    viewModelScope.launch {
      repository.createSessionDate(date, note)
        .onSuccess {
          _selectedDate.value = date
          emit("Date $date ready.")
        }
        .onFailure { emit(it.message ?: "Invalid date.") }
    }
  }

  // --- Supabase Auth & Sync ---

  fun signIn(email: String, password: String) {
    viewModelScope.launch {
      _authLoading.value = true
      _authError.value = null
      supabase.signIn(email, password)
        .onSuccess { session ->
          sessionStore.save(session)
          _authLoading.value = false
          emit("Signed in as ${session.fullName} (${session.role.name}).")
          syncManager.syncNow()
        }
        .onFailure { err ->
          _authLoading.value = false
          _authError.value = err.message ?: "Sign in failed."
        }
    }
  }

  fun signUpTeacher(fullName: String, email: String, password: String) {
    viewModelScope.launch {
      _authLoading.value = true
      _authError.value = null
      supabase.signUpTeacher(email, password, fullName)
        .onSuccess { session ->
          _authLoading.value = false
          if (session != null) {
            sessionStore.save(session)
            emit("Teacher account created and signed in.")
            syncManager.syncNow()
          } else {
            emit("Account created! Confirm your email, then sign in.")
          }
        }
        .onFailure { err ->
          _authLoading.value = false
          _authError.value = err.message ?: "Registration failed."
        }
    }
  }

  fun signOut() {
    viewModelScope.launch {
      val token = sessionStore.getCurrent()?.accessToken
      if (!token.isNullOrBlank()) {
        supabase.signOut(token)
      }
      sessionStore.clear()
      _authError.value = null
      emit("Signed out. All local SQLite records remain safe on this device.")
    }
  }

  fun clearAuthError() {
    _authError.value = null
  }

  fun syncNow() {
    viewModelScope.launch {
      syncManager.syncNow()
        .onSuccess { msg -> emit(msg) }
        .onFailure { err -> emit(err.message ?: "Sync failed.") }
    }
  }

  private fun triggerBackgroundSyncIfOnline() {
    if (sessionStore.getCurrent() != null && syncManager.status.value.isOnline) {
      viewModelScope.launch { syncManager.syncNow() }
    }
  }

  // --- Admin Management (Rooms, Teachers, Roles, Assignments) ---

  fun saveRoom(roomNumber: String, floor: String, capacity: Int, notes: String) {
    viewModelScope.launch {
      val session = syncManager.getValidSession().getOrElse { emit(it.message ?: "Sign in required."); return@launch }
      if (session.role != UserRole.ADMIN) { emit("Admin access required."); return@launch }
      supabase.upsertRoom(session.accessToken, roomNumber, floor, capacity, notes)
        .onSuccess {
          emit("Room $roomNumber saved.")
          syncManager.syncNow()
        }
        .onFailure { emit("Failed to save room: ${it.message}") }
    }
  }

  fun deleteRoom(room: CachedRoomEntity) {
    viewModelScope.launch {
      val session = syncManager.getValidSession().getOrElse { emit(it.message ?: "Sign in required."); return@launch }
      if (session.role != UserRole.ADMIN) { emit("Admin access required."); return@launch }
      supabase.deleteRoom(session.accessToken, room.id)
        .onSuccess {
          emit("Deleted Room ${room.roomNumber}.")
          syncManager.syncNow()
        }
        .onFailure { emit("Failed to delete room: ${it.message}") }
    }
  }

  fun updateTeacherRole(profile: CachedProfileEntity, role: UserRole, isActive: Boolean) {
    viewModelScope.launch {
      val session = syncManager.getValidSession().getOrElse { emit(it.message ?: "Sign in required."); return@launch }
      if (session.role != UserRole.ADMIN) { emit("Admin access required."); return@launch }
      supabase.updateUserRoleOrActive(session.accessToken, profile.id, role, isActive)
        .onSuccess {
          emit("Updated ${profile.fullName.ifBlank { profile.email }} -> ${role.name}")
          syncManager.syncNow()
        }
        .onFailure { emit("Update failed: ${it.message}") }
    }
  }

  fun createAssignment(
    teacherId: String,
    studentRemoteId: String?,
    gradeClass: String,
    groupName: String,
    room: String,
  ) {
    viewModelScope.launch {
      val session = syncManager.getValidSession().getOrElse { emit(it.message ?: "Sign in required."); return@launch }
      if (session.role != UserRole.ADMIN) { emit("Admin access required."); return@launch }
      supabase.createAssignment(session.accessToken, teacherId, studentRemoteId, gradeClass, groupName, room)
        .onSuccess {
          emit("Assignment saved.")
          syncManager.syncNow()
        }
        .onFailure { emit("Assignment failed: ${it.message}") }
    }
  }

  fun deleteAssignment(assignment: CachedAssignmentEntity) {
    viewModelScope.launch {
      val session = syncManager.getValidSession().getOrElse { emit(it.message ?: "Sign in required."); return@launch }
      if (session.role != UserRole.ADMIN) { emit("Admin access required."); return@launch }
      supabase.deleteAssignment(session.accessToken, assignment.id)
        .onSuccess {
          emit("Assignment removed.")
          syncManager.syncNow()
        }
        .onFailure { emit("Remove failed: ${it.message}") }
    }
  }

  // --- Attendance & Student Actions ---

  fun saveAttendance(
    student: StudentEntity,
    date: String,
    shift: Int,
    period: Int,
    status: AttendanceStatus,
    lateMinutes: Int = 0,
    reason: String = "",
    notes: String = "",
  ) {
    val curSession = sessionStore.getCurrent()
    val recorderId = curSession?.userId.orEmpty()
    val recorderName = curSession?.fullName?.ifBlank { curSession.email }.orEmpty()
      .ifBlank { uiState.value.settings.teacherName }
    viewModelScope.launch {
      repository.saveAttendanceCell(
        student, date, shift, period, status, lateMinutes, reason, notes,
        recordedById = recorderId,
        recordedByName = recorderName,
      )
        .onSuccess { triggerBackgroundSyncIfOnline() }
        .onFailure { emit("Save error: ${it.message}") }
    }
  }

  fun cycleMatrixCell(student: StudentEntity, date: String, period: Int) {
    val shift = _selectedShift.value
    val key = AttendanceKey(student.id, date, shift, period)
    val current = AttendanceStatus.fromCode(uiState.value.attendanceMap[key]?.status)
    val next = current.nextQuickCycle()
    val lateMins = if (next == AttendanceStatus.LATE) 5 else 0
    saveAttendance(student, date, shift, period, next, lateMinutes = lateMins)
  }

  fun markAllPresent() {
    val state = uiState.value
    val curSession = sessionStore.getCurrent()
    val recorderId = curSession?.userId.orEmpty()
    val recorderName = curSession?.fullName?.ifBlank { curSession.email }.orEmpty()
      .ifBlank { state.settings.teacherName }
    viewModelScope.launch {
      repository.markAllPresent(
        state.students, state.selectedDate, state.selectedShift,
        recordedById = recorderId,
        recordedByName = recorderName,
      )
        .onSuccess { count ->
          emit("Ҳамаро ҳозир кун: updated $count cell(s).")
          triggerBackgroundSyncIfOnline()
        }
        .onFailure { emit("Error: ${it.message}") }
    }
  }

  fun undoLastChange() {
    viewModelScope.launch {
      repository.undoLastChange()
        .onSuccess { desc -> emit("Undid: $desc") }
        .onFailure { emit(it.message ?: "Nothing to undo.") }
    }
  }

  fun addStudent(
    studentCode: String,
    fullName: String,
    gradeClass: String,
    groupName: String,
    room: String,
    notes: String,
  ) {
    viewModelScope.launch {
      repository.addStudent(studentCode, fullName, gradeClass, groupName, room, notes)
        .onSuccess {
          emit("Student '$fullName' saved to SQLite.")
          triggerBackgroundSyncIfOnline()
        }
        .onFailure { emit(it.message ?: "Could not add student.") }
    }
  }

  fun updateStudent(student: StudentEntity) {
    viewModelScope.launch {
      repository.updateStudent(student)
        .onSuccess {
          emit("Student updated.")
          triggerBackgroundSyncIfOnline()
        }
        .onFailure { emit(it.message ?: "Could not update student.") }
    }
  }

  fun setStudentArchived(student: StudentEntity, archived: Boolean) {
    viewModelScope.launch {
      repository.setStudentArchived(student, archived)
        .onSuccess {
          emit(if (archived) "Archived ${student.fullName}." else "Restored ${student.fullName}.")
          triggerBackgroundSyncIfOnline()
        }
        .onFailure { emit("Error: ${it.message}") }
    }
  }

  fun deleteStudent(student: StudentEntity) {
    viewModelScope.launch {
      repository.deleteStudent(student)
        .onSuccess { emit("Deleted ${student.fullName} (pre-delete backup created).") }
        .onFailure { emit("Error: ${it.message}") }
    }
  }

  fun saveSettings(settings: SettingsEntity) {
    viewModelScope.launch {
      repository.saveSettings(settings)
        .onSuccess { emit("Settings saved permanently.") }
        .onFailure { emit("Failed to save settings: ${it.message}") }
    }
  }

  fun setBackupFolderUri(uri: Uri) {
    saveSettings(uiState.value.settings.copy(backupFolderUri = uri.toString()))
  }

  fun createBackupNow() {
    viewModelScope.launch {
      repository.createBackupFile(type = "MANUAL", note = "Saved to Documents/StudyPrep/Backups")
        .onSuccess { log -> emit("Backup saved: ${log.fileName}") }
        .onFailure { emit("Backup failed: ${it.message}") }
    }
  }

  fun shareBackupToPhone(context: Context, existingLog: BackupLogEntity? = null) {
    viewModelScope.launch {
      repository.prepareShareableBackupUri(existingLog)
        .onSuccess { (uri, name) ->
          val sendIntent = Intent(Intent.ACTION_SEND).apply {
            type = "application/json"
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, "Study Prep Attendance Backup: $name")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
          }
          context.startActivity(
            Intent.createChooser(sendIntent, "Transfer backup to another phone")
              .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
          )
        }
        .onFailure { emit("Share failed: ${it.message}") }
    }
  }

  fun shareExcelWorkbook(context: Context, startDate: String, endDate: String) {
    viewModelScope.launch {
      repository.prepareShareableExcelUri(startDate, endDate, uiState.value.selectedDate)
        .onSuccess { (uri, name) ->
          val sendIntent = Intent(Intent.ACTION_SEND).apply {
            type = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, "Study Prep Excel: $name")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
          }
          context.startActivity(
            Intent.createChooser(sendIntent, "Share Excel workbook")
              .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
          )
        }
        .onFailure { emit("Excel share failed: ${it.message}") }
    }
  }

  fun restoreFromLog(log: BackupLogEntity, mergeOnly: Boolean) {
    viewModelScope.launch {
      repository.restoreFromBackupLog(log, mergeOnly)
        .onSuccess { (s, a) -> emit("Restored: +$s student(s), $a attendance mark(s).") }
        .onFailure { emit("Restore failed: ${it.message}") }
    }
  }

  fun deleteBackupLog(log: BackupLogEntity) {
    viewModelScope.launch {
      repository.deleteBackupLog(log)
      emit("Removed backup log.")
    }
  }

  fun loadImportSpreadsheet(context: Context, uri: Uri, displayName: String) {
    viewModelScope.launch {
      val result = withContext(Dispatchers.IO) {
        runCatching {
          val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
            ?: error("Could not read file.")
          SpreadsheetImporter.parseForPreview(bytes, displayName, uiState.value.allStudentsUnscoped).getOrThrow()
        }
      }
      result
        .onSuccess { preview -> _importPreview.value = preview }
        .onFailure { emit("Import error: ${it.message}") }
    }
  }

  fun toggleImportCandidate(rowNumber: Int) {
    _importPreview.update { preview ->
      preview?.copy(
        candidates = preview.candidates.map {
          if (it.rowNumber == rowNumber) it.copy(selectedForImport = !it.selectedForImport) else it
        }
      )
    }
  }

  fun dismissImportPreview() { _importPreview.value = null }

  fun confirmImportStudents() {
    val candidates: List<ImportCandidate> = _importPreview.value?.candidates ?: return
    viewModelScope.launch {
      repository.importStudents(candidates)
        .onSuccess { count ->
          _importPreview.value = null
          emit("Imported $count new student(s) without overwriting existing data.")
          triggerBackgroundSyncIfOnline()
        }
        .onFailure { emit("Import failed: ${it.message}") }
    }
  }

  fun loadBackupPreviewFromUri(context: Context, uri: Uri, displayName: String) {
    viewModelScope.launch {
      val result = withContext(Dispatchers.IO) {
        runCatching {
          val text = context.contentResolver.openInputStream(uri)?.use {
            it.readBytes().toString(Charsets.UTF_8)
          } ?: error("Could not read backup file.")
          BackupJsonCodec.preview(text, displayName).getOrThrow()
        }
      }
      result
        .onSuccess { preview -> _backupPreview.value = preview }
        .onFailure { emit("Invalid backup: ${it.message}") }
    }
  }

  fun dismissBackupPreview() { _backupPreview.value = null }

  fun confirmRestoreBackupPreview(mergeOnly: Boolean) {
    val raw = _backupPreview.value?.rawJson ?: return
    viewModelScope.launch {
      repository.restoreFromBackupJson(raw, mergeOnly)
        .onSuccess { (s, a) ->
          _backupPreview.value = null
          emit(if (mergeOnly) "Merged +$s student(s), $a attendance mark(s)." else "Restored backup: $s student(s), $a mark(s).")
        }
        .onFailure { emit("Restore failed: ${it.message}") }
    }
  }

  fun exportWorkbookToUri(context: Context, uri: Uri, startDate: String, endDate: String) {
    val state = uiState.value
    viewModelScope.launch {
      withContext(Dispatchers.IO) {
        runCatching {
          context.contentResolver.openOutputStream(uri)?.use { os ->
            XlsxExporter.exportWorkbook(
              outputStream = os,
              students = state.students,
              allAttendance = state.attendance,
              auditLogs = state.auditLogs,
              settings = state.settings,
              focusDate = state.selectedDate,
              startDate = startDate,
              endDate = endDate,
            )
          } ?: error("Could not open output file.")
        }
      }
        .onSuccess { emit("Exported 7-sheet Excel workbook (.xlsx).") }
        .onFailure { emit("Excel export failed: ${it.message}") }
    }
  }

  fun exportTemplateToUri(context: Context, uri: Uri) {
    viewModelScope.launch {
      withContext(Dispatchers.IO) {
        runCatching {
          context.contentResolver.openOutputStream(uri)?.use { os -> XlsxExporter.exportTemplate(os) }
            ?: error("Could not open output file.")
        }
      }
        .onSuccess { emit("Excel import template saved.") }
        .onFailure { emit("Template export failed: ${it.message}") }
    }
  }

  fun exportJsonToUri(context: Context, uri: Uri) {
    viewModelScope.launch {
      val result = withContext(Dispatchers.IO) {
        runCatching {
          val json = repository.exportCurrentJson()
          context.contentResolver.openOutputStream(uri)?.use { os -> os.write(json.toByteArray(Charsets.UTF_8)) }
            ?: error("Could not open output file.")
        }
      }
      result
        .onSuccess { emit("JSON backup exported.") }
        .onFailure { emit("JSON export failed: ${it.message}") }
    }
  }

  fun exportCsvToUri(context: Context, uri: Uri, headers: List<String>, rows: List<List<String>>) {
    viewModelScope.launch {
      withContext(Dispatchers.IO) {
        runCatching {
          val csv = SpreadsheetImporter.toCsv(headers, rows)
          context.contentResolver.openOutputStream(uri)?.use { os -> os.write(csv.toByteArray(Charsets.UTF_8)) }
            ?: error("Could not open output file.")
        }
      }
        .onSuccess { emit("CSV exported with UTF-8 encoding.") }
        .onFailure { emit("CSV export failed: ${it.message}") }
    }
  }

  fun showMessage(msg: String) = emit(msg)

  private fun emit(msg: String) {
    _messages.tryEmit(msg)
  }

  private data class Quad(
    val students: List<StudentEntity>,
    val attendance: List<AttendanceEntity>,
    val dates: List<SessionDateEntity>,
    val settings: SettingsEntity,
  )

  private data class QuadMeta(
    val backupLogs: List<BackupLogEntity>,
    val auditLogs: List<AuditLogEntity>,
    val health: DatabaseHealth,
    val canUndo: Boolean,
  )

  private data class CloudState(
    val session: UserSession?,
    val syncStatus: com.example.cloud.SyncStatus,
    val profiles: List<CachedProfileEntity>,
    val rooms: List<CachedRoomEntity>,
    val assignments: List<CachedAssignmentEntity>,
  )

  private data class NavState(
    val dest: AppDestination,
    val date: String,
    val shift: Int,
    val importPreview: ImportPreviewResult?,
    val backupPreview: BackupPreview?,
  )
}

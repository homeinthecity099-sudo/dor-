package com.example.ui

import android.app.Application
import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.BuildConfig
import com.example.cloud.AppReleaseInfo
import com.example.cloud.AppUpdateManager
import com.example.cloud.AppUpdateUiState
import com.example.cloud.AppUpdateValidator
import com.example.cloud.AuthRedirectParser
import com.example.cloud.AuthRedirectPayload
import com.example.cloud.InstallLaunchResult
import com.example.cloud.SavedDownloadStatus
import com.example.cloud.SessionStore
import com.example.cloud.SignUpResult
import com.example.cloud.SupabaseClient
import com.example.cloud.SupabaseConfig
import com.example.cloud.SyncManager
import com.example.cloud.UserRole
import com.example.cloud.UserSession
import com.example.data.AdminNotificationEntity
import com.example.data.AlertRuleEntity
import com.example.data.AppDatabase
import com.example.data.AttendanceEntity
import com.example.data.AuditLogEntity
import com.example.data.BackupLogEntity
import com.example.data.BehaviorCategoryEntity
import com.example.data.BehaviorRecordEntity
import com.example.data.CachedAssignmentEntity
import com.example.data.CachedProfileEntity
import com.example.data.CachedRoomEntity
import com.example.data.CachedServerAuditEntity
import androidx.core.content.FileProvider
import com.example.data.DatabaseHealth
import com.example.data.DepartureRecordEntity
import com.example.data.DepartureScheduleEntity
import com.example.data.DisruptionRecordEntity
import com.example.data.LeaveRecordEntity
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
import com.example.domain.DashboardFilterType
import com.example.domain.DateUtils
import com.example.domain.DepartureSession
import com.example.domain.ImportCandidate
import com.example.domain.ImportPreviewResult
import com.example.domain.StringsI18n
import com.example.domain.UiStrings
import com.example.io.BackupJsonCodec
import com.example.io.PdfReportExporter
import com.example.io.PdfReportRequest
import com.example.io.SpreadsheetImporter
import com.example.io.XlsxExporter
import com.example.util.LocalNotificationHelper
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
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
  val serverAuditLogs: List<CachedServerAuditEntity> = emptyList(),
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
  val authSuccess: String? = null,
  val openAuthDialogForgotMode: Boolean = false,
  val authDialogOpenSignal: Long = 0L,
  val passwordReset: PasswordResetState = PasswordResetState(),
  val updateState: AppUpdateUiState = AppUpdateUiState.Idle,
  val departureSchedules: List<DepartureScheduleEntity> = emptyList(),
  val departureRecords: List<DepartureRecordEntity> = emptyList(),
  val disruptionRecords: List<DisruptionRecordEntity> = emptyList(),
  val behaviorCategories: List<BehaviorCategoryEntity> = emptyList(),
  val behaviorRecords: List<BehaviorRecordEntity> = emptyList(),
  val leaveRecords: List<LeaveRecordEntity> = emptyList(),
  val alertRules: List<AlertRuleEntity> = emptyList(),
  val adminNotifications: List<AdminNotificationEntity> = emptyList(),
  val unreadNotificationsCount: Int = 0,
  val selectedProfileStudentId: Long? = null,
  val dashboardFilter: DashboardFilterType = DashboardFilterType.ALL,
) {
  val activeStudents: List<StudentEntity>
    get() = students.filter { !it.isArchived }

  val isTeacherRestricted: Boolean
    get() = session != null && (!session.isActive || session.role == UserRole.TEACHER)

  val isPendingApproval: Boolean
    get() = session != null && !session.isActive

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
  private val appUpdateManager = AppUpdateManager(application)

  private val _destination = MutableStateFlow(AppDestination.DASHBOARD)
  private val _selectedDate = MutableStateFlow(DateUtils.today())
  private val _selectedShift = MutableStateFlow(1)
  private val _importPreview = MutableStateFlow<ImportPreviewResult?>(null)
  private val _backupPreview = MutableStateFlow<BackupPreview?>(null)
  private val _authLoading = MutableStateFlow(false)
  private val _authError = MutableStateFlow<String?>(null)
  private val _authSuccess = MutableStateFlow<String?>(null)
  private val _openAuthForgot = MutableStateFlow(false)
  private val _authDialogSignal = MutableStateFlow(0L)
  private val _passwordReset = MutableStateFlow(PasswordResetState())
  private val _updateState = MutableStateFlow<AppUpdateUiState>(AppUpdateUiState.Idle)
  private val _selectedProfileStudentId = MutableStateFlow<Long?>(null)
  private val _dashboardFilter = MutableStateFlow(DashboardFilterType.ALL)
  private val _previousDestination = MutableStateFlow(AppDestination.DASHBOARD)
  private var autoUpdateCheckDone = false
  private var updateDownloadJob: Job? = null
  private var updateDialogVisible = true
  private val updateConnectivityManager =
    application.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
  private var updateNetworkCallbackRegistered = false
  private var lastUpdateNetworkHandle: Long? = null

  private val updateNetworkCallback = object : ConnectivityManager.NetworkCallback() {
    override fun onAvailable(network: Network) {
      val newHandle = network.networkHandle
      val prevHandle = lastUpdateNetworkHandle
      lastUpdateNetworkHandle = newHandle
      if (prevHandle != null && prevHandle != newHandle) {
        // Wi-Fi <-> Mobile data switch: drop stale pooled sockets so Range requests reconnect immediately
        appUpdateManager.onNetworkChanged()
      }
      val metered = isCurrentNetworkMetered()
      val cur = _updateState.value
      if (cur is AppUpdateUiState.Downloading) {
        _updateState.value = cur.copy(isMeteredNetwork = metered)
      } else if (cur is AppUpdateUiState.Paused && cur.waitingForNetwork) {
        autoResumeUpdateIfAllowed(cur.release)
      } else if (cur is AppUpdateUiState.Error && cur.canAutoResumeOnNetwork && cur.release != null) {
        autoResumeUpdateIfAllowed(cur.release)
      }
    }

    override fun onCapabilitiesChanged(network: Network, networkCapabilities: NetworkCapabilities) {
      val metered = !networkCapabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
      val cur = _updateState.value
      if (cur is AppUpdateUiState.Downloading && cur.isMeteredNetwork != metered) {
        _updateState.value = cur.copy(isMeteredNetwork = metered)
      }
    }

    override fun onLost(network: Network) {
      if (lastUpdateNetworkHandle == network.networkHandle) {
        lastUpdateNetworkHandle = null
      }
      appUpdateManager.onNetworkChanged()
    }
  }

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
    repository.serverAuditLogs,
    repository.pendingDeletionsCount,
    repository.health,
  ) { backupLogs, auditLogs, serverAuditLogs, pendingDeletes, health ->
    MetaState(backupLogs, auditLogs, serverAuditLogs, pendingDeletes, health)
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

  private val authUiData = combine(
    _authLoading,
    _authError,
    _authSuccess,
    _openAuthForgot,
    _authDialogSignal,
  ) { loading, err, success, forgot, signal ->
    AuthUiState(loading, err, success, forgot, signal)
  }

  private val upgradeData = combine(
    repository.departureSchedules,
    repository.departureRecords,
    repository.disruptionRecords,
  ) { schedules, departures, disruptions ->
    Triple(schedules, departures, disruptions)
  }

  private val resetAndUndoData = combine(_passwordReset, repository.canUndo, _updateState) { reset, canUndo, updateState ->
    Triple(reset, canUndo, updateState)
  }

  private val v4BehaviorAndAlertsData = combine(
    repository.behaviorCategories,
    repository.behaviorRecords,
    repository.leaveRecords,
    repository.alertRules,
    repository.adminNotifications,
  ) { categories, records, leaves, rules, notifications ->
    V4State(categories, records, leaves, rules, notifications)
  }

  private val v4UiSelections = combine(
    _selectedProfileStudentId,
    _dashboardFilter,
    repository.unreadNotificationsCount,
  ) { profileId, dashFilter, unread ->
    Triple(profileId, dashFilter, unread)
  }

  private val combinedAuthData = combine(
    authUiData,
    resetAndUndoData,
    upgradeData,
    v4BehaviorAndAlertsData,
    v4UiSelections,
  ) { authUi, triple, upgrades, v4, v4Ui ->
    CombinedAuthExtras(
      authUi,
      triple.first,
      triple.second,
      triple.third,
      upgrades.first,
      upgrades.second,
      upgrades.third,
      v4,
      v4Ui.first,
      v4Ui.second,
      v4Ui.third,
    )
  }

  val uiState: StateFlow<StudyPrepUiState> = combine(baseData, metaData, cloudData, navData, combinedAuthData) { base, meta, cloud, nav, authPack ->
    val authUi = authPack.authUi
    val resetState = authPack.resetState
    val canUndoVal = authPack.canUndo
    val updateUiState = authPack.updateState
    val allDates = AttendanceCalculator.collectDistinctDates(
      sessionDates = base.dates.map { it.date },
      records = base.attendance,
      fallbackDate = nav.date,
    )
    // Role + approval scoping matching Supabase RLS:
    // Offline local users see all local records; inactive users see none; Teachers see only assigned students.
    val visibleStudents = AttendanceCalculator.filterStudentsForSession(
      students = base.students,
      assignments = cloud.assignments,
      session = cloud.session,
    )
    val pendingCount = base.students.count { it.syncState != SyncStates.SYNCED } +
      base.attendance.count { it.syncState != SyncStates.SYNCED } +
      authPack.departureSchedules.count { it.syncState != SyncStates.SYNCED } +
      authPack.departureRecords.count { it.syncState != SyncStates.SYNCED } +
      authPack.disruptionRecords.count { it.syncState != SyncStates.SYNCED } +
      authPack.v4.records.count { it.syncState != SyncStates.SYNCED } +
      authPack.v4.leaves.count { it.syncState != SyncStates.SYNCED } +
      meta.pendingDeletionsCount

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
      serverAuditLogs = meta.serverAuditLogs,
      health = enrichedHealth,
      canUndo = canUndoVal,
      strings = StringsI18n.forLanguage(base.settings.language),
      importPreview = nav.importPreview,
      backupPreview = nav.backupPreview,
      session = cloud.session,
      profiles = cloud.profiles,
      rooms = cloud.rooms,
      assignments = cloud.assignments,
      authLoading = authUi.loading,
      authError = authUi.error,
      authSuccess = authUi.success,
      openAuthDialogForgotMode = authUi.forgot,
      authDialogOpenSignal = authUi.dialogSignal,
      passwordReset = resetState,
      updateState = updateUiState,
      departureSchedules = authPack.departureSchedules,
      departureRecords = authPack.departureRecords,
      disruptionRecords = authPack.disruptionRecords,
      behaviorCategories = authPack.v4.categories,
      behaviorRecords = authPack.v4.records,
      leaveRecords = authPack.v4.leaves,
      alertRules = authPack.v4.rules,
      adminNotifications = authPack.v4.notifications,
      unreadNotificationsCount = authPack.unreadCount,
      selectedProfileStudentId = authPack.selectedProfileStudentId,
      dashboardFilter = authPack.dashboardFilter,
    )
  }.stateIn(
    scope = viewModelScope,
    started = SharingStarted.WhileSubscribed(5000),
    initialValue = StudyPrepUiState(),
  )

  init {
    registerUpdateNetworkMonitor()
    restorePersistedUpdateState()
    viewModelScope.launch {
      repository.ensureInitialized()
      syncManager.startMonitoring()
      if (sessionStore.getCurrent() != null) {
        syncManager.syncNow()
        checkForUpdates(userInitiated = false)
      }
    }
  }

  override fun onCleared() {
    unregisterUpdateNetworkMonitor()
    updateDownloadJob?.cancel()
    appUpdateManager.abortActiveCall()
    syncManager.stopMonitoring()
    super.onCleared()
  }

  fun navigateTo(destination: AppDestination) {
    if (_destination.value != destination && _destination.value != AppDestination.STUDENT_PROFILE) {
      _previousDestination.value = _destination.value
    }
    _destination.value = destination
  }

  fun openStudentProfile(studentId: Long) {
    if (_destination.value != AppDestination.STUDENT_PROFILE) {
      _previousDestination.value = _destination.value
    }
    _selectedProfileStudentId.value = studentId
    _destination.value = AppDestination.STUDENT_PROFILE
  }

  fun closeStudentProfile() {
    _destination.value = _previousDestination.value
  }

  fun setDashboardFilter(filter: DashboardFilterType) {
    _dashboardFilter.value = filter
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
      _authSuccess.value = null
      supabase.signIn(email, password)
        .onSuccess { session ->
          sessionStore.save(session)
          _authLoading.value = false
          if (!session.isActive) {
            emit("Signed in — account is pending Admin approval before cloud sync is enabled.")
          } else {
            emit("Signed in as ${session.fullName} (${session.role.name}).")
          }
          syncManager.syncNow()
          if (session.isActive && !autoUpdateCheckDone) {
            checkForUpdates(userInitiated = false)
          }
        }
        .onFailure { err ->
          _authLoading.value = false
          _authError.value = err.message ?: "Sign in failed."
        }
    }
  }

  fun signUpTeacher(fullName: String, email: String, password: String, confirmPassword: String) {
    val mismatch = AuthRedirectParser.validateNewPassword(password, confirmPassword)
    if (mismatch != null) {
      _authError.value = mismatch
      return
    }
    viewModelScope.launch {
      _authLoading.value = true
      _authError.value = null
      _authSuccess.value = null
      supabase.signUpTeacher(
        email = email,
        password = password,
        fullName = fullName,
        redirectTo = SupabaseConfig.recoveryRedirectUrl,
      )
        .onSuccess { result ->
          _authLoading.value = false
          when (result) {
            is SignUpResult.SignedIn -> {
              sessionStore.save(result.session)
              if (!result.session.isActive) {
                emit("Teacher account created! Pending Admin approval to sync.")
              } else {
                emit("Teacher account created and signed in.")
                syncManager.syncNow()
              }
            }
            is SignUpResult.EmailConfirmationRequired -> {
              val msg = "Account created! Confirm ${result.email} from your inbox, then sign in (Admin approval is required before syncing)."
              _authSuccess.value = msg
              emit(msg)
            }
            is SignUpResult.AlreadyRegistered -> {
              _authError.value = "An account with ${result.email} already exists. Use Sign In or Forgot Password."
            }
          }
        }
        .onFailure { err ->
          _authLoading.value = false
          _authError.value = err.message ?: "Registration failed."
        }
    }
  }

  fun requestPasswordReset(email: String) {
    val cleanEmail = AuthRedirectParser.normalizeEmail(email)
    if (!AuthRedirectParser.isValidEmail(cleanEmail)) {
      _authError.value = "Enter a valid email address."
      return
    }
    viewModelScope.launch {
      _authLoading.value = true
      _authError.value = null
      _authSuccess.value = null
      val pkce = AuthRedirectParser.generatePkcePair()
      sessionStore.savePkceRecoveryState(pkce.codeVerifier, cleanEmail)
      supabase.sendPasswordResetEmail(
        email = cleanEmail,
        redirectTo = SupabaseConfig.recoveryRedirectUrl,
        codeChallenge = pkce.codeChallenge,
      )
        .onSuccess {
          _authLoading.value = false
          val msg = "Password reset link sent to $cleanEmail. Open the link on this phone, or tap 'Enter Code / Link'."
          _authSuccess.value = msg
          _passwordReset.update { it.copy(email = cleanEmail, error = null) }
          emit("Reset email sent. Check your inbox (and spam folder).")
        }
        .onFailure { err ->
          _authLoading.value = false
          sessionStore.clearPkceRecoveryState()
          _authError.value = err.message ?: "Could not send password reset email."
        }
    }
  }

  fun openResetPasswordScreen(email: String = "", forCurrentUser: Boolean = false) {
    val current = sessionStore.getCurrent()
    val safeEmail = email.ifBlank { current?.email.orEmpty() }.ifBlank { sessionStore.getPendingRecoveryEmail() }
    _passwordReset.value = PasswordResetState(
      isActive = true,
      recoveryAccessToken = if (forCurrentUser) current?.accessToken else null,
      email = safeEmail,
      isSignedInChangePassword = forCurrentUser && current != null,
    )
    _destination.value = AppDestination.RESET_PASSWORD
  }

  fun closeResetPasswordScreen() {
    _passwordReset.value = PasswordResetState()
    if (_destination.value == AppDestination.RESET_PASSWORD) {
      _destination.value = AppDestination.DASHBOARD
    }
  }

  fun requestNewLinkFromReset(email: String) {
    _passwordReset.value = PasswordResetState(email = email)
    _destination.value = AppDestination.DASHBOARD
    _authError.value = null
    _authSuccess.value = null
    _openAuthForgot.value = true
    _authDialogSignal.value = System.currentTimeMillis()
  }

  fun handleAuthRedirectUri(rawUri: String, allowPastedFallback: Boolean = false) {
    val payload = AuthRedirectParser.parseRedirectUri(rawUri, allowPastedFallback) ?: return
    val fallbackEmail = sessionStore.getPendingRecoveryEmail()
    when (payload) {
      is AuthRedirectPayload.RecoverySession -> {
        _passwordReset.value = PasswordResetState(
          isActive = true,
          recoveryAccessToken = payload.accessToken,
          email = fallbackEmail,
          error = null,
        )
        _destination.value = AppDestination.RESET_PASSWORD
        emit("Recovery link verified. Set your new password.")
      }
      is AuthRedirectPayload.RecoveryTokenHash -> {
        _passwordReset.value = PasswordResetState(
          isActive = true,
          email = payload.email.ifBlank { fallbackEmail },
          isLoading = true,
        )
        _destination.value = AppDestination.RESET_PASSWORD
        viewModelScope.launch {
          supabase.verifyRecoveryOtp(email = payload.email, tokenHash = payload.tokenHash)
            .onSuccess { session ->
              _passwordReset.update {
                it.copy(
                  recoveryAccessToken = session.accessToken,
                  email = session.email.ifBlank { it.email },
                  isLoading = false,
                  error = null,
                )
              }
            }
            .onFailure { err ->
              _passwordReset.update {
                it.copy(isLoading = false, error = err.message ?: "Reset link could not be verified.")
              }
            }
        }
      }
      is AuthRedirectPayload.RecoveryPkceCode -> {
        val verifier = sessionStore.getPkceVerifier().orEmpty()
        _passwordReset.value = PasswordResetState(
          isActive = true,
          email = fallbackEmail,
          isLoading = true,
        )
        _destination.value = AppDestination.RESET_PASSWORD
        viewModelScope.launch {
          supabase.exchangePkceCode(payload.code, verifier)
            .onSuccess { session ->
              sessionStore.clearPkceRecoveryState()
              _passwordReset.update {
                it.copy(
                  recoveryAccessToken = session.accessToken,
                  email = session.email.ifBlank { it.email },
                  isLoading = false,
                  error = null,
                )
              }
            }
            .onFailure { err ->
              _passwordReset.update {
                it.copy(isLoading = false, error = err.message ?: "Recovery link could not be verified.")
              }
            }
        }
      }
      is AuthRedirectPayload.EmailConfirmed -> {
        emit("Email verified! You can sign in now (Admin approval is required before syncing).")
        _openAuthForgot.value = false
        _authSuccess.value = "Email confirmed! Sign in with your password below."
        _authDialogSignal.value = System.currentTimeMillis()
      }
      is AuthRedirectPayload.Error -> {
        _passwordReset.value = PasswordResetState(
          isActive = true,
          email = fallbackEmail,
          error = payload.message,
        )
        _destination.value = AppDestination.RESET_PASSWORD
      }
    }
  }

  fun submitPasswordReset(
    newPassword: String,
    confirmPassword: String,
    manualEmail: String = "",
    manualCode: String = "",
    pastedLink: String = "",
  ) {
    val validation = AuthRedirectParser.validateNewPassword(newPassword, confirmPassword)
    if (validation != null) {
      _passwordReset.update { it.copy(error = validation) }
      return
    }
    viewModelScope.launch {
      _passwordReset.update { it.copy(isLoading = true, error = null, successMessage = null) }
      try {
        var token = _passwordReset.value.recoveryAccessToken
        if (token.isNullOrBlank()) {
          if (pastedLink.isNotBlank()) {
            val parsed = AuthRedirectParser.parseRedirectUri(pastedLink, allowPastedFallback = true)
            token = when (parsed) {
              is AuthRedirectPayload.RecoverySession -> parsed.accessToken
              is AuthRedirectPayload.RecoveryTokenHash ->
                supabase.verifyRecoveryOtp(email = parsed.email, tokenHash = parsed.tokenHash).getOrThrow().accessToken
              is AuthRedirectPayload.RecoveryPkceCode -> {
                val verifier = sessionStore.getPkceVerifier().orEmpty()
                supabase.exchangePkceCode(parsed.code, verifier).getOrThrow().accessToken
              }
              is AuthRedirectPayload.Error -> error(parsed.message)
              else -> error("Could not find a valid recovery token inside that link.")
            }
          } else {
            val verified = supabase.verifyRecoveryOtp(email = manualEmail, token = manualCode).getOrThrow()
            token = verified.accessToken
            _passwordReset.update { it.copy(email = verified.email.ifBlank { manualEmail }) }
          }
        }

        supabase.updatePassword(token, newPassword).getOrThrow()
        sessionStore.clearPkceRecoveryState()
        val wasChangePassword = _passwordReset.value.isSignedInChangePassword
        _passwordReset.value = PasswordResetState()
        _destination.value = AppDestination.DASHBOARD
        if (wasChangePassword) {
          emit("Password updated successfully.")
        } else {
          _openAuthForgot.value = false
          _authError.value = null
          _authSuccess.value = "Password updated! Sign in with your new password."
          _authDialogSignal.value = System.currentTimeMillis()
          emit("Password updated! Sign in with your new password.")
        }
      } catch (e: Exception) {
        _passwordReset.update {
          it.copy(isLoading = false, error = e.message ?: "Failed to update password.")
        }
      }
    }
  }

  fun signOut() {
    viewModelScope.launch {
      val token = sessionStore.getCurrent()?.accessToken
      if (!token.isNullOrBlank()) {
        supabase.signOut(token)
      }
      val wiped = repository.clearCachedAccountDataSafely()
      sessionStore.clear()
      _selectedProfileStudentId.value = null
      _dashboardFilter.value = DashboardFilterType.ALL
      _authError.value = null
      _authSuccess.value = null
      if (wiped) {
        emit("Signed out. Cached profile and notification data cleared.")
      } else {
        emit("Signed out. Pending offline changes were kept safely for next sync.")
      }
    }
  }

  fun clearAuthError() {
    _authError.value = null
    _authSuccess.value = null
    _openAuthForgot.value = false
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

  private fun requireActiveAdmin(session: UserSession): Boolean {
    if (!session.isActive) {
      emit("Account is pending Admin approval.")
      return false
    }
    if (session.role != UserRole.ADMIN) {
      emit("Admin access required.")
      return false
    }
    return true
  }

  fun saveRoom(roomNumber: String, floor: String, capacity: Int, notes: String) {
    viewModelScope.launch {
      val session = syncManager.getValidSession().getOrElse { emit(it.message ?: "Sign in required."); return@launch }
      if (!requireActiveAdmin(session)) return@launch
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
      if (!requireActiveAdmin(session)) return@launch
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
      if (!requireActiveAdmin(session)) return@launch
      supabase.updateUserRoleOrActive(session.accessToken, profile.id, role, isActive)
        .onSuccess {
          val statusText = if (isActive) "Active" else "Pending/Inactive"
          emit("Updated ${profile.fullName.ifBlank { profile.email }} -> ${role.name} ($statusText)")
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
      if (!requireActiveAdmin(session)) return@launch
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
      if (!requireActiveAdmin(session)) return@launch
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
    val existing = uiState.value.attendanceMap[key]
    if (existing?.isFinalized == true) {
      emit("This record is finalized and locked.")
      return
    }
    val current = AttendanceStatus.fromCode(existing?.status)
    val next = current.nextQuickCycle()
    val lateMins = if (next == AttendanceStatus.LATE) 5 else 0
    saveAttendance(student, date, shift, period, next, lateMinutes = lateMins)
  }

  fun finalizeAttendanceCell(student: StudentEntity, period: Int) {
    val state = uiState.value
    val curSession = sessionStore.getCurrent()
    val actorId = curSession?.userId.orEmpty()
    val actorName = curSession?.fullName?.ifBlank { curSession.email }.orEmpty()
      .ifBlank { state.settings.teacherName }
    viewModelScope.launch {
      repository.finalizeAttendanceCell(
        student = student,
        date = state.selectedDate,
        shift = state.selectedShift,
        period = period,
        actorId = actorId,
        actorName = actorName,
      )
        .onSuccess {
          emit("Record finalized & locked.")
          triggerBackgroundSyncIfOnline()
        }
        .onFailure { emit(it.message ?: "Could not finalize record.") }
    }
  }

  // --- Admin Departure Schedules (Mon–Sun Morning/Evening) ---

  fun saveDepartureSchedule(
    dayOfWeek: Int,
    session: DepartureSession,
    scheduledTime: String,
    isEnabled: Boolean = true,
  ) {
    val curSession = sessionStore.getCurrent()
    if (curSession != null && (curSession.role != UserRole.ADMIN || !curSession.isActive)) {
      emit("Only active Admins can change departure schedules.")
      return
    }
    val actorName = curSession?.fullName?.ifBlank { curSession.email }.orEmpty()
      .ifBlank { uiState.value.settings.teacherName }
    viewModelScope.launch {
      repository.saveDepartureSchedule(dayOfWeek, session, scheduledTime, actorName, isEnabled)
        .onSuccess {
          val stateText = if (isEnabled) scheduledTime else "disabled"
          emit("Schedule updated ($stateText). Existing records unchanged.")
          triggerBackgroundSyncIfOnline()
        }
        .onFailure { emit(it.message ?: "Failed to save schedule.") }
    }
  }

  fun applyDepartureScheduleToDays(
    daysOfWeek: List<Int>,
    session: DepartureSession,
    scheduledTime: String,
    isEnabled: Boolean,
  ) {
    val curSession = sessionStore.getCurrent()
    if (curSession != null && (curSession.role != UserRole.ADMIN || !curSession.isActive)) {
      emit("Only active Admins can change departure schedules.")
      return
    }
    val actorName = curSession?.fullName?.ifBlank { curSession.email }.orEmpty()
      .ifBlank { uiState.value.settings.teacherName }
    viewModelScope.launch {
      repository.applyDepartureScheduleToDays(daysOfWeek, session, scheduledTime, isEnabled, actorName)
        .onSuccess { count ->
          emit("Schedule applied to $count day(s). Existing records unchanged.")
          triggerBackgroundSyncIfOnline()
        }
        .onFailure { emit(it.message ?: "Failed to apply schedule.") }
    }
  }

  // --- Morning & Evening Dormitory Departure (Дермондагон) ---

  fun recordDeparture(
    student: StudentEntity,
    date: String,
    session: DepartureSession,
    actualTime: String,
    reason: String,
    notes: String,
    existingId: Long,
    finalizeNow: Boolean,
  ) {
    val curSession = sessionStore.getCurrent()
    val recorderId = curSession?.userId.orEmpty()
    val recorderName = curSession?.fullName?.ifBlank { curSession.email }.orEmpty()
      .ifBlank { uiState.value.settings.teacherName }
    viewModelScope.launch {
      repository.recordDeparture(
        student = student,
        date = date,
        session = session,
        actualTime = actualTime,
        reason = reason,
        notes = notes,
        recordedById = recorderId,
        recordedByName = recorderName,
        existingId = existingId,
        finalizeNow = finalizeNow,
      )
        .onSuccess { rec ->
          val statusMsg = if (rec.lateMinutes > 0) "${rec.lateMinutes}m late" else "on time (0m)"
          emit("Departure saved for ${student.fullName}: $statusMsg.")
          evaluateAndNotifyAlerts(date)
          triggerBackgroundSyncIfOnline()
        }
        .onFailure { emit(it.message ?: "Could not save departure.") }
    }
  }

  fun finalizeDepartureRecord(record: DepartureRecordEntity) {
    viewModelScope.launch {
      repository.finalizeDepartureRecord(record)
        .onSuccess {
          emit("Departure record finalized & locked.")
          triggerBackgroundSyncIfOnline()
        }
        .onFailure { emit(it.message ?: "Could not finalize departure.") }
    }
  }

  fun deleteDepartureRecord(record: DepartureRecordEntity) {
    viewModelScope.launch {
      repository.deleteDepartureRecord(record)
        .onSuccess { emit("Departure record deleted.") }
        .onFailure { emit(it.message ?: "Could not delete departure.") }
    }
  }

  // --- Study Preparation Disruption: X (Халал расондан) ---

  fun recordDisruption(
    student: StudentEntity,
    period: Int,
    reason: String,
    notes: String = "",
    finalizeNow: Boolean = false,
  ) {
    val state = uiState.value
    val curSession = sessionStore.getCurrent()
    val recorderId = curSession?.userId.orEmpty()
    val recorderName = curSession?.fullName?.ifBlank { curSession.email }.orEmpty()
      .ifBlank { state.settings.teacherName }
    viewModelScope.launch {
      repository.recordDisruption(
        student = student,
        date = state.selectedDate,
        shift = state.selectedShift,
        period = period,
        reason = reason,
        notes = notes,
        recordedById = recorderId,
        recordedByName = recorderName,
        finalizeNow = finalizeNow,
      )
        .onSuccess {
          emit("Recorded X (Халал расондан) for ${student.fullName}.")
          evaluateAndNotifyAlerts(state.selectedDate)
          triggerBackgroundSyncIfOnline()
        }
        .onFailure { emit(it.message ?: "Could not record disruption.") }
    }
  }

  fun finalizeDisruptionRecord(record: DisruptionRecordEntity) {
    viewModelScope.launch {
      repository.finalizeDisruptionRecord(record)
        .onSuccess {
          emit("Disruption record finalized & locked.")
          triggerBackgroundSyncIfOnline()
        }
        .onFailure { emit(it.message ?: "Could not finalize disruption.") }
    }
  }

  fun deleteDisruptionRecord(record: DisruptionRecordEntity) {
    viewModelScope.launch {
      repository.deleteDisruptionRecord(record)
        .onSuccess { emit("Disruption record deleted.") }
        .onFailure { emit(it.message ?: "Could not delete disruption.") }
    }
  }

  // --- v4.0: Behavior Journal, Leave, Parent Contacts, Alert Rules & Notifications ---

  private fun isActiveAdminOrLocal(): Boolean {
    val cur = sessionStore.getCurrent() ?: return true // Offline single-device mode
    return cur.isActive && cur.role == UserRole.ADMIN
  }

  private fun currentActor(): Pair<String, String> {
    val cur = sessionStore.getCurrent()
    val id = cur?.userId.orEmpty()
    val name = cur?.fullName?.ifBlank { cur.email }.orEmpty().ifBlank { uiState.value.settings.teacherName }
    return id to name
  }

  fun recordBehavior(
    student: StudentEntity,
    category: BehaviorCategoryEntity,
    date: String,
    incidentTime: String,
    notes: String,
  ) {
    val (actorId, actorName) = currentActor()
    viewModelScope.launch {
      repository.recordBehavior(
        student = student,
        category = category,
        date = date,
        incidentTime = incidentTime,
        notes = notes,
        recordedById = actorId,
        recordedByName = actorName,
      )
        .onSuccess {
          emit("Behavior recorded for ${student.fullName}.")
          evaluateAndNotifyAlerts(date)
          triggerBackgroundSyncIfOnline()
        }
        .onFailure { emit(it.message ?: "Could not save behavior record.") }
    }
  }

  fun saveBehaviorCategory(category: BehaviorCategoryEntity) {
    val isAdmin = isActiveAdminOrLocal()
    viewModelScope.launch {
      repository.saveBehaviorCategory(category, isAdmin)
        .onSuccess {
          emit("Category saved: ${it.nameTj.ifBlank { it.nameEn }}")
          triggerBackgroundSyncIfOnline()
        }
        .onFailure { emit(it.message ?: "Only admins can manage categories.") }
    }
  }

  fun adminVoidBehaviorRecord(recordId: Long, reason: String) {
    val isAdmin = isActiveAdminOrLocal()
    val (_, actorName) = currentActor()
    viewModelScope.launch {
      repository.adminVoidBehaviorRecord(recordId, reason, actorName.ifBlank { "Admin" }, isAdmin)
        .onSuccess {
          emit("Behavior record voided (original preserved in audit history).")
          triggerBackgroundSyncIfOnline()
        }
        .onFailure { emit(it.message ?: "Could not void record.") }
    }
  }

  fun adminAddBehaviorCorrection(recordId: Long, correctionNotes: String) {
    val isAdmin = isActiveAdminOrLocal()
    val (_, actorName) = currentActor()
    viewModelScope.launch {
      repository.adminAddBehaviorCorrection(recordId, correctionNotes, actorName.ifBlank { "Admin" }, isAdmin)
        .onSuccess {
          emit("Correction note added.")
          triggerBackgroundSyncIfOnline()
        }
        .onFailure { emit(it.message ?: "Could not add correction.") }
    }
  }

  fun recordLeave(
    student: StudentEntity,
    startDate: String,
    expectedReturnDate: String,
    reason: String,
  ) {
    val (actorId, actorName) = currentActor()
    viewModelScope.launch {
      repository.recordLeave(student, startDate, expectedReturnDate, reason, actorId, actorName)
        .onSuccess {
          emit("Leave recorded for ${student.fullName}.")
          triggerBackgroundSyncIfOnline()
        }
        .onFailure { emit(it.message ?: "Could not record leave.") }
    }
  }

  fun markLeaveReturned(leaveId: Long, actualReturnDate: String) {
    viewModelScope.launch {
      repository.markLeaveReturned(leaveId, actualReturnDate)
        .onSuccess {
          emit("Student return recorded.")
          triggerBackgroundSyncIfOnline()
        }
        .onFailure { emit(it.message ?: "Could not update return date.") }
    }
  }

  fun updateParentContacts(
    studentId: Long,
    fatherName: String,
    fatherPhone: String,
    motherName: String,
    motherPhone: String,
    emergencyContactName: String,
    emergencyContactPhone: String,
    emergencyContactRelation: String,
  ) {
    val isAdmin = isActiveAdminOrLocal()
    viewModelScope.launch {
      repository.updateStudentParentContacts(
        studentId = studentId,
        fatherName = fatherName,
        fatherPhone = fatherPhone,
        motherName = motherName,
        motherPhone = motherPhone,
        emergencyContactName = emergencyContactName,
        emergencyContactPhone = emergencyContactPhone,
        emergencyContactRelation = emergencyContactRelation,
        isAdmin = isAdmin,
      )
        .onSuccess {
          emit("Parent contacts saved securely.")
          triggerBackgroundSyncIfOnline()
        }
        .onFailure { emit(it.message ?: "Could not update parent contacts.") }
    }
  }

  fun saveAlertRule(rule: AlertRuleEntity) {
    val isAdmin = isActiveAdminOrLocal()
    viewModelScope.launch {
      repository.saveAlertRule(rule, isAdmin)
        .onSuccess {
          emit("Alert rule updated.")
          evaluateAndNotifyAlerts(uiState.value.selectedDate)
          triggerBackgroundSyncIfOnline()
        }
        .onFailure { emit(it.message ?: "Only admins can update alert rules.") }
    }
  }

  fun evaluateAndNotifyAlerts(anchorDate: String = uiState.value.selectedDate) {
    viewModelScope.launch {
      val fresh = repository.evaluateAlertsNow(anchorDate)
      if (isActiveAdminOrLocal()) {
        fresh.take(3).forEach { alert ->
          LocalNotificationHelper.showAlert(getApplication(), alert)
        }
      }
    }
  }

  fun setNotificationRead(id: Long, isRead: Boolean) {
    viewModelScope.launch { repository.setNotificationRead(id, isRead) }
  }

  fun markAllNotificationsRead() {
    viewModelScope.launch {
      repository.markAllNotificationsRead()
      emit("All notifications marked read.")
    }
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
              departures = state.departureRecords,
              disruptions = state.disruptionRecords,
              schedules = state.departureSchedules,
              behaviorRecords = state.behaviorRecords,
              leaveRecords = state.leaveRecords,
            )
          } ?: error("Could not open output file.")
        }
      }
        .onSuccess { emit("Exported 12-sheet Excel workbook (.xlsx).") }
        .onFailure { emit("Excel export failed: ${it.message}") }
    }
  }

  fun exportPdfToUri(context: Context, uri: Uri, request: PdfReportRequest) {
    val state = uiState.value
    viewModelScope.launch {
      withContext(Dispatchers.IO) {
        runCatching {
          context.contentResolver.openOutputStream(uri)?.use { os ->
            PdfReportExporter.exportPdf(
              outputStream = os,
              request = request,
              students = state.students,
              attendance = state.attendance,
              departures = state.departureRecords,
              disruptions = state.disruptionRecords,
              settings = state.settings,
              behaviorRecords = state.behaviorRecords,
              profiles = state.profiles,
              assignments = state.assignments,
            )
          } ?: error("Could not open output file.")
        }
      }
        .onSuccess { emit("PDF report saved (${request.scope.label}).") }
        .onFailure { emit("PDF export failed: ${it.message}") }
    }
  }

  fun sharePdfReport(context: Context, request: PdfReportRequest) {
    val state = uiState.value
    viewModelScope.launch {
      val result = withContext(Dispatchers.IO) {
        runCatching {
          val exportsDir = File(context.cacheDir, "exports").apply { mkdirs() }
          val fileName = "StudyPrep_${request.scope.name.lowercase()}_${request.startDate}_to_${request.endDate}.pdf"
          val outFile = File(exportsDir, fileName)
          outFile.outputStream().use { os ->
            PdfReportExporter.exportPdf(
              outputStream = os,
              request = request,
              students = state.students,
              attendance = state.attendance,
              departures = state.departureRecords,
              disruptions = state.disruptionRecords,
              settings = state.settings,
              behaviorRecords = state.behaviorRecords,
              profiles = state.profiles,
              assignments = state.assignments,
            )
          }
          val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", outFile)
          uri to fileName
        }
      }
      result
        .onSuccess { (uri, name) ->
          val sendIntent = Intent(Intent.ACTION_SEND).apply {
            type = "application/pdf"
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, "Study Prep PDF: $name")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
          }
          context.startActivity(
            Intent.createChooser(sendIntent, "Share PDF report")
              .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
          )
        }
        .onFailure { emit("PDF share failed: ${it.message}") }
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

  // --- Self-Hosted App Updates (Supabase private bucket, no Google Play / Firebase) ---

  fun checkForUpdates(userInitiated: Boolean = true) {
    val currentState = _updateState.value
    if (currentState is AppUpdateUiState.Checking ||
      currentState is AppUpdateUiState.Downloading ||
      currentState is AppUpdateUiState.Verifying
    ) {
      return
    }
    if (!userInitiated && autoUpdateCheckDone) return
    autoUpdateCheckDone = true

    viewModelScope.launch {
      if (!appUpdateManager.isConfigured()) {
        if (userInitiated) {
          _updateState.value = AppUpdateUiState.Error(
            message = "Supabase is not configured in this build.",
            showDialog = false,
          )
          emit("Supabase is not configured in this build.")
        }
        return@launch
      }

      val session = syncManager.getValidSession().getOrElse { err ->
        if (userInitiated) {
          val msg = "Please sign in with an approved account to check for updates."
          _updateState.value = AppUpdateUiState.Error(message = msg, showDialog = false)
          emit(msg)
        }
        return@launch
      }

      if (!session.isActive) {
        if (userInitiated) {
          val msg = "Your account is pending Admin approval before updates can be downloaded."
          _updateState.value = AppUpdateUiState.Error(message = msg, showDialog = false)
          emit(msg)
        }
        return@launch
      }

      if (userInitiated) {
        _updateState.value = AppUpdateUiState.Checking
      }

      val installedCode = BuildConfig.VERSION_CODE
      val installedName = BuildConfig.VERSION_NAME

      appUpdateManager.fetchLatestRelease(session.accessToken)
        .onSuccess { latest ->
          if (AppUpdateValidator.isUpdateAvailable(installedCode, latest) && latest != null) {
            val savedBytes = appUpdateManager.getPartialBytes(latest)
            val cur = _updateState.value
            // Preserve an active paused/ready state for the same release if already restored
            if (cur is AppUpdateUiState.Paused && cur.release.versionCode == latest.versionCode) {
              if (userInitiated) _updateState.value = cur.copy(showDialog = true)
            } else if (cur is AppUpdateUiState.ReadyToInstall && cur.release.versionCode == latest.versionCode) {
              _updateState.value = cur
            } else {
              _updateState.value = AppUpdateUiState.Available(
                release = latest,
                installedVersionCode = installedCode,
                installedVersionName = installedName,
                resumeBytes = savedBytes,
              )
            }
          } else {
            _updateState.value = AppUpdateUiState.UpToDate(System.currentTimeMillis())
            if (userInitiated) {
              emit("Study Prep Attendance v$installedName ($installedCode) is up to date.")
            }
          }
        }
        .onFailure { err ->
          if (userInitiated) {
            val msg = err.message ?: "Could not check for updates."
            _updateState.value = AppUpdateUiState.Error(
              message = msg,
              release = null,
              installedVersionCode = installedCode,
              installedVersionName = installedName,
              showDialog = false,
            )
            emit(msg)
          }
        }
    }
  }

  fun startUpdateDownload(release: AppReleaseInfo) {
    val currentState = _updateState.value
    if (currentState is AppUpdateUiState.Downloading || currentState is AppUpdateUiState.Verifying) {
      if (currentState is AppUpdateUiState.Downloading && !currentState.showDialog) {
        _updateState.value = currentState.copy(showDialog = true)
      }
      return
    }
    val installedCode = BuildConfig.VERSION_CODE
    val installedName = BuildConfig.VERSION_NAME
    updateDialogVisible = true

    updateDownloadJob?.cancel()
    updateDownloadJob = viewModelScope.launch {
      val session = syncManager.getValidSession().getOrElse { err ->
        val partialBytes = appUpdateManager.getPartialBytes(release)
        _updateState.value = AppUpdateUiState.Error(
          message = err.message ?: "Please sign in again to download the update.",
          release = release,
          installedVersionCode = installedCode,
          installedVersionName = installedName,
          showDialog = true,
          bytesRead = partialBytes,
          totalBytes = release.fileSizeBytes,
          hasPartialFile = partialBytes > 0L,
        )
        return@launch
      }

      val initialBytes = appUpdateManager.getPartialBytes(release)
      val totalEst = release.fileSizeBytes
      val metered = isCurrentNetworkMetered()

      _updateState.value = AppUpdateUiState.Downloading(
        release = release,
        installedVersionCode = installedCode,
        installedVersionName = installedName,
        progress = if (totalEst > 0L) (initialBytes.toFloat() / totalEst.toFloat()).coerceIn(0f, 1f) else 0f,
        bytesRead = initialBytes,
        totalBytes = totalEst,
        statusMessage = if (initialBytes > 0L) {
          "Resuming from ${AppUpdateValidator.formatBytesMb(initialBytes)}…"
        } else {
          "Connecting to private update server…"
        },
        showDialog = updateDialogVisible,
        isMeteredNetwork = metered,
      )

      try {
        val result = appUpdateManager.downloadAndVerifyApkWithMetrics(
          release = release,
          accessToken = session.accessToken,
          installedVersionCode = installedCode,
          onMetrics = { m ->
            _updateState.value = AppUpdateUiState.Downloading(
              release = release,
              installedVersionCode = installedCode,
              installedVersionName = installedName,
              progress = m.progress,
              bytesRead = m.bytesRead,
              totalBytes = m.totalBytes,
              speedBytesPerSec = m.speedBytesPerSec,
              etaSeconds = m.etaSeconds,
              retryAttempt = m.retryAttempt,
              maxRetries = m.maxRetries,
              statusMessage = m.statusMessage,
              isRetrying = m.isRetrying,
              showDialog = updateDialogVisible,
              isMeteredNetwork = isCurrentNetworkMetered(),
            )
          },
          onVerifying = {
            _updateState.value = AppUpdateUiState.Verifying(
              release = release,
              installedVersionCode = installedCode,
              installedVersionName = installedName,
            )
          },
          tokenRefresher = {
            syncManager.forceRefreshSession().map { it.accessToken }
          },
        )

        result.onSuccess { apkFile ->
          val ready = AppUpdateUiState.ReadyToInstall(
            release = release,
            installedVersionCode = installedCode,
            installedVersionName = installedName,
            apkFile = apkFile,
            needsUnknownSourcesPermission = !appUpdateManager.canRequestPackageInstalls(),
          )
          _updateState.value = ready
          if (!ready.needsUnknownSourcesPermission) {
            installReadyUpdate(ready)
          }
        }.onFailure { err ->
          val partialBytes = appUpdateManager.getPartialBytes(release)
          val isRetryExhausted = err is AppUpdateManager.RetryExhaustedException
          val isNetworkLike = isRetryExhausted ||
            (err is java.io.IOException &&
              err !is AppUpdateManager.StorageSpaceException &&
              err !is AppUpdateManager.AuthExpiredException)
          if (isRetryExhausted) {
            val total = if (release.fileSizeBytes > 0L) release.fileSizeBytes else err.totalBytes
            _updateState.value = AppUpdateUiState.Paused(
              release = release,
              installedVersionCode = installedCode,
              installedVersionName = installedName,
              progress = if (total > 0L) (partialBytes.toFloat() / total.toFloat()).coerceIn(0f, 1f) else 0f,
              bytesRead = partialBytes,
              totalBytes = total,
              waitingForNetwork = true,
              message = err.message ?: "Connection interrupted. Download will resume automatically when internet returns.",
              showDialog = updateDialogVisible,
            )
          } else {
            _updateState.value = AppUpdateUiState.Error(
              message = err.message ?: "Failed to download and verify the update APK.",
              release = release,
              installedVersionCode = installedCode,
              installedVersionName = installedName,
              showDialog = true,
              bytesRead = partialBytes,
              totalBytes = release.fileSizeBytes,
              hasPartialFile = partialBytes > 0L,
              canAutoResumeOnNetwork = isNetworkLike && partialBytes > 0L,
            )
          }
        }
      } catch (_: CancellationException) {
        // Handled explicitly by pauseUpdateDownload / cancelUpdateDownload
      }
    }
  }

  fun pauseUpdateDownload() {
    val cur = _updateState.value
    val release = when (cur) {
      is AppUpdateUiState.Downloading -> cur.release
      else -> return
    }
    val total = maxOf(cur.totalBytes, release.fileSizeBytes)
    updateDownloadJob?.cancel()
    updateDownloadJob = null
    appUpdateManager.abortActiveCall()
    val saved = appUpdateManager.markPaused(
      release = release,
      expectedTotalBytes = total,
      userPaused = true,
      message = "Paused by user. Progress saved.",
      waitingForNetwork = false,
    )
    val bytes = saved?.bytesDownloaded ?: cur.bytesRead
    _updateState.value = AppUpdateUiState.Paused(
      release = release,
      installedVersionCode = cur.installedVersionCode,
      installedVersionName = cur.installedVersionName,
      progress = if (total > 0L) (bytes.toFloat() / total.toFloat()).coerceIn(0f, 1f) else cur.progress,
      bytesRead = bytes,
      totalBytes = total,
      waitingForNetwork = false,
      message = "Progress safely saved. Tap Resume anytime to continue.",
      showDialog = updateDialogVisible,
    )
    emit("Update paused at ${AppUpdateValidator.formatBytesMb(bytes)}.")
  }

  fun resumeUpdateDownload(release: AppReleaseInfo) {
    startUpdateDownload(release)
  }

  fun cancelUpdateDownload(release: AppReleaseInfo? = null) {
    updateDownloadJob?.cancel()
    updateDownloadJob = null
    appUpdateManager.cancelDownload(release)
    updateDialogVisible = true
    _updateState.value = AppUpdateUiState.Idle
    emit("Update download cancelled.")
  }

  fun hideUpdateDialog() {
    updateDialogVisible = false
    when (val cur = _updateState.value) {
      is AppUpdateUiState.Downloading -> _updateState.value = cur.copy(showDialog = false)
      is AppUpdateUiState.Paused -> _updateState.value = cur.copy(showDialog = false)
      is AppUpdateUiState.Error -> _updateState.value = cur.copy(showDialog = false)
      else -> Unit
    }
  }

  fun showUpdateDialog() {
    updateDialogVisible = true
    when (val cur = _updateState.value) {
      is AppUpdateUiState.Downloading -> _updateState.value = cur.copy(showDialog = true)
      is AppUpdateUiState.Paused -> _updateState.value = cur.copy(showDialog = true)
      is AppUpdateUiState.Error -> _updateState.value = cur.copy(showDialog = true)
      else -> Unit
    }
  }

  private fun autoResumeUpdateIfAllowed(release: AppReleaseInfo) {
    val saved = appUpdateManager.restorePersistedState(BuildConfig.VERSION_CODE)
    if (saved != null && saved.userPaused) return
    if (sessionStore.getCurrent() == null) return
    if (updateDownloadJob?.isActive == true) return
    viewModelScope.launch {
      startUpdateDownload(release)
    }
  }

  private fun restorePersistedUpdateState() {
    val installedCode = BuildConfig.VERSION_CODE
    val installedName = BuildConfig.VERSION_NAME
    val saved = appUpdateManager.restorePersistedState(installedCode) ?: return
    val total = maxOf(saved.expectedTotalBytes, saved.release.fileSizeBytes)
    val bytes = saved.bytesDownloaded
    when (saved.status) {
      SavedDownloadStatus.READY -> {
        val apkFile = appUpdateManager.getReadyApkFile(saved.release) ?: return
        _updateState.value = AppUpdateUiState.ReadyToInstall(
          release = saved.release,
          installedVersionCode = installedCode,
          installedVersionName = installedName,
          apkFile = apkFile,
          needsUnknownSourcesPermission = !appUpdateManager.canRequestPackageInstalls(),
        )
      }
      SavedDownloadStatus.WAITING_FOR_NETWORK,
      SavedDownloadStatus.PAUSED,
      SavedDownloadStatus.DOWNLOADING,
      SavedDownloadStatus.ERROR,
      -> {
        if (bytes > 0L) {
          _updateState.value = AppUpdateUiState.Paused(
            release = saved.release,
            installedVersionCode = installedCode,
            installedVersionName = installedName,
            progress = if (total > 0L) (bytes.toFloat() / total.toFloat()).coerceIn(0f, 1f) else 0f,
            bytesRead = bytes,
            totalBytes = total,
            waitingForNetwork = saved.status == SavedDownloadStatus.WAITING_FOR_NETWORK && !saved.userPaused,
            message = saved.lastError.ifBlank {
              "Saved progress restored (${AppUpdateValidator.formatBytesMb(bytes)}). Tap Resume to continue."
            },
            showDialog = false, // Non-intrusive on cold start; resume from Settings or auto-resume
          )
        }
      }
    }
  }

  private fun registerUpdateNetworkMonitor() {
    if (updateNetworkCallbackRegistered) return
    val cm = updateConnectivityManager ?: return
    runCatching {
      lastUpdateNetworkHandle = cm.activeNetwork?.networkHandle
      val req = NetworkRequest.Builder()
        .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        .build()
      cm.registerNetworkCallback(req, updateNetworkCallback)
      updateNetworkCallbackRegistered = true
    }
  }

  private fun unregisterUpdateNetworkMonitor() {
    if (!updateNetworkCallbackRegistered) return
    val cm = updateConnectivityManager ?: return
    runCatching {
      cm.unregisterNetworkCallback(updateNetworkCallback)
      updateNetworkCallbackRegistered = false
    }
  }

  private fun isCurrentNetworkMetered(): Boolean {
    val cm = updateConnectivityManager ?: return false
    val active = cm.activeNetwork ?: return false
    val caps = cm.getNetworkCapabilities(active) ?: return false
    return !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
  }

  fun installReadyUpdate(ready: AppUpdateUiState.ReadyToInstall) {
    when (val result = appUpdateManager.launchInstaller(ready.apkFile)) {
      InstallLaunchResult.Launched -> {
        emit("Opening Android installer to upgrade to v${ready.release.versionName}…")
        _updateState.value = ready.copy(needsUnknownSourcesPermission = false)
      }
      InstallLaunchResult.NeedsUnknownSourcesPermission -> {
        _updateState.value = ready.copy(needsUnknownSourcesPermission = true)
      }
      is InstallLaunchResult.Failed -> {
        _updateState.value = AppUpdateUiState.Error(
          message = result.message,
          release = ready.release,
          installedVersionCode = ready.installedVersionCode,
          installedVersionName = ready.installedVersionName,
          showDialog = true,
        )
      }
    }
  }

  fun getUnknownSourcesSettingsIntent(): Intent? = appUpdateManager.createUnknownSourcesSettingsIntent()

  fun retryInstallAfterUnknownSourcesSettings() {
    val ready = _updateState.value as? AppUpdateUiState.ReadyToInstall ?: return
    if (appUpdateManager.canRequestPackageInstalls()) {
      installReadyUpdate(ready.copy(needsUnknownSourcesPermission = false))
    }
  }

  fun dismissUpdateDialog() {
    when (val current = _updateState.value) {
      is AppUpdateUiState.Available,
      is AppUpdateUiState.ReadyToInstall,
      -> _updateState.value = AppUpdateUiState.Idle
      is AppUpdateUiState.Paused -> _updateState.value = current.copy(showDialog = false)
      is AppUpdateUiState.Downloading -> _updateState.value = current.copy(showDialog = false)
      is AppUpdateUiState.Error -> _updateState.value = current.copy(showDialog = false)
      else -> Unit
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

  private data class MetaState(
    val backupLogs: List<BackupLogEntity>,
    val auditLogs: List<AuditLogEntity>,
    val serverAuditLogs: List<CachedServerAuditEntity>,
    val pendingDeletionsCount: Int,
    val health: DatabaseHealth,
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

  private data class AuthUiState(
    val loading: Boolean,
    val error: String?,
    val success: String?,
    val forgot: Boolean,
    val dialogSignal: Long,
  )

  private data class V4State(
    val categories: List<BehaviorCategoryEntity>,
    val records: List<BehaviorRecordEntity>,
    val leaves: List<LeaveRecordEntity>,
    val rules: List<AlertRuleEntity>,
    val notifications: List<AdminNotificationEntity>,
  )

  private data class CombinedAuthExtras(
    val authUi: AuthUiState,
    val resetState: PasswordResetState,
    val canUndo: Boolean,
    val updateState: AppUpdateUiState,
    val departureSchedules: List<DepartureScheduleEntity>,
    val departureRecords: List<DepartureRecordEntity>,
    val disruptionRecords: List<DisruptionRecordEntity>,
    val v4: V4State,
    val selectedProfileStudentId: Long?,
    val dashboardFilter: DashboardFilterType,
    val unreadCount: Int,
  )
}

data class PasswordResetState(
  val isActive: Boolean = false,
  val recoveryAccessToken: String? = null,
  val email: String = "",
  val isSignedInChangePassword: Boolean = false,
  val isLoading: Boolean = false,
  val error: String? = null,
  val successMessage: String? = null,
)

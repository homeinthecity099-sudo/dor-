package com.example.ui

import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AdminPanelSettings
import androidx.compose.material.icons.filled.Assessment
import androidx.compose.material.icons.filled.Backup
import androidx.compose.material.icons.filled.BarChart
import androidx.compose.material.icons.filled.Dashboard
import androidx.compose.material.icons.filled.FormatListBulleted
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material.icons.filled.MoreHoriz
import androidx.compose.material.icons.filled.PlaylistAddCheck
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.SupervisorAccount
import androidx.compose.material.icons.filled.TableChart
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.domain.AppDestination
import com.example.domain.DateUtils
import com.example.domain.UiStrings
import com.example.ui.components.AccountAuthDialog
import com.example.ui.components.AddEditStudentDialog
import com.example.ui.components.ImportPreviewDialog
import com.example.ui.components.SaveStatusPill
import com.example.ui.components.SyncStatusPill
import com.example.ui.components.UpdateDialog
import com.example.io.PdfReportRequest
import com.example.ui.screens.AdminOverviewScreen
import com.example.ui.screens.AdminPanelScreen
import com.example.ui.screens.BackupCenterScreen
import com.example.ui.screens.DailySheetScreen
import com.example.ui.screens.DashboardScreen
import com.example.ui.screens.ExcelMatrixScreen
import com.example.ui.screens.LateDeparturesScreen
import com.example.ui.screens.ReportsScreen
import com.example.ui.screens.ResetPasswordScreen
import com.example.ui.screens.SeparatedListsScreen
import com.example.ui.screens.SettingsScreen
import com.example.ui.screens.StatisticsScreen
import com.example.ui.screens.StudentsScreen
import com.example.ui.theme.StudyPrepTheme

private data class NavItem(
  val destination: AppDestination,
  val label: String,
  val icon: ImageVector,
)

private data class PendingCsvExport(
  val headers: List<String>,
  val rows: List<List<String>>,
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun StudyPrepApp(viewModel: StudyPrepViewModel) {
  val state by viewModel.uiState.collectAsStateWithLifecycle()
  val context = LocalContext.current
  val snackbarHostState = remember { SnackbarHostState() }

  var showQuickAddStudent by remember { mutableStateOf(false) }
  var showMoreSheet by remember { mutableStateOf(false) }
  var showAuthDialog by remember { mutableStateOf(false) }
  var pendingExcelRange by remember { mutableStateOf<Pair<String, String>?>(null) }
  var pendingCsvExport by remember { mutableStateOf<PendingCsvExport?>(null) }
  var pendingPdfRequest by remember { mutableStateOf<PdfReportRequest?>(null) }

  LaunchedEffect(Unit) {
    viewModel.messages.collect { msg ->
      snackbarHostState.showSnackbar(msg)
    }
  }

  LaunchedEffect(state.authDialogOpenSignal) {
    if (state.authDialogOpenSignal > 0L) {
      showAuthDialog = true
    }
  }

  // Zero-permission SAF launchers
  val importSpreadsheetLauncher = rememberLauncherForActivityResult(
    ActivityResultContracts.OpenDocument()
  ) { uri: Uri? ->
    if (uri != null) {
      val name = queryDisplayName(context, uri) ?: "roster.xlsx"
      viewModel.loadImportSpreadsheet(context, uri, name)
    }
  }

  val exportExcelLauncher = rememberLauncherForActivityResult(
    ActivityResultContracts.CreateDocument("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet")
  ) { uri: Uri? ->
    val range = pendingExcelRange
    if (uri != null && range != null) {
      viewModel.exportWorkbookToUri(context, uri, range.first, range.second)
    }
    pendingExcelRange = null
  }

  val exportTemplateLauncher = rememberLauncherForActivityResult(
    ActivityResultContracts.CreateDocument("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet")
  ) { uri: Uri? ->
    if (uri != null) viewModel.exportTemplateToUri(context, uri)
  }

  val exportJsonLauncher = rememberLauncherForActivityResult(
    ActivityResultContracts.CreateDocument("application/json")
  ) { uri: Uri? ->
    if (uri != null) viewModel.exportJsonToUri(context, uri)
  }

  val importJsonLauncher = rememberLauncherForActivityResult(
    ActivityResultContracts.OpenDocument()
  ) { uri: Uri? ->
    if (uri != null) {
      val name = queryDisplayName(context, uri) ?: "backup.json"
      viewModel.loadBackupPreviewFromUri(context, uri, name)
    }
  }

  val exportCsvLauncher = rememberLauncherForActivityResult(
    ActivityResultContracts.CreateDocument("text/csv")
  ) { uri: Uri? ->
    val pending = pendingCsvExport
    if (uri != null && pending != null) {
      viewModel.exportCsvToUri(context, uri, pending.headers, pending.rows)
    }
    pendingCsvExport = null
  }

  val selectBackupFolderLauncher = rememberLauncherForActivityResult(
    ActivityResultContracts.OpenDocumentTree()
  ) { uri: Uri? ->
    if (uri != null) {
      try {
        val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        context.contentResolver.takePersistableUriPermission(uri, flags)
      } catch (_: SecurityException) {
        // Persistable permission may not be offered by all providers
      }
      viewModel.setBackupFolderUri(uri)
    }
  }

  val unknownSourcesLauncher = rememberLauncherForActivityResult(
    ActivityResultContracts.StartActivityForResult()
  ) {
    viewModel.retryInstallAfterUnknownSourcesSettings()
  }

  val exportPdfLauncher = rememberLauncherForActivityResult(
    ActivityResultContracts.CreateDocument("application/pdf")
  ) { uri: Uri? ->
    val req = pendingPdfRequest
    if (uri != null && req != null) {
      viewModel.exportPdfToUri(context, uri, req)
    }
    pendingPdfRequest = null
  }

  fun launchExcelExport(start: String, end: String) {
    pendingExcelRange = start to end
    exportExcelLauncher.launch("StudyPrep_${start}_to_$end.xlsx")
  }

  fun launchPdfExport(request: PdfReportRequest) {
    pendingPdfRequest = request
    exportPdfLauncher.launch("StudyPrep_${request.scope.name.lowercase()}_${request.startDate}_to_${request.endDate}.pdf")
  }

  fun launchSpreadsheetImport() {
    importSpreadsheetLauncher.launch(
      arrayOf(
        "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
        "application/vnd.ms-excel",
        "text/csv",
        "text/comma-separated-values",
        "text/plain",
        "*/*",
      )
    )
  }

  // Handle system back from secondary screens
  BackHandler(enabled = state.destination != AppDestination.DASHBOARD) {
    if (state.destination == AppDestination.RESET_PASSWORD) {
      viewModel.closeResetPasswordScreen()
    } else {
      viewModel.navigateTo(AppDestination.DASHBOARD)
    }
  }

  val strings = state.strings
  val allNavItems = remember(strings) { buildAllNavItems(strings) }
  val compactPrimaryItems = remember(allNavItems) {
    listOf(
      allNavItems[0], // Dashboard
      allNavItems[2], // Daily Sheet
      allNavItems[3], // Matrix
      allNavItems[7], // Students
    )
  }
  val compactMoreItems = remember(allNavItems) {
    listOf(
      allNavItems[1], // Admin Overview
      allNavItems[4], // Separated Lists
      allNavItems[5], // Late Departures (Дермондагон)
      allNavItems[6], // Statistics
      allNavItems[8], // Admin Panel
      allNavItems[9], // Reports
      allNavItems[10], // Backup Center
      allNavItems[11], // Settings
    )
  }

  StudyPrepTheme(themeMode = state.settings.themeMode) {
    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
      val useRail = maxWidth >= 700.dp

      Scaffold(
        contentWindowInsets = WindowInsets.safeDrawing,
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
          Column {
            TopAppBar(
              title = {
                Text(
                  text = labelForDestination(state.destination, strings),
                  maxLines = 1,
                  overflow = TextOverflow.Ellipsis,
                )
              },
              actions = {
                SyncStatusPill(
                  health = state.health,
                  session = state.session,
                  onClick = { showAuthDialog = true },
                  modifier = Modifier.padding(end = 6.dp),
                )
                SaveStatusPill(
                  health = state.health,
                  strings = strings,
                  modifier = Modifier.padding(end = 10.dp),
                )
              },
              colors = TopAppBarDefaults.topAppBarColors(
                containerColor = MaterialTheme.colorScheme.surface,
                titleContentColor = MaterialTheme.colorScheme.onSurface,
              ),
            )
            if (state.health.saveError != null) {
              Surface(
                color = MaterialTheme.colorScheme.errorContainer,
                modifier = Modifier.fillMaxWidth(),
              ) {
                Text(
                  text = "Database Save Warning: ${state.health.saveError}",
                  style = MaterialTheme.typography.labelMedium,
                  color = MaterialTheme.colorScheme.onErrorContainer,
                  modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
                )
              }
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
          }
        },
        bottomBar = {
          if (!useRail) {
            NavigationBar(
              windowInsets = WindowInsets.navigationBars,
              containerColor = MaterialTheme.colorScheme.surface,
            ) {
              compactPrimaryItems.forEach { item ->
                NavigationBarItem(
                  selected = state.destination == item.destination,
                  onClick = { viewModel.navigateTo(item.destination) },
                  icon = { Icon(item.icon, contentDescription = item.label) },
                  label = { Text(item.label, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                  modifier = Modifier.testTag("nav_${item.destination.name.lowercase()}"),
                )
              }
              val moreSelected = compactMoreItems.any { it.destination == state.destination }
              NavigationBarItem(
                selected = moreSelected,
                onClick = { showMoreSheet = true },
                icon = { Icon(Icons.Default.MoreHoriz, contentDescription = strings.navMore) },
                label = { Text(strings.navMore, maxLines = 1) },
                modifier = Modifier.testTag("nav_more"),
              )
            }
          }
        },
      ) { innerPadding ->
        Row(modifier = Modifier.fillMaxSize().padding(innerPadding)) {
          if (useRail) {
            Surface(
              color = MaterialTheme.colorScheme.surface,
              modifier = Modifier.fillMaxHeight(),
            ) {
              NavigationRail(
                modifier = Modifier.fillMaxHeight().verticalScroll(rememberScrollState()),
                containerColor = MaterialTheme.colorScheme.surface,
              ) {
                allNavItems.forEach { item ->
                  NavigationRailItem(
                    selected = state.destination == item.destination,
                    onClick = { viewModel.navigateTo(item.destination) },
                    icon = { Icon(item.icon, contentDescription = item.label) },
                    label = { Text(item.label, maxLines = 1) },
                    modifier = Modifier.testTag("rail_${item.destination.name.lowercase()}"),
                  )
                }
              }
            }
          }

          Box(modifier = Modifier.weight(1f).fillMaxHeight()) {
            when (state.destination) {
              AppDestination.DASHBOARD -> DashboardScreen(
                state = state,
                onNavigate = viewModel::navigateTo,
                onOpenAddStudent = { showQuickAddStudent = true },
                onCreateBackup = viewModel::createBackupNow,
              )
              AppDestination.ADMIN_OVERVIEW -> AdminOverviewScreen(
                state = state,
                onSelectDate = viewModel::selectDate,
                onSyncNow = viewModel::syncNow,
              )
              AppDestination.ADMIN_PANEL -> AdminPanelScreen(
                state = state,
                onSaveRoom = viewModel::saveRoom,
                onDeleteRoom = viewModel::deleteRoom,
                onUpdateTeacherRole = viewModel::updateTeacherRole,
                onCreateAssignment = viewModel::createAssignment,
                onDeleteAssignment = viewModel::deleteAssignment,
                onSaveDepartureSchedule = viewModel::saveDepartureSchedule,
              )
              AppDestination.DAILY_SHEET -> DailySheetScreen(
                state = state,
                onSelectDate = viewModel::selectDate,
                onCreateNewDate = viewModel::createNewDate,
                onSelectShift = viewModel::selectShift,
                onSaveCell = { student, period, status, mins, reason, notes ->
                  viewModel.saveAttendance(student, state.selectedDate, state.selectedShift, period, status, mins, reason, notes)
                },
                onMarkAllPresent = viewModel::markAllPresent,
                onUndo = viewModel::undoLastChange,
                onOpenAddStudent = { showQuickAddStudent = true },
                onOpenImportExcel = ::launchSpreadsheetImport,
                onMessage = viewModel::showMessage,
                onFinalizeCell = viewModel::finalizeAttendanceCell,
                onRecordDisruption = { student, period, reason ->
                  viewModel.recordDisruption(student, period, reason)
                },
              )
              AppDestination.EXCEL_MATRIX -> ExcelMatrixScreen(
                state = state,
                onSelectShift = viewModel::selectShift,
                onCycleCell = viewModel::cycleMatrixCell,
                onExportExcel = ::launchExcelExport,
              )
              AppDestination.SEPARATED_LISTS -> SeparatedListsScreen(
                state = state,
                onExportCsv = { defaultName, headers, rows ->
                  pendingCsvExport = PendingCsvExport(headers, rows)
                  exportCsvLauncher.launch(defaultName)
                },
                onMessage = viewModel::showMessage,
              )
              AppDestination.LATE_DEPARTURES -> LateDeparturesScreen(
                state = state,
                onSelectDate = viewModel::selectDate,
                onRecordDeparture = viewModel::recordDeparture,
                onFinalizeRecord = viewModel::finalizeDepartureRecord,
                onDeleteRecord = viewModel::deleteDepartureRecord,
              )
              AppDestination.STATISTICS -> StatisticsScreen(state = state)
              AppDestination.STUDENTS -> StudentsScreen(
                state = state,
                onAddStudent = viewModel::addStudent,
                onUpdateStudent = viewModel::updateStudent,
                onSetArchived = viewModel::setStudentArchived,
                onDeleteStudent = viewModel::deleteStudent,
                onOpenImportExcel = ::launchSpreadsheetImport,
                onDownloadTemplate = { exportTemplateLauncher.launch("StudyPrep_Import_Template.xlsx") },
              )
              AppDestination.REPORTS -> ReportsScreen(
                state = state,
                onExportExcel = ::launchExcelExport,
                onExportPdf = ::launchPdfExport,
                onSharePdf = { req -> viewModel.sharePdfReport(context, req) },
              )
              AppDestination.BACKUP_CENTER -> BackupCenterScreen(
                state = state,
                onCreateBackupNow = viewModel::createBackupNow,
                onSelectBackupFolder = { selectBackupFolderLauncher.launch(null) },
                onExportJson = { exportJsonLauncher.launch("StudyPrep_Backup_${DateUtils.formatTimestampForFile()}.json") },
                onImportJson = { importJsonLauncher.launch(arrayOf("application/json", "text/plain", "*/*")) },
                onExportExcelFull = {
                  val start = state.allDates.firstOrNull() ?: state.selectedDate
                  val end = state.allDates.lastOrNull() ?: state.selectedDate
                  launchExcelExport(start, end)
                },
                onShareBackup = { log -> viewModel.shareBackupToPhone(context, log) },
                onShareExcelFull = {
                  val start = state.allDates.firstOrNull() ?: state.selectedDate
                  val end = state.allDates.lastOrNull() ?: state.selectedDate
                  viewModel.shareExcelWorkbook(context, start, end)
                },
                onRestoreLog = viewModel::restoreFromLog,
                onDeleteLog = viewModel::deleteBackupLog,
                onConfirmBackupPreview = viewModel::confirmRestoreBackupPreview,
                onDismissBackupPreview = viewModel::dismissBackupPreview,
              )
              AppDestination.SETTINGS -> SettingsScreen(
                state = state,
                onSaveSettings = viewModel::saveSettings,
                onSelectBackupFolder = { selectBackupFolderLauncher.launch(null) },
                onCheckForUpdates = { viewModel.checkForUpdates(userInitiated = true) },
                onPauseUpdateDownload = viewModel::pauseUpdateDownload,
                onResumeUpdateDownload = viewModel::resumeUpdateDownload,
                onCancelUpdateDownload = viewModel::cancelUpdateDownload,
                onShowUpdateDialog = viewModel::showUpdateDialog,
              )
              AppDestination.RESET_PASSWORD -> ResetPasswordScreen(
                resetState = state.passwordReset,
                onSubmitReset = viewModel::submitPasswordReset,
                onRequestNewLink = viewModel::requestNewLinkFromReset,
                onBack = viewModel::closeResetPasswordScreen,
              )
            }
          }
        }
      }

      if (showMoreSheet) {
        ModalBottomSheet(onDismissRequest = { showMoreSheet = false }) {
          Column(
            modifier = Modifier
              .verticalScroll(rememberScrollState())
              .windowInsetsPadding(WindowInsets.navigationBars)
              .padding(bottom = 16.dp),
          ) {
            Text(
              strings.appTitle,
              style = MaterialTheme.typography.titleMedium,
              modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
            )
            HorizontalDivider()
            compactMoreItems.forEach { item ->
              ListItem(
                headlineContent = { Text(item.label) },
                leadingContent = {
                  Icon(
                    item.icon,
                    contentDescription = item.label,
                    tint = if (state.destination == item.destination) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                  )
                },
                modifier = Modifier.clickable {
                  viewModel.navigateTo(item.destination)
                  showMoreSheet = false
                },
              )
            }
          }
        }
      }

      if (showQuickAddStudent) {
        AddEditStudentDialog(
          existing = null,
          strings = strings,
          onDismiss = { showQuickAddStudent = false },
          onSave = { code, name, cls, grp, room, notes ->
            viewModel.addStudent(code, name, cls, grp, room, notes)
            showQuickAddStudent = false
          },
        )
      }

      state.importPreview?.let { preview ->
        ImportPreviewDialog(
          preview = preview,
          strings = strings,
          onToggleRow = viewModel::toggleImportCandidate,
          onDismiss = viewModel::dismissImportPreview,
          onConfirm = viewModel::confirmImportStudents,
        )
      }

      if (showAuthDialog) {
        AccountAuthDialog(
          session = state.session,
          health = state.health,
          authLoading = state.authLoading,
          authError = state.authError,
          authSuccess = state.authSuccess,
          initialForgotMode = state.openAuthDialogForgotMode,
          initialEmail = state.passwordReset.email,
          onDismiss = {
            viewModel.clearAuthError()
            showAuthDialog = false
          },
          onClearMessages = viewModel::clearAuthError,
          onSignIn = viewModel::signIn,
          onSignUpTeacher = viewModel::signUpTeacher,
          onRequestPasswordReset = viewModel::requestPasswordReset,
          onOpenResetScreen = { email, forCurrentUser ->
            showAuthDialog = false
            viewModel.clearAuthError()
            viewModel.openResetPasswordScreen(email, forCurrentUser)
          },
          onSyncNow = viewModel::syncNow,
          onSignOut = viewModel::signOut,
        )
      }

      UpdateDialog(
        updateState = state.updateState,
        onStartDownload = viewModel::startUpdateDownload,
        onPauseDownload = viewModel::pauseUpdateDownload,
        onResumeDownload = viewModel::resumeUpdateDownload,
        onCancelDownload = viewModel::cancelUpdateDownload,
        onHideDialog = viewModel::hideUpdateDialog,
        onInstallApk = viewModel::installReadyUpdate,
        onOpenUnknownSourcesSettings = {
          val intent = viewModel.getUnknownSourcesSettingsIntent()
          if (intent != null) {
            // Remove NEW_TASK when launching via ActivityResultContract so Android returns cleanly
            intent.flags = intent.flags and Intent.FLAG_ACTIVITY_NEW_TASK.inv()
            unknownSourcesLauncher.launch(intent)
          } else {
            viewModel.retryInstallAfterUnknownSourcesSettings()
          }
        },
        onRetryCheck = { viewModel.checkForUpdates(userInitiated = true) },
        onDismiss = viewModel::dismissUpdateDialog,
      )
    }
  }
}

private fun buildAllNavItems(strings: UiStrings): List<NavItem> = listOf(
  NavItem(AppDestination.DASHBOARD, strings.navDashboard, Icons.Default.Dashboard),
  NavItem(AppDestination.ADMIN_OVERVIEW, "Dorm Overview", Icons.Default.SupervisorAccount),
  NavItem(AppDestination.DAILY_SHEET, strings.navDaily, Icons.Default.PlaylistAddCheck),
  NavItem(AppDestination.EXCEL_MATRIX, strings.navMatrix, Icons.Default.TableChart),
  NavItem(AppDestination.SEPARATED_LISTS, strings.navLists, Icons.Default.FormatListBulleted),
  NavItem(AppDestination.LATE_DEPARTURES, strings.navLateDepartures, Icons.Default.Schedule),
  NavItem(AppDestination.STATISTICS, strings.navStatistics, Icons.Default.BarChart),
  NavItem(AppDestination.STUDENTS, strings.navStudents, Icons.Default.Groups),
  NavItem(AppDestination.ADMIN_PANEL, "Admin Panel", Icons.Default.AdminPanelSettings),
  NavItem(AppDestination.REPORTS, strings.navReports, Icons.Default.Assessment),
  NavItem(AppDestination.BACKUP_CENTER, strings.navBackup, Icons.Default.Backup),
  NavItem(AppDestination.SETTINGS, strings.navSettings, Icons.Default.Settings),
)

private fun labelForDestination(dest: AppDestination, strings: UiStrings): String = when (dest) {
  AppDestination.DASHBOARD -> strings.appTitle
  AppDestination.ADMIN_OVERVIEW -> "Dormitory Overview"
  AppDestination.DAILY_SHEET -> strings.navDaily
  AppDestination.EXCEL_MATRIX -> strings.navMatrix
  AppDestination.SEPARATED_LISTS -> strings.navLists
  AppDestination.LATE_DEPARTURES -> strings.lateDeparturesTitle
  AppDestination.STATISTICS -> strings.navStatistics
  AppDestination.STUDENTS -> strings.navStudents
  AppDestination.ADMIN_PANEL -> "Admin Panel"
  AppDestination.REPORTS -> strings.navReports
  AppDestination.BACKUP_CENTER -> strings.navBackup
  AppDestination.SETTINGS -> strings.navSettings
  AppDestination.RESET_PASSWORD -> "Reset Password"
}

private fun queryDisplayName(context: android.content.Context, uri: Uri): String? {
  return try {
    context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
      if (cursor.moveToFirst()) cursor.getString(0) else null
    }
  } catch (_: Exception) {
    null
  }
}

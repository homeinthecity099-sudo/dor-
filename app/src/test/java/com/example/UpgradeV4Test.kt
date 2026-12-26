package com.example

import android.content.Context
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ApplicationProvider
import com.example.data.AppDatabase
import com.example.data.AttendanceEntity
import com.example.data.BehaviorRecordEntity
import com.example.data.CachedAssignmentEntity
import com.example.data.CachedProfileEntity
import com.example.data.DepartureRecordEntity
import com.example.data.DisruptionRecordEntity
import com.example.data.LeaveRecordEntity
import com.example.data.SettingsEntity
import com.example.data.StudentEntity
import com.example.data.StudyPrepRepository
import com.example.domain.AlertEvaluator
import com.example.domain.BehaviorClassification
import com.example.domain.DepartureScheduleCalculator
import com.example.domain.DepartureSession
import com.example.domain.EducatorActivityCalculator
import com.example.domain.EducatorStatus
import com.example.domain.InstantSearch
import com.example.domain.LateSeverity
import com.example.domain.PhoneValidator
import com.example.domain.V4Defaults
import com.example.io.PdfReportExporter
import com.example.io.PdfReportRequest
import com.example.io.PdfReportScope
import com.example.io.XlsxExporter
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.ZipInputStream
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class UpgradeV4Test {

  @Test
  fun versionIsBumpedToV4_0() {
    assertEquals(5, BuildConfig.VERSION_CODE)
    assertEquals("4.0", BuildConfig.VERSION_NAME)
  }

  @Test
  fun migration4to5_preservesExistingDataAndAddsV4Tables() {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val dbName = "test_mig_4_5_${System.nanoTime()}.db"

    // Create a genuine Room v4 schema DB on disk and insert pre-existing rows
    val config = SupportSQLiteOpenHelper.Configuration.builder(context)
      .name(dbName)
      .callback(object : SupportSQLiteOpenHelper.Callback(4) {
        override fun onCreate(db: SupportSQLiteDatabase) {
          db.execSQL(
            """CREATE TABLE IF NOT EXISTS `students` (
              `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
              `studentCode` TEXT NOT NULL, `fullName` TEXT NOT NULL,
              `gradeClass` TEXT NOT NULL, `groupName` TEXT NOT NULL,
              `room` TEXT NOT NULL, `dateAdded` TEXT NOT NULL,
              `isArchived` INTEGER NOT NULL, `notes` TEXT NOT NULL,
              `remoteId` TEXT, `syncState` TEXT NOT NULL, `updatedAt` INTEGER NOT NULL
            )"""
          )
          db.execSQL(
            """CREATE TABLE IF NOT EXISTS `departure_schedules` (
              `id` TEXT NOT NULL PRIMARY KEY,
              `dayOfWeek` INTEGER NOT NULL, `session` TEXT NOT NULL,
              `scheduledTime` TEXT NOT NULL, `updatedByName` TEXT NOT NULL,
              `remoteId` TEXT, `syncState` TEXT NOT NULL, `updatedAt` INTEGER NOT NULL
            )"""
          )
          db.execSQL(
            """CREATE TABLE IF NOT EXISTS `cached_server_audit` (
              `id` TEXT NOT NULL PRIMARY KEY,
              `eventTime` INTEGER NOT NULL, `date` TEXT NOT NULL,
              `shift` INTEGER NOT NULL, `period` INTEGER NOT NULL,
              `studentName` TEXT NOT NULL, `actorName` TEXT NOT NULL,
              `action` TEXT NOT NULL, `previousStatus` TEXT NOT NULL,
              `newStatus` TEXT NOT NULL, `detail` TEXT NOT NULL,
              `recordType` TEXT NOT NULL, `recordedValues` TEXT NOT NULL,
              `syncedFromOffline` INTEGER NOT NULL
            )"""
          )
          db.execSQL(
            "INSERT INTO `students` (`id`,`studentCode`,`fullName`,`gradeClass`,`groupName`,`room`,`dateAdded`,`isArchived`,`notes`,`remoteId`,`syncState`,`updatedAt`) " +
              "VALUES (10, '007', 'Алиев Фирдавс', '10A', 'G1', '204', '2026-01-10', 0, 'legacy note', 'rem-10', 'SYNCED', 1000)"
          )
          db.execSQL(
            "INSERT INTO `departure_schedules` (`id`,`dayOfWeek`,`session`,`scheduledTime`,`updatedByName`,`remoteId`,`syncState`,`updatedAt`) " +
              "VALUES ('1_MORNING', 1, 'MORNING', '07:05', 'Admin', NULL, 'PENDING', 1000)"
          )
          db.execSQL(
            "INSERT INTO `cached_server_audit` (`id`,`eventTime`,`date`,`shift`,`period`,`studentName`,`actorName`,`action`,`previousStatus`,`newStatus`,`detail`,`recordType`,`recordedValues`,`syncedFromOffline`) " +
              "VALUES ('aud-1', 1000, '2026-01-10', 1, 1, 'Алиев Фирдавс', 'Admin', 'MARK', '', 'P', 'legacy', 'ATTENDANCE', 'P', 0)"
          )
        }

        override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
      })
      .build()

    val helper = FrameworkSQLiteOpenHelperFactory().create(config)
    val db = helper.writableDatabase
    assertEquals(4, db.version)
    AppDatabase.MIGRATION_4_5.migrate(db)

    // Verify existing student preserved with default empty parent phone cols
    db.query("SELECT studentCode, fullName, fatherPhone, motherPhone FROM students WHERE id = 10").use { c ->
      assertTrue(c.moveToFirst())
      assertEquals("007", c.getString(0))
      assertEquals("Алиев Фирдавс", c.getString(1))
      assertEquals("", c.getString(2))
      assertEquals("", c.getString(3))
    }

    // Verify existing schedule preserved with isEnabled = 1
    db.query("SELECT scheduledTime, isEnabled FROM departure_schedules WHERE id = '1_MORNING'").use { c ->
      assertTrue(c.moveToFirst())
      assertEquals("07:05", c.getString(0))
      assertEquals(1, c.getInt(1))
    }

    // Verify v4 tables exist and accept writes
    val v4Tables = listOf(
      "behavior_categories",
      "behavior_records",
      "leave_records",
      "alert_rules",
      "admin_notifications",
    )
    for (tbl in v4Tables) {
      db.query("SELECT name FROM sqlite_master WHERE type='table' AND name='$tbl'").use { c ->
        assertTrue("Expected table $tbl after MIGRATION_4_5", c.moveToFirst())
      }
    }
    db.close()
    helper.close()
    context.deleteDatabase(dbName)
  }

  @Test
  fun lateSeverityAndDuplicateDeparturePreventionWork() = runTest {
    // Severity bands: 1-5m MILD, 6-15m MODERATE, 16+m SEVERE
    assertEquals(LateSeverity.ON_TIME, LateSeverity.fromMinutes(0))
    assertEquals(LateSeverity.MILD, LateSeverity.fromMinutes(1))
    assertEquals(LateSeverity.MILD, LateSeverity.fromMinutes(5))
    assertEquals(LateSeverity.MODERATE, LateSeverity.fromMinutes(6))
    assertEquals(LateSeverity.MODERATE, LateSeverity.fromMinutes(15))
    assertEquals(LateSeverity.SEVERE, LateSeverity.fromMinutes(16))

    assertEquals(10, DepartureScheduleCalculator.computeLateMinutes("07:00", "07:10"))
    assertEquals(0, DepartureScheduleCalculator.computeLateMinutes("07:00", "06:55"))

    val context = ApplicationProvider.getApplicationContext<Context>()
    val memDb = androidx.room.Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
      .allowMainThreadQueries()
      .build()
    try {
      val repo = StudyPrepRepository(context, memDb)
      repo.ensureInitialized()

      val studentId = repo.addStudent("001", "Каримов Самандар", "10A", "G1", "101", "").getOrThrow()
      val student = memDb.studentDao().getById(studentId)!!

      // First morning departure succeeds & locks immediately when finalizeNow = true
      val first = repo.recordDeparture(
        student = student,
        date = "2026-05-04", // Monday
        session = DepartureSession.MORNING,
        actualTime = "07:12",
        reason = "Slept in",
        notes = "",
        recordedById = "t1",
        recordedByName = "Teacher A",
        existingId = 0L,
        finalizeNow = true,
      ).getOrThrow()
      assertEquals(12, first.lateMinutes)
      assertTrue(first.isFinalized)

      // Duplicate entry for same student/date/session must be rejected
      val dup = repo.recordDeparture(
        student = student,
        date = "2026-05-04",
        session = DepartureSession.MORNING,
        actualTime = "07:20",
        reason = "Dup",
        notes = "",
        recordedById = "t1",
        recordedByName = "Teacher A",
        existingId = 0L,
        finalizeNow = true,
      )
      assertTrue(dup.isFailure)

      // Admin changes schedule from 07:00 to 07:10 — historical record MUST NOT change
      repo.saveDepartureSchedule(1, DepartureSession.MORNING, "07:10", "Admin", isEnabled = true).getOrThrow()
      val persisted = memDb.departureRecordDao().getByStudentDateSession(student.id, "2026-05-04", "MORNING")
      assertNotNull(persisted)
      assertEquals("07:00", persisted!!.scheduledTime)
      assertEquals(12, persisted.lateMinutes)

      // Bulk apply & disable session
      val updatedCount = repo.applyDepartureScheduleToDays(
        listOf(6, 7), DepartureSession.EVENING, "21:30", false, "Admin"
      ).getOrThrow()
      assertEquals(2, updatedCount)
      val schedules = memDb.departureScheduleDao().getAllOnce()
      assertFalse(DepartureScheduleCalculator.isSessionEnabled(schedules, "2026-05-09", DepartureSession.EVENING)) // Saturday
      assertFalse(DepartureScheduleCalculator.isSessionEnabled(schedules, "2026-05-10", DepartureSession.EVENING)) // Sunday
      assertTrue(DepartureScheduleCalculator.isSessionEnabled(schedules, "2026-05-04", DepartureSession.EVENING)) // Monday
    } finally {
      memDb.close()
    }
  }

  @Test
  fun behaviorJournal_categoriesSnapshotAndAdminImmutability() = runTest {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val memDb = androidx.room.Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
      .allowMainThreadQueries()
      .build()
    try {
      val repo = StudyPrepRepository(context, memDb)
      repo.ensureInitialized()

      val categories = memDb.behaviorCategoryDao().getAllOnce()
      assertEquals(6, categories.count { it.classification == BehaviorClassification.NEGATIVE.code })
      assertEquals(6, categories.count { it.classification == BehaviorClassification.POSITIVE.code })

      val studentId = repo.addStudent("002", "Раҳимова Мадина", "9B", "G2", "105", "").getOrThrow()
      val student = memDb.studentDao().getById(studentId)!!
      val origCat = categories.first { it.id == "neg_phone_rule" }

      val rec = repo.recordBehavior(
        student = student,
        category = origCat,
        date = "2026-05-05",
        incidentTime = "19:30",
        notes = "Phone during study prep",
        recordedById = "t1",
        recordedByName = "Teacher A",
      ).getOrThrow()
      assertTrue(rec.isFinalized)
      assertEquals(origCat.nameTj, rec.categoryLabel)

      // Admin renames category — old record keeps its original snapshot label
      repo.saveBehaviorCategory(origCat.copy(nameTj = "Номи нав"), isAdmin = true).getOrThrow()
      val afterRename = memDb.behaviorRecordDao().getById(rec.id)!!
      assertEquals(origCat.nameTj, afterRename.categoryLabel)

      // Teacher CANNOT void or add correction
      assertTrue(repo.adminVoidBehaviorRecord(rec.id, "Mistake", "Teacher A", isAdmin = false).isFailure)
      assertTrue(repo.adminAddBehaviorCorrection(rec.id, "Note", "Teacher A", isAdmin = false).isFailure)

      // Admin voids with reason — original fields preserved, audit logged
      repo.adminVoidBehaviorRecord(rec.id, "Wrong student selected", "Admin", isAdmin = true).getOrThrow()
      val voided = memDb.behaviorRecordDao().getById(rec.id)!!
      assertTrue(voided.isVoided)
      assertEquals("Wrong student selected", voided.voidReason)
      assertEquals(origCat.nameTj, voided.categoryLabel)
      assertEquals("Phone during study prep", voided.notes)
      val logs = memDb.auditLogDao().getAllOnce()
      assertTrue(logs.any { it.action == "BEHAVIOR_VOIDED" })
    } finally {
      memDb.close()
    }
  }

  @Test
  fun disruptions_multiplePerSession_staySeparateFromBehavior() = runTest {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val memDb = androidx.room.Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
      .allowMainThreadQueries()
      .build()
    try {
      val repo = StudyPrepRepository(context, memDb)
      repo.ensureInitialized()
      val studentId = repo.addStudent("003", "Қодиров Комрон", "11A", "G1", "301", "").getOrThrow()
      val student = memDb.studentDao().getById(studentId)!!

      repo.recordDisruption(student, "2026-05-05", 1, 1, "Talking", "", "t1", "Teacher A").getOrThrow()
      repo.recordDisruption(student, "2026-05-05", 1, 1, "Phone", "", "t1", "Teacher A").getOrThrow()

      assertEquals(2, memDb.disruptionRecordDao().getAllOnce().size)
      assertEquals(0, memDb.behaviorRecordDao().getAllOnce().size)
    } finally {
      memDb.close()
    }
  }

  @Test
  fun alerts_generateTajikDeduplicatedMessagesWithoutPhoneNumbers() {
    val rules = V4Defaults.defaultAlertRules()
    assertEquals(5, rules.size)

    val student = StudentEntity(
      id = 1L,
      studentCode = "004",
      fullName = "Каримов Али",
      gradeClass = "10A",
      groupName = "G1",
      room = "202",
      dateAdded = "2026-05-01",
      fatherPhone = "+992901234567",
      motherPhone = "+992935554433",
    )
    val deps = (1..3).map { i ->
      DepartureRecordEntity(
        id = i.toLong(),
        clientRecordId = "dep-$i",
        studentId = 1L,
        date = "2026-05-0${i + 3}",
        session = "MORNING",
        scheduledTime = "07:00",
        actualTime = "07:12",
        lateMinutes = 12,
      )
    }
    val generated = AlertEvaluator.evaluateAlerts(
      anchorDate = "2026-05-05",
      rules = rules,
      students = listOf(student),
      attendance = emptyList(),
      departures = deps,
      disruptions = emptyList(),
      behaviors = emptyList(),
    )
    // Should trigger late count (>=3) AND late minutes (>=30; 36m total)
    assertTrue(generated.any { it.ruleId == "rule_late_count_weekly" })
    assertTrue(generated.any { it.ruleId == "rule_late_min_weekly" })
    generated.forEach { n ->
      assertTrue("Expected Tajik text in alert: ${n.message}", n.message.contains("Хонанда"))
      assertFalse("Phone leaked in alert!", n.message.contains("901234567"))
      assertFalse("Phone leaked in alert!", n.message.contains("5554433"))
      assertTrue(n.dedupeKey.contains("|1|"))
    }
  }

  @Test
  fun phoneValidator_normalizesTajikAndE164() {
    assertEquals("+992901234567", PhoneValidator.normalize("901234567"))
    assertEquals("+992901234567", PhoneValidator.normalize("90 123-45-67"))
    assertEquals("+992901234567", PhoneValidator.normalize("+992 90 123 4567"))
    assertTrue(PhoneValidator.isValid("901234567"))
    assertTrue(PhoneValidator.isValid("+447700900123"))
    assertFalse(PhoneValidator.isValid("123"))
    assertEquals("tel:+992901234567", PhoneValidator.formatDialUri("901234567"))
    assertNull(PhoneValidator.formatDialUri("abc"))
  }

  @Test
  fun instantSearch_supportsTajikRussianLatinAndLeadingZeros() {
    val tajik = StudentEntity(id = 1, studentCode = "007", fullName = "Қодиров Ғайрат", gradeClass = "10A", room = "204", dateAdded = "2026-05-01")
    val russian = StudentEntity(id = 2, studentCode = "0042", fullName = "Алиев Фирдавс", gradeClass = "9B", room = "108", dateAdded = "2026-05-01")

    assertTrue(InstantSearch.matchesStudent(tajik, "Кодиров"))
    assertTrue(InstantSearch.matchesStudent(tajik, "Qodirov"))
    assertTrue(InstantSearch.matchesStudent(tajik, "Ғайрат"))
    assertTrue(InstantSearch.matchesStudent(tajik, "Gairat"))
    assertTrue(InstantSearch.matchesStudent(tajik, "007"))
    assertTrue(InstantSearch.matchesStudent(russian, "Aliev"))
    assertTrue(InstantSearch.matchesStudent(russian, "0042"))
    assertFalse(InstantSearch.matchesStudent(russian, "007"))
  }

  @Test
  fun educatorActivity_neverMarksOfflineAsInactive() {
    val profileOnlineDone = CachedProfileEntity("e1", "e1@test.tj", "Мураббӣ 1", "teacher", true, System.currentTimeMillis())
    val profileOffline = CachedProfileEntity("e2", "e2@test.tj", "Мураббӣ 2", "teacher", true, 1_000L) // very old sync
    val assignments = listOf(
      CachedAssignmentEntity(id = "a1", teacherId = "e1", studentRemoteId = null, groupName = "", gradeClass = "10A", room = ""),
      CachedAssignmentEntity(id = "a2", teacherId = "e2", studentRemoteId = null, groupName = "", gradeClass = "9B", room = ""),
    )
    val students = listOf(
      StudentEntity(id = 1, studentCode = "1", fullName = "S1", gradeClass = "10A", dateAdded = "2026-05-01"),
      StudentEntity(id = 2, studentCode = "2", fullName = "S2", gradeClass = "9B", dateAdded = "2026-05-01"),
    )
    val att = listOf(
      AttendanceEntity(studentId = 1, date = "2026-05-05", shift = 1, period = 1, status = "P", recordedById = "e1", updatedAt = System.currentTimeMillis())
    )
    val rows = EducatorActivityCalculator.compute(
      date = "2026-05-05",
      shift = 1,
      profiles = listOf(profileOnlineDone, profileOffline),
      assignments = assignments,
      students = students,
      attendance = att,
      nowMillis = System.currentTimeMillis(),
    )
    assertEquals(EducatorStatus.COMPLETED, rows.first { it.educatorId == "e1" }.status)
    assertEquals(EducatorStatus.NO_DATA, rows.first { it.educatorId == "e2" }.status)
  }

  @Test
  fun excelAndPdfExports_containBehaviorAndZeroParentPhones() {
    val secretFather = "+992909998877"
    val secretMother = "+992931112233"
    val secretEmerg = "+992987776655"
    val students = listOf(
      StudentEntity(
        id = 1,
        studentCode = "001",
        fullName = "Ғафуров Беҳрӯз",
        gradeClass = "10A",
        groupName = "G1",
        room = "201",
        dateAdded = "2026-05-01",
        fatherName = "Father Secret",
        fatherPhone = secretFather,
        motherName = "Mother Secret",
        motherPhone = secretMother,
        emergencyContactName = "Uncle Secret",
        emergencyContactPhone = secretEmerg,
      )
    )
    val beh = listOf(
      BehaviorRecordEntity(
        id = 1,
        clientRecordId = "b-1",
        studentId = 1,
        categoryId = "pos_helpful",
        categoryLabel = "Кӯмак ба ҳамсинфон",
        classification = BehaviorClassification.POSITIVE.code,
        date = "2026-05-05",
        incidentTime = "18:00",
        notes = "Helped clean hall",
        recordedByName = "Teacher A",
      )
    )
    val leaves = listOf(
      LeaveRecordEntity(
        id = 1,
        clientRecordId = "l-1",
        studentId = 1,
        startDate = "2026-05-01",
        expectedReturnDate = "2026-05-06",
        reason = "Family visit",
        recordedByName = "Admin",
      )
    )
    val xlsxOut = ByteArrayOutputStream()
    XlsxExporter.exportWorkbook(
      outputStream = xlsxOut,
      students = students,
      allAttendance = emptyList(),
      auditLogs = emptyList(),
      settings = SettingsEntity(schoolName = "Хобгоҳ"),
      focusDate = "2026-05-05",
      startDate = "2026-05-01",
      endDate = "2026-05-31",
      departures = emptyList(),
      disruptions = emptyList(),
      schedules = emptyList(),
      behaviorRecords = beh,
      leaveRecords = leaves,
    )
    val xlsxBytes = xlsxOut.toByteArray()
    assertTrue(xlsxBytes.isNotEmpty())

    var sheetCount = 0
    val allXml = StringBuilder()
    ZipInputStream(ByteArrayInputStream(xlsxBytes)).use { zip ->
      var entry = zip.nextEntry
      while (entry != null) {
        val text = zip.readBytes().toString(Charsets.UTF_8)
        if (entry.name.startsWith("xl/worksheets/sheet")) sheetCount++
        allXml.append(text)
        entry = zip.nextEntry
      }
    }
    assertEquals(12, sheetCount)
    val xmlText = allXml.toString()
    assertTrue(xmlText.contains("Behavior Journal"))
    assertTrue(xmlText.contains("Leave Records"))
    assertTrue(xmlText.contains("Кӯмак ба ҳамсинфон"))
    assertFalse("Father phone leaked into Excel!", xmlText.contains(secretFather))
    assertFalse("Mother phone leaked into Excel!", xmlText.contains(secretMother))
    assertFalse("Emergency phone leaked into Excel!", xmlText.contains(secretEmerg))

    // Verify all v4 PDF scopes build complete tables with zero leaked parent phones.
    // (Native android.graphics.pdf.PdfDocument binary rendering requires PDFium on a real device/emulator.)
    val pdfScopes = listOf(
      PdfReportScope.SUMMARY,
      PdfReportScope.STATISTICS,
      PdfReportScope.BEHAVIOR,
      PdfReportScope.EDUCATOR_ACTIVITY,
      PdfReportScope.STUDENT,
    )
    for (scope in pdfScopes) {
      val table = PdfReportExporter.buildTableData(
        req = PdfReportRequest(scope, "2026-05-01", "2026-05-31", studentId = 1L),
        activeStudents = students,
        studentById = students.associateBy { it.id },
        rangedAtt = emptyList(),
        rangedDep = emptyList(),
        rangedDis = emptyList(),
        rangedBeh = beh,
        profiles = listOf(CachedProfileEntity("e1", "e1@t.tj", "Мураббӣ 1", "teacher", true, 0L)),
        assignments = listOf(CachedAssignmentEntity(id = "a1", teacherId = "e1", studentRemoteId = null, groupName = "", gradeClass = "10A", room = "")),
        settings = SettingsEntity(schoolName = "Хобгоҳ"),
      )
      assertTrue("PDF table rows empty for $scope", table.rows.isNotEmpty())
      assertTrue("PDF table headers empty for $scope", table.headers.isNotEmpty())
      val combined = buildString {
        append(table.title).append('\n')
        append(table.subtitle).append('\n')
        append(table.summaryLine).append('\n')
        append(table.headers.joinToString(" ")).append('\n')
        table.rows.forEach { append(it.joinToString(" ")).append('\n') }
      }
      assertFalse("Father phone leaked into $scope PDF!", combined.contains("909998877"))
      assertFalse("Mother phone leaked into $scope PDF!", combined.contains("931112233"))
      assertFalse("Emergency phone leaked into $scope PDF!", combined.contains("987776655"))
      if (scope == PdfReportScope.BEHAVIOR || scope == PdfReportScope.STUDENT) {
        assertTrue("Behavior category missing in $scope PDF!", combined.contains("Кӯмак ба ҳамсинфон"))
      }
      if (scope == PdfReportScope.EDUCATOR_ACTIVITY) {
        assertTrue("Educator missing in EDUCATOR_ACTIVITY PDF!", combined.contains("Мураббӣ 1"))
      }
    }
  }
}

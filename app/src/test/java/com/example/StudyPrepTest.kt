package com.example

import android.app.Application
import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.AppDatabase
import com.example.data.AttendanceEntity
import com.example.data.SessionDateEntity
import com.example.data.SettingsEntity
import com.example.data.StudentEntity
import com.example.domain.AttendanceCalculator
import com.example.domain.AttendanceStatus
import com.example.domain.StandingLevel
import com.example.io.BackupJsonCodec
import com.example.io.SpreadsheetImporter
import com.example.io.XlsxExporter
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.ResponseBody.Companion.toResponseBody
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.ZipInputStream

@RunWith(RobolectricTestRunner::class)
class StudyPrepTest {
  private lateinit var context: Context
  private lateinit var db: AppDatabase

  @Before
  fun setUp() {
    context = ApplicationProvider.getApplicationContext<Application>()
    db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
      .allowMainThreadQueries()
      .build()
  }

  @After
  fun tearDown() {
    db.close()
  }

  @Test
  fun warningSystemThresholdsAreAccurate() {
    val settings = SettingsEntity()
    assertEquals(StandingLevel.NORMAL, AttendanceCalculator.computeStanding(0, 0, 0, settings))
    assertEquals(StandingLevel.NORMAL, AttendanceCalculator.computeStanding(0, 1, 19, settings))
    assertEquals(StandingLevel.ATTENTION, AttendanceCalculator.computeStanding(1, 0, 0, settings))
    assertEquals(StandingLevel.ATTENTION, AttendanceCalculator.computeStanding(0, 2, 10, settings))
    assertEquals(StandingLevel.ATTENTION, AttendanceCalculator.computeStanding(0, 1, 20, settings))
    assertEquals(StandingLevel.CRITICAL, AttendanceCalculator.computeStanding(3, 0, 0, settings))
    assertEquals(StandingLevel.CRITICAL, AttendanceCalculator.computeStanding(2, 2, 10, settings))
    assertEquals(StandingLevel.CRITICAL, AttendanceCalculator.computeStanding(0, 1, 45, settings))
  }

  @Test
  fun unmarkedStudentsNeverCountedAsAbsent() {
    val s1 = StudentEntity(id = 1, studentCode = "ST-001", fullName = "Алиев Фирдавс", gradeClass = "10A", room = "204", dateAdded = "2026-12-22")
    val s2 = StudentEntity(id = 2, studentCode = "ST-002", fullName = "Раҳимова Мадина", gradeClass = "10A", room = "108", dateAdded = "2026-12-22")
    val records = listOf(
      AttendanceEntity(studentId = 1, date = "2026-12-22", shift = 1, period = 1, status = "P"),
      AttendanceEntity(studentId = 1, date = "2026-12-22", shift = 1, period = 2, status = "L", lateMinutes = 10),
    )
    val stats = AttendanceCalculator.calculateDashboardStats("2026-12-22", listOf(s1, s2), records, SettingsEntity())
    assertEquals(2, stats.totalStudents)
    assertEquals(1, stats.markedStudents)
    assertEquals(1, stats.unmarkedStudents)
    assertEquals(0, stats.absentStudents)
    assertEquals(1, stats.lateStudents)
    assertEquals(10, stats.totalLateMinutes)
    assertEquals(100.0, stats.attendancePercent, 0.01)
  }

  @Test
  fun roomDatabasePreventsDuplicateAttendanceKeys() = runTest {
    val id = db.studentDao().insert(
      StudentEntity(studentCode = "ST-010", fullName = "Каримов Сайид", gradeClass = "9B", room = "301", dateAdded = "2026-12-22")
    )
    db.attendanceDao().upsert(AttendanceEntity(studentId = id, date = "2026-12-22", shift = 1, period = 1, status = "P"))
    db.attendanceDao().upsert(AttendanceEntity(studentId = id, date = "2026-12-22", shift = 1, period = 1, status = "L", lateMinutes = 12))
    val all = db.attendanceDao().getAllOnce()
    assertEquals(1, all.size)
    assertEquals("L", all.first().status)
    assertEquals(12, all.first().lateMinutes)
  }

  @Test
  fun backupJsonRoundTripAndLegacyRecoveryValidation() {
    val students = listOf(
      StudentEntity(id = 1, studentCode = "ST-001", fullName = "Ҳакимова Зуҳро", gradeClass = "11A", room = "102", dateAdded = "2026-12-22")
    )
    val attendance = listOf(
      AttendanceEntity(studentId = 1, date = "2026-12-22", shift = 1, period = 1, status = "A", reason = "No notice")
    )
    val json = BackupJsonCodec.encode(students, attendance, listOf(SessionDateEntity("2026-12-22")), SettingsEntity(), emptyList())
    val preview = BackupJsonCodec.preview(json, "backup.json").getOrThrow()
    assertEquals(1, preview.studentCount)
    assertEquals(1, preview.attendanceCount)
    assertFalse(preview.isLegacyFormat)

    val legacyJson = """{"students":[{"id":7,"name":"Юсупов Беҳрӯз","class":"8A","room":"210"}],"records":{"2026-12-20":{"7":{"p1":"P","p2":"L","lateMinutes":8}}}}"""
    val legacyPreview = BackupJsonCodec.preview(legacyJson, "old_app.json").getOrThrow()
    assertTrue(legacyPreview.isLegacyFormat)
    assertEquals(1, legacyPreview.studentCount)
    assertEquals(2, legacyPreview.attendanceCount)
  }

  @Test
  fun xlsxExporterProducesAllSevenSheets() {
    val students = listOf(
      StudentEntity(id = 1, studentCode = "ST-001", fullName = "Алиев Фирдавс", gradeClass = "10A", room = "204", dateAdded = "2026-12-22")
    )
    val attendance = listOf(
      AttendanceEntity(studentId = 1, date = "2026-12-22", shift = 1, period = 1, status = AttendanceStatus.PRESENT.code),
      AttendanceEntity(studentId = 1, date = "2026-12-22", shift = 1, period = 2, status = AttendanceStatus.LATE.code, lateMinutes = 7),
      AttendanceEntity(studentId = 1, date = "2026-12-22", shift = 1, period = 3, status = AttendanceStatus.ABSENT.code),
    )
    val out = ByteArrayOutputStream()
    XlsxExporter.exportWorkbook(out, students, attendance, emptyList(), SettingsEntity(), "2026-12-22", "2026-12-22", "2026-12-22")
    val entries = mutableSetOf<String>()
    ZipInputStream(ByteArrayInputStream(out.toByteArray())).use { zip ->
      var e = zip.nextEntry
      while (e != null) {
        entries.add(e.name)
        e = zip.nextEntry
      }
    }
    for (i in 1..7) {
      assertTrue("Missing worksheet sheet$i.xml", "xl/worksheets/sheet$i.xml" in entries)
    }
    assertTrue("xl/workbook.xml" in entries)
    assertTrue("xl/styles.xml" in entries)
  }

  @Test
  fun csvImporterDetectsDuplicatesWithCyrillicNames() {
    val existing = listOf(
      StudentEntity(id = 1, studentCode = "ST-001", fullName = "Алиев Фирдавс", gradeClass = "10A", room = "204", dateAdded = "2026-12-22")
    )
    val csv = """
      Student ID,Full Name,Class,Group,Room,Notes
      ST-001,Алиев Фирдавс,10A,G1,204,existing
      ST-002,Раҳимова Мадина,9B,G2,108,new student
    """.trimIndent()
    val preview = SpreadsheetImporter.parseForPreview(csv.toByteArray(Charsets.UTF_8), "roster.csv", existing).getOrThrow()
    assertEquals(2, preview.candidates.size)
    assertTrue(preview.candidates[0].isDuplicate)
    assertFalse(preview.candidates[0].selectedForImport)
    assertFalse(preview.candidates[1].isDuplicate)
    assertTrue(preview.candidates[1].selectedForImport)
  }

  @Test
  fun teacherAssignmentScopingRestrictsUnauthorizedStudents() {
    val s1 = StudentEntity(id = 1, studentCode = "ST-001", fullName = "Алиев Фирдавс", gradeClass = "10A", groupName = "G1", room = "204", dateAdded = "2026-12-22", remoteId = "uuid-1")
    val s2 = StudentEntity(id = 2, studentCode = "ST-002", fullName = "Раҳимова Мадина", gradeClass = "9B", groupName = "G2", room = "108", dateAdded = "2026-12-22", remoteId = "uuid-2")
    val s3 = StudentEntity(id = 3, studentCode = "ST-003", fullName = "Каримов Сайид", gradeClass = "11A", groupName = "G3", room = "305", dateAdded = "2026-12-22", remoteId = "uuid-3")
    val assignments = listOf(
      com.example.data.CachedAssignmentEntity(id = "a1", teacherId = "t1", gradeClass = "10A"),
      com.example.data.CachedAssignmentEntity(id = "a2", teacherId = "t1", studentRemoteId = "uuid-3"),
    )
    val allowedT1 = AttendanceCalculator.filterStudentsForTeacher(listOf(s1, s2, s3), assignments, "t1")
    assertEquals(listOf(1L, 3L), allowedT1.map { it.id })
    val allowedUnassigned = AttendanceCalculator.filterStudentsForTeacher(listOf(s1, s2, s3), assignments, "t_other")
    assertTrue(allowedUnassigned.isEmpty())
  }

  @Test
  fun adminOverviewIncludesUnmarkedAndTeacherAttribution() {
    val s1 = StudentEntity(id = 1, studentCode = "ST-001", fullName = "Алиев Фирдавс", gradeClass = "10A", room = "204", dateAdded = "2026-12-22")
    val s2 = StudentEntity(id = 2, studentCode = "ST-002", fullName = "Раҳимова Мадина", gradeClass = "9B", room = "108", dateAdded = "2026-12-22")
    val records = listOf(
      AttendanceEntity(
        studentId = 1, date = "2026-12-22", shift = 1, period = 1, status = "A",
        reason = "Unexcused", recordedById = "t1", recordedByName = "Устод Рустам",
      )
    )
    // Filtered to Shift 1, Period 1 -> 1 absent row + 1 unmarked row
    val singleSlot = AttendanceCalculator.buildAdminOverviewRows("2026-12-22", listOf(s1, s2), records, shiftFilter = 1, periodFilter = 1)
    assertEquals(2, singleSlot.size)
    assertEquals(AttendanceStatus.ABSENT, singleSlot[0].status)
    assertEquals("Устод Рустам", singleSlot[0].teacherName)
    assertEquals(AttendanceStatus.UNMARKED, singleSlot[1].status)
    assertEquals("Раҳимова Мадина", singleSlot[1].student.fullName)

    // Unfiltered -> 2 students * 2 shifts * 3 periods = 12 rows (1 marked, 11 unmarked!)
    // Partially marked student s1 still exposes all 5 of its unmarked slots!
    val allSlots = AttendanceCalculator.buildAdminOverviewRows("2026-12-22", listOf(s1, s2), records)
    assertEquals(12, allSlots.size)
    assertEquals(1, allSlots.count { it.status == AttendanceStatus.ABSENT })
    assertEquals(11, allSlots.count { it.status == AttendanceStatus.UNMARKED })
    assertEquals(5, allSlots.count { it.student.id == 1L && it.status == AttendanceStatus.UNMARKED })
  }

  @Test
  fun supabaseIsoTimestampHandlesMicroseconds() {
    val parsed = com.example.cloud.SupabaseClient.parseIsoTimestamp("2026-12-22T15:30:45.123456+00:00")
    assertTrue(parsed > 0L)
    val formatted = com.example.cloud.SupabaseClient.formatIsoTimestamp(parsed)
    assertTrue(formatted.startsWith("2026-12-22T15:30:45.123Z"))
  }

  @Test
  fun roomMigration1To2PreservesExistingRecords() {
    val dbName = "migration_test_${System.currentTimeMillis()}.db"
    val file = context.getDatabasePath(dbName)
    file.parentFile?.mkdirs()
    val rawDb = android.database.sqlite.SQLiteDatabase.openOrCreateDatabase(file, null)
    rawDb.execSQL(
      "CREATE TABLE students (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, studentCode TEXT NOT NULL, fullName TEXT NOT NULL, gradeClass TEXT NOT NULL, groupName TEXT NOT NULL, room TEXT NOT NULL, dateAdded TEXT NOT NULL, isArchived INTEGER NOT NULL, notes TEXT NOT NULL, createdAt INTEGER NOT NULL, updatedAt INTEGER NOT NULL)"
    )
    rawDb.execSQL(
      "CREATE UNIQUE INDEX index_students_studentCode ON students (studentCode)"
    )
    rawDb.execSQL(
      "CREATE INDEX index_students_fullName_gradeClass_room ON students (fullName, gradeClass, room)"
    )
    rawDb.execSQL(
      "INSERT INTO students (studentCode, fullName, gradeClass, groupName, room, dateAdded, isArchived, notes, createdAt, updatedAt) VALUES ('ST-900', 'Юсупов Беҳрӯз', '10B', 'G1', '202', '2026-12-20', 0, 'legacy', 1000, 1000)"
    )
    rawDb.execSQL(
      "CREATE TABLE attendance (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, studentId INTEGER NOT NULL, date TEXT NOT NULL, shift INTEGER NOT NULL, period INTEGER NOT NULL, status TEXT NOT NULL, lateMinutes INTEGER NOT NULL, reason TEXT NOT NULL, notes TEXT NOT NULL, updatedAt INTEGER NOT NULL, FOREIGN KEY(studentId) REFERENCES students(id) ON UPDATE NO ACTION ON DELETE CASCADE)"
    )
    rawDb.execSQL("CREATE UNIQUE INDEX index_attendance_studentId_date_shift_period ON attendance (studentId, date, shift, period)")
    rawDb.execSQL("CREATE INDEX index_attendance_date_shift ON attendance (date, shift)")
    rawDb.execSQL("CREATE INDEX index_attendance_studentId ON attendance (studentId)")
    rawDb.execSQL("INSERT INTO attendance (studentId, date, shift, period, status, lateMinutes, reason, notes, updatedAt) VALUES (1, '2026-12-20', 1, 1, 'P', 0, '', '', 2000)")
    rawDb.execSQL("CREATE TABLE session_dates (date TEXT PRIMARY KEY NOT NULL, note TEXT NOT NULL, createdAt INTEGER NOT NULL)")
    rawDb.execSQL(
      "CREATE TABLE settings (id INTEGER PRIMARY KEY NOT NULL, schoolName TEXT NOT NULL, teacherName TEXT NOT NULL, shift1Label TEXT NOT NULL, shift1Start TEXT NOT NULL, shift1End TEXT NOT NULL, shift2Label TEXT NOT NULL, shift2Start TEXT NOT NULL, shift2End TEXT NOT NULL, attnUnexcusedAbsences INTEGER NOT NULL, attnLateCount INTEGER NOT NULL, attnLateMinutes INTEGER NOT NULL, critUnexcusedAbsences INTEGER NOT NULL, critAbsencesForCombo INTEGER NOT NULL, critLateForCombo INTEGER NOT NULL, critLateMinutes INTEGER NOT NULL, language TEXT NOT NULL, themeMode TEXT NOT NULL, backupFolderUri TEXT NOT NULL, lastSavedAt INTEGER NOT NULL, lastAutoBackupDate TEXT NOT NULL)"
    )
    rawDb.execSQL(
      "CREATE TABLE backup_logs (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, fileName TEXT NOT NULL, filePath TEXT NOT NULL, createdAt INTEGER NOT NULL, type TEXT NOT NULL, studentCount INTEGER NOT NULL, attendanceCount INTEGER NOT NULL, sizeBytes INTEGER NOT NULL, note TEXT NOT NULL)"
    )
    rawDb.execSQL(
      "CREATE TABLE audit_logs (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, timestamp INTEGER NOT NULL, date TEXT NOT NULL, shift INTEGER NOT NULL, period INTEGER NOT NULL, studentId INTEGER NOT NULL, studentName TEXT NOT NULL, action TEXT NOT NULL, previousStatus TEXT NOT NULL, newStatus TEXT NOT NULL, detail TEXT NOT NULL)"
    )
    rawDb.execSQL("CREATE INDEX index_audit_logs_timestamp ON audit_logs (timestamp)")
    rawDb.execSQL("CREATE INDEX index_audit_logs_date ON audit_logs (date)")
    rawDb.version = 1
    rawDb.close()

    val migrated = Room.databaseBuilder(context, AppDatabase::class.java, dbName)
      .addMigrations(AppDatabase.MIGRATION_1_2, AppDatabase.MIGRATION_2_3, AppDatabase.MIGRATION_3_4, AppDatabase.MIGRATION_4_5)
      .allowMainThreadQueries()
      .build()
    try {
      val students = kotlinx.coroutines.runBlocking { migrated.studentDao().getAllOnce() }
      val attendance = kotlinx.coroutines.runBlocking { migrated.attendanceDao().getAllOnce() }
      assertEquals(1, students.size)
      assertEquals("Юсупов Беҳрӯз", students.first().fullName)
      assertEquals("PENDING", students.first().syncState)
      assertEquals(1, attendance.size)
      assertEquals("P", attendance.first().status)
    } finally {
      migrated.close()
      file.delete()
    }
  }

  @Test
  fun roomMigration2To3PreservesExistingV2RecordsAndCreatesNewTables() {
    val dbName = "migration_v2_v3_${System.currentTimeMillis()}.db"
    val file = context.getDatabasePath(dbName)
    file.parentFile?.mkdirs()
    val rawDb = android.database.sqlite.SQLiteDatabase.openOrCreateDatabase(file, null)
    rawDb.execSQL(
      "CREATE TABLE students (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, studentCode TEXT NOT NULL, fullName TEXT NOT NULL, gradeClass TEXT NOT NULL, groupName TEXT NOT NULL, room TEXT NOT NULL, dateAdded TEXT NOT NULL, isArchived INTEGER NOT NULL, notes TEXT NOT NULL, createdAt INTEGER NOT NULL, updatedAt INTEGER NOT NULL, remoteId TEXT, syncState TEXT NOT NULL)"
    )
    rawDb.execSQL("CREATE UNIQUE INDEX index_students_studentCode ON students (studentCode)")
    rawDb.execSQL("CREATE INDEX index_students_fullName_gradeClass_room ON students (fullName, gradeClass, room)")
    rawDb.execSQL(
      "INSERT INTO students (studentCode, fullName, gradeClass, groupName, room, dateAdded, isArchived, notes, createdAt, updatedAt, remoteId, syncState) VALUES ('ST-200', 'Назарова Нигина', '11B', 'G2', '104', '2026-12-21', 0, '', 1000, 1000, 'rem-s-1', 'SYNCED')"
    )
    rawDb.execSQL(
      "CREATE TABLE attendance (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, studentId INTEGER NOT NULL, date TEXT NOT NULL, shift INTEGER NOT NULL, period INTEGER NOT NULL, status TEXT NOT NULL, lateMinutes INTEGER NOT NULL, reason TEXT NOT NULL, notes TEXT NOT NULL, updatedAt INTEGER NOT NULL, remoteId TEXT, recordedById TEXT NOT NULL, recordedByName TEXT NOT NULL, syncState TEXT NOT NULL, FOREIGN KEY(studentId) REFERENCES students(id) ON UPDATE NO ACTION ON DELETE CASCADE)"
    )
    rawDb.execSQL("CREATE UNIQUE INDEX index_attendance_studentId_date_shift_period ON attendance (studentId, date, shift, period)")
    rawDb.execSQL("CREATE INDEX index_attendance_date_shift ON attendance (date, shift)")
    rawDb.execSQL("CREATE INDEX index_attendance_studentId ON attendance (studentId)")
    rawDb.execSQL(
      "INSERT INTO attendance (studentId, date, shift, period, status, lateMinutes, reason, notes, updatedAt, remoteId, recordedById, recordedByName, syncState) VALUES (1, '2026-12-21', 1, 2, 'L', 9, 'Bus', '', 3000, 'rem-a-1', 't1', 'Teacher A', 'SYNCED')"
    )
    rawDb.execSQL("CREATE TABLE session_dates (date TEXT PRIMARY KEY NOT NULL, note TEXT NOT NULL, createdAt INTEGER NOT NULL)")
    rawDb.execSQL(
      "CREATE TABLE settings (id INTEGER PRIMARY KEY NOT NULL, schoolName TEXT NOT NULL, teacherName TEXT NOT NULL, shift1Label TEXT NOT NULL, shift1Start TEXT NOT NULL, shift1End TEXT NOT NULL, shift2Label TEXT NOT NULL, shift2Start TEXT NOT NULL, shift2End TEXT NOT NULL, attnUnexcusedAbsences INTEGER NOT NULL, attnLateCount INTEGER NOT NULL, attnLateMinutes INTEGER NOT NULL, critUnexcusedAbsences INTEGER NOT NULL, critAbsencesForCombo INTEGER NOT NULL, critLateForCombo INTEGER NOT NULL, critLateMinutes INTEGER NOT NULL, language TEXT NOT NULL, themeMode TEXT NOT NULL, backupFolderUri TEXT NOT NULL, lastSavedAt INTEGER NOT NULL, lastAutoBackupDate TEXT NOT NULL, lastSyncedAt INTEGER NOT NULL, lastSyncError TEXT NOT NULL)"
    )
    rawDb.execSQL(
      "CREATE TABLE backup_logs (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, fileName TEXT NOT NULL, filePath TEXT NOT NULL, createdAt INTEGER NOT NULL, type TEXT NOT NULL, studentCount INTEGER NOT NULL, attendanceCount INTEGER NOT NULL, sizeBytes INTEGER NOT NULL, note TEXT NOT NULL)"
    )
    rawDb.execSQL(
      "CREATE TABLE audit_logs (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, timestamp INTEGER NOT NULL, date TEXT NOT NULL, shift INTEGER NOT NULL, period INTEGER NOT NULL, studentId INTEGER NOT NULL, studentName TEXT NOT NULL, action TEXT NOT NULL, previousStatus TEXT NOT NULL, newStatus TEXT NOT NULL, detail TEXT NOT NULL)"
    )
    rawDb.execSQL("CREATE INDEX index_audit_logs_timestamp ON audit_logs (timestamp)")
    rawDb.execSQL("CREATE INDEX index_audit_logs_date ON audit_logs (date)")
    rawDb.execSQL(
      "CREATE TABLE cached_profiles (id TEXT NOT NULL, email TEXT NOT NULL, fullName TEXT NOT NULL, role TEXT NOT NULL, isActive INTEGER NOT NULL, updatedAt INTEGER NOT NULL, PRIMARY KEY(id))"
    )
    rawDb.execSQL(
      "CREATE TABLE cached_rooms (id TEXT NOT NULL, roomNumber TEXT NOT NULL, floor TEXT NOT NULL, capacity INTEGER NOT NULL, notes TEXT NOT NULL, updatedAt INTEGER NOT NULL, PRIMARY KEY(id))"
    )
    rawDb.execSQL("CREATE UNIQUE INDEX index_cached_rooms_roomNumber ON cached_rooms (roomNumber)")
    rawDb.execSQL(
      "CREATE TABLE cached_assignments (id TEXT NOT NULL, teacherId TEXT NOT NULL, studentRemoteId TEXT, groupName TEXT NOT NULL, gradeClass TEXT NOT NULL, room TEXT NOT NULL, PRIMARY KEY(id))"
    )
    rawDb.version = 2
    rawDb.close()

    val migrated = Room.databaseBuilder(context, AppDatabase::class.java, dbName)
      .addMigrations(AppDatabase.MIGRATION_2_3, AppDatabase.MIGRATION_3_4, AppDatabase.MIGRATION_4_5)
      .allowMainThreadQueries()
      .build()
    try {
      kotlinx.coroutines.runBlocking {
        val students = migrated.studentDao().getAllOnce()
        val att = migrated.attendanceDao().getAllOnce()
        assertEquals(1, students.size)
        assertEquals("Назарова Нигина", students.first().fullName)
        assertEquals("rem-s-1", students.first().remoteId)
        assertEquals(1, att.size)
        assertEquals("L", att.first().status)
        assertEquals(9, att.first().lateMinutes)
        assertEquals("rem-a-1", att.first().remoteId)

        // Verify new tables accept inserts/queries
        migrated.pendingDeletionDao().upsert(
          com.example.data.PendingDeletionEntity(
            studentId = students.first().id,
            studentRemoteId = "rem-s-1",
            date = "2026-12-21",
            shift = 1,
            period = 2,
            clientUpdatedAt = 4000L,
            reason = "Cleared",
          )
        )
        assertEquals(1, migrated.pendingDeletionDao().getAllOnce().size)
      }
    } finally {
      migrated.close()
      file.delete()
    }
  }

  @Test
  fun offlineDeletionTombstoneCreatedOnClearAndRemovedOnRemark() = runTest {
    val repo = com.example.data.StudyPrepRepository(context, db)
    val studentId = db.studentDao().insert(
      StudentEntity(
        studentCode = "ST-500",
        fullName = "Собиров Далер",
        gradeClass = "10A",
        room = "201",
        dateAdded = "2026-12-22",
        remoteId = "uuid-500",
        syncState = "SYNCED",
      )
    )
    val student = db.studentDao().getById(studentId)!!
    db.attendanceDao().upsert(
      AttendanceEntity(
        studentId = studentId,
        date = "2026-12-22",
        shift = 1,
        period = 1,
        status = "P",
        remoteId = "att-uuid-1",
        syncState = "SYNCED",
      )
    )

    // Clearing a synced remote attendance cell MUST enqueue a deletion tombstone
    repo.saveAttendanceCell(student, "2026-12-22", 1, 1, AttendanceStatus.UNMARKED, reason = "Marked wrong student")
    val deletes = db.pendingDeletionDao().getAllOnce()
    assertEquals(1, deletes.size)
    assertEquals("uuid-500", deletes.first().studentRemoteId)
    assertEquals("Marked wrong student", deletes.first().reason)
    assertEquals(0, db.attendanceDao().getAllOnce().size)

    // Re-marking the same slot cancels the pending tombstone cleanly
    repo.saveAttendanceCell(student, "2026-12-22", 1, 1, AttendanceStatus.LATE, lateMinutes = 6)
    assertTrue(db.pendingDeletionDao().getAllOnce().isEmpty())
    assertEquals(1, db.attendanceDao().getAllOnce().size)
    assertEquals("L", db.attendanceDao().getAllOnce().first().status)
  }

  @Test
  fun permissionMatrixEnforcesAdminActiveTeacherInactiveAndOfflineUsers() {
    val s1 = StudentEntity(id = 1, studentCode = "ST-1", fullName = "A", gradeClass = "10A", room = "101", dateAdded = "2026-12-22", remoteId = "r1")
    val s2 = StudentEntity(id = 2, studentCode = "ST-2", fullName = "B", gradeClass = "11A", room = "202", dateAdded = "2026-12-22", remoteId = "r2")
    val students = listOf(s1, s2)
    val assignments = listOf(
      com.example.data.CachedAssignmentEntity(id = "a1", teacherId = "t-active", gradeClass = "10A"),
      com.example.data.CachedAssignmentEntity(id = "a2", teacherId = "t-inactive", gradeClass = "10A"),
    )

    val adminSession = com.example.cloud.UserSession("u-admin", "a@school.tj", "Admin", com.example.cloud.UserRole.ADMIN, true, "tok", "ref", 9999999999L)
    val activeTeacher = com.example.cloud.UserSession("t-active", "t1@school.tj", "T1", com.example.cloud.UserRole.TEACHER, true, "tok", "ref", 9999999999L)
    val inactiveTeacher = com.example.cloud.UserSession("t-inactive", "t2@school.tj", "T2", com.example.cloud.UserRole.TEACHER, false, "tok", "ref", 9999999999L)
    val inactiveAdmin = com.example.cloud.UserSession("u-admin-off", "ao@school.tj", "AO", com.example.cloud.UserRole.ADMIN, false, "tok", "ref", 9999999999L)
    val unassignedTeacher = com.example.cloud.UserSession("t-none", "t3@school.tj", "T3", com.example.cloud.UserRole.TEACHER, true, "tok", "ref", 9999999999L)

    // Offline local user (null session) keeps full access to local device DB
    assertEquals(2, AttendanceCalculator.filterStudentsForSession(students, assignments, null).size)
    // Active Admin sees entire dormitory
    assertEquals(2, AttendanceCalculator.filterStudentsForSession(students, assignments, adminSession).size)
    // Active Teacher sees strictly assigned students
    assertEquals(listOf(1L), AttendanceCalculator.filterStudentsForSession(students, assignments, activeTeacher).map { it.id })
    // Inactive / pending-approval accounts see ZERO students even if they have assignments or admin role
    assertTrue(AttendanceCalculator.filterStudentsForSession(students, assignments, inactiveTeacher).isEmpty())
    assertTrue(AttendanceCalculator.filterStudentsForSession(students, assignments, inactiveAdmin).isEmpty())
    // Active unauthorized Teacher with zero assignments sees ZERO students
    assertTrue(AttendanceCalculator.filterStudentsForSession(students, assignments, unassignedTeacher).isEmpty())
  }

  @Test
  fun supabaseSqlContractChecksSecurityHardening() {
    val candidates = listOf(
      java.io.File("../supabase_setup.sql"),
      java.io.File("supabase_setup.sql"),
    )
    val sqlFile = candidates.firstOrNull { it.exists() }
      ?: throw AssertionError("Could not locate supabase_setup.sql")
    val sql = sqlFile.readText(Charsets.UTF_8).lowercase()

    // 1. Anonymous access revoked globally + default privileges locked
    assertTrue("Missing anon schema revoke", sql.contains("revoke all on schema public from public, anon;"))
    assertTrue("Missing table revoke", sql.contains("revoke all on all tables in schema public from public, anon, authenticated;"))
    assertTrue("Missing default privileges revoke", sql.contains("alter default privileges in schema public revoke all on tables from public, anon;"))

    // 2. Teacher self-registration requires Admin approval
    assertTrue("profiles.is_active must default to false", sql.contains("is_active boolean not null default false"))
    assertTrue("handle_new_user must insert inactive teacher", sql.contains("values (new.id, coalesce(new.email, ''), v_name, 'teacher', false)"))

    // 3. Direct attendance and audit writes blocked; SELECT-only grants
    assertTrue("attendance_records must be SELECT-only grant", sql.contains("grant select on public.attendance_records to authenticated;"))
    assertFalse("attendance_records must NOT grant insert/update/delete", sql.contains("grant select, insert, update, delete on public.attendance_records"))
    assertTrue("audit_logs must be SELECT-only grant", sql.contains("grant select on public.audit_logs to authenticated;"))
    assertFalse("audit_logs must NOT grant insert", sql.contains("grant insert on public.audit_logs"))

    // 4. Hardened RPCs present
    assertTrue("Missing upsert_attendance_record RPC", sql.contains("create or replace function public.upsert_attendance_record("))
    assertTrue("Missing delete_attendance_record RPC", sql.contains("create or replace function public.delete_attendance_record("))
    assertTrue("Missing get_admin_daily_overview RPC", sql.contains("create or replace function public.get_admin_daily_overview("))
    assertTrue("Unmarked students must be included via left join", sql.contains("coalesce(a.status, 'unmarked')"))
    assertTrue("Conflict logging must exist for deletes", sql.contains("delete_conflict_ignored"))
    assertTrue("All SECURITY DEFINER functions must lock search_path", sql.contains("set search_path = public"))
  }

  @Test
  fun authRedirectValidatorBlocksLocalhostAndUntrustedHosts() {
    val parser = com.example.cloud.AuthRedirectParser
    assertTrue(parser.isSafeRedirectTarget("studyprep://auth/reset-password"))
    assertTrue(parser.isSafeRedirectTarget("https://ais-pre-lzwwnwf5f4ah2razed5xfr-907793319153.asia-northeast1.run.app/reset-password"))
    assertTrue(parser.isSafeRedirectTarget("https://ais-dev-lzwwnwf5f4ah2razed5xfr-907793319153.asia-northeast1.run.app/reset-password"))
    assertFalse(parser.isSafeRedirectTarget("http://localhost:3000/reset-password"))
    assertFalse(parser.isSafeRedirectTarget("https://localhost:3000"))
    assertFalse(parser.isSafeRedirectTarget("http://127.0.0.1:3000"))
    assertFalse(parser.isSafeRedirectTarget("https://evil.example.com/reset-password"))
    assertFalse(parser.isSafeRedirectTarget("javascript:alert(1)"))

    // Incoming localhost deep link surfaces friendly error instead of silently accepting
    val localhostParsed = parser.parseRedirectUri("http://localhost:3000/#access_token=abc&type=recovery")
    assertTrue(localhostParsed is com.example.cloud.AuthRedirectPayload.Error)
    assertEquals("localhost_redirect", (localhostParsed as com.example.cloud.AuthRedirectPayload.Error).code)
  }

  @Test
  fun authRedirectParserHandlesImplicitTokenHashPkceAndExpiredLinks() {
    val parser = com.example.cloud.AuthRedirectParser

    val implicit = parser.parseRedirectUri(
      "studyprep://auth/reset-password#access_token=tok123&refresh_token=ref456&expires_in=3600&type=recovery"
    )
    assertTrue(implicit is com.example.cloud.AuthRedirectPayload.RecoverySession)
    val rec = implicit as com.example.cloud.AuthRedirectPayload.RecoverySession
    assertEquals("tok123", rec.accessToken)
    assertEquals("ref456", rec.refreshToken)

    val hash = parser.parseRedirectUri(
      "https://ais-pre-lzwwnwf5f4ah2razed5xfr-907793319153.asia-northeast1.run.app/reset-password?token_hash=th_xyz&type=recovery"
    )
    assertTrue(hash is com.example.cloud.AuthRedirectPayload.RecoveryTokenHash)
    assertEquals("th_xyz", (hash as com.example.cloud.AuthRedirectPayload.RecoveryTokenHash).tokenHash)

    val pkce = parser.parseRedirectUri("studyprep://auth/reset-password?code=pkce_abc_123")
    assertTrue(pkce is com.example.cloud.AuthRedirectPayload.RecoveryPkceCode)
    assertEquals("pkce_abc_123", (pkce as com.example.cloud.AuthRedirectPayload.RecoveryPkceCode).code)

    val expired = parser.parseRedirectUri(
      "studyprep://auth/reset-password#error=access_denied&error_code=otp_expired&error_description=Email+link+is+invalid+or+has+expired"
    )
    assertTrue(expired is com.example.cloud.AuthRedirectPayload.Error)
    assertTrue((expired as com.example.cloud.AuthRedirectPayload.Error).message.contains("expired", ignoreCase = true))

    // User-pasted fallback can still extract token from an old localhost link
    val pastedOld = parser.parseRedirectUri(
      "http://localhost:3000/#access_token=oldtok&refresh_token=oldref&type=recovery",
      allowPastedFallback = true,
    )
    assertTrue(pastedOld is com.example.cloud.AuthRedirectPayload.RecoverySession)
    assertEquals("oldtok", (pastedOld as com.example.cloud.AuthRedirectPayload.RecoverySession).accessToken)
  }

  @Test
  fun pkceGeneratorAndPasswordValidationWorkOnJvmAndApi24() {
    val pair = com.example.cloud.AuthRedirectParser.generatePkcePair()
    assertTrue(pair.codeVerifier.length >= 43)
    assertTrue(pair.codeChallenge.length == 43)
    assertFalse(pair.codeChallenge.contains("="))
    assertFalse(pair.codeChallenge.contains("+"))
    assertFalse(pair.codeChallenge.contains("/"))

    assertEquals("Password must be at least 6 characters.", com.example.cloud.AuthRedirectParser.validateNewPassword("12345", "12345"))
    assertEquals("Passwords do not match.", com.example.cloud.AuthRedirectParser.validateNewPassword("secret12", "secret13"))
    assertEquals(null, com.example.cloud.AuthRedirectParser.validateNewPassword("secret12", "secret12"))
  }

  @Test
  fun supabaseAuthFlowTestsRegistrationRecoveryOtpPkceAndPasswordUpdateSafely() = runTest {
    val recordedRequests = mutableListOf<Pair<String, String>>()
    val jsonType = okhttp3.MediaType.Companion.run { "application/json; charset=utf-8".toMediaType() }

    val mockClient = okhttp3.OkHttpClient.Builder()
      .addInterceptor { chain ->
        val req = chain.request()
        val bodyBuf = okio.Buffer()
        req.body?.writeTo(bodyBuf)
        val bodyStr = bodyBuf.readUtf8()
        recordedRequests.add("${req.method} ${req.url}" to bodyStr)

        val responseJson = when {
          req.url.encodedPath == "/auth/v1/signup" && bodyStr.contains("existing@school.tj") ->
            """{"id":"u-old","email":"existing@school.tj","identities":[]}"""
          req.url.encodedPath == "/auth/v1/signup" ->
            """{"id":"u-new","email":"new@school.tj","identities":[{"id":"id1"}]}"""
          req.url.encodedPath == "/auth/v1/recover" -> "{}"
          req.url.encodedPath == "/auth/v1/verify" ->
            """{"access_token":"rec_tok_1","refresh_token":"rec_ref_1","expires_in":3600,"user":{"id":"u-new","email":"new@school.tj"}}"""
          req.url.encodedPath == "/auth/v1/token" && req.url.queryParameter("grant_type") == "pkce" ->
            """{"access_token":"pkce_tok_1","refresh_token":"pkce_ref_1","expires_in":3600,"user":{"id":"u-new","email":"new@school.tj"}}"""
          req.url.encodedPath == "/auth/v1/user" && req.method == "PUT" ->
            """{"id":"u-new","email":"new@school.tj"}"""
          req.url.encodedPath == "/rest/v1/profiles" ->
            """[{"id":"u-new","email":"new@school.tj","full_name":"New Teacher","role":"teacher","is_active":false}]"""
          else -> "{}"
        }
        val body = okhttp3.ResponseBody.Companion.run { responseJson.toResponseBody(jsonType) }
        okhttp3.Response.Builder()
          .request(req)
          .protocol(okhttp3.Protocol.HTTP_1_1)
          .code(200)
          .message("OK")
          .body(body)
          .build()
      }
      .build()

    assertFalse(com.example.cloud.SupabaseConfig.recoveryRedirectUrl.contains("localhost"))
    assertTrue(com.example.cloud.SupabaseConfig.recoveryRedirectUrl.startsWith("studyprep://auth/"))
    assertTrue(com.example.cloud.SupabaseConfig.webRecoveryRedirectUrl.startsWith("https://"))

    val client = com.example.cloud.SupabaseClient(
      httpClient = mockClient,
      baseUrlProvider = { "https://test-project.supabase.co" },
      apiKeyProvider = { "unit-test-only-placeholder" },
    )

    // 1. Registration sends exact password + normalized email + redirect_to (never localhost)
    val regNew = client.signUpTeacher("  New@School.TJ ", "MyPass!23", "Test Teacher").getOrThrow()
    assertTrue(regNew is com.example.cloud.SignUpResult.EmailConfirmationRequired)
    val signupReq = recordedRequests.first { it.first.contains("/auth/v1/signup") }
    assertTrue(signupReq.first.contains("redirect_to=studyprep"))
    assertFalse(signupReq.first.contains("localhost"))
    assertTrue(signupReq.second.contains("\"password\":\"MyPass!23\""))
    assertTrue(signupReq.second.contains("\"email\":\"new@school.tj\""))

    // 2. Duplicate email silent response is detected cleanly
    val regDup = client.signUpTeacher("existing@school.tj", "MyPass!23", "Existing").getOrThrow()
    assertTrue(regDup is com.example.cloud.SignUpResult.AlreadyRegistered)

    // 3. Forgot password sends S256 PKCE challenge + safe redirect_to
    val pkce = com.example.cloud.AuthRedirectParser.generatePkcePair()
    val resetReq = client.sendPasswordResetEmail("new@school.tj", codeChallenge = pkce.codeChallenge)
    assertTrue(resetReq.isSuccess)
    val recoverCall = recordedRequests.first { it.first.contains("/auth/v1/recover") }
    assertTrue(recoverCall.first.contains("redirect_to=studyprep"))
    assertFalse(recoverCall.first.contains("localhost"))
    assertTrue(recoverCall.second.contains("\"code_challenge_method\":\"s256\""))

    // 4. Verify OTP returns short-lived recovery session (still inactive by default)
    val verified = client.verifyRecoveryOtp(email = "new@school.tj", token = "123456").getOrThrow()
    assertEquals("rec_tok_1", verified.accessToken)
    assertFalse(verified.isActive)

    // 5. PKCE code exchange returns recovery session
    val exchanged = client.exchangePkceCode("code123", pkce.codeVerifier).getOrThrow()
    assertEquals("pkce_tok_1", exchanged.accessToken)

    // 6. Update password calls PUT /auth/v1/user with new password
    val updated = client.updatePassword(verified.accessToken, "NewStrong!45")
    assertTrue(updated.isSuccess)
    val putUser = recordedRequests.first { it.first.startsWith("PUT ") && it.first.contains("/auth/v1/user") }
    assertTrue(putUser.second.contains("\"password\":\"NewStrong!45\""))
  }

  @Test
  fun appUpdateVersionComparisonAndJsonParsing() {
    val validSha = "a".repeat(64)
    val json = """
      [{
        "version_code": 3,
        "version_name": "2.1",
        "apk_path": "releases/study-prep-v3.apk",
        "sha256": "${validSha.uppercase()}",
        "release_notes": "Added faster sync and export fixes.",
        "published_at": "2026-12-24T10:00:00Z",
        "file_size_bytes": 18432000
      }]
    """.trimIndent()

    val parsed = com.example.cloud.AppUpdateValidator.parseLatestReleaseJson(json)
    assertEquals(3, parsed?.versionCode)
    assertEquals("2.1", parsed?.versionName)
    assertEquals("releases/study-prep-v3.apk", parsed?.apkPath)
    assertEquals(validSha, parsed?.sha256)
    assertEquals(18432000L, parsed?.fileSizeBytes)

    assertTrue(com.example.cloud.AppUpdateValidator.isUpdateAvailable(installedVersionCode = 2, latest = parsed))
    assertFalse(com.example.cloud.AppUpdateValidator.isUpdateAvailable(installedVersionCode = 3, latest = parsed))
    assertFalse(com.example.cloud.AppUpdateValidator.isUpdateAvailable(installedVersionCode = 4, latest = parsed))
    assertEquals(null, com.example.cloud.AppUpdateValidator.parseLatestReleaseJson("[]"))
  }

  @Test
  fun appUpdatePathTraversalAndInvalidHashRejected() {
    val validator = com.example.cloud.AppUpdateValidator
    assertTrue(validator.isValidApkPath("releases/study-prep-v3.apk"))
    assertFalse(validator.isValidApkPath("../releases/study-prep-v3.apk"))
    assertFalse(validator.isValidApkPath("releases/../evil.apk"))
    assertFalse(validator.isValidApkPath("/releases/study-prep-v3.apk"))
    assertFalse(validator.isValidApkPath("releases/not-an-apk.zip"))
    assertFalse(validator.isValidApkPath("other/study-prep-v3.apk"))

    assertTrue(validator.isValidSha256Hex("0123456789abcdef".repeat(4)))
    assertFalse(validator.isValidSha256Hex("short"))
    assertFalse(validator.isValidSha256Hex("g".repeat(64)))

    val badPathJson = """
      [{"version_code": 3, "version_name": "2.1", "apk_path": "releases/../evil.apk", "sha256": "${"b".repeat(64)}"}]
    """.trimIndent()
    val badPathFailed = runCatching { validator.parseLatestReleaseJson(badPathJson) }.isFailure
    assertTrue(badPathFailed)
  }

  @Test
  fun appUpdateSigningCertAndStorageChecks() {
    val validator = com.example.cloud.AppUpdateValidator
    val certA = "11".repeat(32)
    val certB = "22".repeat(32)
    assertTrue(validator.signingCertDigestsMatch(setOf(certA), setOf(certA.uppercase())))
    assertFalse(validator.signingCertDigestsMatch(setOf(certA), setOf(certB)))
    assertFalse(validator.signingCertDigestsMatch(emptySet(), setOf(certA)))

    assertTrue(validator.hasSufficientStorage(availableBytes = 100L * 1024L * 1024L, expectedContentLength = 20L * 1024L * 1024L))
    assertFalse(validator.hasSufficientStorage(availableBytes = 10L * 1024L * 1024L, expectedContentLength = 20L * 1024L * 1024L))
  }

  @Test
  fun appUpdateClientCheckDownloadAndVerifyFlow() = runTest {
    val fakeApkBytes = "FAKE_SIGNED_APK_PAYLOAD_FOR_UNIT_TEST".toByteArray(Charsets.UTF_8)
    val validSha = com.example.cloud.AppUpdateValidator.computeSha256Hex(fakeApkBytes)
    var responseMode = "ok"
    var fakeFreeBytes = 200L * 1024L * 1024L
    var certValid = true
    val seenHeaders = mutableListOf<String>()

    val mockClient = okhttp3.OkHttpClient.Builder()
      .addInterceptor { chain ->
        val req = chain.request()
        seenHeaders += "${req.method} ${req.url.encodedPath} auth=${req.header("Authorization")}"
        when {
          req.url.encodedPath.endsWith("/rpc/get_latest_app_release") -> {
            val code = if (responseMode == "http_error") 500 else 200
            val bodyJson = if (code == 200) {
              """[{"version_code":3,"version_name":"2.1","apk_path":"releases/study-prep-v3.apk","sha256":"$validSha","release_notes":"Security update","published_at":"2026-12-24T00:00:00Z","file_size_bytes":${fakeApkBytes.size}}]"""
            } else {
              """{"message":"server down"}"""
            }
            okhttp3.Response.Builder()
              .request(req)
              .protocol(okhttp3.Protocol.HTTP_1_1)
              .code(code)
              .message(if (code == 200) "OK" else "Error")
              .body(bodyJson.toResponseBody("application/json".toMediaType()))
              .build()
          }
          req.url.encodedPath.contains("/storage/v1/object/authenticated/app-updates/releases/study-prep-v3.apk") -> {
            val bytes = if (responseMode == "tampered") "TAMPERED_BYTES".toByteArray() else fakeApkBytes
            okhttp3.Response.Builder()
              .request(req)
              .protocol(okhttp3.Protocol.HTTP_1_1)
              .code(200)
              .message("OK")
              .body(bytes.toResponseBody("application/vnd.android.package-archive".toMediaType()))
              .build()
          }
          else -> error("Unexpected URL: ${req.url}")
        }
      }
      .build()

    val manager = com.example.cloud.AppUpdateManager(
      context = context,
      httpClient = mockClient,
      baseUrlProvider = { "https://example.supabase.co" },
      apiKeyProvider = { "sb_publishable_test_key" },
      availableBytesProvider = { fakeFreeBytes },
      apkVerifier = { _, _, _ ->
        if (certValid) com.example.cloud.ApkVerificationResult(true)
        else com.example.cloud.ApkVerificationResult(false, "Signing certificate mismatch!")
      },
    )

    // 1. Fetch latest release uses Bearer JWT & parses metadata
    val latest = manager.fetchLatestRelease("user_jwt_123").getOrThrow()!!
    assertEquals(3, latest.versionCode)
    assertTrue(seenHeaders.any { it.contains("auth=Bearer user_jwt_123") })

    // 2. Valid download verifies SHA-256 + cert and reports progress
    var reached100 = false
    var verifiedCalled = false
    val apkFile = manager.downloadAndVerifyApk(
      release = latest,
      accessToken = "user_jwt_123",
      installedVersionCode = 2,
      onProgress = { p, _, _ -> if (p >= 1f) reached100 = true },
      onVerifying = { verifiedCalled = true },
    ).getOrThrow()
    assertTrue(apkFile.exists())
    assertTrue(reached100)
    assertTrue(verifiedCalled)

    // 3. Tampered APK fails SHA-256 and deletes temp files
    manager.cancelDownload(latest)
    responseMode = "tampered"
    val tamperedResult = manager.downloadAndVerifyApk(
      release = latest,
      accessToken = "user_jwt_123",
      installedVersionCode = 2,
      onProgress = { _, _, _ -> },
      onVerifying = {},
    )
    assertTrue(tamperedResult.isFailure)
    assertTrue(tamperedResult.exceptionOrNull()?.message?.contains("checksum mismatch", ignoreCase = true) == true)
    assertEquals(0, manager.updatesDir.listFiles()?.size ?: 0)

    // 4. Signing cert mismatch fails and deletes temp files
    responseMode = "ok"
    certValid = false
    val badCertResult = manager.downloadAndVerifyApk(
      release = latest,
      accessToken = "user_jwt_123",
      installedVersionCode = 2,
      onProgress = { _, _, _ -> },
      onVerifying = {},
    )
    assertTrue(badCertResult.isFailure)
    assertTrue(badCertResult.exceptionOrNull()?.message?.contains("certificate mismatch", ignoreCase = true) == true)
    assertEquals(0, manager.updatesDir.listFiles()?.size ?: 0)

    // 5. Insufficient storage fails cleanly before downloading
    certValid = true
    fakeFreeBytes = 1024L * 1024L
    val noSpaceResult = manager.downloadAndVerifyApk(
      release = latest,
      accessToken = "user_jwt_123",
      installedVersionCode = 2,
      onProgress = { _, _, _ -> },
      onVerifying = {},
    )
    assertTrue(noSpaceResult.isFailure)
    assertTrue(noSpaceResult.exceptionOrNull()?.message?.contains("storage space", ignoreCase = true) == true)

    // 6. Server HTTP 500 surfaces clear error
    responseMode = "http_error"
    val errResult = manager.fetchLatestRelease("user_jwt_123")
    assertTrue(errResult.isFailure)
    assertTrue(errResult.exceptionOrNull()?.message?.contains("500") == true)
  }

  @Test
  fun supabaseAppUpdatesSqlContractEnforcesSecurity() {
    val sqlFile = java.io.File("../supabase_app_updates.sql").takeIf { it.exists() }
      ?: java.io.File("supabase_app_updates.sql")
    assertTrue("supabase_app_updates.sql should exist", sqlFile.exists())
    val sql = sqlFile.readText().lowercase()

    assertTrue(sql.contains("create table if not exists public.app_releases"))
    assertTrue(sql.contains("create table if not exists public.release_publishers"))
    assertTrue(sql.contains("public.is_release_publisher()"))
    assertTrue(sql.contains("public.is_active_user()"))
    assertTrue(sql.contains("'app-updates'"))
    assertTrue(sql.contains("public = false"))
    assertTrue(sql.contains("revoke all on table public.app_releases from public, anon, authenticated"))
    assertTrue(sql.contains("grant select on table public.app_releases to authenticated"))
    assertFalse(sql.contains("grant insert on table public.app_releases"))
    assertFalse(sql.contains("grant update on table public.app_releases"))
    assertFalse(sql.contains("grant delete on table public.app_releases"))
    assertTrue(sql.contains("create or replace function public.publish_app_release("))
    assertTrue(sql.contains("create or replace function public.get_latest_app_release()"))
    assertTrue(sql.contains("from storage.objects"))
  }
}

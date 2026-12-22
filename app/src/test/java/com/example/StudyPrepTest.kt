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
    val rows = AttendanceCalculator.buildAdminOverviewRows("2026-12-22", listOf(s1, s2), records)
    assertEquals(2, rows.size)
    assertEquals(AttendanceStatus.ABSENT, rows[0].status)
    assertEquals("Устод Рустам", rows[0].teacherName)
    assertEquals(AttendanceStatus.UNMARKED, rows[1].status)
    assertEquals("Раҳимова Мадина", rows[1].student.fullName)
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
      .addMigrations(AppDatabase.MIGRATION_1_2)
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
}

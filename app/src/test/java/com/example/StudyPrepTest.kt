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
}

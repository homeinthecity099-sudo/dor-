package com.example

import com.example.data.AttendanceEntity
import com.example.data.DepartureRecordEntity
import com.example.data.DisruptionRecordEntity
import com.example.data.SettingsEntity
import com.example.data.StudentEntity
import com.example.domain.AttendanceCalculator
import com.example.domain.DepartureScheduleCalculator
import com.example.domain.DepartureSession
import com.example.domain.InstantSearch
import com.example.io.XlsxExporter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipInputStream

class UpgradeFeaturesTest {

  @Test
  fun departureLateMinutes_calculatesCorrectlyAndFloorsAtZero() {
    assertEquals(13, DepartureScheduleCalculator.computeLateMinutes("07:10", "07:23"))
    assertEquals(0, DepartureScheduleCalculator.computeLateMinutes("07:10", "07:10"))
    assertEquals(0, DepartureScheduleCalculator.computeLateMinutes("07:10", "07:05"))
    assertEquals(25, DepartureScheduleCalculator.computeLateMinutes("21:00", "21:25"))
  }

  @Test
  fun departureScheduleCalculator_validatesTimesAndDays() {
    assertTrue(DepartureScheduleCalculator.isValidTime("07:00"))
    assertTrue(DepartureScheduleCalculator.isValidTime("23:59"))
    assertFalse(DepartureScheduleCalculator.isValidTime("24:00"))
    assertFalse(DepartureScheduleCalculator.isValidTime("7:5"))
    assertFalse(DepartureScheduleCalculator.isValidTime("bad"))

    assertEquals(1, DepartureScheduleCalculator.dayOfWeekFromIsoDate("2026-12-21")) // Monday
    assertEquals(7, DepartureScheduleCalculator.dayOfWeekFromIsoDate("2026-12-27")) // Sunday

    val defaults = DepartureScheduleCalculator.defaultSchedules()
    assertEquals(14, defaults.size)
    assertTrue(defaults.any { it.dayOfWeek == 1 && it.session == DepartureSession.MORNING.code })
    assertTrue(defaults.any { it.dayOfWeek == 7 && it.session == DepartureSession.EVENING.code })
  }

  @Test
  fun instantSearch_supportsLatinCyrillicTajikAndMultiToken() {
    val tajikStudent = StudentEntity(
      id = 1,
      studentCode = "ST-101",
      fullName = "Раҳимов Фирдавс",
      gradeClass = "10A",
      groupName = "Group 2",
      room = "204",
      dateAdded = "2026-12-21",
    )
    val latinStudent = StudentEntity(
      id = 2,
      studentCode = "ST-202",
      fullName = "Aliyev Rustam",
      gradeClass = "9B",
      groupName = "Group 1",
      room = "108",
      dateAdded = "2026-12-21",
    )

    // Tajik diacritic folding: ҳ -> х
    assertTrue(InstantSearch.matchesStudent(tajikStudent, "рахимов"))
    assertTrue(InstantSearch.matchesStudent(tajikStudent, "Фирдавс 204"))
    assertTrue(InstantSearch.matchesStudent(tajikStudent, "ST-101"))
    assertTrue(InstantSearch.matchesStudent(tajikStudent, "10a group 2"))
    assertFalse(InstantSearch.matchesStudent(tajikStudent, "108"))

    assertTrue(InstantSearch.matchesStudent(latinStudent, "rustam 9b"))
    assertTrue(InstantSearch.matchesStudent(latinStudent, "aliyev"))
    assertFalse(InstantSearch.matchesStudent(latinStudent, "рахимов"))
  }

  @Test
  fun disruptionX_isIndependentFromAttendanceStatusAndAggregatesInStats() {
    val student = StudentEntity(id = 1, studentCode = "ST-1", fullName = "Каримов Али", gradeClass = "10A", room = "201", dateAdded = "2026-12-21")
    val settings = SettingsEntity()
    val attendance = listOf(
      AttendanceEntity(studentId = 1, date = "2026-12-21", shift = 1, period = 1, status = "P", lateMinutes = 0),
      AttendanceEntity(studentId = 1, date = "2026-12-21", shift = 1, period = 2, status = "L", lateMinutes = 10),
    )
    val departures = listOf(
      DepartureRecordEntity(
        clientRecordId = "dep-1",
        studentId = 1,
        date = "2026-12-21",
        session = DepartureSession.MORNING.code,
        scheduledTime = "07:10",
        actualTime = "07:23",
        lateMinutes = 13,
      ),
      DepartureRecordEntity(
        clientRecordId = "dep-2",
        studentId = 1,
        date = "2026-12-21",
        session = DepartureSession.EVENING.code,
        scheduledTime = "21:00",
        actualTime = "21:05",
        lateMinutes = 5,
      ),
    )
    val disruptions = listOf(
      DisruptionRecordEntity(clientRecordId = "dis-1", studentId = 1, date = "2026-12-21", shift = 1, period = 1, reason = "Noise"),
      DisruptionRecordEntity(clientRecordId = "dis-2", studentId = 1, date = "2026-12-21", shift = 1, period = 1, reason = "Phone"),
    )

    val stats = AttendanceCalculator.calculateAdvancedStudentStats(
      students = listOf(student),
      attendance = attendance,
      departures = departures,
      disruptions = disruptions,
      settings = settings,
    )
    assertEquals(1, stats.size)
    val s = stats.first()
    assertEquals(1, s.presentCount)
    assertEquals(1, s.latePrepCount)
    assertEquals(10, s.latePrepMinutes)
    assertEquals(1, s.morningLateDepartures)
    assertEquals(1, s.eveningLateDepartures)
    assertEquals(18, s.totalDepartureLateMinutes)
    assertEquals(28, s.totalAllLateMinutes)
    assertEquals(2, s.disruptionCount)
    assertEquals(100.0, s.attendancePercent, 0.01)

    val comp = AttendanceCalculator.calculateWeeklyMonthlyComparison(
      anchorDate = "2026-12-21",
      activeStudentIds = setOf(1L),
      attendance = attendance,
      departures = departures,
      disruptions = disruptions,
    )
    assertEquals(2, comp.thisWeek.disruptions)
    assertEquals(28, comp.thisWeek.totalLateMinutes)
    assertEquals(2, comp.thisMonth.disruptions)
  }

  @Test
  fun xlsxExporter_generates10SheetsIncludingNewUpgradeSheets() {
    val student = StudentEntity(id = 1, studentCode = "ST-1", fullName = "Раҳимова Мадина", gradeClass = "9B", room = "108", dateAdded = "2026-12-21")
    val att = listOf(AttendanceEntity(studentId = 1, date = "2026-12-21", shift = 1, period = 1, status = "P"))
    val dep = listOf(
      DepartureRecordEntity(
        clientRecordId = "d-1", studentId = 1, date = "2026-12-21",
        session = "MORNING", scheduledTime = "07:10", actualTime = "07:23", lateMinutes = 13,
      )
    )
    val dis = listOf(
      DisruptionRecordEntity(
        clientRecordId = "x-1", studentId = 1, date = "2026-12-21",
        shift = 1, period = 1, reason = "Халал расондан",
      )
    )

    val out = ByteArrayOutputStream()
    XlsxExporter.exportWorkbook(
      outputStream = out,
      students = listOf(student),
      allAttendance = att,
      auditLogs = emptyList(),
      settings = SettingsEntity(),
      focusDate = "2026-12-21",
      startDate = "2026-12-01",
      endDate = "2026-12-31",
      departures = dep,
      disruptions = dis,
    )

    val entries = mutableMapOf<String, String>()
    ZipInputStream(ByteArrayInputStream(out.toByteArray())).use { zip ->
      var entry = zip.nextEntry
      while (entry != null) {
        entries[entry.name] = zip.readBytes().toString(Charsets.UTF_8)
        entry = zip.nextEntry
      }
    }

    assertTrue(entries.containsKey("xl/worksheets/sheet10.xml"))
    val workbook = entries["xl/workbook.xml"].orEmpty()
    assertTrue(workbook.contains("Late Departures"))
    assertTrue(workbook.contains("Disruptions (X)"))
    assertTrue(workbook.contains("Student Statistics"))
  }

  @Test
  fun supabaseUpgradeSql_enforcesRlsImmutabilityAndPreservesUpdateTables() {
    val sqlFile = listOf(File("../supabase_upgrade_v2.sql"), File("supabase_upgrade_v2.sql")).firstOrNull { it.exists() }
    assertTrue("supabase_upgrade_v2.sql must exist at project root", sqlFile != null)
    val sql = sqlFile!!.readText().lowercase()
    val codeOnly = sql.replace(Regex("--[^\\n]*"), "")

    // Core RLS & least-privilege grants
    assertTrue(codeOnly.contains("enable row level security"))
    assertTrue(codeOnly.contains("revoke all"))
    assertTrue(codeOnly.contains("anon"))
    assertTrue(codeOnly.contains("42501"))
    assertTrue(codeOnly.contains("on conflict (day_of_week, session) do nothing"))
    assertTrue(codeOnly.contains("revoke all on function public.prevent_student_delete_with_records() from public, anon, authenticated"))
    assertTrue(codeOnly.contains("revoke all on function public.prevent_finalized_record_delete() from public, anon, authenticated"))
    assertTrue(codeOnly.contains("revoke all on function public.prevent_finalized_record_mutation() from public, anon, authenticated"))
    assertTrue(codeOnly.contains("revoke all on function public.resolve_valid_departure_schedule("))

    // 1. Safe student archiving & no cascading deletion of finalized/existing records
    assertFalse("Must not use ON DELETE CASCADE in upgrade migration", codeOnly.contains("on delete cascade"))
    assertTrue(sql.contains("on delete restrict"))
    assertTrue(sql.contains("trg_prevent_student_delete_with_records"))
    assertTrue(sql.contains("trg_prevent_finalized_attendance_delete"))
    assertTrue(sql.contains("trg_prevent_finalized_departure_delete"))
    assertTrue(sql.contains("trg_prevent_finalized_disruption_delete"))
    assertTrue(sql.contains("trg_prevent_finalized_attendance_mutation"))
    assertTrue(sql.contains("trg_prevent_finalized_departure_mutation"))
    assertTrue(sql.contains("trg_prevent_finalized_disruption_mutation"))
    assertTrue(sql.contains("is_archived = true"))

    // 2. Idempotent finalized attendance sync (identical retries return existing; conflicts rejected)
    assertTrue(sql.contains("v_existing.status = p_status"))
    assertTrue(sql.contains("v_existing.late_minutes = v_norm_minutes"))
    assertTrue(sql.contains("return v_existing;"))

    // 3. Server-side departure schedule validation & append-only history
    assertTrue(sql.contains("create table if not exists public.departure_schedule_history"))
    assertTrue(sql.contains("effective_from = '-infinity'::timestamptz") || sql.contains("'-infinity'::timestamptz"))
    assertTrue(sql.contains("public.resolve_valid_departure_schedule("))

    // 4. Existing record authorization & identifier matching in record_departure and record_disruption
    assertTrue(sql.contains("teacher_can_access_student(v_existing.student_id)"))
    assertTrue(sql.contains("v_existing.student_id <> p_student_id"))
    assertTrue(sql.contains("v_existing.date <> p_date"))
    assertTrue(sql.contains("v_existing.session <> p_session"))
    assertTrue(sql.contains("v_existing.shift <> p_shift"))
    assertTrue(sql.contains("v_existing.period <> p_period"))

    // 5. Duplicate prevention for (student_id, date, session) without auto-deleting rows
    assertTrue(sql.contains("uq_departure_student_date_session unique (student_id, date, session)"))
    assertTrue(sql.contains("no rows were deleted"))
    assertFalse("Must never truncate or drop tables", sql.contains("truncate ") || sql.contains("drop table"))

    // 6. Preserves APK update & release tables
    assertFalse("Must not touch app_releases", sql.contains("app_releases") && sql.contains("alter table public.app_releases"))
    assertFalse("Must not touch release_publishers", sql.contains("release_publishers") && sql.contains("alter table public.release_publishers"))
  }

  @Test
  fun supabaseUpgradeSql_preservesAndroidRpcSignatures() {
    val sqlFile = listOf(File("../supabase_upgrade_v2.sql"), File("supabase_upgrade_v2.sql")).firstOrNull { it.exists() }
    assertTrue("supabase_upgrade_v2.sql must exist at project root", sqlFile != null)
    val sql = sqlFile!!.readText().lowercase()

    val requiredGrants = listOf(
      "grant execute on function public.upsert_attendance_record(uuid, date, integer, integer, text, integer, text, text, timestamptz, boolean, timestamptz) to authenticated;",
      "grant execute on function public.delete_attendance_record(uuid, date, integer, integer, timestamptz, text) to authenticated;",
      "grant execute on function public.finalize_attendance_record(uuid, date, integer, integer) to authenticated;",
      "grant execute on function public.upsert_departure_schedule(integer, text, text) to authenticated;",
      "grant execute on function public.record_departure(text, uuid, date, text, text, text, text, text, timestamptz, boolean) to authenticated;",
      "grant execute on function public.finalize_departure_record(text) to authenticated;",
      "grant execute on function public.delete_departure_record(text) to authenticated;",
      "grant execute on function public.record_disruption(text, uuid, date, integer, integer, text, text, timestamptz, boolean) to authenticated;",
      "grant execute on function public.finalize_disruption_record(text) to authenticated;",
      "grant execute on function public.delete_disruption_record(text) to authenticated;",
    )
    for (grant in requiredGrants) {
      assertTrue("Missing expected RPC grant: $grant", sql.contains(grant))
    }
  }
}

package com.example.io

import com.example.data.AttendanceEntity
import com.example.data.AuditLogEntity
import com.example.data.SessionDateEntity
import com.example.data.SettingsEntity
import com.example.data.StudentEntity
import com.example.domain.AttendanceStatus
import com.example.domain.BackupPreview
import com.example.domain.DateUtils
import org.json.JSONArray
import org.json.JSONObject

data class ParsedBackupData(
  val students: List<StudentEntity>,
  val attendance: List<AttendanceEntity>,
  val sessionDates: List<SessionDateEntity>,
  val settings: SettingsEntity?,
  val auditLogs: List<AuditLogEntity>,
  val studentCodeByBackupId: Map<Long, String>,
)

object BackupJsonCodec {
  const val SCHEMA_VERSION = 2

  fun encode(
    students: List<StudentEntity>,
    attendance: List<AttendanceEntity>,
    sessionDates: List<SessionDateEntity>,
    settings: SettingsEntity,
    auditLogs: List<AuditLogEntity>,
    reason: String = "manual",
  ): String {
    val root = JSONObject()
    root.put("app", "Study Prep Attendance")
    root.put("schemaVersion", SCHEMA_VERSION)
    root.put("createdAt", DateUtils.formatDisplayDateTime(System.currentTimeMillis()))
    root.put("timestamp", System.currentTimeMillis())
    root.put("reason", reason)

    val settingsObj = JSONObject().apply {
      put("schoolName", settings.schoolName)
      put("teacherName", settings.teacherName)
      put("shift1Label", settings.shift1Label)
      put("shift1Start", settings.shift1Start)
      put("shift1End", settings.shift1End)
      put("shift2Label", settings.shift2Label)
      put("shift2Start", settings.shift2Start)
      put("shift2End", settings.shift2End)
      put("attnUnexcusedAbsences", settings.attnUnexcusedAbsences)
      put("attnLateCount", settings.attnLateCount)
      put("attnLateMinutes", settings.attnLateMinutes)
      put("critUnexcusedAbsences", settings.critUnexcusedAbsences)
      put("critAbsencesForCombo", settings.critAbsencesForCombo)
      put("critLateForCombo", settings.critLateForCombo)
      put("critLateMinutes", settings.critLateMinutes)
      put("language", settings.language)
      put("themeMode", settings.themeMode)
    }
    root.put("settings", settingsObj)

    val studentArr = JSONArray()
    val codeById = students.associate { it.id to it.studentCode }
    for (s in students) {
      studentArr.put(
        JSONObject().apply {
          put("id", s.id)
          put("studentCode", s.studentCode)
          put("fullName", s.fullName)
          put("gradeClass", s.gradeClass)
          put("groupName", s.groupName)
          put("room", s.room)
          put("dateAdded", s.dateAdded)
          put("isArchived", s.isArchived)
          put("notes", s.notes)
          put("createdAt", s.createdAt)
          put("updatedAt", s.updatedAt)
        }
      )
    }
    root.put("students", studentArr)

    val attendanceArr = JSONArray()
    for (a in attendance) {
      attendanceArr.put(
        JSONObject().apply {
          put("studentId", a.studentId)
          put("studentCode", codeById[a.studentId] ?: "")
          put("date", a.date)
          put("shift", a.shift)
          put("period", a.period)
          put("status", a.status)
          put("lateMinutes", a.lateMinutes)
          put("reason", a.reason)
          put("notes", a.notes)
          put("updatedAt", a.updatedAt)
        }
      )
    }
    root.put("attendance", attendanceArr)

    val datesArr = JSONArray()
    for (d in sessionDates) {
      datesArr.put(
        JSONObject().apply {
          put("date", d.date)
          put("note", d.note)
          put("createdAt", d.createdAt)
        }
      )
    }
    root.put("sessionDates", datesArr)

    val logsArr = JSONArray()
    for (l in auditLogs.take(500)) {
      logsArr.put(
        JSONObject().apply {
          put("timestamp", l.timestamp)
          put("date", l.date)
          put("shift", l.shift)
          put("period", l.period)
          put("studentName", l.studentName)
          put("action", l.action)
          put("previousStatus", l.previousStatus)
          put("newStatus", l.newStatus)
          put("detail", l.detail)
        }
      )
    }
    root.put("auditLogs", logsArr)
    return root.toString(2)
  }

  /**
   * Validates backup JSON strictly before restoring. Supports both the current v2 schema
   * and legacy Study Prep Attendance exports (e.g., browser localStorage JSON dumps).
   */
  fun preview(rawJson: String, sourceName: String): Result<BackupPreview> {
    return runCatching {
      val trimmed = rawJson.trim()
      if (trimmed.isEmpty()) error("Backup file is empty.")
      val root = JSONObject(trimmed)
      val hasStudents = root.has("students") && root.optJSONArray("students") != null
      val hasAttendance = root.has("attendance") && root.optJSONArray("attendance") != null
      val hasRecords = root.has("records") && root.optJSONObject("records") != null
      val hasLegacyData = root.has("data") && root.optJSONObject("data") != null
      if (!hasStudents && !hasAttendance && !hasRecords && !hasLegacyData) {
        error("Invalid backup file: missing 'students' or 'attendance' sections.")
      }
      val parsed = parseInternal(root).getOrThrow()
      val isLegacy = !root.has("schemaVersion") || root.optInt("schemaVersion", 0) < SCHEMA_VERSION
      val createdAt = root.optString("createdAt")
        .ifBlank { root.optString("exportedAt") }
        .ifBlank { DateUtils.formatDisplayDateTime(root.optLong("timestamp", 0L)) }
      BackupPreview(
        sourceName = sourceName,
        formatLabel = if (isLegacy) "Legacy Study Prep JSON" else "Study Prep Backup v$SCHEMA_VERSION",
        studentCount = parsed.students.size,
        attendanceCount = parsed.attendance.size,
        sessionDateCount = parsed.sessionDates.size,
        createdAt = createdAt,
        rawJson = trimmed,
        isLegacyFormat = isLegacy,
      )
    }
  }

  fun decode(rawJson: String): Result<ParsedBackupData> {
    return runCatching {
      val root = JSONObject(rawJson.trim())
      parseInternal(root).getOrThrow()
    }
  }

  private fun parseInternal(rootObj: JSONObject): Result<ParsedBackupData> = runCatching {
    val root = if (rootObj.has("data") && rootObj.optJSONObject("data") != null && !rootObj.has("students")) {
      rootObj.getJSONObject("data")
    } else {
      rootObj
    }

    val students = mutableListOf<StudentEntity>()
    val codeByBackupId = mutableMapOf<Long, String>()
    val studentsArr = root.optJSONArray("students") ?: JSONArray()
    for (i in 0 until studentsArr.length()) {
      val obj = studentsArr.optJSONObject(i) ?: continue
      val rawId = obj.optLong("id", (i + 1).toLong())
      val fullName = obj.optString("fullName")
        .ifBlank { obj.optString("name") }
        .trim()
      if (fullName.isBlank()) continue
      val code = obj.optString("studentCode")
        .ifBlank { obj.optString("code") }
        .ifBlank { "ST-${rawId.toString().padStart(3, '0')}" }
        .trim()
      val gradeClass = obj.optString("gradeClass")
        .ifBlank { obj.optString("class") }
        .ifBlank { obj.optString("grade") }
        .trim()
      val groupName = obj.optString("groupName")
        .ifBlank { obj.optString("group") }
        .trim()
      val room = obj.optString("room").trim()
      val dateAdded = DateUtils.normalizeToIsoDate(obj.optString("dateAdded")) ?: DateUtils.today()
      val archived = obj.optBoolean("isArchived", obj.optBoolean("archived", false))
      val notes = obj.optString("notes").trim()
      val createdAt = obj.optLong("createdAt", System.currentTimeMillis())
      val updatedAt = obj.optLong("updatedAt", createdAt)
      codeByBackupId[rawId] = code
      students.add(
        StudentEntity(
          id = rawId,
          studentCode = code,
          fullName = fullName,
          gradeClass = gradeClass,
          groupName = groupName,
          room = room,
          dateAdded = dateAdded,
          isArchived = archived,
          notes = notes,
          createdAt = createdAt,
          updatedAt = updatedAt,
        )
      )
    }

    val attendance = mutableListOf<AttendanceEntity>()
    val attArr = root.optJSONArray("attendance")
    if (attArr != null) {
      for (i in 0 until attArr.length()) {
        val obj = attArr.optJSONObject(i) ?: continue
        val date = DateUtils.normalizeToIsoDate(obj.optString("date")) ?: continue
        val studentId = obj.optLong("studentId", 0L)
        val studentCode = obj.optString("studentCode").trim()
        if (studentId <= 0L && studentCode.isNotBlank()) {
          val match = students.firstOrNull { it.studentCode.equals(studentCode, ignoreCase = true) }
          if (match != null) {
            // map using match id
            val status = AttendanceStatus.fromCode(obj.optString("status"))
            if (status == AttendanceStatus.UNMARKED) continue
            attendance.add(
              AttendanceEntity(
                studentId = match.id,
                date = date,
                shift = obj.optInt("shift", 1).coerceIn(1, 2),
                period = obj.optInt("period", 1).coerceIn(1, 3),
                status = status.code,
                lateMinutes = obj.optInt("lateMinutes", 0).coerceAtLeast(0),
                reason = obj.optString("reason").trim(),
                notes = obj.optString("notes").trim(),
                updatedAt = obj.optLong("updatedAt", System.currentTimeMillis()),
              )
            )
            continue
          }
        }
        if (studentCode.isNotBlank() && studentId > 0L) {
          codeByBackupId.putIfAbsent(studentId, studentCode)
        }
        val status = AttendanceStatus.fromCode(obj.optString("status"))
        if (status == AttendanceStatus.UNMARKED) continue
        attendance.add(
          AttendanceEntity(
            studentId = studentId,
            date = date,
            shift = obj.optInt("shift", 1).coerceIn(1, 2),
            period = obj.optInt("period", 1).coerceIn(1, 3),
            status = status.code,
            lateMinutes = obj.optInt("lateMinutes", 0).coerceAtLeast(0),
            reason = obj.optString("reason").trim(),
            notes = obj.optString("notes").trim(),
            updatedAt = obj.optLong("updatedAt", System.currentTimeMillis()),
          )
        )
      }
    }

    // Legacy map-style records support: { "YYYY-MM-DD": { "studentId": { "p1": "P", ... } } }
    val recordsObj = root.optJSONObject("records")
    if (recordsObj != null) {
      val dateKeys = recordsObj.keys()
      while (dateKeys.hasNext()) {
        val rawDate = dateKeys.next()
        val isoDate = DateUtils.normalizeToIsoDate(rawDate) ?: continue
        val dayObj = recordsObj.optJSONObject(rawDate) ?: continue
        val stuKeys = dayObj.keys()
        while (stuKeys.hasNext()) {
          val stuKey = stuKeys.next()
          val sId = stuKey.toLongOrNull() ?: students.firstOrNull { it.studentCode == stuKey }?.id ?: continue
          val entry = dayObj.optJSONObject(stuKey) ?: continue
          for (p in 1..3) {
            val stRaw = entry.optString("p$p").ifBlank { entry.optString("period$p") }
            val status = AttendanceStatus.fromCode(stRaw)
            if (status == AttendanceStatus.UNMARKED) continue
            attendance.add(
              AttendanceEntity(
                studentId = sId,
                date = isoDate,
                shift = entry.optInt("shift", 1).coerceIn(1, 2),
                period = p,
                status = status.code,
                lateMinutes = if (status == AttendanceStatus.LATE) entry.optInt("lateMinutes", 0).coerceAtLeast(0) else 0,
                reason = entry.optString("reason").trim(),
                notes = entry.optString("notes").trim(),
              )
            )
          }
        }
      }
    }

    val dates = mutableListOf<SessionDateEntity>()
    val datesArr = root.optJSONArray("sessionDates") ?: JSONArray()
    for (i in 0 until datesArr.length()) {
      val str = datesArr.optString(i)
      val obj = datesArr.optJSONObject(i)
      val iso = DateUtils.normalizeToIsoDate(obj?.optString("date") ?: str) ?: continue
      dates.add(
        SessionDateEntity(
          date = iso,
          note = obj?.optString("note").orEmpty(),
          createdAt = obj?.optLong("createdAt", System.currentTimeMillis()) ?: System.currentTimeMillis(),
        )
      )
    }

    val settingsObj = root.optJSONObject("settings")
    val settings = settingsObj?.let { s ->
      SettingsEntity(
        id = 1,
        schoolName = s.optString("schoolName", "Dormitory Evening Study Prep"),
        teacherName = s.optString("teacherName", ""),
        shift1Label = s.optString("shift1Label", "Shift 1"),
        shift1Start = s.optString("shift1Start", "17:00"),
        shift1End = s.optString("shift1End", "17:40"),
        shift2Label = s.optString("shift2Label", "Shift 2"),
        shift2Start = s.optString("shift2Start", "18:30"),
        shift2End = s.optString("shift2End", "19:45"),
        attnUnexcusedAbsences = s.optInt("attnUnexcusedAbsences", 1).coerceAtLeast(1),
        attnLateCount = s.optInt("attnLateCount", 2).coerceAtLeast(1),
        attnLateMinutes = s.optInt("attnLateMinutes", 20).coerceAtLeast(1),
        critUnexcusedAbsences = s.optInt("critUnexcusedAbsences", 3).coerceAtLeast(1),
        critAbsencesForCombo = s.optInt("critAbsencesForCombo", 2).coerceAtLeast(1),
        critLateForCombo = s.optInt("critLateForCombo", 2).coerceAtLeast(1),
        critLateMinutes = s.optInt("critLateMinutes", 45).coerceAtLeast(1),
        language = s.optString("language", "en"),
        themeMode = s.optString("themeMode", "light"),
      )
    }

    val logs = mutableListOf<AuditLogEntity>()
    val logsArr = root.optJSONArray("auditLogs") ?: JSONArray()
    for (i in 0 until logsArr.length()) {
      val obj = logsArr.optJSONObject(i) ?: continue
      val iso = DateUtils.normalizeToIsoDate(obj.optString("date")) ?: DateUtils.today()
      logs.add(
        AuditLogEntity(
          timestamp = obj.optLong("timestamp", System.currentTimeMillis()),
          date = iso,
          shift = obj.optInt("shift", 0),
          period = obj.optInt("period", 0),
          studentName = obj.optString("studentName"),
          action = obj.optString("action", "RESTORED"),
          previousStatus = obj.optString("previousStatus"),
          newStatus = obj.optString("newStatus"),
          detail = obj.optString("detail"),
        )
      )
    }

    ParsedBackupData(
      students = students,
      attendance = attendance,
      sessionDates = dates,
      settings = settings,
      auditLogs = logs,
      studentCodeByBackupId = codeByBackupId,
    )
  }
}

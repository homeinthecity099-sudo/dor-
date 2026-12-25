package com.example.domain

import com.example.data.AttendanceEntity
import com.example.data.SettingsEntity
import com.example.data.StudentEntity

object AttendanceCalculator {

  fun computeStanding(
    absentPeriods: Int,
    latePeriods: Int,
    totalLateMinutes: Int,
    settings: SettingsEntity,
  ): StandingLevel {
    val isCritical =
      absentPeriods >= settings.critUnexcusedAbsences ||
        (absentPeriods >= settings.critAbsencesForCombo && latePeriods >= settings.critLateForCombo) ||
        totalLateMinutes >= settings.critLateMinutes
    if (isCritical) return StandingLevel.CRITICAL

    val isAttention =
      absentPeriods >= settings.attnUnexcusedAbsences ||
        latePeriods >= settings.attnLateCount ||
        totalLateMinutes >= settings.attnLateMinutes
    if (isAttention) return StandingLevel.ATTENTION

    return StandingLevel.NORMAL
  }

  fun attendancePercentage(present: Int, late: Int, marked: Int): Double {
    if (marked <= 0) return 0.0
    return ((present + late).toDouble() / marked.toDouble()) * 100.0
  }

  fun absencePercentage(absent: Int, marked: Int): Double {
    if (marked <= 0) return 0.0
    return (absent.toDouble() / marked.toDouble()) * 100.0
  }

  fun buildAttendanceMap(records: List<AttendanceEntity>): Map<AttendanceKey, AttendanceEntity> {
    val map = HashMap<AttendanceKey, AttendanceEntity>(records.size)
    for (r in records) {
      map[AttendanceKey(r.studentId, r.date, r.shift, r.period)] = r
    }
    return map
  }

  fun calculateStudentSummary(
    student: StudentEntity,
    records: List<AttendanceEntity>,
    settings: SettingsEntity,
  ): StudentSummary {
    var present = 0
    var late = 0
    var absent = 0
    var excused = 0
    var sick = 0
    var leave = 0
    var lateMinutes = 0

    for (r in records) {
      when (AttendanceStatus.fromCode(r.status)) {
        AttendanceStatus.PRESENT -> present++
        AttendanceStatus.LATE -> {
          late++
          lateMinutes += r.lateMinutes.coerceAtLeast(0)
        }
        AttendanceStatus.ABSENT -> absent++
        AttendanceStatus.EXCUSED -> excused++
        AttendanceStatus.SICK -> sick++
        AttendanceStatus.LEAVE -> leave++
        AttendanceStatus.UNMARKED -> Unit
      }
    }

    val marked = present + late + absent + excused + sick + leave
    val pct = attendancePercentage(present, late, marked)
    val standing = computeStanding(absent, late, lateMinutes, settings)

    return StudentSummary(
      student = student,
      presentPeriods = present,
      latePeriods = late,
      absentPeriods = absent,
      excusedPeriods = excused,
      sickPeriods = sick,
      leavePeriods = leave,
      totalLateMinutes = lateMinutes,
      totalMarkedPeriods = marked,
      attendancePercent = pct,
      standing = standing,
    )
  }

  fun calculateAllStudentSummaries(
    students: List<StudentEntity>,
    records: List<AttendanceEntity>,
    settings: SettingsEntity,
    includeArchived: Boolean = false,
  ): List<StudentSummary> {
    val grouped = records.groupBy { it.studentId }
    return students
      .filter { includeArchived || !it.isArchived }
      .map { student ->
        calculateStudentSummary(student, grouped[student.id].orEmpty(), settings)
      }
  }

  /**
   * Computes dashboard statistics for a specific date (and optional shift filter).
   * Unmarked students are NEVER counted as absent.
   * Each student's daily status uses highest-priority concern among their marked periods:
   * Absent > Sick > Excused > Leave > Late > Present > Unmarked.
   */
  fun calculateDashboardStats(
    date: String,
    activeStudents: List<StudentEntity>,
    allRecords: List<AttendanceEntity>,
    settings: SettingsEntity,
    shiftFilter: Int? = null,
  ): DashboardStats {
    val dayRecords = allRecords.filter { it.date == date && (shiftFilter == null || it.shift == shiftFilter) }
    val activeIds = activeStudents.map { it.id }.toSet()
    val relevantRecords = dayRecords.filter { it.studentId in activeIds }
    val byStudent = relevantRecords.groupBy { it.studentId }

    var markedStudents = 0
    var unmarkedStudents = 0
    var presentCount = 0
    var lateCount = 0
    var absentCount = 0
    var sickCount = 0
    var excusedCount = 0
    var leaveCount = 0
    var totalLateMinutes = 0

    for (student in activeStudents) {
      val sRecords = byStudent[student.id].orEmpty()
        .filter { AttendanceStatus.fromCode(it.status) != AttendanceStatus.UNMARKED }
      if (sRecords.isEmpty()) {
        unmarkedStudents++
        continue
      }
      markedStudents++
      totalLateMinutes += sRecords.sumOf {
        if (AttendanceStatus.fromCode(it.status) == AttendanceStatus.LATE) it.lateMinutes.coerceAtLeast(0) else 0
      }

      val statuses = sRecords.map { AttendanceStatus.fromCode(it.status) }.toSet()
      when {
        AttendanceStatus.ABSENT in statuses -> absentCount++
        AttendanceStatus.SICK in statuses -> sickCount++
        AttendanceStatus.EXCUSED in statuses -> excusedCount++
        AttendanceStatus.LEAVE in statuses -> leaveCount++
        AttendanceStatus.LATE in statuses -> lateCount++
        AttendanceStatus.PRESENT in statuses -> presentCount++
        else -> unmarkedStudents++
      }
    }

    val periodStats = (1..3).map { period ->
      val pRecords = relevantRecords.filter { it.period == period }
      val pByStudent = pRecords.associateBy { it.studentId }
      var p = 0; var l = 0; var a = 0; var e = 0; var s = 0; var o = 0; var u = 0; var mins = 0
      for (student in activeStudents) {
        val rec = pByStudent[student.id]
        when (AttendanceStatus.fromCode(rec?.status)) {
          AttendanceStatus.PRESENT -> p++
          AttendanceStatus.LATE -> { l++; mins += rec?.lateMinutes?.coerceAtLeast(0) ?: 0 }
          AttendanceStatus.ABSENT -> a++
          AttendanceStatus.EXCUSED -> e++
          AttendanceStatus.SICK -> s++
          AttendanceStatus.LEAVE -> o++
          AttendanceStatus.UNMARKED -> u++
        }
      }
      PeriodStat(period, p, l, a, e, s, o, u, mins)
    }

    val allSummaries = calculateAllStudentSummaries(activeStudents, allRecords, settings, includeArchived = false)
    val attentionCount = allSummaries.count { it.standing == StandingLevel.ATTENTION }
    val criticalCount = allSummaries.count { it.standing == StandingLevel.CRITICAL }

    // Attendance % based strictly on marked students (unmarked excluded)
    val markedPeriods = relevantRecords.count { AttendanceStatus.fromCode(it.status) != AttendanceStatus.UNMARKED }
    val presentOrLatePeriods = relevantRecords.count {
      val st = AttendanceStatus.fromCode(it.status)
      st == AttendanceStatus.PRESENT || st == AttendanceStatus.LATE
    }
    val pct = attendancePercentage(presentOrLatePeriods, 0, markedPeriods)

    return DashboardStats(
      totalStudents = activeStudents.size,
      markedStudents = markedStudents,
      unmarkedStudents = unmarkedStudents,
      presentStudents = presentCount,
      lateStudents = lateCount,
      absentStudents = absentCount,
      sickStudents = sickCount,
      excusedStudents = excusedCount,
      leaveStudents = leaveCount,
      attendancePercent = pct,
      totalLateMinutes = totalLateMinutes,
      attentionStudents = attentionCount,
      criticalStudents = criticalCount,
      periodStats = periodStats,
    )
  }

  fun buildSeparatedList(
    status: AttendanceStatus,
    students: List<StudentEntity>,
    records: List<AttendanceEntity>,
    dateFilter: String? = null,
    shiftFilter: Int? = null,
  ): List<SeparatedListItem> {
    val studentById = students.associateBy { it.id }
    val allLateByStudent = records
      .filter { AttendanceStatus.fromCode(it.status) == AttendanceStatus.LATE }
      .groupBy { it.studentId }

    return records
      .filter { rec ->
        AttendanceStatus.fromCode(rec.status) == status &&
          (dateFilter == null || rec.date == dateFilter) &&
          (shiftFilter == null || rec.shift == shiftFilter)
      }
      .mapNotNull { rec ->
        val student = studentById[rec.studentId] ?: return@mapNotNull null
        val lateHistory = allLateByStudent[rec.studentId].orEmpty()
        SeparatedListItem(
          student = student,
          date = rec.date,
          shift = rec.shift,
          period = rec.period,
          status = status,
          lateMinutes = rec.lateMinutes.coerceAtLeast(0),
          reason = rec.reason,
          notes = rec.notes,
          totalLateCountForStudent = lateHistory.size,
          totalLateMinutesForStudent = lateHistory.sumOf { it.lateMinutes.coerceAtLeast(0) },
        )
      }
      .sortedWith(compareByDescending<SeparatedListItem> { it.date }.thenBy { it.shift }.thenBy { it.period }.thenBy { it.student.fullName })
  }

  fun calculateReportStats(
    label: String,
    startDate: String,
    endDate: String,
    activeStudents: List<StudentEntity>,
    allRecords: List<AttendanceEntity>,
  ): ReportStats {
    val activeIds = activeStudents.map { it.id }.toSet()
    val ranged = allRecords.filter {
      it.date >= startDate && it.date <= endDate && it.studentId in activeIds &&
        AttendanceStatus.fromCode(it.status) != AttendanceStatus.UNMARKED
    }

    var p = 0; var l = 0; var a = 0; var e = 0; var s = 0; var o = 0; var mins = 0
    for (r in ranged) {
      when (AttendanceStatus.fromCode(r.status)) {
        AttendanceStatus.PRESENT -> p++
        AttendanceStatus.LATE -> { l++; mins += r.lateMinutes.coerceAtLeast(0) }
        AttendanceStatus.ABSENT -> a++
        AttendanceStatus.EXCUSED -> e++
        AttendanceStatus.SICK -> s++
        AttendanceStatus.LEAVE -> o++
        AttendanceStatus.UNMARKED -> Unit
      }
    }
    val marked = p + l + a + e + s + o
    val byClass = buildGroupBreakdown(activeStudents, ranged) { it.gradeClass.ifBlank { "Unassigned" } }
    val byRoom = buildGroupBreakdown(activeStudents, ranged) { it.room.ifBlank { "Unassigned" } }

    return ReportStats(
      label = label,
      startDate = startDate,
      endDate = endDate,
      totalActiveStudents = activeStudents.size,
      totalMarkedPeriods = marked,
      presentPeriods = p,
      latePeriods = l,
      absentPeriods = a,
      excusedPeriods = e,
      sickPeriods = s,
      leavePeriods = o,
      totalLateMinutes = mins,
      attendancePercent = attendancePercentage(p, l, marked),
      absencePercent = absencePercentage(a, marked),
      byClassroom = byClass,
      byRoom = byRoom,
    )
  }

  private fun buildGroupBreakdown(
    students: List<StudentEntity>,
    records: List<AttendanceEntity>,
    selector: (StudentEntity) -> String,
  ): List<GroupBreakdown> {
    val recordsByStudent = records.groupBy { it.studentId }
    return students
      .groupBy(selector)
      .entries
      .sortedBy { it.key }
      .map { (groupLabel, groupStudents) ->
        var p = 0; var l = 0; var a = 0; var e = 0; var s = 0; var o = 0; var mins = 0
        for (st in groupStudents) {
          for (r in recordsByStudent[st.id].orEmpty()) {
            when (AttendanceStatus.fromCode(r.status)) {
              AttendanceStatus.PRESENT -> p++
              AttendanceStatus.LATE -> { l++; mins += r.lateMinutes.coerceAtLeast(0) }
              AttendanceStatus.ABSENT -> a++
              AttendanceStatus.EXCUSED -> e++
              AttendanceStatus.SICK -> s++
              AttendanceStatus.LEAVE -> o++
              AttendanceStatus.UNMARKED -> Unit
            }
          }
        }
        val marked = p + l + a + e + s + o
        GroupBreakdown(
          label = groupLabel,
          studentCount = groupStudents.size,
          markedPeriods = marked,
          presentPeriods = p,
          latePeriods = l,
          absentPeriods = a,
          excusedPeriods = e,
          sickPeriods = s,
          leavePeriods = o,
          lateMinutes = mins,
          attendancePercent = attendancePercentage(p, l, marked),
          absencePercent = absencePercentage(a, marked),
        )
      }
  }

  fun collectDistinctDates(
    sessionDates: List<String>,
    records: List<AttendanceEntity>,
    fallbackDate: String,
  ): List<String> {
    val set = linkedSetOf<String>()
    set.addAll(sessionDates)
    records.forEach { set.add(it.date) }
    if (fallbackDate.isNotBlank()) set.add(fallbackDate)
    return set.sorted()
  }

  /**
   * Filters students to only those assigned to a Teacher (by direct student ID, group, class, or room).
   * If a Teacher has zero assignments yet, returns emptyList() so unauthorized records are never exposed.
   */
  fun filterStudentsForTeacher(
    students: List<StudentEntity>,
    assignments: List<com.example.data.CachedAssignmentEntity>,
    teacherId: String,
  ): List<StudentEntity> {
    val mine = assignments.filter { it.teacherId == teacherId }
    if (mine.isEmpty()) return emptyList()
    return students.filter { st ->
      mine.any { a ->
        (!a.studentRemoteId.isNullOrBlank() && a.studentRemoteId == st.remoteId) ||
          (a.groupName.isNotBlank() && a.groupName.trim().equals(st.groupName.trim(), ignoreCase = true)) ||
          (a.gradeClass.isNotBlank() && a.gradeClass.trim().equals(st.gradeClass.trim(), ignoreCase = true)) ||
          (a.room.isNotBlank() && a.room.trim().equals(st.room.trim(), ignoreCase = true))
      }
    }
  }

  /**
   * Enforces client-side visibility matching Supabase RLS:
   * - Offline local users (session == null): full access to local device records.
   * - Inactive / pending-approval users: zero access to remote student roster.
   * - Active Admin: full access to all students.
   * - Active Teacher: strictly assigned students only.
   */
  fun filterStudentsForSession(
    students: List<StudentEntity>,
    assignments: List<com.example.data.CachedAssignmentEntity>,
    session: com.example.cloud.UserSession?,
  ): List<StudentEntity> {
    if (session == null) return students
    if (!session.isActive) return emptyList()
    return if (session.role == com.example.cloud.UserRole.ADMIN) {
      students
    } else {
      filterStudentsForTeacher(students, assignments, session.userId)
    }
  }

  /**
   * Builds the complete dormitory overview for Admin showing EVERY active student's
   * attendance across EVERY selected (shift, period) slot — including unmarked slots
   * for partially marked students so no missing roll call is ever hidden.
   */
  fun buildAdminOverviewRows(
    date: String,
    activeStudents: List<StudentEntity>,
    allRecords: List<AttendanceEntity>,
    shiftFilter: Int? = null,
    periodFilter: Int? = null,
  ): List<AdminOverviewRow> {
    val attMap = buildAttendanceMap(allRecords.filter { it.date == date })
    val shifts = if (shiftFilter != null) listOf(shiftFilter) else listOf(1, 2)
    val periods = if (periodFilter != null) listOf(periodFilter) else listOf(1, 2, 3)

    val rows = mutableListOf<AdminOverviewRow>()
    for (student in activeStudents) {
      for (shift in shifts) {
        for (period in periods) {
          val rec = attMap[AttendanceKey(student.id, date, shift, period)]
          val status = AttendanceStatus.fromCode(rec?.status)
          if (rec != null && status != AttendanceStatus.UNMARKED) {
            rows.add(
              AdminOverviewRow(
                student = student,
                date = date,
                shift = shift,
                period = period,
                status = status,
                lateMinutes = rec.lateMinutes,
                reason = rec.reason,
                notes = rec.notes,
                teacherId = rec.recordedById,
                teacherName = rec.recordedByName,
                syncState = rec.syncState,
              )
            )
          } else {
            rows.add(
              AdminOverviewRow(
                student = student,
                date = date,
                shift = shift,
                period = period,
                status = AttendanceStatus.UNMARKED,
                lateMinutes = 0,
                reason = "",
                notes = "",
                teacherId = "",
                teacherName = "",
                syncState = "UNMARKED",
              )
            )
          }
        }
      }
    }
    return rows.sortedWith(
      compareBy<AdminOverviewRow> {
        when (it.status) {
          AttendanceStatus.ABSENT -> 0
          AttendanceStatus.LATE -> 1
          AttendanceStatus.SICK -> 2
          AttendanceStatus.EXCUSED -> 3
          AttendanceStatus.LEAVE -> 4
          AttendanceStatus.UNMARKED -> 5
          AttendanceStatus.PRESENT -> 6
        }
      }.thenBy { it.student.fullName }.thenBy { it.shift }.thenBy { it.period }
    )
  }

  /**
   * Computes comprehensive per-student statistics combining attendance, study-prep lateness,
   * morning & evening dormitory departure lateness, and independent disruption (X) counts.
   */
  fun calculateAdvancedStudentStats(
    students: List<StudentEntity>,
    attendance: List<AttendanceEntity>,
    departures: List<com.example.data.DepartureRecordEntity>,
    disruptions: List<com.example.data.DisruptionRecordEntity>,
    settings: SettingsEntity,
    startDate: String? = null,
    endDate: String? = null,
  ): List<StudentAdvancedStats> {
    fun inRange(d: String): Boolean =
      (startDate.isNullOrBlank() || d >= startDate) && (endDate.isNullOrBlank() || d <= endDate)

    val attByStudent = attendance.filter { inRange(it.date) }.groupBy { it.studentId }
    val depByStudent = departures.filter { inRange(it.date) }.groupBy { it.studentId }
    val disByStudent = disruptions.filter { inRange(it.date) }.groupBy { it.studentId }

    return students.map { student ->
      var p = 0; var l = 0; var lMins = 0; var a = 0; var e = 0; var s = 0; var o = 0
      for (r in attByStudent[student.id].orEmpty()) {
        when (AttendanceStatus.fromCode(r.status)) {
          AttendanceStatus.PRESENT -> p++
          AttendanceStatus.LATE -> { l++; lMins += r.lateMinutes.coerceAtLeast(0) }
          AttendanceStatus.ABSENT -> a++
          AttendanceStatus.EXCUSED -> e++
          AttendanceStatus.SICK -> s++
          AttendanceStatus.LEAVE -> o++
          AttendanceStatus.UNMARKED -> Unit
        }
      }
      var morningLateCount = 0; var morningLateMins = 0
      var eveningLateCount = 0; var eveningLateMins = 0
      for (d in depByStudent[student.id].orEmpty()) {
        if (d.session == DepartureSession.EVENING.code) {
          if (d.lateMinutes > 0) eveningLateCount++
          eveningLateMins += d.lateMinutes.coerceAtLeast(0)
        } else {
          if (d.lateMinutes > 0) morningLateCount++
          morningLateMins += d.lateMinutes.coerceAtLeast(0)
        }
      }
      val disCount = disByStudent[student.id].orEmpty().size
      val marked = p + l + a + e + s + o
      val standing = computeStanding(a, l + morningLateCount + eveningLateCount, lMins + morningLateMins + eveningLateMins, settings)

      StudentAdvancedStats(
        student = student,
        presentCount = p,
        latePrepCount = l,
        latePrepMinutes = lMins,
        absentCount = a,
        excusedCount = e,
        sickCount = s,
        leaveCount = o,
        totalMarkedPeriods = marked,
        morningLateDepartures = morningLateCount,
        morningLateMinutes = morningLateMins,
        eveningLateDepartures = eveningLateCount,
        eveningLateMinutes = eveningLateMins,
        disruptionCount = disCount,
        standing = standing,
      )
    }
  }

  fun calculateWeeklyMonthlyComparison(
    anchorDate: String,
    activeStudentIds: Set<Long>,
    attendance: List<AttendanceEntity>,
    departures: List<com.example.data.DepartureRecordEntity>,
    disruptions: List<com.example.data.DisruptionRecordEntity>,
  ): WeeklyMonthlyComparison {
    val thisWeekRange = DateUtils.rangeFor(ReportRange.WEEKLY, anchorDate)
    val lastWeekAnchor = DateUtils.addDays(thisWeekRange.first, -1)
    val lastWeekRange = DateUtils.rangeFor(ReportRange.WEEKLY, lastWeekAnchor)

    val thisMonthRange = DateUtils.rangeFor(ReportRange.MONTHLY, anchorDate)
    val lastMonthAnchor = DateUtils.addDays(thisMonthRange.first, -1)
    val lastMonthRange = DateUtils.rangeFor(ReportRange.MONTHLY, lastMonthAnchor)

    fun snapshot(label: String, range: Pair<String, String>): PeriodComparisonSnapshot {
      val (s, e) = range
      val att = attendance.filter { it.studentId in activeStudentIds && it.date in s..e }
      val dep = departures.filter { it.studentId in activeStudentIds && it.date in s..e }
      val dis = disruptions.filter { it.studentId in activeStudentIds && it.date in s..e }
      var p = 0; var l = 0; var a = 0; var marked = 0; var prepLateMins = 0
      for (r in att) {
        val st = AttendanceStatus.fromCode(r.status)
        if (st == AttendanceStatus.UNMARKED) continue
        marked++
        when (st) {
          AttendanceStatus.PRESENT -> p++
          AttendanceStatus.LATE -> { l++; prepLateMins += r.lateMinutes.coerceAtLeast(0) }
          AttendanceStatus.ABSENT -> a++
          else -> Unit
        }
      }
      val depLateCount = dep.count { it.lateMinutes > 0 }
      val depLateMins = dep.sumOf { it.lateMinutes.coerceAtLeast(0) }
      return PeriodComparisonSnapshot(
        label = label,
        startDate = s,
        endDate = e,
        attendancePercent = attendancePercentage(p, l, marked),
        absences = a,
        latePrepCount = l,
        lateDepartures = depLateCount,
        totalLateMinutes = prepLateMins + depLateMins,
        disruptions = dis.size,
      )
    }

    return WeeklyMonthlyComparison(
      thisWeek = snapshot("This Week", thisWeekRange),
      lastWeek = snapshot("Last Week", lastWeekRange),
      thisMonth = snapshot("This Month", thisMonthRange),
      lastMonth = snapshot("Last Month", lastMonthRange),
    )
  }
}

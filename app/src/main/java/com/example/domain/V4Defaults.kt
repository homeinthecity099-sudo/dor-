package com.example.domain

import com.example.data.AdminNotificationEntity
import com.example.data.AlertRuleEntity
import com.example.data.AttendanceEntity
import com.example.data.BehaviorCategoryEntity
import com.example.data.BehaviorRecordEntity
import com.example.data.CachedAssignmentEntity
import com.example.data.CachedProfileEntity
import com.example.data.DepartureRecordEntity
import com.example.data.DisruptionRecordEntity
import com.example.data.StudentEntity
import com.example.data.SyncStates

object V4Defaults {

  /**
   * 6 negative + 6 positive seeded behavior categories with Tajik labels.
   * Admins can add, rename, or disable categories without altering historical records
   * because BehaviorRecordEntity stores a categoryLabel snapshot.
   */
  fun defaultBehaviorCategories(): List<BehaviorCategoryEntity> = listOf(
    // Negative (6)
    BehaviorCategoryEntity(
      id = "neg_disrespect",
      code = "DISRESPECT",
      nameEn = "Disrespect to staff or peers",
      nameTj = "Беэҳтиромӣ нисбат ба мураббӣ ё ҳамсинфон",
      classification = BehaviorClassification.NEGATIVE.code,
      sortOrder = 1,
      syncState = SyncStates.SYNCED,
    ),
    BehaviorCategoryEntity(
      id = "neg_fighting",
      code = "FIGHTING",
      nameEn = "Fighting / Aggression",
      nameTj = "Ҷанҷол / Зӯроварӣ",
      classification = BehaviorClassification.NEGATIVE.code,
      sortOrder = 2,
      syncState = SyncStates.SYNCED,
    ),
    BehaviorCategoryEntity(
      id = "neg_property",
      code = "PROPERTY_DAMAGE",
      nameEn = "Property damage",
      nameTj = "Зарар расондан ба амволи хобгоҳ",
      classification = BehaviorClassification.NEGATIVE.code,
      sortOrder = 3,
      syncState = SyncStates.SYNCED,
    ),
    BehaviorCategoryEntity(
      id = "neg_cleanliness",
      code = "ROOM_DISORDER",
      nameEn = "Unclean room / Disorder",
      nameTj = "Бетартибӣ ва риоя накардани тозагии ҳуҷра",
      classification = BehaviorClassification.NEGATIVE.code,
      sortOrder = 4,
      syncState = SyncStates.SYNCED,
    ),
    BehaviorCategoryEntity(
      id = "neg_phone_rule",
      code = "PHONE_VIOLATION",
      nameEn = "Unauthorized phone / device use",
      nameTj = "Истифодаи беиҷозати телефон дар вақти номувофиқ",
      classification = BehaviorClassification.NEGATIVE.code,
      sortOrder = 5,
      syncState = SyncStates.SYNCED,
    ),
    BehaviorCategoryEntity(
      id = "neg_dorm_rules",
      code = "RULE_VIOLATION",
      nameEn = "Dormitory rule violation",
      nameTj = "Вайрон кардани қоидаҳои дохилии хобгоҳ",
      classification = BehaviorClassification.NEGATIVE.code,
      sortOrder = 6,
      syncState = SyncStates.SYNCED,
    ),
    // Positive (6)
    BehaviorCategoryEntity(
      id = "pos_helpful",
      code = "HELPFULNESS",
      nameEn = "Helping peers or staff",
      nameTj = "Кӯмак ба ҳамсинфон ё мураббиён",
      classification = BehaviorClassification.POSITIVE.code,
      sortOrder = 1,
      syncState = SyncStates.SYNCED,
    ),
    BehaviorCategoryEntity(
      id = "pos_cleanliness",
      code = "EXEMPLARY_CLEANLINESS",
      nameEn = "Exemplary room cleanliness",
      nameTj = "Тозагии намунавии ҳуҷра",
      classification = BehaviorClassification.POSITIVE.code,
      sortOrder = 2,
      syncState = SyncStates.SYNCED,
    ),
    BehaviorCategoryEntity(
      id = "pos_study_focus",
      code = "STUDY_DEDICATION",
      nameEn = "Focused study preparation",
      nameTj = "Масъулиятшиносӣ дар дарстайёркунӣ",
      classification = BehaviorClassification.POSITIVE.code,
      sortOrder = 3,
      syncState = SyncStates.SYNCED,
    ),
    BehaviorCategoryEntity(
      id = "pos_leadership",
      code = "LEADERSHIP",
      nameEn = "Positive leadership / Responsibility",
      nameTj = "Пешсафии мусбат ва масъулият",
      classification = BehaviorClassification.POSITIVE.code,
      sortOrder = 4,
      syncState = SyncStates.SYNCED,
    ),
    BehaviorCategoryEntity(
      id = "pos_respect",
      code = "POLITENESS",
      nameEn = "Exemplary politeness & respect",
      nameTj = "Одоб ва эҳтироми намунавӣ",
      classification = BehaviorClassification.POSITIVE.code,
      sortOrder = 5,
      syncState = SyncStates.SYNCED,
    ),
    BehaviorCategoryEntity(
      id = "pos_activity",
      code = "DORM_INITIATIVE",
      nameEn = "Active dormitory contribution",
      nameTj = "Иштироки фаъолона дар корҳои хобгоҳ",
      classification = BehaviorClassification.POSITIVE.code,
      sortOrder = 6,
      syncState = SyncStates.SYNCED,
    ),
  )

  /**
   * 5 default configurable alert rules for automatic admin notifications.
   */
  fun defaultAlertRules(): List<AlertRuleEntity> = listOf(
    AlertRuleEntity(
      id = "rule_late_count_weekly",
      category = AlertCategory.LATE_DEPARTURE_COUNT.code,
      title = "Late Departures (Weekly Count)",
      threshold = 3,
      period = AlertPeriod.WEEKLY.code,
      isEnabled = true,
      syncState = SyncStates.SYNCED,
    ),
    AlertRuleEntity(
      id = "rule_late_min_weekly",
      category = AlertCategory.LATE_DEPARTURE_MINUTES.code,
      title = "Total Late Minutes (Weekly)",
      threshold = 30,
      period = AlertPeriod.WEEKLY.code,
      isEnabled = true,
      syncState = SyncStates.SYNCED,
    ),
    AlertRuleEntity(
      id = "rule_disruption_weekly",
      category = AlertCategory.DISRUPTION_COUNT.code,
      title = "Study Disruptions X (Weekly)",
      threshold = 5,
      period = AlertPeriod.WEEKLY.code,
      isEnabled = true,
      syncState = SyncStates.SYNCED,
    ),
    AlertRuleEntity(
      id = "rule_absence_weekly",
      category = AlertCategory.ABSENCE_COUNT.code,
      title = "Unexcused Absences (Weekly)",
      threshold = 3,
      period = AlertPeriod.WEEKLY.code,
      isEnabled = true,
      syncState = SyncStates.SYNCED,
    ),
    AlertRuleEntity(
      id = "rule_neg_behavior_weekly",
      category = AlertCategory.NEGATIVE_BEHAVIOR_COUNT.code,
      title = "Negative Behavior Incidents (Weekly)",
      threshold = 3,
      period = AlertPeriod.WEEKLY.code,
      isEnabled = true,
      syncState = SyncStates.SYNCED,
    ),
  )
}

object AlertEvaluator {

  fun periodBounds(period: AlertPeriod, anchorDate: String): Triple<String, String, String> {
    return when (period) {
      AlertPeriod.DAILY -> Triple(anchorDate, anchorDate, "D:$anchorDate")
      AlertPeriod.WEEKLY -> {
        val start = DateUtils.startOfWeek(anchorDate)
        val end = DateUtils.addDays(start, 6)
        Triple(start, end, "W:$start")
      }
      AlertPeriod.MONTHLY -> {
        val start = DateUtils.startOfMonth(anchorDate)
        val end = DateUtils.endOfMonth(anchorDate)
        Triple(start, end, "M:${DateUtils.monthKey(anchorDate)}")
      }
    }
  }

  private fun periodPhraseTj(period: AlertPeriod): String = when (period) {
    AlertPeriod.DAILY -> "имрӯз"
    AlertPeriod.WEEKLY -> "дар ҳафтаи ҷорӣ"
    AlertPeriod.MONTHLY -> "дар моҳи ҷорӣ"
  }

  /**
   * Generates deduplicated alert notifications in Tajik for enabled rules.
   * Does NOT include parent phone numbers or sensitive PII.
   * Dedupe key: "$ruleId|$studentId|$periodKey".
   */
  fun evaluateAlerts(
    anchorDate: String,
    rules: List<AlertRuleEntity>,
    students: List<StudentEntity>,
    attendance: List<AttendanceEntity>,
    departures: List<DepartureRecordEntity>,
    disruptions: List<DisruptionRecordEntity>,
    behaviors: List<BehaviorRecordEntity>,
  ): List<AdminNotificationEntity> {
    val activeStudents = students.filter { !it.isArchived }
    val notifications = mutableListOf<AdminNotificationEntity>()

    for (rule in rules.filter { it.isEnabled && it.threshold > 0 }) {
      val period = AlertPeriod.fromCode(rule.period)
      val category = AlertCategory.fromCode(rule.category)
      val (startDate, endDate, periodKey) = periodBounds(period, anchorDate)
      val phrase = periodPhraseTj(period)

      for (student in activeStudents) {
        val count = when (category) {
          AlertCategory.LATE_DEPARTURE_COUNT -> departures.count {
            it.studentId == student.id && it.date in startDate..endDate && it.lateMinutes > 0
          }
          AlertCategory.LATE_DEPARTURE_MINUTES -> departures
            .filter { it.studentId == student.id && it.date in startDate..endDate && it.lateMinutes > 0 }
            .sumOf { it.lateMinutes }
          AlertCategory.DISRUPTION_COUNT -> disruptions.count {
            it.studentId == student.id && it.date in startDate..endDate
          }
          AlertCategory.ABSENCE_COUNT -> attendance.count {
            it.studentId == student.id && it.date in startDate..endDate &&
              AttendanceStatus.fromCode(it.status) == AttendanceStatus.ABSENT
          }
          AlertCategory.NEGATIVE_BEHAVIOR_COUNT -> behaviors.count {
            it.studentId == student.id && it.date in startDate..endDate &&
              !it.isVoided && it.classification == BehaviorClassification.NEGATIVE.code
          }
        }

        if (count >= rule.threshold) {
          val message = when (category) {
            AlertCategory.LATE_DEPARTURE_COUNT ->
              "Хонанда ${student.fullName} $phrase $count маротиба дер мондааст."
            AlertCategory.LATE_DEPARTURE_MINUTES ->
              "Хонанда ${student.fullName} $phrase ҳамагӣ $count дақиқа дер мондааст."
            AlertCategory.DISRUPTION_COUNT ->
              "Хонанда ${student.fullName} $phrase $count маротиба ба дарстайёркунӣ халал расондааст (X)."
            AlertCategory.ABSENCE_COUNT ->
              "Хонанда ${student.fullName} $phrase $count маротиба ғоиб шудааст."
            AlertCategory.NEGATIVE_BEHAVIOR_COUNT ->
              "Барои хонанда ${student.fullName} $phrase $count ҳодисаи рафтори манфӣ сабт шудааст."
          }

          val dedupeKey = "${rule.id}|${student.id}|$periodKey"
          notifications.add(
            AdminNotificationEntity(
              dedupeKey = dedupeKey,
              ruleId = rule.id,
              studentId = student.id,
              studentName = student.fullName,
              gradeClass = student.gradeClass,
              room = student.room,
              category = category.code,
              incidentCount = count,
              periodKey = periodKey,
              message = message,
              createdAt = System.currentTimeMillis(),
              isRead = false,
              syncState = SyncStates.PENDING,
            )
          )
        }
      }
    }
    return notifications
  }
}

object EducatorActivityCalculator {

  /**
   * Computes per-educator activity for a specific date and shift.
   * Never marks offline educators as inactive — if no sync/attendance data exists yet
   * and no assigned students were marked, clearly reports NO_DATA or NOT_STARTED.
   */
  fun compute(
    date: String,
    shift: Int,
    profiles: List<CachedProfileEntity>,
    assignments: List<CachedAssignmentEntity>,
    students: List<StudentEntity>,
    attendance: List<AttendanceEntity>,
    nowMillis: Long = System.currentTimeMillis(),
  ): List<EducatorActivityRow> {
    val activeStudents = students.filter { !it.isArchived }
    val dayShiftAttendance = attendance.filter { it.date == date && it.shift == shift }
    val markedStudentIds = dayShiftAttendance
      .filter { AttendanceStatus.fromCode(it.status) != AttendanceStatus.UNMARKED }
      .map { it.studentId }
      .toSet()

    val teachers = profiles.filter {
      it.role.equals("teacher", ignoreCase = true) || it.role.equals("admin", ignoreCase = true)
    }

    return teachers.map { profile ->
      val teacherAssignments = assignments.filter { it.teacherId == profile.id }
      val classes = teacherAssignments.map { it.gradeClass.trim() }.filter { it.isNotEmpty() }.distinct()
      val groups = teacherAssignments.map { it.groupName.trim() }.filter { it.isNotEmpty() }.distinct()
      val rooms = teacherAssignments.map { it.room.trim() }.filter { it.isNotEmpty() }.distinct()
      val explicitStudentRemoteIds = teacherAssignments.mapNotNull { it.studentRemoteId?.trim() }.filter { it.isNotEmpty() }.toSet()

      val assignedStudents = if (teacherAssignments.isEmpty()) {
        emptyList()
      } else {
        activeStudents.filter { student ->
          (student.remoteId != null && student.remoteId in explicitStudentRemoteIds) ||
            (classes.isNotEmpty() && student.gradeClass.trim().lowercase() in classes.map { it.lowercase() }) ||
            (groups.isNotEmpty() && student.groupName.trim().lowercase() in groups.map { it.lowercase() }) ||
            (rooms.isNotEmpty() && student.room.trim().lowercase() in rooms.map { it.lowercase() })
        }.distinctBy { it.id }
      }

      val unmarked = assignedStudents.filter { it.id !in markedStudentIds }
      val markedCount = assignedStudents.size - unmarked.size

      val educatorRecords = dayShiftAttendance.filter {
        it.recordedById == profile.id || it.recordedByName.equals(profile.fullName, ignoreCase = true)
      }
      val lastRecordSync = educatorRecords.maxOfOrNull { maxOf(it.serverSyncedAt, it.updatedAt) } ?: 0L
      val lastSyncAt = maxOf(lastRecordSync, profile.updatedAt)
      val completionTimeAt = if (assignedStudents.isNotEmpty() && unmarked.isEmpty()) {
        dayShiftAttendance
          .filter { it.studentId in assignedStudents.map { s -> s.id }.toSet() }
          .maxOfOrNull { it.updatedAt } ?: 0L
      } else 0L

      val hasFreshData = lastRecordSync > 0L || (nowMillis - lastSyncAt) < 7L * 24L * 60L * 60L * 1000L

      val status = when {
        assignedStudents.isEmpty() -> EducatorStatus.NO_DATA
        markedCount == assignedStudents.size -> EducatorStatus.COMPLETED
        markedCount > 0 -> EducatorStatus.IN_PROGRESS
        !hasFreshData -> EducatorStatus.NO_DATA
        else -> EducatorStatus.NOT_STARTED
      }

      EducatorActivityRow(
        educatorId = profile.id,
        fullName = profile.fullName.ifBlank { profile.email },
        email = profile.email,
        shift = shift,
        assignedClasses = classes.joinToString(", "),
        assignedGroups = groups.joinToString(", "),
        assignedRooms = rooms.joinToString(", "),
        assignedStudents = assignedStudents,
        markedCount = markedCount,
        unmarkedStudents = unmarked,
        lastSyncAt = lastSyncAt,
        completionTimeAt = completionTimeAt,
        status = status,
      )
    }.sortedWith(
      compareBy<EducatorActivityRow>(
        {
          when (it.status) {
            EducatorStatus.NOT_STARTED -> 0
            EducatorStatus.IN_PROGRESS -> 1
            EducatorStatus.NO_DATA -> 2
            EducatorStatus.COMPLETED -> 3
          }
        },
        { it.fullName.lowercase() },
      )
    )
  }
}

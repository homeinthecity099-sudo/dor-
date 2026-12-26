package com.example.domain

import com.example.data.DepartureScheduleEntity
import com.example.data.SyncStates
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale

object DepartureScheduleCalculator {
  private val timeRegex = Regex("^([01][0-9]|2[0-3]):[0-5][0-9]$")

  fun isValidTime(time: String): Boolean = timeRegex.matches(time.trim())

  fun parseTimeToMinutes(time: String): Int {
    val clean = time.trim()
    require(isValidTime(clean)) { "Invalid time format (expected HH:mm): $time" }
    val parts = clean.split(':')
    return (parts[0].toInt() * 60) + parts[1].toInt()
  }

  /**
   * Computes late minutes strictly as max(0, actual - scheduled).
   * Example: scheduled 07:10, actual 07:23 -> 13; scheduled 07:10, actual 07:05 -> 0.
   */
  fun computeLateMinutes(scheduledTime: String, actualTime: String): Int {
    val scheduled = parseTimeToMinutes(scheduledTime)
    val actual = parseTimeToMinutes(actualTime)
    return (actual - scheduled).coerceAtLeast(0)
  }

  /**
   * Returns ISO day of week (1=Monday .. 7=Sunday) using java.util.Calendar for API 24+ compatibility.
   */
  fun dayOfWeekFromIsoDate(isoDate: String): Int {
    val sdf = SimpleDateFormat("yyyy-MM-dd", Locale.US).apply {
      isLenient = false
      timeZone = DateUtils.DUSHANBE_TZ
    }
    val date = sdf.parse(isoDate.trim()) ?: return Calendar.getInstance(DateUtils.DUSHANBE_TZ).let { calToIsoDay(it) }
    val cal = Calendar.getInstance(DateUtils.DUSHANBE_TZ).apply { time = date }
    return calToIsoDay(cal)
  }

  private fun calToIsoDay(cal: Calendar): Int = when (cal.get(Calendar.DAY_OF_WEEK)) {
    Calendar.MONDAY -> 1
    Calendar.TUESDAY -> 2
    Calendar.WEDNESDAY -> 3
    Calendar.THURSDAY -> 4
    Calendar.FRIDAY -> 5
    Calendar.SATURDAY -> 6
    Calendar.SUNDAY -> 7
    else -> 1
  }

  fun currentHhMm(): String = DateUtils.currentHhMmDushanbe()

  fun currentTimeWithSeconds(): String = DateUtils.currentHhMmSsDushanbe()

  fun dayName(dayOfWeek: Int, language: String = "en"): String {
    val lang = language.lowercase()
    return when (dayOfWeek) {
      1 -> when (lang) { "ru" -> "Понедельник"; "tg" -> "Душанбе"; else -> "Monday" }
      2 -> when (lang) { "ru" -> "Вторник"; "tg" -> "Сешанбе"; else -> "Tuesday" }
      3 -> when (lang) { "ru" -> "Среда"; "tg" -> "Чоршанбе"; else -> "Wednesday" }
      4 -> when (lang) { "ru" -> "Четверг"; "tg" -> "Панҷшанбе"; else -> "Thursday" }
      5 -> when (lang) { "ru" -> "Пятница"; "tg" -> "Ҷумъа"; else -> "Friday" }
      6 -> when (lang) { "ru" -> "Суббота"; "tg" -> "Шанбе"; else -> "Saturday" }
      else -> when (lang) { "ru" -> "Воскресенье"; "tg" -> "Якшанбе"; else -> "Sunday" }
    }
  }

  fun scheduleId(dayOfWeek: Int, session: DepartureSession): String = "${dayOfWeek}_${session.code}"

  fun defaultSchedules(): List<DepartureScheduleEntity> {
    val items = mutableListOf<DepartureScheduleEntity>()
    for (day in 1..7) {
      items.add(
        DepartureScheduleEntity(
          id = scheduleId(day, DepartureSession.MORNING),
          dayOfWeek = day,
          session = DepartureSession.MORNING.code,
          scheduledTime = "07:00",
          updatedByName = "Default",
          syncState = SyncStates.SYNCED,
        )
      )
      items.add(
        DepartureScheduleEntity(
          id = scheduleId(day, DepartureSession.EVENING),
          dayOfWeek = day,
          session = DepartureSession.EVENING.code,
          scheduledTime = "21:00",
          updatedByName = "Default",
          syncState = SyncStates.SYNCED,
        )
      )
    }
    return items
  }

  fun findSchedule(
    schedules: List<DepartureScheduleEntity>,
    isoDate: String,
    session: DepartureSession,
  ): DepartureScheduleEntity? {
    val dow = dayOfWeekFromIsoDate(isoDate)
    return schedules.firstOrNull { it.dayOfWeek == dow && it.session == session.code }
  }

  fun isSessionEnabled(
    schedules: List<DepartureScheduleEntity>,
    isoDate: String,
    session: DepartureSession,
  ): Boolean {
    return findSchedule(schedules, isoDate, session)?.isEnabled ?: true
  }

  fun findScheduledTime(
    schedules: List<DepartureScheduleEntity>,
    isoDate: String,
    session: DepartureSession,
  ): String {
    return findSchedule(schedules, isoDate, session)?.scheduledTime
      ?: if (session == DepartureSession.MORNING) "07:00" else "21:00"
  }
}

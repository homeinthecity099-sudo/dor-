package com.example.domain

import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

object DateUtils {
  private const val DATE_PATTERN = "yyyy-MM-dd"

  fun today(): String = formatDate(Date())

  fun formatDate(date: Date): String {
    return SimpleDateFormat(DATE_PATTERN, Locale.US).format(date)
  }

  fun parseDate(dateStr: String): Date? {
    return try {
      val sdf = SimpleDateFormat(DATE_PATTERN, Locale.US)
      sdf.isLenient = false
      sdf.parse(dateStr.trim())
    } catch (_: Exception) {
      null
    }
  }

  fun isValidDate(dateStr: String): Boolean = parseDate(dateStr) != null

  fun formatDisplayTime(timestampMillis: Long): String {
    if (timestampMillis <= 0L) return "—"
    return SimpleDateFormat("HH:mm:ss", Locale.US).format(Date(timestampMillis))
  }

  fun formatDisplayDateTime(timestampMillis: Long): String {
    if (timestampMillis <= 0L) return "—"
    return SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(Date(timestampMillis))
  }

  fun formatTimestampForFile(timestampMillis: Long = System.currentTimeMillis()): String {
    return SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date(timestampMillis))
  }

  fun formatShortDate(dateStr: String): String {
    val parsed = parseDate(dateStr) ?: return dateStr
    return SimpleDateFormat("dd MMM", Locale.US).format(parsed)
  }

  fun formatMonthYear(year: Int, monthZeroBased: Int): String {
    val cal = Calendar.getInstance()
    cal.set(year, monthZeroBased, 1)
    return SimpleDateFormat("MMMM yyyy", Locale.US).format(cal.time)
  }

  fun monthKey(dateStr: String): String {
    return if (dateStr.length >= 7) dateStr.substring(0, 7) else dateStr
  }

  fun addDays(dateStr: String, days: Int): String {
    val cal = Calendar.getInstance()
    cal.time = parseDate(dateStr) ?: Date()
    cal.add(Calendar.DAY_OF_YEAR, days)
    return formatDate(cal.time)
  }

  fun startOfWeek(dateStr: String): String {
    val cal = Calendar.getInstance()
    cal.firstDayOfWeek = Calendar.MONDAY
    cal.time = parseDate(dateStr) ?: Date()
    val dow = cal.get(Calendar.DAY_OF_WEEK)
    val diff = if (dow == Calendar.SUNDAY) -6 else Calendar.MONDAY - dow
    cal.add(Calendar.DAY_OF_YEAR, diff)
    return formatDate(cal.time)
  }

  fun startOfMonth(dateStr: String): String {
    return if (dateStr.length >= 7) "${dateStr.substring(0, 7)}-01" else today().substring(0, 7) + "-01"
  }

  fun endOfMonth(dateStr: String): String {
    val parsed = parseDate(startOfMonth(dateStr)) ?: Date()
    val cal = Calendar.getInstance()
    cal.time = parsed
    cal.set(Calendar.DAY_OF_MONTH, cal.getActualMaximum(Calendar.DAY_OF_MONTH))
    return formatDate(cal.time)
  }

  fun startOfYear(dateStr: String): String {
    val year = if (dateStr.length >= 4) dateStr.substring(0, 4) else today().substring(0, 4)
    return "$year-01-01"
  }

  fun endOfYear(dateStr: String): String {
    val year = if (dateStr.length >= 4) dateStr.substring(0, 4) else today().substring(0, 4)
    return "$year-12-31"
  }

  fun rangeFor(range: ReportRange, anchorDate: String): Pair<String, String> = when (range) {
    ReportRange.DAILY -> anchorDate to anchorDate
    ReportRange.WEEKLY -> {
      val s = startOfWeek(anchorDate)
      s to addDays(s, 6)
    }
    ReportRange.MONTHLY -> startOfMonth(anchorDate) to endOfMonth(anchorDate)
    ReportRange.YEARLY -> startOfYear(anchorDate) to endOfYear(anchorDate)
  }

  fun daysInMonth(year: Int, monthZeroBased: Int): List<String> {
    val cal = Calendar.getInstance()
    cal.set(year, monthZeroBased, 1)
    val max = cal.getActualMaximum(Calendar.DAY_OF_MONTH)
    return (1..max).map { day ->
      cal.set(Calendar.DAY_OF_MONTH, day)
      formatDate(cal.time)
    }
  }

  fun firstDayOffsetMonday(year: Int, monthZeroBased: Int): Int {
    val cal = Calendar.getInstance()
    cal.set(year, monthZeroBased, 1)
    val dow = cal.get(Calendar.DAY_OF_WEEK)
    return when (dow) {
      Calendar.MONDAY -> 0
      Calendar.TUESDAY -> 1
      Calendar.WEDNESDAY -> 2
      Calendar.THURSDAY -> 3
      Calendar.FRIDAY -> 4
      Calendar.SATURDAY -> 5
      Calendar.SUNDAY -> 6
      else -> 0
    }
  }

  fun normalizeToIsoDate(raw: String): String? {
    val trimmed = raw.trim()
    if (trimmed.isEmpty()) return null
    if (isValidDate(trimmed)) return trimmed
    val patterns = listOf("dd.MM.yyyy", "dd/MM/yyyy", "MM/dd/yyyy", "yyyy/MM/dd", "dd-MM-yyyy")
    for (pattern in patterns) {
      try {
        val sdf = SimpleDateFormat(pattern, Locale.US)
        sdf.isLenient = false
        val date = sdf.parse(trimmed)
        if (date != null) return formatDate(date)
      } catch (_: Exception) {
        // continue
      }
    }
    return null
  }
}

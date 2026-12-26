package com.example.ui.theme

import androidx.compose.ui.graphics.Color

// Brand: Dark Teal primary + crisp light-gray spreadsheet canvas
val TealPrimary = Color(0xFF0F5C5C)
val TealPrimaryDark = Color(0xFF0A4242)
val TealContainerLight = Color(0xFFD6ECEC)
val TealOnContainerLight = Color(0xFF083838)

val TealAccentDark = Color(0xFF56C2C2)
val TealContainerDark = Color(0xFF164042)
val TealOnContainerDark = Color(0xFFCBEFEF)

val LightBackground = Color(0xFFF2F5F6)
val LightSurface = Color(0xFFFFFFFF)
val LightSurfaceVariant = Color(0xFFE7ECEE)
val LightBorder = Color(0xFFD3DCE0)
val LightOnSurface = Color(0xFF111C21)
val LightOnSurfaceVariant = Color(0xFF4D6068)

val DarkBackground = Color(0xFF0E1518)
val DarkSurface = Color(0xFF162024)
val DarkSurfaceVariant = Color(0xFF202E34)
val DarkBorder = Color(0xFF2E4047)
val DarkOnSurface = Color(0xFFE7EFF2)
val DarkOnSurfaceVariant = Color(0xFF9EB1B9)

data class StatusPalette(
  val bg: Color,
  val fg: Color,
  val border: Color,
)

object AttendanceColors {
  fun present(dark: Boolean) = if (dark) {
    StatusPalette(Color(0xFF123622), Color(0xFF6EE7A8), Color(0xFF1E5938))
  } else {
    StatusPalette(Color(0xFFDCFCE7), Color(0xFF166534), Color(0xFF86EFAC))
  }

  fun late(dark: Boolean) = if (dark) {
    StatusPalette(Color(0xFF42230E), Color(0xFFFDBA74), Color(0xFF7C3F14))
  } else {
    StatusPalette(Color(0xFFFFEDD5), Color(0xFF9A3412), Color(0xFFFDBA74))
  }

  fun absent(dark: Boolean) = if (dark) {
    StatusPalette(Color(0xFF471619), Color(0xFFFCA5A5), Color(0xFF7F2328))
  } else {
    StatusPalette(Color(0xFFFEE2E2), Color(0xFF991B1B), Color(0xFFFCA5A5))
  }

  fun excused(dark: Boolean) = if (dark) {
    StatusPalette(Color(0xFF132A4A), Color(0xFF93C5FD), Color(0xFF1E4478))
  } else {
    StatusPalette(Color(0xFFDBEAFE), Color(0xFF1E40AF), Color(0xFF93C5FD))
  }

  fun sick(dark: Boolean) = if (dark) {
    StatusPalette(Color(0xFF26303B), Color(0xFFCBD5E1), Color(0xFF435161))
  } else {
    StatusPalette(Color(0xFFE2E8F0), Color(0xFF334155), Color(0xFFCBD5E1))
  }

  fun leave(dark: Boolean) = if (dark) {
    StatusPalette(Color(0xFF301B47), Color(0xFFD8B4FE), Color(0xFF56327C))
  } else {
    StatusPalette(Color(0xFFF3E8FF), Color(0xFF6B21A8), Color(0xFFD8B4FE))
  }

  fun unmarked(dark: Boolean) = if (dark) {
    StatusPalette(Color(0xFF162024), Color(0xFF647882), Color(0xFF2E4047))
  } else {
    StatusPalette(Color(0xFFFFFFFF), Color(0xFF64748B), Color(0xFFCBD5E1))
  }
}

object DormColors {
  val totalBlue = Color(0xFF1D4ED8)
  val totalBlueBgLight = Color(0xFFDBEAFE)
  val totalBlueBgDark = Color(0xFF172554)

  val positiveGreen = Color(0xFF15803D)
  val positiveGreenBgLight = Color(0xFFDCFCE7)
  val positiveGreenBgDark = Color(0xFF14532D)

  val negativeRed = Color(0xFFB91C1C)
  val negativeRedBgLight = Color(0xFFFEE2E2)
  val negativeRedBgDark = Color(0xFF450A0A)

  val leavePurple = Color(0xFF7E22CE)
  val leavePurpleBgLight = Color(0xFFF3E8FF)
  val leavePurpleBgDark = Color(0xFF3B0764)

  val lateYellowFg = Color(0xFF854D0E)
  val lateYellowBgLight = Color(0xFFFEF9C3)
  val lateYellowBgDark = Color(0xFF422006)
  val lateYellowBorder = Color(0xFFEAB308)

  val lateOrangeFg = Color(0xFF9A3412)
  val lateOrangeBgLight = Color(0xFFFFEDD5)
  val lateOrangeBgDark = Color(0xFF431407)
  val lateOrangeBorder = Color(0xFFF97316)

  val lateRedFg = Color(0xFF991B1B)
  val lateRedBgLight = Color(0xFFFEE2E2)
  val lateRedBgDark = Color(0xFF450A0A)
  val lateRedBorder = Color(0xFFEF4444)

  val neutralGray = Color(0xFF475569)
  val neutralGrayBgLight = Color(0xFFF1F5F9)
  val neutralGrayBgDark = Color(0xFF1E293B)

  fun lateSeverityPalette(minutes: Int, dark: Boolean): StatusPalette = when {
    minutes <= 0 -> AttendanceColors.present(dark)
    minutes <= 5 -> if (dark) {
      StatusPalette(lateYellowBgDark, Color(0xFFFDE047), lateYellowBorder)
    } else {
      StatusPalette(lateYellowBgLight, lateYellowFg, lateYellowBorder)
    }
    minutes <= 15 -> if (dark) {
      StatusPalette(lateOrangeBgDark, Color(0xFFFDBA74), lateOrangeBorder)
    } else {
      StatusPalette(lateOrangeBgLight, lateOrangeFg, lateOrangeBorder)
    }
    else -> if (dark) {
      StatusPalette(lateRedBgDark, Color(0xFFFCA5A5), lateRedBorder)
    } else {
      StatusPalette(lateRedBgLight, lateRedFg, lateRedBorder)
    }
  }
}


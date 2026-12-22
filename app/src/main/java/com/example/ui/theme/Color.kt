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

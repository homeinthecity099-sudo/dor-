package com.example.data

data class DatabaseHealth(
  val isSaving: Boolean = false,
  val lastSavedAt: Long = 0L,
  val saveError: String? = null,
  val dbPath: String = "",
  val dbSizeBytes: Long = 0L,
)

package com.example.data

data class DatabaseHealth(
  val isSaving: Boolean = false,
  val lastSavedAt: Long = 0L,
  val saveError: String? = null,
  val dbPath: String = "",
  val dbSizeBytes: Long = 0L,
  val isSyncing: Boolean = false,
  val isOnline: Boolean = false,
  val pendingSyncCount: Int = 0,
  val lastSyncedAt: Long = 0L,
  val syncError: String? = null,
)

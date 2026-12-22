package com.example.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

@Database(
  entities = [
    StudentEntity::class,
    AttendanceEntity::class,
    SessionDateEntity::class,
    SettingsEntity::class,
    BackupLogEntity::class,
    AuditLogEntity::class,
  ],
  version = 1,
  exportSchema = false,
)
abstract class AppDatabase : RoomDatabase() {
  abstract fun studentDao(): StudentDao
  abstract fun attendanceDao(): AttendanceDao
  abstract fun sessionDateDao(): SessionDateDao
  abstract fun settingsDao(): SettingsDao
  abstract fun backupLogDao(): BackupLogDao
  abstract fun auditLogDao(): AuditLogDao

  companion object {
    const val DB_NAME = "study_prep_attendance.db"

    @Volatile private var instance: AppDatabase? = null

    fun getInstance(context: Context): AppDatabase {
      return instance ?: synchronized(this) {
        instance ?: Room.databaseBuilder(
          context.applicationContext,
          AppDatabase::class.java,
          DB_NAME,
        )
          // Never allow destructive fallback — existing attendance records must never be wiped!
          .setJournalMode(JournalMode.WRITE_AHEAD_LOGGING)
          .build()
          .also { instance = it }
      }
    }

    fun getDatabasePath(context: Context): String {
      return context.applicationContext.getDatabasePath(DB_NAME).absolutePath
    }
  }
}

package com.example.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface StudentDao {
  @Query("SELECT * FROM students ORDER BY isArchived ASC, gradeClass ASC, room ASC, fullName ASC")
  fun observeAll(): Flow<List<StudentEntity>>

  @Query("SELECT * FROM students ORDER BY id ASC")
  suspend fun getAllOnce(): List<StudentEntity>

  @Query("SELECT * FROM students WHERE syncState != 'SYNCED' ORDER BY updatedAt ASC")
  suspend fun getPendingSync(): List<StudentEntity>

  @Query("SELECT * FROM students WHERE id = :id LIMIT 1")
  suspend fun getById(id: Long): StudentEntity?

  @Query("SELECT * FROM students WHERE remoteId = :remoteId LIMIT 1")
  suspend fun getByRemoteId(remoteId: String): StudentEntity?

  @Query("SELECT * FROM students WHERE LOWER(TRIM(studentCode)) = LOWER(TRIM(:code)) LIMIT 1")
  suspend fun getByCode(code: String): StudentEntity?

  @Query(
    "SELECT * FROM students WHERE LOWER(TRIM(fullName)) = LOWER(TRIM(:name)) " +
      "AND LOWER(TRIM(gradeClass)) = LOWER(TRIM(:gradeClass)) " +
      "AND LOWER(TRIM(room)) = LOWER(TRIM(:room)) LIMIT 1"
  )
  suspend fun getByIdentity(name: String, gradeClass: String, room: String): StudentEntity?

  @Insert(onConflict = OnConflictStrategy.ABORT)
  suspend fun insert(student: StudentEntity): Long

  @Insert(onConflict = OnConflictStrategy.IGNORE)
  suspend fun insertIgnore(student: StudentEntity): Long

  @Update
  suspend fun update(student: StudentEntity)

  @Query("UPDATE students SET remoteId = :remoteId, syncState = :syncState WHERE id = :id")
  suspend fun markSyncResult(id: Long, remoteId: String?, syncState: String)

  @Query("UPDATE students SET isArchived = :archived, updatedAt = :updatedAt, syncState = 'PENDING' WHERE id = :id")
  suspend fun setArchived(id: Long, archived: Boolean, updatedAt: Long)

  @Query("DELETE FROM students WHERE id = :id")
  suspend fun deleteById(id: Long)

  @Query("DELETE FROM students")
  suspend fun deleteAll()
}

@Dao
interface AttendanceDao {
  @Query("SELECT * FROM attendance ORDER BY date DESC, shift ASC, period ASC")
  fun observeAll(): Flow<List<AttendanceEntity>>

  @Query("SELECT * FROM attendance ORDER BY date ASC, shift ASC, period ASC, studentId ASC")
  suspend fun getAllOnce(): List<AttendanceEntity>

  @Query("SELECT * FROM attendance WHERE syncState != 'SYNCED' ORDER BY updatedAt ASC")
  suspend fun getPendingSync(): List<AttendanceEntity>

  @Query("SELECT * FROM attendance WHERE date = :date AND shift = :shift")
  suspend fun getForDateAndShift(date: String, shift: Int): List<AttendanceEntity>

  @Query(
    "SELECT * FROM attendance WHERE studentId = :studentId AND date = :date " +
      "AND shift = :shift AND period = :period LIMIT 1"
  )
  suspend fun getRecord(studentId: Long, date: String, shift: Int, period: Int): AttendanceEntity?

  @Query("SELECT * FROM attendance WHERE date BETWEEN :startDate AND :endDate")
  suspend fun getInRange(startDate: String, endDate: String): List<AttendanceEntity>

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun upsert(record: AttendanceEntity): Long

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun upsertAll(records: List<AttendanceEntity>)

  @Query(
    "UPDATE attendance SET remoteId = :remoteId, syncState = :syncState, " +
      "recordedById = CASE WHEN :recordedById != '' THEN :recordedById ELSE recordedById END, " +
      "recordedByName = CASE WHEN :recordedByName != '' THEN :recordedByName ELSE recordedByName END " +
      "WHERE id = :id"
  )
  suspend fun markSyncResult(
    id: Long,
    remoteId: String?,
    syncState: String,
    recordedById: String,
    recordedByName: String,
  )

  @Query(
    "DELETE FROM attendance WHERE studentId = :studentId AND date = :date " +
      "AND shift = :shift AND period = :period"
  )
  suspend fun deleteRecord(studentId: Long, date: String, shift: Int, period: Int)

  @Query("DELETE FROM attendance WHERE date = :date AND shift = :shift")
  suspend fun deleteForDateAndShift(date: String, shift: Int)

  @Query("DELETE FROM attendance")
  suspend fun deleteAll()
}

@Dao
interface SessionDateDao {
  @Query("SELECT * FROM session_dates ORDER BY date DESC")
  fun observeAll(): Flow<List<SessionDateEntity>>

  @Query("SELECT * FROM session_dates ORDER BY date ASC")
  suspend fun getAllOnce(): List<SessionDateEntity>

  @Insert(onConflict = OnConflictStrategy.IGNORE)
  suspend fun insertIgnore(sessionDate: SessionDateEntity)

  @Query("DELETE FROM session_dates")
  suspend fun deleteAll()
}

@Dao
interface SettingsDao {
  @Query("SELECT * FROM settings WHERE id = 1 LIMIT 1")
  fun observe(): Flow<SettingsEntity?>

  @Query("SELECT * FROM settings WHERE id = 1 LIMIT 1")
  suspend fun getOnce(): SettingsEntity?

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun save(settings: SettingsEntity)
}

@Dao
interface BackupLogDao {
  @Query("SELECT * FROM backup_logs ORDER BY createdAt DESC")
  fun observeAll(): Flow<List<BackupLogEntity>>

  @Query("SELECT * FROM backup_logs ORDER BY createdAt DESC")
  suspend fun getAllOnce(): List<BackupLogEntity>

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun insert(log: BackupLogEntity): Long

  @Query("DELETE FROM backup_logs WHERE id = :id")
  suspend fun deleteById(id: Long)
}

@Dao
interface AuditLogDao {
  @Query("SELECT * FROM audit_logs ORDER BY timestamp DESC LIMIT 500")
  fun observeRecent(): Flow<List<AuditLogEntity>>

  @Query("SELECT * FROM audit_logs ORDER BY timestamp DESC")
  suspend fun getAllOnce(): List<AuditLogEntity>

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun insert(log: AuditLogEntity): Long

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun insertAll(logs: List<AuditLogEntity>)

  @Query("DELETE FROM audit_logs")
  suspend fun deleteAll()
}

@Dao
interface CachedProfileDao {
  @Query("SELECT * FROM cached_profiles ORDER BY role ASC, fullName ASC")
  fun observeAll(): Flow<List<CachedProfileEntity>>

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun upsertAll(profiles: List<CachedProfileEntity>)

  @Query("DELETE FROM cached_profiles")
  suspend fun clearAll()
}

@Dao
interface CachedRoomDao {
  @Query("SELECT * FROM cached_rooms ORDER BY roomNumber ASC")
  fun observeAll(): Flow<List<CachedRoomEntity>>

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun upsertAll(rooms: List<CachedRoomEntity>)

  @Query("DELETE FROM cached_rooms")
  suspend fun clearAll()
}

@Dao
interface CachedAssignmentDao {
  @Query("SELECT * FROM cached_assignments")
  fun observeAll(): Flow<List<CachedAssignmentEntity>>

  @Query("SELECT * FROM cached_assignments WHERE teacherId = :teacherId")
  suspend fun getForTeacher(teacherId: String): List<CachedAssignmentEntity>

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun upsertAll(assignments: List<CachedAssignmentEntity>)

  @Query("DELETE FROM cached_assignments")
  suspend fun clearAll()
}

@Dao
interface PendingDeletionDao {
  @Query("SELECT * FROM pending_deletions ORDER BY clientUpdatedAt ASC")
  suspend fun getAllOnce(): List<PendingDeletionEntity>

  @Query("SELECT COUNT(*) FROM pending_deletions")
  fun observeCount(): Flow<Int>

  @Query(
    "SELECT * FROM pending_deletions WHERE studentId = :studentId AND date = :date " +
      "AND shift = :shift AND period = :period LIMIT 1"
  )
  suspend fun getBySlot(studentId: Long, date: String, shift: Int, period: Int): PendingDeletionEntity?

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun upsert(item: PendingDeletionEntity): Long

  @Query(
    "DELETE FROM pending_deletions WHERE studentId = :studentId AND date = :date " +
      "AND shift = :shift AND period = :period"
  )
  suspend fun deleteBySlot(studentId: Long, date: String, shift: Int, period: Int)

  @Query("DELETE FROM pending_deletions WHERE id = :id")
  suspend fun deleteById(id: Long)
}

@Dao
interface CachedServerAuditDao {
  @Query("SELECT * FROM cached_server_audit ORDER BY eventTime DESC LIMIT 200")
  fun observeRecent(): Flow<List<CachedServerAuditEntity>>

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun upsertAll(logs: List<CachedServerAuditEntity>)

  @Query("DELETE FROM cached_server_audit")
  suspend fun clearAll()
}


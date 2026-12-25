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
      "serverSyncedAt = CASE WHEN :serverSyncedAt > 0 THEN :serverSyncedAt ELSE serverSyncedAt END, " +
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
    serverSyncedAt: Long = 0L,
  )

  @Query(
    "UPDATE attendance SET isFinalized = 1, finalizedAt = :finalizedAt, " +
      "finalizedById = :finalizedById, finalizedByName = :finalizedByName, " +
      "updatedAt = :updatedAt, syncState = 'PENDING' " +
      "WHERE studentId = :studentId AND date = :date AND shift = :shift AND period = :period"
  )
  suspend fun finalizeRecord(
    studentId: Long,
    date: String,
    shift: Int,
    period: Int,
    finalizedAt: Long,
    finalizedById: String,
    finalizedByName: String,
    updatedAt: Long,
  )

  @Query(
    "DELETE FROM attendance WHERE studentId = :studentId AND date = :date " +
      "AND shift = :shift AND period = :period AND isFinalized = 0"
  )
  suspend fun deleteRecord(studentId: Long, date: String, shift: Int, period: Int)

  @Query("DELETE FROM attendance WHERE date = :date AND shift = :shift AND isFinalized = 0")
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

@Dao
interface DepartureScheduleDao {
  @Query("SELECT * FROM departure_schedules ORDER BY dayOfWeek ASC, session ASC")
  fun observeAll(): Flow<List<DepartureScheduleEntity>>

  @Query("SELECT * FROM departure_schedules ORDER BY dayOfWeek ASC, session ASC")
  suspend fun getAllOnce(): List<DepartureScheduleEntity>

  @Query("SELECT * FROM departure_schedules WHERE dayOfWeek = :dayOfWeek AND session = :session LIMIT 1")
  suspend fun getForDayAndSession(dayOfWeek: Int, session: String): DepartureScheduleEntity?

  @Query("SELECT * FROM departure_schedules WHERE syncState != 'SYNCED'")
  suspend fun getPendingSync(): List<DepartureScheduleEntity>

  @Insert(onConflict = OnConflictStrategy.IGNORE)
  suspend fun insertAllIgnore(items: List<DepartureScheduleEntity>)

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun upsert(item: DepartureScheduleEntity)

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun upsertAll(items: List<DepartureScheduleEntity>)

  @Query("UPDATE departure_schedules SET remoteId = :remoteId, syncState = :syncState WHERE id = :id")
  suspend fun markSyncResult(id: String, remoteId: String?, syncState: String)
}

@Dao
interface DepartureRecordDao {
  @Query("SELECT * FROM departure_records ORDER BY date DESC, session ASC, actualTime DESC")
  fun observeAll(): Flow<List<DepartureRecordEntity>>

  @Query("SELECT * FROM departure_records ORDER BY date DESC, session ASC, actualTime DESC")
  suspend fun getAllOnce(): List<DepartureRecordEntity>

  @Query("SELECT * FROM departure_records WHERE syncState != 'SYNCED' ORDER BY updatedAt ASC")
  suspend fun getPendingSync(): List<DepartureRecordEntity>

  @Query("SELECT * FROM departure_records WHERE clientRecordId = :clientRecordId LIMIT 1")
  suspend fun getByClientId(clientRecordId: String): DepartureRecordEntity?

  @Query("SELECT * FROM departure_records WHERE id = :id LIMIT 1")
  suspend fun getById(id: Long): DepartureRecordEntity?

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun upsert(record: DepartureRecordEntity): Long

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun upsertAll(records: List<DepartureRecordEntity>)

  @Query(
    "UPDATE departure_records SET remoteId = :remoteId, syncState = :syncState, " +
      "serverSyncedAt = CASE WHEN :serverSyncedAt > 0 THEN :serverSyncedAt ELSE serverSyncedAt END, " +
      "lateMinutes = CASE WHEN :lateMinutes >= 0 THEN :lateMinutes ELSE lateMinutes END, " +
      "recordedById = CASE WHEN :recordedById != '' THEN :recordedById ELSE recordedById END, " +
      "recordedByName = CASE WHEN :recordedByName != '' THEN :recordedByName ELSE recordedByName END " +
      "WHERE id = :id"
  )
  suspend fun markSyncResult(
    id: Long,
    remoteId: String?,
    syncState: String,
    serverSyncedAt: Long,
    lateMinutes: Int,
    recordedById: String,
    recordedByName: String,
  )

  @Query("UPDATE departure_records SET isFinalized = 1, finalizedAt = :finalizedAt, updatedAt = :updatedAt, syncState = 'PENDING' WHERE id = :id")
  suspend fun finalizeById(id: Long, finalizedAt: Long, updatedAt: Long)

  @Query("DELETE FROM departure_records WHERE id = :id AND isFinalized = 0")
  suspend fun deleteUnfinalizedById(id: Long)
}

@Dao
interface DisruptionRecordDao {
  @Query("SELECT * FROM disruption_records ORDER BY date DESC, shift ASC, period ASC, recordedAtLocal DESC")
  fun observeAll(): Flow<List<DisruptionRecordEntity>>

  @Query("SELECT * FROM disruption_records ORDER BY date DESC, shift ASC, period ASC, recordedAtLocal DESC")
  suspend fun getAllOnce(): List<DisruptionRecordEntity>

  @Query("SELECT * FROM disruption_records WHERE syncState != 'SYNCED' ORDER BY updatedAt ASC")
  suspend fun getPendingSync(): List<DisruptionRecordEntity>

  @Query("SELECT * FROM disruption_records WHERE clientRecordId = :clientRecordId LIMIT 1")
  suspend fun getByClientId(clientRecordId: String): DisruptionRecordEntity?

  @Query("SELECT * FROM disruption_records WHERE id = :id LIMIT 1")
  suspend fun getById(id: Long): DisruptionRecordEntity?

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun upsert(record: DisruptionRecordEntity): Long

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun upsertAll(records: List<DisruptionRecordEntity>)

  @Query(
    "UPDATE disruption_records SET remoteId = :remoteId, syncState = :syncState, " +
      "serverSyncedAt = CASE WHEN :serverSyncedAt > 0 THEN :serverSyncedAt ELSE serverSyncedAt END, " +
      "recordedById = CASE WHEN :recordedById != '' THEN :recordedById ELSE recordedById END, " +
      "recordedByName = CASE WHEN :recordedByName != '' THEN :recordedByName ELSE recordedByName END " +
      "WHERE id = :id"
  )
  suspend fun markSyncResult(
    id: Long,
    remoteId: String?,
    syncState: String,
    serverSyncedAt: Long,
    recordedById: String,
    recordedByName: String,
  )

  @Query("UPDATE disruption_records SET isFinalized = 1, finalizedAt = :finalizedAt, updatedAt = :updatedAt, syncState = 'PENDING' WHERE id = :id")
  suspend fun finalizeById(id: Long, finalizedAt: Long, updatedAt: Long)

  @Query("DELETE FROM disruption_records WHERE id = :id AND isFinalized = 0")
  suspend fun deleteUnfinalizedById(id: Long)
}



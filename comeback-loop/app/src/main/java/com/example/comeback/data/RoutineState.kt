package com.example.comeback.data

import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.RoomDatabase

/** Singleton row (id = 1) holding everything the app remembers. */
@Entity(tableName = "routine_state")
data class RoutineStateEntity(
    @PrimaryKey val id: Int = 1,
    @ColumnInfo(name = "goal_text") val goalText: String,
    @ColumnInfo(name = "two_min") val twoMin: String,
    @ColumnInfo(name = "thirty_sec") val thirtySec: String,
    /** LLM, FALLBACK or MEDICAL_BYPASS */
    @ColumnInfo(name = "shrink_source") val shrinkSource: String,
    @ColumnInfo(name = "last_completed_at") val lastCompletedAt: Long? = null,
    @ColumnInfo(name = "gap_hours") val gapHours: Long = 0L,
    /** Comma-separated whole days, e.g. "4,2,3". */
    @ColumnInfo(name = "comeback_history_days") val comebackHistoryDays: String = "",
    /** 0 = full goal, 1 = 2-minute version, 2 = 30-second floor. */
    @ColumnInfo(name = "shrink_level") val shrinkLevel: Int = 0,
    @ColumnInfo(name = "full_size_tomorrow") val fullSizeTomorrow: Boolean = false,
    @ColumnInfo(name = "last_reminder_sent_at") val lastReminderSentAt: Long? = null,
)

@Dao
interface RoutineStateDao {
    @Query("SELECT * FROM routine_state WHERE id = 1")
    suspend fun get(): RoutineStateEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: RoutineStateEntity)

    @Query("UPDATE routine_state SET last_reminder_sent_at = :at WHERE id = 1")
    suspend fun stampReminder(at: Long)
}

@Database(entities = [RoutineStateEntity::class], version = 1, exportSchema = false)
abstract class ComebackDatabase : RoomDatabase() {
    abstract fun dao(): RoutineStateDao
}

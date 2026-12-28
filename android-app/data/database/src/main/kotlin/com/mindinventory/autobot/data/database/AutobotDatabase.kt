package com.mindinventory.autobot.data.database

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import kotlinx.coroutines.flow.Flow

@Dao
interface SessionDao {
    @Insert
    suspend fun insertMatch(match: MatchEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertSession(session: SessionEntity)

    @Insert
    suspend fun insertEvent(event: LogEventEntity)

    @Query("SELECT * FROM matches")
    fun matches(): Flow<List<MatchEntity>>

    @Query("SELECT * FROM sessions")
    fun sessions(): Flow<List<SessionEntity>>

    @Query("SELECT COUNT(*) FROM log_events WHERE level = :level")
    fun countEvents(level: String): Flow<Int>

    @Query("SELECT * FROM log_events ORDER BY id DESC LIMIT :limit")
    fun recentEvents(limit: Int): Flow<List<LogEventEntity>>
}

@Database(
    entities = [MatchEntity::class, SessionEntity::class, LogEventEntity::class],
    version = 1,
    exportSchema = false,
)
abstract class AutobotDatabase : RoomDatabase() {
    abstract fun sessionDao(): SessionDao

    companion object {
        fun create(context: Context): AutobotDatabase =
            Room.databaseBuilder(context.applicationContext, AutobotDatabase::class.java, "autobot.db").build()
    }
}

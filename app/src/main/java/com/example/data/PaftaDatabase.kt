package com.example.data

import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.RoomDatabase
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "recent_files")
data class RecentFileEntity(
  @PrimaryKey val uriString: String,
  val displayName: String,
  val format: String, // "DXF", "DWG", "PDF"
  val fileSizeBytes: Long,
  val lastOpenedAtMs: Long,
  val summaryText: String,
  val isSample: Boolean = false,
)

@Dao
interface RecentFileDao {
  @Query("SELECT * FROM recent_files ORDER BY lastOpenedAtMs DESC LIMIT 20")
  fun observeRecents(): Flow<List<RecentFileEntity>>

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun upsert(entry: RecentFileEntity)

  @Query("DELETE FROM recent_files WHERE uriString = :uriString")
  suspend fun deleteByUri(uriString: String)

  @Query("DELETE FROM recent_files")
  suspend fun clearAll()
}

@Database(
  entities = [RecentFileEntity::class],
  version = 1,
  exportSchema = false,
)
abstract class PaftaDatabase : RoomDatabase() {
  abstract fun recentFileDao(): RecentFileDao
}

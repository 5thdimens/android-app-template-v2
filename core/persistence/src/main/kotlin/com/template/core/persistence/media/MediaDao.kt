package com.template.core.persistence.media

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface MediaDao {

    /** Whole library, newest first — the reactive single source of truth. */
    @Query("SELECT * FROM media_items ORDER BY createdAtEpochMs DESC, rowid DESC")
    fun observeAll(): Flow<List<MediaEntity>>

    /** Whole library, oldest first (prune order). */
    @Query("SELECT * FROM media_items ORDER BY createdAtEpochMs ASC, rowid ASC")
    suspend fun selectAllOldestFirst(): List<MediaEntity>

    @Query("SELECT * FROM media_items WHERE id = :id LIMIT 1")
    suspend fun getById(id: String): MediaEntity?

    /** Reactive single-row observation (detail screen); emits null once the row is gone. */
    @Query("SELECT * FROM media_items WHERE id = :id LIMIT 1")
    fun observeById(id: String): Flow<MediaEntity?>

    /** All stored file refs (orphan-sweep comparison set). */
    @Query("SELECT ref FROM media_items")
    suspend fun selectAllRefs(): List<String>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(entity: MediaEntity)

    @Query("DELETE FROM media_items WHERE id = :id")
    suspend fun deleteById(id: String)
}

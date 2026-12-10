package com.template.domain.media.port

import com.template.core.foundation.result.AppResult
import com.template.domain.media.model.MediaItem
import com.template.domain.media.model.StoredFile
import kotlinx.coroutines.flow.Flow
import java.io.InputStream

/**
 * The app-owned media library: pictures captured or imported into private
 * storage, with metadata persisted alongside the files.
 *
 * Implementations must keep rows and files consistent: registering an item
 * inserts its metadata row; deleting removes both row and private file.
 */
interface MediaRepositoryPort {

    /** Newest-first stream of the whole library (single source of truth). */
    fun observeLibrary(): Flow<AppResult<List<MediaItem>>>

    /**
     * Stream of a single library item by [id]: `Success(null)` means the item
     * does not exist (never existed, was deleted, or its row is corrupt and
     * quarantined — mirroring [observeLibrary]'s corrupt-row skipping). This
     * is the single-item counterpart of [observeLibrary] so detail screens
     * don't map the whole library on every emission.
     */
    fun observeById(id: String): Flow<AppResult<MediaItem?>>

    suspend fun getById(id: String): AppResult<MediaItem>

    /** Registers a just-captured [StoredFile] (already in private storage). */
    suspend fun registerCaptured(stored: StoredFile): AppResult<MediaItem>

    /**
     * Copies bytes from [openStream] (e.g. the system Photo Picker grant,
     * valid only while the picker result is handled) into private storage and
     * registers them. [openStream] is invoked at most once, on the caller's
     * dispatcher; implementations close the returned stream.
     */
    suspend fun importPicked(
        openStream: suspend () -> InputStream?,
        mimeType: String?,
    ): AppResult<MediaItem>

    /** Removes metadata row and private file for [id]. */
    suspend fun delete(id: String): AppResult<Unit>

    /**
     * Enforces library size caps by deleting the oldest items first.
     * The newest item — and, when given, [sacredId] (the just-added item,
     * which a backward clock jump could otherwise make look "oldest") —
     * is never deleted by pruning.
     */
    suspend fun pruneLibrary(maxBytes: Long, maxCount: Int, sacredId: String? = null): AppResult<Unit>

    companion object {
        const val DEFAULT_MAX_LIBRARY_BYTES: Long = 500L * 1024 * 1024
        const val DEFAULT_MAX_LIBRARY_COUNT: Int = 500
    }
}

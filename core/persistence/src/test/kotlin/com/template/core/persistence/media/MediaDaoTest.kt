package com.template.core.persistence.media

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Direct DAO contract tests for `:core:persistence` (previously zero tests
 * for this module): ordering/tie-breaks the UI and prune rely on, REPLACE
 * insert semantics, refs listing, and delete.
 */
// Robolectric spike copy (pass 28): identical suite, host JVM runner.
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [37])
class MediaDaoTest {

    private lateinit var context: Context
    private lateinit var db: MediaDatabase
    private lateinit var dao: MediaDao

    @Before
    fun setup() {
        context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, MediaDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        dao = db.mediaDao()
    }

    @After
    fun teardown() {
        db.close()
    }

    private fun entity(
        id: String,
        createdAt: Long,
        ref: String = "private://media/$id.jpg",
        mimeType: String = "image/jpeg",
        sizeBytes: Long = 10,
        source: String = "CAMERA",
    ) = MediaEntity(
        id = id,
        ref = ref,
        mimeType = mimeType,
        widthPx = 4,
        heightPx = 3,
        sizeBytes = sizeBytes,
        createdAtEpochMs = createdAt,
        source = source,
    )

    @Test
    fun observeAll_newest_first_with_rowid_tiebreak() = runTest {
        dao.insert(entity("old", createdAt = 100))
        dao.insert(entity("same-ts-first", createdAt = 200))
        dao.insert(entity("same-ts-second", createdAt = 200))
        dao.insert(entity("newest", createdAt = 300))

        val ids = dao.observeAll().first().map { it.id }

        // createdAt DESC; equal timestamps fall back to rowid DESC
        // (later-inserted first) so same-millisecond captures order stably.
        assertEquals(listOf("newest", "same-ts-second", "same-ts-first", "old"), ids)
    }

    @Test
    fun selectAllOldestFirst_ascending_with_rowid_tiebreak() = runTest {
        dao.insert(entity("b", createdAt = 200))
        dao.insert(entity("a", createdAt = 100))
        dao.insert(entity("c", createdAt = 200))

        val ids = dao.selectAllOldestFirst().map { it.id }

        assertEquals(listOf("a", "b", "c"), ids)
    }

    @Test
    fun insert_replace_overwrites_row_with_same_id() = runTest {
        dao.insert(entity("id-1", createdAt = 100, ref = "private://media/v1.jpg"))
        dao.insert(entity("id-1", createdAt = 200, ref = "private://media/v2.jpg", sizeBytes = 99))

        val rows = dao.observeAll().first()

        assertEquals(1, rows.size)
        assertEquals("private://media/v2.jpg", rows.single().ref)
        assertEquals(99, rows.single().sizeBytes)
        assertEquals(200, rows.single().createdAtEpochMs)
    }

    @Test
    fun getById_and_selectAllRefs_and_deleteById() = runTest {
        dao.insert(entity("id-1", createdAt = 100))
        dao.insert(entity("id-2", createdAt = 200, source = "PICKED"))

        assertEquals("id-2", dao.getById("id-2")?.id)
        assertNull(dao.getById("missing"))
        assertEquals(
            setOf("private://media/id-1.jpg", "private://media/id-2.jpg"),
            dao.selectAllRefs().toSet(),
        )

        dao.deleteById("id-1")

        assertNull(dao.getById("id-1"))
        assertEquals(listOf("id-2"), dao.selectAllRefs().map { dao.getById("id-2")!!.ref.removePrefix("private://media/").removeSuffix(".jpg") })
    }

    @Test
    fun observeById_emits_entity_then_null_after_delete_in_one_collection() {
        // Regression coverage for the detail screen's single-item flow: ONE
        // collection must reactively emit null when the row is deleted
        // (Room Flow<MediaEntity?>), not only on re-collection.
        runBlocking {
            dao.insert(entity("id-1", createdAt = 100))

            val deferred = async(Dispatchers.IO) { dao.observeById("id-1").take(2).toList() }
            delay(500) // in-memory Room: first emission lands well within this
            dao.deleteById("id-1")

            val rows = withTimeout(5_000) { deferred.await() }
            assertEquals("id-1", rows[0]?.id)
            assertNull(rows[1])
        }
    }

    @Test
    fun schema_round_trips_nullable_dimensions() = runTest {
        val e = entity("id-1", createdAt = 100).copy(widthPx = null, heightPx = null)
        dao.insert(e)

        val loaded = dao.getById("id-1")

        assertNull(loaded?.widthPx)
        assertNull(loaded?.heightPx)
    }
}

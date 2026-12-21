package com.example.splendit.data

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.example.splendit.data.local.CachedRecord
import com.example.splendit.data.local.CachedUser
import com.example.splendit.data.local.OutboxEntry
import com.example.splendit.data.local.OutboxStatus
import com.example.splendit.data.local.SpentItDatabase
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** The Room schema and queries on a real SQLite file. */
@RunWith(AndroidJUnit4::class)
class SpentItDatabaseTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private lateinit var db: SpentItDatabase

    @Before
    fun open() {
        context.deleteDatabase(NAME)
        db = SpentItDatabase.open(context, NAME)
    }

    @After
    fun close() {
        db.close()
        context.deleteDatabase(NAME)
    }

    private fun entry(id: String, seq: Long, owner: String = "u1", at: Long = 1_000) = OutboxEntry(
        id = id,
        owner = owner,
        seq = seq,
        json = "{}",
        label = id,
        firstAttemptAt = at,
        nextAttemptAt = at
    )

    @Test
    fun cacheAndOutbox_surviveClosingAndReopeningTheFile() = runBlocking {
        db.cache().replaceAll(
            "u1",
            listOf(CachedRecord("u1", "groups/g1", "{\"id\":\"g1\"}")),
            listOf(CachedUser("u1", "u2", "Sofie", "+45", "")),
            syncedAt = 42
        )
        db.outbox().insert(entry("m1", seq = 1))

        db.close()
        db = SpentItDatabase.open(context, NAME)

        assertEquals(listOf("groups/g1"), db.cache().keys("u1"))
        assertEquals("Sofie", db.cache().users("u1").first().single().name)
        assertEquals(42L, db.cache().lastSyncedAt("u1").first())
        assertEquals("m1", db.outbox().pending("u1").single().id)
    }

    @Test
    fun outbox_keepsSendOrder_andIgnoresTheSameWriteTwice() = runBlocking {
        db.outbox().insert(entry("b", seq = 2))
        db.outbox().insert(entry("a", seq = 1))
        db.outbox().insert(entry("a", seq = 3).copy(label = "duplicate"))

        val pending = db.outbox().pending("u1")
        assertEquals(listOf("a", "b"), pending.map { it.id })
        assertEquals("a", pending.first().label)
        assertEquals(2L, db.outbox().lastSeq())
    }

    @Test
    fun confirm_movesTheWriteIntoTheCacheInOneStep() = runBlocking {
        db.outbox().insert(entry("m1", seq = 1))

        db.outbox().confirm("m1", CachedRecord("u1", "messages/m1", "{}"))

        assertTrue(db.outbox().pending("u1").isEmpty())
        assertEquals(listOf("messages/m1"), db.cache().keys("u1"))
    }

    @Test
    fun expire_failsOnlyOldPendingWrites_andRetryGivesThemAFreshDay() = runBlocking {
        db.outbox().insert(entry("old", seq = 1, at = 1_000))
        db.outbox().insert(entry("new", seq = 2, at = 9_000))

        assertEquals(1, db.outbox().expire("u1", cutoff = 5_000))
        val byId = db.outbox().observe("u1").first().associateBy { it.id }
        assertEquals(OutboxStatus.FAILED, byId.getValue("old").status)
        assertEquals(OutboxStatus.PENDING, byId.getValue("new").status)

        assertEquals(1, db.outbox().retry("u1", "old", now = 20_000))
        val retried = db.outbox().pending("u1").first { it.id == "old" }
        assertEquals(20_000L, retried.firstAttemptAt)
        assertEquals("a pending write can't be retried again", 0, db.outbox().retry("u1", "new", 1))
    }

    @Test
    fun clear_removesOneAccountsCacheOnly() = runBlocking {
        db.cache().upsertRecord(CachedRecord("u1", "groups/g1", "{}"))
        db.cache().upsertRecord(CachedRecord("u2", "groups/g2", "{}"))
        db.outbox().insert(entry("m1", seq = 1))

        db.cache().clear("u1")

        assertTrue(db.cache().keys("u1").isEmpty())
        assertEquals(listOf("groups/g2"), db.cache().keys("u2"))
        assertEquals("unsent writes are kept", 1, db.outbox().pending("u1").size)
    }

    private companion object {
        const val NAME = "dao-test.db"
    }
}

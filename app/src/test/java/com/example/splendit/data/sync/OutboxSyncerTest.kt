package com.example.splendit.data.sync

import com.example.splendit.data.FakeDatabase
import com.example.splendit.data.FakeGroupRemote
import com.example.splendit.data.local.OutboxEntry
import com.example.splendit.data.local.OutboxStatus
import com.example.splendit.data.remote.MessageRecord
import com.example.splendit.data.remote.RecordJson
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OutboxSyncerTest {
    private val db = FakeDatabase()
    private val remote = FakeGroupRemote(emptyList())
    private val notices = mutableListOf<List<String>>()
    private var now = 1_000_000L
    private var user: String? = "u1"

    private val syncer = OutboxSyncer(
        outbox = db.outboxDao,
        remote = { remote },
        currentUser = { user },
        notifier = { notices += it },
        clock = { now }
    )

    private suspend fun queue(id: String, seq: Long, owner: String = "u1", json: String? = null) {
        val record = MessageRecord(id, "g1", owner, "text $id", now)
        db.outboxDao.insert(
            OutboxEntry(
                id = id,
                owner = owner,
                seq = seq,
                json = json ?: RecordJson.stored(record),
                label = "text $id",
                firstAttemptAt = now,
                nextAttemptAt = now
            )
        )
    }

    @Test
    fun sendsInOrder_movesEachToTheCache_andHasNothingLeft() = runTest {
        queue("b", seq = 2)
        queue("a", seq = 1)

        assertNull(syncer.drain())

        assertEquals(listOf("a", "b"), remote.records.keys.toList())
        assertTrue(db.outboxEntries().isEmpty())
        assertEquals(
            setOf("messages/a", "messages/b"),
            db.records.value.values.map {
                it.key
            }.toSet()
        )
    }

    @Test
    fun aFailureHoldsBackLaterWrites_andSaysWhenToTryAgain() = runTest {
        queue("a", seq = 1)
        queue("b", seq = 2)
        remote.offline = true

        assertEquals(5_000L, syncer.drain())

        val (a, b) = db.outboxEntries()
        assertEquals(1, a.attempts)
        assertEquals("offline", a.lastError)
        assertEquals("not tried while the one before it waits", 0, b.attempts)
        assertEquals(1, remote.createCalls)
    }

    @Test
    fun notDueYet_isNotSent() = runTest {
        queue("a", seq = 1)
        remote.offline = true
        syncer.drain()
        remote.offline = false
        now += 4_000

        assertEquals(1_000L, syncer.drain())
        assertEquals(1, remote.createCalls)
    }

    @Test
    fun aLostResponse_isNotACopy() = runTest {
        queue("a", seq = 1)
        remote.failNextCreates = 1
        remote.lostResponse = true

        syncer.drain()
        now += 5_000
        syncer.drain()

        assertEquals(1, remote.records.size)
        assertEquals(listOf(listOf("text a")), notices)
    }

    @Test
    fun aRefusal_isKeptAsFailed_andTheNextWriteStillGoes() = runTest {
        queue("a", seq = 1)
        queue("b", seq = 2)
        remote.rejectWith = 403
        remote.rejectOnly = setOf("a")

        assertNull(syncer.drain())

        val a = db.outboxEntries().single()
        assertEquals("a", a.id)
        assertEquals(OutboxStatus.FAILED, a.status)
        assertEquals(1, a.attempts)
        assertEquals("HTTP 403", a.lastError)
        assertEquals("not held back by it", listOf("b"), remote.records.keys.toList())
        assertEquals("a refusal is not retried automatically", 2, remote.createCalls)
    }

    @Test
    fun anExpiredLogin_keepsTheWriteUntouched_andSendsItAfterTheNextLogin() = runTest {
        queue("a", seq = 1)
        queue("b", seq = 2)
        remote.rejectWith = 401

        assertNull("nothing to schedule until someone logs in again", syncer.drain())

        val (a, b) = db.outboxEntries()
        assertEquals(OutboxStatus.PENDING, a.status)
        assertEquals("a 401 is not counted against the write", 0, a.attempts)
        assertEquals(0, b.attempts)
        assertEquals("stops at the first 401", 1, remote.createCalls)

        // AuthInterceptor logged the user out; they log in again with a fresh token.
        remote.rejectWith = null
        assertNull(syncer.drain())

        assertEquals(listOf("a", "b"), remote.records.keys.toList())
        assertTrue(db.outboxEntries().isEmpty())
    }

    @Test
    fun aServerError_isRetried() = runTest {
        queue("a", seq = 1)
        remote.rejectWith = 503

        assertEquals(5_000L, syncer.drain())
        assertEquals(OutboxStatus.PENDING, db.outboxEntries().single().status)
    }

    @Test
    fun afterADayOfFailures_itIsFailed_andNotRetriedAutomatically() = runTest {
        queue("a", seq = 1)
        remote.offline = true
        syncer.drain()
        now += Backoff.GIVE_UP_MILLIS

        assertNull(syncer.drain())

        assertEquals(OutboxStatus.FAILED, db.outboxEntries().single().status)
        assertEquals("expired before another attempt", 1, remote.createCalls)
    }

    @Test
    fun aCorruptRow_isDroppedInsteadOfBlockingTheQueue() = runTest {
        queue("bad", seq = 1, json = "{not json")
        queue("a", seq = 2)

        syncer.drain()

        assertEquals(listOf("a"), remote.records.keys.toList())
        assertTrue(db.outboxEntries().isEmpty())
    }

    @Test
    fun onlyTheSignedInUsersWritesAreSent() = runTest {
        queue("theirs", seq = 1, owner = "u2")
        syncer.drain()
        assertTrue(remote.records.isEmpty())

        user = null
        queue("mine", seq = 2)
        assertNull(syncer.drain())
        assertTrue("logged out: nothing is sent", remote.records.isEmpty())
    }
}

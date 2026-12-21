package com.example.splendit.data

import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.work.ListenableWorker
import androidx.work.testing.TestListenableWorkerBuilder
import com.example.splendit.SplenditApplication
import com.example.splendit.data.local.OutboxEntry
import com.example.splendit.data.local.SpentItDatabase
import com.example.splendit.data.remote.MessageRecord
import com.example.splendit.data.remote.RecordJson
import com.example.splendit.data.sync.OutboxSyncer
import com.example.splendit.data.sync.SyncScheduler
import com.example.splendit.data.sync.SyncWorker
import com.example.splendit.reliability.ScriptedRemote
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** The worker drains the outbox through the app's syncer and schedules its own next run. */
@RunWith(AndroidJUnit4::class)
class SyncWorkerTest {
    private val app = ApplicationProvider.getApplicationContext<SplenditApplication>()
    private val remote = ScriptedRemote(emptyList())
    private val later = mutableListOf<Long>()
    private lateinit var db: SpentItDatabase

    @Before
    fun setUp() {
        app.deleteDatabase(NAME)
        db = SpentItDatabase.open(app, NAME)
        app.container.outboxSyncer = OutboxSyncer(
            outbox = db.outbox(),
            remote = { remote },
            currentUser = { "u1" },
            notifier = {}
        )
        app.container.syncScheduler = object : SyncScheduler {
            override fun syncNow() = Unit
            override fun syncLater(delayMillis: Long) {
                later += delayMillis
            }
        }
        val record = MessageRecord("m1", "g1", "u1", "Hi", 1_000)
        val now = System.currentTimeMillis()
        runBlocking {
            db.outbox().insert(
                OutboxEntry(
                    "m1",
                    "u1",
                    1,
                    RecordJson.stored(record),
                    "Hi",
                    firstAttemptAt = now,
                    nextAttemptAt = now
                )
            )
        }
    }

    @After
    fun tearDown() {
        db.close()
        app.deleteDatabase(NAME)
    }

    private fun runWorker() = runBlocking {
        TestListenableWorkerBuilder<SyncWorker>(app).build().doWork()
    }

    @Test
    fun sendsTheOutbox_andSchedulesNothingWhenItIsEmpty() {
        assertEquals(ListenableWorker.Result.success(), runWorker())

        assertTrue(remote.records.containsKey("m1"))
        assertTrue(runBlocking { db.outbox().pending("u1") }.isEmpty())
        assertTrue(later.isEmpty())
    }

    @Test
    fun aFailedSend_schedulesTheNextRunAfterTheBackoff() {
        remote.offline = true

        assertEquals(ListenableWorker.Result.success(), runWorker())

        assertEquals(1, later.size)
        assertTrue("about 5 s, was ${later.single()}", later.single() in 4_000..5_000)
    }

    private companion object {
        const val NAME = "worker-test.db"
    }
}

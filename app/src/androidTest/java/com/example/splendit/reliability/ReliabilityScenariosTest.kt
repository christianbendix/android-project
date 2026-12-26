package com.example.splendit.reliability

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.example.splendit.data.local.OutboxStatus
import com.example.splendit.data.model.PayMethod
import com.example.splendit.data.model.SyncStatus
import com.example.splendit.data.remote.ExpenseRecord
import com.example.splendit.data.sync.Backoff
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** 2026-12-26, as an expense date is stored. */
private const val DAY = 1_798_243_200_000L

/**
 * T2-T4 for an expense added while the network is bad, on the real offline stack: Room on
 * disk, the outbox, WorkManager running SyncWorker, and the system notification. Only the
 * server is scripted. Backoff waits are real (5 s, then 10 s), so these take about a minute.
 *
 * Timings are logged under [Timings.TAG]; CI puts them in the job summary.
 */
@RunWith(AndroidJUnit4::class)
class ReliabilityScenariosTest {
    @get:Rule
    val rig = ReliabilityRig()

    private fun startLoaded() {
        rig.remote.records[rig.trip.id] = rig.trip
        val repo = rig.start()
        waitFor(10_000, "the trip loads") { repo.group(rig.trip.id) != null }
    }

    private fun addGroceries(title: String = "Groceries") = rig.repository.postExpense(
        groupId = rig.trip.id,
        title = title,
        total = 840.0,
        payer = ReliabilityRig.ME,
        method = PayMethod.EVEN,
        participants = rig.trip.members,
        shares = null,
        date = DAY
    )

    private fun expensesOnServer(title: String) =
        rig.remote.records.values.count { it is ExpenseRecord && it.title == title }

    /** T2: the server fails twice, then accepts. One copy, Synced, and the user is told. */
    @Test
    fun t2_serverFailsTwiceThenAccepts() {
        startLoaded()
        rig.remote.failNext.set(2)

        addGroceries()
        val pendingMs =
            waitFor(1_000, "Pending") { rig.statusOf("Groceries") == SyncStatus.PENDING }
        Timings.report("T2", "write -> Pending", pendingMs, 1_000)

        waitFor(60_000, "the server accepts it") { rig.remote.storedAt.isNotEmpty() }
        val accepted = rig.remote.storedAt.values.single()
        waitFor(10_000, "the user is told") { rig.userWasTold() }
        val toldMs = System.currentTimeMillis() - accepted
        val syncedMs = waitFor(5_000, "Synced") { rig.statusOf("Groceries") == SyncStatus.SYNCED }

        val attempts = rig.remote.attempts
        assertEquals("two failures, then success", 3, attempts.size)
        Timings.report("T2", "1st failure -> 2nd attempt (backoff 5 s)", attempts[1] - attempts[0])
        Timings.report("T2", "2nd failure -> 3rd attempt (backoff 10 s)", attempts[2] - attempts[1])
        Timings.report("T2", "first attempt -> accepted", accepted - attempts[0])
        Timings.report("T2", "accepted -> user told", toldMs, 10_000)
        Timings.report("T2", "accepted -> Synced shown", toldMs + syncedMs, 10_000)
        assertEquals("one copy on the server", 1, expensesOnServer("Groceries"))
        assertTrue(runBlocking { rig.db.outbox().pending(ReliabilityRig.ME) }.isEmpty())
    }

    /** T3: the app is restarted while still offline. Still Pending, and sent later. */
    @Test
    fun t3_restartWhileOffline() {
        startLoaded()
        rig.remote.offline = true
        rig.connectivity.online.value = false
        addGroceries()
        waitFor(1_000, "Pending") { rig.statusOf("Groceries") == SyncStatus.PENDING }

        val killed = System.nanoTime()
        val restarted = rig.restart()
        waitFor(1_000, "cached data and the queued write after restart") {
            restarted.group(rig.trip.id) != null && rig.statusOf("Groceries") != null
        }
        val coldMs = (System.nanoTime() - killed) / 1_000_000
        Timings.report("T3", "restart -> cached group and Pending write shown", coldMs, 1_000)
        assertEquals(SyncStatus.PENDING, rig.statusOf("Groceries"))
        assertEquals("Roskilde 2026", restarted.group(rig.trip.id)!!.name)
        assertEquals(0, expensesOnServer("Groceries"))

        val online = System.currentTimeMillis()
        rig.remote.offline = false
        rig.connectivity.online.value = true
        waitFor(30_000, "sent after reconnecting") { expensesOnServer("Groceries") == 1 }
        Timings.report(
            "T3",
            "back online -> accepted",
            rig.remote.storedAt.values.single() - online
        )
        val syncedMs = waitFor(5_000, "Synced") { rig.statusOf("Groceries") == SyncStatus.SYNCED }
        Timings.report("T3", "accepted -> Synced shown", syncedMs)
        assertEquals("sent exactly once", 1, expensesOnServer("Groceries"))
    }

    /** T4: 24 hours without success. Failed, kept, and the user can retry by hand. */
    @Test
    fun t4_failedAfter24Hours_retryByHand() {
        startLoaded()
        rig.remote.offline = true
        addGroceries()
        waitFor(10_000, "first attempt fails") { rig.remote.attempts.isNotEmpty() }

        // A day passes. The next sync run finds the write too old and gives up.
        rig.skewMillis = Backoff.GIVE_UP_MILLIS + 1_000
        val failedMs = waitFor(15_000, "Failed") { rig.statusOf("Groceries") == SyncStatus.FAILED }
        Timings.report("T4", "24 h passed -> Failed shown (next sync run)", failedMs)
        val entry = runBlocking { rig.db.outbox().observe(ReliabilityRig.ME).first() }.single()
        assertEquals("kept, not lost", OutboxStatus.FAILED, entry.status)
        val attemptsWhenFailed = rig.remote.attempts.size
        Thread.sleep(Backoff.FIRST_MILLIS + 1_000)
        assertEquals("not retried on its own", attemptsWhenFailed, rig.remote.attempts.size)
        assertFalse(rig.userWasTold())

        rig.remote.offline = false
        val retried = System.nanoTime()
        rig.repository.retry(rig.idOf("Groceries"))
        waitFor(30_000, "Synced after retry") { rig.statusOf("Groceries") == SyncStatus.SYNCED }
        val syncedMs = (System.nanoTime() - retried) / 1_000_000
        Timings.report("T4", "retry by hand -> Synced shown", syncedMs)
        val toldMs = waitFor(10_000, "the user is told") { rig.userWasTold() }
        Timings.report("T4", "Synced -> user told", toldMs, 10_000)
        assertEquals(1, expensesOnServer("Groceries"))
        assertNull(runBlocking { rig.db.outbox().pending(ReliabilityRig.ME) }.firstOrNull())
    }
}

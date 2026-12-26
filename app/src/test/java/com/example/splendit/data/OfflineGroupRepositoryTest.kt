package com.example.splendit.data

import com.example.splendit.auth.Session
import com.example.splendit.data.local.OutboxStatus
import com.example.splendit.data.model.Message
import com.example.splendit.data.model.PayMethod
import com.example.splendit.data.model.SpinStatus
import com.example.splendit.data.model.SyncStatus
import com.example.splendit.data.remote.ExpenseChangeRecord
import com.example.splendit.data.remote.ExpenseRecord
import com.example.splendit.data.remote.GroupChangeRecord
import com.example.splendit.data.remote.GroupRecord
import com.example.splendit.data.remote.JackpotReadyRecord
import com.example.splendit.data.remote.MessageRecord
import com.example.splendit.data.remote.PaymentRecord
import com.example.splendit.data.remote.ProfileChangeRecord
import com.example.splendit.data.remote.ProfilePhotoRecord
import com.example.splendit.data.remote.ReminderRecord
import com.example.splendit.data.remote.SpinRecord
import com.example.splendit.data.remote.SpinResponseRecord
import com.example.splendit.data.remote.UserRecord
import com.example.splendit.data.sync.Backoff
import com.example.splendit.data.sync.FixedConnectivity
import com.example.splendit.data.sync.OutboxSyncer
import com.example.splendit.domain.ExpenseDate
import com.example.splendit.domain.Ledger
import com.example.splendit.domain.ReminderLimit
import com.example.splendit.ui.activity.ActivityViewModel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 2026-12-26, as an expense date is stored. */
private const val DAY = 1_798_243_200_000L

@OptIn(ExperimentalCoroutinesApi::class)
class OfflineGroupRepositoryTest {
    private val peter = UserRecord("u1", "Peter Hansen", "+4511111111")
    private val sofie = UserRecord("u2", "Sofie Lund", "+4520000002")
    private val mads = UserRecord("u3", "Mads Holm", "+4520000003")
    private val remote = FakeGroupRemote(listOf(peter, sofie, mads))
    private val session = MutableStateFlow<Session?>(null)
    private val events = mutableListOf<GroupEvent>()
    private val db = FakeDatabase()
    private val connectivity = FixedConnectivity()
    private val notices = mutableListOf<List<String>>()

    /** The latest app run's stand-in for WorkManager; set `online = false` to hold it back. */
    private lateinit var scheduler: TestSyncScheduler

    private val trip = GroupRecord(
        id = "g1",
        name = "Roskilde 2026",
        description = "Tent and food",
        admin = "u2",
        members = listOf("u1", "u2", "u3"),
        created = 1_000
    )

    private fun expense(id: String, by: String, payer: String = by, created: Long = 2_000) =
        ExpenseRecord(
            id = id,
            group = "g1",
            creator = by,
            title = "Groceries",
            amountOre = 45_000,
            payer = payer,
            method = "even",
            date = created,
            participants = listOf("u1", "u2", "u3"),
            shares = null,
            created = created
        )

    private fun TestScope.clock() = 10_000 + testScheduler.currentTime

    /**
     * A repository over [db], running in [process]. Cancel that and sign in again with a new
     * one to restart the app: only what is in [db] survives.
     */
    private fun TestScope.signedIn(
        user: UserRecord = peter,
        process: CoroutineScope = backgroundScope
    ): OfflineGroupRepository {
        scheduler = TestSyncScheduler(process)
        scheduler.syncer = OutboxSyncer(
            outbox = db.outboxDao,
            remote = { remote },
            currentUser = { session.value?.userId },
            notifier = { notices += it },
            clock = { clock() }
        )
        val repo = OfflineGroupRepository(
            remote,
            session,
            process,
            cache = db.cache,
            outbox = db.outboxDao,
            scheduler = scheduler,
            connectivity = connectivity,
            clock = { clock() },
            retry = OfflineGroupRepository.RetryPolicy(minMillis = 1_000, maxMillis = 4_000)
        )
        backgroundScope.launch { repo.events.toList(events) }
        session.value = Session("tok", user.id, "${user.id}@example.com", user.name)
        runCurrent()
        return repo
    }

    private fun OfflineGroupRepository.g1() = group("g1")!!

    /** The generic write in these tests: a small expense (chat was dropped from the spec). */
    private fun OfflineGroupRepository.postNote(title: String) =
        postExpense("g1", title, 10.0, "u1", PayMethod.EVEN, listOf("u1", "u2"), null, date = DAY)

    private fun OfflineGroupRepository.text() =
        g1().messages.filterIsInstance<Message.Expense>().single()

    @Test
    fun loadsGroupsOnLogin_andWorksOutWhatTheSignedInUserOwes() = runTest {
        remote.storeQuietly(trip)
        remote.storeQuietly(expense("e1", by = "u2"))

        val repo = signedIn()

        assertEquals("u1", repo.me)
        val g = repo.g1()
        assertEquals("u2", g.createdBy)
        assertEquals("Tent and food", g.description)
        assertEquals(-150.0, Ledger.balance(g, "u1"), 1e-9)
        assertEquals(300.0, Ledger.balance(g, "u2"), 1e-9)
        assertEquals("Sofie", repo.person("u2").shortName)
        val system = g.messages.filterIsInstance<Message.System>().map { it.text }
        assertEquals("Sofie created the group", system.first())
        assertTrue("nothing loaded at login is announced", events.isEmpty())
    }

    @Test
    fun anotherMembersExpense_isAppliedLiveAndNotified() = runTest {
        remote.storeQuietly(trip)
        val repo = signedIn()

        remote.push(expense("e1", by = "u2"))
        runCurrent()

        assertEquals(-150.0, Ledger.balance(repo.g1(), "u1"), 1e-9)
        assertEquals(1, repo.g1().unread)
        assertEquals(
            listOf(GroupEvent.NewExpense("g1", "Roskilde 2026", "Sofie", "Groceries", "150 kr")),
            events
        )
        repo.markRead("g1")
        assertEquals(0, repo.g1().unread)
    }

    @Test
    fun beingAddedToAGroup_isNotified() = runTest {
        val repo = signedIn()

        remote.push(trip.copy(admin = "u3"))
        runCurrent()

        assertEquals(listOf("g1"), repo.groups.value.map { it.id })
        assertEquals(listOf(GroupEvent.AddedToGroup("g1", "Roskilde 2026", "Mads")), events)
    }

    @Test
    fun myOwnWrites_areNotNotifiedWhenTheServerEchoesThem() = runTest {
        val repo = signedIn()
        val id = repo.createGroup("Padel", "", null, listOf("u2"))
        repo.postExpense("g1", "x", 1.0, "u1", PayMethod.EVEN, listOf("u1", "u2"), null, date = DAY)
        runCurrent()

        assertTrue(id in remote.records)
        assertTrue(events.isEmpty())
        assertEquals(0, repo.group(id)!!.unread)
    }

    @Test
    fun payingMyShare_writesAPaymentAndSettlesAtOnce() = runTest {
        remote.storeQuietly(trip)
        remote.storeQuietly(expense("e1", by = "u2"))
        val repo = signedIn()

        remote.offline = true
        repo.pay("g1", "e1", "u1")
        runCurrent()

        // Shown before the server confirms...
        assertEquals(0.0, Ledger.balance(repo.g1(), "u1"), 1e-9)
        assertTrue(remote.records.values.none { it is PaymentRecord })
        remote.offline = false
        advanceTimeBy(5_001)
        // ...and sent as a payment record from me to the payer.
        val payment = remote.records.values.filterIsInstance<PaymentRecord>().single()
        assertEquals("u1", payment.from)
        assertEquals("u2", payment.to)
        assertEquals(15_000L, payment.amountOre)
        val shown = repo.g1().messages.last() as Message.Payment
        assertEquals(Triple("u1", "u2", 150.0), Triple(shown.from, shown.to, shown.amount))
        assertEquals(SyncStatus.SYNCED, shown.sync)

        repo.pay("g1", "e1", "u1")
        runCurrent()
        assertEquals(
            "paying twice is a no-op",
            1,
            remote.records.values.count {
                it is PaymentRecord
            }
        )
    }

    @Test
    fun cannotRecordSomeoneElsesPayment() = runTest {
        remote.storeQuietly(trip)
        remote.storeQuietly(expense("e1", by = "u2"))
        val repo = signedIn()

        repo.pay("g1", "e1", "u3")
        runCurrent()

        assertTrue(remote.records.values.none { it is PaymentRecord })
    }

    @Test
    fun theMemberIPaidFor_payingMeShowsAtOnce_butIsNoNotification() = runTest {
        remote.storeQuietly(trip)
        remote.storeQuietly(expense("e1", by = "u1"))
        val repo = signedIn()
        assertEquals(300.0, Ledger.balance(repo.g1(), "u1"), 1e-9)

        remote.push(PaymentRecord("p1", "g1", "e1", "u2", "u1", 15_000, created = 3_000))
        runCurrent()

        assertEquals(150.0, Ledger.balance(repo.g1(), "u1"), 1e-9)
        val shown = repo.g1().messages.last() as Message.Payment
        assertEquals(Triple("u2", "u1", 150.0), Triple(shown.from, shown.to, shown.amount))
        // FR-05 doesn't list payments: they show in the group and on Activity.
        assertTrue(events.isEmpty())
        assertEquals(1, repo.g1().unread)
    }

    @Test
    fun customSharesAreStoredInOreAndAddUpToTheTotal() = runTest {
        remote.storeQuietly(trip)
        val repo = signedIn()

        repo.postExpense(
            "g1",
            "Taxi",
            100.0,
            "u1",
            PayMethod.EVEN,
            listOf("u1", "u2", "u3"),
            mapOf("u1" to 1.0 / 3, "u2" to 1.0 / 3, "u3" to 1.0 / 3),
            date = DAY
        )
        runCurrent()

        val sent = remote.records.values.filterIsInstance<ExpenseRecord>().single()
        assertEquals(10_000L, sent.amountOre)
        assertEquals(10_000L, sent.shares!!.values.sum())
        assertEquals(3_334L, sent.shares!!.getValue("u1"))
    }

    @Test
    fun failedWrite_showsAtOnce_retriesInTheBackground_andIsStoredOnce() = runTest {
        remote.storeQuietly(trip)
        val repo = signedIn()
        // The first two attempts time out, but the first one did reach the server.
        remote.failNextCreates = 2
        remote.lostResponse = true

        scheduler.online = false
        repo.postNote("On my way")
        runCurrent()

        val sent = repo.g1().messages.last() as Message.Expense
        assertEquals("On my way", sent.title)
        assertEquals(SyncStatus.PENDING, sent.sync)
        scheduler.online = true
        scheduler.syncNow()
        runCurrent()
        assertEquals(1, remote.createCalls)
        advanceTimeBy(5_001)
        assertEquals(2, remote.createCalls)
        advanceTimeBy(10_001)
        assertEquals(3, remote.createCalls)
        advanceTimeBy(60_000)
        assertEquals("no more attempts once it succeeded", 3, remote.createCalls)
        assertEquals(1, remote.records.values.count { it is ExpenseRecord })
        assertEquals(1, repo.g1().messages.count { it is Message.Expense })
        assertEquals(
            SyncStatus.SYNCED,
            repo.g1().messages.filterIsInstance<Message.Expense>()[0].sync
        )
        assertEquals("the user is told once", listOf(listOf("On my way · 10 kr")), notices)
        assertTrue(db.outboxEntries().isEmpty())
    }

    @Test
    fun writesMadeOffline_areSentInOrderOnceBackOnline() = runTest {
        remote.storeQuietly(trip)
        val repo = signedIn()
        remote.offline = true

        // Sofie paid for the pizza; I pay her back straight away, all while offline.
        repo.postExpense(
            "g1",
            "Pizza",
            300.0,
            "u2",
            PayMethod.EVEN,
            listOf("u1", "u2"),
            null,
            date = DAY
        )
        runCurrent()
        repo.pay("g1", repo.text().id, "u1")
        advanceTimeBy(20_000)

        // Still usable offline: both show, neither has reached the server.
        assertEquals(1, repo.g1().messages.count { it is Message.Expense })
        assertEquals(1, repo.g1().messages.count { it is Message.Payment })
        assertTrue(remote.records.values.none { it is ExpenseRecord || it is PaymentRecord })

        remote.offline = false
        advanceTimeBy(Backoff.MAX_MILLIS)

        // The payment must not reach the server before its expense.
        val sent = remote.records.values.filter { it is ExpenseRecord || it is PaymentRecord }
        assertEquals(listOf("expenses", "payments"), sent.map { it.collection })
    }

    @Test
    fun rejectedWrite_staysVisibleAsFailed_andCanBeRetried() = runTest {
        remote.storeQuietly(trip)
        val repo = signedIn()
        remote.rejectWith = 403

        scheduler.online = false
        repo.postNote("Hi")
        runCurrent()
        assertEquals(SyncStatus.PENDING, repo.text().sync)

        scheduler.online = true
        scheduler.syncNow()
        advanceTimeBy(Backoff.MAX_MILLIS)

        val text = repo.text()
        assertEquals("the user sees the refusal", SyncStatus.FAILED, text.sync)
        assertEquals("a refusal is not retried automatically", 1, remote.createCalls)

        // Whatever the server objected to is fixed; Retry sends it.
        remote.rejectWith = null
        repo.retry(text.id)
        runCurrent()

        assertEquals(SyncStatus.SYNCED, repo.text().sync)
        assertTrue(db.outboxEntries().isEmpty())
    }

    @Test
    fun expiredLogin_keepsTheWrite_andSendsItAfterTheNextLogin() = runTest {
        remote.storeQuietly(trip)
        val repo = signedIn()

        scheduler.online = false
        repo.postNote("Hi")
        runCurrent()

        // The token expired while offline: the server answers 401 and AuthInterceptor logs out.
        remote.rejectWith = 401
        scheduler.online = true
        scheduler.syncNow()
        runCurrent()
        session.value = null
        runCurrent()

        assertEquals(1, remote.createCalls)
        val kept = db.outboxEntries().single()
        assertEquals(OutboxStatus.PENDING, kept.status)
        assertEquals("a 401 is not counted against the write", 0, kept.attempts)
        assertTrue(remote.records.values.none { it is ExpenseRecord })

        // Logging in again sends it.
        remote.rejectWith = null
        session.value = Session("fresh", peter.id, "${peter.id}@example.com", peter.name)
        runCurrent()

        assertEquals("Hi", remote.records.values.filterIsInstance<ExpenseRecord>().single().title)
        assertTrue(db.outboxEntries().isEmpty())
        assertEquals(SyncStatus.SYNCED, repo.text().sync)
    }

    @Test
    fun changesMissedWhileDisconnected_areLoadedAndNotifiedOnReconnect() = runTest {
        remote.storeQuietly(trip)
        val repo = signedIn()

        remote.disconnect()
        runCurrent()
        remote.storeQuietly(expense("e1", by = "u3"))
        advanceTimeBy(1_001)

        assertEquals(-150.0, Ledger.balance(repo.g1(), "u1"), 1e-9)
        assertEquals("Mads", (events.single() as GroupEvent.NewExpense).by)
    }

    @Test
    fun aWriteSentWhileAReloadIsInFlight_staysSynced() = runTest {
        remote.storeQuietly(trip)
        val repo = signedIn()
        scheduler.online = false
        repo.postNote("Groceries")
        runCurrent()
        assertEquals(SyncStatus.PENDING, repo.text().sync)

        // Reconnecting loads twice (the retry, then on Connected). The last snapshot is taken,
        // then the write goes out before that reload is saved, and its realtime echo is lost.
        remote.echo = false
        remote.afterSnapshot = { remote.afterSnapshot = { scheduler.syncer.drain() } }
        remote.disconnect()
        advanceTimeBy(1_001)

        assertEquals(1, remote.records.values.count { it is ExpenseRecord })
        val shown = repo.g1().messages.filterIsInstance<Message.Expense>().singleOrNull()
        assertEquals("still shown, as sent", SyncStatus.SYNCED, shown?.sync)
    }

    @Test
    fun offlineAtLogin_keepsRetryingUntilTheServerAnswers() = runTest {
        remote.storeQuietly(trip)
        remote.offline = true
        val repo = signedIn()
        assertTrue(repo.groups.value.isEmpty())

        remote.offline = false
        advanceTimeBy(1_001)

        assertEquals(listOf("g1"), repo.groups.value.map { it.id })
    }

    @Test
    fun logout_dropsTheGroups_soTheNextAccountStartsEmpty() = runTest {
        remote.storeQuietly(trip)
        remote.storeQuietly(trip.copy(id = "g2", name = "Sofie only", members = listOf("u2")))
        val repo = signedIn()
        assertTrue(repo.groups.value.isNotEmpty())

        session.value = null
        runCurrent()

        assertTrue(repo.groups.value.isEmpty())
        assertEquals("", repo.me)
        assertNull(repo.group("g1"))

        // The fake shows every record; the real server filters by member.
        session.value = Session("tok2", "u2", "u2@example.com", "Sofie Lund")
        runCurrent()
        assertEquals("u2", repo.me)
        assertEquals(2, repo.groups.value.size)
    }

    @Test
    fun findUser_makesTheirNameKnown() = runTest {
        val repo = signedIn()

        val found = repo.findUser("+4520000003") as UserLookup.Found

        assertEquals("Mads Holm", found.person.fullName)
        assertEquals("Mads", repo.person("u3").shortName)
        assertEquals(UserLookup.NotFound, repo.findUser("+4599999999"))
        remote.offline = true
        assertEquals(UserLookup.Failed, repo.findUser("+4520000003"))
    }

    // Offline availability and the persistent outbox

    @Test
    fun activity_afterARestartWithNoNetwork_isReadFromTheCache() = runTest {
        remote.storeQuietly(trip)
        remote.storeQuietly(expense("e1", by = "u2"))
        remote.storeQuietly(PaymentRecord("p1", "g1", "e1", "u3", "u2", 15_000, created = 3_000))
        val firstRun = Job()
        signedIn(process = CoroutineScope(coroutineContext + firstRun))

        // The app is killed and started again with no network.
        remote.offline = true
        firstRun.cancel()
        val after = signedIn()

        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        try {
            val activity = ActivityViewModel(after, clock = { clock() }).uiState.value
            assertEquals(
                listOf("Mads paid Sofie 150 kr", "Sofie added Groceries · 450 kr"),
                activity.items.map { it.text }
            )
            assertTrue(activity.items.all { it.groupName == "Roskilde 2026" })
        } finally {
            Dispatchers.resetMain()
        }
    }

    @Test
    fun restartWhileOffline_showsCachedDataAndTheQueuedWrite_thenSendsItOnce() = runTest {
        remote.storeQuietly(trip)
        remote.storeQuietly(expense("e1", by = "u2"))
        val firstRun = Job()
        val before = signedIn(process = CoroutineScope(coroutineContext + firstRun))
        remote.offline = true
        before.postExpense(
            "g1",
            "Ferry",
            840.0,
            "u1",
            PayMethod.EVEN,
            listOf("u1"),
            null,
            date = DAY
        )
        runCurrent()

        // The app is killed and started again, still with no network.
        firstRun.cancel()
        val after = signedIn()

        val g = after.g1()
        assertEquals("Roskilde 2026", g.name)
        assertEquals(-150.0, Ledger.balance(g, "u1"), 1e-9)
        val queued = g.messages.filterIsInstance<Message.Expense>().single { it.title == "Ferry" }
        assertEquals(SyncStatus.PENDING, queued.sync)
        assertTrue(remote.records.values.none { it is ExpenseRecord && it.title == "Ferry" })

        remote.offline = false
        advanceTimeBy(Backoff.MAX_MILLIS)

        assertEquals(1, remote.records.values.count { it is ExpenseRecord && it.title == "Ferry" })
        val synced = after.g1().messages.filterIsInstance<Message.Expense>()
            .single { it.title == "Ferry" }
        assertEquals(SyncStatus.SYNCED, synced.sync)
    }

    @Test
    fun aWriteThatFailsFor24Hours_isMarkedFailed_keptAndCanBeRetriedByHand() = runTest {
        remote.storeQuietly(trip)
        val repo = signedIn()
        remote.failNextCreates = Int.MAX_VALUE

        repo.postNote("Paid the ferry")
        advanceTimeBy(Backoff.GIVE_UP_MILLIS + Backoff.MAX_MILLIS)

        val failed = repo.g1().messages.filterIsInstance<Message.Expense>().single()
        assertEquals(SyncStatus.FAILED, failed.sync)
        assertEquals("not lost", 1, db.outboxEntries().size)
        val callsWhenFailed = remote.createCalls
        advanceTimeBy(Backoff.GIVE_UP_MILLIS)
        assertEquals("a failed write waits for the user", callsWhenFailed, remote.createCalls)

        remote.failNextCreates = 0
        repo.retry(failed.id)
        runCurrent()

        assertEquals(
            SyncStatus.SYNCED,
            repo.g1().messages.filterIsInstance<Message.Expense>()[0].sync
        )
        assertEquals(1, remote.records.values.count { it is ExpenseRecord })
        assertEquals(listOf(listOf("Paid the ferry · 10 kr")), notices)
    }

    @Test
    fun aWriteThatGetsThroughFirstTime_isNotAnnounced() = runTest {
        remote.storeQuietly(trip)
        val repo = signedIn()

        repo.postNote("Hello")
        runCurrent()

        assertEquals(
            SyncStatus.SYNCED,
            repo.g1().messages.filterIsInstance<Message.Expense>()[0].sync
        )
        assertTrue(notices.isEmpty())
    }

    @Test
    fun aQueuedWriteBelongsToItsAuthor_andLogoutClearsTheCache() = runTest {
        remote.storeQuietly(trip)
        val repo = signedIn()
        remote.offline = true
        repo.postNote("Mine")
        runCurrent()

        session.value = null
        runCurrent()
        assertTrue("nothing of Peter's stays readable", db.records.value.isEmpty())
        assertEquals("but his unsent write is kept", 1, db.outboxEntries().size)

        remote.offline = false
        session.value = Session("tok2", "u2", "u2@example.com", "Sofie Lund")
        advanceTimeBy(Backoff.MAX_MILLIS)
        assertTrue(
            "Sofie never sends Peter's write",
            remote.records.values.none {
                it is ExpenseRecord
            }
        )
        assertTrue(repo.g1().messages.none { it is Message.Expense })
    }

    @Test
    fun syncState_tracksTheNetworkAndTheLastFullLoad() = runTest {
        remote.storeQuietly(trip)
        val repo = signedIn()

        assertEquals(10_000L, repo.syncState.value.lastSyncedAt)
        connectivity.online.value = false
        runCurrent()
        assertEquals(false, repo.syncState.value.online)
    }

    @Test
    fun comingBackOnline_sendsQueuedWritesWithoutWaitingForTheBackoff() = runTest {
        remote.storeQuietly(trip)
        val repo = signedIn()
        remote.offline = true
        connectivity.online.value = false
        repo.postNote("Queued")
        advanceTimeBy(60_000) // several failures: the next try is minutes away

        remote.offline = false
        connectivity.online.value = true
        runCurrent()

        assertEquals(1, remote.records.values.count { it is ExpenseRecord })
    }

    // Editing a group, reminders and the profile

    private fun OfflineGroupRepository.notes() = g1().messages.filterIsInstance<Message.Change>()

    private fun OfflineGroupRepository.reminders() =
        g1().messages.filterIsInstance<Message.Reminder>()

    @Test
    fun adminsEdit_showsAtOnceAsPending_andTheServerAppliesIt() = runTest {
        remote.storeQuietly(trip)
        val repo = signedIn(user = sofie)
        scheduler.online = false

        repo.updateGroup("g1", "Roskilde 2027", "Tent, food and beer", listOf("u2", "u3"))
        runCurrent()

        // Usable offline: the group shows the edit straight away, each change marked Pending.
        with(repo.g1()) {
            assertEquals("Roskilde 2027", name)
            assertEquals("Tent, food and beer", description)
            assertEquals(listOf("u2", "u3"), members)
        }
        assertEquals(
            listOf(
                "You renamed the group to “Roskilde 2027”",
                "You changed the description: Tent, food and beer",
                "You removed Peter"
            ),
            repo.notes().map { it.text }
        )
        assertTrue(repo.notes().all { it.sync == SyncStatus.PENDING })
        assertEquals("Roskilde 2026", (remote.records.getValue("g1") as GroupRecord).name)

        scheduler.online = true
        scheduler.syncNow()
        runCurrent()

        val onServer = remote.records.getValue("g1") as GroupRecord
        assertEquals("Roskilde 2027", onServer.name)
        assertEquals(listOf("u2", "u3"), onServer.members)
        assertEquals("Roskilde 2027", repo.g1().name)
        assertTrue(repo.notes().all { it.sync == SyncStatus.SYNCED })
        assertTrue(db.outboxEntries().isEmpty())
    }

    @Test
    fun addingSomeone_putsThemInTheGroup() = runTest {
        remote.storeQuietly(trip.copy(members = listOf("u1", "u2")))
        val repo = signedIn(user = sofie)

        repo.updateGroup("g1", trip.name, trip.description, listOf("u1", "u2", "u3"))
        runCurrent()

        assertEquals(
            listOf("u1", "u2", "u3"),
            (remote.records.getValue("g1") as GroupRecord).members
        )
        assertEquals("You added Mads", repo.notes().single().text)
    }

    @Test
    fun refusedEdit_isShownAsFailed_andTheGroupKeepsWhatTheServerHas() = runTest {
        remote.storeQuietly(trip)
        val repo = signedIn(user = sofie)
        remote.rejectWith = 400

        repo.updateGroup("g1", "Renamed", trip.description, trip.members)
        advanceTimeBy(Backoff.MAX_MILLIS)

        assertEquals("Roskilde 2026", repo.g1().name)
        val note = repo.notes().single()
        assertEquals(SyncStatus.FAILED, note.sync)

        remote.rejectWith = null
        repo.retry(note.id)
        runCurrent()

        assertEquals("Renamed", repo.g1().name)
        assertEquals(SyncStatus.SYNCED, repo.notes().single().sync)
    }

    // Editing and deleting an expense (FR-05)

    private fun OfflineGroupRepository.groceries() =
        g1().messages.filterIsInstance<Message.Expense>().singleOrNull { it.id == "e1" }

    private fun OfflineGroupRepository.editGroceries(total: Double = 600.0) = editExpense(
        "g1",
        "e1",
        "Groceries and wine",
        total,
        payer = "u1",
        participants = listOf("u1", "u2"),
        shares = null,
        date = DAY
    )

    @Test
    fun myExpenseEdit_showsAtOnceAsPending_survivesBeingOffline_andTheServerAppliesIt() = runTest {
        remote.storeQuietly(trip)
        remote.storeQuietly(expense("e1", by = "u1"))
        val repo = signedIn()
        assertEquals(300.0, Ledger.balance(repo.g1(), "u1"), 1e-9)
        remote.offline = true

        repo.editGroceries()
        runCurrent()

        // Applied here while pending: the bill and my balance change at once.
        val shown = repo.groceries()!!
        assertEquals("Groceries and wine" to 600.0, shown.title to shown.total)
        assertEquals(listOf("u1", "u2"), shown.participants)
        assertEquals(DAY, shown.date)
        assertEquals(300.0, Ledger.balance(repo.g1(), "u1"), 1e-9)
        val note = repo.notes().single()
        assertEquals("You changed “Groceries and wine” · 600 kr", note.text)
        assertEquals(SyncStatus.PENDING, note.sync)
        assertEquals(1, db.outboxEntries().size)

        remote.offline = false
        advanceTimeBy(Backoff.MAX_MILLIS)

        val sent = remote.records.values.filterIsInstance<ExpenseChangeRecord>().single()
        assertEquals(ExpenseChangeRecord.KIND_EDIT, sent.kind)
        assertEquals(60_000L, sent.amountOre)
        assertEquals(SyncStatus.SYNCED, repo.notes().single().sync)
        assertEquals(60_000L, (remote.records["e1"] as ExpenseRecord).amountOre)
        assertEquals(600.0, repo.groceries()!!.total, 1e-9)
        assertTrue(db.outboxEntries().isEmpty())
    }

    @Test
    fun deletingMyExpense_takesItOutOfTheListAndTheBalances_andShowsItsStatus() = runTest {
        remote.storeQuietly(trip)
        remote.storeQuietly(expense("e1", by = "u1"))
        val repo = signedIn()
        remote.offline = true

        repo.deleteExpense("g1", "e1")
        runCurrent()

        assertNull(repo.groceries())
        assertEquals(0.0, Ledger.balance(repo.g1(), "u1"), 1e-9)
        // The bill is gone, so its status shows as a note until the server has it.
        val note = repo.notes().single()
        assertEquals("You deleted “Groceries”", note.text)
        assertEquals(SyncStatus.PENDING, note.sync)

        remote.offline = false
        advanceTimeBy(Backoff.MAX_MILLIS)

        assertTrue((remote.records["e1"] as ExpenseRecord).deleted)
        assertNull(repo.groceries())
        assertEquals(SyncStatus.SYNCED, repo.notes().single().sync)
        assertEquals(0.0, Ledger.balance(repo.g1(), "u1"), 1e-9)
    }

    @Test
    fun anEditTheServerRefuses_isShownAsFailed_andTheBillKeepsWhatTheServerHas() = runTest {
        remote.storeQuietly(trip)
        remote.storeQuietly(expense("e1", by = "u1"))
        val repo = signedIn()
        remote.offline = true
        repo.editGroceries()
        runCurrent()
        // Meanwhile Sofie paid her share: the server will refuse the edit.
        remote.storeQuietly(PaymentRecord("p1", "g1", "e1", "u2", "u1", 15_000, created = 3_000))

        remote.offline = false
        advanceTimeBy(Backoff.MAX_MILLIS)

        val note = repo.notes().single()
        assertEquals(SyncStatus.FAILED, note.sync)
        assertEquals(450.0, repo.groceries()!!.total, 1e-9)
        assertEquals("Groceries", repo.groceries()!!.title)
        assertTrue("a refused write is never \"sent after retrying\"", notices.isEmpty())

        // Retrying won't help while the payment stands: it fails again, still visible.
        repo.retry(note.id)
        advanceTimeBy(Backoff.MAX_MILLIS)
        assertEquals(SyncStatus.FAILED, repo.notes().single().sync)
    }

    @Test
    fun anExpenseICantChange_isNotQueued() = runTest {
        remote.storeQuietly(trip)
        remote.storeQuietly(expense("e1", by = "u2"))
        remote.storeQuietly(expense("e2", by = "u1"))
        remote.storeQuietly(PaymentRecord("p1", "g1", "e2", "u2", "u1", 15_000, created = 3_000))
        remote.storeQuietly(expense("e3", by = "u1").copy(method = "wheel"))
        val repo = signedIn()

        repo.editGroceries() // Sofie's
        repo.deleteExpense("g1", "e1") // Sofie's
        repo.deleteExpense("g1", "e2") // Sofie paid her share
        repo.deleteExpense("g1", "e3") // a spin
        repo.editExpense("g1", "e2", "Free", 0.0, "u1", listOf("u1", "u2"), null, DAY)
        runCurrent()

        assertTrue(db.outboxEntries().isEmpty())
        assertEquals(3, repo.g1().messages.count { it is Message.Expense })
    }

    @Test
    fun anotherMembersEdit_ofAnExpenseImOn_isNotified_andShown() = runTest {
        remote.storeQuietly(trip)
        remote.storeQuietly(expense("e1", by = "u2"))
        val repo = signedIn()

        remote.push(
            ExpenseChangeRecord(
                "x1",
                "g1",
                "e1",
                "u2",
                ExpenseChangeRecord.KIND_EDIT,
                title = "Groceries and wine",
                amountOre = 60_000,
                date = DAY,
                payer = "u2",
                participants = listOf("u2", "u3"),
                created = 3_000
            )
        )
        runCurrent()

        // Taken off the expense: I owe nothing now, and I'm told.
        assertEquals(0.0, Ledger.balance(repo.g1(), "u1"), 1e-9)
        assertEquals("Groceries and wine", repo.groceries()!!.title)
        assertEquals(
            GroupEvent.ExpenseChanged(
                "g1",
                "Roskilde 2026",
                "Sofie",
                "Groceries and wine",
                deleted = false
            ),
            events.single()
        )
        assertEquals("Sofie changed “Groceries and wine” · 600 kr", repo.notes().single().text)

        remote.push(
            ExpenseChangeRecord(
                "x2",
                "g1",
                "e1",
                "u2",
                ExpenseChangeRecord.KIND_DELETE,
                created = 4_000
            )
        )
        runCurrent()

        assertNull(repo.groceries())
        // Not on it any more: the delete is no news for me.
        assertEquals(1, events.size)
    }

    @Test
    fun anotherMembersDelete_ofAnExpenseImOn_isNotified() = runTest {
        remote.storeQuietly(trip)
        remote.storeQuietly(expense("e1", by = "u2"))
        val repo = signedIn()

        remote.push(
            ExpenseChangeRecord(
                "x1",
                "g1",
                "e1",
                "u2",
                ExpenseChangeRecord.KIND_DELETE,
                created = 3_000
            )
        )
        runCurrent()

        assertNull(repo.groceries())
        assertEquals(0.0, Ledger.balance(repo.g1(), "u1"), 1e-9)
        assertEquals(
            GroupEvent.ExpenseChanged("g1", "Roskilde 2026", "Sofie", "Groceries", deleted = true),
            events.single()
        )
        assertEquals("Sofie deleted “Groceries”", repo.notes().single().text)
    }

    @Test
    fun someoneWhoOwesMoney_isNotRemoved_untilTheyHavePaid() = runTest {
        remote.storeQuietly(trip)
        // Peter paid 450 for three: Mads owes him 150.
        remote.storeQuietly(expense("e1", by = "u1"))
        val repo = signedIn(user = sofie)

        repo.updateGroup("g1", trip.name, trip.description, listOf("u1", "u2"))
        runCurrent()
        assertTrue("nothing is queued", db.outboxEntries().none { it.json.contains("remove") })
        assertTrue("u3" in repo.g1().members)

        remote.push(PaymentRecord("p1", "g1", "e1", "u3", "u1", 15_000, created = 3_000))
        runCurrent()
        repo.updateGroup("g1", trip.name, trip.description, listOf("u1", "u2"))
        advanceTimeBy(Backoff.MAX_MILLIS)

        assertFalse("u3" in repo.g1().members)
        assertEquals(
            GroupChangeRecord.KIND_REMOVE,
            remote.records.values.filterIsInstance<GroupChangeRecord>().single().kind
        )
    }

    @Test
    fun aRemovalTheServerRefuses_isShownAsFailed_andTheMemberStays() = runTest {
        remote.storeQuietly(trip)
        val repo = signedIn(user = sofie)
        // Mads looks settled here, but the server knows of a bill this phone hasn't seen.
        remote.rejectWith = 400

        repo.updateGroup("g1", trip.name, trip.description, listOf("u1", "u2"))
        advanceTimeBy(Backoff.MAX_MILLIS)

        assertTrue("a refused removal is not applied", "u3" in repo.g1().members)
        val note = repo.notes().single()
        assertEquals("You removed Mads", note.text)
        assertEquals(SyncStatus.FAILED, note.sync)
    }

    @Test
    fun onlyTheAdminCanEdit() = runTest {
        remote.storeQuietly(trip)
        val repo = signedIn()

        repo.updateGroup("g1", "Mine now", "", listOf("u1"))
        runCurrent()

        assertTrue(db.outboxEntries().isEmpty())
        assertEquals(0, remote.createCalls)
        assertEquals("Roskilde 2026", repo.g1().name)
    }

    @Test
    fun anotherAdminsEdit_isAppliedLive_andNotified() = runTest {
        remote.storeQuietly(trip)
        val repo = signedIn()

        remote.push(
            GroupChangeRecord("c1", "g1", "u2", GroupChangeRecord.KIND_NAME, "Lisbon", "", 3_000)
        )
        runCurrent()

        assertEquals("Lisbon", repo.g1().name)
        assertEquals("Sofie renamed the group to “Lisbon”", repo.notes().single().text)
        // FR-05-A, under the group's name from before the change.
        assertEquals(
            GroupEvent.GroupChanged("g1", "Roskilde 2026", "Sofie renamed the group to “Lisbon”"),
            events.single()
        )
    }

    @Test
    fun beingRemoved_dropsTheGroupAndSaysWho() = runTest {
        remote.storeQuietly(trip)
        val repo = signedIn()

        remote.push(
            GroupChangeRecord(
                "c1",
                "g1",
                "u2",
                GroupChangeRecord.KIND_REMOVE,
                "Peter Hansen",
                "u1",
                3_000
            )
        )
        runCurrent()

        assertNull(repo.group("g1"))
        assertEquals(GroupEvent.RemovedFromGroup("g1", "Roskilde 2026", "Sofie"), events.single())
    }

    private val day = ReminderLimit.WINDOW_MILLIS

    @Test
    fun aReminderStillInTheOutbox_countsTowardsTheDailyLimit_evenAfterARestart() = runTest {
        remote.storeQuietly(trip)
        remote.storeQuietly(expense("e1", by = "u2"))
        val run1 = Job()
        val repo = signedIn(user = sofie, process = CoroutineScope(coroutineContext + run1))
        remote.offline = true

        repo.remind("g1", "u1")
        runCurrent()
        repo.remind("g1", "u1")
        runCurrent()
        assertEquals("only one is queued", 1, db.outboxEntries().size)

        // The app is killed and started again, still offline: the queued one still counts.
        run1.cancel()
        val again = signedIn(user = sofie)
        again.remind("g1", "u1")
        runCurrent()
        assertEquals(1, db.outboxEntries().size)

        // Another debtor isn't affected.
        again.remind("g1", "u3")
        runCurrent()
        assertEquals(2, db.outboxEntries().size)
    }

    @Test
    fun aDayLater_IMayRemindAgain() = runTest {
        remote.storeQuietly(trip)
        remote.storeQuietly(expense("e1", by = "u2"))
        val repo = signedIn(user = sofie)

        repo.remind("g1", "u1")
        runCurrent()
        advanceTimeBy(day - 1)
        repo.remind("g1", "u1")
        runCurrent()
        assertEquals(1, remote.records.values.count { it is ReminderRecord })

        advanceTimeBy(1)
        repo.remind("g1", "u1")
        advanceTimeBy(Backoff.MAX_MILLIS)
        assertEquals(2, remote.records.values.count { it is ReminderRecord })
    }

    @Test
    fun aReminderTheServerRefused_doesNotCount_soICanSendAnother() = runTest {
        remote.storeQuietly(trip)
        remote.storeQuietly(expense("e1", by = "u2"))
        val repo = signedIn(user = sofie)
        remote.rejectWith = 400

        repo.remind("g1", "u1")
        advanceTimeBy(Backoff.MAX_MILLIS)
        val refused = repo.reminders().single()
        assertEquals(SyncStatus.FAILED, refused.sync)
        assertNull("a refused reminder doesn't hold the button", repo.g1().reminded["u1"])

        remote.rejectWith = null
        repo.remind("g1", "u1")
        advanceTimeBy(Backoff.MAX_MILLIS)
        assertEquals(1, remote.records.values.count { it is ReminderRecord })
        assertTrue(repo.g1().reminded.containsKey("u1"))
    }

    @Test
    fun reminder_isQueuedWhileOffline_andTheDebtorIsNotified() = runTest {
        remote.storeQuietly(trip)
        // Sofie paid 450 for three: Peter and Mads owe her 150 each.
        remote.storeQuietly(expense("e1", by = "u2"))
        val repo = signedIn(user = sofie)
        remote.offline = true

        repo.remind("g1", "u1")
        runCurrent()

        val reminder = repo.reminders().single()
        assertEquals(Triple("u2", "u1", 150.0), Triple(reminder.from, reminder.to, reminder.amount))
        assertEquals(SyncStatus.PENDING, reminder.sync)
        assertTrue(repo.g1().reminded.containsKey("u1"))

        remote.offline = false
        advanceTimeBy(Backoff.MAX_MILLIS)

        val sent = remote.records.values.filterIsInstance<ReminderRecord>().single()
        assertEquals(15_000L, sent.amountOre)
        assertEquals("u1", sent.to)
        assertEquals(SyncStatus.SYNCED, repo.reminders().single().sync)
        assertEquals(listOf(listOf("Reminder to Peter · 150 kr")), notices)
    }

    @Test
    fun receivedReminder_isNotified_andNothingOwedMeansNoReminder() = runTest {
        remote.storeQuietly(trip)
        remote.storeQuietly(expense("e1", by = "u2"))
        val repo = signedIn()

        remote.push(ReminderRecord("r1", "g1", "u2", "u1", 15_000, 3_000))
        runCurrent()

        assertEquals(GroupEvent.Reminder("g1", "Roskilde 2026", "Sofie", "150 kr"), events.single())
        val received = repo.reminders().single()
        assertEquals(Triple("u2", "u1", 150.0), Triple(received.from, received.to, received.amount))

        // Peter owes Mads nothing, so there is nothing to remind him of.
        repo.remind("g1", "u3")
        runCurrent()
        assertTrue(db.outboxEntries().isEmpty())
    }

    // Chat

    private fun OfflineGroupRepository.chat() = g1().messages.filterIsInstance<Message.Text>()

    @Test
    fun myMessage_showsAtOnceAsPending_offline_andIsSentOnceOnline() = runTest {
        remote.storeQuietly(trip)
        val repo = signedIn()
        remote.offline = true

        repo.sendText("g1", "  Tent is packed  ")
        repo.sendText("g1", "   ")
        runCurrent()

        val pending = repo.chat().single()
        assertEquals("Tent is packed" to "u1", pending.text to pending.from)
        assertEquals(SyncStatus.PENDING, pending.sync)
        assertEquals("a blank one is not sent", 1, db.outboxEntries().size)

        remote.offline = false
        advanceTimeBy(Backoff.MAX_MILLIS)

        val sent = remote.records.values.filterIsInstance<MessageRecord>().single()
        assertEquals(
            Triple(pending.id, "g1", "Tent is packed"),
            Triple(sent.id, sent.group, sent.text)
        )
        assertEquals(SyncStatus.SYNCED, repo.chat().single().sync)
        assertTrue(db.outboxEntries().isEmpty())
    }

    @Test
    fun aMessageTheServerRefuses_isShownAsFailed_andCanBeRetried() = runTest {
        remote.storeQuietly(trip)
        val repo = signedIn()
        remote.rejectWith = 400

        repo.sendText("g1", "Hello")
        advanceTimeBy(Backoff.MAX_MILLIS)

        val failed = repo.chat().single()
        assertEquals(SyncStatus.FAILED, failed.sync)
        remote.rejectWith = null
        repo.retry(failed.id)
        runCurrent()
        assertEquals(SyncStatus.SYNCED, repo.chat().single().sync)
    }

    @Test
    fun othersMessages_showInOrder_countAsUnread_andAreReadOffline() = runTest {
        remote.storeQuietly(trip)
        remote.storeQuietly(expense("e1", by = "u2", created = 2_000))
        val firstRun = Job()
        val repo = signedIn(process = CoroutineScope(coroutineContext + firstRun))

        remote.push(MessageRecord("m1", "g1", "u2", "I paid for the tent", created = 3_000))
        runCurrent()

        val last = repo.g1().messages.last() as Message.Text
        assertEquals("u2" to "I paid for the tent", last.from to last.text)
        assertEquals(1, repo.g1().unread)
        assertTrue("not a notification", events.isEmpty())

        remote.offline = true
        firstRun.cancel()
        val after = signedIn()
        assertEquals("I paid for the tent", after.chat().single().text)
    }

    // Server-backed wheel (FR-07)

    private fun OfflineGroupRepository.askToSpin() =
        requestSpin("g1", "Firewood", 300.0, listOf("u1", "u2", "u3"), null, date = DAY)

    private fun OfflineGroupRepository.spins() = g1().messages.filterIsInstance<Message.Spin>()

    private fun sofiesSpin() = SpinRecord(
        id = "sp1",
        group = "g1",
        creator = "u2",
        title = "Firewood",
        amountOre = 30_000,
        date = DAY,
        participants = listOf("u1", "u2", "u3"),
        shares = mapOf("u1" to 15_000L, "u2" to 10_000L, "u3" to 5_000L),
        created = 3_000
    )

    @Test
    fun mySpinRequest_showsAtOnceAsPending_offline_countsInNoBalance_andIsSentOnceOnline() =
        runTest {
            remote.storeQuietly(trip)
            remote.storeQuietly(expense("e1", by = "u2"))
            val repo = signedIn()
            val before = Ledger.debts(repo.g1())
            remote.offline = true

            repo.askToSpin()
            runCurrent()

            val spin = repo.spins().single()
            assertEquals(SyncStatus.PENDING, spin.sync)
            assertEquals(SpinStatus.PENDING, spin.status)
            assertEquals(listOf("u2", "u3"), spin.waitingFor)
            assertEquals("not until it is decided", before, Ledger.debts(repo.g1()))
            assertEquals(1, db.outboxEntries().size)

            remote.offline = false
            advanceTimeBy(Backoff.MAX_MILLIS)

            val sent = remote.records.values.filterIsInstance<SpinRecord>().single()
            assertEquals(spin.id, sent.id)
            assertEquals(SpinRecord.STATUS_PENDING to "", sent.status to sent.winner)
            assertEquals(SyncStatus.SYNCED, repo.spins().single().sync)
            assertTrue("sent once", db.outboxEntries().isEmpty())
        }

    @Test
    fun aSpinRequestTheServerRefuses_isShownAsFailed_andCanBeRetried() = runTest {
        remote.storeQuietly(trip)
        val repo = signedIn()
        remote.rejectWith = 400

        repo.askToSpin()
        advanceTimeBy(Backoff.MAX_MILLIS)

        val failed = repo.spins().single()
        assertEquals(SyncStatus.FAILED, failed.sync)
        remote.rejectWith = null
        repo.retry(failed.id)
        runCurrent()
        assertEquals(SyncStatus.SYNCED, repo.spins().single().sync)
    }

    @Test
    fun someonesSpin_asksMe_myAnswerCountsWhilePending_andARefusedOneDoesnt() = runTest {
        remote.storeQuietly(trip)
        val repo = signedIn()

        remote.push(sofiesSpin())
        runCurrent()

        val asked = events.filterIsInstance<GroupEvent.SpinRequested>().single()
        assertEquals("Sofie" to "Firewood", asked.by to asked.title)
        val spin = repo.spins().single()
        assertEquals("the segments are the shares", listOf(0.5, 1.0 / 3, 1.0 / 6), spin.weights)
        assertEquals(mapOf("u2" to true), spin.answers)

        remote.offline = true
        repo.answerSpin("g1", "sp1", accept = true)
        runCurrent()
        assertEquals("pending, it counts", true, repo.spins().single().answers["u1"])
        assertEquals(SyncStatus.PENDING, repo.spins().single().myAnswerSync)

        remote.offline = false
        remote.rejectWith = 400
        advanceTimeBy(Backoff.MAX_MILLIS)
        val refused = repo.spins().single()
        assertEquals(SyncStatus.FAILED, refused.myAnswerSync)
        assertNull("refused, it doesn't", refused.answers["u1"])
        assertEquals(listOf("u1", "u3"), refused.waitingFor)

        remote.rejectWith = null
        repo.retry(refused.myAnswerId!!)
        runCurrent()
        val answer = remote.records.values.filterIsInstance<SpinResponseRecord>().single()
        assertEquals(Triple("sp1", "u1", true), Triple(answer.spin, answer.user, answer.accept))
        assertNull("through: nothing left to show", repo.spins().single().myAnswerSync)
        assertEquals(true, repo.spins().single().answers["u1"])

        repo.answerSpin("g1", "sp1", accept = false)
        runCurrent()
        assertEquals("one answer each", 1, remote.records.values.count { it is SpinResponseRecord })
    }

    @Test
    fun theServersDraw_becomesTheBill_andEveryoneHearsWhoPays_once() = runTest {
        remote.storeQuietly(trip)
        val repo = signedIn()
        remote.push(sofiesSpin())
        runCurrent()
        events.clear()

        remote.decideSpin("sp1", winner = "u3")
        runCurrent()

        assertTrue("decided, it is no request", repo.spins().isEmpty())
        val bill = repo.g1().messages.filterIsInstance<Message.Expense>().single()
        assertEquals("sp1" to "u3", bill.id to bill.payer)
        assertEquals(PayMethod.WHEEL, bill.method)
        assertEquals(SpinStatus.DRAWN, bill.spin!!.status)
        assertEquals("u3", bill.spin!!.winner)
        assertEquals(150.0, Ledger.debts(repo.g1()).single { it.from == "u1" }.amount, 1e-9)
        val result = events.single() as GroupEvent.WheelResult
        assertEquals("Mads" to "Firewood", result.payer to result.title)
        assertEquals("not a new-expense notice too", 1, events.size)

        // A reload (reconnect) doesn't announce it again.
        remote.disconnect()
        advanceTimeBy(4_001)
        assertEquals(1, events.size)
    }

    @Test
    fun mySpin_decidedWhileTheAppWasClosed_isAnnouncedOnTheNextLoad_andReadOfflineAfter() =
        runTest {
            remote.storeQuietly(trip)
            val firstRun = Job()
            val repo = signedIn(process = CoroutineScope(coroutineContext + firstRun))
            repo.askToSpin()
            advanceTimeBy(Backoff.MAX_MILLIS)
            val id = repo.spins().single().id
            firstRun.cancel()

            remote.decideSpin(id, winner = null, decliner = "u2", quietly = true)
            val second = Job()
            signedIn(process = CoroutineScope(coroutineContext + second))
            val fell = events.filterIsInstance<GroupEvent.SpinFellBack>().single()
            assertEquals(
                Triple("Sofie", "You", "Firewood"),
                Triple(fell.decliner, fell.payer, fell.title)
            )
            second.cancel()

            remote.offline = true
            val offline = signedIn()
            val bill = offline.g1().messages.filterIsInstance<Message.Expense>().single()
            assertEquals(PayMethod.EVEN to "u1", bill.method to bill.payer)
            assertEquals(SpinStatus.FALLBACK to "u2", bill.spin!!.status to bill.spin!!.decliner)
        }

    @Test
    fun theOneWhoSaidNo_isNotToldWhatTheyDid() = runTest {
        remote.storeQuietly(trip)
        val repo = signedIn()
        remote.push(sofiesSpin())
        runCurrent()
        repo.answerSpin("g1", "sp1", accept = false)
        runCurrent()
        events.clear()

        remote.decideSpin("sp1", winner = null, decliner = "u1")
        runCurrent()

        assertTrue(events.toString(), events.isEmpty())
        assertEquals("u2", repo.g1().messages.filterIsInstance<Message.Expense>().single().payer)
    }

    // Profile photo (FR-01-B)

    @Test
    fun myNewPhoto_showsAtOnceFromThePhone_asPending_andUploadsOnceOnline() = runTest {
        remote.storeQuietly(trip)
        val repo = signedIn()
        remote.offline = true

        repo.setProfilePhoto("/data/photos/new.jpg")
        runCurrent()

        assertEquals("file:///data/photos/new.jpg", repo.profile.value.photoUri)
        assertEquals("file:///data/photos/new.jpg", repo.person("u1").photoUri)
        assertEquals(SyncStatus.PENDING, repo.profile.value.photoSync)
        assertEquals(1, db.outboxEntries().size)

        remote.offline = false
        advanceTimeBy(Backoff.MAX_MILLIS)

        val sent = remote.records.values.filterIsInstance<ProfilePhotoRecord>().single()
        assertEquals("u1", sent.user)
        assertEquals(
            "uploaded from the phone's copy",
            "/data/photos/new.jpg",
            remote.uploadedFrom[sent.id]
        )
        assertEquals("https://pb.test/${sent.id}/photo_${sent.id}.jpg", repo.profile.value.photoUri)
        assertEquals(SyncStatus.SYNCED, repo.profile.value.photoSync)
        assertNull(repo.profile.value.photoChangeId)
    }

    @Test
    fun aPhotoTheServerRefuses_isShownAsFailed_notShown_andCanBeRetried() = runTest {
        remote.storeQuietly(trip)
        val repo = signedIn()
        remote.rejectWith = 400

        repo.setProfilePhoto("/data/photos/big.jpg")
        advanceTimeBy(Backoff.MAX_MILLIS)

        assertEquals(SyncStatus.FAILED, repo.profile.value.photoSync)
        assertNull("a refused photo isn't shown, as for any edit", repo.profile.value.photoUri)
        val id = repo.profile.value.photoChangeId!!

        remote.rejectWith = null
        repo.retry(id)
        runCurrent()

        assertEquals(SyncStatus.SYNCED, repo.profile.value.photoSync)
        assertEquals("https://pb.test/$id/photo_$id.jpg", repo.profile.value.photoUri)
    }

    @Test
    fun othersPhotos_showInTheGroup_theirLatestOne() = runTest {
        remote.storeQuietly(trip)
        remote.storeQuietly(ProfilePhotoRecord("ph1", "u2", file = "old.jpg", created = 2_000))
        val repo = signedIn()
        assertEquals("https://pb.test/ph1/old.jpg", repo.person("u2").photoUri)

        remote.push(ProfilePhotoRecord("ph2", "u2", file = "new.jpg", created = 3_000))
        runCurrent()

        assertEquals("https://pb.test/ph2/new.jpg", repo.person("u2").photoUri)
        assertNull("Mads has none", repo.person("u3").photoUri)
        assertTrue("a photo is no event", events.isEmpty())
    }

    @Test
    fun profileChange_showsAtOnce_andReachesTheServer() = runTest {
        remote.storeQuietly(trip)
        val repo = signedIn()
        assertEquals("Peter Hansen", repo.profile.value.name)
        remote.offline = true

        repo.updateProfile("Peter H. Jensen", "+4512121212")
        runCurrent()

        with(repo.profile.value) {
            assertEquals("Peter H. Jensen", name)
            assertEquals("+4512121212", phone)
            assertEquals(SyncStatus.PENDING, sync)
        }
        assertEquals("Peter", repo.person("u1").shortName)
        assertEquals("Peter H. Jensen", repo.person("u1").fullName)

        remote.offline = false
        advanceTimeBy(Backoff.MAX_MILLIS)

        assertEquals("Peter H. Jensen", remote.users.single { it.id == "u1" }.name)
        assertEquals(SyncStatus.SYNCED, repo.profile.value.sync)
        assertNull(repo.profile.value.changeId)
        assertEquals(1, remote.records.values.count { it is ProfileChangeRecord })
    }

    @Test
    fun refusedProfileChange_isFailed_andCanBeRetried() = runTest {
        remote.storeQuietly(trip)
        val repo = signedIn()
        // e.g. someone else already has that phone number
        remote.rejectWith = 400

        repo.updateProfile("Peter Hansen", "+4520000002")
        advanceTimeBy(Backoff.MAX_MILLIS)

        val failed = repo.profile.value
        assertEquals(SyncStatus.FAILED, failed.sync)
        assertEquals("a refusal is not retried automatically", 1, remote.createCalls)

        remote.rejectWith = null
        repo.retry(failed.changeId!!)
        runCurrent()

        assertEquals(SyncStatus.SYNCED, repo.profile.value.sync)
        assertFalse(db.outboxEntries().any())
    }

    @Test
    fun anExpenseDate_isSentApartFromTheCreatedTime_andSurvivesBeingOffline() = runTest {
        remote.storeQuietly(trip)
        val repo = signedIn()
        remote.offline = true
        connectivity.online.value = false
        val threeDaysBefore = DAY - 3 * ExpenseDate.DAY_MILLIS
        val postedAt = clock()

        repo.postExpense(
            "g1",
            "Ferry",
            300.0,
            "u1",
            PayMethod.EVEN,
            listOf("u1", "u2"),
            null,
            date = threeDaysBefore
        )
        advanceTimeBy(20_000)

        // Offline: it shows with its day, Pending, from the outbox.
        val pending = repo.g1().messages.filterIsInstance<Message.Expense>().single()
        assertEquals(SyncStatus.PENDING, pending.sync)
        assertEquals(threeDaysBefore, pending.date)
        assertTrue(remote.records.values.none { it is ExpenseRecord })

        remote.offline = false
        connectivity.online.value = true
        runCurrent()

        val sent = remote.records.values.filterIsInstance<ExpenseRecord>().single()
        assertEquals(threeDaysBefore, sent.date)
        assertEquals("created is when it was added", postedAt, sent.created)
        val synced = repo.g1().messages.filterIsInstance<Message.Expense>().single()
        assertEquals(SyncStatus.SYNCED, synced.sync)
        assertEquals(threeDaysBefore, synced.date)
    }

    @Test
    fun anExpenseFromBeforeExpenseDates_showsTheDayItWasCreated() = runTest {
        remote.storeQuietly(trip)
        // Saved before FR-03: the date is the moment it was created, not a day.
        remote.storeQuietly(expense("e1", by = "u2", created = DAY + 5 * 60 * 60 * 1_000L))
        val repo = signedIn()

        val bill = repo.g1().messages.filterIsInstance<Message.Expense>().single()
        assertEquals(ExpenseDate.day(DAY + 5 * 60 * 60 * 1_000L), bill.date)
    }

    // Jackpot (FR-07)

    /** Roskilde with a full 30 kr pot, all of it Sofie's. */
    private val fullPot = trip.copy(
        jackpotMaxOre = 3_000,
        jackpotPotOre = 3_000,
        jackpotShares = mapOf("u2" to 3_000L)
    )

    @Test
    fun theAdminTurnsOnTheJackpot_shownAtOnceWhilePending_offline_thenTheServerHasIt() = runTest {
        remote.storeQuietly(trip)
        val repo = signedIn(sofie)
        remote.offline = true

        repo.setJackpot("g1", 500.0)
        runCurrent()

        assertEquals(500.0, repo.g1().jackpot!!.max, 1e-9)
        val note = repo.notes().single()
        assertEquals("You set the jackpot to 500 kr" to SyncStatus.PENDING, note.text to note.sync)
        assertEquals(1, db.outboxEntries().size)

        remote.offline = false
        advanceTimeBy(Backoff.MAX_MILLIS)

        assertEquals(50_000L, (remote.records["g1"] as GroupRecord).jackpotMaxOre)
        assertEquals(SyncStatus.SYNCED, repo.notes().single().sync)
        assertEquals(500.0, repo.g1().jackpot!!.max, 1e-9)
    }

    @Test
    fun aJackpotChangeTheServerRefuses_isFailed_notApplied_andCanBeRetried() = runTest {
        remote.storeQuietly(trip)
        val repo = signedIn(sofie)
        remote.rejectWith = 400

        repo.setJackpot("g1", 500.0)
        advanceTimeBy(Backoff.MAX_MILLIS)

        assertEquals(SyncStatus.FAILED, repo.notes().single().sync)
        assertNull("a refused edit isn't applied", repo.g1().jackpot)

        remote.rejectWith = null
        repo.retry(repo.notes().single().id)
        runCurrent()
        assertEquals(500.0, repo.g1().jackpot!!.max, 1e-9)
    }

    @Test
    fun onlyTheAdmin_andNeverBelowThePot_orOffWhileItHoldsMoney() = runTest {
        remote.storeQuietly(fullPot)
        val firstRun = Job()
        val member = signedIn(process = CoroutineScope(coroutineContext + firstRun))
        member.setJackpot("g1", 100.0)
        runCurrent()
        assertTrue("not the admin", db.outboxEntries().isEmpty())
        firstRun.cancel()

        val admin = signedIn(sofie)
        admin.setJackpot("g1", 20.0)
        admin.setJackpot("g1", 0.0)
        runCurrent()
        assertTrue("the pot holds 30 kr", db.outboxEntries().isEmpty())
    }

    @Test
    fun aPaidShareFillsThePot_asTheServerCountsIt_andItReadsOfflineAfterARestart() = runTest {
        remote.storeQuietly(trip.copy(jackpotMaxOre = 50_000))
        remote.storeQuietly(expense("e1", by = "u2"))
        val firstRun = Job()
        val repo = signedIn(process = CoroutineScope(coroutineContext + firstRun))

        repo.pay("g1", "e1", "u1")
        advanceTimeBy(Backoff.MAX_MILLIS)

        val pot = repo.g1().jackpot!!
        assertEquals("10% of my 150 kr", 15.0, pot.pot, 1e-9)
        assertEquals(15.0, pot.contributionOf("u1"), 1e-9)
        assertFalse(pot.full)
        firstRun.cancel()

        remote.offline = true
        val offline = signedIn()
        assertEquals(15.0, offline.g1().jackpot!!.pot, 1e-9)
    }

    @Test
    fun myReady_isPendingOffline_counts_andIsSentOnce() = runTest {
        // Activity is read mid-test, so its view model needs Main until the end.
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        try {
            readyOfflineThenSent()
        } finally {
            Dispatchers.resetMain()
        }
    }

    private fun TestScope.readyOfflineThenSent() {
        remote.storeQuietly(fullPot)
        val repo = signedIn()
        remote.offline = true

        repo.readyForJackpot("g1")
        runCurrent()

        val pot = repo.g1().jackpot!!
        assertEquals(setOf("u1"), pot.ready)
        assertEquals(SyncStatus.PENDING, pot.myReadySync)
        val activity = ActivityViewModel(repo, clock = { clock() }).uiState.value
        val mine = activity.items.single { it.id == pot.myReadyId }
        assertEquals("Activity shows it too", SyncStatus.PENDING, mine.sync)

        remote.offline = false
        advanceTimeBy(Backoff.MAX_MILLIS)

        val sent = remote.records.values.filterIsInstance<JackpotReadyRecord>().single()
        assertEquals(Triple("g1", "u1", 0), Triple(sent.group, sent.user, sent.round))
        assertNull("through: nothing left to show", repo.g1().jackpot!!.myReadySync)
        assertEquals(setOf("u1"), repo.g1().jackpot!!.ready)

        repo.readyForJackpot("g1")
        runCurrent()
        assertEquals("once each", 1, remote.records.values.count { it is JackpotReadyRecord })
    }

    @Test
    fun aReadyTheServerRefuses_isFailed_doesntCount_andCanBeRetried() = runTest {
        remote.storeQuietly(fullPot)
        val repo = signedIn()
        remote.rejectWith = 400

        repo.readyForJackpot("g1")
        advanceTimeBy(Backoff.MAX_MILLIS)

        val refused = repo.g1().jackpot!!
        assertEquals(SyncStatus.FAILED, refused.myReadySync)
        assertTrue("refused, it doesn't count", refused.ready.isEmpty())

        remote.rejectWith = null
        repo.retry(refused.myReadyId!!)
        runCurrent()
        assertEquals(setOf("u1"), repo.g1().jackpot!!.ready)
        assertNull(repo.g1().jackpot!!.myReadySync)
    }

    @Test
    fun theServersJackpotDraw_isABillPaidByTheWinner_andEveryoneHears_theWinnerToo() = runTest {
        remote.storeQuietly(fullPot)
        val repo = signedIn()

        remote.drawJackpot("g1", winner = "u1")
        runCurrent()

        val bill = repo.g1().messages.filterIsInstance<Message.Expense>().single()
        assertEquals(PayMethod.JACKPOT to "u1", bill.method to bill.payer)
        assertEquals(SpinStatus.DRAWN to "u1", bill.spin!!.status to bill.spin!!.winner)
        assertEquals("everyone had the same chance", listOf(1.0, 1.0, 1.0), bill.spin!!.weights)
        assertFalse("a win can't be edited", bill.editableBy("u1"))
        val debt = Ledger.debts(repo.g1()).single()
        assertEquals(
            "Sofie sends what she put in",
            Triple("u2", "u1", 30.0),
            Triple(debt.from, debt.to, debt.amount)
        )
        assertEquals(
            listOf(GroupEvent.JackpotWon("g1", "Roskilde 2026", "You", "30 kr")),
            events
        )
        val emptied = repo.g1().jackpot!!
        assertEquals(
            Triple(0.0, 1, emptySet<String>()),
            Triple(emptied.pot, emptied.round, emptied.ready)
        )
    }

    @Test
    fun someoneWithMoneyInThePot_isNotRemoved() = runTest {
        remote.storeQuietly(fullPot.copy(admin = "u1", jackpotShares = mapOf("u3" to 3_000L)))
        val repo = signedIn()

        repo.updateGroup("g1", "Roskilde 2026", "Tent and food", listOf("u1", "u2"))
        runCurrent()

        assertTrue(db.outboxEntries().isEmpty())
        assertTrue("u3" in repo.g1().members)
    }

    // Deleting a group: the admin, once everyone is settled up

    @Test
    fun theAdminDeletesASettledGroup_hiddenAtOnceWhilePending_offline_thenGone() = runTest {
        remote.storeQuietly(trip)
        val repo = signedIn(sofie)
        remote.offline = true

        repo.deleteGroup("g1")
        runCurrent()

        val g = repo.g1()
        assertEquals("hidden from Home while it's on its way", SyncStatus.PENDING, g.deleting)
        val note = repo.notes().single()
        assertEquals("You deleted the group" to SyncStatus.PENDING, note.text to note.sync)
        assertEquals(1, db.outboxEntries().size)

        remote.offline = false
        advanceTimeBy(Backoff.MAX_MILLIS)

        assertNull("the server hid it", remote.records["g1"])
        assertNull(repo.group("g1"))
        assertTrue(db.outboxEntries().isEmpty())
    }

    @Test
    fun aDeleteTheServerRefuses_bringsTheGroupBack_withTheDeleteFailed() = runTest {
        remote.storeQuietly(trip)
        val repo = signedIn(sofie)
        remote.rejectWith = 400

        repo.deleteGroup("g1")
        advanceTimeBy(Backoff.MAX_MILLIS)

        assertNull("back on Home", repo.g1().deleting)
        assertEquals(SyncStatus.FAILED, repo.notes().single().sync)

        remote.rejectWith = null
        repo.retry(repo.notes().single().id)
        runCurrent()
        assertNull(repo.group("g1"))
    }

    @Test
    fun onlyTheAdmin_andOnlyOnceEveryoneIsSettledUp_deletesTheGroup() = runTest {
        remote.storeQuietly(trip)
        remote.storeQuietly(expense("e1", by = "u2"))
        val firstRun = Job()
        val member = signedIn(process = CoroutineScope(coroutineContext + firstRun))
        member.deleteGroup("g1")
        runCurrent()
        assertTrue("not the admin", db.outboxEntries().isEmpty())
        firstRun.cancel()

        val admin = signedIn(sofie)
        admin.deleteGroup("g1")
        runCurrent()
        assertTrue("Peter and Mads still owe Sofie", db.outboxEntries().isEmpty())
        assertNull(admin.g1().deleting)
    }

    @Test
    fun theAdminDeletingTheGroup_dropsItForTheOthers_andSaysWho() = runTest {
        remote.storeQuietly(trip)
        val repo = signedIn()

        remote.push(
            GroupChangeRecord("c1", "g1", "u2", GroupChangeRecord.KIND_DELETE, "", "", 3_000)
        )
        runCurrent()

        assertNull(repo.group("g1"))
        assertEquals(GroupEvent.GroupDeleted("g1", "Roskilde 2026", "Sofie"), events.single())
    }

    @Test
    fun aGroupDeletedWhileIWasAway_isGoneAfterTheReload_andStillNotified() = runTest {
        remote.storeQuietly(trip)
        val firstRun = Job()
        signedIn(process = CoroutineScope(coroutineContext + firstRun))
        firstRun.cancel()
        remote.storeQuietly(
            GroupChangeRecord("c1", "g1", "u2", GroupChangeRecord.KIND_DELETE, "", "", 3_000)
        )
        remote.records.remove("g1")

        val repo = signedIn()

        assertNull(repo.group("g1"))
        assertEquals(GroupEvent.GroupDeleted("g1", "Roskilde 2026", "Sofie"), events.single())
    }

    @Test
    fun aNewGroupWithAJackpot_sendsTheGroupFirst_thenTheJackpot() = runTest {
        val repo = signedIn(sofie)
        remote.offline = true

        val id = repo.createGroup("Padel", "", null, listOf("u1"), jackpotMax = 200.0)
        runCurrent()

        assertEquals(200.0, repo.group(id)!!.jackpot!!.max, 1e-9)
        assertEquals(2, db.outboxEntries().size)

        remote.offline = false
        advanceTimeBy(Backoff.MAX_MILLIS)

        assertEquals(20_000L, (remote.records.getValue(id) as GroupRecord).jackpotMaxOre)
        assertTrue(db.outboxEntries().isEmpty())
    }
}

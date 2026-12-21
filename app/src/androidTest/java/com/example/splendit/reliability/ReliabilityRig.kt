package com.example.splendit.reliability

import android.Manifest
import android.app.NotificationManager
import android.os.Build
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import androidx.work.WorkManager
import com.example.splendit.SplenditApplication
import com.example.splendit.auth.Session
import com.example.splendit.data.OfflineGroupRepository
import com.example.splendit.data.local.CachedRecord
import com.example.splendit.data.local.CachedUser
import com.example.splendit.data.local.SpentItDatabase
import com.example.splendit.data.model.Message
import com.example.splendit.data.model.SyncStatus
import com.example.splendit.data.remote.GroupRecord
import com.example.splendit.data.remote.RecordJson
import com.example.splendit.data.remote.UserRecord
import com.example.splendit.data.sync.FixedConnectivity
import com.example.splendit.data.sync.OutboxSyncer
import com.example.splendit.data.sync.WorkManagerSyncScheduler
import com.example.splendit.notifications.AndroidSyncNotifier
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.rules.ExternalResource

/**
 * The real offline stack on a device: Room on disk, WorkManager, [SyncWorker][
 * com.example.splendit.data.sync.SyncWorker] and the system notification. Only the server is
 * scripted ([remote]) and the clock can be moved forward ([skewMillis]).
 *
 * The app's container is pointed at this database and server, so the worker that WorkManager
 * starts sends through them.
 */
class ReliabilityRig(
    /** For a UI test: the session the app is signed in with. */
    private val session: MutableStateFlow<Session?> = MutableStateFlow(null),
    /**
     * For a UI test: start offline with the trip already cached, and give the repository to
     * the app before the activity starts. Declare the rule after `FakeAuthRule`.
     */
    private val offlineApp: Boolean = false
) : ExternalResource() {
    private val app = ApplicationProvider.getApplicationContext<SplenditApplication>()
    private val container = app.container

    val me = UserRecord(ME, "Peter Hansen", "+4511111111")
    val sofie = UserRecord("u2", "Sofie Lund", "+4520000002")
    val trip = GroupRecord("g1", "Roskilde 2026", "Tent and food", "u2", listOf(ME, "u2"), 1_000)

    val remote = ScriptedRemote(listOf(me, sofie))
    val connectivity = FixedConnectivity(online = true)

    @Volatile var skewMillis = 0L
    private val clock = { System.currentTimeMillis() + skewMillis }

    lateinit var db: SpentItDatabase
        private set
    lateinit var repository: OfflineGroupRepository
        private set
    private var scope: CoroutineScope? = null

    private val notifications = app.getSystemService(NotificationManager::class.java)

    override fun before() {
        cancelWork()
        app.deleteDatabase(DB_NAME)
        db = SpentItDatabase.open(app, DB_NAME)
        notifications.cancel(AndroidSyncNotifier.NOTIFICATION_ID)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            InstrumentationRegistry.getInstrumentation().uiAutomation.grantRuntimePermission(
                app.packageName,
                Manifest.permission.POST_NOTIFICATIONS
            )
        }
        if (offlineApp) {
            remote.offline = true
            connectivity.online.value = false
            seedCache(syncedAt = System.currentTimeMillis() - 60 * 60_000)
            container.groupRepository = start()
        }
    }

    override fun after() {
        cancelWork()
        stopProcess()
        db.close()
        app.deleteDatabase(DB_NAME)
    }

    /** What the phone had loaded before: the trip and its members, synced at [syncedAt]. */
    fun seedCache(syncedAt: Long) = runBlocking {
        db.cache().replaceAll(
            ME,
            listOf(CachedRecord(ME, trip.key, RecordJson.stored(trip))),
            listOf(me, sofie).map { CachedUser(ME, it.id, it.name, it.phone, it.email) },
            syncedAt
        )
    }

    /** Starts the app's repository on this database, signed in as [ME]. */
    fun start(): OfflineGroupRepository {
        val processScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        scope = processScope
        container.outboxSyncer = OutboxSyncer(
            outbox = db.outbox(),
            remote = { remote },
            currentUser = { ME },
            notifier = container.syncNotifier,
            clock = clock
        )
        container.syncScheduler = WorkManagerSyncScheduler(app)
        repository = OfflineGroupRepository(
            remote = remote,
            session = session,
            scope = processScope,
            cache = db.cache(),
            outbox = db.outbox(),
            scheduler = container.syncScheduler,
            connectivity = connectivity,
            clock = clock
        )
        if (session.value == null) session.value = Session("tok", ME, "peter@example.com", me.name)
        return repository
    }

    /**
     * The app is killed and started again: the repository and the database connection go, only
     * the file on disk stays. Returns the new repository.
     */
    fun restart(): OfflineGroupRepository {
        cancelWork()
        stopProcess()
        db.close()
        db = SpentItDatabase.open(app, DB_NAME)
        return start()
    }

    /** The status of my expense called [title], or null if it isn't shown. */
    fun statusOf(title: String): SyncStatus? = repository.group(trip.id)?.messages
        ?.filterIsInstance<Message.Expense>()
        ?.firstOrNull { it.title == title }
        ?.sync

    fun idOf(title: String): String = repository.group(trip.id)!!.messages
        .filterIsInstance<Message.Expense>()
        .first { it.title == title }
        .id

    fun userWasTold(): Boolean =
        notifications.activeNotifications.any { it.id == AndroidSyncNotifier.NOTIFICATION_ID }

    /** Lets in-flight database work finish, so closing the file doesn't fail under it. */
    private fun stopProcess() = runBlocking { scope?.coroutineContext?.get(Job)?.cancelAndJoin() }

    private fun cancelWork() {
        WorkManager.getInstance(app)
            .cancelUniqueWork(WorkManagerSyncScheduler.WORK_NAME)
            .result
            .get()
    }

    companion object {
        const val DB_NAME = "reliability-test.db"
        const val ME = "qqw7x1psxmeuq72"
    }
}

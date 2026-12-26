package com.example.splendit

import android.app.Application
import android.content.Context
import androidx.annotation.VisibleForTesting
import com.example.splendit.auth.AuthInterceptor
import com.example.splendit.auth.AuthRepository
import com.example.splendit.auth.DataStoreSessionStore
import com.example.splendit.auth.PocketBaseApi
import com.example.splendit.auth.PocketBaseAuthRepository
import com.example.splendit.auth.TokenCipher
import com.example.splendit.auth.sessionDataStore
import com.example.splendit.data.AndroidPhotoStore
import com.example.splendit.data.DataStoreNotificationSettings
import com.example.splendit.data.GroupRepository
import com.example.splendit.data.NotificationSettingsStore
import com.example.splendit.data.OfflineGroupRepository
import com.example.splendit.data.PreferencesSeenSpins
import com.example.splendit.data.SeenSpins
import com.example.splendit.data.local.SpentItDatabase
import com.example.splendit.data.remote.GroupRemote
import com.example.splendit.data.remote.PocketBaseDataApi
import com.example.splendit.data.remote.PocketBaseGroupRemote
import com.example.splendit.data.remote.PocketBaseRealtime
import com.example.splendit.data.settingsDataStore
import com.example.splendit.data.sync.AndroidConnectivityObserver
import com.example.splendit.data.sync.OutboxSyncer
import com.example.splendit.data.sync.SyncScheduler
import com.example.splendit.data.sync.WorkManagerSyncScheduler
import com.example.splendit.notifications.AndroidSyncNotifier
import com.example.splendit.notifications.GroupNotifier
import java.util.concurrent.TimeUnit
import kotlin.properties.ReadWriteProperty
import kotlin.reflect.KProperty
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient

/**
 * Manual dependency injection: one repository for the whole app, so every ViewModel observes
 * the same data.
 */
class AppContainer(private val context: Context, private val scope: CoroutineScope) {
    private val baseUrl = BuildConfig.PB_BASE_URL.toHttpUrl()
    private val store = DataStoreSessionStore(context.sessionDataStore, TokenCipher())
    private val client = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(10, TimeUnit.SECONDS)
        .writeTimeout(10, TimeUnit.SECONDS)
        .addInterceptor(AuthInterceptor(baseUrl, store))
        .build()

    val notifier = GroupNotifier(context)
    val syncNotifier = AndroidSyncNotifier(context)

    /*
     * Everything below is created on first use, so a UI test that swaps in an in-memory
     * repository never opens the database, schedules work or connects to the server.
     */
    private val database by lazy { SpentItDatabase.open(context) }

    private val remote: GroupRemote by lazy {
        val api = PocketBaseDataApi(client, baseUrl)
        // The realtime stream is idle between changes, so it must not time out on reads.
        val streaming = client.newBuilder().readTimeout(0, TimeUnit.SECONDS).build()
        PocketBaseGroupRemote(api, PocketBaseRealtime(streaming, api))
    }

    /** Swapped by instrumented tests that drive the worker against a fake server. */
    var syncScheduler: SyncScheduler by lazyVar { WorkManagerSyncScheduler(context) }
        @VisibleForTesting set

    /** What [com.example.splendit.data.sync.SyncWorker] runs. */
    var outboxSyncer: OutboxSyncer by lazyVar {
        OutboxSyncer(
            outbox = database.outbox(),
            remote = { remote },
            currentUser = { store.session.first()?.userId },
            notifier = syncNotifier
        )
    }
        @VisibleForTesting set

    /** Instrumented tests swap in a fake before the activity starts, to skip the backend. */
    var authRepository: AuthRepository =
        PocketBaseAuthRepository(PocketBaseApi(client, baseUrl), store)
        @VisibleForTesting set

    /** FR-07: which drawn spins this phone has played already. */
    var seenSpins: SeenSpins = PreferencesSeenSpins(context)
        @VisibleForTesting set

    /** Which notifications the user wants; Profile changes it. */
    var notificationSettings: NotificationSettingsStore =
        DataStoreNotificationSettings(context.settingsDataStore)
        @VisibleForTesting set

    private var groups: GroupRepository? = null

    /**
     * Created on first use, so a test that swaps in a fake first never connects to the server.
     * The real one follows the stored session and raises a notification for each change made
     * by another member.
     */
    var groupRepository: GroupRepository
        get() = groups ?: createRemoteGroups().also { groups = it }

        @VisibleForTesting set(value) {
            groups = value
        }

    private fun createRemoteGroups(): GroupRepository = OfflineGroupRepository(
        remote = remote,
        session = store.session,
        scope = scope,
        cache = database.cache(),
        outbox = database.outbox(),
        scheduler = syncScheduler,
        connectivity = AndroidConnectivityObserver(context),
        photoStore = AndroidPhotoStore(context)
    ).also { repository ->
        scope.launch {
            repository.events.collect { event ->
                if (notificationSettings.settings.first().allows(event)) notifier.show(event)
            }
        }
    }
}

/** A `var` whose first value is created on first read, unless it was set before that. */
private fun <T> lazyVar(create: () -> T) = object : ReadWriteProperty<Any?, T> {
    private var value: T? = null
    override fun getValue(thisRef: Any?, property: KProperty<*>): T =
        value ?: create().also { value = it }

    override fun setValue(thisRef: Any?, property: KProperty<*>, value: T) {
        this.value = value
    }
}

class SplenditApplication : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this, MainScope())
        container.notifier.createChannels()
        container.syncNotifier.createChannel()
    }
}

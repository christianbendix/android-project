package com.example.splendit

import android.Manifest
import android.os.Build
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import com.example.splendit.auth.AuthRepository
import com.example.splendit.auth.AuthResult
import com.example.splendit.auth.Session
import com.example.splendit.data.InMemoryGroupRepository
import com.example.splendit.data.InMemoryNotificationSettingsStore
import com.example.splendit.data.InMemorySeenSpins
import com.example.splendit.data.NotificationSettingsStore
import com.example.splendit.data.SeenSpins
import com.example.splendit.data.model.Profile
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.rules.TestWatcher
import org.junit.runner.Description

/**
 * Replaces the app's auth and group repositories with in-memory ones, so UI tests start signed
 * in (or out) on the seeded demo groups without the network. Declare it with a lower `order`
 * than the activity rule so it runs before the activity is launched.
 */
class FakeAuthRule(private val initial: Session?) : TestWatcher() {
    val repository = FakeAuthRepository(initial)
    private val container =
        ApplicationProvider.getApplicationContext<SplenditApplication>().container
    private lateinit var original: AuthRepository
    private lateinit var originalSettings: NotificationSettingsStore
    private lateinit var originalSeen: SeenSpins

    override fun starting(description: Description) {
        original = container.authRepository
        originalSettings = container.notificationSettings
        container.authRepository = repository
        // Not read first: reading it would create the real one, which connects to the server.
        // My profile is the signed-in user's, so screens show the same name as the session.
        container.groupRepository =
            InMemoryGroupRepository(profile = initial?.let { Profile(it.name, "") })
        container.notificationSettings = InMemoryNotificationSettingsStore()
        originalSeen = container.seenSpins
        container.seenSpins = InMemorySeenSpins()
        // The signed-in app asks for this on Android 13+; a system dialog would cover the UI.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val context = ApplicationProvider.getApplicationContext<SplenditApplication>()
            InstrumentationRegistry.getInstrumentation().uiAutomation.grantRuntimePermission(
                context.packageName,
                Manifest.permission.POST_NOTIFICATIONS
            )
        }
    }

    override fun finished(description: Description) {
        container.authRepository = original
        container.notificationSettings = originalSettings
        container.seenSpins = originalSeen
    }

    class FakeAuthRepository(initial: Session?) : AuthRepository {
        override val session = MutableStateFlow(initial)

        override suspend fun signUp(email: String, password: String, name: String, phone: String) =
            AuthResult.Unknown

        override suspend fun login(email: String, password: String) = AuthResult.InvalidCredentials

        override suspend fun restoreSession(): AuthResult? = null

        override suspend fun logout() {
            session.value = null
        }
    }

    companion object {
        val TEST_USER = Session("tok", "qqw7x1psxmeuq72", "test@example.com", "Test User")
    }
}

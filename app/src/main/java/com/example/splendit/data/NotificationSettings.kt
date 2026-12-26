package com.example.splendit.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.preferencesDataStore
import java.io.IOException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update

/** Which notifications the user wants. Kept on the phone: it is a setting of this device. */
data class NotificationSettings(
    val expenses: Boolean = true,
    val payments: Boolean = true,
    val groups: Boolean = true,
    val reminders: Boolean = true
) {
    fun allows(event: GroupEvent): Boolean = when (event) {
        is GroupEvent.NewExpense,
        is GroupEvent.ExpenseChanged -> expenses
        is GroupEvent.PaymentReceived -> payments
        is GroupEvent.AddedToGroup,
        is GroupEvent.GroupChanged,
        is GroupEvent.RemovedFromGroup -> groups
        is GroupEvent.Reminder -> reminders
    }
}

interface NotificationSettingsStore {
    val settings: Flow<NotificationSettings>
    suspend fun update(transform: (NotificationSettings) -> NotificationSettings)
}

/** For unit tests, UI tests and previews. */
class InMemoryNotificationSettingsStore(initial: NotificationSettings = NotificationSettings()) :
    NotificationSettingsStore {
    private val state = MutableStateFlow(initial)
    override val settings: Flow<NotificationSettings> = state.asStateFlow()

    override suspend fun update(transform: (NotificationSettings) -> NotificationSettings) =
        state.update(transform)
}

val Context.settingsDataStore: DataStore<Preferences> by preferencesDataStore(name = "settings")

class DataStoreNotificationSettings(private val dataStore: DataStore<Preferences>) :
    NotificationSettingsStore {

    override val settings: Flow<NotificationSettings> = dataStore.data
        .catch { if (it is IOException) emit(emptyPreferences()) else throw it }
        .map { prefs ->
            NotificationSettings(
                expenses = prefs[EXPENSES] ?: true,
                payments = prefs[PAYMENTS] ?: true,
                groups = prefs[GROUPS] ?: true,
                reminders = prefs[REMINDERS] ?: true
            )
        }
        .distinctUntilChanged()

    override suspend fun update(transform: (NotificationSettings) -> NotificationSettings) {
        dataStore.edit { prefs ->
            val current = NotificationSettings(
                expenses = prefs[EXPENSES] ?: true,
                payments = prefs[PAYMENTS] ?: true,
                groups = prefs[GROUPS] ?: true,
                reminders = prefs[REMINDERS] ?: true
            )
            val next = transform(current)
            prefs[EXPENSES] = next.expenses
            prefs[PAYMENTS] = next.payments
            prefs[GROUPS] = next.groups
            prefs[REMINDERS] = next.reminders
        }
    }

    private companion object {
        val EXPENSES = booleanPreferencesKey("notify_expenses")
        val PAYMENTS = booleanPreferencesKey("notify_payments")
        val GROUPS = booleanPreferencesKey("notify_groups")
        val REMINDERS = booleanPreferencesKey("notify_reminders")
    }
}

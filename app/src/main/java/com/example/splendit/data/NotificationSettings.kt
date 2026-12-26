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

/**
 * Which notifications the user wants (FR-01-C): exactly these five types. Kept on the phone: it
 * is a setting of this device.
 */
data class NotificationSettings(
    val newExpense: Boolean = true,
    val expenseChanged: Boolean = true,
    val reminders: Boolean = true,
    val wheel: Boolean = true,
    /** FR-05-A: the admin renamed the group, changed its description, members or jackpot. */
    val groupChanges: Boolean = true
) {
    fun allows(event: GroupEvent): Boolean = when (event) {
        is GroupEvent.NewExpense -> newExpense
        is GroupEvent.ExpenseChanged -> expenseChanged
        is GroupEvent.Reminder -> reminders
        is GroupEvent.WheelResult,
        is GroupEvent.SpinRequested,
        is GroupEvent.SpinFellBack,
        is GroupEvent.JackpotWon -> wheel
        is GroupEvent.GroupChanged -> groupChanges
        // FR-05 always tells me when I join or leave a group; there is no switch for it. A
        // deleted group is me leaving it.
        is GroupEvent.AddedToGroup,
        is GroupEvent.RemovedFromGroup,
        is GroupEvent.GroupDeleted -> true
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
        .map(::read)
        .distinctUntilChanged()

    override suspend fun update(transform: (NotificationSettings) -> NotificationSettings) {
        dataStore.edit { prefs ->
            val next = transform(read(prefs))
            prefs[NEW_EXPENSE] = next.newExpense
            prefs[EXPENSE_CHANGED] = next.expenseChanged
            prefs[REMINDERS] = next.reminders
            prefs[WHEEL] = next.wheel
            prefs[GROUP_CHANGES] = next.groupChanges
        }
    }

    private fun read(prefs: Preferences) = NotificationSettings(
        newExpense = prefs[NEW_EXPENSE] ?: true,
        expenseChanged = prefs[EXPENSE_CHANGED] ?: true,
        reminders = prefs[REMINDERS] ?: true,
        wheel = prefs[WHEEL] ?: true,
        groupChanges = prefs[GROUP_CHANGES] ?: true
    )

    private companion object {
        // The key from before the four types: someone who turned new expenses off keeps that.
        val NEW_EXPENSE = booleanPreferencesKey("notify_expenses")
        val EXPENSE_CHANGED = booleanPreferencesKey("notify_expense_changed")
        val REMINDERS = booleanPreferencesKey("notify_reminders")
        val WHEEL = booleanPreferencesKey("notify_wheel")
        val GROUP_CHANGES = booleanPreferencesKey("notify_group_changes")
    }
}

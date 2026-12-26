package com.example.splendit.data

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** FR-01-C: five notification types, each switched off on its own; FR-05's others always on. */
class NotificationSettingsTest {
    private val expense = GroupEvent.NewExpense("g1", "Trip", "Sofie", "Pizza", "100 kr")
    private val changed = GroupEvent.ExpenseChanged("g1", "Trip", "Sofie", "Pizza", false)
    private val deleted = GroupEvent.ExpenseChanged("g1", "Trip", "Sofie", "Pizza", true)
    private val reminder = GroupEvent.Reminder("g1", "Trip", "Sofie", "100 kr")
    private val wheel = GroupEvent.WheelResult("g1", "Trip", "Mads", "Pizza", "300 kr")
    private val jackpot = GroupEvent.JackpotWon("g1", "Trip", "Mads", "500 kr")
    private val added = GroupEvent.AddedToGroup("g1", "Trip", "Sofie")
    private val removed = GroupEvent.RemovedFromGroup("g1", "Trip", "Sofie")
    private val renamed = GroupEvent.GroupChanged("g1", "Trip", "Sofie renamed the group")
    private val all =
        listOf(expense, changed, deleted, reminder, wheel, jackpot, added, removed, renamed)

    private fun allowed(s: NotificationSettings) = all.filter(s::allows)

    @Test
    fun everythingIsOnByDefault() {
        assertEquals(all, allowed(NotificationSettings()))
    }

    @Test
    fun eachSwitchOnlySilencesItsOwnType() {
        assertEquals(all - expense, allowed(NotificationSettings(newExpense = false)))
        assertEquals(
            all - changed - deleted,
            allowed(NotificationSettings(expenseChanged = false))
        )
        assertEquals(all - reminder, allowed(NotificationSettings(reminders = false)))
        // The jackpot is drawn with the wheel, so it is under the same switch.
        assertEquals(all - wheel - jackpot, allowed(NotificationSettings(wheel = false)))
        assertEquals(all - renamed, allowed(NotificationSettings(groupChanges = false)))
    }

    @Test
    fun beingAddedOrRemoved_isAlwaysTold() {
        val off = NotificationSettings(
            newExpense = false,
            expenseChanged = false,
            reminders = false,
            wheel = false,
            groupChanges = false
        )
        assertEquals(listOf(added, removed), allowed(off))
    }

    @Test
    fun storeKeepsTheChange() = runTest {
        val store = InMemoryNotificationSettingsStore()

        store.update { it.copy(reminders = false) }

        assertFalse(store.settings.first().reminders)
        assertTrue(store.settings.first().newExpense)
    }

    @Test
    fun onThePhone_eachTypeIsSavedApart_andAnOldNewExpensesSwitchIsKept() = runTest {
        val dir = Files.createTempDirectory("settings").toFile()
        val dataStore = PreferenceDataStoreFactory.create(scope = backgroundScope) {
            File(dir, "settings.preferences_pb")
        }
        // Saved before the four types: new expenses and payments off.
        dataStore.edit {
            it[booleanPreferencesKey("notify_expenses")] = false
            it[booleanPreferencesKey("notify_payments")] = false
        }
        val store = DataStoreNotificationSettings(dataStore)

        assertEquals(NotificationSettings(newExpense = false), store.settings.first())

        store.update { it.copy(wheel = false, newExpense = true, groupChanges = false) }

        assertEquals(
            NotificationSettings(wheel = false, groupChanges = false),
            store.settings.first()
        )
        dir.deleteRecursively()
    }
}

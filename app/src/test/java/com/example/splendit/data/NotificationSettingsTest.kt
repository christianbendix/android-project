package com.example.splendit.data

import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NotificationSettingsTest {
    private val expense = GroupEvent.NewExpense("g1", "Trip", "Sofie", "Pizza", "100 kr")
    private val payment = GroupEvent.PaymentReceived("g1", "Trip", "Sofie", "100 kr")
    private val added = GroupEvent.AddedToGroup("g1", "Trip", "Sofie")
    private val changed = GroupEvent.GroupChanged("g1", "Trip", "Sofie added Mads")
    private val removed = GroupEvent.RemovedFromGroup("g1", "Trip", "Sofie")
    private val reminder = GroupEvent.Reminder("g1", "Trip", "Sofie", "100 kr")
    private val all = listOf(expense, payment, added, changed, removed, reminder)

    @Test
    fun everythingIsOnByDefault() {
        assertTrue(all.all(NotificationSettings()::allows))
    }

    @Test
    fun eachSwitchOnlySilencesItsOwnKind() {
        fun allowed(s: NotificationSettings) = all.filter(s::allows)

        assertEquals(all - expense, allowed(NotificationSettings(expenses = false)))
        assertEquals(all - payment, allowed(NotificationSettings(payments = false)))
        assertEquals(
            listOf(expense, payment, reminder),
            allowed(NotificationSettings(groups = false))
        )
        assertEquals(all - reminder, allowed(NotificationSettings(reminders = false)))
    }

    @Test
    fun storeKeepsTheChange() = runTest {
        val store = InMemoryNotificationSettingsStore()

        store.update { it.copy(reminders = false) }

        assertFalse(store.settings.first().reminders)
        assertTrue(store.settings.first().expenses)
    }
}

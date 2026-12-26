package com.example.splendit.ui

import androidx.lifecycle.SavedStateHandle
import com.example.splendit.auth.FakeAuthRepository
import com.example.splendit.data.GroupRepository
import com.example.splendit.data.InMemoryGroupRepository
import com.example.splendit.data.SeedData
import com.example.splendit.data.SeedData.ME
import com.example.splendit.data.SyncState
import com.example.splendit.data.model.Message
import com.example.splendit.data.model.PayMethod
import com.example.splendit.data.model.SyncStatus
import com.example.splendit.ui.group.GroupViewModel
import com.example.splendit.ui.group.TransactionItem
import com.example.splendit.ui.home.HomeViewModel
import com.example.splendit.ui.navigation.Routes
import java.util.Calendar
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test

/** The screens show each of my writes' status and an offline banner, and pass on retries. */
@OptIn(ExperimentalCoroutinesApi::class)
class SyncStatusViewModelTest {
    @get:Rule
    val main = MainDispatcherRule()

    private fun expense(id: String, from: String, sync: SyncStatus) = Message.Expense(
        id = id,
        from = from,
        title = "Groceries",
        total = 840.0,
        payer = from,
        method = PayMethod.EVEN,
        participants = listOf(ME, "mads"),
        timestamp = 1,
        sync = sync
    )

    private val group = SeedData.groups.first { it.id == "g1" }.let { g ->
        g.copy(
            messages = listOf(
                expense("e-pending", ME, SyncStatus.PENDING),
                expense("e-failed", ME, SyncStatus.FAILED),
                expense("e-mine", ME, SyncStatus.SYNCED),
                expense("e-theirs", "mads", SyncStatus.SYNCED),
                Message.Payment("p-pending", ME, "mads", 210.0, "e-theirs", 2, SyncStatus.PENDING),
                Message.Change("c-failed", ME, "You renamed the group", 3, SyncStatus.FAILED),
                Message.Change("c-done", ME, "You changed the description", 4),
                Message.Reminder("r-pending", ME, "mads", 420.0, 5, SyncStatus.PENDING)
            ),
            sync = SyncStatus.PENDING
        )
    }

    private val sync = MutableStateFlow(SyncState(online = true, lastSyncedAt = null))
    private val retried = mutableListOf<String>()
    private val repo: GroupRepository =
        object : GroupRepository by InMemoryGroupRepository(listOf(group)) {
            override val syncState = sync
            override fun retry(itemId: String) {
                retried += itemId
            }
        }

    private fun groupVm() =
        GroupViewModel(repo, SavedStateHandle(mapOf(Routes.ARG_GROUP_ID to "g1")))

    @Test
    fun myTransactionsShowTheirStatus_othersShowNone() = runTest {
        val items = groupVm().uiState.value.transactions.associateBy { it.id }

        assertEquals(SyncStatus.PENDING, items.getValue("e-pending").sync)
        assertEquals(SyncStatus.FAILED, items.getValue("e-failed").sync)
        assertEquals(SyncStatus.SYNCED, items.getValue("e-mine").sync)
        assertNull(items.getValue("e-theirs").sync)
        assertEquals(SyncStatus.PENDING, items.getValue("p-pending").sync)
        val bill = items.getValue("e-pending") as TransactionItem.Bill
        assertEquals("0 of 1 paid · 420 kr owed to you", bill.status)
    }

    @Test
    fun myEditsAndReminders_areInTheChat_withTheirStatus() = runTest {
        val notes = groupVm().uiState.value.transactions
            .filterIsInstance<TransactionItem.Note>()
            .filter { it.id in setOf("c-failed", "c-done", "r-pending") }

        assertEquals(
            "in the order they were made",
            listOf("c-failed", "c-done", "r-pending"),
            notes.map {
                it.id
            }
        )
        assertEquals(SyncStatus.FAILED, notes[0].sync)
        assertEquals(SyncStatus.SYNCED, notes[1].sync)
        assertEquals("You reminded Mads to pay 420 kr", notes[2].text)
        assertEquals(SyncStatus.PENDING, notes[2].sync)
    }

    @Test
    fun retryIsPassedToTheRepository() = runTest {
        groupVm().retry("e-failed")

        assertEquals(listOf("e-failed"), retried)
    }

    @Test
    fun offlineBanner_showsWhenDataWasLastLoaded() = runTest {
        val vm = groupVm()
        assertNull(vm.uiState.value.offlineBanner)

        val at = Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, 14)
            set(Calendar.MINUTE, 5)
        }.timeInMillis
        sync.value = SyncState(online = false, lastSyncedAt = at)
        runCurrent()

        assertEquals("Offline · last synced 14:05", vm.uiState.value.offlineBanner)
    }

    @Test
    fun home_showsTheBannerAndAPendingGroup() = runTest {
        val vm = HomeViewModel(repo, FakeAuthRepository(null))
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.uiState.collect {} }
        sync.value = SyncState(online = false, lastSyncedAt = null)
        runCurrent()

        assertEquals("Offline · showing saved data", vm.uiState.value.offlineBanner)
        assertEquals(SyncStatus.PENDING, vm.uiState.value.groups.single().sync)
        assertEquals(1, vm.uiState.value.groupCount)
        assertEquals(false, vm.uiState.value.manyGroups)
        vm.retry("g1")
        assertEquals(listOf("g1"), retried)
    }
}

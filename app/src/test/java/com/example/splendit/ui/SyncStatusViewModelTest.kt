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
import com.example.splendit.ui.group.ChatItem
import com.example.splendit.ui.group.GroupViewModel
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
                Message.Text("t-failed", ME, "On my way", SyncStatus.FAILED),
                Message.Text("t-mine", ME, "Done", SyncStatus.SYNCED),
                Message.Text("t-theirs", "mads", "Thanks"),
                Message.System("p-pending", "You paid Mads 210 kr", SyncStatus.PENDING)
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
    fun myItemsShowTheirStatus_othersShowNone() = runTest {
        val items = groupVm().uiState.value.items.associateBy { it.id }

        assertEquals(SyncStatus.PENDING, items.getValue("e-pending").sync)
        assertEquals(SyncStatus.FAILED, items.getValue("t-failed").sync)
        assertEquals(SyncStatus.SYNCED, items.getValue("t-mine").sync)
        assertNull(items.getValue("t-theirs").sync)
        assertEquals(SyncStatus.PENDING, items.getValue("p-pending").sync)
        val bill = items.getValue("e-pending") as ChatItem.Bill
        assertEquals("0 of 1 paid · 420 kr owed to you", bill.status)
    }

    @Test
    fun retryIsPassedToTheRepository() = runTest {
        groupVm().retry("t-failed")

        assertEquals(listOf("t-failed"), retried)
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

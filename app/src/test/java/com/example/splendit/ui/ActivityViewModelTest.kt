package com.example.splendit.ui

import com.example.splendit.data.GroupRepository
import com.example.splendit.data.InMemoryGroupRepository
import com.example.splendit.data.SeedData
import com.example.splendit.data.SeedData.ME
import com.example.splendit.data.model.Message
import com.example.splendit.data.model.PayMethod
import com.example.splendit.data.model.SyncStatus
import com.example.splendit.ui.activity.ActivityKind
import com.example.splendit.ui.activity.ActivityViewModel
import com.example.splendit.ui.addexpense.AddExpenseViewModel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/** FR-06: Activity lists what happened across my groups; Add expense picks a group first. */
@OptIn(ExperimentalCoroutinesApi::class)
class ActivityViewModelTest {
    @get:Rule
    val main = MainDispatcherRule()

    private val roskilde = SeedData.groups.first { it.id == "g1" }.copy(
        messages = listOf(
            Message.System("s1", "Mads created the group"),
            Message.Expense(
                id = "e1",
                from = "mads",
                title = "Groceries",
                total = 840.0,
                payer = "mads",
                method = PayMethod.EVEN,
                participants = listOf(ME, "mads"),
                timestamp = 10
            ),
            Message.Payment("p1", ME, "mads", 420.0, "e1", 20),
            Message.Reminder("r1", "sofie", ME, 90.0, 50)
        )
    )
    private val kitchen = SeedData.groups.first { it.id == "g2" }.copy(
        messages = listOf(
            Message.Change(
                "c1",
                ME,
                "You renamed the group to “Kitchen K5”",
                40,
                SyncStatus.FAILED
            ),
            Message.Reminder("r2", ME, "ida", 80.0, 30, SyncStatus.PENDING)
        )
    )
    private val retried = mutableListOf<String>()
    private val repo: GroupRepository =
        object : GroupRepository by InMemoryGroupRepository(listOf(roskilde, kitchen)) {
            override fun retry(itemId: String) {
                retried += itemId
            }
        }

    @Test
    fun eventsFromAllMyGroups_newestFirst() = runTest {
        val items = ActivityViewModel(repo).uiState.value.items

        assertEquals(listOf("r1", "c1", "r2", "p1", "e1"), items.map { it.id })
        assertEquals(
            listOf(
                "Sofie reminded you to pay 90 kr",
                "You renamed the group to “Kitchen K5”",
                "You reminded Ida to pay you 80 kr",
                "You paid Mads 420 kr",
                "Mads added Groceries · 840 kr"
            ),
            items.map { it.text }
        )
        assertEquals(listOf("Roskilde 2026", "Kitchen K4"), items.map { it.groupName }.distinct())
        assertEquals(ActivityKind.PAYMENT, items.single { it.id == "p1" }.kind)
        assertTrue("created the group is no event", items.none { it.id == "s1" })
    }

    @Test
    fun myWritesShowTheirStatus_othersShowNone_andRetryIsPassedOn() = runTest {
        val vm = ActivityViewModel(repo)
        val items = vm.uiState.value.items.associateBy { it.id }

        assertEquals(SyncStatus.FAILED, items.getValue("c1").sync)
        assertEquals(SyncStatus.PENDING, items.getValue("r2").sync)
        assertEquals(SyncStatus.SYNCED, items.getValue("p1").sync)
        assertNull(items.getValue("e1").sync)
        assertNull(items.getValue("r1").sync)

        vm.retry("c1")
        assertEquals(listOf("c1"), retried)
    }

    @Test
    fun theSameIdInTwoGroups_isTwoRows() = runTest {
        // The seeded groups each have a payment "p3"; the list must not mix them up.
        val items = ActivityViewModel(InMemoryGroupRepository()).uiState.value.items

        assertTrue(items.count { it.id == "p3" } > 1)
        assertEquals(items.size, items.map { it.key }.toSet().size)
    }

    @Test
    fun aNewExpenseShowsUpAtTheTop() = runTest {
        val vm = ActivityViewModel(repo)

        repo.postExpense("g2", "Coffee", 60.0, ME, PayMethod.EVEN, listOf(ME, "ida"), null, 0)

        assertEquals("You added Coffee · 60 kr", vm.uiState.value.items.first().text)
    }

    @Test
    fun addExpense_listsMyGroupsToPickFrom() = runTest {
        val groups = AddExpenseViewModel(repo).uiState.value.groups

        assertEquals(setOf("g1", "g2"), groups.map { it.id }.toSet())
        assertEquals("4 members", groups.single { it.id == "g2" }.members)
    }
}

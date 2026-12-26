package com.example.splendit.ui

import androidx.lifecycle.SavedStateHandle
import com.example.splendit.data.InMemoryGroupRepository
import com.example.splendit.data.SeedData
import com.example.splendit.data.SeedData.ME
import com.example.splendit.data.model.Message
import com.example.splendit.data.model.PayMethod
import com.example.splendit.data.model.SplitMode
import com.example.splendit.domain.ExpenseDate
import com.example.splendit.domain.Ledger
import com.example.splendit.ui.group.GamePhase
import com.example.splendit.ui.group.GroupViewModel
import com.example.splendit.ui.group.TransactionItem
import com.example.splendit.ui.navigation.Routes
import java.util.TimeZone
import kotlin.random.Random
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class GroupViewModelTest {
    @get:Rule
    val main = MainDispatcherRule()

    private fun TestScope.setUp(
        groupId: String,
        openExpense: Boolean = false
    ): Pair<InMemoryGroupRepository, GroupViewModel> {
        val repo = InMemoryGroupRepository()
        val handle = SavedStateHandle(
            mapOf(
                Routes.ARG_GROUP_ID to groupId,
                Routes.ARG_OPEN_EXPENSE to openExpense
            )
        )
        return repo to GroupViewModel(repo, handle, Random(42))
    }

    private fun GroupViewModel.fillDraft(method: PayMethod) {
        openSheet()
        onTitleChange("Dinner")
        onAmountChange("400")
        onMethodChange(method)
    }

    @Test
    fun openingTheGroupMarksItRead() = runTest {
        val (repo, _) = setUp("g1")
        assertEquals(0, repo.group("g1")!!.unread)
    }

    @Test
    fun showsWhatIOweAndSettleClearsIt() = runTest {
        val (_, vm) = setUp("g1")
        assertEquals("You owe Mads 210 kr", vm.uiState.value.balanceText)
        assertEquals("Settle 210 kr", vm.uiState.value.settleLabel)

        vm.settleAll()

        assertEquals("Everyone is settled up", vm.uiState.value.balanceText)
        assertNull(vm.uiState.value.settleLabel)
    }

    @Test
    fun myBalanceIsAtTheTop_signed() = runTest {
        assertEquals("−210 kr", setUp("g1").second.uiState.value.balanceAmount)
        assertEquals("+160 kr", setUp("g2").second.uiState.value.balanceAmount)
        assertEquals("0 kr", setUp("g4").second.uiState.value.balanceAmount)
    }

    @Test
    fun transactions_areNewestFirst_byTheDayTheyHappened_thenByWhenTheyWereAdded() = runTest {
        val day = ExpenseDate.DAY_MILLIS
        val today = 1_798_243_200_000L
        var now = today + day / 2
        val repo = InMemoryGroupRepository(initial = SeedData.groups, clock = { now })
        val vm = GroupViewModel(
            repo,
            SavedStateHandle(mapOf(Routes.ARG_GROUP_ID to "g2")),
            Random(42),
            clock = { now }
        )
        fun post(title: String, date: Long) {
            now += 1_000
            val members = listOf(ME, "oliver")
            repo.postExpense("g2", title, 100.0, "oliver", PayMethod.EVEN, members, null, date)
        }
        post("Yesterday's taxi", today - day)
        post("Today's lunch", today)
        // Added last, but it happened two days ago: it goes below the others.
        post("Forgotten receipt", today - 2 * day)
        now += 1_000
        val lunch = repo.group("g2")!!.messages.filterIsInstance<Message.Expense>()
            .first { it.title == "Today's lunch" }
        repo.pay("g2", lunch.id, ME)

        val titles = vm.uiState.value.transactions.take(4).map {
            when (it) {
                is TransactionItem.Bill -> it.title
                is TransactionItem.Settlement -> it.line
            }
        }
        assertEquals(
            listOf("You paid Oliver", "Today's lunch", "Yesterday's taxi", "Forgotten receipt"),
            titles
        )
        val settlement = vm.uiState.value.transactions.first() as TransactionItem.Settlement
        assertEquals("50 kr", settlement.amount)
        assertEquals("Today", settlement.dateLabel)
    }

    /** Posts a 400 kr split dinner of mine in g2 and returns the bill as the screen shows it. */
    private fun GroupViewModel.postDinner(): TransactionItem.Bill {
        fillDraft(PayMethod.EVEN)
        startGame()
        postExpense()
        return uiState.value.transactions.filterIsInstance<TransactionItem.Bill>()
            .first { it.title == "Dinner" }
    }

    @Test
    fun myUnpaidSplitBill_opensInTheFormFilledIn_andSavingChangesIt() = runTest {
        val (repo, vm) = setUp("g2")
        val bill = vm.postDinner()
        assertTrue(bill.canEdit)

        vm.openEdit(bill.id)
        val sheet = vm.uiState.value.sheet!!
        assertTrue(sheet.editing)
        assertEquals("Save changes", sheet.continueLabel)
        assertEquals("Dinner" to "400", sheet.draft.title to sheet.draft.amount)
        assertEquals(listOf(ME, "oliver", "ida", "lucas"), sheet.draft.participants)

        vm.onAmountChange("600")
        vm.toggleParticipant("lucas")
        vm.saveEdit()

        assertNull(vm.uiState.value.sheet)
        val edited = repo.group("g2")!!.messages.filterIsInstance<Message.Expense>()
            .single { it.id == bill.id }
        assertEquals(600.0, edited.total, 1e-9)
        assertEquals(listOf(ME, "oliver", "ida"), edited.participants)
        assertEquals(PayMethod.EVEN, edited.method)
    }

    @Test
    fun deletingMyBill_takesItOffTheList() = runTest {
        val (repo, vm) = setUp("g2")
        val before = vm.uiState.value.balanceAmount
        val bill = vm.postDinner()

        vm.openEdit(bill.id)
        vm.deleteEditing()

        assertTrue(vm.uiState.value.transactions.none { it.id == bill.id })
        assertTrue(repo.group("g2")!!.messages.none { it.id == bill.id })
        assertEquals(before, vm.uiState.value.balanceAmount)
    }

    @Test
    fun aBillSomeonePaid_aSpin_orSomeoneElses_cantBeEdited() = runTest {
        val (repo, vm) = setUp("g2")
        val bill = vm.postDinner()
        repo.pay("g2", bill.id, "oliver")

        val bills = vm.uiState.value.transactions.filterIsInstance<TransactionItem.Bill>()
        assertFalse("Oliver paid his share", bills.first { it.id == bill.id }.canEdit)
        vm.openEdit(bill.id)
        assertNull(vm.uiState.value.sheet)

        vm.fillDraft(PayMethod.WHEEL)
        vm.startGame()
        vm.play()
        advanceTimeBy(GroupViewModel.SPIN_MILLIS + 1)
        vm.postExpense()
        val spin = vm.uiState.value.transactions.filterIsInstance<TransactionItem.Bill>()
            .first { it.method == "SPIN" }
        assertFalse("a spin's result can't be changed", spin.canEdit)

        val theirs = setUp("g1").second.uiState.value.transactions
            .filterIsInstance<TransactionItem.Bill>()
            .filter { it.addedBy != null }
        assertTrue(theirs.isNotEmpty())
        assertTrue("only its creator edits a bill", theirs.none { it.canEdit })
    }

    @Test
    fun navArgumentOpensTheExpenseSheet() = runTest {
        val (_, vm) = setUp("g2", openExpense = true)
        assertNotNull(vm.uiState.value.sheet)
    }

    @Test
    fun cannotContinueUntilTheDraftIsComplete() = runTest {
        val (_, vm) = setUp("g2")
        vm.openSheet()
        assertFalse(vm.uiState.value.sheet!!.canContinue)
        vm.startGame()
        assertNull(vm.uiState.value.game)

        vm.fillDraft(PayMethod.WHEEL)
        assertTrue(vm.uiState.value.sheet!!.canContinue)
        assertEquals("100 kr each across 4", vm.uiState.value.sheet!!.amountHint)
    }

    @Test
    fun wheelSpinsThenPostsBillWithTheWinnerAsPayer() = runTest {
        val (repo, vm) = setUp("g2")
        vm.fillDraft(PayMethod.WHEEL)
        vm.startGame()
        assertNull(vm.uiState.value.sheet)
        assertEquals(GamePhase.READY, vm.uiState.value.game!!.phase)

        vm.play()
        val spinning = vm.uiState.value.game!!
        assertEquals(GamePhase.BUSY, spinning.phase)
        assertTrue(spinning.rotation >= 360f * 7)
        val winner = spinning.winner!!

        advanceTimeBy(GroupViewModel.SPIN_MILLIS + 1)
        runCurrent()
        assertEquals(GamePhase.DONE, vm.uiState.value.game!!.phase)
        assertEquals(3, vm.uiState.value.game!!.owes.size)

        vm.postExpense()
        assertNull(vm.uiState.value.game)
        val bill = repo.group("g2")!!.messages.last() as Message.Expense
        assertEquals(winner, bill.payer)
        assertEquals(400.0, bill.total, 0.0)
        assertEquals(PayMethod.WHEEL, bill.method)
    }

    @Test
    fun closingTheGameReturnsToTheSheetAndStopsTheSpin() = runTest {
        val (_, vm) = setUp("g2")
        vm.fillDraft(PayMethod.WHEEL)
        vm.startGame()
        vm.play()
        vm.closeGame()
        assertNull(vm.uiState.value.game)
        assertNotNull(vm.uiState.value.sheet)
        advanceTimeBy(GroupViewModel.SPIN_MILLIS + 1)
        runCurrent()
        assertNull(vm.uiState.value.game)
    }

    @Test
    fun splitEvenlyMakesMeThePayerAndKeepsCustomShares() = runTest {
        val (repo, vm) = setUp("g2")
        vm.fillDraft(PayMethod.EVEN)
        vm.onSplitModeChange(SplitMode.PERCENT)
        vm.coverFor("lucas")
        vm.startGame()
        val confirm = vm.uiState.value.game!!
        assertEquals(GamePhase.DONE, confirm.phase)
        // I cover half, so the others send me the other half.
        assertEquals("200 kr", confirm.getBack)
        vm.postExpense()

        val bill = repo.group("g2")!!.messages.last() as Message.Expense
        assertEquals(ME, bill.payer)
        assertEquals(0.5, bill.shares!!.getValue(ME), 1e-9)
        assertTrue("lucas" in bill.paid)
    }

    @Test
    fun alreadyPaidBill_canBeRecordedForSomeoneElse() = runTest {
        val (repo, vm) = setUp("g2")
        vm.fillDraft(PayMethod.WHEEL)
        assertTrue("a game picks the payer", vm.uiState.value.sheet!!.payerChips.isEmpty())

        vm.onMethodChange(PayMethod.EVEN)
        val chips = vm.uiState.value.sheet!!.payerChips
        assertEquals(ME, chips.single { it.selected }.id)
        vm.onPayerChange("ida")
        assertEquals("Add the bill", vm.uiState.value.sheet!!.continueLabel)
        vm.startGame()

        val confirm = vm.uiState.value.game!!
        assertEquals("Ida paid", confirm.winnerLine)
        assertEquals("Ida gets back", confirm.getBackLabel)
        assertEquals("300 kr", confirm.getBack)
        vm.postExpense()

        val bill = repo.group("g2")!!.messages.last() as Message.Expense
        assertEquals("ida", bill.payer)
        assertEquals(PayMethod.EVEN, bill.method)
        val debts = Ledger.debts(repo.group("g2")!!)
        // My 100 kr quarter, less the 80 kr Ida still owed me from before.
        assertEquals(20.0, debts.single { it.from == ME && it.to == "ida" }.amount, 1e-9)
    }

    @Test
    fun balancesShowEveryone_andWhoOwesWhom() = runTest {
        val (_, vm) = setUp("g2")
        assertNull(vm.uiState.value.balances)

        vm.openBalances()

        val balances = vm.uiState.value.balances!!
        // Kitchen K4: I paid 320 for four; Oliver paid me back, Ida and Lucas owe me 80 each.
        assertEquals("are owed 160 kr", balances.rows.first().line)
        assertEquals(ME, balances.rows.first().id)
        assertEquals(4, balances.rows.size)
        assertEquals("is settled up", balances.rows.single { it.id == "oliver" }.line)
        assertEquals(
            setOf("Ida owes you 80 kr", "Lucas owes you 80 kr"),
            balances.debts.map { it.line }.toSet()
        )
        assertTrue(balances.debts.all { it.remindLabel == "Remind" && it.canRemind })

        vm.closeBalances()
        assertNull(vm.uiState.value.balances)
    }

    @Test
    fun whatIOwe_hasNoRemindButton() = runTest {
        val (_, vm) = setUp("g1")
        vm.openBalances()

        val mine = vm.uiState.value.balances!!.debts.single { it.from == ME }
        assertEquals("You owe Mads 210 kr", mine.line)
        assertNull(mine.remindLabel)
    }

    @Test
    fun remind_isSentOnce_thenTheButtonSaysWhenTheNextIsAllowed_24HoursLater() = runTest {
        val zone = TimeZone.getDefault()
        TimeZone.setDefault(TimeZone.getTimeZone("UTC"))
        try {
            // 26 Dec, 09:30 UTC.
            var now = 1_798_243_200_000L + (9 * 60 + 30) * 60_000L
            val repo = InMemoryGroupRepository(clock = { now })
            val handle = SavedStateHandle(mapOf(Routes.ARG_GROUP_ID to "g2"))
            val vm = GroupViewModel(repo, handle, Random(42), clock = { now })
            vm.openBalances()
            fun ida() = vm.uiState.value.balances!!.debts.single { it.from == "ida" }
            fun reopen() {
                vm.closeBalances()
                vm.openBalances()
            }
            fun reminders() = repo.group("g2")!!.messages.filterIsInstance<Message.Reminder>()

            vm.remind("ida")

            assertEquals("Remind tomorrow 09:30", ida().remindLabel)
            assertFalse(ida().canRemind)
            val reminder = reminders().single()
            assertEquals("ida" to 80.0, reminder.to to reminder.amount)

            // 12 hours on (the old limit), 21:30: not yet, and the repository refuses too.
            now += 12 * 60 * 60_000L
            reopen()
            assertEquals("Remind tomorrow 09:30", ida().remindLabel)
            vm.remind("ida")
            assertEquals(1, reminders().size)

            // Past midnight, 08:00: allowed later today.
            now += (10 * 60 + 30) * 60_000L
            reopen()
            assertEquals("Remind at 09:30", ida().remindLabel)

            now += 90 * 60_000L - 1
            reopen()
            assertFalse(ida().canRemind)

            now += 1
            reopen()
            assertTrue(ida().canRemind)
            assertEquals("Remind", ida().remindLabel)
            vm.remind("ida")
            assertEquals(2, reminders().size)
        } finally {
            TimeZone.setDefault(zone)
        }
    }

    @Test
    fun theExpenseDate_startsAsToday_canBeAnEarlierDay_butNotALaterOne() = runTest {
        val zone = java.util.TimeZone.getDefault()
        val now = 1_798_243_200_000L + 12 * 60 * 60 * 1_000L
        val today = ExpenseDate.today(now, zone)
        val repo = InMemoryGroupRepository(clock = { now })
        val vm = GroupViewModel(
            repo,
            SavedStateHandle(mapOf(Routes.ARG_GROUP_ID to "g2")),
            Random(42),
            clock = { now }
        )
        vm.fillDraft(PayMethod.EVEN)
        assertEquals(today, vm.uiState.value.sheet!!.draft.date)
        assertEquals("Today", vm.uiState.value.sheet!!.dateLabel)

        vm.onDateChange(today + ExpenseDate.DAY_MILLIS)
        assertEquals("a later day is ignored", today, vm.uiState.value.sheet!!.draft.date)

        val threeDaysAgo = today - 3 * ExpenseDate.DAY_MILLIS
        vm.onDateChange(threeDaysAgo)
        assertEquals(threeDaysAgo, vm.uiState.value.sheet!!.draft.date)
        vm.startGame()
        vm.postExpense()

        val bill = repo.group("g2")!!.messages.last() as Message.Expense
        assertEquals("the day is kept apart from the created time", threeDaysAgo, bill.date)
        assertEquals(now, bill.timestamp)
    }
}

package com.example.splendit.ui

import androidx.lifecycle.SavedStateHandle
import com.example.splendit.data.InMemoryGroupRepository
import com.example.splendit.data.InMemorySeenSpins
import com.example.splendit.data.SeedData
import com.example.splendit.data.SeedData.ME
import com.example.splendit.data.model.Jackpot
import com.example.splendit.data.model.Message
import com.example.splendit.data.model.PayMethod
import com.example.splendit.data.model.SpinStatus
import com.example.splendit.data.model.SplitMode
import com.example.splendit.domain.ChatText
import com.example.splendit.domain.ExpenseDate
import com.example.splendit.domain.Ledger
import com.example.splendit.domain.Wheel
import com.example.splendit.ui.group.GamePhase
import com.example.splendit.ui.group.GroupViewModel
import com.example.splendit.ui.group.JackpotUiState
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
        return repo to GroupViewModel(repo, handle)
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
    fun theChat_isInTheOrderThingsWerePosted_oldestFirst_withEachBillsOwnDate() = runTest {
        val day = ExpenseDate.DAY_MILLIS
        val today = 1_798_243_200_000L
        var now = today + day / 2
        val repo = InMemoryGroupRepository(initial = SeedData.groups, clock = { now })
        val vm = GroupViewModel(
            repo,
            SavedStateHandle(mapOf(Routes.ARG_GROUP_ID to "g2")),
            clock = { now }
        )
        fun post(title: String, date: Long) {
            now += 1_000
            val members = listOf(ME, "oliver")
            repo.postExpense("g2", title, 100.0, "oliver", PayMethod.EVEN, members, null, date)
        }
        post("Yesterday's taxi", today - day)
        post("Today's lunch", today)
        // Added last, but it happened two days ago: still last, as in a chat, with its date.
        post("Forgotten receipt", today - 2 * day)
        now += 1_000
        val lunch = repo.group("g2")!!.messages.filterIsInstance<Message.Expense>()
            .first { it.title == "Today's lunch" }
        repo.pay("g2", lunch.id, ME)

        val titles = vm.uiState.value.transactions.takeLast(4).map {
            when (it) {
                is TransactionItem.Bill -> it.title
                is TransactionItem.Settlement -> it.line
                is TransactionItem.SpinRequest -> it.title
                is TransactionItem.Text -> it.text
                is TransactionItem.Note -> it.text
            }
        }
        assertEquals(
            listOf("Yesterday's taxi", "Today's lunch", "Forgotten receipt", "You paid Oliver"),
            titles
        )
        val receipt = vm.uiState.value.transactions.filterIsInstance<TransactionItem.Bill>()
            .single { it.title == "Forgotten receipt" }
        assertTrue(
            receipt.dateLabel,
            receipt.dateLabel != "Today" && receipt.dateLabel != "Yesterday"
        )
        assertTrue(
            "history comes first",
            vm.uiState.value.transactions.first() is TransactionItem.Note
        )
        val settlement = vm.uiState.value.transactions.last() as TransactionItem.Settlement
        assertTrue(settlement.mine)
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
        val spinId = vm.uiState.value.transactions.filterIsInstance<TransactionItem.SpinRequest>()
            .single().id
        listOf("oliver", "ida", "lucas").forEach { repo.answerSpinAs("g2", spinId, it, true) }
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
    fun aSpin_isARequest_notADraw_andCountsInNoBalance() = runTest {
        val (repo, vm) = setUp("g2")
        val before = Ledger.debts(repo.group("g2")!!)
        vm.fillDraft(PayMethod.WHEEL)
        assertEquals("Ask everyone to spin", vm.uiState.value.sheet!!.continueLabel)

        vm.startGame()

        assertNull("nothing is drawn on the phone", vm.uiState.value.game)
        assertNull(vm.uiState.value.sheet)
        val request = vm.uiState.value.transactions.last() as TransactionItem.SpinRequest
        assertTrue("mine, on the right", request.mine)
        assertEquals("Dinner", request.title)
        assertEquals("You asked to spin for it", request.line)
        assertTrue(request.waiting, request.waiting.startsWith("Waiting for Oliver, Ida and Lucas"))
        assertEquals("You 25% · Oliver 25% · Ida 25% · Lucas 25%", request.segments)
        assertFalse("I agreed by asking", request.canAnswer)
        assertEquals("in no balance", before, Ledger.debts(repo.group("g2")!!))
    }

    @Test
    fun whenAllSayYes_theDrawPlaysByItselfOnce_landsOnThePayer_andCanBeWatchedAgain() = runTest {
        val (repo, vm) = setUp("g2")
        val seen = InMemorySeenSpins()
        val handle = SavedStateHandle(mapOf(Routes.ARG_GROUP_ID to "g2"))
        val watcher = GroupViewModel(repo, handle, seen)
        vm.fillDraft(PayMethod.WHEEL)
        vm.onSplitModeChange(SplitMode.PERCENT)
        vm.onSlide("lucas", 70f)
        vm.startGame()
        val spinId = vm.uiState.value.transactions.filterIsInstance<TransactionItem.SpinRequest>()
            .single().id
        repo.answerSpinAs("g2", spinId, "oliver", true)
        repo.answerSpinAs("g2", spinId, "ida", true)
        runCurrent()
        assertNull("not until everyone agrees", watcher.uiState.value.game)
        repo.answerSpinAs("g2", spinId, "lucas", true)
        runCurrent()

        val bill = repo.group("g2")!!.messages.single { it.id == spinId } as Message.Expense
        val drawn = bill.spin!!
        assertEquals(SpinStatus.DRAWN, drawn.status)
        assertEquals(drawn.winner, bill.payer)
        assertEquals(PayMethod.WHEEL, bill.method)
        val playing = watcher.uiState.value.game!!
        assertTrue(playing.replay)
        assertEquals(GamePhase.BUSY, playing.phase)
        assertEquals(bill.payer, playing.winner)
        assertEquals("the segments are the shares", drawn.weights, playing.wheelWeights)
        assertEquals(0.7, playing.wheelWeights[3] / playing.wheelWeights.sum(), 1e-9)

        advanceTimeBy(GroupViewModel.SPIN_START_MILLIS + 1)
        runCurrent()
        val rotation = watcher.uiState.value.game!!.rotation
        assertTrue(rotation >= 360f * 7)
        // The pointer (12 o'clock) ends inside the payer's slice.
        val segment = Wheel.segments(playing.participants, playing.wheelWeights)
            .single { it.id == bill.payer }
        val under = (360f - rotation % 360f) % 360f
        assertTrue(
            "$under in $segment",
            under in segment.startAngle..(segment.startAngle + segment.sweep)
        )

        advanceTimeBy(GroupViewModel.SPIN_MILLIS + 1)
        runCurrent()
        assertEquals(GamePhase.DONE, watcher.uiState.value.game!!.phase)
        watcher.closeGame()
        assertNull(watcher.uiState.value.game)
        assertNull("watching is not adding an expense", watcher.uiState.value.sheet)

        val again = GroupViewModel(repo, handle, seen)
        runCurrent()
        assertNull("it plays by itself only once", again.uiState.value.game)
        val card = again.uiState.value.transactions.filterIsInstance<TransactionItem.Bill>()
            .single { it.id == spinId }
        assertTrue(card.canWatch)
        assertFalse(card.canEdit)
        again.watchSpin(spinId)
        advanceTimeBy(GroupViewModel.SPIN_START_MILLIS + 1)
        runCurrent()
        assertEquals("the same stop every time", rotation, again.uiState.value.game!!.rotation)
        assertEquals(bill.payer, again.uiState.value.game!!.winner)
    }

    @Test
    fun aNo_fallsBackToTheNormalSplit_paidByWhoAsked_andNothingPlays() = runTest {
        val (repo, vm) = setUp("g2")
        vm.fillDraft(PayMethod.WHEEL)
        vm.startGame()
        val spinId = vm.uiState.value.transactions.filterIsInstance<TransactionItem.SpinRequest>()
            .single().id
        repo.answerSpinAs("g2", spinId, "oliver", true)

        repo.answerSpinAs("g2", spinId, "ida", false)
        runCurrent()

        assertNull(vm.uiState.value.game)
        fun bill() = vm.uiState.value.transactions.filterIsInstance<TransactionItem.Bill>()
            .single { it.id == spinId }
        assertEquals("SPLIT", bill().method)
        assertEquals("You pay the bill", bill().payerLine)
        assertEquals("Ida said no to the spin, so it's split as usual", bill().spinNote)
        assertFalse(bill().canWatch)
        // Now it counts: Ida's 100 kr quarter on top of the 80 kr she owed me.
        val debts = Ledger.debts(repo.group("g2")!!)
        assertEquals(180.0, debts.single { it.from == "ida" && it.to == ME }.amount, 1e-9)

        repo.answerSpinAs("g2", spinId, "lucas", true)
        assertEquals("a late answer changes nothing", "SPLIT", bill().method)
    }

    @Test
    fun aSpinNotEveryoneAgreesTo_inADay_isSplitAsUsual() = runTest {
        val (repo, vm) = setUp("g2")
        vm.fillDraft(PayMethod.WHEEL)
        vm.startGame()
        val spinId = vm.uiState.value.transactions.filterIsInstance<TransactionItem.SpinRequest>()
            .single().id

        repo.expireSpin("g2", spinId)

        val bill = vm.uiState.value.transactions.filterIsInstance<TransactionItem.Bill>()
            .single { it.id == spinId }
        assertEquals(
            "Not everyone agreed to the spin in 24 hours, so it's split as usual",
            bill.spinNote
        )
    }

    @Test
    fun someoneElsesSpin_isMineToAnswer_once() = runTest {
        val spin = Message.Spin(
            id = "s1",
            from = "oliver",
            title = "Pizza",
            total = 300.0,
            participants = listOf(ME, "oliver", "ida"),
            shares = null,
            status = SpinStatus.PENDING,
            answers = mapOf("oliver" to true),
            timestamp = 1_000,
            date = ExpenseDate.day(1_000)
        )
        val groups = SeedData.groups.map {
            if (it.id == "g2") it.copy(messages = it.messages + spin) else it
        }
        val repo = InMemoryGroupRepository(initial = groups)
        val vm = GroupViewModel(repo, SavedStateHandle(mapOf(Routes.ARG_GROUP_ID to "g2")))
        fun card() = vm.uiState.value.transactions
            .filterIsInstance<TransactionItem.SpinRequest>()
            .single()
        assertTrue(card().canAnswer)
        assertEquals("Oliver wants to spin for it", card().line)
        assertTrue(card().waiting, card().waiting.startsWith("If anyone says no"))

        vm.answerSpin("s1", true)

        assertFalse(card().canAnswer)
        assertEquals("You said yes", card().myAnswer)
        assertTrue(card().waiting, card().waiting.startsWith("Waiting for Ida"))
        vm.answerSpin("s1", false)
        assertEquals("one answer each", "You said yes", card().myAnswer)
    }

    // Chat

    @Test
    fun iWriteToTheGroup_itLandsAtTheBottom_mine_andTheFieldClears() = runTest {
        val (repo, vm) = setUp("g2")
        val before = repo.group("g2")!!.messages.size
        vm.onChatTextChange("   ")
        vm.sendText()
        assertEquals("nothing to send", before, repo.group("g2")!!.messages.size)

        vm.onChatTextChange("  Who has the key?  ")
        vm.sendText()

        val sent = vm.uiState.value.transactions.last() as TransactionItem.Text
        assertEquals("Who has the key?", sent.text)
        assertTrue(sent.mine)
        assertNull("no name on my own", sent.sender)
        assertEquals("", vm.uiState.value.chatText)
        assertEquals(before + 1, repo.group("g2")!!.messages.size)
    }

    @Test
    fun othersMessages_areOnTheLeft_withTheirName_andNoStatus() = runTest {
        val (repo, _) = setUp("g2")
        val text = Message.Text("t1", "oliver", "On my way", timestamp = 1_000)
        val groups = repo.groups.value.map {
            if (it.id == "g2") it.copy(messages = it.messages + text) else it
        }
        val vm = GroupViewModel(
            InMemoryGroupRepository(initial = groups),
            SavedStateHandle(mapOf(Routes.ARG_GROUP_ID to "g2"))
        )
        val item = vm.uiState.value.transactions.last() as TransactionItem.Text
        assertFalse(item.mine)
        assertEquals("Oliver", item.sender)
        assertNull(item.sync)
    }

    @Test
    fun aMessageIsCappedAtWhatTheServerTakes() = runTest {
        val (_, vm) = setUp("g2")
        vm.onChatTextChange("x".repeat(ChatText.MAX_LENGTH + 50))
        assertEquals(ChatText.MAX_LENGTH, vm.uiState.value.chatText.length)
    }

    @Test
    fun closingTheConfirmStepReturnsToTheSheet() = runTest {
        val (_, vm) = setUp("g2")
        vm.fillDraft(PayMethod.EVEN)
        vm.startGame()
        vm.closeGame()
        assertNull(vm.uiState.value.game)
        assertNotNull(vm.uiState.value.sheet)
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
            val vm = GroupViewModel(repo, handle, clock = { now })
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

    // Jackpot (FR-07)

    /** A draw that always lands on the first member (me, in the seed). */
    private object FirstMember : Random() {
        override fun nextBits(bitCount: Int) = 0
    }

    private fun withJackpot(groupId: String, jackpot: Jackpot): InMemoryGroupRepository =
        InMemoryGroupRepository(
            initial = SeedData.groups.map {
                if (it.id ==
                    groupId
                ) {
                    it.copy(jackpot = jackpot)
                } else {
                    it
                }
            },
            random = FirstMember
        )

    private fun open(repo: InMemoryGroupRepository, groupId: String) =
        GroupViewModel(repo, SavedStateHandle(mapOf(Routes.ARG_GROUP_ID to groupId)))

    private fun GroupViewModel.jackpot(): JackpotUiState = uiState.value.jackpot!!

    @Test
    fun noJackpot_noCard() = runTest {
        assertNull(setUp("g1").second.uiState.value.jackpot)
    }

    @Test
    fun theJackpotCard_showsHowFullItIs_andWhatIPutIn() = runTest {
        val repo = withJackpot("g2", Jackpot(500.0, 120.0, mapOf(ME to 30.0, "ida" to 90.0)))
        val card = open(repo, "g2").jackpot()

        assertEquals("120 kr of 500 kr", card.amounts)
        assertEquals(0.24f, card.progress, 1e-6f)
        assertEquals("Each paid share adds 10% until it's full", card.line)
        assertEquals("You put in 30 kr", card.mine)
        assertFalse("not full", card.canReady)
    }

    @Test
    fun payingMyShare_addsTenPercentToThePot() = runTest {
        val repo = withJackpot("g1", Jackpot(500.0, 0.0))
        val vm = open(repo, "g1")

        vm.settleAll()

        assertEquals("10% of the 210 kr I owed", "21 kr of 500 kr", vm.jackpot().amounts)
        assertEquals("You put in 21 kr", vm.jackpot().mine)
    }

    @Test
    fun whenFull_everyoneGetsReady_theDrawPlaysByItself_andTheWinIsABill() = runTest {
        val repo = withJackpot("g2", Jackpot(30.0, 30.0, mapOf("oliver" to 30.0)))
        val vm = open(repo, "g2")
        val before = Ledger.balance(repo.group("g2")!!, ME)
        assertTrue(vm.jackpot().canReady)
        assertEquals("Full! The wheel spins when everyone is ready", vm.jackpot().line)

        vm.readyForJackpot()
        assertFalse(vm.jackpot().canReady)
        assertEquals("Full · 1 of 4 ready · waiting for Oliver, Ida, Lucas", vm.jackpot().line)
        repo.readyAs("g2", "oliver")
        repo.readyAs("g2", "ida")
        runCurrent()
        assertNull("not until everyone is ready", vm.uiState.value.game)
        repo.readyAs("g2", "lucas")
        runCurrent()

        val bill = repo.group("g2")!!.messages.filterIsInstance<Message.Expense>().last()
        assertEquals(PayMethod.JACKPOT to ME, bill.method to bill.payer)
        val playing = vm.uiState.value.game!!
        assertEquals(PayMethod.JACKPOT to ME, playing.type to playing.winner)
        assertEquals(
            "everyone has the same chance",
            listOf(1.0, 1.0, 1.0, 1.0),
            playing.wheelWeights
        )
        assertEquals("You won the jackpot", playing.winnerLine)
        assertEquals("only who put something in sends it", 1, playing.owes.size)
        assertEquals("30 kr", playing.owes.single().amount)
        assertEquals("0 kr of 30 kr", vm.jackpot().amounts)
        assertTrue("a new pot, not ready again", !vm.jackpot().canReady)

        val card = vm.uiState.value.transactions.filterIsInstance<TransactionItem.Bill>()
            .single { it.id == bill.id }
        assertEquals("JACKPOT" to "You won the jackpot", card.method to card.payerLine)
        assertTrue(card.canWatch)
        assertFalse(card.canEdit)
        assertEquals(
            "Oliver owes me what he put in",
            30.0,
            Ledger.balance(repo.group("g2")!!, ME) - before,
            1e-9
        )
    }
}

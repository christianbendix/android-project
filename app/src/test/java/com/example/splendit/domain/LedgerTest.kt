package com.example.splendit.domain

import com.example.splendit.data.SeedData
import com.example.splendit.data.SeedData.ME
import com.example.splendit.data.model.Currency
import com.example.splendit.data.model.Jackpot
import com.example.splendit.data.model.Message
import com.example.splendit.data.model.PayMethod
import com.example.splendit.data.model.SpinStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LedgerTest {
    private fun seed(id: String) = SeedData.groups.first { it.id == id }

    private fun expense(shares: Map<String, Double>? = null) = Message.Expense(
        id = "1",
        from = ME,
        title = "Dinner",
        total = 400.0,
        payer = ME,
        method = PayMethod.EVEN,
        participants = listOf(ME, "mads", "sofie", "emil"),
        shares = shares,
        timestamp = 0
    )

    /** The same group as "balances in øre" in backend/scripts/test_rules.mjs. */
    @Test
    fun balanceOre_matchesTheServer_andOnlyZeroCanBeRemoved() {
        fun e(
            id: String,
            payer: String,
            total: Double,
            participants: List<String>,
            shares: Map<String, Double>? = null,
            paid: Set<String> = emptySet()
        ) = Message.Expense(
            id = id,
            from = payer,
            title = id,
            total = total,
            payer = payer,
            method = PayMethod.EVEN,
            participants = participants,
            shares = shares,
            paid = paid,
            timestamp = 0
        )
        val group = seed("g1").copy(
            members = listOf("peter", "sofie", "mads", "emil"),
            messages = listOf(
                e("e1", "peter", 100.0, listOf("peter", "sofie", "mads")),
                e(
                    "e2",
                    "sofie",
                    90.0,
                    listOf("peter", "sofie"),
                    mapOf(
                        "peter" to 1 / 3.0,
                        "sofie" to 2 / 3.0
                    )
                ),
                e("e3", "mads", 50.0, listOf("mads", "emil"), paid = setOf("emil"))
            )
        )

        assertEquals(6667L - 3000, Ledger.balanceOre(group, "peter"))
        assertEquals(3000L - 3333, Ledger.balanceOre(group, "sofie"))
        assertEquals(-3333L, Ledger.balanceOre(group, "mads"))
        assertEquals(0L, Ledger.balanceOre(group, "emil"))
        assertTrue(Ledger.canRemove(group, "emil"))
        assertFalse(Ledger.canRemove(group, "mads"))
        assertFalse(Ledger.canRemove(group, "peter"))

        // Mads pays Peter: he is at 0 and can go.
        val (settled, _) = Ledger.pay(group, "e1", "mads")!!
        assertEquals(0L, Ledger.balanceOre(settled, "mads"))
        assertTrue(Ledger.canRemove(settled, "mads"))
    }

    @Test
    fun equalShareSplitsTotalByParticipants() {
        assertEquals(100.0, Ledger.share(expense(), "mads"), 1e-9)
    }

    @Test
    fun customShareUsesFraction() {
        val e = expense(mapOf(ME to 0.5, "mads" to 0.25, "sofie" to 0.25, "emil" to 0.0))
        assertEquals(100.0, Ledger.share(e, "mads"), 1e-9)
        assertEquals(0.0, Ledger.share(e, "emil"), 1e-9)
    }

    @Test
    fun balanceIsNegativeWhenIOweTheGroup() {
        // Roskilde: Mads paid 840 for four people, I have not paid my 210.
        assertEquals(-210.0, Ledger.balance(seed("g1"), ME), 1e-9)
    }

    @Test
    fun balanceIsPositiveWhenOthersOweMe() {
        // Kitchen K4: I paid 320 for four, only Oliver has paid me back.
        assertEquals(160.0, Ledger.balance(seed("g2"), ME), 1e-9)
    }

    @Test
    fun debtsListWhoOwesWhom_andNetOutBetweenTwoPeople() {
        val group = seed("g1").copy(
            members = listOf(ME, "mads", "sofie"),
            messages = listOf(
                // Mads paid 300 for the three of us: Sofie and I owe him 100 each.
                expense().copy(
                    id = "a",
                    payer = "mads",
                    total = 300.0,
                    participants = listOf(ME, "mads", "sofie")
                ),
                // I paid 60 for Mads and me: Mads owes me 30, which comes off what I owe him.
                expense().copy(id = "b", total = 60.0, participants = listOf(ME, "mads"))
            )
        )

        val debts = Ledger.debts(group)

        assertEquals(
            listOf(Ledger.Debt("sofie", "mads", 100.0), Ledger.Debt(ME, "mads", 70.0)),
            debts
        )
        val balances = Ledger.balances(group)
        assertEquals(170.0, balances.getValue("mads"), 1e-9)
        assertEquals(-70.0, balances.getValue(ME), 1e-9)
        assertEquals(-100.0, balances.getValue("sofie"), 1e-9)
        assertEquals("balances add up to zero", 0.0, balances.values.sum(), 1e-9)
    }

    @Test
    fun paidSharesAreNotDebts_andSettledMembersAreStillListed() {
        val group = seed("g1").copy(
            members = listOf(ME, "mads", "sofie", "emil"),
            messages = listOf(expense().copy(paid = setOf("mads", "sofie")))
        )

        assertEquals(listOf(Ledger.Debt("emil", ME, 100.0)), Ledger.debts(group))
        assertEquals(0.0, Ledger.balances(group).getValue("mads"), 1e-9)
        assertEquals(4, Ledger.balances(group).size)
    }

    @Test
    fun balanceIsZeroWhenSettled() {
        assertEquals(0.0, Ledger.balance(seed("g4"), ME), 1e-9)
    }

    @Test
    fun payMarksMyShareAsPaid() {
        val (paid, share) = Ledger.pay(seed("g1"), messageId = "4", personId = ME)!!
        val bill = paid.messages.filterIsInstance<Message.Expense>().single()
        assertTrue(ME in bill.paid)
        assertEquals(210.0, share, 1e-9)
        assertEquals(0.0, Ledger.balance(paid, ME), 1e-9)
    }

    @Test
    fun payingTwiceDoesNothing() {
        val once = Ledger.pay(seed("g1"), "4", ME)!!.first
        assertNull(Ledger.pay(once, "4", ME))
    }

    @Test
    fun formatsDanishKroner() {
        assertEquals("1.234 kr", formatMoney(1234.4, Currency.DKK))
        assertEquals("210 kr", formatMoney(-210.0, Currency.DKK))
        assertEquals("€50", formatMoney(50.0, Currency.EUR))
    }

    @Test
    fun initialsFromGroupName() {
        assertEquals("RS", Ledger.initials("roskilde summer 2027"))
        assertEquals("K", Ledger.initials("  Kitchen "))
    }

    /** The same cases as "delete group" in backend/scripts/test_rules.mjs. */
    @Test
    fun aGroupCanBeDeleted_onlyWhenEveryoneIsAtZero_thePotIsEmpty_andNoSpinWaits() {
        val bill = expense().copy(participants = listOf(ME, "mads"))
        val open = seed("g1").copy(members = listOf(ME, "mads"), messages = listOf(bill))
        assertEquals(Ledger.DeleteProblem.UNSETTLED, Ledger.deleteProblem(open))

        val settled = open.copy(messages = listOf(bill.copy(paid = setOf("mads"))))
        assertNull(Ledger.deleteProblem(settled))
        assertNull("no bills at all", Ledger.deleteProblem(open.copy(messages = emptyList())))

        assertEquals(
            Ledger.DeleteProblem.JACKPOT,
            Ledger.deleteProblem(settled.copy(jackpot = Jackpot(max = 100.0, pot = 10.0)))
        )
        val waiting = Message.Spin(
            id = "s1",
            from = ME,
            title = "Taxi",
            total = 120.0,
            participants = listOf(ME, "mads"),
            shares = null,
            status = SpinStatus.PENDING,
            timestamp = 0,
            date = 0
        )
        assertEquals(
            Ledger.DeleteProblem.SPIN,
            Ledger.deleteProblem(settled.copy(messages = settled.messages + waiting))
        )
        assertNull(
            "a decided spin is history",
            Ledger.deleteProblem(
                settled.copy(messages = settled.messages + waiting.copy(status = SpinStatus.DRAWN))
            )
        )
    }
}

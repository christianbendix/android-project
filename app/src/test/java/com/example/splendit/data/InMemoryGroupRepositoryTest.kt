package com.example.splendit.data

import com.example.splendit.data.SeedData.ME
import com.example.splendit.data.model.Message
import com.example.splendit.data.model.PayMethod
import com.example.splendit.domain.Ledger
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** 2026-12-26, as an expense date is stored. */
private const val DAY = 1_798_243_200_000L

@OptIn(ExperimentalCoroutinesApi::class)
class InMemoryGroupRepositoryTest {
    @Test
    fun createGroupPutsItFirstWithMeAsAdmin() = runTest {
        val repo = InMemoryGroupRepository(clock = { 1_000L })
        val id = repo.createGroup("Roskilde 2027", "Festival week", null, listOf("mads"))

        val g = repo.groups.value.first()
        assertEquals(id, g.id)
        assertEquals(listOf(ME, "mads"), g.members)
        assertEquals(ME, g.createdBy)
        assertEquals("Festival week", g.description)
        assertEquals("R2", g.initials)
        val texts = g.messages.filterIsInstance<Message.System>().map { it.text }
        assertEquals("You created the group", texts[0])
    }

    @Test
    fun payingAddsASettlement() = runTest {
        val repo = InMemoryGroupRepository()
        repo.pay("g1", "4", ME)
        val last = repo.group("g1")!!.messages.last() as Message.Payment
        assertEquals(listOf(ME, "mads", "4"), listOf(last.from, last.to, last.expenseId))
        assertEquals(210.0, last.amount, 1e-9)
        assertEquals(0.0, Ledger.balance(repo.group("g1")!!, ME), 1e-9)
    }

    @Test
    fun postedBillStaysUnpaidUntilMembersPay() = runTest {
        val repo = InMemoryGroupRepository()
        repo.postExpense(
            "g2",
            "Pizza",
            400.0,
            ME,
            PayMethod.EVEN,
            listOf(ME, "oliver", "ida", "lucas"),
            null,
            date = DAY
        )
        val bill = repo.group("g2")!!.messages.filterIsInstance<Message.Expense>().last()
        assertTrue(bill.paid.isEmpty())
        assertEquals(ME, bill.from)
    }

    @Test
    fun findUserMatchesPhoneWithCountryCode() = runTest {
        val repo = InMemoryGroupRepository()
        val found = repo.findUser("+4522410819") as UserLookup.Found
        assertEquals("mads", found.person.id)
        assertEquals(UserLookup.NotFound, repo.findUser("+4599999999"))
    }

    @Test
    fun coveredParticipantsStartAsPaid() = runTest {
        val repo = InMemoryGroupRepository()
        val shares = mapOf(ME to 0.5, "oliver" to 0.25, "ida" to 0.25, "lucas" to 0.0)
        repo.postExpense(
            "g2",
            "Taxi",
            200.0,
            ME,
            PayMethod.EVEN,
            shares.keys.toList(),
            shares,
            date = DAY
        )
        val bill = repo.group("g2")!!.messages.filterIsInstance<Message.Expense>().last()
        assertEquals(setOf("lucas"), bill.paid)
    }
}

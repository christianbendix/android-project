package com.example.splendit.ui

import androidx.lifecycle.SavedStateHandle
import com.example.splendit.R
import com.example.splendit.data.InMemoryGroupRepository
import com.example.splendit.data.SeedData
import com.example.splendit.data.SeedData.ME
import com.example.splendit.data.model.Jackpot
import com.example.splendit.data.model.Message
import com.example.splendit.data.model.PayMethod
import com.example.splendit.ui.editgroup.EditGroupViewModel
import com.example.splendit.ui.navigation.Routes
import kotlinx.coroutines.ExperimentalCoroutinesApi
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
class EditGroupViewModelTest {
    @get:Rule
    val main = MainDispatcherRule()

    private val repo = InMemoryGroupRepository()

    private fun open(groupId: String) =
        EditGroupViewModel(repo, SavedStateHandle(mapOf(Routes.ARG_GROUP_ID to groupId)))

    @Test
    fun adminRenamesAndChangesMembers() = runTest {
        // Kitchen K4 is mine.
        val vm = open("g2")
        assertTrue(vm.uiState.value.isAdmin)
        assertFalse("nothing to save yet", vm.uiState.value.canSave)
        assertTrue("mads" in vm.uiState.value.suggestions.map { it.id })

        vm.onNameChange("Kitchen K5")
        vm.onDescriptionChange("Shared groceries")
        vm.remove("oliver")
        vm.add("mads")
        assertTrue(vm.uiState.value.canSave)
        assertFalse("mads" in vm.uiState.value.suggestions.map { it.id })

        assertTrue(vm.save())

        val g = repo.group("g2")!!
        assertEquals("Kitchen K5", g.name)
        assertEquals("Shared groceries", g.description)
        assertEquals(setOf(ME, "ida", "lucas", "mads"), g.members.toSet())
        val notes = g.messages.filterIsInstance<Message.Change>().map { it.text }
        assertTrue(notes.toString(), "You removed Oliver" in notes && "You added Mads" in notes)
    }

    @Test
    fun someoneWhoOwesMoney_cantBeRemoved_andTheRowSaysWhy() = runTest {
        val vm = open("g2")
        fun row(id: String) = vm.uiState.value.members.single { it.id == id }

        // Ida owes me 80 kr; Oliver has paid his share.
        assertFalse(row("ida").canRemove)
        assertEquals("Owes 80 kr", row("ida").blockedReason)
        assertTrue(row("oliver").canRemove)
        assertNull(row("oliver").blockedReason)

        vm.remove("ida")
        assertTrue("ida" in vm.uiState.value.members.map { it.id })
        assertFalse(vm.uiState.value.canSave)

        // Once she pays, she can go.
        repo.pay("g2", "2", "ida")
        runCurrent()
        assertTrue(row("ida").canRemove)
        vm.remove("ida")
        assertTrue(vm.save())
        assertFalse("ida" in repo.group("g2")!!.members)
    }

    @Test
    fun someoneOwedMoney_cantBeRemovedEither() = runTest {
        // Oliver has paid his share in Kitchen K4; now he pays a 100 kr taxi for him and me.
        repo.postExpense(
            "g2",
            "Taxi",
            100.0,
            "oliver",
            PayMethod.EVEN,
            listOf(ME, "oliver"),
            null,
            date = 0
        )
        val vm = open("g2")
        val oliver = vm.uiState.value.members.single { it.id == "oliver" }

        assertFalse(oliver.canRemove)
        assertEquals("Is owed 50 kr", oliver.blockedReason)

        // The repository refuses it too, whatever the screen sends.
        val g = repo.group("g2")!!
        repo.updateGroup("g2", g.name, g.description, g.members - "oliver")
        assertTrue("oliver" in repo.group("g2")!!.members)
    }

    @Test
    fun iCantBeRemoved_andTheNameCantBeEmpty() = runTest {
        val vm = open("g2")

        vm.remove(ME)
        assertTrue(ME in vm.uiState.value.members.map { it.id })
        assertFalse(vm.uiState.value.members.single { it.id == ME }.removable)

        vm.onNameChange("  ")
        assertFalse(vm.uiState.value.canSave)
        assertFalse(vm.save())
    }

    @Test
    fun othersCanOnlyLook() = runTest {
        // Roskilde's admin is Mads.
        val vm = open("g1")

        vm.onNameChange("Hijacked")
        vm.remove("sofie")

        with(vm.uiState.value) {
            assertFalse(isAdmin)
            assertEquals("Mads Holm", adminName)
            assertEquals("Roskilde 2026", name)
            assertEquals(4, members.size)
            assertTrue(members.none { it.removable })
            assertEquals("Admin", members.first().tag)
            assertFalse(canSave)
        }
        assertFalse(vm.save())
    }

    @Test
    fun lookup_addsSomeoneNew_andExplainsWhatWentWrong() = runTest {
        val vm = open("g2")

        vm.onLookupChange("not a number")
        vm.addLookup()
        assertEquals(R.string.lookup_invalid, vm.uiState.value.lookupError)

        vm.onLookupChange("+45 52 18 46 31") // Oliver, already in the group
        vm.addLookup()
        runCurrent()
        assertEquals(R.string.lookup_member, vm.uiState.value.lookupError)

        vm.onLookupChange("30 59 81 22") // Clara, +45 assumed
        vm.addLookup()
        runCurrent()
        assertNull(vm.uiState.value.lookupError)
        assertEquals("", vm.uiState.value.lookup)
        assertTrue("clara" in vm.uiState.value.members.map { it.id })
    }

    @Test
    fun aNameOver40Characters_cantBeSaved() = runTest {
        val vm = open("g2")

        vm.onNameChange("K".repeat(41))
        assertTrue(vm.uiState.value.nameTooLong)
        assertFalse(vm.uiState.value.canSave)
        assertFalse(vm.save())
        assertEquals("Kitchen K4", repo.group("g2")!!.name)

        vm.onNameChange("K".repeat(40))
        assertTrue(vm.save())
        assertEquals("K".repeat(40), repo.group("g2")!!.name)
    }

    // Jackpot (FR-07)

    private fun withJackpot(groupId: String, jackpot: Jackpot) = InMemoryGroupRepository(
        initial = SeedData.groups.map { if (it.id == groupId) it.copy(jackpot = jackpot) else it }
    )

    private fun open(repo: InMemoryGroupRepository, groupId: String) =
        EditGroupViewModel(repo, SavedStateHandle(mapOf(Routes.ARG_GROUP_ID to groupId)))

    @Test
    fun theAdminTurnsOnTheJackpot_withTheSwitch_andCanChangeTheMax() = runTest {
        val vm = open("g2")
        assertFalse(vm.uiState.value.jackpotOn)
        assertTrue(vm.uiState.value.jackpotHint.startsWith("Off."))

        vm.onJackpotToggle(true)
        assertEquals("starts with a max to change", "500", vm.uiState.value.jackpot)
        vm.onJackpotChange("")
        assertEquals("Enter the max for the pot", vm.uiState.value.jackpotHint)
        assertFalse(vm.uiState.value.canSave)
        vm.onJackpotChange("500")

        assertTrue(vm.uiState.value.canSave)
        assertEquals(
            "The pot starts empty · each paid share adds 10%",
            vm.uiState.value.jackpotHint
        )
        assertTrue(vm.save())
        val g = repo.group("g2")!!
        assertEquals(500.0, g.jackpot!!.max, 1e-9)
        assertTrue(
            g.messages.any {
                it is Message.Change &&
                    it.text == "You set the jackpot to 500 kr"
            }
        )
    }

    @Test
    fun theMax_cantGoBelowThePot_norOffWhileItHoldsMoney() = runTest {
        val vm = open(withJackpot("g2", Jackpot(500.0, 120.0, mapOf("ida" to 120.0))), "g2")
        assertTrue(vm.uiState.value.jackpotOn)
        assertEquals("500", vm.uiState.value.jackpot)
        assertEquals("120 kr in the pot · each paid share adds 10%", vm.uiState.value.jackpotHint)

        vm.onJackpotChange("100")
        assertTrue(vm.uiState.value.jackpotError)
        assertEquals("The pot already holds 120 kr", vm.uiState.value.jackpotHint)
        assertFalse(vm.uiState.value.canSave)

        vm.onJackpotToggle(false)
        assertEquals(
            "The pot holds 120 kr, so it stays on until it's drawn",
            vm.uiState.value.jackpotHint
        )
        assertFalse(vm.uiState.value.canSave)
        vm.onJackpotToggle(true)
        vm.onJackpotChange("1.2.3")
        assertEquals("Enter the max for the pot", vm.uiState.value.jackpotHint)
        vm.onJackpotChange("abc")
        assertEquals("only an amount can be typed", "", vm.uiState.value.jackpot)

        vm.onJackpotChange("800")
        assertTrue(vm.save())
    }

    @Test
    fun someoneWithMoneyInThePot_cantBeRemoved_andTheRowSaysWhy() = runTest {
        val vm = open(withJackpot("g2", Jackpot(500.0, 30.0, mapOf("oliver" to 30.0))), "g2")
        val oliver = vm.uiState.value.members.single { it.id == "oliver" }
        assertFalse(oliver.canRemove)
        assertEquals("Has 30 kr in the jackpot", oliver.blockedReason)
    }

    @Test
    fun otherMembers_seeTheJackpot_butCantChangeIt() = runTest {
        val vm = open(withJackpot("g1", Jackpot(500.0, 120.0)), "g1")
        assertFalse(vm.uiState.value.isAdmin)
        assertEquals("120 kr of 500 kr", vm.uiState.value.jackpotSummary)
        assertEquals(
            "Off · only the admin can turn it on",
            open(repo, "g1").uiState.value.jackpotSummary
        )
    }

    @Test
    fun theAdminTurnsAnEmptyJackpotOff() = runTest {
        val r = withJackpot("g2", Jackpot(500.0, 0.0))
        val vm = open(r, "g2")
        vm.onJackpotToggle(false)
        assertTrue(vm.save())
        assertNull(r.group("g2")!!.jackpot)
    }

    @Test
    fun theAdminDeletesASettledGroup() = runTest {
        val id = repo.createGroup("Padel", "", null, listOf("mads"))
        val vm = open(id)
        assertTrue(vm.uiState.value.canDelete)
        assertNull(vm.uiState.value.deleteBlocked)

        assertTrue(vm.delete())
        assertNull(repo.group(id))
    }

    @Test
    fun aGroupWhereSomeoneOwes_cantBeDeleted_andSaysWhy() = runTest {
        val vm = open("g2")
        assertTrue(vm.uiState.value.isAdmin)
        assertFalse(vm.uiState.value.canDelete)
        assertEquals(
            "Everyone must be settled up before the group can be deleted.",
            vm.uiState.value.deleteBlocked
        )
        assertFalse(vm.delete())
        assertNotNull(repo.group("g2"))
    }

    @Test
    fun onlyTheAdmin_canDeleteTheGroup() = runTest {
        val vm = open("g1")
        assertFalse(vm.uiState.value.isAdmin)
        assertFalse(vm.uiState.value.canDelete)
    }
}

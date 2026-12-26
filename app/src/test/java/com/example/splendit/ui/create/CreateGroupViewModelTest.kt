package com.example.splendit.ui.create

import com.example.splendit.R
import com.example.splendit.data.InMemoryGroupRepository
import com.example.splendit.data.SeedData.ME
import com.example.splendit.ui.MainDispatcherRule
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
class CreateGroupViewModelTest {
    @get:Rule
    val main = MainDispatcherRule()

    private val repo = InMemoryGroupRepository()
    private val vm = CreateGroupViewModel(repo)

    @Test
    fun lookupByDanishNumberAddsAndSelectsTheMember() = runTest {
        vm.onLookupChange("22 41 08 19")
        vm.addLookup()
        runCurrent()

        with(vm.uiState.value) {
            assertEquals(listOf("mads"), selected)
            assertEquals("Mads Holm", foundPeople.single().fullName)
            assertEquals("", lookup)
            assertNull(lookupError)
        }
    }

    @Test
    fun unknownNumberShowsAnError() = runTest {
        vm.onLookupChange("99 99 99 99")
        vm.addLookup()
        runCurrent()

        assertEquals(R.string.lookup_not_found, vm.uiState.value.lookupError)
        assertEquals(emptyList<String>(), vm.uiState.value.selected)
    }

    @Test
    fun somethingThatIsNeitherPhoneNorEmailIsRejectedWithoutARequest() = runTest {
        vm.onLookupChange("hello")
        vm.addLookup()

        assertEquals(R.string.lookup_invalid, vm.uiState.value.lookupError)
    }

    @Test
    fun createPassesNameDescriptionAndMembers() = runTest {
        vm.onNameChange("Roskilde 2027")
        vm.onDescriptionChange("Tent and food")
        vm.toggleFriend("sofie")

        val id = vm.create()!!

        val g = repo.group(id)!!
        assertEquals("Tent and food", g.description)
        assertEquals(listOf(ME, "sofie"), g.members)
    }

    @Test
    fun cannotCreate_withoutNameAndMembers() = runTest {
        val before = repo.groups.value.size

        assertNull(vm.create())
        vm.onNameChange("   ")
        vm.toggleFriend("mads")
        assertNull(vm.create())
        vm.onNameChange("Trip")
        vm.toggleFriend("mads") // deselect again
        assertNull(vm.create())

        assertEquals(before, repo.groups.value.size)
    }

    @Test
    fun friendSearch_filtersByName_andMarksSelected() = runTest {
        vm.toggleFriend("sofie")
        vm.onQueryChange("SOF")

        val item = vm.uiState.value.friends.single()
        assertEquals("sofie", item.person.id)
        assertTrue(item.selected)
    }

    @Test
    fun create_savesGroup_andResetsForm() = runTest {
        vm.onNameChange("Cabin weekend")
        vm.toggleFriend("mads")

        val id = vm.create()

        assertNotNull(id)
        val g = repo.group(id!!)!!
        assertEquals(listOf(ME, "mads"), g.members)
        assertEquals("", vm.uiState.value.name)
        assertEquals(emptyList<String>(), vm.uiState.value.selected)
    }

    @Test
    fun aNameOver40Characters_cantBeCreated_andSaysWhy() = runTest {
        vm.toggleFriend("mads")
        vm.onNameChange("x".repeat(41))

        assertTrue(vm.uiState.value.nameTooLong)
        assertEquals("41/40", vm.uiState.value.nameCounter)
        assertFalse(vm.uiState.value.canCreate)
        assertNull(vm.create())

        vm.onNameChange("x".repeat(40))
        assertFalse(vm.uiState.value.nameTooLong)
        assertNotNull(vm.create())
    }

    @Test
    fun aJackpotCanBeTurnedOnWhenCreating_andTheGroupStartsWithIt() = runTest {
        vm.onNameChange("Padel")
        vm.toggleFriend(vm.uiState.value.known.first())
        vm.onJackpotToggle(true)
        assertEquals("starts with a max to change", "500", vm.uiState.value.jackpot)

        vm.onJackpotChange("")
        assertEquals("Enter the max for the pot", vm.uiState.value.jackpotProblem)
        assertFalse(vm.uiState.value.canCreate)
        vm.onJackpotChange("250")
        assertTrue(vm.uiState.value.canCreate)

        val id = vm.create()!!
        assertEquals(250.0, repo.group(id)!!.jackpot!!.max, 1e-9)
    }

    @Test
    fun withTheSwitchOff_theNewGroupHasNoJackpot() = runTest {
        vm.onNameChange("Padel")
        vm.toggleFriend(vm.uiState.value.known.first())
        vm.onJackpotToggle(true)
        vm.onJackpotToggle(false)

        val id = vm.create()!!
        assertNull(repo.group(id)!!.jackpot)
    }
}

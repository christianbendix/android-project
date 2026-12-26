package com.example.splendit.ui

import com.example.splendit.R
import com.example.splendit.auth.FakeAuthRepository
import com.example.splendit.auth.Session
import com.example.splendit.data.InMemoryGroupRepository
import com.example.splendit.data.InMemoryNotificationSettingsStore
import com.example.splendit.ui.home.BalanceKind
import com.example.splendit.ui.home.HomeFilter
import com.example.splendit.ui.home.HomeViewModel
import com.example.splendit.ui.profile.NotificationKind
import com.example.splendit.ui.profile.ProfileViewModel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/** Home and Profile show the signed-in account; Profile is where the user logs out. */
@OptIn(ExperimentalCoroutinesApi::class)
class AccountViewModelsTest {
    @get:Rule
    val main = MainDispatcherRule()

    private val session = Session("tok", "qqw7x1psxmeuq72", "peter@example.com", "Peter Hansen")

    // The UI states use WhileSubscribed, so keep a collector alive like the screen would.
    private fun TestScope.observe(state: StateFlow<*>) {
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { state.collect {} }
    }

    @Test
    fun profileShowsSignedInUser_andLogoutClearsSession() = runTest {
        val auth = FakeAuthRepository(session)
        val vm =
            ProfileViewModel(InMemoryGroupRepository(), auth, InMemoryNotificationSettingsStore())
        observe(vm.uiState)

        with(vm.uiState.value) {
            assertEquals("Peter Hansen", name)
            assertEquals("peter@example.com", email)
            assertEquals("PH", initials)
        }

        vm.logout()

        assertNull(auth.session.value)
    }

    @Test
    fun homeGreetsSignedInUser() = runTest {
        val vm =
            HomeViewModel(InMemoryGroupRepository(), FakeAuthRepository(session))
        observe(vm.uiState)

        assertEquals("Peter Hansen", vm.uiState.value.userName)
        assertEquals("PH", vm.uiState.value.userInitials)
    }

    @Test
    fun homeFiltersCreatedJoinedAndSearch() = runTest {
        val vm =
            HomeViewModel(InMemoryGroupRepository(), FakeAuthRepository(session))
        observe(vm.uiState)
        fun ids() = vm.uiState.value.groups.map { it.id }.toSet()

        vm.onFilterChange(HomeFilter.CREATED)
        assertEquals(setOf("g2", "g3"), ids())
        vm.onFilterChange(HomeFilter.JOINED)
        assertEquals(setOf("g1", "g4"), ids())
        vm.onFilterChange(HomeFilter.ALL)
        vm.onQueryChange("  LISBON ")
        assertEquals(setOf("g3"), ids())
    }

    @Test
    fun homeOwingGroup_isOneTheUserOwesIn() = runTest {
        val vm =
            HomeViewModel(InMemoryGroupRepository(), FakeAuthRepository(session))
        observe(vm.uiState)

        val state = vm.uiState.value
        val owing = checkNotNull(state.owingGroupId) { "seed data has a group the user owes in" }
        assertEquals(BalanceKind.OWE, state.groups.first { it.id == owing }.balanceKind)
        assertTrue(state.recent.size <= 6)
    }

    @Test
    fun displayName_fallsBackToEmail_whenNameIsBlank() {
        val noName = Session("tok", "id", "jane.doe@example.com", " ")

        assertEquals("jane.doe", noName.displayName)
        assertEquals("J", noName.initials)
    }

    @Test
    fun editProfile_checksTheInput_thenSavesForEveryone() = runTest {
        val repo = InMemoryGroupRepository()
        val vm =
            ProfileViewModel(repo, FakeAuthRepository(session), InMemoryNotificationSettingsStore())
        observe(vm.uiState)

        vm.startEdit()
        assertEquals("Peter Hansen", vm.uiState.value.editor!!.name)

        vm.onNameChange(" ")
        vm.saveEdit()
        assertEquals(R.string.profile_name_required, vm.uiState.value.editor!!.error)

        vm.onNameChange("Peter Jensen")
        vm.onPhoneChange("12")
        vm.saveEdit()
        assertEquals(R.string.profile_phone_invalid, vm.uiState.value.editor!!.error)

        vm.onPhoneChange("12 34 56 78")
        vm.saveEdit()

        assertNull(vm.uiState.value.editor)
        assertEquals("Peter Jensen", vm.uiState.value.name)
        assertEquals("PJ", vm.uiState.value.initials)
        assertEquals("+4512345678", repo.profile.value.phone)
        assertEquals("Peter Jensen", repo.person(repo.me).fullName)
    }

    @Test
    fun cancelledEdit_changesNothing() = runTest {
        val repo = InMemoryGroupRepository()
        val vm =
            ProfileViewModel(repo, FakeAuthRepository(session), InMemoryNotificationSettingsStore())
        observe(vm.uiState)

        vm.startEdit()
        vm.onNameChange("Someone Else")
        vm.cancelEdit()

        assertNull(vm.uiState.value.editor)
        assertEquals("Peter Hansen", repo.profile.value.name)
    }

    @Test
    fun aPickedPhoto_showsOnTheProfile_andCancellingKeepsTheOldOne() = runTest {
        val repo = InMemoryGroupRepository()
        val vm =
            ProfileViewModel(repo, FakeAuthRepository(session), InMemoryNotificationSettingsStore())
        observe(vm.uiState)
        assertNull(vm.uiState.value.photoUri)

        vm.onPhotoPicked("content://media/picker/0/42")
        assertEquals("content://media/picker/0/42", vm.uiState.value.photoUri)
        assertEquals("content://media/picker/0/42", repo.person(repo.me).photoUri)

        vm.onPhotoPicked(null)
        assertEquals("content://media/picker/0/42", vm.uiState.value.photoUri)
    }

    @Test
    fun notificationSwitches_areSaved() = runTest {
        val store = InMemoryNotificationSettingsStore()
        val vm = ProfileViewModel(InMemoryGroupRepository(), FakeAuthRepository(session), store)
        observe(vm.uiState)
        assertTrue(vm.uiState.value.notifications.reminders)

        vm.setNotification(NotificationKind.REMINDERS, false)
        vm.setNotification(NotificationKind.WHEEL, false)
        vm.setNotification(NotificationKind.GROUP_CHANGES, false)

        with(vm.uiState.value.notifications) {
            assertFalse(reminders)
            assertFalse(wheel)
            assertFalse(groupChanges)
            assertTrue(newExpense)
            assertTrue(expenseChanged)
        }
    }
}

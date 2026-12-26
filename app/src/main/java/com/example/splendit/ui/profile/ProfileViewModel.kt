package com.example.splendit.ui.profile

import androidx.annotation.StringRes
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.example.splendit.R
import com.example.splendit.auth.AuthRepository
import com.example.splendit.auth.Session
import com.example.splendit.data.GroupRepository
import com.example.splendit.data.NotificationSettings
import com.example.splendit.data.NotificationSettingsStore
import com.example.splendit.data.model.Person
import com.example.splendit.data.model.Profile
import com.example.splendit.data.model.SyncStatus
import com.example.splendit.domain.Ledger
import com.example.splendit.domain.Phone
import com.example.splendit.ui.authRepository
import com.example.splendit.ui.groupRepository
import com.example.splendit.ui.notificationSettings
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** The "Edit profile" form while it is open. */
data class ProfileEditor(val name: String, val phone: String, @StringRes val error: Int? = null)

/** FR-01-C: the four notification types the user can switch off. */
enum class NotificationKind { NEW_EXPENSE, EXPENSE_CHANGED, REMINDERS, WHEEL, GROUP_CHANGES }

data class ProfileUiState(
    val name: String,
    val email: String,
    val phone: String,
    val initials: String,
    /** Where my last profile change has got to; null once the server has it. */
    val profileSync: SyncStatus?,
    /** FR-01-B: my photo, or null for initials. */
    val photoUri: String? = null,
    /** Where my new photo has got to; null once the server has it. */
    val photoSync: SyncStatus? = null,
    val editor: ProfileEditor?,
    val notifications: NotificationSettings,
    val groupCount: Int,
    val friends: List<Person>,
    val settings: List<Pair<String, String>>
)

class ProfileViewModel(
    private val repository: GroupRepository,
    private val authRepository: AuthRepository,
    private val notificationSettings: NotificationSettingsStore
) : ViewModel() {
    private val editor = MutableStateFlow<ProfileEditor?>(null)

    val uiState: StateFlow<ProfileUiState> =
        combine(
            combine(repository.groups, repository.settings) { _, _ -> },
            authRepository.session,
            repository.profile,
            editor,
            notificationSettings.settings
        ) { _, s, p, e, n -> build(s, p, e, n) }
            .stateIn(
                viewModelScope,
                SharingStarted.WhileSubscribed(5_000),
                build(null, repository.profile.value, null, NotificationSettings())
            )

    /** Clearing the session sends the app back to the login screen. */
    fun logout() {
        viewModelScope.launch { authRepository.logout() }
    }

    // Edit profile

    fun startEdit() {
        val p = repository.profile.value
        editor.value = ProfileEditor(name = uiState.value.name, phone = p.phone)
    }

    fun cancelEdit() {
        editor.value = null
    }

    fun onNameChange(value: String) = editor.update { it?.copy(name = value, error = null) }
    fun onPhoneChange(value: String) = editor.update { it?.copy(phone = value, error = null) }

    /** Saves at once on the phone; the change reaches the others in the background. */
    fun saveEdit() {
        val e = editor.value ?: return
        val name = e.name.trim()
        if (name.isEmpty()) {
            editor.value = e.copy(error = R.string.profile_name_required)
            return
        }
        val phone = if (e.phone.isBlank() || '@' in e.phone) null else Phone.lookupKey(e.phone)
        if (phone == null) {
            editor.value = e.copy(error = R.string.profile_phone_invalid)
            return
        }
        repository.updateProfile(name, phone)
        editor.value = null
    }

    /** Sends a profile change that failed (e.g. the phone number is taken) again. */
    /** FR-01-B: [uri] from the photo picker; null if nothing was picked. */
    fun onPhotoPicked(uri: String?) {
        uri?.let(repository::setProfilePhoto)
    }

    fun retryPhoto() {
        repository.profile.value.photoChangeId?.let(repository::retry)
    }

    fun retryProfile() {
        repository.profile.value.changeId?.let(repository::retry)
    }

    // Notifications

    fun setNotification(kind: NotificationKind, on: Boolean) {
        viewModelScope.launch {
            notificationSettings.update {
                when (kind) {
                    NotificationKind.NEW_EXPENSE -> it.copy(newExpense = on)
                    NotificationKind.EXPENSE_CHANGED -> it.copy(expenseChanged = on)
                    NotificationKind.REMINDERS -> it.copy(reminders = on)
                    NotificationKind.WHEEL -> it.copy(wheel = on)
                    NotificationKind.GROUP_CHANGES -> it.copy(groupChanges = on)
                }
            }
        }
    }

    private fun build(
        session: Session?,
        profile: Profile,
        editor: ProfileEditor?,
        notifications: NotificationSettings
    ): ProfileUiState {
        val groups = repository.groups.value
        val settings = repository.settings.value
        // Before the first load the profile is empty; the session has the name from login.
        val name = profile.name.trim().ifEmpty { session?.displayName.orEmpty() }
        return ProfileUiState(
            name = name,
            email = session?.email.orEmpty(),
            phone = profile.phone,
            initials = if (profile.name.isBlank()) {
                session?.initials.orEmpty()
            } else {
                Ledger.initials(name)
            },
            profileSync = profile.sync.takeIf { it != SyncStatus.SYNCED },
            photoUri = profile.photoUri,
            photoSync = profile.photoSync.takeIf { it != SyncStatus.SYNCED },
            editor = editor,
            notifications = notifications,
            groupCount = groups.size,
            friends = repository.knownPeople(),
            settings = listOf(
                "Payment" to "MobilePay ··19",
                "Default game" to settings.defaultGame.label,
                "Currency" to settings.currency.code
            )
        )
    }

    companion object {
        val Factory = viewModelFactory {
            initializer {
                ProfileViewModel(groupRepository, authRepository, notificationSettings)
            }
        }
    }
}

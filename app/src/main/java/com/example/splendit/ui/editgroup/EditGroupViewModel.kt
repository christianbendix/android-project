package com.example.splendit.ui.editgroup

import androidx.annotation.StringRes
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.example.splendit.R
import com.example.splendit.data.GroupRepository
import com.example.splendit.data.UserLookup
import com.example.splendit.data.model.Group
import com.example.splendit.data.model.Person
import com.example.splendit.domain.GroupName
import com.example.splendit.domain.Ledger
import com.example.splendit.domain.Phone
import com.example.splendit.ui.groupRepository
import com.example.splendit.ui.navigation.Routes
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** The admin's unsaved edits. */
private data class Draft(
    val name: String,
    val description: String,
    val members: List<String>,
    val lookup: String = "",
    val lookupBusy: Boolean = false,
    @StringRes val lookupError: Int? = null,
    /** People found by lookup, so they can be shown before they are saved as members. */
    val found: Map<String, Person> = emptyMap()
)

data class MemberItem(
    val id: String,
    val initials: String,
    val name: String,
    /** "Admin", "You", or null. */
    val tag: String?,
    /** The admin may take them out of the group: they are not the admin or me. */
    val removable: Boolean,
    /** FR-02-C: only at exactly 0 øre. Otherwise [blockedReason] says why not. */
    val canRemove: Boolean = removable,
    /** "Owes 80 kr", "Is owed 210 kr": shown when they can't be removed yet. */
    val blockedReason: String? = null,
    val photoUri: String? = null
)

data class EditGroupUiState(
    val found: Boolean = false,
    val isAdmin: Boolean = false,
    val adminName: String = "",
    val name: String = "",
    val description: String = "",
    val members: List<MemberItem> = emptyList(),
    /** People I share another group with who are not in this one; tap to add. */
    val suggestions: List<Person> = emptyList(),
    val lookup: String = "",
    val lookupBusy: Boolean = false,
    @StringRes val lookupError: Int? = null,
    val changed: Boolean = false
) {
    val canSave: Boolean get() = isAdmin && changed && GroupName.problem(name) == null
    val nameTooLong: Boolean get() = GroupName.problem(name) == GroupName.Problem.TOO_LONG
    val nameCounter: String get() = GroupName.counter(name)
    val canLookup: Boolean get() = isAdmin && lookup.isNotBlank() && !lookupBusy
}

/**
 * Group info. Everyone sees the name, description and members; the admin can change them and
 * add or remove members. Saving is instant: the edits go out in the background like any write.
 */
class EditGroupViewModel(
    private val repository: GroupRepository,
    savedStateHandle: SavedStateHandle
) : ViewModel() {
    val groupId: String = checkNotNull(savedStateHandle[Routes.ARG_GROUP_ID])
    private val me: String get() = repository.me

    private val draft = MutableStateFlow<Draft?>(null)

    val uiState: StateFlow<EditGroupUiState> =
        combine(repository.groups, draft) { groups, d ->
            val g = groups.firstOrNull { it.id == groupId } ?: return@combine EditGroupUiState()
            build(g, d ?: g.toDraft())
        }.stateIn(viewModelScope, SharingStarted.Eagerly, EditGroupUiState())

    private fun Group.toDraft() = Draft(name, description, members)

    /** Edits start from the group as it is now; later changes by the server don't reset them. */
    private fun edit(transform: (Draft) -> Draft) {
        val g = repository.group(groupId) ?: return
        if (g.createdBy != me) return
        draft.update { transform(it ?: g.toDraft()) }
    }

    fun onNameChange(value: String) = edit { it.copy(name = value) }
    fun onDescriptionChange(value: String) = edit { it.copy(description = value) }
    fun onLookupChange(value: String) = edit { it.copy(lookup = value, lookupError = null) }

    fun add(personId: String) = edit {
        if (personId in it.members) it else it.copy(members = it.members + personId)
    }

    fun remove(personId: String) = edit {
        val g = repository.group(groupId)
        val settled = g == null || personId !in g.members || Ledger.canRemove(g, personId)
        if (personId == me || !settled) it else it.copy(members = it.members - personId)
    }

    /** Finds a registered user by phone or email and adds them to the draft. */
    fun addLookup() {
        val s = uiState.value
        if (!s.canLookup) return
        val key = Phone.lookupKey(s.lookup)
        if (key == null) {
            edit { it.copy(lookupError = R.string.lookup_invalid) }
            return
        }
        edit { it.copy(lookupBusy = true, lookupError = null) }
        viewModelScope.launch {
            val result = repository.findUser(key)
            edit { d ->
                val done = d.copy(lookupBusy = false)
                when (result) {
                    is UserLookup.Found -> {
                        val p = result.person
                        when {
                            p.id == me -> done.copy(lookupError = R.string.lookup_is_you)
                            p.id in d.members -> done.copy(lookupError = R.string.lookup_member)
                            else -> done.copy(
                                lookup = "",
                                members = d.members + p.id,
                                found = d.found + (p.id to p)
                            )
                        }
                    }

                    UserLookup.NotFound -> done.copy(lookupError = R.string.lookup_not_found)
                    UserLookup.Failed -> done.copy(lookupError = R.string.lookup_failed)
                }
            }
        }
    }

    /** Returns true when the edits were saved (the screen then closes). */
    fun save(): Boolean {
        val s = uiState.value
        if (!s.canSave) return false
        val d = draft.value ?: return false
        repository.updateGroup(groupId, d.name, d.description, d.members)
        draft.value = null
        return true
    }

    private fun person(id: String, d: Draft) = d.found[id] ?: repository.person(id)

    private fun build(g: Group, d: Draft): EditGroupUiState {
        val isAdmin = g.createdBy == me
        val members = d.members.map { id ->
            val p = person(id, d)
            val removable = isAdmin && id != me && id != g.createdBy
            // Someone just added in this draft has no balance yet.
            val ore = if (id in g.members) Ledger.balanceOre(g, id) else 0L
            MemberItem(
                id = id,
                initials = p.initials,
                name = if (id == me) "You" else p.fullName,
                tag = when (id) {
                    g.createdBy -> "Admin"
                    else -> null
                },
                removable = removable,
                photoUri = p.photoUri,
                canRemove = removable && ore == 0L,
                blockedReason = when {
                    !removable || ore == 0L -> null
                    ore < 0 -> "Owes ${repository.format(-ore / 100.0)}"
                    else -> "Is owed ${repository.format(ore / 100.0)}"
                }
            )
        }.sortedWith(compareBy({ it.id != g.createdBy }, { it.id != me }, { it.name }))
        return EditGroupUiState(
            found = true,
            isAdmin = isAdmin,
            adminName = if (g.createdBy == me) "You" else repository.person(g.createdBy).fullName,
            name = d.name,
            description = d.description,
            members = members,
            suggestions = if (isAdmin) {
                repository.knownPeople().filter { it.id !in d.members }
            } else {
                emptyList()
            },
            lookup = d.lookup,
            lookupBusy = d.lookupBusy,
            lookupError = d.lookupError,
            changed = d.name.trim() != g.name ||
                d.description.trim() != g.description ||
                d.members.toSet() != g.members.toSet()
        )
    }

    companion object {
        val Factory = viewModelFactory {
            initializer { EditGroupViewModel(groupRepository, createSavedStateHandle()) }
        }
    }
}

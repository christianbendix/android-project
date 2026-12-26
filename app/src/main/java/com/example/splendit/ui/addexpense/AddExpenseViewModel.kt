package com.example.splendit.ui.addexpense

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.example.splendit.data.GroupRepository
import com.example.splendit.ui.groupRepository
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

data class GroupChoice(val id: String, val name: String, val initials: String, val members: String)

data class AddExpenseUiState(val groups: List<GroupChoice> = emptyList())

/** FR-06: Add expense from the bottom bar starts by picking the group it is for. */
class AddExpenseViewModel(repository: GroupRepository) : ViewModel() {
    val uiState: StateFlow<AddExpenseUiState> = repository.groups
        .map { groups ->
            AddExpenseUiState(
                groups.filter { it.deleting == null }.map {
                    GroupChoice(
                        it.id,
                        it.name,
                        it.initials,
                        if (it.members.size == 1) "Just you" else "${it.members.size} members"
                    )
                }
            )
        }
        .stateIn(viewModelScope, SharingStarted.Eagerly, AddExpenseUiState())

    companion object {
        val Factory = viewModelFactory {
            initializer { AddExpenseViewModel(groupRepository) }
        }
    }
}

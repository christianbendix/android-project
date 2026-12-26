package com.example.splendit.ui.editgroup

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.splendit.R
import com.example.splendit.data.model.Person
import com.example.splendit.ui.components.AccentOutlineButton
import com.example.splendit.ui.components.Avatar
import com.example.splendit.ui.components.CircleIconButton
import com.example.splendit.ui.components.FadeDivider
import com.example.splendit.ui.components.NameHint
import com.example.splendit.ui.components.PrimaryButton
import com.example.splendit.ui.components.ScreenHeader
import com.example.splendit.ui.components.SwTextField
import com.example.splendit.ui.components.Tag
import com.example.splendit.ui.theme.Sw

@Composable
fun EditGroupScreen(
    onBack: () -> Unit,
    /** After the admin deletes the group: back to Home, past the group itself. */
    onDeleted: () -> Unit = onBack,
    viewModel: EditGroupViewModel = viewModel(factory = EditGroupViewModel.Factory)
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    EditGroupContent(
        state,
        EditGroupActions(
            onBack = onBack,
            onNameChange = viewModel::onNameChange,
            onDescriptionChange = viewModel::onDescriptionChange,
            onJackpotChange = viewModel::onJackpotChange,
            onJackpotToggle = viewModel::onJackpotToggle,
            onLookupChange = viewModel::onLookupChange,
            onLookup = viewModel::addLookup,
            onAdd = viewModel::add,
            onRemove = viewModel::remove,
            onSave = { if (viewModel.save()) onBack() },
            onDelete = { if (viewModel.delete()) onDeleted() }
        )
    )
}

/** What the screen can ask for; empty defaults keep previews short. */
data class EditGroupActions(
    val onBack: () -> Unit = {},
    val onNameChange: (String) -> Unit = {},
    val onDescriptionChange: (String) -> Unit = {},
    val onJackpotChange: (String) -> Unit = {},
    val onJackpotToggle: (Boolean) -> Unit = {},
    val onLookupChange: (String) -> Unit = {},
    val onLookup: () -> Unit = {},
    val onAdd: (String) -> Unit = {},
    val onRemove: (String) -> Unit = {},
    val onSave: () -> Unit = {},
    val onDelete: () -> Unit = {}
)

/** For UI tests. */
const val GROUP_NAME_FIELD = "edit_group_name"
const val GROUP_LOOKUP_FIELD = "edit_group_lookup"
const val GROUP_JACKPOT_FIELD = "edit_group_jackpot"
const val GROUP_JACKPOT_SWITCH = "edit_group_jackpot_switch"
const val GROUP_DELETE = "edit_group_delete"
const val GROUP_DELETE_CONFIRM = "edit_group_delete_confirm"

@Composable
fun EditGroupContent(state: EditGroupUiState, actions: EditGroupActions) {
    Column(
        Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .imePadding()
    ) {
        ScreenHeader(
            title = stringResource(if (state.isAdmin) R.string.edit_group else R.string.group_info),
            onBack = actions.onBack
        )
        LazyColumn(
            Modifier.weight(1f),
            contentPadding = PaddingValues(horizontal = 20.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp)
        ) {
            item { Details(state, actions) }
            item {
                Text(
                    stringResource(R.string.members_count, state.members.size),
                    style = MaterialTheme.typography.titleMedium
                )
            }
            item {
                Column(
                    Modifier
                        .shadow(1.dp, RoundedCornerShape(14.dp))
                        .clip(RoundedCornerShape(14.dp))
                        .background(MaterialTheme.colorScheme.surface)
                ) {
                    state.members.forEachIndexed { i, m ->
                        if (i > 0) FadeDivider()
                        MemberRow(m, actions.onRemove)
                    }
                }
            }
            if (state.isAdmin) {
                item { AddMembers(state, actions) }
                item { DeleteGroup(state, actions.onDelete) }
            } else {
                item {
                    Text(
                        stringResource(R.string.only_admin_edits, state.adminName),
                        fontSize = 12.sp,
                        color = Sw.colors.neutral500
                    )
                }
            }
        }
        if (state.isAdmin) {
            PrimaryButton(
                stringResource(R.string.save),
                actions.onSave,
                enabled = state.canSave,
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(horizontal = 20.dp, vertical = 12.dp)
            )
        }
    }
}

/** The admin deletes the group once everyone is settled up; until then it says why not. */
@Composable
private fun DeleteGroup(state: EditGroupUiState, onDelete: () -> Unit) {
    var asking by remember { mutableStateOf(false) }
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        TextButton(
            onClick = { asking = true },
            enabled = state.canDelete,
            modifier = Modifier.fillMaxWidth().testTag(GROUP_DELETE)
        ) {
            Text(
                stringResource(R.string.delete_group),
                color = if (state.canDelete) {
                    MaterialTheme.colorScheme.error
                } else {
                    Sw.colors.neutral400
                }
            )
        }
        state.deleteBlocked?.let {
            Text(
                it,
                fontSize = 12.sp,
                color = Sw.colors.neutral500,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp)
            )
        }
    }
    if (asking) {
        AlertDialog(
            onDismissRequest = { asking = false },
            title = { Text(stringResource(R.string.delete_group_title)) },
            text = { Text(stringResource(R.string.delete_group_text)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        asking = false
                        onDelete()
                    },
                    modifier = Modifier.testTag(GROUP_DELETE_CONFIRM)
                ) {
                    Text(stringResource(R.string.delete), color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { asking = false }) { Text(stringResource(R.string.cancel)) }
            }
        )
    }
}

@Composable
private fun Details(state: EditGroupUiState, actions: EditGroupActions) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Label(stringResource(R.string.group_name))
        if (state.isAdmin) {
            SwTextField(
                value = state.name,
                onValueChange = actions.onNameChange,
                placeholder = "Roskilde 2026",
                isError = state.nameTooLong,
                modifier = Modifier.fillMaxWidth().testTag(GROUP_NAME_FIELD)
            )
            NameHint(state.nameTooLong, state.nameCounter)
        } else {
            Text(state.name, fontSize = 16.sp)
        }
        Label(stringResource(R.string.group_description), Modifier.padding(top = 8.dp))
        if (state.isAdmin) {
            SwTextField(
                value = state.description,
                onValueChange = actions.onDescriptionChange,
                placeholder = "What's the group for?",
                modifier = Modifier.fillMaxWidth()
            )
        } else {
            Text(
                state.description.ifBlank { stringResource(R.string.no_description) },
                fontSize = 14.sp,
                color = if (state.description.isBlank()) {
                    Sw.colors.neutral500
                } else {
                    MaterialTheme.colorScheme.onSurface
                }
            )
        }
        // FR-07: the admin turns the jackpot on, with a max for the pot.
        Row(
            Modifier.fillMaxWidth().padding(top = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Label(stringResource(R.string.jackpot), Modifier.weight(1f))
            if (state.isAdmin) {
                Switch(
                    checked = state.jackpotOn,
                    onCheckedChange = actions.onJackpotToggle,
                    colors = SwitchDefaults.colors(
                        checkedTrackColor = Sw.colors.accent400,
                        checkedThumbColor = MaterialTheme.colorScheme.surface
                    ),
                    modifier = Modifier.testTag(GROUP_JACKPOT_SWITCH)
                )
            }
        }
        if (state.isAdmin) {
            if (state.jackpotOn) {
                Label(stringResource(R.string.jackpot_max))
                SwTextField(
                    value = state.jackpot,
                    onValueChange = actions.onJackpotChange,
                    placeholder = "500",
                    keyboardType = KeyboardType.Decimal,
                    isError = state.jackpotError,
                    modifier = Modifier.fillMaxWidth().testTag(GROUP_JACKPOT_FIELD)
                )
            }
            Text(
                state.jackpotHint,
                fontSize = 12.sp,
                color = if (state.jackpotError) {
                    MaterialTheme.colorScheme.error
                } else {
                    Sw.colors.neutral500
                }
            )
        } else {
            Text(state.jackpotSummary, fontSize = 14.sp)
        }
    }
}

@Composable
private fun MemberRow(member: MemberItem, onRemove: (String) -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(start = 14.dp, end = 10.dp, top = 10.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Avatar(member.initials, size = 34.dp, fontSize = 11.sp, photoUri = member.photoUri)
        Column(Modifier.weight(1f)) {
            Text(member.name, fontSize = 14.sp)
            // FR-02-C: why the remove button is off.
            member.blockedReason?.let {
                Text(
                    stringResource(R.string.settle_before_removing, it),
                    fontSize = 12.sp,
                    color = Sw.colors.neutral500
                )
            }
        }
        member.tag?.let { Tag(it) }
        if (member.removable) {
            CircleIconButton(
                R.drawable.ic_close,
                stringResource(R.string.remove_member, member.name),
                onClick = { onRemove(member.id) },
                size = 30.dp,
                enabled = member.canRemove,
                modifier = Modifier.testTag(removeTag(member.id))
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AddMembers(state: EditGroupUiState, actions: EditGroupActions) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(stringResource(R.string.add_members), style = MaterialTheme.typography.titleMedium)
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            SwTextField(
                value = state.lookup,
                onValueChange = actions.onLookupChange,
                placeholder = "+45 12 34 56 78 or email",
                keyboardType = KeyboardType.Email,
                onDone = actions.onLookup,
                modifier = Modifier.weight(1f).testTag(GROUP_LOOKUP_FIELD)
            )
            AccentOutlineButton(
                stringResource(R.string.add),
                actions.onLookup,
                enabled = state.canLookup
            )
        }
        state.lookupError?.let {
            Text(stringResource(it), fontSize = 12.sp, color = MaterialTheme.colorScheme.error)
        }
        if (state.suggestions.isNotEmpty()) {
            Label(stringResource(R.string.people_you_know))
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                state.suggestions.forEach { p -> Suggestion(p, actions.onAdd) }
            }
        }
    }
}

@Composable
private fun Suggestion(person: Person, onAdd: (String) -> Unit) {
    AccentOutlineButton(
        person.fullName,
        onClick = { onAdd(person.id) },
        icon = R.drawable.ic_plus
    )
}

@Composable
private fun Label(text: String, modifier: Modifier = Modifier) {
    Text(text, fontSize = 12.sp, color = Sw.colors.neutral400, modifier = modifier)
}

/** For UI tests: a member's remove button. */
fun removeTag(memberId: String) = "remove_$memberId"

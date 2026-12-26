package com.example.splendit.ui.create

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import coil.compose.AsyncImage
import com.example.splendit.R
import com.example.splendit.ui.components.AccentOutlineButton
import com.example.splendit.ui.components.Avatar
import com.example.splendit.ui.components.CheckCircle
import com.example.splendit.ui.components.NameHint
import com.example.splendit.ui.components.PrimaryButton
import com.example.splendit.ui.components.ScreenHeader
import com.example.splendit.ui.components.SegmentedPills
import com.example.splendit.ui.components.SwIcon
import com.example.splendit.ui.components.SwTextField
import com.example.splendit.ui.components.Tag
import com.example.splendit.ui.theme.Sw

@Composable
fun CreateGroupScreen(
    onBack: () -> Unit,
    onCreated: (groupId: String, addExpense: Boolean) -> Unit,
    viewModel: CreateGroupViewModel = viewModel(factory = CreateGroupViewModel.Factory)
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val pickPhoto = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) {
        viewModel.onPhotoPicked(it?.toString())
    }

    Column(
        Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .imePadding()
    ) {
        ScreenHeader(stringResource(R.string.new_group), onBack = onBack)
        Column(
            Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(20.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                PhotoButton(state.photoUri) {
                    pickPhoto.launch(
                        PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                    )
                }
                Column(Modifier.padding(start = 16.dp).weight(1f)) {
                    Text(
                        stringResource(R.string.group_name),
                        fontSize = 12.sp,
                        color = Sw.colors.neutral400
                    )
                    SwTextField(
                        value = state.name,
                        onValueChange = viewModel::onNameChange,
                        placeholder = "e.g. Roskilde 2027",
                        isError = state.nameTooLong,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 5.dp)
                            .testTag(CREATE_NAME_FIELD)
                    )
                    NameHint(state.nameTooLong, state.nameCounter)
                }
            }
            Column {
                Text(
                    stringResource(R.string.group_description),
                    fontSize = 12.sp,
                    color = Sw.colors.neutral400
                )
                SwTextField(
                    value = state.description,
                    onValueChange = viewModel::onDescriptionChange,
                    placeholder = "e.g. Festival week, tent and food",
                    modifier = Modifier.fillMaxWidth().padding(top = 5.dp)
                )
            }
            JackpotOption(state, viewModel::onJackpotToggle, viewModel::onJackpotChange)
            if (state.selected.isNotEmpty()) SelectedChips(state, viewModel::remove)
            InviteSection(state, viewModel)
        }
        BottomBar(state, viewModel, onCreated)
    }
}

/** FR-07: the jackpot from the start; the admin can change it later in group info. */
@Composable
private fun JackpotOption(
    state: CreateGroupUiState,
    onToggle: (Boolean) -> Unit,
    onMaxChange: (String) -> Unit
) {
    Column {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(
                    stringResource(R.string.jackpot),
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Medium
                )
                Text(
                    stringResource(R.string.jackpot_create_sub),
                    fontSize = 12.sp,
                    color = Sw.colors.neutral500
                )
            }
            Switch(
                checked = state.jackpotOn,
                onCheckedChange = onToggle,
                colors = SwitchDefaults.colors(
                    checkedTrackColor = Sw.colors.accent400,
                    checkedThumbColor = MaterialTheme.colorScheme.surface
                ),
                modifier = Modifier.testTag(CREATE_JACKPOT_SWITCH)
            )
        }
        if (state.jackpotOn) {
            Text(
                stringResource(R.string.jackpot_max),
                fontSize = 12.sp,
                color = Sw.colors.neutral400,
                modifier = Modifier.padding(top = 8.dp)
            )
            SwTextField(
                value = state.jackpot,
                onValueChange = onMaxChange,
                placeholder = "500",
                keyboardType = KeyboardType.Decimal,
                isError = state.jackpotProblem != null,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 5.dp)
                    .testTag(CREATE_JACKPOT_FIELD)
            )
            state.jackpotProblem?.let {
                Text(
                    it,
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(top = 4.dp)
                )
            }
        }
    }
}

@Composable
private fun PhotoButton(photoUri: String?, onClick: () -> Unit) {
    Box(
        Modifier
            .size(84.dp)
            .clip(RoundedCornerShape(26.dp))
            .background(MaterialTheme.colorScheme.surface)
            .border(1.dp, Sw.colors.accent600, RoundedCornerShape(26.dp))
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        SwIcon(
            R.drawable.ic_camera,
            size = 26.dp,
            tint = Sw.colors.accent400,
            contentDescription = "Group photo"
        )
        if (photoUri != null) {
            AsyncImage(
                model = photoUri,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
        }
    }
}

@Composable
private fun SelectedChips(state: CreateGroupUiState, onRemove: (String) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("${state.selected.size} selected", fontSize = 12.sp, color = Sw.colors.neutral400)
        Row(
            Modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            state.selectedPeople.forEach { p ->
                Column(
                    Modifier
                        .width(54.dp)
                        .clickable { onRemove(p.id) },
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    Box {
                        Avatar(p.initials, size = 48.dp)
                        Box(
                            Modifier
                                .align(Alignment.TopEnd)
                                .offset(x = 4.dp, y = (-2).dp)
                                .size(18.dp)
                                .clip(CircleShape)
                                .background(Sw.colors.neutral300),
                            contentAlignment = Alignment.Center
                        ) {
                            SwIcon(
                                R.drawable.ic_close,
                                size = 10.dp,
                                tint = MaterialTheme.colorScheme.surface,
                                contentDescription = "Remove ${p.shortName}"
                            )
                        }
                    }
                    Text(
                        p.shortName,
                        fontSize = 11.sp,
                        color = Sw.colors.neutral300,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

@Composable
private fun InviteSection(state: CreateGroupUiState, viewModel: CreateGroupViewModel) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(stringResource(R.string.invite_people), style = MaterialTheme.typography.titleMedium)
        SegmentedPills(
            options = InviteTab.entries.map { it to it.label },
            selected = state.tab,
            onSelect = viewModel::onTabChange,
            fill = true,
            selectedBackground = Sw.colors.accent800,
            selectedContent = Sw.colors.accent200,
            modifier = Modifier.fillMaxWidth().shadow(1.dp, CircleShape)
        )
        when (state.tab) {
            InviteTab.FRIENDS -> {
                SwTextField(
                    value = state.query,
                    onValueChange = viewModel::onQueryChange,
                    placeholder = stringResource(R.string.search_friends),
                    leadingIcon = R.drawable.ic_search,
                    height = 42.dp,
                    modifier = Modifier.fillMaxWidth()
                )
                if (state.known.isEmpty()) {
                    Text(
                        stringResource(R.string.no_friends_yet),
                        fontSize = 12.sp,
                        color = Sw.colors.neutral500
                    )
                }
                Column {
                    state.friends.forEach { f ->
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .clickable { viewModel.toggleFriend(f.person.id) }
                                .padding(vertical = 9.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Avatar(
                                f.person.initials,
                                background = MaterialTheme.colorScheme.surface,
                                contentColor = Sw.colors.neutral300,
                                modifier = Modifier.shadow(1.dp, CircleShape)
                            )
                            Column(Modifier.weight(1f)) {
                                Text(f.person.fullName, fontSize = 14.5.sp)
                                Text(f.person.phone, fontSize = 12.sp, color = Sw.colors.neutral500)
                            }
                            CheckCircle(f.selected)
                        }
                    }
                }
            }

            InviteTab.PHONE -> {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    SwTextField(
                        value = state.lookup,
                        onValueChange = viewModel::onLookupChange,
                        placeholder = "12 34 56 78 or name@mail.dk",
                        leadingIcon = R.drawable.ic_phone,
                        keyboardType = KeyboardType.Email,
                        onDone = viewModel::addLookup,
                        isError = state.lookupError != null,
                        modifier = Modifier.weight(1f)
                    )
                    AccentOutlineButton(
                        text = stringResource(R.string.add),
                        onClick = viewModel::addLookup,
                        enabled = state.canLookup,
                        modifier = Modifier.height(44.dp)
                    )
                }
                Text(
                    stringResource(state.lookupError ?: R.string.lookup_hint),
                    fontSize = 12.sp,
                    color = if (state.lookupError != null) {
                        MaterialTheme.colorScheme.error
                    } else {
                        Sw.colors.neutral500
                    }
                )
                state.foundPeople.forEach { p ->
                    Row(
                        Modifier.padding(vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Avatar(
                            p.initials,
                            background = MaterialTheme.colorScheme.surface,
                            contentColor = Sw.colors.neutral300,
                            modifier = Modifier.shadow(1.dp, CircleShape)
                        )
                        Column(Modifier.weight(1f)) {
                            Text(p.fullName, fontSize = 14.5.sp)
                            Text(p.phone, fontSize = 12.sp, color = Sw.colors.neutral500)
                        }
                        Tag(if (p.id in state.selected) "Added" else "Removed")
                    }
                }
            }
        }
    }
}

@Composable
private fun BottomBar(
    state: CreateGroupUiState,
    viewModel: CreateGroupViewModel,
    onCreated: (String, Boolean) -> Unit
) {
    Column(
        Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surface)
            .navigationBarsPadding()
            .padding(start = 20.dp, end = 20.dp, top = 12.dp, bottom = 16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        val on = state.addExpenseFirst
        Row(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .background(if (on) Sw.colors.accent900 else Color.Transparent)
                .border(
                    1.dp,
                    if (on) Sw.colors.accent400 else Sw.colors.neutral800,
                    RoundedCornerShape(14.dp)
                )
                .clickable(onClick = viewModel::toggleAddExpenseFirst)
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Box(
                Modifier
                    .size(34.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(Sw.colors.accent800),
                contentAlignment = Alignment.Center
            ) {
                SwIcon(R.drawable.ic_receipt, size = 18.dp, tint = Sw.colors.accent300)
            }
            Column(Modifier.weight(1f)) {
                Text(
                    stringResource(R.string.first_expense),
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Medium
                )
                Text(
                    stringResource(R.string.first_expense_sub),
                    fontSize = 12.sp,
                    color = Sw.colors.neutral500
                )
            }
            CheckCircle(on)
        }
        PrimaryButton(
            text = stringResource(
                if (on) R.string.create_and_add_expense else R.string.create_group
            ),
            enabled = state.canCreate,
            onClick = {
                val addExpense = state.addExpenseFirst
                viewModel.create()?.let { onCreated(it, addExpense) }
            }
        )
    }
}

/** For UI tests. */
const val CREATE_NAME_FIELD = "create_group_name"
const val CREATE_JACKPOT_SWITCH = "create_group_jackpot_switch"
const val CREATE_JACKPOT_FIELD = "create_group_jackpot_field"

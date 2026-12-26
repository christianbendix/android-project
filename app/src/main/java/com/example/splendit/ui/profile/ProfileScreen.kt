package com.example.splendit.ui.profile

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import coil.compose.AsyncImage
import com.example.splendit.R
import com.example.splendit.ui.components.Avatar
import com.example.splendit.ui.components.FadeDivider
import com.example.splendit.ui.components.SwIcon
import com.example.splendit.ui.components.SwTextField
import com.example.splendit.ui.components.SyncChip
import com.example.splendit.ui.theme.Sw

@Composable
fun ProfileScreen(
    contentPadding: PaddingValues,
    viewModel: ProfileViewModel = viewModel(factory = ProfileViewModel.Factory)
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val pickPhoto = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) {
        viewModel.onPhotoPicked(it?.toString())
    }
    ProfileContent(
        state,
        contentPadding,
        ProfileActions(
            onLogout = viewModel::logout,
            onEdit = viewModel::startEdit,
            onRetry = viewModel::retryProfile,
            onNotification = viewModel::setNotification,
            onPickPhoto = {
                pickPhoto.launch(
                    PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                )
            },
            onRetryPhoto = viewModel::retryPhoto
        )
    )
    state.editor?.let {
        EditProfileDialog(
            it,
            onNameChange = viewModel::onNameChange,
            onPhoneChange = viewModel::onPhoneChange,
            onSave = viewModel::saveEdit,
            onCancel = viewModel::cancelEdit
        )
    }
}

/** What the Profile screen can ask for; empty defaults keep previews short. */
data class ProfileActions(
    val onLogout: () -> Unit = {},
    val onEdit: () -> Unit = {},
    val onRetry: () -> Unit = {},
    val onNotification: (NotificationKind, Boolean) -> Unit = { _, _ -> },
    val onPickPhoto: () -> Unit = {},
    val onRetryPhoto: () -> Unit = {}
)

/** For UI tests: my photo, which opens the picker. */
const val PROFILE_PHOTO = "profile_photo"

/** For UI tests. */
const val EDIT_NAME_FIELD = "profile_edit_name"
const val EDIT_PHONE_FIELD = "profile_edit_phone"

@Composable
fun ProfileContent(state: ProfileUiState, contentPadding: PaddingValues, actions: ProfileActions) {
    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .statusBarsPadding(),
        contentPadding = PaddingValues(
            start = 20.dp,
            end = 20.dp,
            top = 12.dp,
            bottom = contentPadding.calculateBottomPadding() + 24.dp
        ),
        verticalArrangement = Arrangement.spacedBy(22.dp)
    ) {
        item {
            Box(Modifier.fillMaxWidth().height(40.dp), contentAlignment = Alignment.Center) {
                Text(stringResource(R.string.profile), style = MaterialTheme.typography.titleMedium)
            }
        }
        item {
            Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                val changePhoto = stringResource(R.string.change_photo)
                Box(
                    Modifier
                        .size(96.dp)
                        .shadow(12.dp, CircleShape)
                        .clip(CircleShape)
                        .background(
                            Brush.radialGradient(listOf(Sw.colors.accent600, Sw.colors.accent400))
                        )
                        .clickable(onClickLabel = changePhoto, onClick = actions.onPickPhoto)
                        .testTag(PROFILE_PHOTO),
                    contentAlignment = Alignment.Center
                ) {
                    if (state.photoUri != null) {
                        AsyncImage(
                            model = state.photoUri,
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize()
                        )
                    } else {
                        Text(
                            state.initials,
                            fontSize = 30.sp,
                            fontWeight = FontWeight.Medium,
                            color = MaterialTheme.colorScheme.surface
                        )
                    }
                }
                state.photoSync?.let {
                    SyncChip(it, onRetry = actions.onRetryPhoto, Modifier.padding(top = 8.dp))
                }
                Text(
                    state.name,
                    fontSize = 20.sp,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier.padding(top = 14.dp)
                )
                Text(state.email, fontSize = 13.sp, color = Sw.colors.neutral500)
                if (state.phone.isNotEmpty()) {
                    Text(state.phone, fontSize = 13.sp, color = Sw.colors.neutral500)
                }
                state.profileSync?.let {
                    SyncChip(it, onRetry = actions.onRetry, Modifier.padding(top = 8.dp))
                }
            }
        }
        item {
            Row(Modifier.fillMaxWidth()) {
                Stat(
                    state.groupCount.toString(),
                    stringResource(R.string.groups),
                    Modifier.weight(1f)
                )
                Stat(
                    state.friends.size.toString(),
                    stringResource(R.string.friends),
                    Modifier.weight(1f)
                )
            }
        }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedButton(
                    onClick = actions.onEdit,
                    shape = CircleShape,
                    border = BorderStroke(1.dp, Sw.colors.divider),
                    colors = ButtonDefaults.outlinedButtonColors(
                        containerColor = MaterialTheme.colorScheme.surface,
                        contentColor = MaterialTheme.colorScheme.onSurface
                    ),
                    modifier = Modifier.weight(1f).height(46.dp)
                ) { Text(stringResource(R.string.edit_profile)) }
                OutlinedButton(
                    onClick = {},
                    shape = CircleShape,
                    border = BorderStroke(1.dp, Sw.colors.accent),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = Sw.colors.accent),
                    modifier = Modifier.weight(1f).height(46.dp)
                ) { Text(stringResource(R.string.add_friend)) }
            }
        }
        item {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(stringResource(R.string.friends), style = MaterialTheme.typography.titleMedium)
                LazyRow(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    items(state.friends, key = { it.id }) { p ->
                        Column(
                            Modifier.width(56.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Avatar(
                                p.initials,
                                photoUri = p.photoUri,
                                size = 52.dp,
                                background = MaterialTheme.colorScheme.surface,
                                contentColor = Sw.colors.neutral300,
                                fontSize = 14.sp,
                                modifier = Modifier.shadow(1.dp, CircleShape)
                            )
                            Text(p.shortName, fontSize = 11.5.sp, color = Sw.colors.neutral400)
                        }
                    }
                }
            }
        }
        item {
            Column(
                Modifier
                    .shadow(1.dp, RoundedCornerShape(14.dp))
                    .clip(RoundedCornerShape(14.dp))
                    .background(MaterialTheme.colorScheme.surface)
            ) {
                state.settings.forEachIndexed { i, (label, value) ->
                    if (i > 0) FadeDivider()
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 14.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(label, fontSize = 14.sp, modifier = Modifier.weight(1f))
                        Text(value, fontSize = 13.sp, color = Sw.colors.neutral500)
                        SwIcon(
                            R.drawable.ic_chevron_right,
                            size = 14.dp,
                            tint = Sw.colors.neutral500
                        )
                    }
                }
            }
        }
        item { NotificationSettingsCard(state, actions.onNotification) }
        item {
            TextButton(onClick = actions.onLogout) {
                Text(stringResource(R.string.log_out), color = Sw.colors.neutral400)
            }
        }
    }
}

@Composable
private fun NotificationSettingsCard(
    state: ProfileUiState,
    onChange: (NotificationKind, Boolean) -> Unit
) {
    val n = state.notifications
    val rows = listOf(
        Triple(NotificationKind.NEW_EXPENSE, R.string.notify_new_expense, n.newExpense),
        Triple(NotificationKind.EXPENSE_CHANGED, R.string.notify_expense_changed, n.expenseChanged),
        Triple(NotificationKind.REMINDERS, R.string.notify_reminders, n.reminders),
        Triple(NotificationKind.WHEEL, R.string.notify_wheel, n.wheel),
        Triple(NotificationKind.GROUP_CHANGES, R.string.notify_group_changes, n.groupChanges)
    )
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(stringResource(R.string.notifications), style = MaterialTheme.typography.titleMedium)
        Column(
            Modifier
                .shadow(1.dp, RoundedCornerShape(14.dp))
                .clip(RoundedCornerShape(14.dp))
                .background(MaterialTheme.colorScheme.surface)
        ) {
            rows.forEachIndexed { i, (kind, label, on) ->
                if (i > 0) FadeDivider()
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(start = 16.dp, end = 12.dp, top = 6.dp, bottom = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(stringResource(label), fontSize = 14.sp, modifier = Modifier.weight(1f))
                    Switch(
                        checked = on,
                        onCheckedChange = { onChange(kind, it) },
                        colors = SwitchDefaults.colors(
                            checkedTrackColor = Sw.colors.accent400,
                            checkedThumbColor = MaterialTheme.colorScheme.surface
                        )
                    )
                }
            }
        }
        Text(
            stringResource(R.string.notify_always),
            fontSize = 12.sp,
            color = Sw.colors.neutral500,
            modifier = Modifier.padding(horizontal = 4.dp)
        )
    }
}

@Composable
private fun EditProfileDialog(
    editor: ProfileEditor,
    onNameChange: (String) -> Unit,
    onPhoneChange: (String) -> Unit,
    onSave: () -> Unit,
    onCancel: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onCancel,
        containerColor = MaterialTheme.colorScheme.surface,
        title = { Text(stringResource(R.string.edit_profile)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    stringResource(R.string.profile_name),
                    fontSize = 12.sp,
                    color = Sw.colors.neutral400
                )
                SwTextField(
                    value = editor.name,
                    onValueChange = onNameChange,
                    placeholder = "Peter Hansen",
                    background = MaterialTheme.colorScheme.background,
                    modifier = Modifier.fillMaxWidth().testTag(EDIT_NAME_FIELD)
                )
                Text(
                    stringResource(R.string.profile_phone),
                    fontSize = 12.sp,
                    color = Sw.colors.neutral400
                )
                SwTextField(
                    value = editor.phone,
                    onValueChange = onPhoneChange,
                    placeholder = "+45 12 34 56 78",
                    background = MaterialTheme.colorScheme.background,
                    keyboardType = KeyboardType.Phone,
                    modifier = Modifier.fillMaxWidth().testTag(EDIT_PHONE_FIELD)
                )
                editor.error?.let {
                    Text(
                        stringResource(it),
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.error
                    )
                }
                Text(
                    stringResource(R.string.profile_saved_offline),
                    fontSize = 12.sp,
                    color = Sw.colors.neutral500
                )
            }
        },
        confirmButton = {
            TextButton(onClick = onSave) {
                Text(stringResource(R.string.save), color = Sw.colors.accent)
            }
        },
        dismissButton = {
            TextButton(onClick = onCancel) {
                Text(stringResource(R.string.cancel), color = Sw.colors.neutral400)
            }
        }
    )
}

@Composable
private fun Stat(value: String, label: String, modifier: Modifier = Modifier) {
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Text(value, fontSize = 20.sp, fontWeight = FontWeight.Medium)
        Text(label, fontSize = 12.sp, color = Sw.colors.neutral500)
    }
}

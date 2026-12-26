package com.example.splendit.ui.addexpense

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.splendit.R
import com.example.splendit.ui.components.Avatar
import com.example.splendit.ui.components.PrimaryButton
import com.example.splendit.ui.components.SwIcon
import com.example.splendit.ui.theme.SplenditTheme
import com.example.splendit.ui.theme.Sw

@Composable
fun AddExpenseScreen(
    onPick: (String) -> Unit,
    onCreateGroup: () -> Unit,
    contentPadding: PaddingValues,
    viewModel: AddExpenseViewModel = viewModel(factory = AddExpenseViewModel.Factory)
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    AddExpenseContent(state, onPick, onCreateGroup, contentPadding)
}

/** For UI tests. */
const val GROUP_PICKER = "group_picker"

@Composable
fun AddExpenseContent(
    state: AddExpenseUiState,
    onPick: (String) -> Unit,
    onCreateGroup: () -> Unit,
    contentPadding: PaddingValues = PaddingValues()
) {
    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .statusBarsPadding()
            .testTag(GROUP_PICKER),
        contentPadding = PaddingValues(
            start = 20.dp,
            end = 20.dp,
            top = 12.dp,
            bottom = contentPadding.calculateBottomPadding() + 24.dp
        ),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        item {
            Column(Modifier.padding(bottom = 6.dp)) {
                Text(
                    stringResource(R.string.add_expense),
                    style = MaterialTheme.typography.titleLarge
                )
                Text(
                    stringResource(R.string.pick_a_group),
                    fontSize = 13.sp,
                    color = Sw.colors.neutral500
                )
            }
        }
        if (state.groups.isEmpty()) {
            item {
                Text(
                    stringResource(R.string.no_groups_for_expense),
                    fontSize = 13.sp,
                    color = Sw.colors.neutral500
                )
            }
            item { PrimaryButton(stringResource(R.string.create_group), onCreateGroup) }
        }
        items(state.groups, key = { it.id }) { g ->
            Row(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(MaterialTheme.colorScheme.surface)
                    .clickable { onPick(g.id) }
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Avatar(g.initials, size = 38.dp, shape = RoundedCornerShape(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(g.name, fontSize = 14.5.sp)
                    Text(g.members, fontSize = 12.sp, color = Sw.colors.neutral500)
                }
                SwIcon(R.drawable.ic_chevron_right, size = 18.dp, tint = Sw.colors.neutral500)
            }
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun AddExpensePreview() {
    SplenditTheme {
        AddExpenseContent(
            state = AddExpenseUiState(
                listOf(
                    GroupChoice("g1", "Roskilde 2026", "R6", "4 members"),
                    GroupChoice("g2", "Kitchen K4", "KK", "4 members")
                )
            ),
            onPick = {},
            onCreateGroup = {}
        )
    }
}

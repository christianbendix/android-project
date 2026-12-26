package com.example.splendit.ui.activity

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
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
import com.example.splendit.data.model.SyncStatus
import com.example.splendit.ui.components.OfflineBanner
import com.example.splendit.ui.components.SwIcon
import com.example.splendit.ui.components.SyncChip
import com.example.splendit.ui.theme.SplenditTheme
import com.example.splendit.ui.theme.Sw

@Composable
fun ActivityScreen(
    onOpenGroup: (String) -> Unit,
    contentPadding: PaddingValues,
    viewModel: ActivityViewModel = viewModel(factory = ActivityViewModel.Factory)
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    ActivityContent(state, onOpenGroup, viewModel::retry, contentPadding)
}

/** For UI tests. */
const val ACTIVITY_LIST = "activity_list"

@Composable
fun ActivityContent(
    state: ActivityUiState,
    onOpenGroup: (String) -> Unit,
    onRetry: (String) -> Unit,
    contentPadding: PaddingValues = PaddingValues()
) {
    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .statusBarsPadding()
            .testTag(ACTIVITY_LIST),
        contentPadding = PaddingValues(
            start = 20.dp,
            end = 20.dp,
            top = 12.dp,
            bottom = contentPadding.calculateBottomPadding() + 24.dp
        ),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        state.offlineBanner?.let { item { OfflineBanner(it) } }
        item {
            Text(
                stringResource(R.string.activity),
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.padding(bottom = 6.dp)
            )
        }
        if (state.items.isEmpty()) {
            item {
                Text(
                    stringResource(R.string.no_activity),
                    fontSize = 13.sp,
                    color = Sw.colors.neutral500
                )
            }
        }
        items(state.items, key = { it.key }) { item ->
            ActivityRow(item, onClick = {
                onOpenGroup(item.groupId)
            }, onRetry = { onRetry(item.retryId) })
        }
    }
}

@Composable
private fun ActivityRow(item: ActivityItem, onClick: () -> Unit, onRetry: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(MaterialTheme.colorScheme.surface)
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        val icon = when (item.kind) {
            ActivityKind.EXPENSE -> R.drawable.ic_receipt
            ActivityKind.PAYMENT -> R.drawable.ic_check
            ActivityKind.CHANGE -> R.drawable.ic_home
            ActivityKind.REMINDER -> R.drawable.ic_bell
            ActivityKind.SPIN -> R.drawable.ic_wheel
        }
        Box(
            Modifier
                .size(34.dp)
                .clip(CircleShape)
                .background(Sw.colors.accent800),
            contentAlignment = Alignment.Center
        ) {
            SwIcon(icon, size = 18.dp, tint = Sw.colors.accent300)
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(item.text, fontSize = 13.5.sp)
            Text(
                "${item.groupName} · ${item.whenLabel}",
                fontSize = 11.5.sp,
                color = Sw.colors.neutral500
            )
        }
        item.sync?.takeIf { it != SyncStatus.SYNCED }?.let { SyncChip(it, onRetry = onRetry) }
    }
}

@Preview(showBackground = true)
@Composable
private fun ActivityPreview() {
    SplenditTheme {
        ActivityContent(
            state = ActivityUiState(
                items = listOf(
                    ActivityItem(
                        "1",
                        "g1",
                        "Roskilde 2026",
                        ActivityKind.EXPENSE,
                        "Sofie added Groceries · 450 kr",
                        "14:05",
                        3,
                        null
                    ),
                    ActivityItem(
                        "2",
                        "g2",
                        "Kitchen K4",
                        ActivityKind.REMINDER,
                        "You reminded Ida to pay you 80 kr",
                        "Yesterday",
                        2,
                        SyncStatus.PENDING
                    ),
                    ActivityItem(
                        "3",
                        "g1",
                        "Roskilde 2026",
                        ActivityKind.PAYMENT,
                        "Mads paid you 150 kr",
                        "3 Dec",
                        1,
                        null
                    )
                )
            ),
            onOpenGroup = {},
            onRetry = {}
        )
    }
}

package com.example.splendit.ui.group

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.splendit.R
import com.example.splendit.ui.components.AccentOutlineButton
import com.example.splendit.ui.components.Avatar
import com.example.splendit.ui.components.CircleIconButton
import com.example.splendit.ui.components.FadeDivider
import com.example.splendit.ui.components.OfflineBanner
import com.example.splendit.ui.components.PrimaryButton
import com.example.splendit.ui.components.SwIcon
import com.example.splendit.ui.components.SyncChip
import com.example.splendit.ui.components.Tag
import com.example.splendit.ui.theme.Sw

@Composable
fun GroupScreen(
    onBack: () -> Unit,
    onOpenInfo: (String) -> Unit,
    viewModel: GroupViewModel = viewModel(factory = GroupViewModel.Factory)
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()

    BackHandler(enabled = state.sheet != null) { viewModel.closeSheet() }
    BackHandler(enabled = state.game != null) { viewModel.closeGame() }
    BackHandler(enabled = state.balances != null) { viewModel.closeBalances() }

    Box(
        Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
    ) {
        Column(Modifier.fillMaxSize()) {
            GroupHeader(state, onBack, onInfo = { onOpenInfo(viewModel.groupId) })
            state.offlineBanner?.let {
                OfflineBanner(it, Modifier.padding(start = 14.dp, end = 14.dp, bottom = 6.dp))
            }
            Transactions(
                state,
                onSettle = viewModel::settleAll,
                onOpenBalances = viewModel::openBalances,
                onPay = viewModel::pay,
                onEdit = viewModel::openEdit,
                onRetry = viewModel::retry,
                onAnswerSpin = viewModel::answerSpin,
                onWatchSpin = viewModel::watchSpin,
                modifier = Modifier.weight(1f)
            )
            AddExpenseBar(onExpense = viewModel::openSheet)
        }
        state.balances?.let {
            BalancesSheet(it, onRemind = viewModel::remind, onClose = viewModel::closeBalances)
        }
        state.sheet?.let { ExpenseSheet(it, viewModel) }
        state.game?.let { GameOverlay(it, viewModel) }
    }
}

@Composable
private fun GroupHeader(state: GroupUiState, onBack: () -> Unit, onInfo: () -> Unit) {
    val infoLabel = stringResource(if (state.isAdmin) R.string.edit_group else R.string.group_info)
    Row(
        Modifier
            .fillMaxWidth()
            .statusBarsPadding()
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        CircleIconButton(R.drawable.ic_back, stringResource(R.string.back), onBack, size = 38.dp)
        Avatar(
            state.initials,
            size = 40.dp,
            shape = RoundedCornerShape(13.dp),
            contentColor = Sw.colors.accent300,
            photoUri = state.photoUri
        )
        Column(
            Modifier
                .weight(1f)
                .clickable(onClickLabel = infoLabel, onClick = onInfo)
                .testTag(GROUP_INFO)
        ) {
            Text(
                state.name,
                fontSize = 15.5.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                state.memberNames,
                fontSize = 12.sp,
                color = Sw.colors.neutral500,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        Row {
            state.memberStack.forEachIndexed { i, p ->
                Avatar(
                    p.initials,
                    photoUri = p.photoUri,
                    size = 26.dp,
                    fontSize = 9.5.sp,
                    modifier = Modifier.offset(x = (-8 * i).dp)
                )
            }
        }
    }
}

/** For UI tests: the header's name and members open the group's info. */
const val GROUP_INFO = "group_info"

/** FR-04-B: my balance in the group, at the top of the list. Tap for everyone's. */
@Composable
private fun BalanceCard(state: GroupUiState, onSettle: () -> Unit, onOpen: () -> Unit) {
    val openLabel = stringResource(R.string.see_balances)
    Column(
        Modifier
            .fillMaxWidth()
            .shadow(1.dp, RoundedCornerShape(18.dp))
            .clip(RoundedCornerShape(18.dp))
            .background(MaterialTheme.colorScheme.surface)
            .clickable(onClickLabel = openLabel, onClick = onOpen)
            .testTag(BALANCE_CARD)
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                stringResource(R.string.your_balance),
                fontSize = 12.sp,
                color = Sw.colors.neutral400,
                modifier = Modifier.weight(1f)
            )
            Text(openLabel, fontSize = 12.sp, color = Sw.colors.accent300)
            SwIcon(R.drawable.ic_chevron_right, size = 12.dp, tint = Sw.colors.accent300)
        }
        Text(
            state.balanceAmount,
            style = MaterialTheme.typography.headlineMedium,
            color = when (state.balanceTone) {
                BalanceTone.SETTLED -> Sw.colors.neutral400
                else -> MaterialTheme.colorScheme.onSurface
            }
        )
        Text(state.balanceText, fontSize = 13.sp, color = Sw.colors.neutral300)
        state.settleLabel?.let {
            PrimaryButton(it, onSettle, height = 42.dp, modifier = Modifier.padding(top = 6.dp))
        }
    }
}

/** For UI tests. */
const val BALANCE_CARD = "balance_card"

/** Everyone's balance and who owes whom, with Remind for those who owe me. */
@Composable
private fun BoxScope.BalancesSheet(
    balances: BalancesUiState,
    onRemind: (String) -> Unit,
    onClose: () -> Unit
) {
    Box(
        Modifier
            .fillMaxSize()
            .background(Color(0x591B1D2A))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onClose
            )
    )
    LazyColumn(
        Modifier
            .align(Alignment.BottomCenter)
            .fillMaxWidth()
            .heightIn(max = 560.dp)
            .clip(RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp))
            .background(MaterialTheme.colorScheme.surface)
            .navigationBarsPadding()
            .testTag(BALANCES_SHEET),
        contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 16.dp, bottom = 20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    stringResource(R.string.balances),
                    fontSize = 19.sp,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier.weight(1f)
                )
                TextButton(onClick = onClose) {
                    Text(stringResource(R.string.close), color = Sw.colors.neutral400)
                }
            }
        }
        items(balances.rows, key = { "balance-${it.id}" }) { row ->
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Avatar(row.initials, size = 32.dp, fontSize = 11.sp, photoUri = row.photoUri)
                Text(row.name, fontSize = 14.sp, modifier = Modifier.weight(1f))
                Text(
                    row.line,
                    fontSize = 13.sp,
                    color = when (row.tone) {
                        BalanceTone.SETTLED -> Sw.colors.neutral500
                        else -> MaterialTheme.colorScheme.onSurface
                    },
                    fontWeight = if (row.tone == BalanceTone.SETTLED) {
                        FontWeight.Normal
                    } else {
                        FontWeight.Medium
                    }
                )
            }
        }
        item {
            FadeDivider()
            Text(
                stringResource(R.string.who_owes_whom),
                fontSize = 12.sp,
                color = Sw.colors.neutral400,
                modifier = Modifier.padding(top = 10.dp)
            )
        }
        if (balances.debts.isEmpty()) {
            item {
                Text(
                    stringResource(R.string.everyone_settled),
                    fontSize = 13.sp,
                    color = Sw.colors.neutral500
                )
            }
        }
        items(balances.debts, key = { "debt-${it.from}-${it.to}" }) { debt ->
            Row(
                Modifier.heightIn(min = 40.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(debt.line, fontSize = 14.sp, modifier = Modifier.weight(1f))
                debt.remindLabel?.let {
                    AccentOutlineButton(
                        it,
                        onClick = { onRemind(debt.from) },
                        enabled = debt.canRemind,
                        icon = R.drawable.ic_bell
                    )
                }
            }
        }
    }
}

/** For UI tests. */
const val BALANCES_SHEET = "balances_sheet"

/** Balance on top, my unsent edits and reminders, then the transactions, newest first. */
@Composable
private fun Transactions(
    state: GroupUiState,
    onSettle: () -> Unit,
    onOpenBalances: () -> Unit,
    onPay: (String) -> Unit,
    onEdit: (String) -> Unit,
    onRetry: (String) -> Unit,
    onAnswerSpin: (String, Boolean) -> Unit,
    onWatchSpin: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val listState = rememberLazyListState()
    // When a transaction of mine lands on top (I just added it), bring it into view with its
    // status, as the chat used to scroll to the newest message.
    val newest = state.transactions.firstOrNull()
    var seenNewest by rememberSaveable { mutableStateOf(newest?.id) }
    LaunchedEffect(newest?.id) {
        if (newest != null && newest.id != seenNewest && newest.sync != null) {
            listState.animateScrollToItem(state.notes.size + 2)
        }
        seenNewest = newest?.id
    }
    LazyColumn(
        state = listState,
        modifier = modifier.fillMaxWidth().testTag(TRANSACTIONS),
        contentPadding = PaddingValues(start = 14.dp, end = 14.dp, top = 4.dp, bottom = 14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        item(key = "balance") { BalanceCard(state, onSettle, onOpenBalances) }
        items(state.notes, key = { "note-${it.id}" }) { note ->
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    note.text,
                    fontSize = 12.5.sp,
                    color = Sw.colors.neutral400,
                    modifier = Modifier.weight(1f)
                )
                SyncChip(note.sync, onRetry = { onRetry(note.id) })
            }
        }
        item(key = "heading") {
            Text(
                stringResource(R.string.transactions),
                fontSize = 12.sp,
                color = Sw.colors.neutral400,
                modifier = Modifier.padding(start = 4.dp, top = 6.dp)
            )
        }
        if (state.transactions.isEmpty()) {
            item(key = "empty") {
                Text(
                    stringResource(R.string.no_transactions),
                    fontSize = 13.sp,
                    color = Sw.colors.neutral500,
                    modifier = Modifier.padding(start = 4.dp)
                )
            }
        }
        items(state.transactions, key = { it.id }) { item ->
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                when (item) {
                    is TransactionItem.Bill -> BillCard(item, onPay, onEdit, onWatchSpin)
                    is TransactionItem.Settlement -> SettlementRow(item)
                    is TransactionItem.SpinRequest -> SpinRequestCard(item, onAnswerSpin)
                }
                val retryId = (item as? TransactionItem.SpinRequest)?.retryId ?: item.id
                item.sync?.let {
                    SyncChip(it, onRetry = { onRetry(retryId) }, Modifier.padding(start = 6.dp))
                }
            }
        }
    }
}

/** For UI tests. */
const val TRANSACTIONS = "transactions"
const val EDIT_EXPENSE = "edit_expense"
const val SPIN_YES = "spin_yes"
const val SPIN_NO = "spin_no"
const val WATCH_SPIN = "watch_spin"

/** FR-07: a spin waiting for everyone to agree; in no balance until the server decides it. */
@Composable
private fun SpinRequestCard(
    spin: TransactionItem.SpinRequest,
    onAnswer: (String, Boolean) -> Unit
) {
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .border(1.dp, Sw.colors.accent600, RoundedCornerShape(18.dp))
            .background(MaterialTheme.colorScheme.surface)
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            SwIcon(R.drawable.ic_wheel, size = 13.dp, tint = Sw.colors.accent300)
            Text(
                stringResource(R.string.spin_request),
                style = MaterialTheme.typography.labelSmall,
                color = Sw.colors.accent300,
                modifier = Modifier.padding(start = 6.dp).weight(1f)
            )
            Text(spin.dateLabel, fontSize = 11.5.sp, color = Sw.colors.neutral500)
        }
        Row(verticalAlignment = Alignment.Bottom) {
            Text(
                spin.title,
                fontSize = 15.sp,
                fontWeight = FontWeight.Medium,
                modifier = Modifier.weight(1f)
            )
            Text(spin.total, fontSize = 20.sp, fontWeight = FontWeight.Medium, maxLines = 1)
        }
        Text(spin.line, fontSize = 13.sp)
        Text(spin.segments, fontSize = 11.5.sp, color = Sw.colors.neutral500)
        Text(spin.waiting, fontSize = 12.5.sp, color = Sw.colors.neutral300)
        spin.myAnswer?.let { Tag(it) }
        if (spin.canAnswer) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                AccentOutlineButton(
                    stringResource(R.string.spin_no),
                    { onAnswer(spin.id, false) },
                    modifier = Modifier.weight(1f).height(44.dp).testTag(SPIN_NO)
                )
                PrimaryButton(
                    stringResource(R.string.spin_yes),
                    { onAnswer(spin.id, true) },
                    modifier = Modifier.weight(1f).testTag(SPIN_YES),
                    height = 44.dp
                )
            }
        }
    }
}

@Composable
private fun SettlementRow(item: TransactionItem.Settlement) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(MaterialTheme.colorScheme.surface)
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Avatar(item.fromInitials, size = 30.dp, fontSize = 10.5.sp)
        Column(Modifier.weight(1f)) {
            Text(item.line, fontSize = 13.5.sp)
            Text(item.dateLabel, fontSize = 11.5.sp, color = Sw.colors.neutral500)
        }
        Text(item.amount, fontSize = 14.sp, fontWeight = FontWeight.Medium)
    }
}

@Composable
private fun BillCard(
    bill: TransactionItem.Bill,
    onPay: (String) -> Unit,
    onEdit: (String) -> Unit,
    onWatch: (String) -> Unit
) {
    Column(
        Modifier
            .fillMaxWidth()
            .shadow(1.dp, RoundedCornerShape(18.dp))
            .clip(RoundedCornerShape(18.dp))
            .background(
                Brush.verticalGradient(
                    listOf(Sw.colors.accent800, MaterialTheme.colorScheme.surface)
                )
            )
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            SwIcon(R.drawable.ic_receipt, size = 13.dp, tint = Sw.colors.accent300)
            Text(
                bill.method,
                style = MaterialTheme.typography.labelSmall,
                color = Sw.colors.accent300,
                modifier = Modifier.padding(start = 6.dp).weight(1f)
            )
            Text(
                listOfNotNull(bill.addedBy, bill.dateLabel).joinToString(" · "),
                fontSize = 11.5.sp,
                color = Sw.colors.neutral500
            )
        }
        Row(verticalAlignment = Alignment.Bottom) {
            Text(
                bill.title,
                fontSize = 15.sp,
                fontWeight = FontWeight.Medium,
                modifier = Modifier.weight(1f)
            )
            Text(bill.total, fontSize = 20.sp, fontWeight = FontWeight.Medium, maxLines = 1)
        }
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Avatar(
                bill.payerInitials,
                photoUri = bill.payerPhoto,
                size = 30.dp,
                background = Sw.colors.accent400,
                contentColor = MaterialTheme.colorScheme.surface,
                fontSize = 10.5.sp
            )
            Column {
                Text(bill.payerLine, fontSize = 13.sp)
                Text(bill.shareLine, fontSize = 11.5.sp, color = Sw.colors.neutral500)
            }
        }
        bill.spinNote?.let { Text(it, fontSize = 12.sp, color = Sw.colors.neutral400) }
        FadeDivider()
        Row(
            Modifier.heightIn(min = 30.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                bill.status,
                fontSize = if (bill.payLabel != null) 14.sp else 12.5.sp,
                fontWeight = if (bill.payLabel != null) FontWeight.Medium else FontWeight.Normal,
                color = Sw.colors.neutral300,
                modifier = Modifier.weight(1f)
            )
            bill.doneLabel?.let { Tag(it) }
            if (bill.canEdit) {
                TextButton(
                    onClick = { onEdit(bill.id) },
                    modifier = Modifier.testTag(EDIT_EXPENSE)
                ) {
                    Text(stringResource(R.string.edit), color = Sw.colors.accent300)
                }
            }
            if (bill.canWatch) {
                TextButton(
                    onClick = { onWatch(bill.id) },
                    modifier = Modifier.testTag(WATCH_SPIN)
                ) {
                    Text(stringResource(R.string.watch_spin), color = Sw.colors.accent300)
                }
            }
        }
        // Paying is the only thing to do on an unpaid bill, so the button takes the whole width.
        bill.payLabel?.let { PrimaryButton(it, onClick = { onPay(bill.id) }, height = 46.dp) }
    }
}

@Composable
private fun AddExpenseBar(onExpense: () -> Unit) {
    Box(
        Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surface)
            .navigationBarsPadding()
            .padding(horizontal = 14.dp, vertical = 10.dp)
    ) {
        AccentOutlineButton(
            stringResource(R.string.expense),
            onExpense,
            icon = R.drawable.ic_plus,
            modifier = Modifier.fillMaxWidth().height(44.dp)
        )
    }
}

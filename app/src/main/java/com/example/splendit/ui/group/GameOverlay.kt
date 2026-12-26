package com.example.splendit.ui.group

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.splendit.R
import com.example.splendit.data.model.PayMethod
import com.example.splendit.ui.components.Avatar
import com.example.splendit.ui.components.FadeDivider
import com.example.splendit.ui.components.PrimaryButton
import com.example.splendit.ui.components.ScreenHeader
import com.example.splendit.ui.components.SpinPhase
import com.example.splendit.ui.components.SpinWheel
import com.example.splendit.ui.theme.Sw

@Composable
fun GameOverlay(game: GameUiState, viewModel: GroupViewModel) {
    if (game.type == PayMethod.EVEN) {
        ConfirmExpense(game, viewModel::postExpense, viewModel::closeGame)
        return
    }
    Column(
        Modifier
            .fillMaxSize()
            .testTag(WHEEL_OVERLAY)
            .background(
                Brush.radialGradient(
                    listOf(Sw.colors.accent800, MaterialTheme.colorScheme.background)
                )
            )
    ) {
        ScreenHeader(
            title = game.title,
            subtitle = game.subtitle,
            onBack = viewModel::closeGame,
            backIcon = R.drawable.ic_close
        )
        Column(
            Modifier
                .weight(1f)
                .fillMaxWidth()
                .padding(horizontal = 20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(26.dp, Alignment.CenterVertically)
        ) {
            when (game.type) {
                PayMethod.WHEEL, PayMethod.JACKPOT -> SpinWheel(
                    ids = game.participants,
                    labels = game.wheelLabels,
                    weights = game.wheelWeights,
                    rotation = game.rotation,
                    phase = when (game.phase) {
                        GamePhase.READY -> SpinPhase.IDLE
                        GamePhase.BUSY -> SpinPhase.BUSY
                        GamePhase.DONE -> SpinPhase.DONE
                    },
                    winner = game.winner,
                    hubText = if (game.phase == GamePhase.DONE) game.winnerInitials else "★"
                )

                PayMethod.EVEN -> Unit
            }
            when (game.phase) {
                GamePhase.READY -> Unit

                GamePhase.BUSY -> Text(
                    stringResource(R.string.round_and_round),
                    fontSize = 14.sp,
                    letterSpacing = 0.8.sp,
                    color = Sw.colors.accent300,
                    modifier = Modifier.height(56.dp).padding(top = 18.dp)
                )

                GamePhase.DONE -> Unit
            }
        }
        if (game.phase == GamePhase.DONE) {
            // A watched spin is already the group's bill: nothing to post, only to close.
            ResultCard(game, if (game.replay) viewModel::closeGame else viewModel::postExpense)
        }
    }
}

/**
 * The even split has no game, so the whole screen is the confirmation: what, how much, who pays
 * what. A tester did not see that the small card used before was a confirmation.
 */
@Composable
private fun ConfirmExpense(game: GameUiState, onPost: () -> Unit, onChange: () -> Unit) {
    Column(
        Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .navigationBarsPadding()
    ) {
        ScreenHeader(title = game.title, onBack = onChange, backIcon = R.drawable.ic_close)
        Column(
            Modifier
                .weight(1f)
                .padding(horizontal = 14.dp)
                .shadow(8.dp, RoundedCornerShape(24.dp))
                .clip(RoundedCornerShape(24.dp))
                .background(MaterialTheme.colorScheme.surface)
                .verticalScroll(rememberScrollState())
        ) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .background(
                        Brush.linearGradient(
                            listOf(Sw.colors.accent300, Sw.colors.accent400, Sw.colors.accent600)
                        )
                    )
                    .padding(horizontal = 20.dp, vertical = 24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                val onCard = MaterialTheme.colorScheme.surface
                Text(stringResource(R.string.nothing_sent_yet), fontSize = 14.sp, color = onCard)
                Text(
                    game.total,
                    fontSize = 46.sp,
                    fontWeight = FontWeight.Medium,
                    color = onCard
                )
                Text(
                    game.billTitle,
                    fontSize = 20.sp,
                    textAlign = TextAlign.Center,
                    color = onCard
                )
            }
            Column(
                Modifier.padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(18.dp)
            ) {
                ConfirmRow(game.winnerInitials, game.winnerLine, game.total, strong = true)
                FadeDivider()
                game.owes.forEach { ConfirmRow(it.initials, it.line, it.amount) }
                FadeDivider()
                Row {
                    Text(
                        game.getBackLabel,
                        fontSize = 17.sp,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier.weight(1f)
                    )
                    Text(
                        game.getBack,
                        fontSize = 17.sp,
                        fontWeight = FontWeight.Medium,
                        color = Sw.colors.accent300
                    )
                }
            }
        }
        Column(Modifier.padding(start = 14.dp, end = 14.dp, top = 16.dp, bottom = 8.dp)) {
            PrimaryButton(stringResource(R.string.post_and_send), onPost, height = 56.dp)
            TextButton(onChange, Modifier.fillMaxWidth()) {
                Text(
                    stringResource(R.string.go_back_and_change),
                    fontSize = 15.sp,
                    color = Sw.colors.accent300
                )
            }
        }
    }
}

@Composable
private fun ConfirmRow(initials: String, line: String, amount: String, strong: Boolean = false) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Avatar(
            initials,
            size = 42.dp,
            background = if (strong) Sw.colors.accent400 else Sw.colors.accent800,
            contentColor = if (strong) MaterialTheme.colorScheme.surface else Sw.colors.accent300,
            fontSize = 14.sp
        )
        Text(
            line,
            fontSize = 16.sp,
            fontWeight = if (strong) FontWeight.Medium else FontWeight.Normal,
            modifier = Modifier.weight(1f).padding(horizontal = 12.dp)
        )
        Text(amount, fontSize = 17.sp, fontWeight = FontWeight.Medium)
    }
}

/** After the wheel: who pays, and the last step before the bill is sent. */
@Composable
private fun ResultCard(game: GameUiState, onPost: () -> Unit) {
    Column(
        Modifier
            .navigationBarsPadding()
            .padding(start = 14.dp, end = 14.dp, bottom = 16.dp)
            .fillMaxWidth()
            .shadow(8.dp, RoundedCornerShape(24.dp))
            .clip(RoundedCornerShape(24.dp))
            .background(MaterialTheme.colorScheme.surface)
            .padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        if (!game.replay) {
            Text(
                stringResource(R.string.nothing_sent_yet),
                fontSize = 15.sp,
                fontWeight = FontWeight.Medium,
                textAlign = TextAlign.Center,
                color = Sw.colors.accent100,
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(Sw.colors.accent800)
                    .padding(horizontal = 12.dp, vertical = 10.dp)
            )
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Avatar(
                game.winnerInitials,
                size = 52.dp,
                background = Sw.colors.accent400,
                contentColor = MaterialTheme.colorScheme.surface,
                fontSize = 16.sp
            )
            Column(Modifier.padding(start = 12.dp)) {
                Text(game.winnerLine, fontSize = 19.sp, fontWeight = FontWeight.Medium)
                Text(game.winnerSubtitle, fontSize = 13.sp, color = Sw.colors.neutral400)
            }
        }
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            game.owes.forEach { o ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Avatar(o.initials, size = 24.dp, fontSize = 9.5.sp)
                    Text(
                        o.line,
                        fontSize = 13.sp,
                        color = Sw.colors.neutral300,
                        modifier = Modifier.weight(1f).padding(start = 10.dp)
                    )
                    Text(o.amount, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                }
            }
        }
        PrimaryButton(
            stringResource(if (game.replay) R.string.done else R.string.post_and_send),
            onPost,
            height = 48.dp,
            modifier = Modifier.testTag(if (game.replay) SPIN_DONE else POST_EXPENSE)
        )
    }
}

/** For UI tests. */
const val SPIN_DONE = "spin_done"
const val POST_EXPENSE = "post_expense"
const val WHEEL_OVERLAY = "wheel_overlay"

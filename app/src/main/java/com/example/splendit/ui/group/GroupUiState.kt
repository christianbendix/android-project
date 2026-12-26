package com.example.splendit.ui.group

import com.example.splendit.data.model.PayMethod
import com.example.splendit.data.model.Person
import com.example.splendit.data.model.SplitMode
import com.example.splendit.data.model.SyncStatus
import com.example.splendit.domain.ExpenseDraft

/**
 * One row of the group chat, already formatted for display. [sync] is set on my own writes
 * (null: no status chip).
 */
sealed interface ChatItem {
    val id: String
    val sync: SyncStatus?

    data class System(
        override val id: String,
        val text: String,
        override val sync: SyncStatus? = null
    ) : ChatItem

    data class Bubble(
        override val id: String,
        val mine: Boolean,
        val sender: String?,
        val text: String,
        override val sync: SyncStatus? = null
    ) : ChatItem

    data class Photo(
        override val id: String,
        val mine: Boolean,
        val sender: String?,
        val uri: String?,
        override val sync: SyncStatus? = null
    ) : ChatItem

    data class Bill(
        override val id: String,
        val mine: Boolean,
        val sender: String?,
        val method: String,
        val title: String,
        val total: String,
        /** The day it happened: "Today", "3 Dec". */
        val dateLabel: String,
        val payerInitials: String,
        val payerLine: String,
        val shareLine: String,
        val status: String,
        /** Non-null when I can pay my share from the card. */
        val payLabel: String?,
        /** Non-null when the bill is done from my point of view. */
        val doneLabel: String?,
        override val sync: SyncStatus? = null
    ) : ChatItem
}

enum class BalanceTone { OWE, OWED, SETTLED }

data class SplitRow(
    val id: String,
    val initials: String,
    val name: String,
    val subtitle: String,
    val highlight: Boolean,
    val canCover: Boolean,
    val inputText: String,
    val sliderMax: Float,
    val sliderSteps: Int,
    val sliderValue: Float
)

data class ParticipantChip(
    val id: String,
    val initials: String,
    val name: String,
    val selected: Boolean
)

data class ExpenseSheetUiState(
    val draft: ExpenseDraft,
    val currencyLabel: String,
    /** "Today", "Yesterday", "3 Dec". */
    val dateLabel: String,
    /** The last day the date picker offers. */
    val latestDate: Long,
    val amountHint: String,
    val chips: List<ParticipantChip>,
    /** "Who paid?" for an already paid bill; empty when a game picks the payer. */
    val payerChips: List<ParticipantChip> = emptyList(),
    val allLabel: String,
    val splitRows: List<SplitRow>,
    val unitLabel: String,
    val splitSummary: String,
    val splitBalanced: Boolean,
    val continueLabel: String,
    val canContinue: Boolean
) {
    val showSplitRows: Boolean get() = draft.split != SplitMode.EQUAL &&
        draft.participants.isNotEmpty()
}

enum class GamePhase { READY, BUSY, DONE }

data class OweLine(val initials: String, val line: String, val amount: String)

data class GameUiState(
    val type: PayMethod,
    val phase: GamePhase,
    val title: String,
    val subtitle: String,
    val billTitle: String,
    val total: String,
    /** What the others send the payer in all; only shown for an already paid bill. */
    val getBack: String,
    /** "You get back" or "Mads gets back". */
    val getBackLabel: String = "",
    val participants: List<String>,
    val wheelLabels: List<String>,
    val rotation: Float,
    val winner: String?,
    val winnerInitials: String,
    val winnerLine: String,
    val winnerSubtitle: String,
    val owes: List<OweLine>
)

/** One member's net position in the group. */
data class BalanceRow(
    val id: String,
    val initials: String,
    val name: String,
    /** "is owed 420 kr", "owes 210 kr", "is settled up". */
    val line: String,
    val tone: BalanceTone
)

/** "Mads owes you 210 kr". [remindLabel] is set when I can remind them; [canRemind] if not just done. */
data class DebtRow(
    val from: String,
    val to: String,
    val line: String,
    val remindLabel: String?,
    val canRemind: Boolean
)

data class BalancesUiState(val rows: List<BalanceRow>, val debts: List<DebtRow>)

data class GroupUiState(
    val found: Boolean = false,
    /** Only the admin can edit the group; the others can view its members. */
    val isAdmin: Boolean = false,
    /** "Offline · last synced 14:05", or null when online. */
    val offlineBanner: String? = null,
    val name: String = "",
    val initials: String = "",
    val photoUri: String? = null,
    val memberNames: String = "",
    val canSendPhotos: Boolean = true,
    val memberStack: List<Person> = emptyList(),
    val balanceText: String = "",
    val balanceTone: BalanceTone = BalanceTone.SETTLED,
    val settleLabel: String? = null,
    val items: List<ChatItem> = emptyList(),
    val chatText: String = "",
    val sheet: ExpenseSheetUiState? = null,
    val game: GameUiState? = null,
    val balances: BalancesUiState? = null
)

package com.example.splendit.ui.group

import com.example.splendit.data.model.PayMethod
import com.example.splendit.data.model.Person
import com.example.splendit.data.model.SplitMode
import com.example.splendit.data.model.SyncStatus
import com.example.splendit.domain.ExpenseDraft

/**
 * One entry of the group's chat, already formatted for display: messages, bills, payments, spin
 * requests and the group's history, oldest first, as they were posted. [mine] puts it on the
 * right. [sync] is set on my own writes (null: no status chip).
 */
sealed interface TransactionItem {
    val id: String
    val sync: SyncStatus?
    val mine: Boolean get() = false

    /** A chat message. [sender] is the first name, null for mine. */
    data class Text(
        override val id: String,
        override val mine: Boolean,
        val sender: String?,
        val text: String,
        /** "14:05", "3 Dec". */
        val timeLabel: String,
        override val sync: SyncStatus? = null
    ) : TransactionItem

    /**
     * The group's history, centred: "You created the group", "Sofie renamed the group…", a
     * reminder, an expense edit. Mine shows its status until the server has it.
     */
    data class Note(
        override val id: String,
        val text: String,
        override val sync: SyncStatus? = null
    ) : TransactionItem

    data class Bill(
        override val id: String,
        /** "Added by Mads", or null when I added it. */
        val addedBy: String?,
        /** "SPIN", "SPLIT" or "JACKPOT". */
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
        override val sync: SyncStatus? = null,
        /** FR-05: my split bill nobody has paid yet; it opens in the form to edit or delete. */
        val canEdit: Boolean = false,
        val payerPhoto: String? = null,
        /** FR-07: the server drew who pays; the wheel can be watched again. */
        val canWatch: Boolean = false,
        /** FR-07: why a spin became this split: "Sofie said no to the spin". */
        val spinNote: String? = null,
        override val mine: Boolean = addedBy == null
    ) : TransactionItem

    /**
     * FR-07: a spin waiting for everyone to agree. It counts in no balance until it is decided.
     * [sync] is the request's status (mine) or my answer's.
     */
    data class SpinRequest(
        override val id: String,
        val title: String,
        val total: String,
        val dateLabel: String,
        /** "You asked to spin for it", "Mads wants to spin for it". */
        val line: String,
        /** "Waiting for Sofie and Emil", "Splits as usual if nobody answers by Tue 14:05". */
        val waiting: String,
        /** Segments, as the wheel will show them: "Sofie 25%". */
        val segments: String,
        /** I'm on it, didn't ask, and haven't answered. */
        val canAnswer: Boolean,
        /** "You said yes", "You said no", or null. */
        val myAnswer: String?,
        override val sync: SyncStatus? = null,
        /** What Retry sends again: the request, or my answer. */
        val retryId: String = id,
        override val mine: Boolean = false
    ) : TransactionItem

    /** Someone paid their share: "Sofie paid Mads". */
    data class Settlement(
        override val id: String,
        val fromInitials: String,
        val line: String,
        val amount: String,
        val dateLabel: String,
        override val sync: SyncStatus? = null,
        override val mine: Boolean = false
    ) : TransactionItem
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
    val canContinue: Boolean,
    /** Changing one of my expenses: no game to pick, and it can be deleted. */
    val editing: Boolean = false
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
    val owes: List<OweLine>,
    /** The wheel's segments: each participant's share (FR-07). */
    val wheelWeights: List<Double> = participants.map { 1.0 },
    /** FR-07: watching a spin the server drew; there is nothing to post. */
    val replay: Boolean = false
)

/** One member's net position in the group. */
data class BalanceRow(
    val id: String,
    val initials: String,
    val name: String,
    /** "is owed 420 kr", "owes 210 kr", "is settled up". */
    val line: String,
    val tone: BalanceTone,
    val photoUri: String? = null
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

/** FR-07: the group's jackpot, pinned under my balance. */
data class JackpotUiState(
    /** "120 kr of 500 kr". */
    val amounts: String,
    val progress: Float,
    /** "Each paid share adds 10% until it's full", "Full · 2 of 4 ready · waiting for Mads". */
    val line: String,
    /** "You put in 30 kr", or null when I put in nothing yet. */
    val mine: String?,
    /** The pot is full and I haven't said I'm ready. */
    val canReady: Boolean,
    /** My "ready" until the server has it; null otherwise. */
    val sync: SyncStatus? = null,
    /** What Retry sends again. */
    val retryId: String? = null
)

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
    val memberStack: List<Person> = emptyList(),
    /** My balance in the group, signed: "−210 kr", "+160 kr", "0 kr". */
    val balanceAmount: String = "",
    val balanceText: String = "",
    val balanceTone: BalanceTone = BalanceTone.SETTLED,
    val settleLabel: String? = null,
    /** The chat, oldest first; the screen shows the newest at the bottom. */
    val transactions: List<TransactionItem> = emptyList(),
    val chatText: String = "",
    val sheet: ExpenseSheetUiState? = null,
    val game: GameUiState? = null,
    val balances: BalancesUiState? = null,
    /** FR-07: null when the jackpot is off. */
    val jackpot: JackpotUiState? = null
)

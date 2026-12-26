package com.example.splendit.ui.group

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.example.splendit.data.GroupRepository
import com.example.splendit.data.model.Currency
import com.example.splendit.data.model.Group
import com.example.splendit.data.model.Message
import com.example.splendit.data.model.PayMethod
import com.example.splendit.data.model.SplitMode
import com.example.splendit.data.model.SyncStatus
import com.example.splendit.domain.ExpenseDate
import com.example.splendit.domain.ExpenseDraft
import com.example.splendit.domain.Ledger
import com.example.splendit.domain.ReminderLimit
import com.example.splendit.domain.Wheel
import com.example.splendit.ui.groupRepository
import com.example.splendit.ui.navigation.Routes
import com.example.splendit.ui.offlineBanner
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.random.Random
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** Raw game state; [GroupViewModel] turns it into [GameUiState]. */
data class GameState(
    val type: PayMethod,
    val draft: ExpenseDraft,
    val fractions: Map<String, Double>,
    val phase: GamePhase,
    val rotation: Float = 0f,
    val winner: String? = null
) {
    val participants: List<String> get() = draft.participants
}

private data class SheetState(
    val open: Boolean = false,
    val draft: ExpenseDraft? = null,
    /** The expense being edited; null for a new one. */
    val editing: String? = null
)

class GroupViewModel(
    private val repository: GroupRepository,
    savedStateHandle: SavedStateHandle,
    private val random: Random = Random.Default,
    private val clock: () -> Long = System::currentTimeMillis
) : ViewModel() {
    val groupId: String = checkNotNull(savedStateHandle[Routes.ARG_GROUP_ID])
    private val me: String get() = repository.me

    private val sheet = MutableStateFlow(SheetState())
    private val game = MutableStateFlow<GameState?>(null)
    private val balancesOpen = MutableStateFlow(false)
    private var gameJob: Job? = null

    val uiState: StateFlow<GroupUiState> =
        combine(
            repository.groups,
            balancesOpen,
            sheet,
            game,
            repository.syncState
        ) { groups, open, sh, gm, sync ->
            val g = groups.firstOrNull { it.id == groupId }
            if (g == null) {
                GroupUiState()
            } else {
                buildState(g, sh, gm).copy(
                    offlineBanner = offlineBanner(sync),
                    balances = if (open) balancesState(g) else null
                )
            }
        }.stateIn(viewModelScope, SharingStarted.Eagerly, GroupUiState())

    init {
        repository.markRead(groupId)
        if (savedStateHandle.get<Boolean>(Routes.ARG_OPEN_EXPENSE) == true) openSheet()
    }

    private val group: Group? get() = repository.group(groupId)

    // Transactions

    /** Sends a write that failed (refused, or 24 hours without success) again. */
    fun retry(itemId: String) = repository.retry(itemId)

    fun pay(expenseId: String) = repository.pay(groupId, expenseId, me)

    fun settleAll() {
        val g = group ?: return
        Ledger.unpaidByMe(g, me).forEach { repository.pay(groupId, it.id, me) }
    }

    // Balances

    fun openBalances() {
        balancesOpen.value = true
    }

    fun closeBalances() {
        balancesOpen.value = false
    }

    /** Asks [personId] to pay what they owe me; the sheet then shows them as reminded. */
    fun remind(personId: String) = repository.remind(groupId, personId)

    // Expense sheet

    fun openSheet() {
        val g = group ?: return
        val draft = ExpenseDraft(
            me = me,
            participants = g.members,
            method = repository.settings.value.defaultGame,
            date = ExpenseDate.today(clock())
        )
        sheet.value = SheetState(open = true, draft = draft)
    }

    /**
     * FR-05: opens my split expense in the form to change or delete it, while nobody has paid
     * a share. A spin's result can't be changed, so its bill has no edit button.
     */
    fun openEdit(expenseId: String) {
        val g = group ?: return
        val e = g.messages.filterIsInstance<Message.Expense>()
            .firstOrNull { it.id == expenseId }
            ?.takeIf { it.editableBy(me) } ?: return
        val shares = e.shares
        val draft = ExpenseDraft(
            me = me,
            title = e.title,
            amount = decimalText(e.total, 2),
            participants = e.participants,
            method = PayMethod.EVEN,
            split = if (shares == null) SplitMode.EQUAL else SplitMode.PERCENT,
            custom = shares,
            covered = shares.orEmpty()
                .filter { (id, f) -> id != e.payer && id != me && f < 1e-9 }
                .keys,
            paidBy = e.payer,
            date = e.date
        )
        sheet.value = SheetState(open = true, draft = draft, editing = e.id)
    }

    /** Sends the edit; the bill shows it at once, with its status above the list until sent. */
    fun saveEdit() {
        val s = sheet.value
        val id = s.editing ?: return
        val d = s.draft?.takeIf { it.isValid } ?: return
        repository.editExpense(
            groupId = groupId,
            expenseId = id,
            title = d.title,
            total = d.amountValue,
            payer = d.paidBy,
            participants = d.participants,
            shares = if (d.split == SplitMode.EQUAL) null else d.fractions(),
            date = d.date
        )
        sheet.value = SheetState()
    }

    fun deleteEditing() {
        val id = sheet.value.editing ?: return
        repository.deleteExpense(groupId, id)
        sheet.value = SheetState()
    }

    fun closeSheet() = sheet.update { it.copy(open = false) }

    private fun editDraft(transform: (ExpenseDraft) -> ExpenseDraft) =
        sheet.update { s -> s.copy(draft = s.draft?.let(transform)) }

    fun onAmountChange(value: String) =
        editDraft { it.copy(amount = value.filter { c -> c.isDigit() || c == '.' || c == ',' }) }

    fun onTitleChange(value: String) = editDraft { it.copy(title = value) }

    /** [day] from the date picker; a day after today is ignored. */
    fun onDateChange(day: Long) = editDraft {
        if (ExpenseDate.isAllowed(day, clock())) it.copy(date = day) else it
    }
    fun toggleParticipant(id: String) = editDraft { it.toggleParticipant(id) }
    fun toggleAllParticipants() = editDraft { d -> group?.let { d.toggleAll(it.members) } ?: d }
    fun onSplitModeChange(mode: SplitMode) = editDraft { it.withSplit(mode) }
    fun onMethodChange(method: PayMethod) = editDraft { it.copy(method = method) }
    fun onPayerChange(id: String) = editDraft { it.withPayer(id) }
    fun resetSplit() = editDraft { it.resetSplit() }
    fun coverFor(id: String) = editDraft { it.coverFor(id) }

    fun onSlide(id: String, value: Float) = editDraft { d ->
        d.withShare(id, sliderToFraction(d, value.toDouble()))
    }

    fun onShareTyped(id: String, raw: String) = editDraft { d ->
        val clean = raw.filter { it.isDigit() || it == '.' || it == ',' }
        val v = clean.replace(',', '.').toDoubleOrNull()
        if (v ==
            null
        ) {
            d.copy(typed = d.typed + (id to clean))
        } else {
            d.withShare(id, sliderToFraction(d, v), clean)
        }
    }

    fun onShareFieldBlur(id: String) = editDraft { it.copy(typed = it.typed - id) }

    private fun sliderToFraction(d: ExpenseDraft, v: Double): Double = when {
        d.split == SplitMode.PERCENT -> v / 100
        d.amountValue > 0 -> v / d.amountValue
        else -> 0.0
    }

    // Games

    fun startGame() {
        val d = sheet.value.draft ?: return
        if (!d.isValid) return
        val even = d.method == PayMethod.EVEN
        game.value = GameState(
            type = d.method,
            draft = d,
            fractions = d.fractions(),
            phase = if (even) GamePhase.DONE else GamePhase.READY,
            winner = if (even) d.paidBy else null
        )
        sheet.update { it.copy(open = false) }
    }

    fun play() {
        if (game.value?.type == PayMethod.WHEEL) spin()
    }

    private fun spin() {
        val g = game.value ?: return
        if (g.phase != GamePhase.READY) return
        val weights = g.participants.map { 1.0 }
        val index = Wheel.pickIndex(weights, random.nextDouble())
        val rotation = Wheel.targetRotation(g.rotation, weights, index, random.nextDouble() - 0.5)
        game.value =
            g.copy(phase = GamePhase.BUSY, rotation = rotation, winner = g.participants[index])
        gameJob = viewModelScope.launch {
            delay(SPIN_MILLIS)
            game.update { it?.copy(phase = GamePhase.DONE) }
        }
    }

    /** Back from the game to the expense form, as the prototype does. */
    fun closeGame() {
        gameJob?.cancel()
        game.value = null
        sheet.update { it.copy(open = true) }
    }

    fun postExpense() {
        val g = game.value ?: return
        val winner = g.winner ?: return
        val d = g.draft
        repository.postExpense(
            groupId = groupId,
            title = d.title,
            total = d.amountValue,
            payer = winner,
            method = g.type,
            participants = d.participants,
            shares = if (d.split == SplitMode.EQUAL) null else g.fractions,
            date = d.date
        )
        game.value = null
        sheet.value = SheetState()
    }

    // State mapping

    private fun name(id: String) = if (id == me) "You" else repository.person(id).shortName

    private fun buildState(g: Group, sh: SheetState, gm: GameState?): GroupUiState {
        val fmt = repository::format
        val b = Ledger.balance(g, me)
        val owing = Ledger.unpaidByMe(g, me)
        val oweTo = owing.map {
            repository.person(it.payer).shortName
        }.distinct().joinToString(" & ")
        return GroupUiState(
            found = true,
            isAdmin = g.createdBy == me,
            name = g.name,
            initials = g.initials,
            photoUri = g.photoUri,
            memberNames = g.members.joinToString(", ") { name(it) },
            memberStack = g.members.filter { it != me }.take(3).map(repository::person),
            balanceAmount = when {
                b <= -1 -> "−${fmt(b)}"
                b >= 1 -> "+${fmt(b)}"
                else -> fmt(0.0)
            },
            balanceText = when {
                b <= -1 -> "You owe $oweTo ${fmt(b)}"
                b >= 1 -> "You're owed ${fmt(b)} in this group"
                else -> "Everyone is settled up"
            },
            balanceTone = when {
                b <= -1 -> BalanceTone.OWE
                b >= 1 -> BalanceTone.OWED
                else -> BalanceTone.SETTLED
            },
            settleLabel = if (owing.isNotEmpty()) "Settle ${fmt(b)}" else null,
            notes = notes(g),
            transactions = transactions(g),
            sheet = if (sh.open && sh.draft != null) {
                sheetState(g, sh.draft, editing = sh.editing != null)
            } else {
                null
            },
            game = gm?.let(::gameState)
        )
    }

    /** My edits and reminders that haven't reached the server, with their status. */
    private fun notes(g: Group): List<PendingNote> = g.messages.mapNotNull { m ->
        if (m.sync == SyncStatus.SYNCED) return@mapNotNull null
        when (m) {
            is Message.Change -> PendingNote(m.id, m.text, m.sync)
            is Message.Reminder -> PendingNote(
                m.id,
                "You reminded ${repository.person(m.to).shortName} to pay " +
                    repository.format(m.amount),
                m.sync
            )
            else -> null
        }
    }

    /**
     * FR-04-B: expenses and settlements, newest first: by the day they happened, then by when
     * they were added. A settlement happened on the day it was made.
     */
    private fun transactions(g: Group): List<TransactionItem> {
        val now = clock()
        return g.messages
            .mapNotNull { m ->
                when (m) {
                    is Message.Expense -> Triple(m.date, m.timestamp, bill(m, now))
                    is Message.Payment ->
                        Triple(ExpenseDate.day(m.timestamp), m.timestamp, settlement(m, now))
                    else -> null
                }
            }
            .sortedWith(
                compareByDescending<Triple<Long, Long, TransactionItem>> { it.first }
                    .thenByDescending { it.second }
            )
            .map { it.third }
    }

    private fun settlement(m: Message.Payment, now: Long): TransactionItem.Settlement {
        val from = repository.person(m.from)
        val to = if (m.to == me) "you" else repository.person(m.to).shortName
        return TransactionItem.Settlement(
            id = m.id,
            fromInitials = from.initials,
            line = "${name(m.from)} paid $to",
            amount = repository.format(m.amount),
            dateLabel = ExpenseDate.label(ExpenseDate.day(m.timestamp), now),
            // My writes always show where they are; others' only arrive once synced.
            sync = m.sync.takeIf { m.from == me }
        )
    }

    private fun bill(m: Message.Expense, now: Long): TransactionItem.Bill {
        val fmt = repository::format
        val share = Ledger.share(m, me)
        val others = m.participants.filter { it != m.payer }
        val paidCount = others.count { it in m.paid }
        val payer = repository.person(m.payer)
        var payLabel: String? = null
        var doneLabel: String? = null
        val status = when {
            m.payer == me -> {
                if (paidCount == others.size) {
                    doneLabel = "Settled"
                    "Everyone has paid you"
                } else {
                    val outstanding = others.filter { it !in m.paid }
                        .sumOf { Ledger.share(m, it) }
                    // Not "on its way": testers took that for the sync status.
                    "$paidCount of ${others.size} paid · ${fmt(outstanding)} owed to you"
                }
            }

            me !in m.participants -> "You are not on this bill"

            me in m.paid -> {
                doneLabel = "Paid"
                "You paid ${payer.shortName} ${fmt(share)}"
            }

            else -> {
                payLabel = "Pay ${fmt(share)}"
                "You have not paid ${payer.shortName} yet"
            }
        }
        return TransactionItem.Bill(
            id = m.id,
            addedBy = if (m.from == me) null else "Added by ${repository.person(m.from).shortName}",
            method = if (m.method == PayMethod.WHEEL) "SPIN" else "SPLIT",
            title = m.title,
            total = fmt(m.total),
            dateLabel = ExpenseDate.label(m.date, now),
            payerInitials = payer.initials,
            payerLine = if (m.payer ==
                me
            ) {
                "You pay the bill"
            } else {
                "${payer.shortName} pays the bill"
            },
            shareLine = if (m.shares != null) {
                "${m.participants.size} people · custom split · yours ${fmt(share)}"
            } else {
                "${m.participants.size} people · ${fmt(share)} each"
            },
            status = status,
            payLabel = payLabel,
            doneLabel = doneLabel,
            sync = m.sync.takeIf { m.from == me },
            canEdit = m.editableBy(me),
            payerPhoto = payer.photoUri
        )
    }

    private fun sheetState(g: Group, d: ExpenseDraft, editing: Boolean): ExpenseSheetUiState {
        val fmt = repository::format
        val amount = d.amountValue
        val n = d.participants.size
        val pct = d.split == SplitMode.PERCENT
        val fr = d.fractions()
        val eq = 1.0 / n.coerceAtLeast(1)
        val step = when {
            amount <= 500 -> 10
            amount <= 2000 -> 25
            else -> 50
        }
        val rows = d.participants.map { id ->
            val f = fr[id] ?: 0.0
            val p = repository.person(id)
            val extra = f > eq + 0.004
            val less = f < eq - 0.004
            val value = if (pct) fmt(f * amount) else "${(f * 100).roundToInt()}%"
            SplitRow(
                id = id,
                initials = p.initials,
                name = if (id == me) "You" else p.fullName,
                subtitle = when {
                    id in d.covered -> "Covered by you"
                    extra -> (if (id == me) "Paying extra" else "Paying more") + " · $value"
                    less -> "Paying less · $value"
                    else -> value
                },
                highlight = id in d.covered || extra,
                canCover = id != me && me in d.participants && f > 0.0001,
                inputText =
                d.typed[id] ?: if (pct) decimalText(f * 100, 1) else decimalText(f * amount, 2),
                sliderMax = if (pct) 100f else amount.coerceAtLeast(1.0).toFloat(),
                sliderSteps = if (pct) 19 else ((amount / step).toInt() - 1).coerceAtLeast(0),
                sliderValue = if (pct) (f * 100).toFloat() else (f * amount).toFloat()
            )
        }
        val sum = d.assigned
        val currencyLabel = if (repository.settings.value.currency == Currency.EUR) "EUR" else "kr"
        return ExpenseSheetUiState(
            draft = d,
            currencyLabel = currencyLabel,
            dateLabel = ExpenseDate.label(d.date, clock()),
            latestDate = ExpenseDate.today(clock()),
            amountHint = when {
                amount <= 0 -> "Enter the total"
                d.split != SplitMode.EQUAL -> "Custom split across $n"
                else -> "${fmt(amount / n)} each across $n"
            },
            chips = g.members.map { id ->
                ParticipantChip(id, repository.person(id).initials, name(id), id in d.participants)
            },
            payerChips = if (d.method == PayMethod.EVEN) {
                g.members.map { id ->
                    ParticipantChip(id, repository.person(id).initials, name(id), id == d.paidBy)
                }
            } else {
                emptyList()
            },
            allLabel = if (d.participants.size == g.members.size) "Clear" else "Select all",
            splitRows = rows,
            unitLabel = if (pct) "%" else currencyLabel,
            splitSummary = if (pct) {
                "${(sum * 100).roundToInt()}% assigned"
            } else {
                "${fmt(sum * amount)} of ${fmt(amount)} assigned"
            },
            splitBalanced = abs(sum - 1) < 0.001,
            continueLabel = when {
                editing -> "Save changes"
                d.method == PayMethod.WHEEL -> "Go to the wheel"
                d.paidBy == me -> "Send requests"
                else -> "Add the bill"
            },
            canContinue = d.isValid,
            editing = editing
        )
    }

    private fun gameState(gm: GameState): GameUiState {
        val fmt = repository::format
        val total = gm.draft.amountValue
        val winner = gm.winner?.let(repository::person)
        val winnerName = if (gm.winner == me) "you" else winner?.shortName.orEmpty()
        return GameUiState(
            type = gm.type,
            phase = gm.phase,
            title = if (gm.type == PayMethod.EVEN) "Confirm expense" else gm.type.label,
            subtitle = "${gm.draft.title} · ${fmt(total)}",
            billTitle = gm.draft.title,
            total = fmt(total),
            getBack = fmt(total * (1 - (gm.winner?.let { gm.fractions[it] } ?: 0.0))),
            getBackLabel = if (gm.winner == me) "You get back" else "$winnerName gets back",
            participants = gm.participants,
            wheelLabels = gm.participants.map(::name),
            rotation = gm.rotation,
            winner = gm.winner,
            winnerInitials = winner?.initials.orEmpty(),
            winnerLine = when {
                gm.type == PayMethod.EVEN && gm.winner == me -> "You paid"
                gm.type == PayMethod.EVEN -> "${winner?.shortName} paid"
                gm.winner == me -> "You pay the bill"
                else -> "${winner?.shortName} pays the bill"
            },
            winnerSubtitle = if (gm.type == PayMethod.EVEN) {
                val how = if (gm.draft.split != SplitMode.EQUAL) {
                    "with a custom split"
                } else {
                    "split ${gm.participants.size} ways"
                }
                "${fmt(total)} $how"
            } else {
                "${fmt(total)} — the rest send their share"
            },
            owes = gm.participants.filter { it != gm.winner }.map { id ->
                OweLine(
                    initials = repository.person(id).initials,
                    line = "${if (id == me) "You send" else "${name(id)} sends"} to $winnerName",
                    amount = fmt(total * (gm.fractions[id] ?: 0.0))
                )
            }
        )
    }

    private fun balancesState(g: Group): BalancesUiState {
        val fmt = repository::format
        val rows = Ledger.balances(g).map { (id, amount) ->
            val p = repository.person(id)
            val you = id == me
            BalanceRow(
                id = id,
                initials = p.initials,
                photoUri = p.photoUri,
                name = if (you) "You" else p.fullName,
                line = when {
                    amount >= 0.5 -> (if (you) "are owed " else "is owed ") + fmt(amount)
                    amount <= -0.5 -> (if (you) "owe " else "owes ") + fmt(amount)
                    else -> if (you) "are settled up" else "is settled up"
                },
                tone = when {
                    amount >= 0.5 -> BalanceTone.OWED
                    amount <= -0.5 -> BalanceTone.OWE
                    else -> BalanceTone.SETTLED
                }
            )
        }.sortedWith(compareBy({ it.id != me }, { it.tone == BalanceTone.SETTLED }))
        val debts = Ledger.debts(g).map { d ->
            val owedToMe = d.to == me && d.from != me
            val now = clock()
            val next = ReminderLimit.nextAllowedAt(g.reminded[d.from], now)
            DebtRow(
                from = d.from,
                to = d.to,
                line = "${name(d.from)} ${if (d.from == me) "owe" else "owes"} " +
                    "${if (d.to == me) "you" else name(d.to)} ${fmt(d.amount)}",
                remindLabel = when {
                    !owedToMe -> null
                    next != null -> nextReminderLabel(next, now)
                    else -> "Remind"
                },
                canRemind = owedToMe && next == null
            )
        }
        return BalancesUiState(rows, debts)
    }

    /** FR-05-B: "Remind at 14:05", or "Remind tomorrow 09:30". */
    private fun nextReminderLabel(at: Long, now: Long): String {
        val time = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(at))
        val zone = TimeZone.getDefault()
        val sameDay = ExpenseDate.today(at, zone) == ExpenseDate.today(now, zone)
        return if (sameDay) "Remind at $time" else "Remind tomorrow $time"
    }

    private fun decimalText(value: Double, decimals: Int): String {
        val factor = if (decimals == 1) 10.0 else 100.0
        val rounded = (value * factor).roundToInt() / factor
        return if (rounded % 1.0 == 0.0) rounded.toLong().toString() else rounded.toString()
    }

    companion object {
        const val SPIN_MILLIS = 4_800L

        val Factory = viewModelFactory {
            initializer { GroupViewModel(groupRepository, createSavedStateHandle()) }
        }
    }
}

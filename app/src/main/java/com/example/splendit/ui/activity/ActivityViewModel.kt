package com.example.splendit.ui.activity

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.example.splendit.data.GroupRepository
import com.example.splendit.data.model.Group
import com.example.splendit.data.model.Message
import com.example.splendit.data.model.PayMethod
import com.example.splendit.data.model.SyncStatus
import com.example.splendit.ui.groupRepository
import com.example.splendit.ui.offlineBanner
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn

enum class ActivityKind { EXPENSE, PAYMENT, CHANGE, REMINDER, SPIN }

/** One thing that happened in one of my groups: "Sofie added Groceries · 450 kr". */
data class ActivityItem(
    val id: String,
    val groupId: String,
    val groupName: String,
    val kind: ActivityKind,
    val text: String,
    /** "14:05", "Yesterday", "3 Dec". */
    val whenLabel: String,
    val timestamp: Long,
    /** The status of a write of mine; null for others' and for anything older. */
    val sync: SyncStatus?,
    /** The outbox row Retry sends again: [id], or my answer to someone's spin. */
    val retryId: String = id
) {
    /** Unique across groups: an id is only unique within its group (seed and test data). */
    val key: String get() = "$groupId/$id"
}

data class ActivityUiState(
    val items: List<ActivityItem> = emptyList(),
    val offlineBanner: String? = null
)

/**
 * FR-06: recent events across all my groups, newest first. Read from the repository, so from
 * the Room cache: it works offline. My unsent writes show their status here as in the group.
 */
class ActivityViewModel(
    private val repository: GroupRepository,
    private val clock: () -> Long = System::currentTimeMillis
) : ViewModel() {

    val uiState: StateFlow<ActivityUiState> =
        combine(repository.groups, repository.syncState) { groups, sync ->
            ActivityUiState(items(groups), offlineBanner(sync))
        }.stateIn(viewModelScope, SharingStarted.Eagerly, ActivityUiState())

    fun retry(itemId: String) = repository.retry(itemId)

    private val me get() = repository.me

    private fun items(groups: List<Group>): List<ActivityItem> = groups
        .flatMap { g -> g.messages.mapNotNull { item(g, it) } + listOfNotNull(myReady(g)) }
        .sortedByDescending { it.timestamp }
        .take(LIMIT)

    private fun who(id: String) = if (id == me) "You" else repository.person(id).shortName
    private fun whom(id: String) = if (id == me) "you" else repository.person(id).shortName
    private fun money(amount: Double) = repository.format(amount)

    private fun item(g: Group, m: Message): ActivityItem? {
        val (kind, text, time, by, sync) = when (m) {
            is Message.Expense -> Entry(
                ActivityKind.EXPENSE,
                if (m.method == PayMethod.JACKPOT) {
                    "${who(m.payer)} won the jackpot · ${money(m.total)}"
                } else {
                    "${who(m.from)} added ${m.title} · ${money(m.total)}"
                },
                m.timestamp,
                m.from,
                m.sync
            )
            is Message.Payment -> Entry(
                ActivityKind.PAYMENT,
                "${who(m.from)} paid ${whom(m.to)} ${money(m.amount)}",
                m.timestamp,
                m.from,
                m.sync
            )
            is Message.Change -> Entry(ActivityKind.CHANGE, m.text, m.timestamp, m.by, m.sync)
            is Message.Reminder -> Entry(
                ActivityKind.REMINDER,
                if (m.from == me) {
                    "You reminded ${whom(m.to)} to pay you ${money(m.amount)}"
                } else {
                    "${who(m.from)} reminded ${whom(m.to)} to pay ${money(m.amount)}"
                },
                m.timestamp,
                m.from,
                m.sync
            )
            is Message.Spin -> {
                // Someone else's spin: the status shown is my answer's, if it isn't through.
                val myAnswer = m.myAnswerSync?.takeIf { m.from != me }
                val text = when {
                    m.from == me -> "You asked to spin for ${m.title} · ${money(m.total)}"
                    m.answers[me] == true -> "You said yes to spinning for ${m.title}"
                    m.answers[me] == false -> "You said no to spinning for ${m.title}"
                    else -> "${who(m.from)} wants to spin for ${m.title} · ${money(m.total)}"
                }
                return activityItem(
                    g,
                    m.id,
                    ActivityKind.SPIN,
                    text,
                    m.timestamp,
                    sync = myAnswer ?: m.sync.takeIf { m.from == me },
                    retryId = m.myAnswerId.takeIf { myAnswer != null } ?: m.id
                )
            }
            // "Created the group", the description and chat: not events.
            is Message.System, is Message.Text -> return null
        }
        return activityItem(g, m.id, kind, text, time, sync.takeIf { by == me })
    }

    /** FR-07-E: my "ready" for the jackpot, while the server doesn't have it. */
    private fun myReady(g: Group): ActivityItem? {
        val j = g.jackpot ?: return null
        val sync = j.myReadySync ?: return null
        val id = j.myReadyId ?: return null
        return activityItem(
            g,
            id,
            ActivityKind.SPIN,
            "You're ready for the jackpot draw · ${money(j.pot)}",
            j.myReadyAt ?: return null,
            sync
        )
    }

    private fun activityItem(
        g: Group,
        id: String,
        kind: ActivityKind,
        text: String,
        time: Long,
        sync: SyncStatus?,
        retryId: String = id
    ) = ActivityItem(
        id = id,
        groupId = g.id,
        groupName = g.name,
        kind = kind,
        text = text,
        whenLabel = whenLabel(time),
        timestamp = time,
        sync = sync,
        retryId = retryId
    )

    private data class Entry(
        val kind: ActivityKind,
        val text: String,
        val time: Long,
        val by: String,
        val sync: SyncStatus
    )

    private fun whenLabel(millis: Long): String {
        val then = Calendar.getInstance().apply { timeInMillis = millis }
        val today = Calendar.getInstance().apply { timeInMillis = clock() }
        fun Calendar.day() = get(Calendar.YEAR) * 1000 + get(Calendar.DAY_OF_YEAR)
        val pattern = when (today.day() - then.day()) {
            0 -> "HH:mm"
            1 -> return "Yesterday"
            else -> if (today.get(Calendar.YEAR) ==
                then.get(Calendar.YEAR)
            ) {
                "d MMM"
            } else {
                "d MMM yyyy"
            }
        }
        return SimpleDateFormat(pattern, Locale.ENGLISH).format(Date(millis))
    }

    companion object {
        /** Enough to scroll back a while; older history stays in each group. */
        const val LIMIT = 100

        val Factory = viewModelFactory {
            initializer { ActivityViewModel(groupRepository) }
        }
    }
}

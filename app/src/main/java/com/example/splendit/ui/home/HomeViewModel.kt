package com.example.splendit.ui.home

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.example.splendit.auth.AuthRepository
import com.example.splendit.auth.Session
import com.example.splendit.data.GroupRepository
import com.example.splendit.data.model.Group
import com.example.splendit.data.model.Message
import com.example.splendit.data.model.SyncStatus
import com.example.splendit.domain.Ledger
import com.example.splendit.ui.authRepository
import com.example.splendit.ui.groupRepository
import com.example.splendit.ui.offlineBanner
import kotlin.math.abs
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn

enum class HomeFilter(val label: String) { ALL("All"), CREATED("Created"), JOINED("Joined") }

enum class BalanceKind { OWED, OWE, SETTLED }

data class RecentBill(
    val groupId: String,
    val groupName: String,
    val title: String,
    val amount: String,
    val status: String,
    val highlight: Boolean,
    val owe: Boolean = false
)

data class GroupRow(
    val id: String,
    val name: String,
    val initials: String,
    val photoUri: String?,
    val preview: String,
    val whenLabel: String,
    val hasUnread: Boolean,
    val balanceLabel: String,
    val balanceKind: BalanceKind,
    /** A group I created that the server hasn't confirmed yet shows Pending or Failed. */
    val sync: SyncStatus = SyncStatus.SYNCED
)

data class HomeUiState(
    /** "Offline · last synced 14:05", or null when online. */
    val offlineBanner: String? = null,
    val userName: String = "",
    val userInitials: String = "",
    val netLabel: String = "",
    /** -1 when I owe in all, 1 when I am owed, 0 when settled. The label has no sign. */
    val netOwed: Int = 0,
    val owedLabel: String = "",
    val oweLabel: String = "",
    val recent: List<RecentBill> = emptyList(),
    val query: String = "",
    val filter: HomeFilter = HomeFilter.ALL,
    val groups: List<GroupRow> = emptyList(),
    val owingGroupId: String? = null,
    val isOwed: Boolean = false,
    /** All my groups, whatever the search and filter show. */
    val groupCount: Int = 0
) {
    /** Search and filters only help once the list no longer fits on the screen. */
    val manyGroups get() = groupCount > 4
}

class HomeViewModel(private val repository: GroupRepository, authRepository: AuthRepository) :
    ViewModel() {
    private val query = MutableStateFlow("")
    private val filter = MutableStateFlow(HomeFilter.ALL)

    val uiState: StateFlow<HomeUiState> =
        combine(
            // The profile only for the greeting: an edited name shows at once.
            // A group I'm deleting is gone from here at once; its status is on Activity.
            combine(repository.groups, repository.profile) { g, _ ->
                g.filter { it.deleting == null }
            },
            query,
            filter,
            authRepository.session,
            repository.syncState
        ) { g, q, f, s, sync ->
            buildState(g, q, f, s).copy(offlineBanner = offlineBanner(sync))
        }
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(5_000),
                initialValue = buildState(
                    repository.groups.value.filter { it.deleting == null },
                    query.value,
                    filter.value,
                    null
                )
            )

    fun onQueryChange(value: String) {
        query.value = value
    }

    fun onFilterChange(value: HomeFilter) {
        filter.value = value
    }

    /** Sends a group that failed to reach the server again. */
    fun retry(groupId: String) = repository.retry(groupId)

    private fun buildState(
        groups: List<Group>,
        q: String,
        f: HomeFilter,
        session: Session?
    ): HomeUiState {
        val fmt = repository::format
        val me = repository.me
        val balances = groups.associate { it.id to Ledger.balance(it, me) }
        val owed = balances.values.filter { it > 0 }.sum()
        val owe = -balances.values.filter { it < 0 }.sum()
        val net = owed - owe

        val recent = groups
            .flatMap { g -> g.messages.filterIsInstance<Message.Expense>().map { g to it } }
            // Newest first (FR-03): by the day it happened, then by when it was added.
            .sortedWith(
                compareByDescending<Pair<Group, Message.Expense>> { it.second.date }
                    .thenByDescending { it.second.timestamp }
            )
            .take(6)
            .map { (g, e) ->
                val mine = e.payer == me
                val paid = me in e.paid || me !in e.participants
                RecentBill(
                    groupId = g.id,
                    groupName = g.name,
                    title = e.title,
                    amount = fmt(e.total),
                    status = when {
                        mine -> "You paid"
                        paid -> "Settled"
                        else -> "You owe ${fmt(Ledger.share(e, me))}"
                    },
                    highlight = mine || !paid,
                    owe = !mine && !paid
                )
            }

        val needle = q.trim().lowercase()
        val rows = groups
            .sortedByDescending { it.updated }
            .filter {
                when (f) {
                    HomeFilter.ALL -> true
                    HomeFilter.CREATED -> it.createdBy == me
                    HomeFilter.JOINED -> it.createdBy != me
                }
            }
            .filter { needle.isEmpty() || it.name.lowercase().contains(needle) }
            .map { g ->
                val b = balances.getValue(g.id)
                GroupRow(
                    id = g.id,
                    name = g.name,
                    initials = g.initials,
                    photoUri = g.photoUri,
                    preview = preview(g),
                    whenLabel = g.whenLabel,
                    hasUnread = g.unread > 0,
                    balanceLabel = when {
                        abs(b) < 1 -> "Settled"
                        b > 0 -> "+${fmt(b)}"
                        else -> "You owe ${fmt(b)}"
                    },
                    balanceKind = when {
                        b >= 1 -> BalanceKind.OWED
                        b <= -1 -> BalanceKind.OWE
                        else -> BalanceKind.SETTLED
                    },
                    sync = g.sync
                )
            }

        return HomeUiState(
            userName = repository.profile.value.name.trim()
                .ifEmpty { session?.displayName.orEmpty() },
            userInitials = repository.profile.value.name.takeIf { it.isNotBlank() }
                ?.let(Ledger::initials)
                ?: session?.initials.orEmpty(),
            netLabel = fmt(net),
            netOwed = if (abs(net) < 1) 0 else net.compareTo(0.0),
            owedLabel = fmt(owed),
            oweLabel = fmt(owe),
            recent = recent,
            query = q,
            filter = f,
            groups = rows,
            owingGroupId = groups.firstOrNull { balances.getValue(it.id) <= -1 }?.id,
            isOwed = owed >= 1,
            groupCount = groups.size
        )
    }

    /** The latest transaction, else the latest line of history. */
    private fun preview(g: Group): String {
        val me = repository.me
        fun who(from: String) = if (from == me) "You" else repository.person(from).shortName
        val m = g.messages.lastOrNull { it is Message.Expense || it is Message.Payment }
            ?: g.messages.lastOrNull()
        return when (m) {
            is Message.Expense -> "${who(m.from)}: ${m.title} · ${repository.format(m.total)}"
            is Message.Payment -> "${who(m.from)} paid ${repository.format(m.amount)}"
            is Message.Change -> m.text
            is Message.Reminder -> "${who(m.from)} sent a reminder"
            is Message.Spin -> "${who(m.from)} wants to spin for ${m.title}"
            is Message.Text -> "${who(m.from)}: ${m.text}"
            is Message.System -> m.text
            null -> ""
        }
    }

    companion object {
        val Factory = viewModelFactory {
            initializer { HomeViewModel(groupRepository, authRepository) }
        }
    }
}

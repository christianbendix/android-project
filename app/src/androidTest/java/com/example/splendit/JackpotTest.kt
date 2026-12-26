package com.example.splendit

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import androidx.test.espresso.Espresso
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.example.splendit.data.InMemoryGroupRepository
import com.example.splendit.data.model.Message
import com.example.splendit.ui.editgroup.GROUP_JACKPOT_FIELD
import com.example.splendit.ui.editgroup.GROUP_JACKPOT_SWITCH
import com.example.splendit.ui.group.GROUP_INFO
import com.example.splendit.ui.group.JACKPOT_CARD
import com.example.splendit.ui.group.JACKPOT_READY
import com.example.splendit.ui.group.SPIN_DONE
import com.example.splendit.ui.group.WHEEL_OVERLAY
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * FR-07 jackpot: the admin turns it on with a max, a paid share fills it, and once everyone is
 * ready the draw plays by itself and the win is a bill. The in-memory repository stands in for
 * the server's pot and draw.
 */
@RunWith(AndroidJUnit4::class)
class JackpotTest {
    @get:Rule(order = 0)
    val auth = FakeAuthRule(FakeAuthRule.TEST_USER)

    @get:Rule(order = 1)
    val compose = createAndroidComposeRule<MainActivity>()

    private val repository
        get() = ApplicationProvider.getApplicationContext<SplenditApplication>()
            .container.groupRepository as InMemoryGroupRepository

    private fun waitFor(text: String) = compose.waitUntil(timeoutMillis = 5_000) {
        compose.onAllNodes(hasText(text, substring = true)).fetchSemanticsNodes().isNotEmpty()
    }

    private fun waitForTag(tag: String, timeoutMillis: Long = 5_000) =
        compose.waitUntil(timeoutMillis) {
            compose.onAllNodes(hasTestTag(tag)).fetchSemanticsNodes().isNotEmpty()
        }

    @Test
    fun theAdminTurnsItOn_aPaymentFillsIt_andWhenAllAreReadyTheDrawPlays() {
        compose.onAllNodes(hasScrollToNodeAction()).onFirst()
            .performScrollToNode(hasText("Kitchen K4"))
        compose.onNodeWithText("Kitchen K4").performSemanticsAction(SemanticsActions.OnClick)
        waitForTag(GROUP_INFO)
        check(compose.onAllNodes(hasTestTag(JACKPOT_CARD)).fetchSemanticsNodes().isEmpty())

        // I'm the admin of Kitchen K4: switch it on, with a 1 kr max.
        compose.onNodeWithTag(GROUP_INFO).performSemanticsAction(SemanticsActions.OnClick)
        waitForTag(GROUP_JACKPOT_SWITCH)
        compose.onNodeWithTag(GROUP_JACKPOT_SWITCH).performScrollTo().performClick()
        waitForTag(GROUP_JACKPOT_FIELD)
        compose.onNodeWithTag(GROUP_JACKPOT_FIELD).performScrollTo().performTextClearance()
        compose.onNodeWithTag(GROUP_JACKPOT_FIELD).performTextInput("1")
        Espresso.closeSoftKeyboard()
        compose.onNodeWithText("Save").performClick()
        waitForTag(JACKPOT_CARD)
        compose.onNodeWithText("0 kr of 1 kr").assertExists()

        // Someone pays a share: 10% of it fills the 1 kr pot.
        val bills = repository.group("g2")!!.messages.filterIsInstance<Message.Expense>()
        val (bill, debtor) = bills.firstNotNullOf { e ->
            e.participants.firstOrNull { it != e.payer && it !in e.paid }?.let { e to it }
        }
        repository.pay("g2", bill.id, debtor)
        waitFor("1 kr of 1 kr")
        waitForTag(JACKPOT_READY)

        compose.onNodeWithTag(JACKPOT_READY).performClick()
        waitFor("1 of 4 ready")
        listOf("oliver", "ida", "lucas").forEach { repository.readyAs("g2", it) }

        // Everyone is ready: the draw plays by itself, then the win is in the chat.
        waitForTag(WHEEL_OVERLAY)
        waitForTag(SPIN_DONE, timeoutMillis = 15_000)
        compose.onNodeWithTag(SPIN_DONE).performClick()
        waitFor("won the jackpot")
        waitFor("0 kr of 1 kr")
    }
}

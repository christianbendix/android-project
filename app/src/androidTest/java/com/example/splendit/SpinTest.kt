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
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import androidx.test.espresso.Espresso
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.example.splendit.data.InMemoryGroupRepository
import com.example.splendit.data.model.Message
import com.example.splendit.ui.group.AMOUNT_FIELD
import com.example.splendit.ui.group.SPIN_DONE
import com.example.splendit.ui.group.TITLE_FIELD
import com.example.splendit.ui.group.TRANSACTIONS
import com.example.splendit.ui.group.WATCH_SPIN
import com.example.splendit.ui.group.WHEEL_OVERLAY
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * FR-07: I ask to spin; nothing is drawn until everyone agrees; then the stored result plays by
 * itself, and can be watched again. The in-memory repository stands in for the server's draw.
 */
@RunWith(AndroidJUnit4::class)
class SpinTest {
    @get:Rule(order = 0)
    val auth = FakeAuthRule(FakeAuthRule.TEST_USER)

    @get:Rule(order = 1)
    val compose = createAndroidComposeRule<MainActivity>()

    private val repository
        get() = ApplicationProvider.getApplicationContext<SplenditApplication>()
            .container.groupRepository as InMemoryGroupRepository

    private fun waitFor(text: String) = compose.waitUntil(timeoutMillis = 5_000) {
        compose.onAllNodes(hasText(text)).fetchSemanticsNodes().isNotEmpty()
    }

    private fun waitForTag(tag: String, timeoutMillis: Long = 5_000) =
        compose.waitUntil(timeoutMillis) {
            compose.onAllNodes(hasTestTag(tag)).fetchSemanticsNodes().isNotEmpty()
        }

    private fun goneTag(tag: String) = compose.waitUntil(timeoutMillis = 5_000) {
        compose.onAllNodes(hasTestTag(tag)).fetchSemanticsNodes().isEmpty()
    }

    @Test
    fun aSpinWaitsForEveryone_thenThePlayedResultIsTheBill_andCanBeWatchedAgain() {
        compose.onAllNodes(hasScrollToNodeAction()).onFirst()
            .performScrollToNode(hasText("Kitchen K4"))
        compose.onNodeWithText("Kitchen K4").performSemanticsAction(SemanticsActions.OnClick)
        waitFor("Expense")
        compose.onNodeWithText("Expense").performClick()
        waitFor("New expense")
        compose.onNodeWithTag(TITLE_FIELD).performTextInput("Firewood")
        compose.onNodeWithTag(AMOUNT_FIELD).performTextInput("300")
        Espresso.closeSoftKeyboard()
        compose.onNodeWithText("Spin the wheel").performScrollTo().performClick()
        compose.onNodeWithText("Ask everyone to spin").performScrollTo().performClick()

        // A request, not a draw: no wheel yet, and it waits for the others.
        waitFor("You asked to spin for it")
        compose.onNodeWithTag(TRANSACTIONS).performScrollToNode(hasText("You asked to spin for it"))
        compose.onNodeWithText("Waiting for Oliver, Ida and Lucas", substring = true)
            .performScrollTo()
        check(compose.onAllNodes(hasTestTag(WHEEL_OVERLAY)).fetchSemanticsNodes().isEmpty())

        val spin = repository.group("g2")!!.messages.filterIsInstance<Message.Spin>().single()
        listOf("oliver", "ida", "lucas").forEach {
            repository.answerSpinAs("g2", spin.id, it, true)
        }

        // Everyone agreed: the result plays by itself, once.
        waitForTag(WHEEL_OVERLAY)
        waitForTag(SPIN_DONE, timeoutMillis = 15_000)
        compose.onNodeWithTag(SPIN_DONE).performClick()
        goneTag(WHEEL_OVERLAY)

        compose.onNodeWithTag(TRANSACTIONS).performScrollToNode(hasTestTag(WATCH_SPIN))
        compose.onNodeWithTag(WATCH_SPIN).performClick()
        waitForTag(WHEEL_OVERLAY)
        waitForTag(SPIN_DONE, timeoutMillis = 15_000)
    }
}

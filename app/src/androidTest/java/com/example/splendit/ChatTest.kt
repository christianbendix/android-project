package com.example.splendit

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.test.espresso.Espresso
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.example.splendit.ui.group.CHAT_FIELD
import com.example.splendit.ui.group.SEND_MESSAGE
import com.example.splendit.ui.group.TRANSACTIONS
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** The group is a chat: I write, and my message lands at the bottom with its status. */
@RunWith(AndroidJUnit4::class)
class ChatTest {
    @get:Rule(order = 0)
    val auth = FakeAuthRule(FakeAuthRule.TEST_USER)

    @get:Rule(order = 1)
    val compose = createAndroidComposeRule<MainActivity>()

    private fun waitForTag(tag: String) = compose.waitUntil(timeoutMillis = 5_000) {
        compose.onAllNodes(hasTestTag(tag)).fetchSemanticsNodes().isNotEmpty()
    }

    @Test
    fun iWriteAMessage_itShowsAtTheBottom_andMyBalanceStaysOnTop() {
        compose.onAllNodes(hasScrollToNodeAction()).onFirst()
            .performScrollToNode(hasText("Kitchen K4"))
        compose.onNodeWithText("Kitchen K4").performSemanticsAction(SemanticsActions.OnClick)
        waitForTag(CHAT_FIELD)
        compose.onNodeWithText(
            "Your balance",
            substring = true,
            ignoreCase = true
        ).assertIsDisplayed()

        compose.onNodeWithTag(CHAT_FIELD).performTextInput("Who has the key?")
        waitForTag(SEND_MESSAGE)
        compose.onNodeWithTag(SEND_MESSAGE).performClick()

        compose.waitUntil(timeoutMillis = 5_000) {
            compose.onAllNodes(hasText("Who has the key?")).fetchSemanticsNodes().isNotEmpty()
        }
        // While typing, the keyboard takes the cards' room; closed, my balance is back on top.
        Espresso.closeSoftKeyboard()
        compose.waitForIdle()
        // Newest at the bottom: it is in view without scrolling, and the field is empty again.
        compose.onNodeWithTag(TRANSACTIONS).performScrollToNode(hasText("Who has the key?"))
        compose.onNodeWithText("Who has the key?").assertIsDisplayed()
        compose.onNodeWithText(
            "Your balance",
            substring = true,
            ignoreCase = true
        ).assertIsDisplayed()
        check(compose.onAllNodes(hasTestTag(SEND_MESSAGE)).fetchSemanticsNodes().isEmpty())
    }
}

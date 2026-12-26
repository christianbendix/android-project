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
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.test.espresso.Espresso
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.example.splendit.ui.group.AMOUNT_FIELD
import com.example.splendit.ui.group.DELETE_CONFIRM
import com.example.splendit.ui.group.DELETE_EXPENSE
import com.example.splendit.ui.group.EDIT_EXPENSE
import com.example.splendit.ui.group.TITLE_FIELD
import com.example.splendit.ui.group.TRANSACTIONS
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** FR-05: I change one of my bills, then delete it. */
@RunWith(AndroidJUnit4::class)
class ExpenseEditTest {
    @get:Rule(order = 0)
    val auth = FakeAuthRule(FakeAuthRule.TEST_USER)

    @get:Rule(order = 1)
    val compose = createAndroidComposeRule<MainActivity>()

    private fun waitFor(text: String) = compose.waitUntil(timeoutMillis = 5_000) {
        compose.onAllNodes(hasText(text)).fetchSemanticsNodes().isNotEmpty()
    }

    private fun waitForTag(tag: String) = compose.waitUntil(timeoutMillis = 5_000) {
        compose.onAllNodes(hasTestTag(tag)).fetchSemanticsNodes().isNotEmpty()
    }

    private fun gone(text: String) = compose.waitUntil(timeoutMillis = 5_000) {
        compose.onAllNodes(hasText(text)).fetchSemanticsNodes().isEmpty()
    }

    private fun postPizza() {
        compose.onAllNodes(hasScrollToNodeAction()).onFirst()
            .performScrollToNode(hasText("Kitchen K4"))
        compose.onNodeWithText("Kitchen K4").performSemanticsAction(SemanticsActions.OnClick)
        waitFor("Expense")
        compose.onNodeWithText("Expense").performClick()
        waitFor("New expense")
        compose.onNodeWithTag(TITLE_FIELD).performTextInput("Pizza")
        compose.onNodeWithTag(AMOUNT_FIELD).performTextInput("300")
        Espresso.closeSoftKeyboard()
        compose.onNodeWithText("Already paid — split it").performScrollTo().performClick()
        compose.onNodeWithText("Send requests").performScrollTo().performClick()
        waitFor("Confirm & send requests")
        compose.onNodeWithText("Confirm & send requests").performClick()
        waitFor("Pizza")
    }

    @Test
    fun iChangeMyBill_thenDeleteIt() {
        postPizza()
        compose.onNodeWithTag(TRANSACTIONS).performScrollToNode(hasTestTag(EDIT_EXPENSE))
        compose.onNodeWithTag(EDIT_EXPENSE).performClick()
        waitFor("Edit expense")

        compose.onNodeWithTag(TITLE_FIELD).performTextReplacement("Pizza and cola")
        compose.onNodeWithTag(AMOUNT_FIELD).performTextReplacement("360")
        Espresso.closeSoftKeyboard()
        compose.onNodeWithText("Save changes").performScrollTo().performClick()

        waitFor("Pizza and cola")
        compose.onNodeWithTag(TRANSACTIONS).performScrollToNode(hasText("Pizza and cola"))
        compose.onNodeWithText("Pizza and cola").assertIsDisplayed()
        compose.onNodeWithText("360 kr").assertIsDisplayed()

        compose.onNodeWithTag(TRANSACTIONS).performScrollToNode(hasTestTag(EDIT_EXPENSE))
        compose.onNodeWithTag(EDIT_EXPENSE).performClick()
        waitFor("Edit expense")
        Espresso.closeSoftKeyboard()
        compose.onNodeWithTag(DELETE_EXPENSE).performScrollTo().performClick()
        waitForTag(DELETE_CONFIRM)
        compose.onNodeWithTag(DELETE_CONFIRM).performClick()

        gone("Pizza and cola")
    }
}

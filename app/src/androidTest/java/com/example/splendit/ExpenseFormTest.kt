package com.example.splendit

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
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
import com.example.splendit.ui.group.DATE_FIELD
import com.example.splendit.ui.group.DATE_OK
import com.example.splendit.ui.group.TITLE_FIELD
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** FR-03: the expense form's date (today unless changed) and its amount rule. */
@RunWith(AndroidJUnit4::class)
class ExpenseFormTest {
    @get:Rule(order = 0)
    val auth = FakeAuthRule(FakeAuthRule.TEST_USER)

    @get:Rule(order = 1)
    val compose = createAndroidComposeRule<MainActivity>()

    private fun waitFor(text: String) = compose.waitUntil(timeoutMillis = 5_000) {
        compose.onAllNodes(hasText(text)).fetchSemanticsNodes().isNotEmpty()
    }

    private fun openExpenseForm() {
        compose.onAllNodes(hasScrollToNodeAction()).onFirst()
            .performScrollToNode(hasText("Kitchen K4"))
        compose.onNodeWithText("Kitchen K4").performSemanticsAction(SemanticsActions.OnClick)
        waitFor("Expense")
        compose.onNodeWithText("Expense").performClick()
        waitFor("New expense")
    }

    @Test
    fun theDateStartsAsToday_andOpensAPicker() {
        openExpenseForm()
        Espresso.closeSoftKeyboard()

        compose.onNodeWithTag(DATE_FIELD).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Today").assertIsDisplayed()
        compose.onNodeWithTag(DATE_FIELD).performClick()
        // By tag: "OK" is also Oliver Krogh's initials, on the sheet behind the dialog.
        compose.waitUntil(5_000) {
            compose.onAllNodes(hasTestTag(DATE_OK)).fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithTag(DATE_OK).performClick()

        compose.onNodeWithText("Today").assertIsDisplayed()
    }

    @Test
    fun aZeroAmountCantBeAdded() {
        openExpenseForm()
        compose.onNodeWithTag(TITLE_FIELD).performTextInput("Pizza")
        compose.onNodeWithTag(AMOUNT_FIELD).performTextInput("0")
        Espresso.closeSoftKeyboard()
        compose.onNodeWithText("Already paid — split it").performScrollTo().performClick()

        compose.onNodeWithText("Send requests").performScrollTo().assertIsNotEnabled()
        compose.onNodeWithTag(AMOUNT_FIELD).performTextReplacement("120")
        Espresso.closeSoftKeyboard()
        compose.onNodeWithText("Send requests").performScrollTo().assertIsEnabled()
    }
}

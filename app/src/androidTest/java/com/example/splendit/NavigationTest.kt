package com.example.splendit

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.text.TextLayoutResult
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.example.splendit.ui.group.BALANCE_CARD
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class NavigationTest {
    @get:Rule(order = 0)
    val auth = FakeAuthRule(FakeAuthRule.TEST_USER)

    @get:Rule(order = 1)
    val compose = createAndroidComposeRule<MainActivity>()

    /**
     * CI's emulator has a small screen, so items low in a screen's list start off-screen. Scroll
     * the outermost list (the first scrollable in the tree) to the item first.
     */
    private fun scrollTo(text: String) {
        compose.onAllNodes(hasScrollToNodeAction()).onFirst().performScrollToNode(hasText(text))
    }

    @Test
    fun homeListsGroups_andAGroupOpensOnMyBalanceAndItsTransactions() {
        scrollTo("Roskilde 2026")
        compose.onNodeWithText("Roskilde 2026").assertIsDisplayed().performClick()
        compose.waitUntil(5_000) {
            compose.onAllNodesWithTag(BALANCE_CARD).fetchSemanticsNodes().isNotEmpty()
        }

        // FR-04-B: my balance first, then the transactions, newest first.
        compose.onNodeWithTag(BALANCE_CARD).assertIsDisplayed()
        compose.onNodeWithText("−210 kr").assertIsDisplayed()
        compose.onNodeWithText("You owe Mads 210 kr").assertIsDisplayed()
        val settlement = compose.onNodeWithText("Sofie paid Mads").fetchSemanticsNode()
        val bill = compose.onNodeWithText("Groceries — Netto").fetchSemanticsNode()
        assertTrue(
            "Sofie's payment came after the bill, so it is listed above it",
            settlement.positionInRoot.y < bill.positionInRoot.y
        )
    }

    @Test
    fun payButtonShowsItsWholeLabel() {
        scrollTo("Roskilde 2026")
        compose.onNodeWithText("Roskilde 2026").performClick()
        scrollTo("Pay 210 kr")
        val layouts = mutableListOf<TextLayoutResult>()
        compose.onNodeWithText("Pay 210 kr", useUnmergedTree = true)
            .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
        val layout = layouts.single()
        assertFalse("The label is cut off", layout.didOverflowHeight)
        assertEquals("The label wraps", 1, layout.lineCount)
    }

    @Test
    fun bottomBarSwitchesToProfile() {
        compose.onNodeWithText("Profile").performClick()
        compose.onNodeWithText("Test User").assertIsDisplayed()
        compose.onNodeWithText("test@example.com").assertIsDisplayed()
    }

    @Test
    fun logOutFromProfileReturnsToLogin() {
        compose.onNodeWithText("Profile").performClick()
        scrollTo("Log out")
        // Edge-to-edge (forced from API 35) draws the list under the bottom bar, and scrolling
        // to a node stops once it is inside the list, so "Log out" can still sit behind the bar.
        // Swipe to the end like a user would; the list's bottom padding then lifts it clear.
        compose.onAllNodes(hasScrollToNodeAction()).onFirst().performTouchInput { swipeUp() }
        compose.onNodeWithText("Log out").performClick()
        compose.onNodeWithText("Welcome back. Log in to see your groups.").assertIsDisplayed()
    }
}

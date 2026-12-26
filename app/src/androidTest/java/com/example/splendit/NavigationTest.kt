package com.example.splendit

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isSelected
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
import com.example.splendit.ui.activity.ACTIVITY_LIST
import com.example.splendit.ui.addexpense.GROUP_PICKER
import com.example.splendit.ui.group.BALANCE_CARD
import com.example.splendit.ui.navigation.Routes
import com.example.splendit.ui.navigation.tabTag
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
        // Not a touch: on CI's small screen the row can end up under the bottom bar.
        compose.onNodeWithText("Roskilde 2026").assertIsDisplayed()
            .performSemanticsAction(SemanticsActions.OnClick)
        compose.waitUntil(5_000) {
            compose.onAllNodesWithTag(BALANCE_CARD).fetchSemanticsNodes().isNotEmpty()
        }

        // My balance on top, then the group as a chat: newest at the bottom.
        compose.onNodeWithTag(BALANCE_CARD).assertIsDisplayed()
        compose.onNodeWithText("−210 kr").assertIsDisplayed()
        compose.onNodeWithText("You owe Mads 210 kr").assertIsDisplayed()
        val settlement = compose.onNodeWithText("Sofie paid Mads").fetchSemanticsNode()
        val bill = compose.onNodeWithText("Groceries — Netto").fetchSemanticsNode()
        assertTrue(
            "Sofie's payment came after the bill, so it is below it, as in a chat",
            settlement.positionInRoot.y > bill.positionInRoot.y
        )
    }

    @Test
    fun payButtonShowsItsWholeLabel() {
        scrollTo("Roskilde 2026")
        compose.onNodeWithText("Roskilde 2026").performSemanticsAction(SemanticsActions.OnClick)
        compose.waitUntil(5_000) {
            compose.onAllNodesWithTag(BALANCE_CARD).fetchSemanticsNodes().isNotEmpty()
        }
        scrollTo("Pay 210 kr")
        val layouts = mutableListOf<TextLayoutResult>()
        compose.onNodeWithText("Pay 210 kr", useUnmergedTree = true)
            .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
        val layout = layouts.single()
        assertFalse("The label is cut off", layout.didOverflowHeight)
        assertEquals("The label wraps", 1, layout.lineCount)
    }

    private fun waitForTag(tag: String) = compose.waitUntil(timeoutMillis = 5_000) {
        compose.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()
    }

    @Test
    fun theBottomBarIsOnEveryTopLevelScreen_withTheActiveTabMarked() {
        for (route in Routes.TABS) {
            compose.onNodeWithTag(tabTag(route)).performSemanticsAction(SemanticsActions.OnClick)
            compose.waitUntil(5_000) {
                compose.onAllNodes(hasTestTag(tabTag(route)) and isSelected())
                    .fetchSemanticsNodes().isNotEmpty()
            }
            Routes.TABS.forEach { other ->
                val tab = compose.onNodeWithTag(tabTag(other)).assertIsDisplayed()
                if (other == route) tab.assertIsSelected() else tab.assertIsNotSelected()
            }
        }
    }

    @Test
    fun activity_listsWhatHappenedInMyGroups_andOpensTheGroup() {
        compose.onNodeWithTag(
            tabTag(Routes.ACTIVITY)
        ).performSemanticsAction(SemanticsActions.OnClick)
        waitForTag(ACTIVITY_LIST)

        val newest = "Sofie paid Mads 210 kr"
        compose.onNodeWithTag(ACTIVITY_LIST).performScrollToNode(hasText(newest))
        compose.onNodeWithText(newest).assertIsDisplayed().performClick()

        waitForTag(BALANCE_CARD)
        compose.onNodeWithText("Roskilde 2026").assertIsDisplayed()
    }

    @Test
    fun addExpense_picksAGroup_thenOpensTheForm() {
        compose.onNodeWithTag(tabTag(Routes.ADD_EXPENSE))
            .performSemanticsAction(SemanticsActions.OnClick)
        waitForTag(GROUP_PICKER)

        compose.onNodeWithTag(GROUP_PICKER).performScrollToNode(hasText("Kitchen K4"))
        compose.onNodeWithText("Kitchen K4").performSemanticsAction(SemanticsActions.OnClick)

        compose.waitUntil(5_000) {
            compose.onAllNodes(hasText("New expense")).fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithText("New expense").assertIsDisplayed()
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

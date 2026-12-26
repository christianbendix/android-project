package com.example.splendit

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextReplacement
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.example.splendit.ui.editgroup.GROUP_NAME_FIELD
import com.example.splendit.ui.editgroup.removeTag
import com.example.splendit.ui.group.BALANCES_SHEET
import com.example.splendit.ui.group.GROUP_INFO
import com.example.splendit.ui.profile.EDIT_NAME_FIELD
import com.example.splendit.ui.profile.EDIT_PHONE_FIELD
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Group info and editing, everyone's balance with reminders, and editing the profile. */
@RunWith(AndroidJUnit4::class)
class GroupEditingTest {
    @get:Rule(order = 0)
    val auth = FakeAuthRule(FakeAuthRule.TEST_USER)

    @get:Rule(order = 1)
    val compose = createAndroidComposeRule<MainActivity>()

    private fun waitFor(text: String) = compose.waitUntil(timeoutMillis = 5_000) {
        compose.onAllNodes(hasText(text)).fetchSemanticsNodes().isNotEmpty()
    }

    private fun openGroup(name: String) {
        compose.onAllNodes(hasScrollToNodeAction()).onFirst().performScrollToNode(hasText(name))
        // Opening the group isn't under test; the first tap after start was once lost on CI.
        compose.onNodeWithText(name).performSemanticsAction(SemanticsActions.OnClick)
        waitFor("Expense")
    }

    @Test
    fun aMemberSeesTheGroupButOnlyTheAdminCanChangeIt() {
        openGroup("Roskilde 2026")

        compose.onNodeWithTag(GROUP_INFO).performClick()
        waitFor("Group info")

        // Below the members: on a small screen that row isn't laid out until the list scrolls.
        val onlyAdmin = "Only Mads Holm, the admin, can change the group."
        compose.onAllNodes(hasScrollToNodeAction()).onFirst()
            .performScrollToNode(hasText(onlyAdmin))
        compose.onNodeWithText(onlyAdmin).assertIsDisplayed()
        compose.onNodeWithText("Save").assertDoesNotExist()
    }

    @Test
    fun theAdminRenamesTheGroup_andTheGroupShowsTheNewName() {
        openGroup("Kitchen K4")

        compose.onNodeWithTag(GROUP_INFO).performClick()
        waitFor("Edit group")
        compose.onNodeWithTag(GROUP_NAME_FIELD).performTextReplacement("Kitchen K5")
        compose.onNodeWithText("Save").performClick()

        waitFor("Kitchen K5")
        compose.onNodeWithText("Kitchen K5").assertIsDisplayed()
    }

    @Test
    fun someoneWhoOwesMoney_cantBeRemoved_andTheRowSaysWhy() {
        openGroup("Kitchen K4")
        compose.onNodeWithTag(GROUP_INFO).performClick()
        waitFor("Edit group")

        // FR-02-C: Ida and Lucas owe me 80 kr each; Oliver has paid his share.
        val reason = "Owes 80 kr · settle up before removing"
        compose.onAllNodes(hasScrollToNodeAction()).onFirst()
            .performScrollToNode(hasTestTag(removeTag("lucas")))
        compose.onAllNodesWithText(reason).assertCountEquals(2)
        compose.onNodeWithTag(removeTag("ida")).assertIsNotEnabled()
        compose.onNodeWithTag(removeTag("lucas")).assertIsNotEnabled()
        compose.onNodeWithTag(removeTag("oliver")).assertIsEnabled()
    }

    @Test
    fun balancesListWhoOwesMe_andRemindTellsThem() {
        openGroup("Kitchen K4")

        compose.onNodeWithText("You're owed 160 kr in this group").performClick()
        compose.onNodeWithTag(BALANCES_SHEET).performScrollToNode(hasText("Ida owes you 80 kr"))
        compose.onNodeWithText("Ida owes you 80 kr").assertIsDisplayed()
        compose.onAllNodes(hasText("Remind") and hasClickAction()).onFirst().performClick()

        // FR-05-B: the next one is allowed in 24 hours, so tomorrow at this time.
        compose.waitUntil(timeoutMillis = 5_000) {
            compose.onAllNodes(hasText("Remind tomorrow", substring = true))
                .fetchSemanticsNodes().isNotEmpty()
        }
    }

    @Test
    fun editingTheProfileShowsTheNewName() {
        compose.onNodeWithText("Profile").performClick()
        waitFor("Edit profile")

        compose.onNodeWithText("Edit profile").performClick()
        compose.onNodeWithTag(EDIT_NAME_FIELD).performTextReplacement("Test Person")
        compose.onNodeWithTag(EDIT_PHONE_FIELD).performTextReplacement("12 34 56 78")
        compose.onNodeWithText("Save").performClick()

        waitFor("Test Person")
        compose.onNodeWithText("+4512345678").assertIsDisplayed()
    }

    @Test
    fun aGroupNameOver40Characters_isRefusedWithAReason() {
        openGroup("Kitchen K4")

        compose.onNodeWithTag(GROUP_INFO).performClick()
        waitFor("Edit group")
        compose.onNodeWithTag(GROUP_NAME_FIELD).performTextReplacement("K".repeat(41))

        compose.onNodeWithText("A group name can be at most 40 characters").assertIsDisplayed()
        compose.onNodeWithText("41/40").assertIsDisplayed()
        compose.onNodeWithText("Save").assertIsNotEnabled()
    }
}

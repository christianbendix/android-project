package com.example.splendit

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsMatcher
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
import com.example.splendit.ui.create.CREATE_JACKPOT_FIELD
import com.example.splendit.ui.create.CREATE_JACKPOT_SWITCH
import com.example.splendit.ui.create.CREATE_NAME_FIELD
import com.example.splendit.ui.editgroup.GROUP_DELETE
import com.example.splendit.ui.editgroup.GROUP_DELETE_CONFIRM
import com.example.splendit.ui.editgroup.GROUP_JACKPOT_SWITCH
import com.example.splendit.ui.group.GROUP_INFO
import com.example.splendit.ui.group.JACKPOT_CARD
import com.example.splendit.ui.home.CREATE_GROUP_BUTTON
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** A group with a jackpot from the start, and the admin deleting a settled group. */
@RunWith(AndroidJUnit4::class)
class GroupLifecycleTest {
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

    private fun waitForTag(tag: String) = compose.waitUntil(timeoutMillis = 5_000) {
        compose.onAllNodes(hasTestTag(tag)).fetchSemanticsNodes().isNotEmpty()
    }

    /** Scrolls the screen's list until [matcher] is composed: list items below it aren't. */
    private fun scrollTo(matcher: SemanticsMatcher) =
        compose.onAllNodes(hasScrollToNodeAction()).onFirst().performScrollToNode(matcher)

    @Test
    fun aNewGroupCanStartWithAJackpot() {
        // On a small screen the + next to "Your groups" starts below the fold.
        scrollTo(hasTestTag(CREATE_GROUP_BUTTON))
        compose.onNodeWithTag(CREATE_GROUP_BUTTON).performSemanticsAction(SemanticsActions.OnClick)
        waitForTag(CREATE_NAME_FIELD)
        compose.onNodeWithTag(CREATE_NAME_FIELD).performTextInput("Padel pot")
        // The keyboard would take the tap meant for the switch.
        Espresso.closeSoftKeyboard()
        compose.onNodeWithTag(CREATE_JACKPOT_SWITCH).performScrollTo().performClick()
        waitForTag(CREATE_JACKPOT_FIELD)
        compose.onNodeWithTag(CREATE_JACKPOT_FIELD).performScrollTo().performTextClearance()
        compose.onNodeWithTag(CREATE_JACKPOT_FIELD).performTextInput("50")
        Espresso.closeSoftKeyboard()
        compose.onNodeWithText("Oliver Krogh").performScrollTo().performClick()
        compose.onNodeWithText("Create group").performClick()

        waitForTag(JACKPOT_CARD)
        compose.onNodeWithText("0 kr of 50 kr").assertExists()
    }

    @Test
    fun theAdminDeletesASettledGroup_andItIsGoneFromHome() {
        compose.runOnIdle { repository.createGroup("Old trip", "", null, listOf("oliver")) }
        compose.onAllNodes(hasScrollToNodeAction()).onFirst()
            .performScrollToNode(hasText("Old trip"))
        compose.onNodeWithText("Old trip").performSemanticsAction(SemanticsActions.OnClick)
        waitForTag(GROUP_INFO)
        compose.onNodeWithTag(GROUP_INFO).performSemanticsAction(SemanticsActions.OnClick)
        waitForTag(GROUP_JACKPOT_SWITCH)
        scrollTo(hasTestTag(GROUP_DELETE))
        compose.onNodeWithTag(GROUP_DELETE).performClick()
        waitForTag(GROUP_DELETE_CONFIRM)
        compose.onNodeWithTag(GROUP_DELETE_CONFIRM).performClick()

        waitFor("Your groups")
        compose.waitForIdle()
        check(compose.onAllNodes(hasText("Old trip")).fetchSemanticsNodes().isEmpty())
        check(repository.group("g2") != null)
    }

    @Test
    fun aGroupWhereSomeoneOwes_saysWhyItCantBeDeleted() {
        compose.onAllNodes(hasScrollToNodeAction()).onFirst()
            .performScrollToNode(hasText("Kitchen K4"))
        compose.onNodeWithText("Kitchen K4").performSemanticsAction(SemanticsActions.OnClick)
        waitForTag(GROUP_INFO)
        compose.onNodeWithTag(GROUP_INFO).performSemanticsAction(SemanticsActions.OnClick)
        waitForTag(GROUP_JACKPOT_SWITCH)
        scrollTo(hasText("Everyone must be settled up", substring = true))
        compose.onNodeWithText("Everyone must be settled up", substring = true).assertExists()
        compose.onNodeWithTag(GROUP_DELETE).performClick()
        check(compose.onAllNodes(hasTestTag(GROUP_DELETE_CONFIRM)).fetchSemanticsNodes().isEmpty())
    }
}

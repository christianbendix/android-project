package com.example.splendit.reliability

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasScrollToNodeAction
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
import androidx.test.espresso.Espresso
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.example.splendit.FakeAuthRule
import com.example.splendit.MainActivity
import com.example.splendit.data.local.OutboxStatus
import com.example.splendit.data.model.SyncStatus
import com.example.splendit.ui.group.AMOUNT_FIELD
import com.example.splendit.ui.group.TITLE_FIELD
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * T1: offline, the user adds "Groceries, 840 kr". Expected: Pending within 1 s and the app
 * stays usable. Covers NFR-02b and NFR-03a.
 *
 * Runs the real app on the real offline stack (Room, outbox, WorkManager); only the server is
 * scripted, and it is unreachable for the whole test.
 */
@RunWith(AndroidJUnit4::class)
class T1OfflineExpenseTest {
    @get:Rule(order = 0)
    val auth = FakeAuthRule(FakeAuthRule.TEST_USER)

    @get:Rule(order = 1)
    val rig = ReliabilityRig(auth.repository.session, offlineApp = true)

    @get:Rule(order = 2)
    val compose = createAndroidComposeRule<MainActivity>()

    private fun scrollTo(text: String) {
        compose.onAllNodes(hasScrollToNodeAction()).onFirst().performScrollToNode(hasText(text))
    }

    @Test
    fun addingAnExpenseOffline_showsPendingWithinOneSecond_andTheAppStaysUsable() {
        // Previously loaded data is readable, under the offline banner.
        compose.onNodeWithText("Offline · last synced", substring = true).assertIsDisplayed()
        scrollTo("Roskilde 2026")
        // Opening the group isn't what T1 measures. On CI (API 34) the tap on this row, the
        // first one after the activity starts, was once lost, so use the row's click action.
        compose.onNodeWithText("Roskilde 2026").performSemanticsAction(SemanticsActions.OnClick)
        compose.waitUntil(timeoutMillis = 5_000) {
            compose.onAllNodes(hasText("Expense")).fetchSemanticsNodes().isNotEmpty()
        }

        compose.onNodeWithText("Expense").performClick()
        compose.onNodeWithTag(AMOUNT_FIELD).performTextInput("840")
        compose.onNodeWithTag(TITLE_FIELD).performTextInput("Groceries")
        Espresso.closeSoftKeyboard()
        compose.onNodeWithText("Already paid — split it").performScrollTo().performClick()
        compose.onNodeWithText("Send requests").performScrollTo().performClick()

        val posted = System.nanoTime()
        compose.onNodeWithText("Confirm & send requests").performClick()
        compose.waitUntil(timeoutMillis = 5_000) {
            compose.onAllNodes(hasText("Pending")).fetchSemanticsNodes().isNotEmpty()
        }
        val pendingMs = (System.nanoTime() - posted) / 1_000_000
        Timings.report("T1", "post -> Pending chip on screen", pendingMs, limitMillis = 1_000)

        compose.onNodeWithText("Your friends can't see this yet").assertIsDisplayed()

        assertEquals(SyncStatus.PENDING, rig.statusOf("Groceries"))
        val queued = runBlocking { rig.db.outbox().observe(ReliabilityRig.ME).first() }.single()
        assertEquals(OutboxStatus.PENDING, queued.status)
        assertTrue("nothing reached the server", rig.remote.records.isEmpty())

        // Still usable: back to Home, which shows the group and the banner straight away.
        val back = System.nanoTime()
        Espresso.pressBack()
        compose.waitUntil(timeoutMillis = 5_000) {
            compose.onAllNodes(hasText("Your groups")).fetchSemanticsNodes().isNotEmpty()
        }
        val homeMs = (System.nanoTime() - back) / 1_000_000
        Timings.report("T1", "back -> Home shown while the write waits", homeMs, 1_000)
        // Home keeps its scroll position, so on a small screen the banner is above the fold.
        compose.onAllNodes(hasScrollToNodeAction()).onFirst()
            .performScrollToNode(hasText("Offline · last synced", substring = true))
        compose.onNodeWithText("Offline · last synced", substring = true).assertIsDisplayed()
    }
}

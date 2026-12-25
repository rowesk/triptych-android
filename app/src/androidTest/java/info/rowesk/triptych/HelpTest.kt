package info.rowesk.triptych

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class HelpTest {
    @get:Rule val ui = createAndroidComposeRule<MainActivity>()

    @Test fun helpShowsOnlyTheStatusCodeAndReturnsToTheSource() {
        val trip = ui.activity.trip
        ui.waitUntil(15000) { trip.progress.isEmpty() }
        val privateText = "content://fixture/private-photo"
        ui.runOnIdle {
            trip.go(Step.SOURCE)
            trip.error = privateText
        }
        ui.onNodeWithText("Help and privacy").performScrollTo().performClick()
        ui.onNodeWithText("TRIP-SOURCE", substring = true).performScrollTo().assertIsDisplayed()
        ui.onNodeWithText(privateText, substring = true).assertDoesNotExist()
        ui.onNodeWithText("Copy status code").assertHasClickAction()
        ui.onNodeWithText("Back").performClick()
        ui.runOnIdle { assertEquals(Step.SOURCE, trip.page) }
    }
}

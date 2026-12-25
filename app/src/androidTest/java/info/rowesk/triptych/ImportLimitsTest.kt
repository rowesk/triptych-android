package info.rowesk.triptych

import android.net.Uri
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class ImportLimitsTest {
    @get:Rule val ui = createAndroidComposeRule<MainActivity>()

    @Test fun largePickerCallbacksWarnBeforeOpeningAndKeepPreviousChoices() {
        val trip = ui.activity.trip
        ui.waitUntil(10_000) { trip.progress.isEmpty() }
        val uris = List(5_001) { Uri.parse("content://triptych.test/limits/$it") }
        val first = Photo(uris.first().toString(), 0)
        val draft = ImportState().apply {
            direct = listOf(first)
            sources = direct
        }
        // Exercise the real picker callback and dialog. No synthetic URI should
        // reach a provider, and this fixture never writes a selection to disk.
        ui.runOnIdle {
            trip.go(Step.SOURCE)
            trip.imports = draft
            trip.excluded = setOf(first.uri)
            trip.transport = { _, _ -> error("A local scan cannot start a review") }
        }
        for (count in listOf(501, 5000)) {
            ui.runOnIdle { trip.pick(uris.take(count) + uris.take(100)) }
            ui.waitUntil(10_000) { trip.progress.isEmpty() }
            assertEquals(count, draft.pendingCount)
            val photos = ui.activity.resources.getQuantityString(R.plurals.find_photos, count, count)
            ui.onNodeWithText(ui.activity.getString(R.string.find_many, photos)).assertIsDisplayed()
            ui.onNodeWithText(ui.activity.getString(R.string.find_fewer)).performClick()
            ui.runOnIdle {
                assertEquals(0, draft.pendingCount)
                assertNull(draft.pending)
                assertEquals(listOf(first), draft.sources)
                assertEquals(setOf(first.uri), trip.excluded)
                assertEquals(Step.SOURCE, trip.page)
            }
        }
        ui.runOnIdle { trip.pick(uris) }
        ui.waitUntil(10_000) { trip.progress.isEmpty() }
        ui.runOnIdle {
            assertTrue(trip.error, trip.error.contains("5001") && trip.error.contains("5000"))
            assertEquals(0, draft.pendingCount)
            assertNull(draft.pending)
            assertEquals(listOf(first), draft.sources)
            assertEquals(setOf(first.uri), trip.excluded)
            assertEquals(Step.SOURCE, trip.page)
        }
    }
}

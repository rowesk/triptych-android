package info.rowesk.triptych

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import androidx.compose.ui.graphics.toPixelMap
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import org.junit.Assert.*
import org.junit.Rule
import org.junit.After
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Test
import java.io.ByteArrayOutputStream

class ApprovalTest {
    @get:Rule val ui = createAndroidComposeRule<MainActivity>()

    @After fun clean() {
        ui.runOnIdle { ui.activity.trip.clearProject() }
    }

    private fun Trip.installPreviews(list: List<Preview>, full: Boolean = false) {
        val readings = list.mapIndexed { index, preview ->
            Candidate(preview.photo, index.toLong(), 120, 10.0, "test-$index")
        }
        val selected = imports.selectForPreviews(readings, emptySet())
        imports.update(list.map { it.photo }, emptyList(), readings, selected, full)
        previews = if (full) list else list.filter { it.photo.uri in imports.shortlist }
        go(Step.APPROVE)
    }

    private fun panorama(): ByteArray {
        val wide = Bitmap.createBitmap(512, 64, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(wide)
        canvas.drawColor(Color.WHITE)
        canvas.drawRect(0f, 0f, 64f, 64f, Paint().apply { color = Color.RED })
        canvas.drawRect(448f, 0f, 512f, 64f, Paint().apply { color = Color.BLUE })
        val jpeg = ByteArrayOutputStream().also { wide.compress(Bitmap.CompressFormat.JPEG, 95, it) }
        wide.recycle()
        return jpeg.toByteArray()
    }

    @Test fun panoramaShowsBothEndsWithoutApprovingOrExcludingOnTap() {
        val source = Photo("content://triptych.test/panorama", 0)
        val preview = Preview(source, panorama(), 512, 64)
        val trip = ui.activity.trip
        ui.runOnIdle {
            trip.transport = { _, _ -> error("Inspection must stay local") }
            trip.installPreviews(listOf(preview))
        }
        ui.onNodeWithContentDescription("Inspect preview 1").performClick()
        ui.waitUntil(5000) { preview.digest in trip.imports.inspected }
        val pixels = ui.onNodeWithContentDescription("Complete photo preview").captureToImage().toPixelMap()
        val left = pixels[pixels.width / 16, pixels.height / 2]
        val right = pixels[pixels.width * 15 / 16, pixels.height / 2]
        assertTrue("Left edge missing", left.red > .8f && left.blue < .2f)
        assertTrue("Right edge missing", right.blue > .8f && right.red < .2f)
        ui.onNodeWithText("Pin to album").assertIsDisplayed()
        ui.onNodeWithContentDescription("Complete photo preview").performClick()
        ui.waitUntil(5000) { ui.onAllNodesWithText("Fit").fetchSemanticsNodes().isNotEmpty() }
        ui.onNodeWithText("Preview on this phone", substring = true).assertExists()
        ui.onNodeWithContentDescription("Zoom in").performClick()
        ui.onNodeWithText("1.5×").assertExists()
        ui.onNodeWithContentDescription("Fit whole photo").performClick()
        ui.onNodeWithContentDescription("Close").performClick()
        ui.onNodeWithText("Close").performClick()
        ui.onNodeWithContentDescription("Preview 1").assertIsOn()
        ui.runOnIdle {
            assertEquals(listOf(preview), trip.selected)
            assertFalse(trip.hasKey)
        }
    }

    @Test fun fullAlbumStaysOffline() {
        val jpeg = panorama()
        val previews = List(201) { Preview(Photo("content://triptych.test/full/$it", 0), jpeg, 512, 64) }
        val trip = ui.activity.trip
        var sends = 0
        ui.runOnIdle {
            trip.transport = { _, _ -> sends++; error("Consent cannot start a review") }
            trip.acceptKey("sk-" + "fixture".repeat(4))
            trip.installPreviews(previews, full = true)
        }
        ui.onNodeWithText("Check cost and send").assertDoesNotExist()
        ui.onNodeWithText("Suggest 20 photos").assertIsEnabled()
        assertEquals(0, sends)
    }

    @Test fun optionalReviewNeedsConsentAndKeepsLocalAction() {
        org.junit.Assume.assumeTrue(BuildConfig.CLOUD_AVAILABLE)
        val trip = ui.activity.trip
        val source = Photo("content://triptych.test/session",0)
        val preview = Preview(source,panorama(),512,64)
        var sends = 0
        ui.runOnIdle {
            trip.transport = { _, _ -> sends++; error("Unexpected send") }
            trip.installPreviews(listOf(preview))
        }
        ui.onNodeWithText("Use this photo").assertIsEnabled()
        ui.onNodeWithText("More options").performScrollTo().performClick()
        ui.onNodeWithText("AI settings").performScrollTo().performClick()
        ui.onNodeWithText(Provider.SONNET.title).performScrollTo().performClick()
        ui.onNodeWithText(Provider.SONNET.title).assertIsSelected()
        val entry = ui.onNode(hasSetTextAction()).performScrollTo()
        entry.performClick()
        entry.performTextReplacement("sk-ant-" + "fixture".repeat(4))
        entry.performImeAction()
        // A tap during the IME's exit can hit the moving form instead of Submit.
        ui.waitUntil(5000) {
            ui.runOnUiThread {
                ViewCompat.getRootWindowInsets(ui.activity.window.decorView)
                    ?.isVisible(WindowInsetsCompat.Type.ime()) == false
            }
        }
        ui.onNodeWithText("Use this key").performScrollTo().assertIsDisplayed().assertIsEnabled().performClick()
        ui.runOnIdle {
            assertEquals(Step.APPROVE, trip.page)
            assertEquals(Provider.SONNET, trip.provider)
            assertTrue(trip.hasKey)
        }
        val review = "Review with " + Provider.SONNET.title
        ui.waitUntil(5000) { ui.onAllNodesWithText(review).fetchSemanticsNodes().isNotEmpty() }
        ui.onNodeWithText(review).performClick()
        ui.onNodeWithText("Cancel").performScrollTo().performClick()
        ui.onNodeWithText("Use this photo").assertIsEnabled()
        ui.onNodeWithText("More options").performScrollTo().performClick()
        ui.onNodeWithText("AI settings").performScrollTo().performClick()
        ui.onNodeWithText("Remove API key").performScrollTo().performClick()
        ui.runOnIdle {
            assertFalse(trip.hasKey)
            assertEquals(Step.APPROVE,trip.page)
            assertEquals(0,sends)
        }
    }
    @Test fun scopeSurvivesPinExclusionUndoRecreationHomeAndFreshViewModel() {
        val trip = ui.activity.trip
        ui.waitUntil(10000) { trip.progress.isEmpty() }
        val jpeg = panorama()
        val all = List(205) { trip.freeze(Photo("content://triptych.test/scope/$it", 0), jpeg) }
        ui.runOnIdle { trip.installPreviews(all) }
        val expected = trip.imports.shortlist
        val first = trip.previews.first().photo
        fun checkScope() {
            ui.waitUntil(10000) { trip.progress.isEmpty() }
            ui.onNodeWithText("Shortlist only · 200 photos").assertIsSelected()
            ui.onNodeWithText("Choose from 200 photos on this phone").assertExists()
            ui.runOnIdle { assertEquals(expected, trip.localPool().map { it.photo.uri }.toSet()) }
        }
        ui.onNodeWithText("Shortlist only · 200 photos").performClick()
        checkScope()
        repeat(2) {
            ui.onNodeWithContentDescription("Inspect preview 1").performClick()
            ui.onNodeWithText("Pin to album").performClick()
            checkScope()
            assertEquals(setOf(first.uri), trip.imports.pins)
            ui.onNodeWithContentDescription("Preview 1").performClick()
            ui.onNodeWithText("Left out and unpinned").assertExists()
            assertEquals(expected - first.uri, trip.localPool().map { it.photo.uri }.toSet())
            ui.onNodeWithText("Undo").performClick()
            checkScope()
            assertEquals(setOf(first.uri), trip.imports.pins)
            ui.onNodeWithContentDescription("Inspect preview 1").performClick()
            ui.onNodeWithText("Unpin").performClick()
            checkScope()
        }
        ui.onNodeWithTag("approval-grid").performScrollToIndex(150)
        ui.onNodeWithText("Filter").performClick()
        ui.onNodeWithText("Skipped").performScrollTo().performClick()
        ui.onNodeWithText("Skipped · 5").assertExists()
        ui.onNodeWithTag("approval-photo-1").assertDoesNotExist()
        ui.onNodeWithContentDescription("Inspect local photo 1").assertExists()
        ui.onNodeWithText("Show all previews").performClick()
        checkScope()
        ui.activityRule.scenario.recreate()
        checkScope()
        ui.runOnIdle { trip.go(Step.WELCOME) }
        ui.waitForIdle()
        ui.runOnIdle { trip.resumeImport() }
        checkScope()
        assertTrue(runBlocking(Dispatchers.Main) { trip.flushImport() })
        val fresh = ui.runOnIdle { Trip(trip.app).apply { onResume() } }
        ui.waitUntil(10000) { fresh.progress.isEmpty() }
        assertTrue(fresh.error, fresh.hasImport)
        assertFalse(fresh.imports.includeSkipped)
        assertEquals(expected, fresh.localPool().map { it.photo.uri }.toSet())
        ui.onNodeWithText("All eligible · 205 photos").performClick()
        ui.onNodeWithText("All eligible · 205 photos").assertIsSelected()
        assertEquals(all.map { it.photo.uri }.toSet(), trip.localPool().map { it.photo.uri }.toSet())
        ui.runOnIdle { trip.start() }
        assertTrue(trip.imports.includeSkipped)
        assertTrue(trip.localPool().isEmpty())
    }

    @Test fun eachFilterBindsItsOwnPhotosBeforeAndAfterInspection() {
        val trip = ui.activity.trip
        ui.waitUntil(10000) { trip.progress.isEmpty() }
        val jpeg = panorama()
        val sources = List(9) { Photo("content://triptych.test/filters/$it", if (it == 2) 0L else (it + 1) * 240000L, it == 7) }
        val readings = sources.take(8).mapIndexed { index, photo ->
            Candidate(photo, index.toLong(), if (index == 6) 0 else 120,
                if (index == 6) 0.0 else 10.0, if (index == 7) "d0" else "d$index")
        }
        val selection = selectPhotos(readings)
        ui.runOnIdle {
            trip.imports.update(sources, emptyList(), readings, selection, false)
            trip.imports.pins = setOf(sources[1].uri)
            trip.imports.similar = setOf(sources[3].uri)
            trip.imports.changed = setOf(sources[4].uri)
            trip.excluded = trip.imports.changed
            trip.previews = selection.keep.map { Preview(it.photo, jpeg) }
            trip.hasDraft = true
            trip.draftTitle = "Existing album"
            trip.go(Step.APPROVE)
        }
        fun select(label: String) {
            ui.onNodeWithText("More options").performScrollTo().performClick()
            ui.onNodeWithText(label).performScrollTo().performClick()
        }
        fun sole(source: Int) {
            ui.onNodeWithTag("approval-photo-$source").assertExists()
            ui.onAllNodes(hasContentDescription("Inspect ", substring = true)).assertCountEquals(1)
            ui.onNodeWithContentDescription("Inspect preview 2").assertDoesNotExist()
        }
        for ((label, source) in listOf(
            "Excluded" to 5, "Duplicates" to 8, "Unreadable" to 9, "Skipped" to 7,
            "Similar takes" to 4, "Date unknown" to 3, "Pinned" to 2, "Possibly private" to 8
        )) {
            select(label)
            sole(source)
        }
        ui.onNodeWithText("1 possible private photo").assertExists()
        ui.onNodeWithText("Choose from 6 photos").performClick()
        ui.onNodeWithText("Replace Existing album?").assertExists()
        ui.onNodeWithText("Cancel").performClick()
        sole(8)
        ui.onNodeWithTag("approval-photo-8").performClick()
        ui.onNodeWithText("Leave out").performClick()
        ui.runOnIdle { assertEquals(setOf(sources[0].uri, sources[4].uri, sources[7].uri), trip.excluded) }
        ui.onNodeWithText("Show all previews").performClick()
        ui.onNodeWithTag("approval-photo-1").assertExists()
        ui.onNodeWithTag("approval-photo-8").assertDoesNotExist()
        for (label in listOf("Found", "Readable", "Approved only")) {
            select(label)
            ui.onNodeWithTag(if (label == "Approved only") "approval-photo-2" else "approval-photo-1").assertExists()
        }
        select("Changed")
        sole(5)
        ui.onNodeWithContentDescription("Preview 1").performScrollTo().assertIsDisplayed().assertIsOff().performClick()
        ui.runOnIdle {
            assertTrue(trip.imports.changed.isEmpty())
            assertFalse(sources[4].uri in trip.excluded)
        }
        ui.onNodeWithText("All changes reviewed").assertIsDisplayed()
        ui.onAllNodes(hasContentDescription("Inspect ", substring = true)).assertCountEquals(0)
        ui.onNodeWithText("Show all previews").performClick()
        ui.onNodeWithTag("approval-photo-1").assertExists()
    }

    @Test fun sizeUsesAvailableCountAndPinnedMinimumForKeyboardAndButtons() {
        val trip = ui.activity.trip
        ui.waitUntil(10000) { trip.progress.isEmpty() }
        val jpeg = panorama()
        val previews = List(5) { Preview(Photo("content://triptych.test/size/$it", 0), jpeg) }
        ui.runOnIdle {
            trip.installPreviews(previews)
            trip.imports.pins = previews.take(2).mapTo(hashSetOf()) { it.photo.uri }
        }
        ui.onNodeWithText("Album size · 5").performClick()
        ui.onNodeWithText("50").assertDoesNotExist()
        val entry = ui.onNode(hasSetTextAction())
        entry.performTextReplacement("1")
        ui.onNodeWithText("Enter 2 to 100").assertExists()
        ui.onNodeWithText("Set size").assertIsNotEnabled()
        entry.performImeAction()
        assertEquals(5, trip.imports.target)
        entry.performTextReplacement("8")
        ui.onNodeWithText("Only 5 photos available", substring = true).assertExists()
        ui.onNodeWithText("Cancel").performScrollTo().performClick()
        ui.onNodeWithText("Album size · 5").performClick()
        ui.onNode(hasSetTextAction()).performTextReplacement("4")
        ui.onNode(hasSetTextAction()).performImeAction()
        ui.onNodeWithText("Suggest 4 photos").assertIsEnabled()
        ui.onNodeWithText("4 photos total, including 2 pinned.").assertExists()
    }
}

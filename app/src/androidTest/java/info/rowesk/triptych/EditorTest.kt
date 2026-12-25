package info.rowesk.triptych

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.core.content.FileProvider
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.*
import org.junit.Assert.*
import java.io.File

class EditorTest {
    @get:Rule val ui = createAndroidComposeRule<MainActivity>()
    private val trip get() = ui.activity.trip
    private val instrument = InstrumentationRegistry.getInstrumentation()
    private val context = instrument.targetContext
    private val files = mutableListOf<File>()
    private var calls = 0

    private fun sample(index: Int): Photo {
        val dir = context.cacheDir.resolve("shared").apply { mkdirs() }
        val file = File.createTempFile("editor-", ".webp", dir).also { files.add(it) }
        val assets = instrument.context.assets
        val name = assets.list("trip")!!.sorted()[index]
        assets.open("trip/$name").use { input -> file.outputStream().use { input.copyTo(it) } }
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.share", file)
        return Photo(uri.toString(), 1700000000000L + (5 - index) * 60000L)
    }

    @Before fun setUp() {
        ui.waitUntil(10000) { trip.progress.isEmpty() }
        ui.runOnIdle { trip.transport = { _, _ -> calls++; error("Unexpected review") } }
    }

    @After fun clean() {
        ui.runOnIdle { trip.clearProject() }
        files.forEach { it.delete() }
        assertEquals(0, calls)
    }

    @Test fun manualWorkIncludesSkippedPhotosAndHonoursPinsWithoutAKey() {
        val photos = List(3) { sample(it) }
        val preview = Preview(photos[0], context.contentResolver.jpeg(photos[0], 512, 82))
        ui.runOnIdle {
            trip.previews = listOf(preview)
            trip.imports.eligible = photos
            trip.imports.pins = setOf(photos[0].uri)
            trip.go(Step.APPROVE)
            trip.startManual()
            assertEquals(listOf(photos[0]), trip.editor.manualChoices)
            trip.editor.manualChoices += photos[1]
            trip.finishManual()
        }
        ui.waitUntil(10000) { trip.progress.isEmpty() }
        ui.runOnIdle {
            assertEquals(trip.error, Step.RESULTS, trip.page)
            assertFalse(trip.hasKey)
            assertEquals(photos, trip.editor.pool)
            trip.open(0)
            trip.remove()
            assertEquals(2, trip.album.moments.size)
            trip.togglePin()
            trip.open(0)
            trip.remove()
            assertEquals(1, trip.album.moments.size)
            trip.undoEdit()
            assertEquals(2, trip.album.moments.size)
            trip.move(0, 1)
            trip.sort(true)
            trip.sort(false)
            assertEquals(photos[1], trip.album.moments.first().pick.photo)
            trip.editor.browsing = true
            trip.editor.candidate = photos[2]
            trip.useCandidate()
        }
        ui.waitUntil(10000) { trip.progress.isEmpty() }
        ui.runOnIdle {
            assertEquals(trip.error, 3, trip.album.moments.size)
            val draft = Project.decode(trip.prefs.getString("draft", null)!!)
            assertEquals(trip.album, draft.album)
            trip.undoEdit()
            assertEquals(2, trip.album.moments.size)
        }
    }

    private fun waitForEnabled(matcher: SemanticsMatcher): SemanticsNodeInteraction {
        ui.waitUntil(10000) { ui.onAllNodes(matcher and isEnabled()).fetchSemanticsNodes().isNotEmpty() }
        return ui.onNode(matcher and isEnabled())
    }

    @Test fun browsingDoesNotCommitAndReplacingTransfersThePinUntilUndo() {
        val first = Moment(listOf(Frame(sample(0), "First"), Frame(sample(1), "Second")))
        val last = Moment(listOf(Frame(sample(2), "Third")))
        val alternative = hasContentDescription("Alternative 1 of 1,", substring = true)
        ui.runOnIdle {
            trip.album = Album(listOf(first, last))
            trip.editor.pins = setOf(first.pick.photo.uri)
            trip.open(0)
        }
        waitForEnabled(alternative).performClick()
        ui.onNodeWithText("Hold for current").performScrollTo().performClick()
        ui.onNodeWithText("Done").assertIsEnabled()
        ui.onNode(alternative).assertIsNotSelected()
        ui.onNodeWithText("First").assertExists()
        ui.onNodeWithText("Show alternative").performClick()
        ui.onNode(alternative).assertIsSelected()
        ui.onNodeWithText("Second").assertExists()
        ui.onNodeWithText("Next").performScrollTo().performClick()
        ui.onNodeWithText("Album photo 2 of 2").assertExists()
        ui.onAllNodesWithText("Next").assertCountEquals(0)
        ui.onNodeWithText("Previous").performScrollTo().performClick()
        waitForEnabled(alternative).performClick()
        ui.runOnIdle {
            trip.back()
            assertEquals(Step.RESULTS, trip.page)
            assertEquals(first, trip.album.moments.first())
            trip.open(0)
        }
        waitForEnabled(alternative).performClick()
        ui.runOnIdle {
            trip.choose()
            assertEquals(Step.PHOTO, trip.page)
            assertEquals(first, trip.album.moments.first())
        }
        waitForEnabled(hasText("Replace and pin this one")).performClick()
        ui.runOnIdle {
            assertEquals(Step.RESULTS, trip.page)
            assertEquals(first.frames[1].photo, trip.album.moments.first().pick.photo)
            assertEquals("You chose this photo.", trip.album.moments.first().pick.reason)
            assertEquals(setOf(first.frames[1].photo.uri), trip.editor.pins)
        }
        ui.onNodeWithText("Undo").performClick()
        ui.runOnIdle {
            assertEquals(first, trip.album.moments.first())
            assertEquals(setOf(first.pick.photo.uri), trip.editor.pins)
        }
    }

    @Test fun manualOrderAndExplicitEmptySelectionSurviveBack() {
        val photos = List(3) { sample(it) }
        val previews = photos.map { Preview(it, context.contentResolver.jpeg(it, 512, 82)) }
        ui.runOnIdle {
            trip.previews = previews
            trip.imports.eligible = photos
            trip.excluded = setOf(photos[1].uri)
            trip.go(Step.APPROVE)
            trip.startManual()
        }
        val first = hasContentDescription("Local photo 1 of 3,", substring = true)
        val before = waitForEnabled(first).fetchSemanticsNode().boundsInRoot.top
        ui.onNodeWithText("Clear selection").performClick()
        ui.onNodeWithText("Clear selection").assertIsNotEnabled()
        assertEquals(before, ui.onNode(first).fetchSemanticsNode().boundsInRoot.top, 1f)
        ui.runOnIdle {
            trip.back()
            trip.startManual()
            assertTrue(trip.editor.manualChoices.isEmpty())
        }
        waitForEnabled(hasContentDescription("Local photo 3 of 3,", substring = true)).performClick()
        waitForEnabled(first).performClick()
        ui.onNodeWithText("Left out earlier · 1").performClick()
        waitForEnabled(hasContentDescription("Local photo 1 of 1,", substring = true)).performClick()
        ui.runOnIdle {
            trip.back()
            trip.startManual()
            assertEquals(listOf(photos[2], photos[0], photos[1]), trip.editor.manualChoices)
        }
    }

    @Test fun libraryReplacementAndUndoKeepTheSlotAndPin() {
        val photos = List(3) { sample(it) }
        val before = manualAlbum(photos.take(2))
        ui.runOnIdle {
            trip.album = before
            trip.editor.pins = setOf(photos[1].uri)
            trip.editor.pool = photos
            trip.editor.leftOut = setOf(photos[2].uri)
            trip.open(1)
        }
        ui.onNodeWithText("Choose another photo").performScrollTo().performClick()
        val candidate = hasContentDescription("Local photo 1 of 1,", substring = true)
        waitForEnabled(candidate).performClick()
        ui.onNodeWithText("Album photo 2 of 2").assertExists()
        ui.onNodeWithText("You left this photo out of the review.").assertExists()
        ui.runOnIdle { trip.back() }
        waitForEnabled(candidate).performClick()
        waitForEnabled(hasText("Replace and pin this one")).performClick()
        ui.waitUntil(10000) { trip.progress.isEmpty() }
        ui.runOnIdle {
            assertEquals(trip.error, Step.RESULTS, trip.page)
            assertEquals(setOf(photos[2].uri), trip.editor.pins)
            assertEquals(photos[2], trip.album.moments[1].pick.photo)
            trip.undoEdit()
            assertEquals(before, trip.album)
            assertEquals(setOf(photos[1].uri), trip.editor.pins)
            assertEquals(1, trip.editor.active)
        }
    }

    @Test fun draggingChangesTheStoryAndUndoRestoresIt() {
        val photos = List(2) { sample(it) }
        ui.runOnIdle {
            trip.album = manualAlbum(photos)
            trip.go(Step.RESULTS)
        }
        val first = waitForEnabled(hasContentDescription("Open photo 1"))
        val second = waitForEnabled(hasContentDescription("Open photo 2"))
        val distance = second.fetchSemanticsNode().boundsInRoot.center - first.fetchSemanticsNode().boundsInRoot.center
        // Deliver the press before a vertical move can compete with grid scrolling.
        // Advancing only the event timestamp inside one batch does not run the
        // long-press timeout on Compose's main clock.
        first.performTouchInput { down(center) }
        ui.mainClock.advanceTimeBy(800)
        first.performTouchInput {
            advanceEventTime(800)
            repeat(8) { step -> moveTo(center + distance * ((step + 1) / 8f), 32) }
            up()
        }
        ui.runOnIdle { assertEquals(photos.last(), trip.album.moments.first().pick.photo) }
        ui.onNodeWithText("Undo").performClick()
        ui.runOnIdle { assertEquals(manualAlbum(photos), trip.album) }
    }
}

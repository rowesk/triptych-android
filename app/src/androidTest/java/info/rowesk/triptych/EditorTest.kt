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

    @Test fun previewNavigationRequiresConfirmationAndCanUndoASwap() {
        val first = Moment(listOf(Frame(sample(0), "First"), Frame(sample(1), "Second")))
        val last = Moment(listOf(Frame(sample(2), "Third")))
        ui.runOnIdle {
            trip.album = Album(listOf(first, last))
            trip.open(0)
        }
        ui.onNodeWithContentDescription("Preview option 2").performClick()
        ui.runOnIdle { trip.back() }
        ui.onNodeWithText("Keep comparing").performClick()
        ui.runOnIdle {
            assertEquals(Step.PHOTO, trip.page)
            assertEquals(1, trip.choice)
            assertEquals(0, trip.album.moments.first().choice)
            trip.choose()
        }
        ui.onNodeWithText("Undo").performClick()
        ui.runOnIdle { assertEquals(first, trip.album.moments.first()) }
    }

    @Test fun draggingChangesTheStoryAndUndoRestoresIt() {
        val photos = List(2) { sample(it) }
        ui.runOnIdle {
            trip.album = manualAlbum(photos)
            trip.go(Step.RESULTS)
        }
        val first = ui.onNodeWithContentDescription("Open photo 1")
        val second = ui.onNodeWithContentDescription("Open photo 2")
        val distance = second.fetchSemanticsNode().boundsInRoot.center - first.fetchSemanticsNode().boundsInRoot.center
        first.performTouchInput {
            down(center)
            advanceEventTime(800)
            moveTo(center + distance * .25f)
            moveTo(center + distance)
            up()
        }
        ui.runOnIdle { assertEquals(photos.last(), trip.album.moments.first().pick.photo) }
        ui.onNodeWithText("Undo").performClick()
        ui.runOnIdle { assertEquals(manualAlbum(photos), trip.album) }
    }
}

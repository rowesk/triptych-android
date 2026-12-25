package info.rowesk.triptych

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.core.content.FileProvider
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.*
import org.junit.Assert.*
import java.io.File

class AlbumGridUiTest {
    @get:Rule val ui = createAndroidComposeRule<MainActivity>()
    private val trip get() = ui.activity.trip
    private val files = mutableListOf<File>()

    private fun photos(count: Int): List<Photo> {
        val instrument = InstrumentationRegistry.getInstrumentation()
        val context = instrument.targetContext
        val assets = instrument.context.assets
        val sample = assets.list("trip")!!.sorted().first()
        val directory = context.cacheDir.resolve("shared").apply { mkdirs() }
        // Use one aspect ratio so a bounds change measures a layout shift.
        return List(count) { i ->
            val file = File.createTempFile("grid-", ".webp", directory).also { files.add(it) }
            assets.open("trip/$sample").use { input -> file.outputStream().use { input.copyTo(it) } }
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.share", file)
            Photo(uri.toString(), 1700000000000L + i * 60000L)
        }
    }

    @Before fun initialPage() { ui.waitUntil(10000) { trip.progress.isEmpty() } }

    @After fun clean() {
        ui.runOnIdle { trip.clearProject() }
        files.forEach { it.delete() }
    }

    private fun tile(position: Int): SemanticsNodeInteraction {
        val match = hasContentDescription("Open photo $position") and isEnabled()
        ui.waitUntil(10000) { ui.onAllNodes(match).fetchSemanticsNodes().isNotEmpty() }
        return ui.onNode(match)
    }

    @Test fun comparisonChangesThePhotoAndItsDescriptionTogether() {
        val photos = photos(5)
        val before = manualAlbum(photos.take(4))
        val after = manualAlbum(listOf(photos.last()) + photos.subList(1, 4))
        ui.runOnIdle {
            trip.album = before
            trip.editor.refinement = Refinement("test", emptyList(), emptyMap()).apply {
                open = true
                editing = true
                dirty = true
                target = 4
                preview = after
            }
            trip.go(Step.RESULTS)
        }
        fun checkVersion(photo: Photo) = tile(1).fetchSemanticsNode().also { node ->
            assertTrue(node.config[SemanticsProperties.StateDescription].contains(photo.whenTaken()))
        }.boundsInRoot
        val bounds = checkVersion(photos.last())
        ui.onNodeWithText("Show original").performClick()
        ui.onNodeWithText("Keep 4 photos").assertIsNotEnabled()
        assertEquals(bounds, checkVersion(photos.first()))
        ui.onNodeWithText("Show changes").performClick()
        ui.onNodeWithText("Keep 4 photos").assertIsEnabled()
        assertEquals(bounds, checkVersion(photos.last()))
        ui.onNodeWithText("Discard").performClick()
        checkVersion(photos.first())
        ui.runOnIdle { assertEquals(before, trip.album) }
    }

    @Test fun previewAndActionsRemainAvailableAtTheLastPhoto() {
        val album = manualAlbum(photos(28))
        ui.runOnIdle {
            trip.album = album
            trip.editor.refinement = Refinement("test", emptyList(), emptyMap()).apply {
                open = true
                preview = album
            }
            trip.go(Step.RESULTS)
        }
        ui.onNode(hasScrollToIndexAction()).performScrollToIndex(28)
        val bounds = tile(28).assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        listOf("Adjust", "28 photos", "Name and save").forEach { ui.onNodeWithText(it).assertIsDisplayed() }
        ui.onNodeWithText("Preview").assertIsDisplayed().performClick()
        ui.onNodeWithText("Close").performClick()
        assertEquals(bounds, tile(28).fetchSemanticsNode().boundsInRoot)
    }
}

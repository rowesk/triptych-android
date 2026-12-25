package info.rowesk.triptych

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import java.io.ByteArrayOutputStream

class ApprovalTest {
    @get:Rule val ui = createAndroidComposeRule<MainActivity>()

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
            trip.imports.sources = listOf(source)
            trip.previews = listOf(preview)
            trip.go(Step.APPROVE)
        }
        ui.onNodeWithContentDescription("Inspect preview 1").performClick()
        ui.waitUntil(5000) { preview.digest in trip.imports.inspected }
        val pixels = ui.onNodeWithContentDescription("Complete photo preview").captureToImage().toPixelMap()
        val left = pixels[pixels.width / 16, pixels.height / 2]
        val right = pixels[pixels.width * 15 / 16, pixels.height / 2]
        assertTrue("Left edge missing", left.red > .8f && left.blue < .2f)
        assertTrue("Right edge missing", right.blue > .8f && right.red < .2f)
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
            trip.imports.sources = previews.map { it.photo }
            trip.imports.full = true
            trip.previews = previews
            trip.go(Step.APPROVE)
        }
        ui.onNodeWithText("Check cost and send").assertDoesNotExist()
        ui.onNodeWithText("Pick on this phone").assertIsEnabled()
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
            trip.imports.sources = listOf(source)
            trip.previews = listOf(preview)
            trip.go(Step.APPROVE)
        }
        ui.onNodeWithText("Pick on this phone").assertIsEnabled()
        ui.onNodeWithText("More options").performScrollTo().performClick()
        ui.onNodeWithText("AI settings").performScrollTo().performClick()
        ui.onNodeWithText(Provider.SONNET.title).performScrollTo().performClick()
        // Set the fixture without opening the IME over the submit button.
        ui.onNode(hasSetTextAction()).performScrollTo().performTextReplacement("sk-ant-" + "fixture".repeat(4))
        ui.onNodeWithText("Use this key").performScrollTo().assertIsEnabled().performClick()
        ui.runOnIdle {
            assertEquals(Step.APPROVE, trip.page)
            assertEquals(Provider.SONNET, trip.provider)
            assertTrue(trip.hasKey)
        }
        val review = "Review with " + Provider.SONNET.title
        ui.waitUntil(5000) { ui.onAllNodesWithText(review).fetchSemanticsNodes().isNotEmpty() }
        ui.onNodeWithText(review).performClick()
        ui.onNodeWithText("Cancel").performScrollTo().performClick()
        ui.onNodeWithText("Pick on this phone").assertIsEnabled()
        ui.onNodeWithText("More options").performScrollTo().performClick()
        ui.onNodeWithText("AI settings").performScrollTo().performClick()
        ui.onNodeWithText("Remove API key").performScrollTo().performClick()
        ui.runOnIdle {
            assertFalse(trip.hasKey)
            assertEquals(Step.APPROVE,trip.page)
            assertEquals(0,sends)
        }
    }
}

package info.rowesk.triptych

import android.graphics.Bitmap
import androidx.activity.compose.setContent
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import java.io.File
import java.util.concurrent.atomic.AtomicReference

class SharedControlsTest {
    @get:Rule val ui = createAndroidComposeRule<MainActivity>()

    @Test fun focusDrawsTwoDistinctStrokesOnBothHalvesOfAPhoto() {
        ui.runOnIdle {
            ui.activity.setContent {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Canvas(Modifier.size(100.dp).testTag("photo").focusRing().focusable()) {
                        drawRect(Color.White)
                        drawRect(Color.Black, size = Size(size.width / 2, size.height))
                    }
                }
            }
        }
        val photo = ui.onNodeWithTag("photo")
        photo.performSemanticsAction(SemanticsActions.RequestFocus)
        photo.assertIsFocused()
        val pixels = photo.captureToImage().toPixelMap()
        val dp = pixels.width / 100f
        for (x in listOf(pixels.width / 4, pixels.width * 3 / 4)) {
            val outer = dp.toInt()
            val inner = (3 * dp).toInt()
            assertTrue(pixels[x, outer].red < .1f)
            assertTrue(pixels[x, inner].red > .9f)
            assertTrue(pixels[x, pixels.height - 1 - outer].red < .1f)
            assertTrue(pixels[x, pixels.height - 1 - inner].red > .9f)
        }
    }

    @Test fun commandsAndChoicesExposeTheirStateWithoutChangingTheirSize() {
        ui.runOnIdle {
            ui.activity.setContent {
                Theme {
                    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.Center) {
                        var selected by remember { mutableStateOf(false) }
                        Action("Unavailable", enabled = false) {}
                        Command("Choose") { selected = true }
                        Choice("Story", selected) { selected = true }
                    }
                }
            }
        }
        ui.onNodeWithText("Unavailable").assertIsNotEnabled().assertHeightIsAtLeast(48.dp)
        val choice = ui.onNodeWithText("Story").assertIsNotSelected().assertHeightIsAtLeast(48.dp)
        val before = choice.fetchSemanticsNode().boundsInRoot
        ui.onNodeWithText("Choose").assertIsEnabled().assertHeightIsAtLeast(48.dp).performClick()
        assertEquals(before, choice.assertIsSelected().fetchSemanticsNode().boundsInRoot)
    }

    @Test fun resizeKeepsTheFrameButAnotherSourceAndALostFileCannotReuseIt() {
        val source = File.createTempFile("picture", ".png", ui.activity.cacheDir)
        try {
            val image = Bitmap.createBitmap(128, 128, Bitmap.Config.ARGB_8888)
            image.eraseColor(android.graphics.Color.RED)
            source.outputStream().use { image.compress(Bitmap.CompressFormat.PNG, 100, it) }
            image.recycle()
            val original = Photo(source.toUri().toString(), 1L)
            val missing = Photo(original.uri + ".missing", 1L)
            var photo by mutableStateOf(original)
            var edge by mutableIntStateOf(64)
            val latest = AtomicReference<PhotoLoad?>()
            val frames = mutableListOf<PhotoLoad?>()
            ui.runOnIdle {
                ui.activity.setContent {
                    Theme {
                        val load = loadPhoto(photo, edge)
                        SideEffect {
                            frames.add(load)
                            latest.set(load)
                        }
                        LoadedPicture(load, Modifier.size(96.dp), fit = true)
                    }
                }
            }
            ui.waitUntil(5000) { latest.get()?.bitmap?.width == 64 }
            ui.runOnIdle { frames.clear(); edge = 128 }
            ui.waitUntil(5000) { latest.get()?.bitmap?.width == 128 }
            ui.runOnIdle {
                assertTrue(frames.all { it?.bitmap != null })
                frames.clear()
                photo = missing
            }
            ui.waitUntil(5000) { latest.get() == PhotoLoad(null) }
            ui.runOnIdle {
                assertTrue(frames.all { it?.bitmap == null })
                assertTrue(source.delete())
                frames.clear()
                latest.set(null)
                photo = original
            }
            ui.waitUntil(5000) { latest.get() == PhotoLoad(null) }
            ui.runOnIdle { assertTrue(frames.all { it?.bitmap == null }) }
        } finally {
            source.delete()
        }
    }
}

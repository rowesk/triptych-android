package info.rowesk.triptych

import android.content.ContentValues
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import android.provider.MediaStore.Images.Media
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.compose.setContent
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia
import androidx.activity.result.contract.ActivityResultContracts.CreateDocument
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isEnabled
import androidx.compose.ui.test.onAllNodesWithText
import androidx.core.app.ActivityOptionsCompat
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.onNodeWithText
import androidx.core.content.FileProvider
import androidx.core.net.toUri
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.After
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import java.io.File
import java.util.UUID

class SaveRecoveryTest {
    @get:Rule val ui = createAndroidComposeRule<MainActivity>()
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val resolver = context.contentResolver
    private val trip get() = ui.activity.trip
    private val albumName = "Save test ${UUID.randomUUID()}"
    private val files = mutableListOf<File>()
    private val outputs = mutableSetOf<Uri>()
    private val removed = mutableSetOf<Uri>()
    private fun deleteFixture(uri: Uri) {
        assertEquals(1, resolver.delete(uri, null, null))
        removed.add(uri)
    }

    private fun fixture(color: Int): Photo {
        val dir = context.cacheDir.resolve("shared").apply { mkdirs() }
        val file = File.createTempFile("source-", ".jpg", dir).also { files.add(it) }
        val image = Bitmap.createBitmap(64, 80, Bitmap.Config.ARGB_8888).apply { eraseColor(color) }
        file.outputStream().use { assertTrue(image.compress(Bitmap.CompressFormat.JPEG, 95, it)) }
        image.recycle()
        return Photo(FileProvider.getUriForFile(context, "${context.packageName}.share", file).toString(), 0)
    }

    private fun prepare(vararg photos: Photo) {
        val hashes = photos.associate { it.uri to resolver.measure(it).digest }
        ui.runOnIdle {
            trip.album = manualAlbum(photos.toList())
            trip.editor.digests = hashes
            trip.name = albumName
            trip.go(Step.NAME)
        }
    }

    private fun finish() {
        ui.waitUntil(30_000) { trip.progress.isEmpty() && !trip.saving.checking }
        ui.runOnIdle {
            outputs.addAll(trip.saving.receipts.values.map { it.uri.toUri() })
            assertEquals(trip.error, Step.SAVED, trip.page)
        }
    }

    private fun restore() {
        ui.runOnIdle {
            trip.go(Step.WELCOME)
            // Discard the in-memory receipt set and force the durable restore path.
            trip.saving.reset()
            trip.copies = emptyMap()
            trip.hasDraft = false
            trip.restore()
        }
        finish()
    }

    @After fun clean() {
        ui.runOnIdle {
            outputs.addAll(trip.saving.receipts.values.map { it.uri.toUri() })
            trip.clearProject()
        }
        (outputs - removed).forEach { resolver.delete(it, null, null) }
        files.forEach { it.delete() }
    }

    @Test fun deletionBlocksSharingAndRetryDoesNotReplaceOtherFiles() {
        prepare(fixture(Color.BLUE), fixture(Color.RED))
        ui.runOnIdle { trip.save() }
        finish()
        assertTrue(trip.error, trip.readyToShare)
        val first = trip.copies.getValue(0)
        val lost = trip.copies.getValue(1)
        val upper = albumName.uppercase()
        assertEquals("$upper (2)", resolver.freeName(upper))
        resolver.openOutputStream(lost.toUri(), "wt")!!.use { out ->
            files.first().inputStream().use { it.copyTo(out) }
        }
        restore()
        assertEquals(mapOf(0 to first), trip.copies)
        assertEquals(FileStatus.CHANGED.reason, trip.saving.problems[1])
        assertFalse(trip.readyToShare)
        deleteFixture(lost.toUri())
        restore()
        assertEquals(mapOf(0 to first), trip.copies)
        assertFalse(trip.readyToShare)
        ui.runOnIdle { trip.leaveOut(1) }
        restore()
        assertTrue(trip.readyToShare)
        assertEquals(1, trip.saved)
        ui.runOnIdle { trip.leaveOut(1); trip.save() }
        finish()
        assertEquals(2, trip.saved)
        assertEquals(first, trip.copies[0])
        assertNotEquals(lost, trip.copies[1])
        val moved = trip.copies.getValue(1).toUri()
        val values = ContentValues().apply { put(Media.RELATIVE_PATH, "Pictures/$albumName/") }
        assertEquals(1, resolver.update(moved, values, null, null))
        restore()
        assertEquals(1, trip.saved)
        assertEquals(FileStatus.MOVED.reason, trip.saving.problems[1])
        ui.runOnIdle { trip.editAsNew() }
        assertEquals(Step.RESULTS, trip.page)
        assertFalse(trip.saving.started)
        assertTrue(trip.copies.isEmpty())
        assertTrue(resolver.openInputStream(first.toUri())!!.use { it.read() >= 0 })
        assertTrue(resolver.openInputStream(moved)!!.use { it.read() >= 0 })
    }

    @Test fun zeroSurvivesRestoreAndOnlyMatchingOriginalCanBeRelinked() {
        val source = fixture(Color.GREEN)
        prepare(source)
        assertTrue(files.single().delete())
        ui.runOnIdle { trip.save() }
        finish()
        restore()
        assertEquals(0, trip.saved)
        assertFalse(trip.readyToShare)
        ui.onNodeWithText("No photos saved").assertIsDisplayed()
        val wrong = fixture(Color.RED)
        ui.runOnIdle { trip.relink(0, wrong.uri.toUri(), trip.saving.id) }
        finish()
        assertEquals(source.uri, trip.album.moments.single().pick.photo.uri)
        assertEquals(0, trip.saving.mismatch)
        ui.waitUntil(10_000) {
            ui.onAllNodesWithText("This file doesn't match photo 1.", substring = true).fetchSemanticsNodes().isNotEmpty()
        }
        ui.onNodeWithText("This file doesn't match photo 1.", substring = true).performScrollTo().assertIsDisplayed()
        val right = fixture(Color.GREEN)
        // Exercise the real control with a picker result supplied by the test.
        val picker = object : ActivityResultRegistryOwner {
            override val activityResultRegistry = object : ActivityResultRegistry() {
                override fun <I, O> onLaunch(requestCode: Int, contract: ActivityResultContract<I, O>,
                    input: I, options: ActivityOptionsCompat?) {
                    check(contract is PickVisualMedia)
                    dispatchResult(requestCode, right.uri.toUri())
                }
            }
        }
        val current = trip
        ui.runOnIdle {
            ui.activity.setContent {
                Theme {
                    CompositionLocalProvider(LocalActivityResultRegistryOwner provides picker) {
                        Column(Modifier.verticalScroll(rememberScrollState())) { Saved(current) }
                    }
                }
            }
        }
        ui.waitUntil(10_000) { ui.onAllNodesWithText("Find original for photo 1").fetchSemanticsNodes().isNotEmpty() }
        ui.onNodeWithText("Find original for photo 1").performScrollTo().performClick()
        finish()
        assertEquals(right.uri, trip.album.moments.single().pick.photo.uri)
        assertNull(trip.saving.mismatch)
        ui.waitUntil(10_000) { ui.onAllNodesWithText("Retry photo 1").fetchSemanticsNodes().isNotEmpty() }
        ui.onNodeWithText("Retry photo 1").performScrollTo().performClick()
        finish()
        assertTrue(trip.error, trip.readyToShare)
    }

    @Test fun stagedAndPublishedReceiptsReconcileWithoutDuplicateFiles() {
        val first = fixture(Color.BLUE)
        val second = fixture(Color.RED)
        prepare(first, second)
        val state = SaveState().apply { begin() }
        val records = listOf(first, second).mapIndexed { i, photo ->
            resolver.stagePhoto(photo, albumName, i, state.id, resolver.measure(photo).digest, null)
                .also { outputs.add(it.uri.toUri()) }
        }
        ui.runOnIdle {
            trip.folder = albumName
            trip.saving.id = state.id
            trip.saving.receipts = records.withIndex().associate { it.index to it.value }
            assertTrue(trip.remember())
        }
        resolver.publish(records.first(), albumName)
        restore()
        assertEquals(1, trip.saved)
        assertEquals(setOf(1), trip.saving.staged)
        ui.runOnIdle { trip.save() }
        finish()
        assertEquals(records.map { it.uri }, trip.savedPhotos.map { it.uri })
        assertEquals(2, trip.saved)
    }

    @Test fun changedOriginalCannotSlipIntoExport() {
        val source = fixture(Color.BLACK)
        prepare(source)
        ui.runOnIdle {
            trip.save()
            trip.back()
        }
        finish()
        assertEquals(0, trip.saved)
        assertTrue(trip.saving.receipts.isEmpty())
        restore()
        assertEquals(0, trip.saved)
        fixture(Color.WHITE)
        files[1].copyTo(files[0], overwrite = true)
        ui.runOnIdle { trip.save() }
        finish()
        assertEquals(0, trip.saved)
        assertTrue(trip.saving.problems.getValue(0).contains("changed"))
    }

    @Test fun shareChecksTheCopiesAgainAfterPreview() {
        prepare(fixture(Color.BLUE))
        ui.runOnIdle { trip.save() }
        finish()
        ui.onNodeWithText("Share 1 photo").performScrollTo().performClick()
        finish()
        assertEquals(ShareFormat.JPEG, trip.sharing.prepared?.format)
        ui.onNodeWithText("Review original files").performScrollTo().performClick()
        finish()
        assertEquals(ShareFormat.ORIGINAL, trip.sharing.prepared?.format)
        ui.onNodeWithText("Send originals with location and camera details").performScrollTo().assertIsDisplayed()
        ui.onNodeWithText("Review JPEGs without photo metadata").performScrollTo().performClick()
        finish()
        assertEquals(ShareFormat.JPEG, trip.sharing.prepared?.format)
        assertFalse(trip.sharing.openChooser)
        ui.onNodeWithText("Send JPEGs without photo metadata").performScrollTo().assertIsDisplayed()
        ui.onNodeWithText("Cancel").performScrollTo().performClick()
        deleteFixture(trip.copies.getValue(0).toUri())
        ui.runOnIdle { trip.share() }
        finish()
        assertEquals(0, trip.saved)
        assertNull(trip.sharing.prepared)
    }

    @Test fun offlineGalleryCanBePreviewedAndClosedWithoutSending() {
        prepare(fixture(Color.BLUE))
        ui.runOnIdle { trip.save() }
        finish()
        ui.onNodeWithText("Save gallery file").performScrollTo().performClick()
        finish()
        assertEquals(ShareFormat.GALLERY, trip.sharing.prepared?.format)
        ui.onNodeWithText("Preview offline").performScrollTo().performClick()
        ui.onNodeWithText("Close preview").performClick()
        ui.onNodeWithText("Cancel").performScrollTo().performClick()
        ui.runOnIdle {
            assertNull(trip.sharing.prepared)
            assertFalse(trip.sharing.openChooser)
        }
    }

    @Test fun correctedNameAndCollisionSuffixMatchTheWrittenPath() {
        prepare(fixture(Color.BLUE))
        ui.runOnIdle { trip.save() }
        finish()
        ui.runOnIdle {
            trip.editAsNew(rename = true)
            trip.name = "$albumName/:"
        }
        ui.onNodeWithText("Remove / and : from the name.").performScrollTo().assertIsDisplayed()
        ui.onNodeWithText("Use “$albumName”").performScrollTo().performClick()
        ui.runOnIdle { trip.back() }
        assertEquals(albumName, trip.name)
        ui.runOnIdle { trip.go(Step.GALLERY) }
        ui.waitUntil(10_000) {
            ui.onAllNodes(hasText("Save 1 copy") and isEnabled()).fetchSemanticsNodes().isNotEmpty()
        }
        val destination = "$ALBUM_ROOT$albumName (2)"
        ui.onNodeWithText(destination).performScrollTo().assertIsDisplayed()
        ui.onNodeWithText("Save 1 copy").performScrollTo().performClick()
        finish()
        val copy = trip.copies.getValue(0).toUri()
        resolver.query(copy, arrayOf(Media.RELATIVE_PATH), null, null, null)!!.use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals("$destination/", cursor.getString(0))
        }
        ui.onNodeWithText("$albumName (2)").assertIsDisplayed()
    }

    @Test fun readingFailsForAllThenOneOriginalComesBack() {
        val first = fixture(Color.BLUE)
        val second = fixture(Color.GREEN)
        val bytes = files.first().readBytes()
        assertTrue(files.all { it.exists() })
        prepare(first, second)
        files.forEach { assertTrue(it.delete()) }
        assertFalse(resolver.canReadAny(listOf(first, second)))
        // Force a fresh access check with the same originals.
        ui.runOnIdle { trip.go(Step.RESULTS) }
        ui.runOnIdle { trip.go(Step.GALLERY) }
        ui.waitUntil(10_000) {
            ui.onAllNodesWithText("Restore photo access").fetchSemanticsNodes().isNotEmpty()
        }
        ui.onNodeWithText("Save 2 copies").assertDoesNotExist()
        assertFalse(trip.saving.started)
        files.first().writeBytes(bytes)
        assertTrue(resolver.canReadAny(listOf(second, first)))
        ui.onNodeWithText("Check again").performScrollTo().performClick()
        ui.waitUntil(10_000) {
            ui.onAllNodes(hasText("Save 2 copies") and isEnabled()).fetchSemanticsNodes().isNotEmpty()
        }
        ui.onNodeWithText("Save 2 copies").performScrollTo().assertIsEnabled().performClick()
        finish()
        assertEquals(albumName, trip.folder)
        assertFalse(trip.readyToShare)
        assertEquals(setOf(0), trip.copies.keys)
        val firstCopy = trip.copies[0]
        val replacement = fixture(Color.GREEN)
        ui.runOnIdle { trip.relink(1, replacement.uri.toUri(), trip.saving.id) }
        finish()
        ui.runOnIdle { trip.save() }
        finish()
        assertTrue(trip.readyToShare)
        assertEquals(firstCopy, trip.copies[0])
    }

    @Test fun verificationKeepsExpandedFilesAndReturnsToTheSamePhoto() {
        prepare(fixture(Color.BLUE), fixture(Color.RED))
        ui.runOnIdle { trip.save() }
        finish()
        ui.onNodeWithText(albumName).assertIsDisplayed()
        ui.onNodeWithText("Album details").performScrollTo().performClick()
        ui.onNodeWithText("Show saved files").performScrollTo().performClick()
        ui.onNodeWithText("View saved photo 2").performScrollTo().assertIsDisplayed()
        ui.runOnIdle {
            trip.saving.returnFile = 1
            trip.onResume()
        }
        finish()
        ui.onNodeWithText("Copy filename for photo 2").performScrollTo().assertIsDisplayed()
        assertTrue(trip.saving.detailsOpen && trip.saving.filesOpen)
    }

    @Test fun galleryUsesTheFolderNameAndReportsTheNameChosenInThePicker() {
        prepare(fixture(Color.BLUE))
        ui.runOnIdle { trip.save() }
        finish()
        val file = File.createTempFile("chosen-", ".html", context.cacheDir.resolve("shared")).also { files.add(it) }
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.share", file)
        val picker = object : ActivityResultRegistryOwner {
            override val activityResultRegistry = object : ActivityResultRegistry() {
                override fun <I, O> onLaunch(requestCode: Int, contract: ActivityResultContract<I, O>,
                    input: I, options: ActivityOptionsCompat?) {
                    check(contract is CreateDocument)
                    assertEquals("$albumName.html", input)
                    dispatchResult(requestCode, uri)
                }
            }
        }
        val current = trip
        ui.runOnIdle {
            ui.activity.setContent {
                Theme {
                    CompositionLocalProvider(LocalActivityResultRegistryOwner provides picker) {
                        Column(Modifier.verticalScroll(rememberScrollState())) { ShareActions(current) }
                    }
                }
            }
        }
        ui.onNodeWithText("Save gallery file").performScrollTo().performClick()
        finish()
        ui.onNodeWithText("Choose where to save").performScrollTo().performClick()
        finish()
        ui.onNodeWithText("${file.name} saved.").performScrollTo().assertIsDisplayed()
        ui.onNodeWithText("Open gallery file").performScrollTo().assertIsDisplayed()
        assertTrue(file.readText().contains("data:image/jpeg;base64,"))
        assertFalse(trip.sharing.openChooser)
    }
}

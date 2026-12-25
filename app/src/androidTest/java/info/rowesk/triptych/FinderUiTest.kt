package info.rowesk.triptych

import android.content.ContentValues
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.provider.MediaStore.Images.Media
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.exifinterface.media.ExifInterface
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import java.io.File
import java.time.LocalDate
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale

class FinderUiTest {
    @get:Rule val ui = createAndroidComposeRule<MainActivity>()
    private val trip get() = ui.activity.trip
    private val media get() = ui.activity.contentResolver

    private fun access(scope: PhotoScope, place: Boolean = false, pick: () -> Unit = {}) =
        PhotoLibrary(scope, revision = 1, blocked = false, locationBlocked = false,
            denied = scope == PhotoScope.NONE, locationDenied = !place, locationAllowed = place,
            canSuggest = false, pick = pick, access = {}, search = {}, settings = {})

    @Test fun denialLeadsWithThePickerAndKeepsDatePermissionAvailable() {
        var picked = false
        val library = access(PhotoScope.NONE) { picked = true }
        ui.runOnIdle {
            ui.activity.setContent { Theme { Column(Modifier.verticalScroll(rememberScrollState())) {
                Source(trip, library)
            } } }
        }
        val picker = ui.onNodeWithText("Choose photos")
        val allow = ui.onNodeWithText("Allow photo access")
        assertTrue(picker.fetchSemanticsNode().boundsInRoot.top < allow.fetchSemanticsNode().boundsInRoot.top)
        picker.performClick()
        ui.runOnIdle { assertTrue(picked) }
    }

    @Test fun areaCountsStayDistinctAndClearKeepsLocalNames() {
        val photos = List(4) { Photo("content://fixture/$it", 1_700_000_000_000L + it * 86_400_000L) }
        val tags = linkedMapOf(photos[0] to Geo(0.0, 179.81), photos[1] to Geo(0.0, 179.99),
            photos[2] to Geo(0.0, -179.81))
        val (areas, members) = groupPlaces(tags)
        val library = access(PhotoScope.FULL, place = true)
        ui.runOnIdle {
            trip.batch = photos
            trip.tags = tags
            trip.areas = areas
            trip.imports.members = members
            trip.imports.labels = mapOf(areas.first().cover.uri to "Amalfi")
            ui.activity.setContent { Theme { Places(trip, library) } }
        }
        fun tap(label: String) {
            ui.onNode(hasScrollToIndexAction()).performScrollToNode(hasText(label))
            ui.onNodeWithText(label).performClick()
        }
        tap("All")
        ui.onNodeWithText("Use 1 photo").assertIsEnabled()
        tap("Area 2")
        tap("Amalfi")
        ui.onNodeWithText("Use 4 photos").assertIsEnabled()
        tap("Clear")
        ui.onNodeWithText("Amalfi").assertExists()
        ui.onNodeWithText("Use 0 photos").assertIsNotEnabled()
    }

    // Use a real MediaStore row. The only file removed is the one this test inserted.
    private fun insertArchive(): Uri {
        val test = InstrumentationRegistry.getInstrumentation().context
        val stamp = LocalDate.of(1968, 2, 13).atTime(12, 30)
        val name = test.assets.list("trip")!!.first()
        val values = ContentValues().apply {
            put(Media.DISPLAY_NAME, "triptych-archive-${System.nanoTime()}.jpg")
            put(Media.MIME_TYPE, "image/jpeg")
            put(Media.RELATIVE_PATH, "Pictures/TriptychFixture/")
            put(Media.DATE_TAKEN, stamp.toInstant(ZoneOffset.UTC).toEpochMilli())
            put(Media.IS_PENDING, 1)
        }
        val temp = File.createTempFile("archive", ".jpg", ui.activity.cacheDir)
        try {
            test.assets.open("trip/$name").use { input ->
                val image = BitmapFactory.decodeStream(input)
                try {
                    temp.outputStream().use { check(image.compress(Bitmap.CompressFormat.JPEG, 90, it)) }
                } finally { image.recycle() }
            }
            ExifInterface(temp).apply {
                val date = stamp.format(DateTimeFormatter.ofPattern("yyyy:MM:dd HH:mm:ss", Locale.US))
                setAttribute(ExifInterface.TAG_DATETIME_ORIGINAL, date)
                setAttribute(ExifInterface.TAG_DATETIME, date)
                setAttribute(ExifInterface.TAG_OFFSET_TIME_ORIGINAL, "+00:00")
                saveAttributes()
            }
            val uri = checkNotNull(media.insert(Media.EXTERNAL_CONTENT_URI, values))
            try {
                media.openOutputStream(uri, "wt")!!.use { output -> temp.inputStream().use { it.copyTo(output) } }
                media.update(uri, ContentValues().apply { put(Media.IS_PENDING, 0) }, null, null)
                return uri
            } catch (e: Throwable) {
                media.delete(uri, null, null)
                throw e
            }
        } finally { temp.delete() }
    }

    @Test fun archiveDateAndLatestRangeSurviveRepeatedChanges() {
        val uri = insertArchive()
        try {
            val archive = media.picked(uri)
            assertTrue(archive.knownDate && archive.time < 0)
            val day = archive.time.localDate()
            assertEquals(1968, day.year)
            val indexed = media.query(uri, arrayOf(Media.DATE_TAKEN), null, null, null)!!.use {
                it.moveToFirst() && !it.isNull(0)
            }
            // Android 10 can expose EXIF only through an explicit picker grant.
            if (!indexed) return
            assertTrue(media.trip(day, day).any { it.uri == uri.toString() })
            val library = access(PhotoScope.SELECTED)
            ui.runOnIdle {
                trip.imports.direct = listOf(Photo("content://fixture/added", 0L))
                trip.from = day
                trip.through = day
                ui.activity.setContent { Theme { Column(Modifier.verticalScroll(rememberScrollState())) {
                    Dates(trip, library)
                } } }
            }
            ui.onNodeWithText("Searching selected photos only").assertExists()
            repeat(4) {
                ui.onNodeWithText("Last 7 days").performScrollTo().performClick()
                ui.onNodeWithText("Undo").performScrollTo().performClick()
            }
            ui.waitUntil(10_000) {
                trip.imports.range == (day to day) && trip.imports.stats?.total?.let { it > 0 } == true
            }
            ui.onNodeWithText("Use only these dates").performScrollTo().performClick()
            ui.runOnIdle { assertTrue(trip.imports.directForSearch().isEmpty()) }
            ui.onNodeWithText("Narrow by place").performScrollTo().performClick()
            ui.onNodeWithText("Android hasn’t shared photo locations", substring = true).assertExists()
            ui.onNodeWithText("Narrow by place").performClick()
            ui.onNodeWithText("Android hasn’t shared photo locations", substring = true).assertDoesNotExist()
            ui.onNodeWithText("Find photos").assertIsEnabled()
        } finally { media.delete(uri, null, null) }
    }
}

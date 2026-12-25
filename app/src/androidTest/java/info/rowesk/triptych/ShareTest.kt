package info.rowesk.triptych

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import androidx.core.content.FileProvider
import androidx.exifinterface.media.ExifInterface
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.util.Base64
import java.util.concurrent.CancellationException

class ShareTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val dir = context.cacheDir.resolve("shared").apply { mkdirs() }
    private val generated = mutableListOf<File>()
    private val shares = mutableListOf<PreparedShare>()

    @After fun cleanup() {
        shares.forEach { it.discard() }
        generated.forEach { it.delete() }
    }

    private fun fixture(color: Int = Color.BLACK): File {
        val file = File.createTempFile("camera-", ".jpg", dir).also { generated.add(it) }
        val image = Bitmap.createBitmap(2200, 320, Bitmap.Config.ARGB_8888)
        image.eraseColor(color)
        file.outputStream().use { assertTrue(image.compress(Bitmap.CompressFormat.JPEG, 92, it)) }
        image.recycle()
        ExifInterface(file).apply {
            setLatLong(40.63, 14.48)
            setAttribute(ExifInterface.TAG_DATETIME_ORIGINAL, "2026:06:12 09:30:00")
            setAttribute(ExifInterface.TAG_MODEL, "Private camera")
            saveAttributes()
        }
        return file
    }
    private fun uri(file: File) = FileProvider.getUriForFile(context, "${context.packageName}.share", file).toString()
    private fun checkStill(bytes: ByteArray, edge: Int) {
        val exif = ExifInterface(bytes.inputStream())
        assertNull(exif.latLong)
        assertNull(exif.getAttribute(ExifInterface.TAG_MODEL))
        assertNull(exif.getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL))
        val image = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
        assertEquals(edge, image.width)
        assertTrue(image.width > image.height * 6)
        image.recycle()
    }

    @Test fun directSharesUseTemporaryReadOnlyGrantsAndStripMetadataUnlessRequested() {
        val file = fixture()
        val sources = mapOf(0 to uri(file), 3 to uri(fixture()))
        val jpeg = context.prepareShare(ShareFormat.JPEG, "Private place", sources).also { shares.add(it) }
        val intent = context.shareIntent(jpeg)
        assertEquals(Intent.ACTION_SEND_MULTIPLE, intent.action)
        assertEquals("image/jpeg", intent.type)
        assertEquals(Intent.FLAG_GRANT_READ_URI_PERMISSION, intent.flags)
        assertFalse(intent.hasExtra(Intent.EXTRA_TEXT))
        val clip = intent.clipData!!
        assertEquals(2, clip.itemCount)
        repeat(2) { index ->
            val shared = clip.getItemAt(index).uri
            assertFalse(shared.toString() in sources.values)
            assertEquals("${context.packageName}.share", shared.authority)
            val bytes = context.contentResolver.openInputStream(shared)!!.use { it.readBytes() }
            checkStill(bytes, 2048)
        }
        val original = context.prepareShare(ShareFormat.ORIGINAL, "", mapOf(0 to uri(file))).also { shares.add(it) }
        assertArrayEquals(file.readBytes(), original.files.single().readBytes())
        assertEquals(Intent.ACTION_SEND, context.shareIntent(original).action)
    }

    @Test fun offlineGalleryContainsOnlyOneStrippedFrameAndEscapesTheTitle() {
        val photo = uri(fixture())
        val gallery = context.prepareShare(ShareFormat.GALLERY, "<script>private & sun</script>", mapOf(2 to photo))
            .also { shares.add(it) }
        val html = gallery.files.single().readText()
        assertTrue(html.contains("&lt;script&gt;private &amp; sun&lt;/script&gt;"))
        assertTrue(html.contains("1 photo</header>"))
        assertFalse(html.contains("1 photos"))
        assertFalse(html.contains("content://"))
        assertFalse(html.contains("{{"))
        assertFalse(html.contains("<!--frames-->"))
        assertTrue(html.contains("<noscript>"))
        assertTrue(html.contains("default-src 'none'"))
        val marker = "data:image/jpeg;base64,"
        assertEquals(html.indexOf(marker), html.lastIndexOf(marker))
        checkStill(Base64.getDecoder().decode(html.substringAfter(marker).substringBefore('"')), 1600)
        assertEquals("text/html", context.shareIntent(gallery).type)
    }

    @Test fun coverUsesTheChosenSavedPositionAndLeavesTheNumberedFramesInOrder() {
        val first = uri(fixture(Color.RED))
        val cover = uri(fixture(Color.BLUE))
        val gallery = context.prepareShare(ShareFormat.GALLERY, "South (2)", mapOf(1 to first, 4 to cover),
            coverIndex = 4, coverFocus = .75f).also { shares.add(it) }
        val html = gallery.files.single().readText()
        assertTrue(html.contains("South (2)"))
        assertTrue(html.contains("2 photos</header>"))
        assertTrue(html.contains("object-fit:cover;object-position:75% 75%"))
        val frames = html.split("data:image/jpeg;base64,").drop(1).map {
            Base64.getDecoder().decode(it.substringBefore('"'))
        }
        assertEquals(3, frames.size)
        checkStill(frames[0], 400)
        checkStill(frames[1], 1600)
        checkStill(frames[2], 1600)
        val blue = frames.map { bytes ->
            val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
            val pixel = bitmap.getPixel(0, 0)
            bitmap.recycle()
            Color.blue(pixel) > Color.red(pixel)
        }
        assertEquals(listOf(true, false, true), blue)
    }

    @Test fun errorsAndCancellationDiscardPartialSharesAndPruningKeepsRecentHandoffs() {
        val photo = uri(fixture())
        val active = context.prepareShare(ShareFormat.JPEG, "", mapOf(0 to photo)).also { shares.add(it) }
        val old = context.prepareShare(ShareFormat.GALLERY, "", mapOf(0 to photo)).also { shares.add(it) }
        val oldFile = old.files.single()
        assertTrue(oldFile.setLastModified(System.currentTimeMillis() - 90_000_000L))
        context.pruneShares()
        assertFalse(oldFile.exists())
        assertTrue(active.files.single().exists())
        val before = dir.listFiles()!!.toSet()
        val absent = uri(dir.resolve("absent-${System.nanoTime()}.jpg"))
        for (format in ShareFormat.entries) {
            val failed = runCatching { context.prepareShare(format, "", mapOf(0 to photo, 4 to absent)) }.exceptionOrNull()
            assertTrue(failed is ReviewError && failed.message.orEmpty().contains("photo 5"))
            var next = 0
            val stopped = runCatching {
                context.prepareShare(format, "", mapOf(0 to photo, 1 to photo)) {
                    if (next++ == 1) throw CancellationException()
                }
            }.exceptionOrNull()
            assertTrue(stopped is CancellationException)
            assertEquals(before, dir.listFiles()!!.toSet())
        }
    }
}

package info.rowesk.triptych

import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class AlbumChangesTest {
    private val a = Photo("a", 300)
    private val b = Photo("b", 100)
    private val c = Photo("c", 200)
    private val d = Photo("d", 150)
    private val e = Photo("e", 400)
    private val original = manualAlbum(listOf(a, b, c))
    private fun album(vararg photos: Photo) = manualAlbum(photos.toList())

    @Test fun addingOnePhotoDoesNotReportEveryFollowingNumberAsAMove() {
        val preview = album(a, d, b, c)
        assertEquals(listOf(AlbumChange(null, d, null, 1)), albumChanges(original, preview))
        assertEquals(listOf(AlbumChange(d, null, 1, null)), albumChanges(preview, original))
    }

    @Test fun aReplacementShowsBothPositionsInDateOrder() {
        val before = original.copy(byDate = true)
        val after = album(a, e, c).copy(byDate = true)
        assertEquals(listOf(AlbumChange(b, e, 0, 2)), albumChanges(before, after))
        assertSame(before, after.restorePhoto(before, b, e, setOf(a.uri), emptyMap()))
    }

    @Test fun reorderedKeptPhotosAreNotReplacements() {
        val after = album(c, b, a)
        assertEquals("Same photos, new order", changeSummary(original, after, emptySet()))
        val moves = albumChanges(original, after)
        assertTrue(moves.all { it.moved })
        assertEquals(listOf(c, a), moves.map { it.after })
        assertEquals(listOf(2, 0), moves.map { it.positionBefore })
        assertEquals(listOf(0, 2), moves.map { it.positionAfter })
    }

    @Test fun returningOnePhotoKeepsOtherReplacementsAndPins() {
        val after = album(d, b, e)
        assertEquals(2, albumChanges(original, after).size)
        val restored = requireNotNull(after.restorePhoto(original, c, e, setOf(d.uri), emptyMap()))
        assertEquals(listOf(d, b, c), restored.visiblePhotos())
        assertNull(after.restorePhoto(original, a, d, setOf(d.uri), emptyMap()))
        assertNull(after.restorePhoto(original, a, b, emptySet(), emptyMap()))
        assertNull(after.restorePhoto(original, a, c, emptySet(), emptyMap()))
        assertNull(after.restorePhoto(original, a, null, emptySet(), mapOf(a.uri to "dupe", e.uri to "dupe")))
    }

    @Test fun restoringAfterResizePreservesHiddenStoryOrderAndCapsSize() {
        assertSame(original, album(a, c).restorePhoto(original, b, null, emptySet(), emptyMap()))
        val full = manualAlbum(List(MAX_PICKS) { Photo("other$it", 0) })
        assertNull(full.restorePhoto(original, b, null, emptySet(), emptyMap()))
    }

    @Test fun unchangedVisibleOrderPreservesManualAlternativesAndReasons() {
        val different = original.copy(moments = original.moments.map {
            Moment(listOf(Frame(it.pick.photo, "Automatic")))
        })
        assertSame(original, different.keepUnchanged(original))
        assertTrue(albumChanges(original, different).isEmpty())
        val reordered = album(b, a, c)
        assertSame(reordered, reordered.keepUnchanged(original))
    }

    @Test fun pinningTheEndsProtectsThemDuringStoryChangesOnly() {
        val shuffled = album(b, c, d, a)
        assertEquals(listOf(a, b, d, c), shuffled.protectEnds(a.uri, c.uri).visiblePhotos())
        val dated = shuffled.copy(byDate = true)
        assertSame(dated, dated.protectEnds(a.uri, c.uri))
    }

    @Test fun replacingThenResizingProtectsTheNewPinAndTheExistingOne() = runBlocking {
        val preview = original.useLocal(d, 1, setOf(a.uri), emptyMap())
        val pins = setOf(a.uri, d.uri)
        val photos = listOf(a, b, c, d, e)
        val pool = photos.mapIndexed { i, photo ->
            Candidate(photo, java.util.Random(i.toLong()).nextLong(), 110, 15.0, "digest$i")
        }
        val features = photos.mapIndexed { i, photo ->
            photo.uri to Signals(FloatArray(photos.size) { if (it == i) 1f else 0f }, emptySet(), emptyList())
        }.toMap()
        val reduced = resizeAlbum(preview, pool, features, pins, 2, Direction())
        assertEquals(pins, reduced.pickIds())
        val restored = resizeAlbum(preview, pool, features, pins, 3, Direction())
        assertSame(preview, restored)
        assertEquals(listOf(a, d, c), restored.visiblePhotos())
    }

    @Test fun peopleCountUsesPhotosWithDetectedFacesInsteadOfGuessingFromLabels() {
        val portrait = Portrait(null, null, 1.0, false)
        val features = mapOf(
            a.uri to Signals(floatArrayOf(), emptySet(), listOf(portrait, portrait)),
            b.uri to Signals(floatArrayOf(), setOf("people"), emptyList())
        )
        assertEquals(1, original.peopleCount(features))
    }
}

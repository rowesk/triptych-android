package info.rowesk.triptych

import org.junit.Assert.*
import org.junit.Test
import java.util.Random

class OnDeviceTest {
    private fun shot(i: Int, hash: Long, focus: Double = 20.0) =
        Candidate(Photo("content://test/$i", (i + 1) * 86400000L), hash, 120, focus, "digest$i")

    @Test fun repeatsAcrossDaysOfferOnlyClearAlternatives() {
        val photos = listOf(shot(0, 0, 11.0), shot(1, 1, 2.0), shot(2, 2), shot(3, -1))
        val album = onDeviceAlbum(photos, emptySet())
        assertEquals(listOf(photos[2].photo, photos[3].photo), album.moments.map { it.pick.photo })
        assertEquals(photos[0].photo, album.moments.first().frames.drop(1).single().photo)
        assertTrue(album.byDate)
    }

    @Test fun pinsSurviveAndFramesAreUnique() {
        val rng = Random(42)
        val photos = List(5000) { shot(it, rng.nextLong()) }
        val last = photos.last().copy(focus = 0.0)
        val album = onDeviceAlbum(photos.dropLast(1) + last, setOf(last.photo.uri))
        assertEquals(20, album.moments.size)
        assertEquals(last.photo, album.moments.last().pick.photo)
        val all = album.moments.flatMap { it.frames }.map { it.photo.uri }
        assertEquals(all.distinct(), all)
    }

    @Test(expected = ReviewError::class) fun neverDropExtraPinsSilently() {
        val photos = List(21) { shot(it, 1) }
        onDeviceAlbum(photos, photos.map { it.photo.uri }.toSet())
    }
}

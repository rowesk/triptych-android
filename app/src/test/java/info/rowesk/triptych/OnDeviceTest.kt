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

    @Test fun flexibleTargetsAndFreeEdits() {
        val rng = Random(77)
        val photos = List(110) { shot(it, rng.nextLong()) }
        for (target in listOf(1,10,20,25,30,50,100)) {
            val album = onDeviceAlbum(photos, emptySet(), target)
            assertEquals(target, album.moments.size)
            assertNull(album.shortOf)
        }
        for (target in listOf(0,101)) assertThrows(IllegalArgumentException::class.java) {
            onDeviceAlbum(photos, emptySet(), target)
        }
        val few = onDeviceAlbum(photos.take(3), emptySet(), 50)
        assertEquals(50, few.shortOf)
        assertEquals(3, few.moments.size)
        val more = few.useLocal(photos[4].photo, null, emptySet(), emptyMap())
        assertEquals(4, more.moments.size)
        assertNull(more.shortOf)
    }

    @Test fun suggestionsAccountForDaysRepeatsAndPins() {
        val rng = Random(5)
        val trip = List(40) { shot(it, rng.nextLong()) }
        val day = trip.map { it.copy(photo = it.photo.copy(time = 1L)) }
        assertTrue(suggestedSize(day, emptySet()) < suggestedSize(trip, emptySet()))
        assertEquals(1, suggestedSize(trip.map { it.copy(hash=0) }, emptySet()))
        assertEquals(40, suggestedSize(day, day.map { it.photo.uri }.toSet()))
    }
}

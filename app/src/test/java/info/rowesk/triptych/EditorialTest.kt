package info.rowesk.triptych

import java.time.LocalDate
import java.util.Random
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test

class EditorialTest {
    private val morning = LocalDate.of(2026, 6, 3).start() + 9 * 3_600_000L
    private fun shot(i: Int, minute: Int = i * 30, focus: Double = 18.0) =
        Candidate(Photo("p$i", morning + minute * 60_000L), Random(i.toLong()).nextLong(), 120, focus, "d$i")

    private fun signals(i: Int, label: String = "food", faces: List<Portrait> = emptyList()) =
        Signals(FloatArray(24) { if (it == i) 1f else 0f }, setOf(label), faces)

    @Test fun directionsChangeTheWinner() = runBlocking {
        val pool = listOf(shot(0), shot(1))
        suspend fun winner(a: Signals, b: Signals, style: AlbumStyle = AlbumStyle.HIGHLIGHTS,
                           emphasis: Emphasis = Emphasis.BALANCED) =
            curatedAlbum(pool, emptySet(), 1, mapOf("p0" to a, "p1" to b), Direction(style, emphasis))
                .moments.single().pick.photo.uri
        val detail = signals(0)
        val coast = signals(1, "beach")
        val face = Portrait(null, null, 0.0, false)
        val group = signals(1, "person", listOf(face, face))
        assertEquals("p0", winner(detail, coast))
        assertEquals("p1", winner(detail, coast, AlbumStyle.POSTCARD))
        assertEquals("p1", winner(coast, detail, AlbumStyle.DETAILS))
        assertEquals("p1", winner(signals(0, "person", listOf(face)), group, AlbumStyle.FAMILY))
        assertEquals("p1", winner(group, coast, emphasis = Emphasis.PLACES))
        assertEquals("p1", winner(detail, signals(1, "party"), emphasis = Emphasis.CANDID))
        val clean = detail.copy(composition = Composition(placement = 1.0, separation = 1.0, range = 1.0))
        assertEquals("p1", winner(group, clean, AlbumStyle.PHOTOGRAPHER))
        assertEquals("p1", winner(group, clean, AlbumStyle.SOCIAL))
        assertEquals("p1", winner(clean, group, emphasis = Emphasis.PEOPLE))
    }

    @Test fun varietyFavoursANewSubjectAndTheCoverReflectsTheStyle() = runBlocking {
        val pool = listOf(shot(0), shot(1), shot(2, focus = 5.0))
        val features = mapOf("p0" to signals(0), "p1" to signals(1), "p2" to signals(2, "beach"))
        val pins = setOf("p0")
        val standard = curatedAlbum(pool, pins, 2, features)
        val varied = curatedAlbum(pool, pins, 2, features, Direction(emphasis = Emphasis.VARIETY))
        assertEquals(setOf("p0", "p1"), standard.pickIds())
        assertEquals(setOf("p0", "p2"), varied.pickIds())
        val candidates = pool.associateBy { it.photo.uri }
        assertEquals("p2", styleCover(varied, AlbumStyle.POSTCARD, candidates, features, pins).first().uri)
        assertEquals("p0", styleCover(varied, AlbumStyle.DETAILS, candidates, features, pins).first().uri)
        assertEquals("1 in · 1 out · 1 pinned", changeSummary(standard, varied, pins))
    }

    @Test fun refreshKeepsPinsAndCanKeepAClearlyBetterShot() = runBlocking {
        val pool = listOf(shot(0), shot(1), shot(2), shot(3, focus = 2.0))
        val features = pool.mapIndexed { i, c -> c.photo.uri to signals(i) }.toMap()
        suspend fun refresh() = curatedAlbum(pool, setOf("p0"), 2, features, previous = setOf("p0", "p1"))
        val album = refresh()
        assertEquals(album, refresh())
        assertEquals(setOf("p0", "p2"), album.moments.map { it.pick.photo.uri }.toSet())
        val strong = curatedAlbum(pool.drop(2), emptySet(), 1, features, previous = setOf("p2"))
        assertEquals("p2", strong.moments.single().pick.photo.uri)
    }

    @Test fun storyAndGemsFindAnotherOutingOnTheSameDay() = runBlocking {
        val pool = listOf(shot(0), shot(1), shot(2, 240, 9.0))
        val features = pool.mapIndexed { i, c -> c.photo.uri to signals(i) }.toMap()
        suspend fun picks(style: AlbumStyle) = curatedAlbum(pool, setOf("p0"), 2, features, Direction(style))
        val highlights = picks(AlbumStyle.HIGHLIGHTS)
        assertEquals("p1", highlights.moments.last().pick.photo.uri)
        assertEquals("p2", picks(AlbumStyle.STORY).moments.last().pick.photo.uri)
        val gems = hiddenGems(pool, features, Album(highlights.moments.take(1)))
        assertEquals("p2", gems.first().photo.uri)
        assertTrue(gems.first().reason.contains("missing"))
    }

    @Test fun gemsRespectSwapsRejectCopiesAndWeakShotsAndLimitResults() = runBlocking {
        val pool = List(20) { shot(it) }.toMutableList()
        pool[2] = pool[2].copy(digest = pool[1].digest)
        pool[3] = pool[3].copy(focus = 2.0)
        pool[4] = pool[4].copy(light = 252)
        val features = pool.mapIndexed { i, c -> c.photo.uri to signals(i) }.toMap().toMutableMap()
        features["p0"] = signals(1)
        features["p5"] = signals(1).copy(vector = FloatArray(24).apply { this[1] = .9f; this[5] = .436f })
        features["p6"] = signals(7)
        val album = Album(listOf(Moment(pool.take(2).map { Frame(it.photo, "") }, choice = 1)))
        val gems = hiddenGems(pool, features, album)
        assertEquals(8, gems.size)
        assertEquals(gems, hiddenGems(pool, features, album))
        assertTrue(gems.none { it.photo in pool.take(6).map { c -> c.photo } })
        assertEquals(1, gems.count { it.photo.uri in setOf("p6", "p7") })
        assertTrue(hiddenGems(pool, features - "p1", album).isEmpty())
    }

    @Test fun undatedPicksCannotEstablishAMissedOuting() = runBlocking {
        val undated = shot(0).copy(photo = Photo("p0", 0L))
        val album = Album(listOf(Moment(listOf(Frame(undated.photo, "")))))
        val gems = hiddenGems(listOf(undated, shot(1)), mapOf("p0" to signals(0), "p1" to signals(1)), album)
        assertFalse(gems.single().reason.contains("missing"))
    }

    @Test fun cancelledReviewStopsBeforeReadingFeatures() = runBlocking {
        val pool = List(MAX_SOURCE) { shot(it) }
        val job = launch {
            cancel()
            curatedAlbum(pool, emptySet(), MAX_PICKS, emptyMap())
            fail("Cancelled review continued")
        }
        job.join()
        assertTrue(job.isCancelled)
    }
}

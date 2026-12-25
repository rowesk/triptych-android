package info.rowesk.triptych

import org.junit.Assert.*
import org.junit.Test

class AlbumEditsTest {
    private fun photo(i: Int) = Photo("content://trip/$i", i * 100L)
    private fun moment(vararg ids: Int) = Moment(ids.map { Frame(photo(it), "Frame $it") })
    private val picks = Album(listOf(moment(3, 4), moment(1, 2), moment(7, 8, 9)))

    @Test fun movingASelectionLeavesSwapsIntact() {
        val changed = picks.movePick(2, 0)
        assertEquals(listOf(7, 3, 1).map(::photo), changed.moments.map { it.pick.photo })
        assertEquals(picks.moments[2], changed.moments.first())
        val ordered = changed.copy(byDate = true)
        assertEquals(listOf(2, 1, 0), ordered.order)
        assertEquals(changed, ordered.copy(byDate = false))
        assertEquals(picks, changed.movePick(0, 2))
        assertThrows(IllegalArgumentException::class.java) { ordered.movePick(1, 0) }
    }

    @Test fun manualSelectionsAreBoundedAndDistinct() {
        val full = manualAlbum((1..MAX_PICKS).map(::photo))
        assertThrows(IllegalArgumentException::class.java) { full.useLocal(photo(MAX_PICKS + 1), null, emptySet(), emptyMap()) }
        assertThrows(IllegalArgumentException::class.java) { manualAlbum(listOf(photo(1), photo(1))) }
        assertThrows(IllegalArgumentException::class.java) { manualAlbum(emptyList()) }
        assertThrows(IllegalArgumentException::class.java) { manualAlbum((0..MAX_PICKS).map(::photo)) }
        assertEquals(MAX_PICKS, full.useLocal(photo(MAX_PICKS + 1), 0, emptySet(), emptyMap()).moments.size)
    }

    @Test fun pinnedPicksSurviveRemovalAndReplacement() {
        val pinned = setOf(photo(3).uri)
        assertThrows(IllegalArgumentException::class.java) { picks.removePick(0, pinned) }
        assertThrows(IllegalArgumentException::class.java) { picks.useLocal(photo(10), 0, pinned, emptyMap()) }
        assertEquals(listOf(picks.moments[0], picks.moments[2]), picks.removePick(1, pinned).moments)
    }

    @Test fun promotingAnAlternativeMaintainsGlobalUniquenessAndChoice() {
        assertEquals(picks.swap(0, 1), picks.useLocal(photo(4), 0, emptySet(), emptyMap()))
        val changed = picks.swap(2, 2).useLocal(photo(7), null, emptySet(), emptyMap())
        assertEquals(photo(9), changed.moments[2].pick.photo)
        assertEquals(1, changed.moments[2].choice)
        assertEquals(photo(7), changed.moments.last().pick.photo)
        val photos = changed.moments.flatMap { m -> m.frames.map { it.photo.uri } }
        assertEquals(photos.distinct(), photos)
        assertEquals(7, photos.size)
    }

    @Test fun distinctUrisForTheSameFrameCannotDuplicatePicks() {
        val digests = mapOf(photo(10).uri to "a", photo(1).uri to "a")
        assertThrows(IllegalArgumentException::class.java) { picks.useLocal(photo(10), null, emptySet(), digests) }
        assertThrows(IllegalArgumentException::class.java) { picks.useLocal(photo(1), 0, emptySet(), emptyMap()) }
    }

    @Test fun replacingKeepsPriorChoiceAndRespectsDraftLimits() {
        val old = Album(listOf(moment(1,2,3,4,5,6,7).copy(choice = 6)))
        val next = old.useLocal(photo(9), 0, emptySet(), emptyMap())
        val moment = next.moments.single()
        assertEquals(7, moment.frames.size)
        assertEquals(photo(9), moment.pick.photo)
        assertEquals(photo(7), moment.frames[1].photo)
        assertEquals(photo(7), old.moments.single().pick.photo)
        val draft = Project(next, "Trip", "", emptyMap(), emptySet(), emptyMap(), null)
        assertEquals(next, Project.decode(draft.encode()).album)
    }

    @Test fun removingOneOfTwoPicksReturnsToStoryOrder() {
        val old = Album(listOf(moment(0), moment(1)), byDate = true)
        val next = old.removePick(1, emptySet())
        assertFalse(next.byDate)
        assertEquals(photo(0), next.moments.single().pick.photo)
        assertThrows(IllegalArgumentException::class.java) { next.removePick(0, emptySet()) }
    }
}

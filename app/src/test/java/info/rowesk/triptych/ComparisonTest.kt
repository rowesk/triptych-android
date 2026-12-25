package info.rowesk.triptych

import org.junit.Assert.*
import org.junit.Test

class ComparisonTest {
    private val frames = (1..4).map { Frame(Photo("content://photos/$it", it * 100L), "Frame $it") }

    @Test fun theSelectedFrameNeverCountsAsItsOwnAlternative() {
        for (size in listOf(1, 2, 4)) {
            for (selected in 0 until size) {
                val moment = Moment(frames.take(size), selected)
                assertEquals("In album", moment.optionLabel(selected))
                val others = moment.frames.indices.filterNot { it == selected }.map { moment.optionLabel(it) }
                assertEquals((1 until size).map { "Alternative $it of ${size - 1}" }, others)
            }
        }
    }

    @Test fun replacementRequiresExplicitTransferAndPreservesOtherPins() {
        val old = frames[0].photo
        val fresh = frames[1].photo
        val neighbour = frames[3].photo
        val pins = setOf(old.uri, neighbour.uri)
        assertNull(pins.afterReplacement(old, fresh, false))
        assertNull(emptySet<String>().afterReplacement(old, fresh, true))
        assertEquals(setOf(fresh.uri, neighbour.uri), pins.afterReplacement(old, fresh, true))
        assertEquals(pins, pins.afterReplacement(frames[2].photo, fresh, false))
    }

    @Test fun acceptingAnAlternativeReplacesOnlyItsComparisonReason() {
        val album = Album(listOf(Moment(frames)))
        val updated = album.swap(0, 2).markChosen(0)
        assertEquals("You chose this photo.", updated.moments.single().pick.reason)
        assertEquals(frames[0], updated.moments.single().frames[0])
        assertEquals(frames, album.moments.single().frames)
    }

    @Test fun olderDraftsNeverCompareAPickToItselfOrClaimAnExpiredPin() {
        val alternative = Frame(frames[1].photo, "Similar framing or subject to this pick.")
        val pinned = Frame(frames[0].photo, "You pinned this photo.")
        assertEquals(alternative.reason, alternative.comparisonReason(false, false))
        assertEquals("You chose this photo.", alternative.comparisonReason(true, false))
        assertEquals("", pinned.comparisonReason(true, false))
        assertEquals("", pinned.comparisonReason(false, true))
        assertEquals(pinned.reason, pinned.comparisonReason(true, true))
    }

    @Test fun oneHundredAndFirstTapKeepsTheOrderAndRemovalMakesRoom() {
        val choices = List(MAX_PICKS) { Photo("content://manual/$it", it.toLong()) }
        val extra = Photo("content://manual/extra", 0)
        assertNull(choices.toggleManualPick(extra))
        val remaining = choices.toggleManualPick(choices[1])!!
        assertEquals(choices.take(1) + choices.drop(2) + extra, remaining.toggleManualPick(extra))
        assertEquals(MAX_PICKS, choices.size)
    }
}

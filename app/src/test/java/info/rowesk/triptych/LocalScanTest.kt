package info.rowesk.triptych

import org.junit.Assert.*
import org.junit.Test

class LocalScanTest {
    private fun shot(i: Int) = Candidate(Photo("content://test/$i", 0), i.toLong(), 120, 12.0, "d$i")

    @Test fun localScopeReachesSourceLimitWithoutExpandingPaidApprovals() {
        val readings = List(MAX_SOURCE, ::shot)
        val selection = selectPhotos(readings)
        val approved = selection.keep.mapTo(hashSetOf()) { it.photo.uri }
        val state = ImportState()
        state.update(readings.map { it.photo }, emptyList(), readings, selection, false)
        val all = state.localCandidates(approved, emptySet(), true)
        assertEquals(MAX_SOURCE, all.size)
        assertTrue(all.any { it.photo == selection.skipped.last().photo })
        assertEquals(selection.keep.toSet(), state.localCandidates(approved, emptySet(), false).toSet())
        assertEquals(MAX_PHOTOS, approved.size)
        assertFalse(state.full)
        assertEquals(MAX_SOURCE - MAX_PHOTOS, state.skipped.size)
    }

    @Test fun protectOmissionsAndKeepThePinnedCopy() {
        val photos = List(212, ::shot)
        val pin = shot(400).copy(digest = photos.first().digest)
        val readings = photos + pin
        val pins = setOf(pin.photo.uri)
        val selection = selectPhotos(readings, pins)
        val approved = selection.keep.mapTo(hashSetOf()) { it.photo.uri }
        val state = ImportState()
        state.update(readings.map { it.photo } + shot(500).photo, emptyList(), readings, selection, false)
        state.pins = pins
        val skipped = selection.skipped.map { it.photo.uri }
        state.changed = setOf(skipped[0])
        state.sensitive = setOf(skipped[1])
        state.blocked = setOf(state.digests.getValue(skipped[2]))
        val excluded = setOf(skipped[3], selection.keep.first { it != pin }.photo.uri)
        val missing = selection.keep.last { it != pin }.photo.uri
        val pool = state.localCandidates(approved - excluded - missing, excluded, true)
        val uris = pool.map { it.photo.uri }
        assertTrue(pin.photo.uri in uris)
        assertFalse(photos.first().photo.uri in uris)
        assertEquals(uris.size, pool.distinctBy { it.digest }.size)
        assertTrue(uris.none { it in excluded || it in skipped.take(4) || it == missing || it == shot(500).photo.uri })
        assertTrue(uris.containsAll(skipped.drop(4)))
    }
}

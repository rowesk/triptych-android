package info.rowesk.triptych

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class ApprovalScopeTest {
    private val readings = List(502) { index ->
        Candidate(Photo("content://trip/$index", 1L + index * 240_000L),
            index.toLong(), 110, index + 5.0, "version-$index")
    }
    private val sources = readings.map { it.photo }
    private val state = ImportState()

    private fun prepare(pins: Set<String> = emptySet(), full: Boolean = false): Set<String> {
        val selection = state.selectForPreviews(readings, pins)
        state.update(sources, emptyList(), readings, selection, full)
        state.pins = pins
        return (if (full) selection.eligible else selection.keep).mapTo(hashSetOf()) { it.photo.uri }
    }

    private fun ImportState.ids(approved: Set<String>, excluded: Set<String> = emptySet()) =
        localPool(approved, excluded).mapTo(hashSetOf()) { it.photo.uri }

    @Test fun shortlistedPinKeepsExactPoolAndSkippedPinOnlySwapsOne() {
        val original = prepare()
        assertEquals(200, original.size)
        assertEquals(502, state.ids(original).size)
        state.includeSkipped = false
        val inside = original.first()
        val outside = state.skipped.last().photo.uri
        repeat(2) {
            assertEquals(original, state.ids(prepare(setOf(inside))))
            assertEquals(original - inside, state.ids(original, setOf(inside)))
            assertEquals(original, state.ids(prepare()))
            val swapped = state.ids(prepare(setOf(outside)))
            assertEquals(200, swapped.size)
            assertEquals(setOf(outside), swapped - original)
            assertEquals(1, (original - swapped).size)
            assertEquals(original, state.ids(prepare()))
        }
        assertEquals(original, state.ids(prepare(full = true)))
        state.includeSkipped = true
        assertEquals(sources.map { it.uri }.toSet(), state.ids(prepare()))
        assertEquals(original, state.shortlist)
    }

    @Test fun coldResumeRestoresChoiceAndPreparedIdentitiesEvenAfterExcludingAPromotedPin() {
        prepare()
        state.includeSkipped = false
        val pin = state.skipped.last().photo.uri
        val prepared = prepare(setOf(pin))
        state.pins = emptySet()
        state.blocked = setOf(state.digests.getValue(pin))
        val snapshot = state.snapshot()
        state.reset()
        assertTrue(state.includeSkipped)
        val saved = JSONObject(snapshot().toString())
        val restored = ImportState().apply { restore(saved) }
        assertFalse(restored.includeSkipped)
        assertEquals(prepared, restored.shortlist)
        assertEquals(prepared - pin, restored.ids(prepared - pin, setOf(pin)))
        restored.blocked = emptySet()
        assertEquals(prepared, restored.ids(prepared))
        restored.includeSkipped = true
        state.restore(restored.toJson())
        assertEquals(502, state.ids(prepared).size)
        saved.remove("includeSkipped")
        saved.remove("shortlist")
        state.restore(saved)
        assertFalse(state.includeSkipped)
        assertTrue(state.ids(prepared).all { it in prepared })
    }

    @Test fun changedAndUnreadablePhotosNeverEnterEitherScope() {
        val prepared = prepare()
        val changed = prepared.first()
        val unreadable = state.skipped.last().photo
        state.changed = setOf(changed)
        state.unreadable = listOf(unreadable)
        for (all in listOf(false, true)) {
            state.includeSkipped = all
            val ids = state.ids(prepared)
            assertFalse(changed in ids)
            assertFalse(unreadable.uri in ids)
            assertEquals(if (all) 500 else 199, ids.size)
        }
    }
}

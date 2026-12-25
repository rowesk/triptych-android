package info.rowesk.triptych

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class SaveTest {
    @Test fun caseInsensitiveCollisionAndUtf8Budget() {
        assertEquals("Trip (3)", availableName("Trip", listOf("trip", "TRIP (2)")))
        assertEquals("Trip", availableName("Trip", listOf("Trip south")))
        val album = "海".repeat(40)
        assertNull(albumProblem(album))
        assertNotNull(albumProblem(album + "a"))
        val family = "👨‍👩‍👧‍👦"
        assertNull(albumProblem(family.repeat(4)))
        assertNotNull(albumProblem(family.repeat(5)))
        assertThrows(IllegalArgumentException::class.java) { availableName("../Trip", emptyList()) }
    }

    @Test fun estimateIncludesMarginAndMakesUnknownExplicit() {
        val exact = SpaceEstimate(100_000_000, 0, 105_000_000)
        assertEquals(105_000_000, exact.required)
        assertFalse(exact.insufficient)
        assertTrue(exact.copy(free = 104_999_999).insufficient)
        assertFalse(exact.copy(unknown = 1, free = null).insufficient)
        assertTrue(SpaceEstimate(20, 0, 40).insufficient)
    }

    @Test fun interruptedReceiptAndOmissionSurviveWithoutTrustingCopyCount() {
        val state = SaveState()
        state.begin()
        state.receipts = mapOf(0 to Receipt("content://media/external_primary/images/media/10", "a".repeat(43) + "=", "b".repeat(43) + "=", false),
            1 to Receipt("content://media/external_primary/images/media/11", "c".repeat(43) + "=", "d".repeat(43) + "="))
        state.omitted = setOf(2)
        state.problems = mapOf(2 to "No access")
        state.running = true
        state.stop()
        val restored = SaveState()
        restored.restore(JSONObject(state.toJson().toString()), "Trip", emptyMap())
        assertEquals(state.id, restored.id)
        assertEquals(state.receipts, restored.receipts)
        assertEquals(state.problems, restored.problems)
        assertEquals(state.omitted, restored.omitted)
        assertFalse(restored.running)
        assertFalse(restored.stopping)
        restored.reset()
        assertFalse(restored.started)
        assertTrue(restored.receipts.isEmpty())
        assertTrue(restored.omitted.isEmpty())
    }

    @Test fun legacyZeroAndPartialSaveKeepRepairPath() {
        val state = SaveState()
        state.restore(null, "Trip", emptyMap())
        assertTrue(state.started)
        assertTrue(state.receipts.isEmpty())
        state.restore(null, "Trip", mapOf(1 to "content://media/external_primary/images/media/5"))
        assertEquals(Receipt("content://media/external_primary/images/media/5"), state.receipts[1])
        state.restore(null, "", emptyMap())
        assertFalse(state.started)
    }

    @Test fun corruptRecordCannotReplaceCurrentStateOrPublishAnotherUri() {
        val state = SaveState()
        state.begin()
        val current = state.id
        state.receipts = mapOf(0 to Receipt("content://media/external_primary/images/media/15"))
        val invalid = listOf(
            state.toJson().apply { getJSONArray("receipts").getJSONObject(0).put("position", 1) },
            state.toJson().apply { getJSONArray("receipts").getJSONObject(0).put("uri", "content://other/1") },
            state.toJson().apply { getJSONArray("receipts").getJSONObject(0).put("published", false) },
            state.toJson().apply { getJSONArray("omitted").put(-1) },
            state.toJson().apply { getJSONArray("receipts").put(getJSONArray("receipts").getJSONObject(0)) }
        )
        invalid.forEach { data ->
            assertThrows(IllegalArgumentException::class.java) {
                state.restore(data, "Trip", emptyMap(), 1)
            }
            assertEquals(current, state.id)
            assertEquals(1, state.receipts.size)
        }
    }
}

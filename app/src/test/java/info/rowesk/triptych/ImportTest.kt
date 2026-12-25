package info.rowesk.triptych

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate
import java.time.YearMonth
import java.util.TimeZone

class ImportTest {
    private val start = LocalDate.of(2026, 3, 28)
    private fun entry(id: Int, time: Long = start.start() + id * 240_000L) = Candidate(
        Photo("content://photos/$id", time), id.toLong(), 110, 6.0, "digest-$id", 1_000_000
    )

    @Test fun fiveThousandWithOneQuietDayAndPinnedFireworks() {
        val busy = List(4999) { entry(it, start.start() + it * 15_000L) }
        val quiet = entry(4999, start.plusDays(10).start())
        val dark = busy[9].copy(light = 1, focus = 0.1)
        val photos = busy.toMutableList().apply { set(9, dark); add(quiet) }
        val normal = selectPhotos(photos)
        assertEquals(5000, normal.eligible.size)
        assertEquals(200, normal.keep.size)
        assertTrue(quiet in normal.keep)
        assertTrue(normal.skipped.any { it.photo == dark.photo })
        val pinned = selectPhotos(photos, setOf(dark.photo.uri))
        assertEquals(200, pinned.keep.size)
        assertTrue(dark in pinned.keep)
        assertTrue(quiet in pinned.keep)
        assertEquals(4800, pinned.skipped.size)
    }

    @Test fun exclusionsFollowCopiesThroughEmptyAndChangedScans() {
        val first = exclusions(mapOf("picker" to "a"), setOf("picker"), emptySet())
        val absent = exclusions(emptyMap(), first.uris, first.digests)
        val later = exclusions(mapOf("picker" to "b", "copy" to "a", "edited" to "b", "other" to "c"),
            absent.uris, absent.digests)
        assertEquals(setOf("picker", "copy", "edited"), later.uris)
        assertEquals(setOf("a", "b"), later.digests)
    }

    @Test fun higherResolutionCopyWinsUnlessPinned() {
        val first = entry(1)
        val second = first.copy(photo = entry(2).photo, pixels = 5_000_000)
        val normal = selectPhotos(listOf(first, second, second))
        assertEquals(listOf(second), normal.eligible)
        assertEquals(listOf(first.photo), normal.duplicates)
        val preferred = selectPhotos(listOf(first, second), setOf(first.photo.uri))
        assertEquals(listOf(first), preferred.keep)
        assertEquals(listOf(second.photo), preferred.duplicates)
    }

    @Test fun similarAcrossDaysIsAdviceAndUnknownDatesStaySeparate() {
        val known = List(12) { entry(it, start.plusDays(it.toLong()).start()) }
        val unknown = List(8) { entry(it + 20, 0) }
        val selected = selectPhotos(unknown + known)
        assertEquals(20, selected.keep.size)
        assertEquals(known, selected.keep.take(12))
        assertEquals(unknown.toSet(), selected.keep.drop(12).toSet())
        assertTrue(known.last().photo.uri in selected.similar)
    }

    @Test fun distinctPhotoDaysAllowThreeWholeQuietDaysBeforeABreak() {
        val activity = DateActivity()
        listOf(0L, 0L, 3L, 7L).forEachIndexed { i, day -> activity.add(entry(i, start.plusDays(day).start()).photo) }
        val stats = activity.summary(start)
        assertEquals(4, stats.total)
        assertEquals(3, stats.days)
        assertEquals(listOf(3, 1), stats.periods.map { it.count })
        assertEquals(listOf(2, 1), stats.periods.map { it.days })
        assertEquals(mapOf(YearMonth.of(2026, 3) to 3, YearMonth.of(2026, 4) to 1), stats.months)
    }

    @Test fun calendarMidnightsFollowBothDstTransitions() {
        val old = TimeZone.getDefault()
        try {
            TimeZone.setDefault(TimeZone.getTimeZone("Europe/London"))
            fun hours(day: LocalDate) = (day.plusDays(1).start() - day.start()) / 3_600_000
            assertEquals(23L, hours(LocalDate.of(2026, 3, 29)))
            assertEquals(25L, hours(LocalDate.of(2026, 10, 25)))
        } finally { TimeZone.setDefault(old) }
    }

    @Test fun overlappingPlacesCountUniquePhotosAcrossDateLine() {
        val tags = linkedMapOf(entry(1).photo to Geo(0.0, 179.81),
            entry(2).photo to Geo(0.0, 179.99), entry(3).photo to Geo(0.0, -179.81))
        val (places, members) = groupPlaces(tags)
        assertEquals(2, places.size)
        assertEquals(listOf(2, 2), places.map { it.count })
        assertEquals(3, members.values.flatten().distinct().size)
    }

    @Test fun snapshotRestoresASeparateVersionOfTheDraft() {
        val state = ImportState()
        val readings = List(4999) { entry(it) }
        val broken = entry(5000).photo
        val pin = readings.last().photo.uri
        state.pins = setOf(pin)
        state.blocked = setOf(readings.first().digest)
        state.update(readings.map { it.photo } + broken, listOf(broken), readings, selectPhotos(readings, state.pins), false)
        val snapshot = state.snapshot()
        state.reset()
        val restored = ImportState()
        restored.restore(JSONObject(snapshot().toString()))
        assertEquals(listOf(broken), restored.unreadable)
        assertEquals(listOf(broken), restored.direct)
        assertEquals(setOf(pin), restored.pins)
        assertEquals(4799, restored.skipped.size)
        assertEquals(setOf(readings.first().digest), restored.blocked)
        assertTrue(state.sources.isEmpty())
    }
}

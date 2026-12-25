package info.rowesk.triptych

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth

class FinderTest {
    private val archive = Photo("content://finder/archive", -59_397_928_000L)
    private val epoch = Photo("content://finder/epoch", 0, dateSource = DateSource.CAPTURE)
    private val unknown = Photo("content://finder/unknown", 0)
    private val recent = Photo("content://finder/recent", LocalDate.of(2026, 12, 24).start())
    private val assigned = unknown.copy(time = recent.time, dateSource = DateSource.TRIP_DAY)

    @Test fun unknownEpochAndHistoricalTimestampsSortAndCountSeparately() {
        val rows = listOf(unknown, recent, epoch, archive)
        assertEquals(listOf(archive, epoch, recent, unknown), rows.sortedWith(photoOrder))
        val album = Album(rows.map { Moment(listOf(Frame(it, ""))) }, byDate = true)
        assertEquals(listOf(3, 2, 1, 0), album.order)
        assertEquals("Date unknown", unknown.caption())
        assertTrue(archive.caption().contains("1968"))
        assertEquals(0L, epoch.captureTime)
        assertNull(assigned.captureTime)
        assertTrue(assigned.caption().startsWith("Trip day"))
        val counts = DateActivity().apply { rows.forEach(::add) }.summary(archive.time.localDate())
        assertEquals(3, counts.total)
        assertEquals(3, counts.days)
        assertEquals(archive.time.localDate(), counts.periods.first().from)
    }

    @Test fun offsetMayMoveTheCaptureAcrossMidnight() {
        assertEquals(Instant.parse("1968-02-12T23:30:00Z").toEpochMilli(),
            parseCaptureTime("1968:02:13 00:30:00", "+01:00"))
        assertEquals(0L, parseCaptureTime("1970:01:01 00:00:00", "+00:00"))
        assertThrows(java.time.format.DateTimeParseException::class.java) {
            parseCaptureTime("2026:02:30 11:10:12", "+01:00")
        }
    }

    @Test fun roundTripPreservesEpochAndAssignedDaysWithoutReinterpretingOldUnknowns() {
        val photos = listOf(archive, epoch, recent, assigned)
        val readings = photos.mapIndexed { i, p -> Candidate(p, i.toLong(), 80, 9.0, "digest$i") }
        val state = ImportState().apply {
            update(photos, photos, readings, selectPhotos(readings), false)
        }
        val json = JSONObject(state.toJson().toString())
        val restored = ImportState().apply { restore(json) }
        assertEquals(photos, restored.direct)
        val project = Project(Album(photos.map { Moment(listOf(Frame(it, ""))) }),
            "Archive", "", emptyMap(), emptySet(), emptyMap(), null)
        assertEquals(project.album, Project.decode(project.encode()).album)
        assertFalse(Photo("content://finder/legacy", 0).withDateSource("").knownDate)
        val legacy = json.getJSONArray("photos").getJSONArray(1)
        legacy.remove(legacy.length() - 1)
        restored.restore(json)
        assertFalse(restored.direct[1].knownDate)
    }

    @Test fun reviewCountsOnlyAdditionalUrisAndCanDropThemWithoutChangingCurrentImport() {
        val dates = mapOf(recent.uri to recent.time.localDate())
        val state = ImportState().apply { direct = listOf(archive, recent, this@FinderTest.unknown) }
        assertEquals(listOf(archive, unknown), extraPhotos(state.direct, dates, emptySet()))
        val day = LocalDate.of(2026, 12, 15)
        val period = PeriodChoice(day, day, 1, recent, 1)
        assertEquals(state.direct, extraPhotos(state.direct, dates, setOf(period)))
        assertEquals(3, combinedCount(listOf(recent), state.direct))
        state.omittedDirect = setOf(archive.uri)
        assertEquals(2, combinedCount(listOf(recent), state.directForSearch()))
        state.omittedDirect = setOf(archive.uri, unknown.uri)
        assertEquals(1, combinedCount(listOf(recent), state.directForSearch()))
        assertEquals(3, state.direct.size)
    }

    @Test fun activityCoversJanuaryDecemberEmptyAndEveryMonth() {
        val year = DateActivity()
        assertEquals(0, year.summary(null).total)
        val rows = (1..12).map { month ->
            Photo("content://finder/$month", LocalDate.of(2026, month, 5).start())
        }
        for (single in listOf(rows.first(), rows.last())) {
            val summary = DateActivity().apply { repeat(5) { add(single) } }.summary(null)
            assertEquals(5, summary.months.getValue(YearMonth.from(single.time.localDate())))
            assertEquals(1, summary.days)
        }
        rows.forEach(year::add)
        val summary = year.summary(null)
        assertEquals(12, summary.months.size)
        assertEquals(12, summary.periods.size)
    }

    @Test fun overlappingAreasUseTheActualFirstAndLastShots() {
        val shared = listOf(recent, epoch, archive, assigned)
        val tags = shared.associateWith { Geo(0.0, 179.99) }.toMutableMap()
        tags[recent] = Geo(0.0, 179.81)
        val other = recent.copy(uri = "content://finder/other")
        tags[other] = Geo(0.0, -179.81)
        val (areas, members) = groupPlaces(tags)
        assertEquals(2, areas.size)
        assertEquals(5, members.values.flatten().toSet().size)
        for (area in areas) {
            assertEquals(3, area.frames.size)
            assertEquals(archive, area.frames.first())
            assertEquals(recent.time, area.frames.last().time)
        }
    }
}

package info.rowesk.triptych

import androidx.compose.runtime.*
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate

class ImportState {
    var sources by mutableStateOf(emptyList<Photo>())
    var direct by mutableStateOf(emptyList<Photo>())
    var eligible by mutableStateOf(emptyList<Photo>())
    var skipped by mutableStateOf(emptyList<Skipped>())
    var unreadable by mutableStateOf(emptyList<Photo>())
    var duplicates by mutableStateOf(emptyList<Photo>())
    var similar by mutableStateOf(emptySet<String>())
    var sensitive by mutableStateOf(emptySet<String>())
    var changed by mutableStateOf(emptySet<String>())
    var inspected by mutableStateOf(emptySet<String>())
    var pins by mutableStateOf(emptySet<String>())
    var blocked by mutableStateOf(emptySet<String>())
    var digests by mutableStateOf(emptyMap<String, String>())
    var target by mutableIntStateOf(DEFAULT_PICKS)
    var full by mutableStateOf(false)
    internal val analysis = mutableMapOf<String, Signals>()
    internal var measured = emptyList<Candidate>()

    var stats by mutableStateOf<DateStats?>(null)
    var counted by mutableIntStateOf(0)
    var countError by mutableStateOf("")
    var periods by mutableStateOf(emptySet<PeriodChoice>())
    internal var range: Pair<LocalDate, LocalDate>? = null
    var places by mutableStateOf(emptySet<Area>())
    var labels by mutableStateOf(emptyMap<String, String>())
    var unknown by mutableStateOf(emptySet<String>())
    var tagErrors by mutableIntStateOf(0)
    internal var members = emptyMap<Geo, Set<String>>()
    internal var restoredPlaces = emptySet<String>()
    var pendingCount by mutableIntStateOf(0)
    internal var pending: (suspend () -> Unit)? = null

    internal fun update(
        photos: List<Photo>, picked: List<Photo>, readings: List<Candidate>,
        selection: Selection, fullReview: Boolean
    ) {
        sources = photos
        direct = picked
        measured = readings
        eligible = selection.eligible.map { it.photo }
        skipped = if (fullReview) emptyList() else selection.skipped
        duplicates = selection.duplicates
        similar = selection.similar
        sensitive = photos.filter { it.privateHint }.mapTo(hashSetOf()) { it.uri }
        digests = readings.associate { it.photo.uri to it.digest }
        unreadable = photos.filterNot { it.uri in digests }
        full = fullReview
    }

    fun reset() {
        analysis.clear()
        target = DEFAULT_PICKS
        update(emptyList(), emptyList(), emptyList(), selectPhotos(emptyList()), false)
        changed = emptySet()
        inspected = emptySet()
        pins = emptySet()
        blocked = emptySet()
        stats = null
        counted = 0
        countError = ""
        periods = emptySet()
        range = null
        places = emptySet()
        labels = emptyMap()
        unknown = emptySet()
        tagErrors = 0
        members = emptyMap()
        restoredPlaces = emptySet()
        pending = null
        pendingCount = 0
    }

    // Capture immutable references on the UI thread. Build the 5,000-row document on IO.
    fun snapshot(): () -> JSONObject {
        val photos = sources
        val picked = direct
        val readings = measured
        val requested = target
        val all = full
        val pinned = pins
        val denied = blocked
        val changes = changed
        val names = labels
        val selected = places.map { it.cover.uri }.ifEmpty { restoredPlaces.toList() }
        val untagged = unknown
        val ranges = periods
        val bounds = range
        return {
            val byUri = readings.associateBy { it.photo.uri }
            val rows = JSONArray()
            for (photo in photos) {
                val row = JSONArray().put(photo.uri).put(photo.time).put(photo.privateHint)
                byUri[photo.uri]?.let {
                    row.put(it.hash).put(it.light).put(it.focus).put(it.digest).put(it.pixels)
                }
                rows.put(row)
            }
            val spans = JSONArray()
            for (period in ranges) {
                spans.put(JSONArray().put(period.from.toEpochDay()).put(period.through.toEpochDay())
                    .put(period.count).put(period.cover.uri).put(period.cover.time).put(period.days))
            }
            JSONObject().put("photos", rows).put("direct", JSONArray(picked.map { it.uri }))
                .put("target", requested).put("full", all).put("pins", JSONArray(pinned)).put("blocked", JSONArray(denied))
                .put("changed", JSONArray(changes)).put("labels", JSONObject(names))
                .put("places", JSONArray(selected)).put("unknown", JSONArray(untagged))
                .put("periods", spans).put("start", bounds?.first?.toEpochDay()).put("end", bounds?.second?.toEpochDay())
        }
    }

    fun toJson(): JSONObject = snapshot().invoke()

    fun restore(json: JSONObject) {
        val rows = json.getJSONArray("photos")
        require(rows.length() in 1..MAX_SOURCE)
        val readings = mutableListOf<Candidate>()
        val photos = List(rows.length()) { i ->
            val row = rows.getJSONArray(i)
            val photo = Photo(row.getString(0), row.getLong(1), row.getBoolean(2))
            require(photo.uri.startsWith("content://") && row.length() in listOf(3, 8))
            if (row.length() == 8) {
                readings += Candidate(photo, row.getLong(3), row.getInt(4), row.getDouble(5), row.getString(6), row.getLong(7))
            }
            photo
        }
        require(photos.distinctBy { it.uri }.size == photos.size && readings.isNotEmpty())
        fun strings(name: String): Set<String> = json.getJSONArray(name).let { values ->
            List(values.length()) { values.getString(it) }.toSet()
        }
        val picked = strings("direct")
        val pinned = strings("pins")
        val denied = strings("blocked")
        val changes = strings("changed")
        val names = json.getJSONObject("labels").let { obj ->
            obj.keys().asSequence().associateWith { obj.getString(it) }
        }
        val selected = strings("places")
        val untagged = strings("unknown")
        val ranges = json.getJSONArray("periods").let { arr ->
            List(arr.length()) { i ->
                val period = arr.getJSONArray(i)
                PeriodChoice(LocalDate.ofEpochDay(period.getLong(0)), LocalDate.ofEpochDay(period.getLong(1)),
                    period.getInt(2), Photo(period.getString(3), period.getLong(4)), period.getInt(5))
            }.toSet()
        }
        val bounds = if (json.has("start")) LocalDate.ofEpochDay(json.getLong("start")) to
            LocalDate.ofEpochDay(json.getLong("end")) else null
        val selectedPhotos = selectPhotos(readings, pinned)
        val all = json.getBoolean("full")
        reset()
        target = json.optInt("target", DEFAULT_PICKS).coerceIn(1, MAX_PICKS)
        update(photos, photos.filter { it.uri in picked }, readings, selectedPhotos, all)
        pins = pinned
        blocked = denied
        changed = changes
        labels = names
        restoredPlaces = selected
        unknown = untagged
        periods = ranges
        range = bounds
    }
}

package info.rowesk.triptych

import android.net.Uri
import android.os.CancellationSignal
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.*
import java.io.IOException
import java.time.LocalDate
import java.time.ZoneId

internal inline fun <T> traceFinder(name: String, block: () -> T): T {
    android.os.Trace.beginSection(name)
    return try { block() } finally { android.os.Trace.endSection() }
}

private const val WARN_ABOVE = 500

internal fun ImportState.directForSearch() = direct.filterNot { it.uri in omittedDirect }

// URI overlap counts once. A picker alias for the same file can only be
// recognised by content after scanning, like any other duplicate.
internal fun extraPhotos(
    direct: List<Photo>, matchedDates: Map<String, LocalDate>, periods: Set<PeriodChoice>
) = direct.filter { photo ->
    val day = matchedDates[photo.uri]
    day == null || (periods.isNotEmpty() && periods.none { day in it.from..it.through })
}

suspend fun Trip.countDates() {
    val state = imports
    val bounds = from to through
    if (state.range != bounds) state.periods = emptySet()
    state.range = bounds
    state.stats = null
    state.countError = ""
    state.counted = 0
    val direct = state.direct
    try {
        val matchedDates = mutableMapOf<String, LocalDate>()
        val stats = withContext(Dispatchers.IO) {
            val picked = direct.mapTo(hashSetOf()) { it.uri }
            val activity = DateActivity()
            var count = 0
            suspendCancellableCoroutine<DateStats> { result ->
                val signal = CancellationSignal()
                result.invokeOnCancellation { signal.cancel() }
                try {
                    val summary = traceFinder("Triptych count MediaStore dates") {
                        resolver.visitTrip(bounds.first, bounds.second, signal) { page ->
                            ensureActive()
                            for (photo in page) {
                                activity.add(photo)
                                if (photo.uri in picked) matchedDates[photo.uri] = photo.time.localDate()
                            }
                            count += page.size
                            if (isActive && state.range == bounds) state.counted = count
                        }
                        ensureActive()
                        activity.summary(resolver.earliestDate(signal))
                    }
                    result.resume(summary)
                } catch (failure: Exception) {
                    result.resumeWithException(failure)
                }
            }
        }
        currentCoroutineContext().ensureActive()
        if (state.range == bounds && (from to through) == bounds) {
            val chosen = state.periods.map { it.from to it.through }.toSet()
            state.periods = stats.periods.filter { (it.from to it.through) in chosen }.toSet()
            state.matchedDates = matchedDates
            state.stats = stats
        }
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        currentCoroutineContext().ensureActive()
        if (state.range == bounds && (from to through) == bounds)
            state.countError = "Could not count photos. Check photo access or choose directly."
    }
}

private suspend fun Trip.checkScan(count: Int, scan: suspend () -> Unit) {
    if (count <= WARN_ABOVE) return scan()
    imports.pending = scan
    imports.pendingCount = count
}

fun Trip.cancelScan() {
    imports.pending = null
    imports.pendingCount = 0
}

fun Trip.continueScan() {
    val scan = imports.pending ?: return
    cancelScan()
    work("Checking photos on this device", true, scan)
}

private fun checkCount(total: Int) {
    if (total == 0) throw ReviewError("No photos match. Change the dates or places, or choose photos directly.")
    if (total > MAX_SOURCE) throw ReviewError(
        "Found $total photos. Choose up to $MAX_SOURCE using fewer dates or places. Your previous selection is unchanged."
    )
}

fun Trip.pick(uris: List<Uri>) {
    if (uris.isEmpty()) return
    work("Opening your photos", true) {
        val incoming = uris.distinct()
        val replacements = incoming.mapTo(hashSetOf()) { it.toString() }
        val retained = imports.sources.filterNot { it.uri in replacements }
        val count = retained.size + incoming.size
        checkCount(count)
        checkScan(count) {
            val fresh = withContext(Dispatchers.IO) {
                incoming.mapIndexed { i, uri ->
                    tick("Opening", i, incoming.size)
                    resolver.picked(uri)
                }
            }
            val direct = imports.direct.filterNot { it.uri in replacements } + fresh
            val measured = imports.measured.filterNot { it.photo.uri in replacements }
            prepare(retained + fresh, direct, measured, picker = true, full = imports.full)
        }
    }
}

fun Trip.retryUnreadable(photo: Photo) = repairSource(photo, null)

fun Trip.replaceUnreadable(photo: Photo, replacement: Uri) = repairSource(photo, replacement)

private fun Trip.repairSource(photo: Photo, replacement: Uri?) {
    if (photo !in imports.unreadable) return
    work("Checking this photo", true) {
        val next = withContext(Dispatchers.IO) {
            val source = replacement?.let { resolver.picked(it) } ?: photo
            if (source.uri != photo.uri && imports.sources.any { it.uri == source.uri })
                throw ReviewError("That photo is already in this search. Choose another.")
            source
        }
        val sources = imports.sources.map { if (it.uri == photo.uri) next else it }
        val direct = if (replacement == null) imports.direct
            else imports.direct.filterNot { it.uri == photo.uri } + next
        prepare(sources, direct, imports.measured, fromPicker, imports.full, required = next.uri)
    }
}

fun Trip.find() {
    val (first, last) = from to through
    val places = usePlace
    val periods = imports.periods.sortedBy { it.from }
    work("Counting accessible photos", true) {
        if (last < first) throw ReviewError("Choose an end date on or after the start.")
        val ranges = periods.map { it.from to it.through }.ifEmpty { listOf(first to last) }
        val direct = imports.directForSearch().mapTo(hashSetOf()) { it.uri }
        val results = mutableListOf<Photo>()
        var matches = 0
        val total = withContext(Dispatchers.IO) {
            var distinct = direct.size
            for ((start, end) in ranges) {
                resolver.visitTrip(start, end) { page ->
                    ensureActive()
                    matches += page.size
                    distinct += page.count { it.uri !in direct }
                    if (matches <= MAX_SOURCE) results.addAll(page) else if (results.isNotEmpty()) results.clear()
                    progress = "Found $matches photos"
                }
            }
            distinct
        }
        if (matches == 0) throw ReviewError("No accessible photos on those dates. Choose photos directly or change dates.")
        if (!places) checkCount(total)
        checkScan(total) {
            if (!places) prepareDates(results)
            else {
                // A broad date search only retains all matches after local scan consent.
                val candidates = if (matches <= MAX_SOURCE) results else withContext(Dispatchers.IO) {
                    val rows = ArrayList<Photo>(matches)
                    for ((start, end) in ranges) {
                        resolver.visitTrip(start, end) { page ->
                            ensureActive()
                            rows.addAll(page)
                        }
                    }
                    rows
                }
                discoverPlaces(candidates)
            }
        }
    }
}

private suspend fun Trip.prepareDates(matches: List<Photo>) {
    val direct = imports.directForSearch()
    val all = (direct + matches).distinctBy { it.uri }
    checkCount(all.size)
    prepare(all, direct, emptyList(), picker = false)
}

private suspend fun Trip.discoverPlaces(results: List<Photo>) {
    var failures = 0
    val locations = linkedMapOf<Photo, Geo>()
    val found = withContext(Dispatchers.IO) {
        results.forEachIndexed { i, photo ->
            tick("Reading location tags", i, results.size)
            try {
                resolver.readLocation(photo)?.let { locations[photo] = it }
            } catch (_: Exception) {
                failures++
            }
        }
        groupPlaces(locations)
    }
    val old = imports.places.mapTo(hashSetOf()) { it.cover.uri } + imports.restoredPlaces
    imports.places = found.first.filterTo(mutableSetOf()) { it.cover.uri in old }
    imports.restoredPlaces = emptySet()
    imports.members = found.second
    imports.tagErrors = failures
    batch = results
    tags = locations
    imports.unknown = imports.unknown.intersect(untagged.mapTo(hashSetOf()) { it.uri })
    areas = found.first
    go(Step.PLACE)
}

val Trip.untagged: List<Photo> get() = batch.filterNot { it in tags }

internal fun Trip.placeMatches(): List<Photo> {
    val ids = imports.places.flatMapTo(hashSetOf()) { imports.members[it.geo].orEmpty() }
    return batch.filter { photo ->
        if (photo in tags) photo.uri in ids else includeUnknown || photo.uri in imports.unknown
    }
}

val Trip.placeCount: Int get() = placeMatches().size

fun Trip.near(area: Area?) {
    imports.places = setOfNotNull(area)
    if (area == null) work("Checking all locations", true) { prepareDates(batch) }
    else applyPlaces()
}

fun Trip.applyPlaces() {
    work("Checking these places", true) { prepareDates(placeMatches()) }
}

fun Trip.exclude(photo: Photo) {
    val digest = imports.digests[photo.uri]
    val matches = if (digest == null) setOf(photo.uri)
        else imports.digests.filterValues { it == digest }.keys
    if (photo.uri in excluded) {
        excluded = excluded - matches
        if (digest != null) imports.blocked = imports.blocked - digest
        imports.changed = imports.changed - matches
    } else {
        excluded = excluded + matches
        if (digest != null) imports.blocked = imports.blocked + digest
        imports.pins = imports.pins - matches
    }
    rememberImport()
}

fun Trip.pin(photo: Photo) {
    val uri = photo.uri
    val digest = imports.digests[uri] ?: return
    if (uri in excluded) return
    val pinned = if (uri in imports.pins) imports.pins - uri
        else imports.pins.filterNot { imports.digests[it] == digest }.toSet() + uri
    if (pinned.size > MAX_PICKS) {
        error = "Unpin another photo first. An album holds up to $MAX_PICKS photos."
        return
    }
    work("Updating the shortlist", true) {
        prepare(imports.sources, imports.direct, imports.measured, fromPicker, imports.full, pinned, rescan = false)
    }
}

fun Trip.fullReview(enable: Boolean) {
    if (enable == imports.full) return
    work("Preparing previews on this device", true) {
        prepare(imports.sources, imports.direct, imports.measured, fromPicker, enable, rescan = false)
    }
}

fun Trip.assignDay(photo: Photo, date: LocalDate) {
    val time = date.atTime(12, 0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
    if (photo.captureTime != null) return
    fun dated(p: Photo) = if (p.uri == photo.uri) p.copy(time = time, dateSource = DateSource.TRIP_DAY) else p
    work("Updating the photo date", true) {
        prepare(imports.sources.map(::dated), imports.direct.map(::dated),
            imports.measured.map { it.copy(photo = dated(it.photo)) }, fromPicker, imports.full, rescan = false)
    }
}

internal suspend fun Trip.tick(action: String, index: Int, total: Int) {
    currentCoroutineContext().ensureActive()
    if (index % 10 == 0 || index + 1 == total) {
        withContext(Dispatchers.Main.immediate) { updateProgress(action, index + 1, total) }
    }
}

private data class Prepared(
    val measured: List<Candidate>, val selection: Selection, val ready: List<Preview>,
    val changed: Set<String>, val omissions: Exclusions
)

private suspend fun Trip.prepare(
    photos: List<Photo>, direct: List<Photo>, cached: List<Candidate>, picker: Boolean,
    full: Boolean = false, pins: Set<String> = imports.pins, rescan: Boolean = true, required: String? = null
) = stagePreviews {
    checkCount(photos.size)
    val oldDigests = imports.digests
    val previous = previews.associateBy { it.photo.uri }
    val prepared = withContext(Dispatchers.IO) {
        val readings = cached.associateByTo(linkedMapOf()) { it.photo.uri }
        val reuse = readings.keys.toSet()
        if (rescan) {
            val missing = photos.filter { it.uri !in reuse && (required == null || it.uri == required) }
            missing.forEachIndexed { i, photo ->
                tick("Checking", i, missing.size)
                runCatching { resolver.measure(photo) }.getOrNull()?.let { readings[photo.uri] = it }
            }
        }
        val ready = mutableMapOf<String, Preview>()
        val changed = imports.changed.toMutableSet()
        var choice: Selection
        var targets: List<Candidate>
        // Failed full-resolution reads never take a slot from a readable alternative.
        do {
            ensureActive()
            choice = imports.selectForPreviews(readings.values.toList(), pins)
            targets = if (full) choice.eligible else choice.keep
            val missing = targets.filterNot { it.photo.uri in ready }
            for ((i, item) in missing.withIndex()) {
                tick("Preparing previews", i, missing.size)
                val photo = item.photo
                val uri = photo.uri
                val old = previous[uri]
                if (old != null && uri in reuse && photo == old.photo) {
                    ready[uri] = old
                    continue
                }
                val bytes = runCatching { resolver.jpeg(photo, 512, 82) }.getOrNull()
                if (bytes == null) {
                    readings.remove(uri)
                    continue
                }
                val preview = try {
                    freeze(photo, bytes)
                } catch (_: IOException) {
                    throw ReviewError("Could not store the previews. Free some space or choose fewer photos.")
                }
                if (old != null && old.digest != preview.digest) changed += uri
                ready[uri] = preview
            }
        } while (targets.any { it.photo.uri !in ready })
        if (required != null && (required !in readings ||
                (required !in ready && runCatching { resolver.jpeg(readings.getValue(required).photo, 512, 82) }.isFailure)))
            throw ReviewError("Triptych still can’t read this photo. Your previous search is unchanged.")
        if (targets.isEmpty()) throw ReviewError("Could not read any photos. Check access or download the originals.")
        for ((uri, item) in readings) {
            if (oldDigests[uri]?.let { it != item.digest } == true) changed += uri
        }
        val versions = readings.mapValues { it.value.digest }
        val omissions = exclusions(versions, excluded + changed, imports.blocked)
        Prepared(readings.values.toList(), choice, targets.map { ready.getValue(it.photo.uri) }, changed, omissions)
    }
    if (rescan) {
        imports.approvalChange = null
        imports.approvalGroup = ViewGroup.PREVIEWS
        imports.omittedDirect = emptySet()
    }
    imports.update(photos, direct, prepared.measured, prepared.selection, full)
    imports.changed = prepared.changed
    imports.pins = (pins - prepared.omissions.uris).intersect(imports.digests.keys)
    imports.blocked = prepared.omissions.digests
    excluded = prepared.omissions.uris
    originalCount = photos.size
    failed = imports.unreadable.size
    previews = prepared.ready
    fromPicker = picker
    rememberImport()
    go(Step.APPROVE)
}

// Verify each batch just before transport. A prior picker grant or cached JPEG
// alone does not prove that the person still has access to the same original.
suspend fun Trip.verifySources(approved: List<Preview>, local: Boolean = false) = withContext(Dispatchers.IO) {
    approved.forEachIndexed { i, preview ->
        tick("Checking access", i, approved.size)
        if (!local && reviewState.stopping) throw ReviewError("Review paused. Nothing else will be sent.")
        val current = runCatching { resolver.jpeg(preview.photo, 512, 82) }.getOrNull()
        val approvedBytes = runCatching { preview.jpeg }.getOrNull()
        if (current == null || approvedBytes == null || !current.contentEquals(approvedBytes)) {
            throw ReviewError("A photo changed or is unavailable. Check access and select it again.")
        }
    }
}

package info.rowesk.triptych

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.ln

internal fun Candidate.sameScene(other: Candidate): Boolean {
    val burst = photo.knownDate && other.photo.knownDate &&
        abs(photo.time - other.photo.time) <= 180_000
    return if (burst) similarTo(other, 14, 45) else similarTo(other, 6, 18)
}

internal fun Candidate.quality(): Double {
    // Cap contrast so texture alone cannot dominate a whole trip.
    val detail = ln(1 + focus.coerceIn(0.0, 45.0))
    val exposure = (abs(light - 128) - 65).coerceAtLeast(0) / 32.0
    return detail - exposure + pixels.coerceIn(0, 4_000_000) / 16_000_000.0
}

internal fun onDeviceAlbum(approved: List<Candidate>, pins: Set<String>, target: Int = DEFAULT_PICKS): Album {
    require(target in 1..MAX_PICKS)
    val pool = approved.sortedByDescending { it.photo.uri in pins }.distinctBy { it.digest }
    val picks = pool.filter { it.photo.uri in pins }.toMutableList()
    if (picks.size > target) throw ReviewError("You pinned ${picks.size} photos. Increase the album size or unpin some photos.")
    val remaining = pool.filter { it.photo.uri !in pins && it.light in 6..249 && it.focus > 1.0 }
        .sortedByDescending { it.quality() }.toMutableList()
    val days = remaining.associateWith { if (it.photo.knownDate) it.photo.time.localDate() else null }
    val counts = picks.groupingBy { if (it.photo.knownDate) it.photo.time.localDate() else null }.eachCount().toMutableMap()
    remaining.removeAll { candidate -> picks.any { it.sameScene(candidate) } }
    while (picks.size < target && remaining.isNotEmpty()) {
        val best = remaining.maxBy { candidate ->
            val day = days[candidate]
            val recently = candidate.photo.knownDate && picks.any {
                it.photo.knownDate && abs(it.photo.time - candidate.photo.time) < 900_000
            }
            candidate.quality() - (counts[day] ?: 0) * 0.5 - (if (recently) 0.6 else 0.0)
        }
        picks += best
        counts[days[best]] = (counts[days[best]] ?: 0) + 1
        remaining.removeAll { best.sameScene(it) }
    }
    if (picks.isEmpty()) throw ReviewError("No clear shots found. Pin a favourite or choose manually.")
    val used = picks.mapTo(hashSetOf()) { it.photo.uri }
    val alternatives = pool.sortedByDescending { it.quality() }
    return Album(picks.sortedWith(compareBy(photoOrder) { it.photo }).map { pick ->
        val reason = if (pick.photo.uri in pins) "You pinned this photo."
            else "Picked on this phone using detail, light and timing."
        val matches = alternatives.asSequence().filter {
            it.photo.uri !in used && it.light in 20..235 && it.focus >= maxOf(3.0, pick.focus * .55) &&
                pick.sameScene(it)
        }.take(6).map {
            used.add(it.photo.uri)
            Frame(it.photo, "Similar framing and light.")
        }.toList()
        Moment(listOf(Frame(pick.photo, reason)) + matches)
    }, byDate = true, shortOf = target.takeIf { picks.size < it })
}

// The UI, Home and the actual scan all read the same persisted choice.
internal fun ImportState.localPool(approved: Set<String>, excluded: Set<String>, all: Boolean = includeSkipped) =
    localCandidates(if (all) approved else approved.intersect(shortlist), excluded, all)

internal fun Trip.localPool(all: Boolean = imports.includeSkipped): List<Candidate> =
    imports.localPool(selected.mapTo(hashSetOf()) { it.photo.uri }, excluded, all)

internal fun Trip.pickOnDevice() = work("Choosing highlights on this phone", true) {
    val approved = selected.associateBy { it.photo.uri }
    val pool = imports.localPool(approved.keys, excluded)
    val pinned = imports.pins
    val target = imports.target
    if (pinned.size > target) throw ReviewError("Increase the album size or unpin some photos.")
    val scan = analyse(pool, approved)
    if (!scan.versions.keys.containsAll(pinned))
        throw ReviewError("A pinned photo changed or is unavailable. Select it again or unpin it.")
    if (scan.readable.isEmpty()) throw ReviewError("No photos available. Check access and select them again.")
    if (pool.size == 1) {
        val only = scan.readable.single().photo
        val single = Album(listOf(Moment(listOf(Frame(only, "You chose this photo.")))))
        verifyLocal(single, scan.versions)
        acceptResult(single)
        return@work
    }
    val ml = scan.features.isNotEmpty() && scan.features.keys.containsAll(pinned)
    val candidates = if (ml) scan.readable.filter { it.photo.uri in scan.features } else scan.readable
    val result = withContext(Dispatchers.Default) {
        if (ml) curatedAlbum(candidates, pinned, target, scan.features)
        else onDeviceAlbum(candidates, pinned, target)
    }
    verifyLocal(result, scan.versions)
    if (ml) acceptLocal(result, candidates, scan.features) else acceptResult(result)
    val missed = pool.size - candidates.size
    if (!ml || missed > 0) error = listOfNotNull(
        if (ml) null else "Scene analysis was unavailable. These picks use light, detail and timing only.",
        if (missed > 0) "Left out $missed because they changed or could not be analysed." else null
    ).joinToString(" ")
}

package info.rowesk.triptych

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.ln

internal fun Candidate.sameScene(other: Candidate): Boolean {
    val burst = photo.time > 0 && other.photo.time > 0 &&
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
    val days = remaining.associateWith { if (it.photo.time > 0) it.photo.time.localDate() else null }
    val counts = picks.groupingBy { if (it.photo.time > 0) it.photo.time.localDate() else null }.eachCount().toMutableMap()
    remaining.removeAll { candidate -> picks.any { it.sameScene(candidate) } }
    while (picks.size < target && remaining.isNotEmpty()) {
        val best = remaining.maxBy { candidate ->
            val day = days[candidate]
            val recently = candidate.photo.time > 0 && picks.any {
                it.photo.time > 0 && abs(it.photo.time - candidate.photo.time) < 900_000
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

internal fun Trip.pickOnDevice() = work("Choosing highlights on this phone", true) {
    val approved = selected.associateBy { it.photo.uri }
    val readings = imports.measured
    val pinned = imports.pins
    val target = imports.target
    val signals = try { analyse(approved.values) }
    catch (e: CancellationException) { throw e }
    catch (_: Exception) { emptyMap() }
    catch (_: LinkageError) { emptyMap() }
    val result = withContext(Dispatchers.Default) {
        val eligible = readings.filter { it.photo.uri in approved }
        if (signals.isEmpty()) onDeviceAlbum(eligible, pinned, target)
        else curatedAlbum(eligible, pinned, target, signals)
    }
    verifySources(result.moments.flatMap { it.frames }.map { approved.getValue(it.photo.uri) }, local = true)
    acceptResult(result)
    if (signals.isEmpty()) error = "Scene analysis was unavailable. These picks use light, detail and timing only."
}

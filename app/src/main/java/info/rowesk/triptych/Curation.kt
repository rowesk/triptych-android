package info.rowesk.triptych

import kotlin.math.*
import kotlinx.coroutines.*

internal data class Portrait(val eyes: Float?, val smile: Float?, val detail: Double, val cropped: Boolean) {
    // A laugh can close both eyes. Missing probabilities (e.g. profile) are neutral.
    val score: Double get() {
        val happy = (smile ?: 0f) > .78f
        val blink = eyes != null && eyes < .2f && !happy
        return (if (happy) .29 else 0.0) + (if (blink) -.85 else if ((eyes ?: 0f) > .75f) .18 else 0.0) +
            (detail / 22).coerceIn(0.0, .30) - (if (cropped) .4 else 0.0)
    }
}

internal data class Signals(val vector: FloatArray, val labels: Set<String>, val faces: List<Portrait>,
    val composition: Composition = Composition()) {
    val subject = when {
        labels.firstOrNull() in setOf("porcelain","watercolor paint","sculpture","statue") -> "art"
        faces.isNotEmpty() -> "people"
        // ML Kit returns labels by descending confidence. Generic buildings
        // and roads only describe the setting when a specific subject exists.
        else -> labels.take(5).firstNotNullOfOrNull { tag ->
            categories.entries.firstOrNull { tag in it.value }?.key
        } ?: if (labels.any { it in setOf("building","road","infrastructure") }) "streets" else null
    }
    fun similarity(other: Signals): Double {
        var dot = 0f
        for (i in vector.indices) dot += vector[i]*other.vector[i]
        return dot.toDouble().coerceIn(0.0,1.0)
    }

    companion object {
        private val categories = mapOf(
            "transport" to setOf("car","train","motorcycle","airplane","bus"),
            "flowers" to setOf("flower","petal","flowerpot"),
            "food" to setOf("food","fruit","cuisine","dish","meal","wine","cocktail","lunch","dessert","drink"),
            "art" to setOf("art","painting","watercolor paint","porcelain","sculpture","statue","museum","monument"),
            "architecture" to setOf("church","cathedral","tower","temple","palace","castle","dome","bridge","architecture"),
            "boats" to setOf("boat","ship","sailboat","sailing"),
            "animals" to setOf("animal","dog","cat","bird","wildlife"),
            "evening" to setOf("sunset","dusk","night","sunrise"),
            "coast" to setOf("beach","reef","ocean","sea","coast","lake","harbor"),
            "landscape" to setOf("mountain","landscape","hill","forest","nature","garden"),
            "streets" to setOf("town","city","street","village","skyline")
        )
    }
}

private val scenicRoles = setOf("place","evening")

private const val OUTING_GAP = 90 * 60_000L

private class Shot(val candidate: Candidate, val signals: Signals, direction: Direction = Direction(),
                   previous: Set<String> = emptySet()) {
    val photo = candidate.photo
    val day = photo.time.takeIf { photo.knownDate }?.localDate()
    val topic = if (candidate.light < 85 && signals.subject in setOf("streets","coast","landscape")) "evening" else signals.subject
    val role = when (topic) {
        "streets","landscape","coast","architecture","boats" -> "place"
        "art","flowers","food" -> "detail"
        "people","evening" -> topic
        else -> "activity"
    }
    val quality = signals.composition.score + candidate.quality().let { it.coerceAtMost(2.65) + .22*(it-2.65).coerceAtLeast(0.0) } +
        if (topic != "people") 0.0 else .50 + signals.faces.map { it.score }.average() +
            min(0.0,signals.faces.minOf { it.score }) * .45
    val rank = quality + direction.bonus(role, signals) - (if (photo.uri in previous) .48 else 0.0)
    var outing: Int? = null
    var chapter: Int? = null
    var nearest = 0.0
    var neighbour: Shot? = null
    var proximity = 0.0
    var repeatedView = 0.0
    var duplicate = false
    private fun proximityFor(pick: Shot) = 1.0 - abs(photo.time - pick.photo.time) / 900_000.0
    fun compare(pick: Shot) {
        val time = day != null && pick.day != null && abs(photo.time-pick.photo.time) < 900_000
        if (time) proximity = max(proximity, proximityFor(pick))
        val similarity = signals.similarity(pick.signals)
        // Closely spaced views of the same setting compete for one slot, even
        // when a different foreground object changes the strongest label.
        if (time && role in scenicRoles && pick.role in scenicRoles) {
            repeatedView = max(repeatedView, proximityFor(pick) * similarity)
        }
        val same = candidate.sameScene(pick.candidate)
        duplicate = duplicate || same || similarity > .935
        val tags = signals.labels
        val other = pick.signals.labels
        val common = tags.count { it in other }
        val overlap = common.toDouble() / (tags.size+other.size-common).coerceAtLeast(1)
        // A dusk view can tell a different story from its daylight counterpart.
        val lightDifference = abs(candidate.light - pick.candidate.light)
        val match = if (same || similarity > .935) 1.0 else similarity + .13*overlap -
            (if (!time && lightDifference > 45) .19 else 0.0) +
            (if (time && similarity > .22) .15 else 0.0) +
            (if (topic != null && topic == pick.topic) .07 else 0.0)
        if (match > nearest) {
            nearest = match
            neighbour = pick
        }
    }
    fun reason() = when {
        topic == "people" && signals.faces.any { (it.smile ?: 0f) > .78f } -> "A smile stood out in this frame."
        topic == "people" && signals.faces.all { (it.eyes ?: 0f) > .75f } -> "The visible faces look clear and alert."
        signals.composition.separation > .6 && signals.composition.edgePull < .15 ->
            "The detail stands out against a quieter background."
        signals.composition.range > .8 && signals.composition.clipping < .1 ->
            "This frame keeps detail in both the light and dark areas."
        role == "detail" -> "A closer look between wider views."
        topic == "evening" -> "A change of light from the daytime views."
        else -> "Selected for detail, light and timing."
    }
}

// Use the full timeline so omitting intermediate frames cannot split an outing.
private fun markOutings(dated: List<Shot>) {
    var outing = 0
    var previous: Shot? = null
    for (shot in dated) {
        if (previous == null || previous.day != shot.day || shot.photo.time - previous.photo.time > OUTING_GAP)
            outing++
        shot.outing = outing
        previous = shot
    }
}

// Bound reordering to nearby frames in one outing. Optimise the whole
// sequence within each window, rather than choosing the next frame greedily.
private fun sequence(picks: List<Shot>, opening: Shot?, closing: Shot?): List<Shot> {
    val result = mutableListOf<Shot>()
    val outings = mutableListOf<MutableList<Shot>>()
    for (shot in picks.sortedWith(compareBy(photoOrder) { it.photo })) {
        val prev = outings.lastOrNull()?.last()
        if (prev == null || prev.day != shot.day || shot.photo.time-prev.photo.time > OUTING_GAP)
            outings.add(mutableListOf())
        outings.last().add(shot)
    }
    for (outing in outings) for (window in outing.chunked(6)) {
        val n = window.size
        if (n == 1) { result += window; continue }
        val previous = result.lastOrNull()
        val scores = Array(n+1) { i -> DoubleArray(n) { j ->
            val before = if (i == n) previous else window[i]
            val next = window[j]
            if (before == null) 0.0 else {
                val visual = before.signals.similarity(next.signals)
                val temperature = abs(before.signals.composition.warmth-next.signals.composition.warmth)
                val rhythm = when {
                    before.topic != null && before.topic == next.topic -> -.76
                    before.role == next.role -> -.28
                    before.role == "place" && next.role == "people" -> .28
                    before.role == "people" && next.role == "detail" -> .20
                    else -> .08
                }
                // The same view can receive different labels as the framing changes.
                val repeat = max(0.0,visual-.26)*2.8
                rhythm - repeat - .09*temperature
            }
        } }
        val full = (1 shl n)-1
        val memo = Array(full+1) { DoubleArray(n+1) { Double.NaN } }
        val choice = Array(full) { IntArray(n+1) }
        fun best(mask: Int, last: Int): Double {
            if (mask == full) return 0.0
            if (!memo[mask][last].isNaN()) return memo[mask][last]
            val position = mask.countOneBits()
            var value = Double.NEGATIVE_INFINITY
            for (j in window.indices) {
                if (mask and (1 shl j) != 0) continue
                val shot = window[j]
                val start = position == 0
                val end = position == n-1
                if (shot == opening && !start || shot == closing && !end) continue
                val bookend = when {
                    start && window.first() == outing.first() && shot.role == "place" -> .65
                    end && window.last() == outing.last() && shot.role == "evening" -> .70
                    else -> 0.0
                }
                val score = scores[last][j] + bookend - .15*abs(j-position) + best(mask or (1 shl j),j)
                if (score > value) { value = score; choice[mask][last] = j }
            }
            memo[mask][last] = value
            return value
        }
        best(0,n)
        var mask = 0
        var last = n
        repeat(n) {
            last = choice[mask][last]
            result += window[last]
            mask = mask or (1 shl last)
        }
    }
    return result
}

// Update each candidate against only the newest pick. Even a full 5,000-photo
// review needs at most n × target comparisons and no pairwise similarity matrix.
internal suspend fun curatedAlbum(
    approved: List<Candidate>, pins: Set<String>, target: Int, features: Map<String, Signals>,
    direction: Direction = Direction(), previous: Set<String> = emptySet()
): Album {
    require(target in 1..MAX_PICKS)
    val context = currentCoroutineContext()
    context.ensureActive()
    val pool = approved.sortedByDescending { it.photo.uri in pins }.distinctBy { it.digest }
        .map {
            context.ensureActive()
            Shot(it, features.getValue(it.photo.uri), direction, previous)
        }
    val pinned = pool.filter { it.photo.uri in pins }
    if (pinned.size > target) throw ReviewError("You pinned more photos than fit. Increase the album size or unpin some photos.")
    val remaining = pool.filter { it !in pinned && it.candidate.light in 6..249 && it.candidate.focus > 1 }.toMutableList()
    val picks = mutableListOf<Shot>()
    val days = mutableMapOf<java.time.LocalDate,Int>()
    val topics = mutableMapOf<String,Int>()
    val covered = mutableSetOf<Int>()
    val dated = pool.filter { it.day != null }.sortedBy { it.photo.time }
    val chapters = mutableSetOf<Int>()
    if (direction.style == AlbumStyle.STORY) {
        markOutings(dated)
        // Prefer a beginning, middle and end even when a day is one continuous
        // outing. Split long outings by elapsed time, never by the number of takes.
        for ((outing, shots) in dated.groupBy { it.outing!! }) {
            val start = shots.first().photo.time
            val duration = shots.last().photo.time - start
            val parts = (duration / (40 * 60_000L) + 1).coerceAtMost(3)
            shots.forEach { it.chapter = outing * 3 + ((it.photo.time - start) * parts / (duration + 1)).toInt() }
        }
    }
    suspend fun add(shot: Shot) {
        currentCoroutineContext().ensureActive()
        picks += shot
        remaining.remove(shot)
        shot.day?.let { days[it] = days.getOrDefault(it,0)+1 }
        shot.topic?.let { topics[it] = topics.getOrDefault(it,0)+1 }
        shot.outing?.let { covered += it }
        shot.chapter?.let { chapters += it }
        remaining.forEachIndexed { i, other ->
            if (i % 64 == 0) context.ensureActive()
            other.compare(shot)
        }
    }
    for (pin in pinned) add(pin)
    // Prefer a clear establishing view and a closing view, but never invent
    // a chronology for undated pictures or override a pin.
    val scenic = setOf("landscape","coast","architecture","streets","boats","evening")
    val window = (dated.size / 12).coerceIn(1, 12)
    fun anchor(frames: List<Shot>): Shot? = frames.filter {
        it in remaining && !it.duplicate && it.topic in scenic && it.quality >= 1.65
    }.maxByOrNull { it.rank - it.proximity - .55*it.nearest }
    var opening: Shot? = null
    var closing: Shot? = null
    if (target >= 8 && dated.size >= target && dated.first().day != dated.last().day) {
        if (picks.size < target && picks.none { it in dated.take(window) }) {
            opening = anchor(dated.take(window))
            opening?.let { add(it) }
        }
        if (picks.size < target && picks.none { it in dated.takeLast(window) }) {
            closing = anchor(dated.takeLast(window))
            closing?.let { add(it) }
        }
    }
    while (picks.size < target) {
        val best = remaining.asSequence().filterNot { it.duplicate }.maxByOrNull {
            val topicCount = topics[it.topic] ?: 0
            val dayCount = days[it.day] ?: 0
            val variety = when {
                it.topic == null -> 0.0
                direction.emphasis == Emphasis.VARIETY -> if (topicCount == 0) 1.35 else -.48 * sqrt(topicCount.toDouble())
                topicCount == 0 -> .45
                else -> -.18 * sqrt(topicCount.toDouble())
            }
            val newOuting = if (it.outing != null && it.outing !in covered) .95 else 0.0
            val newChapter = if (it.chapter != null && it.chapter !in chapters) .60 else 0.0
            it.rank + newOuting + newChapter + variety - .33*sqrt(dayCount.toDouble()) -
                .60*it.proximity - 2.4*it.repeatedView - 2.6*max(0.0,it.nearest-.35)
        } ?: break
        add(best)
    }
    if (picks.isEmpty()) throw ReviewError("No clear shots found. Pin a favourite or choose manually.")
    val alternatives = remaining.groupBy { it.neighbour }
    val story = sequence(picks, opening, closing)
    return Album(story.mapIndexed { index, pick ->
        context.ensureActive()
        val reason = when {
            pick in pinned -> "You pinned this photo."
            pick == opening && pick == story.first() -> "An early view to set the scene."
            pick == closing && pick == story.last() -> "A final view from the end of your trip."
            else -> pick.reason()
        }
        val adjacent = listOfNotNull(story.getOrNull(index-1), story.getOrNull(index+1))
        val swaps = alternatives[pick].orEmpty().filter {
            it.candidate.light in 20..235 && it.candidate.focus >= max(3.0,pick.candidate.focus*.4) &&
                (it.nearest >= .82 || (it.day != null && pick.day != null && abs(it.photo.time-pick.photo.time) <= 1_800_000 &&
                    (it.nearest >= .60 || (it.nearest >= .51 && it.topic != null && it.topic == pick.topic))) ||
                    (it.day == null && it.nearest >= .68))
        }.map {
            context.ensureActive()
            val repeat = adjacent.maxOfOrNull { neighbour -> neighbour.signals.similarity(it.signals) } ?: 0.0
            it to (it.nearest*3 + it.quality - max(0.0,repeat-.4))
        }.sortedByDescending { it.second }.take(6).map { it.first }
        Moment(listOf(Frame(pick.photo,reason)) + swaps.map { Frame(it.photo,"Similar framing or subject to this pick.") })
    }, shortOf = target.takeIf { picks.size < it })
}

// Compare only with actual picks (including manual swaps) and earlier suggestions.
// A similar take can still make a useful swap, but it isn't a hidden gem.
internal suspend fun hiddenGems(
    approved: List<Candidate>, features: Map<String, Signals>, album: Album
): List<Frame> {
    val context = currentCoroutineContext()
    context.ensureActive()
    val selected = album.moments.mapTo(hashSetOf()) { it.pick.photo.uri }
    val pool = approved.sortedByDescending { it.photo.uri in selected }.distinctBy { it.digest }
        .mapNotNull {
            context.ensureActive()
            Shot(it, features[it.photo.uri] ?: return@mapNotNull null)
        }
    val picks = pool.filter { it.photo.uri in selected }
    // Without the current picks' embeddings we can't rule out repeated views.
    if (picks.size != selected.size) return emptyList()
    markOutings(pool.filter { it.day != null }.sortedBy { it.photo.time })
    val remaining = pool.filter {
        it.photo.uri !in selected && it.candidate.light in 20..235 && it.candidate.focus >= 5 &&
            it.quality >= 1.9 && it.signals.composition.clipping < .65 &&
            (it.topic != "people" || it.signals.faces.none { face -> face.score < -.3 })
    }.toMutableList()
    val covered = mutableSetOf<Int>()
    val topics = mutableSetOf<String>()
    val picksDated = picks.isNotEmpty() && picks.all { it.day != null }
    fun cover(pick: Shot) {
        pick.outing?.let { covered += it }
        pick.topic?.let { topics += it }
        remaining.removeAll { shot ->
            context.ensureActive()
            val similarity = shot.signals.similarity(pick.signals)
            shot.nearest = max(shot.nearest, similarity)
            val close = shot.day != null && pick.day != null && abs(shot.photo.time - pick.photo.time) < 900_000
            if (close) shot.proximity = 1.0
            shot.candidate.sameScene(pick.candidate) || similarity >= .82 || (close && similarity >= .62)
        }
    }
    picks.forEach { cover(it) }
    val result = mutableListOf<Frame>()
    while (result.size < 8) {
        context.ensureActive()
        val best = remaining.maxByOrNull {
            val missed = if (it.outing != null && it.outing !in covered) 1.2 else 0.0
            val variety = if (it.topic != null && it.topic !in topics) .45 else 0.0
            it.quality + missed + variety - .65*it.proximity - 2.4*max(0.0, it.nearest-.3)
        } ?: break
        val reason = when {
            best.outing != null && best.outing !in covered && picksDated ->
                "This part of the trip is missing from your album."
            best.nearest < .35 && picks.isNotEmpty() -> "A different view from the photos in your album."
            best.signals.composition.separation > .6 && best.signals.composition.edgePull < .15 ->
                "The detail stands out against a quieter background."
            best.topic == "people" && best.signals.faces.any { (it.smile ?: 0f) > .78f } ->
                "A smile stood out in this frame."
            else -> "This photo scored well for light and detail."
        }
        result += Frame(best.photo, reason)
        remaining.remove(best)
        cover(best)
    }
    return result
}

// A pinned opener can appear in every style. Show the shots that best
// illustrate the style from the actual selection without changing its order.
internal fun styleCover(album: Album, style: AlbumStyle, candidates: Map<String, Candidate>,
                        features: Map<String, Signals>, pins: Set<String>): List<Photo> {
    val photos = album.moments.map { it.pick.photo }
    if (style == AlbumStyle.STORY && photos.size > 3)
        return listOf(photos.first(), photos[photos.size / 2], photos.last())
    val direction = Direction(style)
    return photos.sortedByDescending { photo ->
        val signals = features.getValue(photo.uri)
        val shot = Shot(candidates.getValue(photo.uri), signals)
        direction.bonus(shot.role, signals) - if (photo.uri in pins) .1 else 0.0
    }.take(3)
}

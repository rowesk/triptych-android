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

internal data class Signals(val vector: FloatArray, val labels: Set<String>, val faces: List<Portrait>) {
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

private class Shot(val candidate: Candidate, val signals: Signals) {
    val photo = candidate.photo
    val day = photo.time.takeIf { it > 0 }?.localDate()
    val topic = if (candidate.light < 85 && signals.subject in setOf("streets","coast","landscape")) "evening" else signals.subject
    val quality = candidate.quality().let { it.coerceAtMost(2.65) + .22*(it-2.65).coerceAtLeast(0.0) } +
        if (topic != "people") 0.0 else .50 + signals.faces.map { it.score }.average() +
            min(0.0,signals.faces.minOf { it.score }) * .45
    var nearest = 0.0
    var neighbour: Shot? = null
    var proximity = 0.0
    var duplicate = false
    fun compare(pick: Shot) {
        val time = day != null && pick.day != null && abs(photo.time-pick.photo.time) < 900_000
        if (time) proximity = max(proximity, 1.0 - abs(photo.time - pick.photo.time) / 900_000.0)
        val similarity = signals.similarity(pick.signals)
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
        topic != null -> "Selected for a different view of your trip."
        else -> "Selected for detail, light and timing."
    }
}

// Update each candidate against only the newest pick. Even a full 5,000-photo
// review needs at most n × target comparisons and no pairwise similarity matrix.
internal suspend fun curatedAlbum(
    approved: List<Candidate>, pins: Set<String>, target: Int, features: Map<String, Signals>
): Album {
    require(target in 1..MAX_PICKS)
    val pool = approved.sortedByDescending { it.photo.uri in pins }.distinctBy { it.digest }
        .map { Shot(it, features.getValue(it.photo.uri)) }
    val pinned = pool.filter { it.photo.uri in pins }
    if (pinned.size > target) throw ReviewError("You pinned more photos than fit. Increase the album size or unpin some photos.")
    val remaining = pool.filter { it !in pinned && it.candidate.light in 6..249 && it.candidate.focus > 1 }.toMutableList()
    val picks = mutableListOf<Shot>()
    val days = mutableMapOf<java.time.LocalDate,Int>()
    val topics = mutableMapOf<String,Int>()
    suspend fun add(shot: Shot) {
        currentCoroutineContext().ensureActive()
        picks += shot
        remaining.remove(shot)
        shot.day?.let { days[it] = days.getOrDefault(it,0)+1 }
        shot.topic?.let { topics[it] = topics.getOrDefault(it,0)+1 }
        remaining.forEach { it.compare(shot) }
    }
    for (pin in pinned) add(pin)
    // Prefer a clear establishing view and a closing view, but never invent
    // a chronology for undated pictures or override a pin.
    val dated = pool.filter { it.day != null }.sortedBy { it.photo.time }
    val scenic = setOf("landscape","coast","architecture","streets","boats","evening")
    val window = (dated.size / 12).coerceIn(1, 12)
    fun anchor(frames: List<Shot>): Shot? = frames.filter {
        it in remaining && !it.duplicate && it.topic in scenic && it.quality >= 1.65
    }.maxByOrNull { it.quality - it.proximity - .55*it.nearest }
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
            val variety = if (it.topic == null) 0.0 else if (topicCount == 0) .45 else -.18*sqrt(topicCount.toDouble())
            it.quality + variety - .33*sqrt(dayCount.toDouble()) -
                .60*it.proximity - 2.6*max(0.0,it.nearest-.35)
        } ?: break
        add(best)
    }
    if (picks.isEmpty()) throw ReviewError("No clear shots found. Pin a favourite or choose manually.")
    val alternatives = remaining.groupBy { it.neighbour }
    // Keep days chronological. Establish the place first, then vary adjacent subjects.
    val story = picks.sortedWith(compareBy(photoOrder) { it.photo }).groupBy { it.day }.values.flatMap { day ->
        val pending = day.filterNot { it == closing || it == opening }.toMutableList()
        val ordered = mutableListOf<Shot>()
        if (opening != null && opening in day) ordered += opening
        while (pending.isNotEmpty()) {
            val next = if (ordered.isEmpty()) pending.firstOrNull { it.topic in setOf("coast","landscape","streets","architecture") }
                else pending.take(3).firstOrNull { it.topic != ordered.last().topic }
            ordered += (next ?: pending.first()).also { pending.remove(it) }
        }
        if (closing != null && closing in day) ordered += closing
        ordered
    }
    return Album(story.map { pick ->
        val reason = if (pick in pinned) "You pinned this photo." else pick.reason()
        val swaps = alternatives[pick].orEmpty().filter {
            it.candidate.light in 20..235 && it.candidate.focus >= max(3.0,pick.candidate.focus*.4) &&
                (it.nearest >= .82 || (it.day != null && abs(it.photo.time-pick.photo.time) <= 1_800_000 &&
                    (it.nearest >= .60 || (it.nearest >= .51 && it.topic != null && it.topic == pick.topic))) ||
                    (it.day == null && it.nearest >= .68))
        }.sortedByDescending { it.nearest*3 + it.quality }.take(6)
        Moment(listOf(Frame(pick.photo,reason)) + swaps.map { Frame(it.photo,"Similar framing or subject to this pick.") })
    }, shortOf = target.takeIf { picks.size < it })
}

package info.rowesk.triptych

import java.time.Instant
import java.time.ZoneId
import java.time.LocalDate
import java.time.YearMonth
import kotlin.math.*

const val MAX_PHOTOS = 200
const val DEFAULT_PICKS = 20
const val MAX_PICKS = 100
const val MAX_SOURCE = 5000

fun Long.localDate(): LocalDate = Instant.ofEpochMilli(this).atZone(ZoneId.systemDefault()).toLocalDate()
fun LocalDate.start(): Long = atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
enum class DateSource { UNKNOWN, CAPTURE, TRIP_DAY }

// Existing drafts used 0 for an absent timestamp. New imports distinguish it
// from the instant at the Unix epoch, and keep assigned days out of Gallery metadata.
data class Photo(
    val uri: String, val time: Long, val privateHint: Boolean = false,
    val dateSource: DateSource = if (time == 0L) DateSource.UNKNOWN else DateSource.CAPTURE
) {
    val knownDate get() = dateSource != DateSource.UNKNOWN
    val captureTime get() = time.takeIf { dateSource == DateSource.CAPTURE }
    internal fun withDateSource(value: String) =
        if (value.isEmpty()) this else copy(dateSource = DateSource.valueOf(value))

    fun caption(): String {
        if (!knownDate) return "Date unknown"
        val date = time.localDate().format(java.time.format.DateTimeFormatter.ofPattern("d MMM yyyy"))
        return if (dateSource == DateSource.TRIP_DAY) "Trip day · $date" else date
    }
}
data class Geo(val lat: Double, val lon: Double) {
    fun near(other: Geo): Boolean {
        val x = sin(Math.toRadians(lat - other.lat) / 2).pow(2)
        val y = cos(Math.toRadians(lat)) * cos(Math.toRadians(other.lat)) *
            sin(Math.toRadians(lon - other.lon) / 2).pow(2)
        return 12742 * asin(sqrt((x + y).coerceIn(0.0, 1.0))) <= 25
    }
}
data class Candidate(
    val photo: Photo, val hash: Long, val light: Int, val focus: Double, val digest: String,
    val pixels: Long = 0
)
data class Frame(val photo: Photo, val reason: String)
data class Moment(val frames: List<Frame>, val choice: Int = 0) {
    val pick get() = frames[choice]
}
data class Album(val moments: List<Moment>, val byDate: Boolean = false, val shortOf: Int? = null) {
    val order get() = if (byDate) moments.indices.sortedBy {
        moments[it].pick.photo.takeIf { photo -> photo.knownDate }?.time ?: Long.MAX_VALUE
    } else moments.indices.toList()
    fun swap(slot: Int, choice: Int): Album {
        require(choice in moments[slot].frames.indices)
        return copy(moments = moments.mapIndexed { i, m -> if (i == slot) m.copy(choice = choice) else m })
    }
}

fun albumProblem(name: String): String? = when {
    name.trim().isEmpty() -> "Give your album a name."
    name.trim().startsWith('.') || name.trim().endsWith('.') ||
        name.any { it < ' ' || it in "\\/:*?\"<>|" } -> "Use a name without special path characters or a leading or trailing dot."
    name.trim().toByteArray().size > 120 -> "Choose a shorter album name."
    else -> null
}

internal data class Exclusions(val uris: Set<String>, val digests: Set<String>)

// A photo can move between a picker URI and a MediaStore URI. Keep rejected
// copies out of the review even if only the other URI appears in a later scan.
internal fun exclusions(versions: Map<String, String>, denied: Set<String>, blocked: Set<String>): Exclusions {
    val digests = blocked + denied.mapNotNull { versions[it] }
    return Exclusions(denied + versions.filterValues { it in digests }.keys, digests)
}

data class Skipped(val photo: Photo, val reason: String)
internal data class Selection(
    val eligible: List<Candidate>,
    val keep: List<Candidate>,
    val skipped: List<Skipped>,
    val duplicates: List<Photo>,
    val similar: Set<String>
)

internal val photoOrder = compareBy<Photo> { it.takeIf { photo -> photo.knownDate }?.time ?: Long.MAX_VALUE }
    .thenBy { it.uri }

fun shortlist(source: List<Candidate>): List<Candidate> = selectPhotos(source).keep

// A time bucket has no more authority than a visual match. Keep other days available
// for review, and never group a missing timestamp with a dated shot.
internal fun selectPhotos(source: List<Candidate>, pins: Set<String> = emptySet()): Selection {
    val strongest = compareBy<Candidate> { it.photo.uri in pins }.thenBy { it.pixels }.thenBy { it.focus }
    val distinct = source.distinctBy { it.photo.uri }
    val unique = distinct.groupBy { it.digest }.values.map { it.maxWith(strongest) }
        .sortedWith(compareBy(photoOrder) { it.photo })
    val primary = unique.mapTo(hashSetOf()) { it.photo.uri }
    val duplicates = distinct.map { it.photo }.filterNot { it.uri in primary }
    val days = unique.associate { it.photo.uri to it.photo.takeIf { p -> p.knownDate }?.time?.localDate() }
    val groups = mutableListOf<MutableList<Candidate>>()
    val reasons = mutableMapOf<String, String>()
    for (item in unique) {
        val photo = item.photo
        if (item.light !in 5..250 && item.focus <= 3 && photo.uri !in pins) {
            reasons[photo.uri] = "Very dark or bright"
            continue
        }
        val group = if (!photo.knownDate) null else groups.asReversed().asSequence()
            .takeWhile { photo.time - it.first().photo.time <= 180_000 }
            .firstOrNull {
                val head = it.first()
                days[photo.uri] == days[head.photo.uri] && item.similarTo(head, 14, 45)
            }
        if (group == null) groups += mutableListOf(item) else group += item
    }

    val similar = mutableSetOf<String>()
    val leaders = mutableListOf<Candidate>()
    val rank = mutableMapOf<String, Int>()
    for (group in groups) {
        val sorted = group.sortedByDescending { it.focus }
        val best = sorted.first()
        val day = days[best.photo.uri]
        val repeat = day != null && leaders.any { days[it.photo.uri] != day && best.similarTo(it, 6, 18) }
        if (!repeat) leaders += best
        sorted.forEachIndexed { index, item ->
            val uri = item.photo.uri
            if (repeat || sorted.size > 1) similar += uri
            if (index >= 7 && uri !in pins) reasons[uri] = "Similar take in a burst"
            else rank[uri] = index * 2 + if (repeat) 1 else 0
        }
    }

    val ranked = unique.filter { it.photo.uri in rank }
        .sortedWith(compareBy<Candidate> { rank.getValue(it.photo.uri) }.thenByDescending { it.focus })
    val chosen = unique.filter { it.photo.uri in pins }.take(MAX_PHOTOS).toMutableSet()
    val covered = chosen.mapTo(hashSetOf()) { days[it.photo.uri] }
    val byDay = ranked.distinctBy { days[it.photo.uri] }
        .filterNot { days[it.photo.uri] in covered }.sortedWith(compareBy(photoOrder) { it.photo })
    val remaining = MAX_PHOTOS - chosen.size
    // Spread limited day slots across the span, including both endpoints when possible.
    if (byDay.size <= remaining) chosen.addAll(byDay)
    else repeat(remaining) { i -> chosen += byDay[i * byDay.lastIndex / maxOf(1, remaining - 1)] }
    // When otherwise equal, keep both ends of the trip before filling a dense middle.
    val last = ranked.lastOrNull { it.photo.knownDate && it.focus == ranked.firstOrNull()?.focus }
    if (last != null && chosen.size < MAX_PHOTOS) chosen += last
    for (item in ranked) {
        if (chosen.size == MAX_PHOTOS) break
        chosen += item
    }
    if (chosen.isEmpty() && unique.isNotEmpty()) chosen += unique.maxBy { it.focus }
    val skipped = unique.filterNot { it in chosen }.map {
        Skipped(it.photo, reasons[it.photo.uri] ?: "Outside the $MAX_PHOTOS preview shortlist")
    }
    return Selection(unique, unique.filter { it in chosen }, skipped, duplicates, similar)
}

internal fun Candidate.similarTo(other: Candidate, distance: Int, brightness: Int): Boolean =
    (hash xor other.hash).countOneBits() <= distance && abs(light - other.light) <= brightness

data class PeriodChoice(
    val from: LocalDate, val through: LocalDate, val count: Int, val cover: Photo, val days: Int
)
data class DateStats(
    val total: Int, val days: Int, val months: Map<YearMonth, Int>,
    val periods: List<PeriodChoice>, val earliest: LocalDate?
)

internal class DateActivity {
    private val days = sortedMapOf<LocalDate, Pair<Int, Photo>>()
    fun add(photo: Photo) {
        if (!photo.knownDate) return
        val day = photo.time.localDate()
        val old = days[day]
        days[day] = ((old?.first ?: 0) + 1) to (old?.second ?: photo)
    }

    fun summary(earliest: LocalDate?): DateStats {
        val periods = mutableListOf<PeriodChoice>()
        val months = sortedMapOf<YearMonth, Int>()
        for ((day, activity) in days) {
            val (count, cover) = activity
            val month = YearMonth.from(day)
            months[month] = (months[month] ?: 0) + count
            val last = periods.lastOrNull()
            if (last == null || day > last.through.plusDays(3)) {
                periods += PeriodChoice(day, day, count, cover, 1)
            } else {
                periods[periods.lastIndex] = last.copy(through = day, count = last.count + count, days = last.days + 1)
            }
        }
        return DateStats(months.values.sum(), days.size, months, periods, earliest)
    }
}

class ReviewError(message: String) : Exception(message)

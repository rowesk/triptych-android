package info.rowesk.triptych

import android.app.DatePickerDialog
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.*
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.*
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.time.temporal.ChronoUnit

internal fun LocalDate.displayDate(): String = format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM))

@Composable internal fun dateRange(from: LocalDate, through: LocalDate): String =
    if (from == through) from.displayDate()
    else stringResource(R.string.find_period, from.displayDate(), through.displayDate())

@Composable internal fun photoCount(count: Int) = pluralStringResource(R.plurals.find_photos, count, count)

@Composable internal fun CheckRow(title: String, checked: Boolean, change: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().focusRing(Soft).toggleable(checked, role = Role.Checkbox, onValueChange = change)
        .heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
        Checkbox(checked, null, Modifier.padding(end = 12.dp))
        Text(title, fontWeight = Bold)
    }
}

@Composable internal fun Dates(t: Trip, library: PhotoLibrary) {
    val today = LocalDate.now()
    val from = t.from
    val through = t.through
    val duration = ChronoUnit.DAYS.between(from, through).toInt() + 1
    var changeStart by rememberSaveable { mutableStateOf<Boolean?>(null) }
    var previous by rememberSaveable { mutableStateOf<LongArray?>(null) }
    var previousPeriods by rememberSaveable { mutableStateOf(longArrayOf()) }
    var restorePeriods by rememberSaveable { mutableStateOf(false) }
    var moved by rememberSaveable { mutableStateOf<String?>(null) }
    var retry by remember { mutableIntStateOf(0) }
    fun setDates(start: LocalDate, end: LocalDate, movedField: String? = null) {
        if (start == from && end == through) return
        previous = longArrayOf(from.toEpochDay(), through.toEpochDay())
        previousPeriods = t.imports.periods.flatMap { listOf(it.from.toEpochDay(), it.through.toEpochDay()) }.toLongArray()
        restorePeriods = false
        moved = movedField
        t.from = start
        t.through = end
    }

    changeStart?.let { start ->
        val context = LocalContext.current
        val date = if (start) from else through
        DisposableEffect(start, context) {
            val dialog = DatePickerDialog(context, { _, year, month, day ->
                traceFinder("Triptych commit date") {
                    changeStart = null
                    val next = LocalDate.of(year, month + 1, day)
                    if (start) setDates(next, maxOf(next, through), "Through".takeIf { next > through })
                    else setDates(minOf(next, from), next, "From".takeIf { next < from })
                }
            }, date.year, date.monthValue - 1, date.dayOfMonth)
            dialog.setOnDismissListener { changeStart = null }
            dialog.show()
            onDispose {
                traceFinder("Triptych release calendar") {
                    dialog.setOnDismissListener(null)
                    dialog.dismiss()
                }
            }
        }
    }

    Label(stringResource(R.string.find_source))
    Title(stringResource(R.string.find_when), stringResource(R.string.find_when_accent), 36)
    if (library.scope != PhotoScope.FULL) {
        if (library.scope == PhotoScope.NONE) {
            Action(stringResource(R.string.find_choose), onClick = library.pick)
            AccessNotice(library)
            return
        }
        AccessNotice(library)
        Link(stringResource(R.string.find_direct), library.pick)
    } else BodyCopy(stringResource(R.string.find_full), true)
    var current by remember(from, through, library.revision, retry) { mutableStateOf(false) }
    LaunchedEffect(from, through, library.revision, retry) {
        t.countDates()
        current = true
        if (restorePeriods) t.imports.stats?.let { stats ->
            val spans = previousPeriods.asList().chunked(2).mapTo(hashSetOf()) { it[0] to it[1] }
            t.imports.periods = stats.periods.filterTo(mutableSetOf()) {
                (it.from.toEpochDay() to it.through.toEpochDay()) in spans
            }
            restorePeriods = false
        }
    }

    @Composable fun Endpoint(start: Boolean, modifier: Modifier) {
        Column(modifier.clip(Soft).background(Stone).focusRing(Soft).clickable(role = Role.Button) { changeStart = start }
            .padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Label(stringResource(if (start) R.string.find_from else R.string.find_until))
            Text((if (start) from else through).displayDate(), fontWeight = Bold, fontSize = 18.sp)
        }
    }
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        if (maxWidth < 300.dp * LocalDensity.current.fontScale) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Endpoint(true, Modifier.fillMaxWidth())
                Endpoint(false, Modifier.fillMaxWidth())
            }
        } else Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Endpoint(true, Modifier.weight(1f))
            Endpoint(false, Modifier.weight(1f))
        }
    }
    previous?.let { old ->
        Row(verticalAlignment = Alignment.CenterVertically) {
            BodyChange(moved?.let { stringResource(R.string.find_moved, it, from.displayDate()) }
                ?: stringResource(R.string.find_changed))
            Link(stringResource(R.string.find_undo)) {
                t.from = LocalDate.ofEpochDay(old[0])
                t.through = LocalDate.ofEpochDay(old[1])
                restorePeriods = true
                previous = null
            }
        }
    }
    var shortcuts by rememberSaveable { mutableStateOf(false) }
    Column {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            TextButton({ setDates(today.minusDays(6), today) }, Modifier.weight(1.2f)) { Text(stringResource(R.string.find_week)) }
            TextButton({ setDates(today.withDayOfYear(1), today) }, Modifier.weight(1f)) { Text("This year") }
            TextButton({ shortcuts = !shortcuts }, Modifier.weight(.85f)) { Text(if (shortcuts) "Less" else "More") }
        }
        if (shortcuts) {
            BodyCopy(stringResource(R.string.find_local_dates), true)
            Link(stringResource(R.string.find_earlier)) { setDates(from.minusDays(1), through) }
            Link(stringResource(R.string.find_later)) { setDates(from, through.plusDays(1)) }
            Link(stringResource(R.string.find_year, today.year - 1)) {
                setDates(LocalDate.of(today.year - 1, 1, 1), LocalDate.of(today.year - 1, 12, 31))
            }
        }
    }
    val stats = t.imports.stats?.takeIf { current && t.imports.range == (from to through) }
    val periods = if (stats == null) emptySet() else t.imports.periods
    val selectedCount = if (periods.isEmpty()) stats?.total ?: 0 else periods.sumOf { it.count }
    val span = pluralStringResource(R.plurals.find_days, duration, duration)
    if (stats == null) {
        if (!current || t.imports.countError.isEmpty()) {
            LinearProgressIndicator(Modifier.fillMaxWidth())
            BodyCopy(stringResource(R.string.find_counting, span, t.imports.counted))
        } else {
            BodyCopy(t.imports.countError)
            Link(stringResource(R.string.find_retry)) { retry++ }
        }
    } else {
        val active = pluralStringResource(R.plurals.find_active, stats.days, stats.days)
        val summary = when {
            stats.total == 0 -> span
            stats.days == 1 -> "${photoCount(stats.total)} on ${stats.periods.first().from.displayDate()}"
            else -> stringResource(R.string.find_summary, span, photoCount(stats.total), active)
        }
        Column(Modifier.fillMaxWidth().clip(Soft).background(Sky).padding(16.dp)
            .semantics { liveRegion = LiveRegionMode.Polite }, verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(summary, color = Blue, fontWeight = Bold)
            if (stats.total == 0) BodyCopy(stringResource(
                if (library.scope == PhotoScope.SELECTED) R.string.find_selected_empty else R.string.find_empty), true)
            else if (duration > 21) BodyCopy(stringResource(
                if (duration > 90) R.string.find_season else R.string.find_long), true)
        }
        if (duration > 90 && stats.total > 0) ActivityStrip(from, through, stats.months, periods)
        if (stats.periods.size > 1) {
            Label(pluralStringResource(R.plurals.find_suggestions, stats.periods.size, stats.periods.size))
            BodyCopy(stringResource(R.string.find_breaks), true)
            LazyColumn(Modifier.fillMaxWidth().heightIn(max = 340.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(stats.periods, key = { it.from.toEpochDay() }) { period ->
                    val checked = period in periods
                    Row(Modifier.fillMaxWidth().clip(Soft).background(if (checked) Sky else Stone)
                        .focusRing(Soft).toggleable(checked, role = Role.Checkbox) {
                            t.imports.periods = if (it) periods + period else periods - period
                        }.padding(10.dp), verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Picture(period.cover, Modifier.size(76.dp).clip(RoundedCornerShape(10.dp)), fit = true)
                        Column(Modifier.weight(1f)) {
                            Text(dateRange(period.from, period.through), fontWeight = Bold)
                            BodyCopy(photoCount(period.count), true)
                        }
                        Checkbox(checked, null)
                    }
                }
            }
            if (periods.isNotEmpty()) Link(stringResource(R.string.find_restore_dates)) {
                t.imports.periods = emptySet()
            }
        }
    }
    val earliest = stats?.earliest
    if (through > today) BodyCopy(stringResource(R.string.find_future), true)
    if (earliest != null && from < earliest) BodyCopy(stringResource(R.string.find_before, earliest.displayDate()), true)
    val extras = remember(t.imports.direct, t.imports.matchedDates, periods, stats) {
        if (stats == null) emptyList() else extraPhotos(t.imports.direct, t.imports.matchedDates, periods)
    }
    val added = extras.count { it.uri !in t.imports.omittedDirect }
    if (extras.isNotEmpty()) AddedPhotos(t, extras, selectedCount, added)
    CheckRow(stringResource(R.string.find_narrow), t.usePlace) { t.usePlace = it }
    val canSearch = stats != null && selectedCount > 0
    if (t.usePlace) {
        BodyCopy(stringResource(R.string.find_tags), true)
        if (library.locationDenied) BodyCopy(stringResource(R.string.find_tags_denied), true)
    }
    if (t.usePlace && !library.locationAllowed) {
        Action(if (library.locationBlocked) "Allow photo locations in settings" else "Allow photo locations",
            enabled = canSearch, onClick = library.search)
        Action("Continue without places", secondary = true, enabled = canSearch) {
            t.usePlace = false
            library.search()
        }
    } else {
        val action = when {
            t.usePlace -> "Choose places"
            periods.isNotEmpty() || added > 0 || duration > 21 ->
                stringResource(R.string.find_use_subset, photoCount(selectedCount + added))
            else -> stringResource(R.string.find_photos_action)
        }
        Action(action, enabled = canSearch, onClick = library.search)
    }
    ReminderControls(t)
    BodyCopy(stringResource(R.string.find_missing), true)
    if (library.scope == PhotoScope.FULL) Link(stringResource(R.string.find_choose), library.pick)
}

@Composable private fun AddedPhotos(t: Trip, extras: List<Photo>, selectedCount: Int, added: Int) {
    var review by rememberSaveable { mutableStateOf(false) }
    val omitted = t.imports.omittedDirect
    Column(Modifier.fillMaxWidth().clip(Soft).background(Stone).padding(12.dp)) {
        Text("${photoCount(selectedCount)} from these dates + $added you added", fontWeight = Bold,
            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
        Link("Review added photos") { review = true }
        Link(if (added == 0) "Include added photos" else "Use only these dates") {
            val ids = extras.map { it.uri }
            t.imports.omittedDirect = if (added == 0) omitted - ids.toSet() else omitted + ids
        }
    }
    if (review) AlertDialog(onDismissRequest = { review = false },
        title = { Text("Added photos · $added included") },
        text = {
            LazyColumn(Modifier.heightIn(max = 360.dp)) {
                items(extras, key = { it.uri }) { photo ->
                    val checked = photo.uri !in omitted
                    Row(Modifier.fillMaxWidth().focusRing(Soft).toggleable(checked, role = Role.Checkbox) {
                        t.imports.omittedDirect = if (it) omitted - photo.uri else omitted + photo.uri
                    }.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Picture(photo, Modifier.size(68.dp).clip(Soft), fit = true)
                        Text(photo.caption(), Modifier.weight(1f))
                        Checkbox(checked, null)
                    }
                }
            }
        }, confirmButton = { Link("Done") { review = false } })
}

@Composable private fun RowScope.BodyChange(message: String) {
    Text(message, Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite },
        fontSize = 14.sp, color = Muted)
}

@Composable private fun ActivityStrip(
    from: LocalDate, through: LocalDate, months: Map<YearMonth, Int>, periods: Set<PeriodChoice>
) {
    val first = YearMonth.from(from)
    val length = ChronoUnit.MONTHS.between(first, YearMonth.from(through)).toInt() + 1
    val busiest = months.maxByOrNull { it.value } ?: return
    val locale = LocalConfiguration.current.locales[0]
    val fmt = remember(locale) { DateTimeFormatter.ofPattern("MMM uuuu", locale) }
    val peak = busiest.key.format(fmt)
    val selected = if (periods.isEmpty()) emptyList() else months.keys.filter { month ->
        periods.any { month in YearMonth.from(it.from)..YearMonth.from(it.through) }
    }
    val selection = when {
        selected.isEmpty() -> ""
        selected.size <= 3 -> "\nSelected · " + selected.joinToString { it.format(fmt) }
        else -> "\n${selected.size} months selected"
    }
    val description = "Busiest month · $peak · ${photoCount(busiest.value)}$selection"
    Column(Modifier.fillMaxWidth().clearAndSetSemantics { contentDescription = description }) {
        BodyCopy(description, true)
        if (length > 12) return@Column
        Row(Modifier.fillMaxWidth().height(52.dp), verticalAlignment = Alignment.Bottom,
            horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            repeat(length) { index ->
                val month = first.plusMonths(index.toLong())
                val count = months[month] ?: 0
                val active = periods.isEmpty() || month in selected
                Box(Modifier.weight(1f).height(if (count == 0) 2.dp else (4f + 44f * count / busiest.value).dp)
                    .background(if (count == 0) Stone else if (active) Blue else Muted, RoundedCornerShape(4.dp)))
            }
        }
        Row(Modifier.fillMaxWidth()) {
            for (index in 0 until length step 3) {
                Text(first.plusMonths(index.toLong()).month.getDisplayName(java.time.format.TextStyle.SHORT, locale),
                    Modifier.weight(minOf(3, length - index).toFloat()), color = Muted, fontSize = 13.sp)
            }
        }
    }
}

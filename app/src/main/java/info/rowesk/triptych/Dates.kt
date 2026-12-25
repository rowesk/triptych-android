package info.rowesk.triptych

import android.app.DatePickerDialog
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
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
    Row(Modifier.fillMaxWidth().toggleable(checked, role = Role.Checkbox, onValueChange = change)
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
    var crossed by rememberSaveable { mutableStateOf(false) }
    var retry by remember { mutableIntStateOf(0) }
    fun setDates(start: LocalDate, end: LocalDate, movedOther: Boolean = false) {
        if (start == from && end == through) return
        previous = longArrayOf(from.toEpochDay(), through.toEpochDay())
        previousPeriods = t.imports.periods.flatMap { listOf(it.from.toEpochDay(), it.through.toEpochDay()) }.toLongArray()
        restorePeriods = false
        crossed = movedOther
        t.from = start
        t.through = end
    }

    changeStart?.let { start ->
        val context = LocalContext.current
        val date = if (start) from else through
        DisposableEffect(start, date, context) {
            val dialog = DatePickerDialog(context, { _, year, month, day ->
                val next = LocalDate.of(year, month + 1, day)
                if (start) setDates(next, maxOf(next, through), next > through)
                else setDates(minOf(next, from), next, next < from)
            }, date.year, date.monthValue - 1, date.dayOfMonth)
            dialog.setOnDismissListener { changeStart = null }
            dialog.show()
            onDispose {
                dialog.setOnDismissListener(null)
                dialog.dismiss()
            }
        }
    }

    Label(stringResource(R.string.find_source))
    Title(stringResource(R.string.find_when), stringResource(R.string.find_when_accent), 36)
    if (library.scope != PhotoScope.FULL) {
        AccessNotice(library)
        if (library.scope == PhotoScope.NONE) {
            Action(stringResource(R.string.find_choose), onClick = library.pick)
            return
        }
        Link(stringResource(R.string.find_direct), library.pick)
    }
    LaunchedEffect(from, through, library.revision, retry) {
        t.countDates()
        if (restorePeriods) t.imports.stats?.let { stats ->
            val spans = previousPeriods.asList().chunked(2).mapTo(hashSetOf()) { it[0] to it[1] }
            t.imports.periods = stats.periods.filterTo(mutableSetOf()) {
                (it.from.toEpochDay() to it.through.toEpochDay()) in spans
            }
            restorePeriods = false
        }
    }

    @Composable fun Endpoint(start: Boolean, modifier: Modifier) {
        Column(modifier.clip(Soft).background(Stone).clickable(role = Role.Button) { changeStart = start }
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
            BodyChange(if (crossed) R.string.find_moved else R.string.find_changed)
            Link(stringResource(R.string.find_undo)) {
                t.from = LocalDate.ofEpochDay(old[0])
                t.through = LocalDate.ofEpochDay(old[1])
                restorePeriods = true
                previous = null
            }
        }
    }
    val stats = t.imports.stats?.takeIf { t.imports.range == (from to through) }
    val periods = if (stats == null) emptySet() else t.imports.periods
    val selectedCount = if (periods.isEmpty()) stats?.total ?: 0 else periods.sumOf { it.count }
    val span = pluralStringResource(R.plurals.find_days, duration, duration)
    if (stats == null) {
        if (t.imports.countError.isEmpty()) {
            LinearProgressIndicator(Modifier.fillMaxWidth())
            BodyCopy(stringResource(R.string.find_counting, span, t.imports.counted))
        } else {
            BodyCopy(t.imports.countError)
            Link(stringResource(R.string.find_retry)) { retry++ }
        }
    } else {
        val active = pluralStringResource(R.plurals.find_active, stats.days, stats.days)
        val summary = stringResource(R.string.find_summary, span, photoCount(stats.total), active)
        Column(Modifier.fillMaxWidth().clip(Soft).background(Sky).padding(16.dp)
            .semantics { liveRegion = LiveRegionMode.Polite }, verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(summary, color = Blue, fontWeight = Bold)
            if (stats.total == 0) BodyCopy(stringResource(
                if (library.scope == PhotoScope.SELECTED) R.string.find_selected_empty else R.string.find_empty), true)
            else if (duration > 21) BodyCopy(stringResource(
                if (duration > 90) R.string.find_season else R.string.find_long), true)
        }
        if (duration > 90 && stats.total > 0) ActivityStrip(from, through, stats.months)
        if (stats.periods.size > 1 || (duration > 90 && stats.periods.isNotEmpty())) {
            Label(pluralStringResource(R.plurals.find_suggestions, stats.periods.size, stats.periods.size))
            if (stats.periods.size > 1) BodyCopy(stringResource(R.string.find_breaks), true)
            LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                items(stats.periods) { period ->
                    val checked = period in periods
                    Column(Modifier.width(186.dp).clip(Soft).background(if (checked) Sky else Stone)
                        .toggleable(checked, role = Role.Checkbox) {
                            t.imports.periods = if (it) periods + period else periods - period
                        }.padding(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Picture(period.cover, Modifier.fillMaxWidth().height(94.dp).clip(RoundedCornerShape(10.dp)))
                        Text(dateRange(period.from, period.through), fontWeight = Bold)
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(checked, null, Modifier.padding(end = 8.dp))
                            BodyCopy(photoCount(period.count), true)
                        }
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
    CheckRow(stringResource(R.string.find_narrow), t.usePlace) { t.usePlace = it }
    if (t.usePlace) {
        BodyCopy(stringResource(R.string.find_tags), true)
        if (library.locationBlocked) Link(stringResource(R.string.find_settings), library.settings)
    }
    val action = when {
        periods.isNotEmpty() -> stringResource(R.string.find_use_subset, photoCount(selectedCount))
        duration > 21 -> stringResource(R.string.find_all_dates)
        else -> stringResource(R.string.find_photos_action)
    }
    Action(action, enabled = stats != null && selectedCount > 0, onClick = library.search)
    if (periods.isNotEmpty()) Action(stringResource(R.string.find_all_dates), secondary = true) {
        t.imports.periods = emptySet()
        library.search()
    }
    BodyCopy(stringResource(R.string.find_local_dates), true)
    var shortcuts by rememberSaveable { mutableStateOf(false) }
    Link(if (shortcuts) "Hide date shortcuts" else "Date shortcuts") { shortcuts = !shortcuts }
    if (shortcuts) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            TextButton({ setDates(from.minusDays(1), through) }, Modifier.weight(1f)) { Text(stringResource(R.string.find_earlier)) }
            TextButton({ setDates(from, through.plusDays(1)) }, Modifier.weight(1f)) { Text(stringResource(R.string.find_later)) }
        }
        Link(stringResource(R.string.find_week)) { setDates(today.minusDays(6), today) }
        Link(stringResource(R.string.find_year, today.year)) { setDates(today.withDayOfYear(1), today) }
        Link(stringResource(R.string.find_year, today.year - 1)) {
            setDates(LocalDate.of(today.year - 1, 1, 1), LocalDate.of(today.year - 1, 12, 31))
        }
    }
    BodyCopy(stringResource(R.string.find_missing), true)
    Link(stringResource(R.string.find_choose), library.pick)
    var reminders by rememberSaveable { mutableStateOf(false) }
    Link(if (reminders) "Hide reminders" else "Trip reminders") { reminders = !reminders }
    if (reminders) ReminderControls(t)
}

@Composable private fun RowScope.BodyChange(message: Int) {
    Text(stringResource(message), Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite },
        fontSize = 14.sp, color = Muted)
}

@Composable private fun ActivityStrip(from: LocalDate, through: LocalDate, months: Map<YearMonth, Int>) {
    val first = YearMonth.from(from)
    val length = ChronoUnit.MONTHS.between(first, YearMonth.from(through)).toInt() + 1
    val peak = months.values.maxOrNull()?.coerceAtLeast(1) ?: 1
    val locale = LocalConfiguration.current.locales[0]
    val fmt = DateTimeFormatter.ofPattern(android.text.format.DateFormat.getBestDateTimePattern(locale, "MMMy"), locale)
    Label(stringResource(R.string.find_months))
    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        items(length) { i ->
            val month = first.plusMonths(i.toLong())
            val count = months[month] ?: 0
            val text = month.format(fmt)
            val description = stringResource(R.string.find_month_count, text, photoCount(count))
            Column(Modifier.widthIn(min = 72.dp).clearAndSetSemantics { contentDescription = description },
                horizontalAlignment = Alignment.CenterHorizontally) {
                Text(count.toString(), fontWeight = Bold, color = Blue)
                Box(Modifier.height(48.dp), contentAlignment = Alignment.BottomCenter) {
                    Box(Modifier.width(24.dp).height(if (count == 0) 2.dp else (4f + 44f * count / peak).dp)
                        .background(if (count == 0) Stone else Blue, RoundedCornerShape(4.dp)))
                }
                BodyCopy(text, true)
            }
        }
    }
}

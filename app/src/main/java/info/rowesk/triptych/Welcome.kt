package info.rowesk.triptych

import android.content.Context
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.*
import androidx.compose.ui.res.*
import androidx.compose.ui.text.input.*
import androidx.compose.ui.unit.*
import androidx.core.content.edit

private enum class Confirm { REPLACE, FORGET, DISCARD }

@Composable internal fun Home(t: Trip, library: PhotoLibrary) {
    val context = LocalContext.current
    val returning = t.hasDraft || t.hasImport
    var confirm by rememberSaveable { mutableStateOf<Confirm?>(null) }
    var manage by rememberSaveable { mutableStateOf(false) }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val scale = LocalDensity.current.fontScale
        val compact = maxHeight < 740.dp || scale > 1.25f || maxWidth > 480.dp
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
            if (!returning) Postcards()
            Column(Modifier.fillMaxWidth().padding(horizontal = 22.dp, vertical = 18.dp),
                verticalArrangement = Arrangement.spacedBy(if (compact) 12.dp else 16.dp)) {
                Wordmark()
                if (!returning) {
                    Title(stringResource(R.string.find_intro), stringResource(R.string.find_intro_accent),
                        if (compact) 32 else 42)
                    BodyCopy(stringResource(R.string.find_welcome_detail))
                }
                if (t.hasImport) {
                    val dates = t.selected.mapNotNull { it.photo.time.takeIf { time -> time > 0 }?.localDate() }
                    val first = dates.minOrNull()
                    val last = dates.maxOrNull()
                    val count = photoCount(t.selected.size)
                    Label(stringResource(R.string.find_in_progress))
                    BodyCopy(if (first == null || last == null) count else
                        stringResource(R.string.find_trip_summary, dateRange(first, last), count))
                    if (t.reviewState.pending.isNotEmpty()) {
                        Note(stringResource(R.string.find_unfinished), stringResource(R.string.find_interrupted))
                    }
                    Action(stringResource(R.string.find_continue_selection)) { t.resumeImport() }
                }
                if (t.hasDraft) LastTrip(t, compact)
                Action(stringResource(if (returning) R.string.find_another else R.string.find_start),
                    secondary = returning) {
                    if (t.hasImport) confirm = Confirm.REPLACE else t.start()
                }
                if (!returning) BodyCopy("Works offline. No account needed.", true)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                        Link(stringResource(R.string.find_help)) { t.go(Step.HELP) }
                    }
                    if (BuildConfig.CLOUD_AVAILABLE) Link("Settings") { t.addKey(Step.WELCOME) }
                }
                ReminderSummary(t)
                if (!t.hasImport && library.canSuggest && library.scope != PhotoScope.NONE &&
                    suggestionsEnabled(context) && !hasReminder()) SuggestDates(t, library.revision)
                if (returning) {
                    HorizontalDivider()
                    Link(stringResource(if (manage) R.string.find_done else R.string.find_manage)) { manage = !manage }
                    if (manage) {
                        if (t.hasImport) Link(stringResource(R.string.find_discard)) { confirm = Confirm.DISCARD }
                        if (returning) Link(stringResource(R.string.find_forget)) { confirm = Confirm.FORGET }
                    }
                }
            }
        }
    }
    confirm?.let { decision ->
        val forget = decision == Confirm.FORGET
        AlertDialog(
            onDismissRequest = { confirm = null },
            title = { Text(stringResource(if (forget) R.string.find_forget_title else R.string.find_discard_title)) },
            text = { Text(stringResource(when {
                forget -> R.string.find_forget_detail
                t.reviewState.pending.isNotEmpty() -> R.string.find_discard_review
                else -> R.string.find_discard_detail
            })) },
            confirmButton = {
                Link(stringResource(if (forget) R.string.find_forget_yes else R.string.find_discard_yes)) {
                    when (decision) {
                        Confirm.FORGET -> {
                            t.clearProject()
                            context.getSharedPreferences("finder", Context.MODE_PRIVATE).edit { remove("dismissed") }
                        }
                        Confirm.REPLACE -> t.start()
                        Confirm.DISCARD -> {
                            t.discardImport()
                            Reminders.cancel(context)
                        }
                    }
                    confirm = null
                    manage = false
                }
            },
            dismissButton = { Link(stringResource(android.R.string.cancel)) { confirm = null } }
        )
    }
}

@Composable private fun LastTrip(t: Trip, compact: Boolean) {
    val photos = t.album.moments.map { it.pick.photo }
    val dates = photos.filter { it.time > 0 }.map { it.time.localDate() }.sorted()
    val count = photos.size
    val cover = t.savedPhotos.firstOrNull() ?: photos.firstOrNull()
    val action = when {
        !t.saving.started -> stringResource(R.string.find_edit)
        t.readyToShare -> stringResource(R.string.find_view)
        count == t.saving.omitted.size -> stringResource(R.string.find_review_save)
        else -> stringResource(R.string.find_finish, t.saved, count - t.saving.omitted.size)
    }
    if (cover != null) Picture(cover, Modifier.fillMaxWidth().height(if (compact) 112.dp else 190.dp).clip(Soft),
        edge = 760, alt = stringResource(R.string.find_cover, t.draftTitle))
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Title(t.draftTitle, size = if (compact) 30 else 37)
        BodyCopy(if (dates.isEmpty()) photoCount(count)
            else stringResource(R.string.find_trip_summary, dateRange(dates.first(), dates.last()), photoCount(count)))
    }
    Action(action, secondary = t.hasImport) { t.restore() }
}

internal fun suggestionsEnabled(context: Context) =
    context.getSharedPreferences("finder", Context.MODE_PRIVATE).getBoolean("suggest", true)

internal fun setSuggestionsEnabled(context: Context, enabled: Boolean) {
    context.getSharedPreferences("finder", Context.MODE_PRIVATE).edit { putBoolean("suggest", enabled) }
    if (!enabled) Reminders.cancel(context)
}

@Composable private fun SuggestDates(t: Trip, revision: Int) {
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("finder", Context.MODE_PRIVATE) }
    var hidden by remember { mutableStateOf(false) }
    if (hidden) return
    LaunchedEffect(revision) { t.countDates() }
    val period = t.imports.stats?.periods?.lastOrNull { it.days >= 3 && it.count >= 6 } ?: return
    val id = "${period.from}/${period.through}/${period.count}"
    if (prefs.getString("dismissed", null) == id) return
    Column(Modifier.fillMaxWidth().clip(Soft).background(Sky).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Label(stringResource(R.string.find_suggestion))
        Text(dateRange(period.from, period.through), fontWeight = Bold)
        BodyCopy(stringResource(R.string.find_suggest_detail, photoCount(period.count), pluralStringResource(R.plurals.find_active, period.days, period.days)))
        Action(stringResource(R.string.find_review_dates)) {
            t.from = period.from
            t.through = period.through
            t.go(Step.DATES)
        }
        Link(stringResource(R.string.find_dismiss)) {
            prefs.edit { putString("dismissed", id) }
            Reminders.cancel(context)
            hidden = true
        }
        Link(stringResource(R.string.find_disable)) {
            setSuggestionsEnabled(context, false)
            hidden = true
        }
    }
}

@Composable internal fun Key(t: Trip) {
    // Keep pasted credentials out of saved instance state, including during rotation.
    var input by remember { mutableStateOf("") }
    var selected by remember { mutableStateOf(t.provider) }
    Title("Settings", size = 36)
    Note("On this phone · Default", "Photos are picked locally. Adding a key gives you a separate review button. You decide each time whether to send previews.")
    if (t.hasKey) {
        BodyCopy("${t.provider.title} is available for this session.")
        Link("Remove API key") { t.forget() }
    }
    Text("Optional AI review", fontWeight = Bold)
    Provider.entries.forEach { option ->
        Row(Modifier.fillMaxWidth().selectable(selected == option, role = androidx.compose.ui.semantics.Role.RadioButton) {
            selected = option
            input = ""
            t.error = ""
        }.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            RadioButton(selected == option, null)
            Spacer(Modifier.width(12.dp))
            Column {
                Text(option.title, fontWeight = Bold)
                BodyCopy(option.company, true)
            }
        }
    }
    OutlinedTextField(input, { input = it.take(513) }, Modifier.fillMaxWidth(),
        label = { Text("${selected.company} API key") },
        visualTransformation = PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false),
        singleLine = true, shape = Soft)
    BodyCopy("Your ${selected.company} account pays for reviews. The key stays in memory until you remove it or Android closes the app. Saving a key replaces any previous one.", true)
    Action("Use this key", input.isNotBlank()) { t.acceptKey(input, selected) }
    Link("Cancel") { t.back() }
}

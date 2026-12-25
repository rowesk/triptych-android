package info.rowesk.triptych

import android.content.Context
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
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
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.*
import androidx.compose.ui.unit.*
import androidx.core.content.edit
import java.time.LocalDate

private enum class Confirm { REPLACE, FORGET, DISCARD }

@OptIn(ExperimentalLayoutApi::class)
@Composable internal fun Home(t: Trip, library: PhotoLibrary) {
    val context = LocalContext.current
    val returning = t.hasDraft || t.hasImport || t.albums.isNotEmpty()
    val reminder = hasReminder()
    var confirm by rememberSaveable { mutableStateOf<Confirm?>(null) }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val scale = LocalDensity.current.fontScale
        val compact = maxHeight < 740.dp || scale > 1.25f || maxWidth > 480.dp
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
            if (!returning && !reminder) Postcards()
            Column(Modifier.fillMaxWidth().padding(horizontal = 22.dp, vertical = 18.dp),
                verticalArrangement = Arrangement.spacedBy(if (compact) 12.dp else 16.dp)) {
                Wordmark()
                ReminderSummary(t)
                if (!returning) {
                    Title(stringResource(R.string.find_intro), stringResource(R.string.find_intro_accent),
                        if (compact) 32 else 42)
                    BodyCopy(stringResource(R.string.home_intro))
                    BodyCopy(stringResource(R.string.home_offline), true)
                    Action(stringResource(R.string.find_start)) { t.start() }
                    Action(stringResource(R.string.home_choose), secondary = true, onClick = library.pick)
                } else {
                    val searchFirst = t.hasImport && (!t.hasDraft || t.importUpdatedAt > t.draftUpdatedAt)
                    if (searchFirst) UnfinishedSearch(t, primary = true) { confirm = Confirm.DISCARD }
                    if (t.hasDraft && searchFirst) HorizontalDivider()
                    if (t.hasDraft) LastTrip(t, compact, primary = !searchFirst)
                    if (t.hasImport && !searchFirst) {
                        HorizontalDivider()
                        UnfinishedSearch(t, primary = false) { confirm = Confirm.DISCARD }
                    }
                    if (t.hasDraft || t.hasImport) HorizontalDivider()
                    if (t.albums.isNotEmpty()) Action("My albums", secondary = t.hasDraft || t.hasImport) {
                        t.go(Step.LIBRARY)
                    }
                    if (t.needsReplace) BodyCopy(if (t.saving.started)
                        "Finish saving “${t.draftTitle}” before accepting new picks."
                    else stringResource(R.string.home_one_album, t.draftTitle), true)
                    Action(stringResource(R.string.find_another), secondary = true) {
                        if (t.hasImport) confirm = Confirm.REPLACE else t.start()
                    }
                }
                if (!t.hasImport && library.canSuggest && library.scope != PhotoScope.NONE &&
                    suggestionsEnabled(context) && !reminder) SuggestDates(t, library.revision)
                FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Link(stringResource(R.string.find_help)) { t.go(Step.HELP) }
                    if (BuildConfig.CLOUD_AVAILABLE) Link(stringResource(R.string.home_ai)) { t.addKey(Step.WELCOME) }
                }
                if (t.hasImport || t.hasDraft && !t.inLibrary) Command(stringResource(R.string.home_forget)) { confirm = Confirm.FORGET }
            }
        }
    }
    confirm?.let { decision ->
        val forget = decision == Confirm.FORGET
        AlertDialog(
            onDismissRequest = { confirm = null },
            title = { Text(stringResource(if (forget) R.string.home_forget_title else R.string.home_discard_title)) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (t.hasDraft) Text(stringResource(
                        if (forget) R.string.home_forget_album else R.string.home_kept, t.draftTitle))
                    Text(stringResource(if (forget) R.string.home_forget_detail else R.string.home_discard_detail))
                }
            },
            confirmButton = {
                Link(stringResource(when (decision) {
                    Confirm.FORGET -> R.string.home_forget_yes
                    Confirm.REPLACE -> R.string.home_replace_yes
                    Confirm.DISCARD -> R.string.home_discard_yes
                })) {
                    when (decision) {
                        Confirm.FORGET -> {
                            t.clearProject()
                            context.getSharedPreferences("finder", Context.MODE_PRIVATE).edit { remove("dismissed") }
                        }
                        Confirm.REPLACE -> t.start()
                        Confirm.DISCARD -> t.discardImport()
                    }
                    confirm = null
                }
            },
            dismissButton = { Link(stringResource(android.R.string.cancel)) { confirm = null } }
        )
    }
}

private fun photoDates(photos: List<Photo>): ClosedRange<LocalDate>? {
    val dated = photos.filter { it.knownDate }
    val first = dated.minOfOrNull { it.time } ?: return null
    return first.localDate()..dated.maxOf { it.time }.localDate()
}

@Composable private fun PhotoSummary(photos: List<Photo>) {
    val dates = remember(photos) { photoDates(photos) }
    val count = photoCount(photos.size)
    BodyCopy(if (dates == null) count else stringResource(R.string.find_trip_summary,
        dateRange(dates.start, dates.endInclusive), count))
}

@Composable private fun UnfinishedSearch(t: Trip, primary: Boolean, discard: () -> Unit) {
    val photos = remember(t.imports) { derivedStateOf { t.localPool().map { it.photo } } }.value
    Text(stringResource(R.string.home_search), Modifier.semantics { heading() }, fontWeight = Bold)
    PhotoSummary(photos)
    val strip = photos.asSequence().filterNot {
        it.privateHint || it.uri in t.imports.sensitive || it.uri in t.imports.changed
    }.take(3).toList()
    if (strip.isNotEmpty()) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        strip.forEach { photo ->
            Picture(photo, Modifier.weight(1f).height(94.dp).clip(Soft), fit = true)
        }
    }
    if (t.reviewState.pending.isNotEmpty()) BodyCopy(stringResource(R.string.home_interrupted), true)
    Action(stringResource(R.string.home_review), secondary = !primary) { t.resumeImport() }
    Command(stringResource(R.string.home_discard), onClick = discard)
}

@Composable private fun LastTrip(t: Trip, compact: Boolean, primary: Boolean) {
    val saved = t.readyToShare
    val photos = t.album.order.mapIndexedNotNull { position, slot ->
        t.album.moments[slot].pick.photo.takeUnless { saved && position in t.saving.omitted }
    }
    val cover = t.coverPhoto()
    val action = when {
        t.inLibrary -> "Open album"
        !t.saving.started -> stringResource(R.string.find_edit)
        saved -> stringResource(R.string.home_view)
        photos.size == t.saving.omitted.size -> stringResource(R.string.find_review_save)
        else -> stringResource(R.string.find_finish, t.saved, photos.size - t.saving.omitted.size)
    }
    val title: @Composable () -> Unit = {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Label(stringResource(when {
                t.inLibrary -> R.string.home_library
                saved -> R.string.home_saved
                t.saving.started -> R.string.home_saving
                else -> R.string.home_album
            }))
            Title(t.draftTitle, size = if (compact) 30 else 36)
            PhotoSummary(photos)
        }
    }
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val width = maxWidth
        val inset = minOf(168.dp, maxWidth * .38f)
        val stack = maxWidth - inset < 198.dp * LocalDensity.current.fontScale || t.draftTitle.length > 32
        if (cover == null) title()
        else if (stack) {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                title()
                CoverPrint(t, cover, Modifier.size(minOf(width, 188.dp)).align(Alignment.CenterHorizontally).clip(Soft))
            }
        } else Row(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
            CoverPrint(t, cover, Modifier.size(inset).clip(Soft))
            title()
        }
    }
    Action(action, secondary = !primary) { t.restore() }
    if (!t.saving.started && !t.inLibrary) Link(stringResource(R.string.home_preview)) { t.previewAlbum() }
}

internal fun suggestionsEnabled(context: Context) =
    context.getSharedPreferences("finder", Context.MODE_PRIVATE).getBoolean("suggest", true)

internal fun setSuggestionsEnabled(context: Context, enabled: Boolean) {
    context.getSharedPreferences("finder", Context.MODE_PRIVATE).edit { putBoolean("suggest", enabled) }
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
        val range = photoDates(t.album.moments.map { it.pick.photo })
        val revisit = range != null && period.from <= range.endInclusive && period.through >= range.start
        val dates = dateRange(period.from, period.through)
        if (!revisit) Label(stringResource(R.string.find_suggestion))
        Text(if (revisit) stringResource(R.string.home_revisit, dates) else dates,
            Modifier.semantics { heading() }, fontWeight = Bold)
        BodyCopy(stringResource(R.string.home_suggest_detail, photoCount(period.count), pluralStringResource(R.plurals.find_active, period.days, period.days)))
        Action(stringResource(R.string.find_review_dates)) {
            t.from = period.from
            t.through = period.through
            t.go(Step.DATES)
        }
        Command(stringResource(R.string.find_dismiss)) {
            prefs.edit { putString("dismissed", id) }
            hidden = true
        }
        Command(stringResource(R.string.find_disable)) {
            setSuggestionsEnabled(context, false)
            hidden = true
        }
    }
}

@Composable internal fun Key(t: Trip) {
    // Keep pasted credentials out of saved instance state, including during rotation.
    var input by remember { mutableStateOf("") }
    var selected by rememberSaveable { mutableStateOf(t.provider) }
    Title(stringResource(R.string.home_ai), size = 36)
    Note("On this phone · Default", "Photos are picked locally. Adding a key gives you a separate review button. You decide each time whether to send previews.")
    if (t.hasKey) {
        BodyCopy("${t.provider.title} is available for this session.")
        Command("Remove API key") { t.forget() }
    }
    Text("Choose a provider", Modifier.semantics { heading() }, fontWeight = Bold)
    Column(Modifier.selectableGroup()) {
        Provider.entries.forEach { option ->
            Row(Modifier.fillMaxWidth().focusRing(Soft).selectable(
                selected == option, role = androidx.compose.ui.semantics.Role.RadioButton
            ) {
                if (selected != option) {
                    selected = option
                    input = ""
                    t.error = ""
                }
            }.heightIn(min = 48.dp).padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                RadioButton(selected == option, null)
                Spacer(Modifier.width(12.dp))
                Column {
                    Text(option.title, fontWeight = Bold)
                    BodyCopy(option.company, true)
                }
            }
        }
    }
    Text("${selected.company} API key", fontWeight = Bold)
    OutlinedTextField(input, { input = it.take(513); t.error = "" }, Modifier.fillMaxWidth()
        .semantics { contentDescription = "${selected.company} API key" },
        visualTransformation = PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done, autoCorrectEnabled = false),
        singleLine = true, shape = Soft)
    BodyCopy("Your ${selected.company} account pays for reviews. The key stays in memory until you remove it or Android closes the app. Saving a key replaces any previous one.", true)
    Action(if (t.hasKey) "Replace active key" else "Use this key", input.isNotBlank()) { t.acceptKey(input, selected) }
    Link("Cancel") { t.back() }
}

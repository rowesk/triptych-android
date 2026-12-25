package info.rowesk.triptych

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable private fun PhotoGrid(
    photos: List<Photo>, modifier: Modifier, leftOut: Set<String>, choices: List<Photo>? = null,
    scroll: LazyGridState = rememberLazyGridState(), restore: String? = null,
    header: @Composable () -> Unit, choose: (Photo) -> Unit
) {
    val keyboard = LocalInputModeManager.current.inputMode == InputMode.Keyboard
    var returnTo by remember(restore) { mutableStateOf(restore.takeIf { keyboard }) }
    val minimum = if (leftOut.isEmpty()) 115.dp else 115.dp * windowMetrics().fontScale
    LazyVerticalGrid(PhotoCells(minimum, photos.size), modifier, state = scroll,
        horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item(span = { GridItemSpan(maxLineSpan) }) { Column { header() } }
        itemsIndexed(photos, key = { _, photo -> photo.uri }) { index, photo ->
            val position = choices?.indexOfFirst { it.uri == photo.uri } ?: -1
            val number = position + 1
            val omitted = photo.uri in leftOut
            val result = loadPhoto(photo, if (photos.size <= 2) 1024 else 480)
            val ready = result?.bitmap != null
            val focus = remember { FocusRequester() }
            val action = when {
                choices == null -> "Compare photo"
                position >= 0 -> "Remove pick $number"
                else -> "Choose photo"
            }
            Column(Modifier.fillMaxWidth().focusRequester(focus).focusRing(Soft)
                .clickable(enabled = ready || (result != null && position >= 0), role = Role.Button, onClickLabel = action) { choose(photo) }
                .semantics {
                    if (choices != null) selected = position >= 0
                    contentDescription = "Local photo ${index + 1} of ${photos.size}, ${photo.whenTaken()}" +
                        (if (omitted) ", left out earlier" else "") + (if (position >= 0) ", pick $number" else "")
                }) {
                Box(Modifier.fillMaxWidth().photoFrame(photos.size, .92f).clip(Soft)) {
                    LoadedPicture(result, Modifier.fillMaxSize(), fit = true)
                    if (position >= 0) Badge("$number", Modifier.align(Alignment.TopEnd).padding(6.dp)
                        .clearAndSetSemantics { })
                }
                if (omitted) Text("Left out earlier", Modifier.padding(4.dp).clearAndSetSemantics { },
                    color = Muted, style = MaterialTheme.typography.labelMedium)
            }
            if (returnTo == photo.uri && ready) LaunchedEffect(photo.uri) {
                returnTo = null
                if (keyboard) focus.requestFocus()
            }
        }
    }
}

private enum class ManualFilter { ALL, CHOSEN, LEFT_OUT }

@Composable fun ManualPicker(t: Trip) {
    val choices = t.editor.manualChoices
    var confirm by rememberSaveable { mutableStateOf(false) }
    var filter by rememberSaveable { mutableStateOf(ManualFilter.ALL) }
    val available = remember(t.imports.eligible, t.previews) {
        (t.imports.eligible + t.previews.map { it.photo }).distinctBy { it.uri }
    }
    val excluded = remember(available, t.excluded) { available.filter { it.uri in t.excluded } }
    val photos = when (filter) {
        ManualFilter.ALL -> available
        ManualFilter.CHOSEN -> choices
        ManualFilter.LEFT_OUT -> excluded
    }
    val all = rememberLazyGridState()
    val count = choices.size
    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        key(filter) {
            PhotoGrid(photos, Modifier.weight(1f), t.excluded, choices,
                scroll = if (filter == ManualFilter.ALL) all else rememberLazyGridState(), header = {
                    Title("Choose ", "your picks", 34)
                    BodyCopy("Tap photos in story order. Tap again to remove. Choose up to $MAX_PICKS.", true)
                    Command("Clear selection", enabled = choices.isNotEmpty()) {
                        t.editor.manualChoices = emptyList()
                        t.error = ""
                    }
                    if (excluded.isNotEmpty()) Link(if (filter == ManualFilter.LEFT_OUT) "Show all photos"
                        else "Left out earlier · ${excluded.size}") {
                        filter = if (filter == ManualFilter.LEFT_OUT) ManualFilter.ALL else ManualFilter.LEFT_OUT
                    }
                    if (filter == ManualFilter.CHOSEN && choices.isEmpty()) BodyCopy("No photos chosen yet.")
                }) { photo ->
                val next = t.editor.manualChoices.toggleManualPick(photo)
                if (next == null) t.error = "Remove a pick before adding another."
                else {
                    t.editor.manualChoices = next
                    t.error = ""
                }
            }
        }
        PickerFooter(filter == ManualFilter.CHOSEN, count, {
            filter = if (filter == ManualFilter.CHOSEN) ManualFilter.ALL else ManualFilter.CHOSEN
            t.error = ""
        }) { if (t.needsReplace) confirm = true else t.finishManual() }
    }
    if (confirm) AlertDialog(
        onDismissRequest = { confirm = false },
        title = { Text("Replace ${t.draftTitle}?") },
        text = { Text("This replaces your unfinished work. Albums saved in Triptych and Gallery stay in place.") },
        confirmButton = { Link("Replace selection") { confirm = false; t.finishManual() } },
        dismissButton = { Link("Cancel") { confirm = false } }
    )
}

@Composable private fun PickerFooter(chosen: Boolean, count: Int, toggle: () -> Unit, finish: () -> Unit) {
    val label = if (chosen) "Show all" else "Show chosen"
    val keep = "Keep " + pluralStringResource(R.plurals.editor_picks, count, count)
    BoxWithConstraints(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
        if (maxWidth < 300.dp * windowMetrics().fontScale) {
            Column {
                Command(label, enabled = chosen || count > 0, onClick = toggle)
                Action(keep, count in 1..MAX_PICKS, onClick = finish)
            }
        } else Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            Command(label, enabled = chosen || count > 0, onClick = toggle)
            Box(Modifier.weight(1f)) { Action(keep, count in 1..MAX_PICKS, onClick = finish) }
        }
    }
}

@Composable internal fun LocalPicker(t: Trip) {
    val state = t.editor
    val replace = t.page == Step.PHOTO
    val candidate = state.candidate
    val launcher = rememberLauncherForActivityResult(PickVisualMedia()) { uri ->
        if (uri != null && state.browsing) t.work("Opening photo") {
            state.candidate = withContext(Dispatchers.IO) { t.resolver.picked(uri) }
        }
    }
    if (candidate != null) {
        LocalComparison(t, candidate, replace)
        return
    }
    val scroll = rememberLazyGridState(state.pickerIndex, state.pickerOffset)
    DisposableEffect(scroll) {
        onDispose {
            if (state.browsing) {
                state.pickerIndex = scroll.firstVisibleItemIndex
                state.pickerOffset = scroll.firstVisibleItemScrollOffset
            }
        }
    }
    val available = remember(t.album, state.pool, state.digests) {
        val ids = t.album.pickIds()
        val digests = ids.mapNotNullTo(hashSetOf()) { state.digests[it] }
        (state.pool + t.album.moments.flatMap { moment -> moment.frames.map { it.photo } })
            .distinctBy { it.uri }.filterNot { it.uri in ids || state.digests[it.uri] in digests }
    }
    PhotoGrid(available, Modifier.fillMaxSize().padding(horizontal = 16.dp), state.leftOut,
        scroll = scroll, restore = state.pickerFocus, header = {
            Title(if (replace) "Replace " else "Add ", "a photo", 34)
            BodyCopy(if (available.isEmpty()) "Choose a photo from your device."
                else "Tap a photo to preview it. You can choose photos outside the review.", true)
            Link("Choose from library") {
                state.pickerFocus = null
                runCatching { launcher.launch(PickVisualMediaRequest(PickVisualMedia.ImageOnly)) }
                    .onFailure { t.error = "Could not open the photo picker." }
            }
        }) { photo ->
        state.pickerFocus = photo.uri
        state.candidate = photo
    }
}

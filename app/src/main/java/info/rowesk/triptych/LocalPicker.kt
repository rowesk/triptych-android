package info.rowesk.triptych

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable private fun PhotoGrid(
    photos: List<Photo>, modifier: Modifier, choices: List<Photo> = emptyList(),
    scroll: LazyGridState = rememberLazyGridState(),
    header: @Composable () -> Unit, choose: (Photo) -> Unit
) {
    LazyVerticalGrid(PhotoCells(115.dp, photos.size), modifier, state = scroll,
        horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        item(span = { GridItemSpan(maxLineSpan) }) { Column { header() } }
        itemsIndexed(photos, key = { _, photo -> photo.uri }) { index, photo ->
            val position = choices.indexOfFirst { it.uri == photo.uri }
            Box(Modifier.fillMaxWidth().photoFrame(photos.size, .9f).clip(Soft).clickable { choose(photo) }
                .semantics {
                    selected = position >= 0
                    contentDescription = "Local photo ${index + 1}, ${photo.whenTaken()}"
                }) {
                Picture(photo, Modifier.fillMaxSize(), if (photos.size <= 2) 1200 else 480, fit = true)
                if (position >= 0) Badge("${position + 1}", Modifier.align(Alignment.TopEnd).padding(6.dp))
            }
        }
    }
}

@Composable fun ManualPicker(t: Trip) {
    val choices = t.editor.manualChoices
    var confirm by remember { mutableStateOf(false) }
    val available = remember(t.imports.eligible, t.previews) {
        (t.imports.eligible + t.previews.map { it.photo }).distinctBy { it.uri }
    }
    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        PhotoGrid(available, Modifier.weight(1f), choices, header = {
            Label("02  /  Make it yours")
            Title("Choose ", "your picks", 35)
            BodyCopy("Tap to add or remove up to $MAX_PICKS photos. The numbers show your story order.", true)
            if (t.excluded.isNotEmpty()) BodyCopy("This list includes photos you excluded from review.", true)
            if (choices.isNotEmpty()) Link("Clear selection") {
                t.editor.manualChoices = emptyList()
                t.error = ""
            }
        }) { photo ->
            t.error = ""
            when {
                choices.any { it.uri == photo.uri } ->
                    t.editor.manualChoices = choices.filterNot { it.uri == photo.uri }
                choices.size == MAX_PICKS -> t.error = "Remove a pick before adding another."
                else -> t.editor.manualChoices = choices + photo
            }
        }
        val count = choices.size
        Box(Modifier.padding(vertical = 8.dp)) {
            Action("Keep " + pluralStringResource(R.plurals.editor_picks, count, count), count in 1..MAX_PICKS) {
                if (t.hasDraft) confirm = true else t.finishManual()
            }
        }
    }
    if (confirm) AlertDialog(
        onDismissRequest = { confirm = false },
        title = { Text("Replace ${t.draftTitle}?") },
        text = { Text("Triptych keeps one editable selection. Saved albums stay in Gallery.") },
        confirmButton = { Link("Replace selection") { confirm = false; t.finishManual() } },
        dismissButton = { Link("Cancel") { confirm = false } }
    )
}

@Composable internal fun LocalPicker(t: Trip) {
    val state = t.editor
    val replace = t.page == Step.PHOTO
    val candidate = state.candidate
    val scroll = rememberLazyGridState()
    val launcher = rememberLauncherForActivityResult(PickVisualMedia()) { uri ->
        if (uri != null && state.browsing) t.work("Opening photo") {
            state.candidate = withContext(Dispatchers.IO) { t.resolver.picked(uri) }
        }
    }
    val available = remember(t.album, state.pool) {
        (state.pool + t.album.moments.flatMap { moment -> moment.frames.map { it.photo } })
            .distinctBy { it.uri }.filterNot { t.album.containsPick(it, state.digests) }
    }
    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        if (candidate == null) {
            PhotoGrid(available, Modifier.weight(1f), scroll = scroll, header = {
                Title(if (replace) "Replace " else "Add ", "a photo", 34)
                BodyCopy(if (available.isEmpty()) "Choose a photo from your device."
                    else "This list includes local photos outside the review. Tap to preview.", true)
                Link("Choose from library") {
                    runCatching { launcher.launch(PickVisualMediaRequest(PickVisualMedia.ImageOnly)) }
                        .onFailure { t.error = "Could not open the photo picker." }
                }
            }) { state.candidate = it }
        } else {
            var availableNow by remember(candidate) { mutableStateOf<Boolean?>(null) }
            var zoom by remember { mutableStateOf(false) }
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (replace) {
                    val current = t.album.moments[t.slot].pick.photo
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Picture(current, Modifier.size(76.dp).clip(Soft), fit = true)
                        BodyCopy("Current pick · ${current.whenTaken()}", true)
                    }
                }
                BodyCopy("New photo · ${candidate.whenTaken()}")
                Picture(candidate, Modifier.fillMaxWidth().aspectRatio(1.1f).clip(Soft)
                    .clickable { zoom = true }, 1400, true, "Enlarge new photo",
                    onAvailability = { availableNow = it })
                if (availableNow == false) BodyCopy("Choose another photo or restore access.")
                Link("Choose another photo") { state.candidate = null; t.error = "" }
            }
            Box(Modifier.padding(vertical = 8.dp)) {
                Action(if (replace) "Replace photo" else "Add this photo", availableNow == true) { t.useCandidate() }
            }
            if (zoom) Enlarged(candidate) { zoom = false }
        }
    }
}

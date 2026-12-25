package info.rowesk.triptych

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.*
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties

// A cover is a reference to a committed pick. It never occupies another slot.
internal fun Trip.coverIndex(): Int? {
    val uri = coverUri ?: return null
    return album.order.indexOfFirst { album.moments[it].pick.photo.uri == uri }
        .takeIf { it >= 0 && (!saving.started || it in copies) }
}

internal fun Trip.coverPhoto(): Photo? {
    val index = coverIndex()
    if (saving.started) return copies[index ?: copies.keys.minOrNull()]?.let { Photo(it, 0) }
    return album.order.getOrNull(index ?: 0)?.let { album.moments[it].pick.photo }
}

internal fun Trip.previewAlbum() {
    if (progress.isEmpty() && coverPhoto() != null) viewingAlbum = true
}

internal fun Trip.makeCover(photo: Photo, focus: Float? = null) {
    val position = album.moments.indexOfFirst { it.pick.photo.uri == photo.uri }
    if (position < 0 || saving.started) return
    edit(album, position, if (coverUri == photo.uri) "Cover updated." else "Cover chosen.",
        cover = photo.uri, crop = focus)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable internal fun CoverAction(t: Trip, photo: Photo) {
    if (t.coverUri != photo.uri) {
        Command("Make cover") { t.makeCover(photo) }
        return
    }
    var open by rememberSaveable(photo.uri) { mutableStateOf(false) }
    Command("Adjust cover") { open = true }
    if (!open) return
    var focus by rememberSaveable(photo.uri) { mutableStateOf(t.coverFocus) }
    AlertDialog(onDismissRequest = { open = false }, title = { Text("Album cover") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                PrintImage(photo, focus, "Cover preview",
                    Modifier.align(Alignment.CenterHorizontally).size(196.dp).clip(Soft))
                BodyCopy("Only the cover print changes. The album keeps the full photo.", true)
                Command(if (focus == null) "Crop to square" else "Use full photo") {
                    focus = if (focus == null) .5f else null
                }
                focus?.let { value ->
                    Text("Crop position", fontFamily = Body)
                    Slider(value, { focus = it }, Modifier.semantics { contentDescription = "Crop position" },
                        track = { SliderDefaults.Track(it, drawStopIndicator = null) })
                }
            }
        }, confirmButton = { Link("Apply") { open = false; t.makeCover(photo, focus) } },
        dismissButton = { Link("Cancel") { open = false } })
}

@Composable internal fun CoverPrint(t: Trip, photo: Photo, modifier: Modifier) {
    PrintImage(photo, t.coverFocus.takeIf { t.coverIndex() != null },
        stringResource(R.string.find_cover, t.draftTitle), modifier)
}

@Composable internal fun PrintImage(photo: Photo, focus: Float?, alt: String, modifier: Modifier) {
    val result = loadPhoto(photo, 720)
    val bitmap = result?.bitmap
    val offset = (focus ?: .5f) * 2f - 1f
    Box(modifier.background(Stone), contentAlignment = Alignment.Center) {
        if (bitmap != null) Image(bitmap.asImageBitmap(), alt, Modifier.fillMaxSize(),
            alignment = BiasAbsoluteAlignment(offset, offset),
            contentScale = if (focus == null) ContentScale.Fit else ContentScale.Crop)
        else if (result != null) Text("!", Modifier.clearAndSetSemantics {
            contentDescription = "Cover unavailable"
        })
    }
}

@Composable internal fun AlbumPreview(t: Trip) {
    val close = { t.viewingAlbum = false }
    val photos = remember(t.album, t.copies, t.saving.started) {
        if (t.saving.started) t.savedPhotos else t.album.order.map { t.album.moments[it].pick.photo }
    }
    val title = t.folder.ifBlank {
        if (t.page == Step.GALLERY) t.saving.previewedFolder.ifBlank { t.name.trim() } else t.name.trim()
    }.ifBlank { "My trip" }
    var zoom by rememberSaveable { mutableIntStateOf(-1) }
    Dialog(onDismissRequest = close, properties = DialogProperties(usePlatformDefaultWidth = false,
        decorFitsSystemWindows = false)) {
        Column(Modifier.fillMaxSize().background(Paper).safeDrawingPadding(),
            horizontalAlignment = Alignment.CenterHorizontally) {
            Row(Modifier.widthIn(max = 760.dp).fillMaxWidth().padding(horizontal = 12.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                Link("Close") { close() }
                if (windowMetrics().fontScale < 1.4f) Wordmark()
            }
            HorizontalDivider(color = Stone)
            LazyColumn(Modifier.widthIn(max = 760.dp).fillMaxSize(),
                contentPadding = PaddingValues(horizontal = 20.dp, vertical = 20.dp),
                horizontalAlignment = Alignment.CenterHorizontally) {
                item {
                    if (t.coverIndex() != null) t.coverPhoto()?.let {
                        CoverPrint(t, it, Modifier.padding(bottom = 12.dp).size(96.dp).clip(Soft))
                    }
                    Text(title, Modifier.semantics { heading() }, fontFamily = Display, fontStyle = FontStyle.Italic,
                        fontSize = 42.sp, lineHeight = 46.sp, color = Ink, textAlign = TextAlign.Center)
                    Text(pluralStringResource(R.plurals.share_photo_count, photos.size, photos.size),
                        Modifier.padding(top = 6.dp, bottom = 22.dp), color = Muted, fontFamily = Body)
                }
                itemsIndexed(photos, key = { _, photo -> photo.uri }) { index, photo ->
                    val result = loadPhoto(photo, 1600)
                    val image = result?.bitmap
                    val label = "Photo ${index + 1} of ${photos.size}"
                    val frame = Modifier.fillMaxWidth().heightIn(max = (windowMetrics().height * .72f).dp)
                    if (image != null) {
                        Image(image.asImageBitmap(), label, frame.focusRing()
                            .clickable(role = Role.Button, onClickLabel = "Enlarge") { zoom = index },
                            contentScale = ContentScale.Fit)
                    } else {
                        Box(frame.aspectRatio(1.3f).background(Stone), contentAlignment = Alignment.Center) {
                            if (result != null) BodyCopy("$label is unavailable")
                        }
                    }
                    Text("${(index + 1).toString().padStart(2, '0')}  /  ${photos.size}",
                        Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 26.dp),
                        fontFamily = Body, fontSize = 14.sp, color = Muted)
                }
                item { BodyCopy("Made with Triptych", true) }
            }
        }
        photos.getOrNull(zoom)?.let { Enlarged(it) { zoom = -1 } }
    }
}

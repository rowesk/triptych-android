package info.rowesk.triptych

import androidx.compose.foundation.*
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.*
import androidx.compose.ui.window.*
import kotlinx.coroutines.*
import kotlin.math.roundToInt

internal enum class AlbumTool { SIZE, ADJUST, GEMS, CHANGES }
private enum class Panel(val title: String) {
    ADJUST("Adjust album"), STYLE("Choose a style"), TUNE("Fine-tune"), GEMS("Worth another look"),
    CHANGES("Album changes")
}

@Composable internal fun AlbumTools(t: Trip, edit: Refinement, tool: AlbumTool, close: () -> Unit) {
    if (tool == AlbumTool.SIZE) {
        SizeDialog(edit.target, edit.minimum, edit.maximum, null, close) { t.resizeEdit(it) }
        return
    }
    var panel by rememberSaveable(tool) { mutableStateOf(when (tool) {
        AlbumTool.CHANGES -> Panel.CHANGES
        AlbumTool.GEMS -> Panel.GEMS
        else -> Panel.ADJUST
    }) }
    var enlarged by remember { mutableStateOf<Photo?>(null) }
    var replacing by remember { mutableStateOf<Photo?>(null) }
    val back = {
        when {
            replacing != null -> replacing = null
            panel != Panel.ADJUST && tool == AlbumTool.ADJUST -> panel = Panel.ADJUST
            else -> close()
        }
    }
    // Keep one opaque window for the whole comparison. No travel between
    // panels, and no partially transparent rows over the album underneath.
    Dialog(onDismissRequest = back, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        val window = (LocalView.current.parent as? DialogWindowProvider)?.window
        SideEffect { if (window?.attributes?.windowAnimations != 0) window?.setWindowAnimations(0) }
        Surface(Modifier.widthIn(max = 640.dp).fillMaxSize(), color = Paper) {
            Column(Modifier.safeDrawingPadding().padding(horizontal = 16.dp)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(if (replacing == null) panel.title else "Replace a photo",
                        Modifier.weight(1f).semantics { heading() }, fontWeight = Bold, fontSize = 20.sp,
                        lineHeight = 24.sp)
                    Link(if (replacing != null || tool == AlbumTool.ADJUST && panel != Panel.ADJUST) "Back" else "Close", back)
                }
                val enlarge = { photo: Photo -> enlarged = photo }
                when (panel) {
                    Panel.ADJUST -> AdjustPanel(t, edit, close, { panel = it }, enlarge)
                    Panel.STYLE -> StyleSheet(edit) {
                        close()
                        t.directEdit(edit.direction.copy(style = it))
                    }
                    Panel.TUNE -> TunePanel(t, edit, close)
                    Panel.GEMS -> GemChooser(edit, enlarge, replacing, { replacing = it }) { photo, old ->
                        close()
                        t.addGem(photo, old)
                    }
                    Panel.CHANGES -> ChangeList(t, edit, close, enlarge)
                }
            }
        }
    }
    enlarged?.let { Enlarged(it) { enlarged = null } }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable private fun AdjustPanel(t: Trip, edit: Refinement, close: () -> Unit,
                                    open: (Panel) -> Unit, enlarge: (Photo) -> Unit) {
    val target = edit.target
    val low = edit.minimum
    val high = edit.maximum
    val pins = edit.pins
    val picks = edit.preview.visiblePhotos()
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(bottom = 16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Album size", Modifier.weight(1f), fontWeight = Bold)
            Command(photoCount(target), enabled = low < high) { edit.requestedTool = AlbumTool.SIZE }
        }
        if (low < high) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton({ close(); t.resizeEdit(target - 1) }, enabled = target > low,
                    contentPadding = PaddingValues(horizontal = 4.dp)) { Text("Fewer") }
                val interactions = remember { MutableInteractionSource() }
                val colors = SliderDefaults.colors(activeTickColor = Color.Transparent, inactiveTickColor = Color.Transparent)
                Slider(target.toFloat(), { t.resizeEdit(it.roundToInt()) },
                    Modifier.weight(1f).padding(horizontal = 6.dp).semantics {
                        contentDescription = "Album size"
                        stateDescription = "$target of $high photos"
                    }, valueRange = low.toFloat()..high.toFloat(), steps = high - low - 1,
                    onValueChangeFinished = close, interactionSource = interactions,
                    thumb = { SliderDefaults.Thumb(interactions, colors = colors) },
                    track = { SliderDefaults.Track(it, colors = colors, drawStopIndicator = null) })
                TextButton({ close(); t.resizeEdit(target + 1) }, enabled = target < high,
                    contentPadding = PaddingValues(horizontal = 4.dp)) { Text("More") }
            }
        }
        if (pins.isNotEmpty()) BodyCopy("${pins.size} pinned · Always included", true)
        if (high > pins.size && high > 1) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Command("Style · ${edit.direction.style.title}", enabled = !edit.busy) { open(Panel.STYLE) }
                Command("Fine-tune", enabled = !edit.busy) { open(Panel.TUNE) }
            }
            if (edit.direction.emphasis != Emphasis.BALANCED) BodyCopy(edit.direction.emphasis.title, true)
        }
        if (edit.busy) {
            if (reducedMotion()) BodyCopy("Checking photos", true)
            else LinearProgressIndicator(Modifier.fillMaxWidth())
        }
        if (edit.gems.isNotEmpty() && pins.size < MAX_PICKS) {
            Command("${edit.gems.size} more worth a look") { open(Panel.GEMS) }
        }
        if (picks.size >= 2) {
            HorizontalDivider()
            BodyCopy(if (edit.preview.byDate) "Pinned photos stay in the album. Dates set their positions."
                else "Pin the first or last photo to hold its place while you adjust this preview.", true)
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                for (first in listOf(true, false)) {
                    val photo = if (first) picks.first() else picks.last()
                    val label = if (first) "first" else "last"
                    Column(Modifier.weight(1f)) {
                        val ready = inspectPhoto(photo, "Enlarge $label photo", enlarge)
                        if (photo.uri in pins) BodyCopy(if (first) "First · Pinned" else "Last · Pinned", true)
                        else Command("Pin $label", enabled = ready && !edit.busy) { close(); t.pinEnd(first) }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable private fun TunePanel(t: Trip, edit: Refinement, close: () -> Unit) {
    val count = edit.preview.moments.size
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(bottom = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        BodyCopy("What would you like to see? Pinned photos stay in every version.", true)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Emphasis.entries.forEach { emphasis ->
                Choice(emphasis.title, edit.direction.emphasis == emphasis) {
                    close()
                    t.directEdit(edit.direction.copy(emphasis = emphasis))
                }
            }
        }
        if (count > edit.pins.size && edit.pool.size > count) {
            Action("Try a different selection", secondary = true) {
                close()
                t.refreshEdit()
            }
        }
    }
}

private data class Sample(val photo: Photo?, val change: String, val previous: Photo? = null)

@Composable private fun StyleSheet(edit: Refinement, choose: (AlbumStyle) -> Unit) {
    val direction = edit.direction
    val pool = edit.pool
    val features = edit.features
    val pins = edit.pins
    val target = edit.target
    val current = edit.preview
    val first = edit.lockedFirst
    val last = edit.lockedLast
    // Use the actual incoming photo when the selection changes. A new crop
    // of the same photo would make a preference-only change look like a swap.
    val samples by produceState(emptyMap<AlbumStyle, Sample>(), edit, direction, target, pins) {
        for (style in AlbumStyle.entries) {
            val sample = withContext(Dispatchers.Default) {
                val picks = if (style == direction.style) current else try {
                    curatedAlbum(pool, pins, target, features, direction.copy(style = style))
                        .copy(byDate = current.byDate).protectEnds(first, last)
                } catch (_: ReviewError) { return@withContext Sample(null, "No picks for this style") }
                val changes = albumChanges(current, picks)
                val firstChange = changes.firstOrNull()
                val example = firstChange?.after ?: picks.visiblePhotos().firstOrNull()
                val previous = firstChange?.takeIf { !it.moved && it.after != null }?.before
                Sample(example, if (style == direction.style) "Current style"
                    else changeSummary(current, picks, emptySet()), previous)
            }
            value = value + (style to sample)
        }
    }
    LazyColumn(Modifier.fillMaxWidth(), contentPadding = PaddingValues(bottom = 20.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)) {
        items(AlbumStyle.entries, key = { it.name }) { style ->
            val active = style == direction.style
            val sample = samples[style]
            val thumbnail = sample?.photo?.let { loadPhoto(it, 320) }
            val previous = sample?.previous?.let { loadPhoto(it, 320) }
            val ready = thumbnail?.bitmap != null && (sample?.previous == null || previous?.bitmap != null)
            val compact = windowMetrics().let { it.width < 375 || it.fontScale >= 1.25f }
            val pictures: @Composable () -> Unit = {
                Row(Modifier.width(if (compact) 200.dp else 136.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    val frame = Modifier.fillMaxWidth().height(if (compact) 84.dp else 72.dp).clip(RoundedCornerShape(8.dp))
                    if (sample?.previous != null) Column(Modifier.weight(1f)) {
                        LoadedPicture(previous, frame, fit = true)
                        BodyCopy("Before", true)
                    }
                    Column(Modifier.weight(1f)) {
                        if (sample != null && sample.photo == null) Spacer(frame)
                        else LoadedPicture(thumbnail, frame, fit = true)
                        if (sample?.previous != null) BodyCopy("After", true)
                        else Spacer(Modifier.height(20.dp))
                    }
                }
            }
            Row(Modifier.fillMaxWidth().clip(Soft).background(if (active) Sky else Paper)
                .focusRing(Soft).selectable(active, enabled = ready,
                    role = Role.RadioButton) { choose(style) }.padding(10.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                if (!compact) pictures()
                Column(Modifier.weight(1f)) {
                    Text(style.title, fontWeight = Bold, color = if (active) Blue else Ink)
                    BodyCopy(style.description, true)
                    Text(sample?.change ?: "Checking photos", color = Blue, style = MaterialTheme.typography.labelMedium)
                    if (compact) pictures()
                }
                RadioButton(active, null, enabled = ready)
            }
        }
    }
}

@Composable private fun inspectPhoto(
    photo: Photo, label: String, enlarge: (Photo) -> Unit, image: PhotoLoad? = loadPhoto(photo, 640)
): Boolean {
    val shape = RoundedCornerShape(12.dp)
    LoadedPicture(image, Modifier.fillMaxWidth().aspectRatio(1.15f).clip(shape).focusRing(shape)
        .clickable(enabled = image?.bitmap != null, role = Role.Button) { enlarge(photo) }.semantics {
            contentDescription = label
        }, fit = true)
    return image?.bitmap != null
}

@Composable private fun GemChooser(edit: Refinement, enlarge: (Photo) -> Unit, replacing: Photo?,
                                   replace: (Photo) -> Unit, add: (Photo, Photo?) -> Unit) {
    val photos = edit.preview.visiblePhotos()
    val state = rememberLazyGridState()
    val replacementState = rememberLazyGridState()
    val scale = windowMetrics().fontScale
    LazyVerticalGrid(PhotoCells(156.dp * scale, if (replacing == null) edit.gems.size else photos.size),
        state = if (replacing == null) state else replacementState, contentPadding = PaddingValues(bottom = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        if (replacing == null) {
            item(span = { GridItemSpan(maxLineSpan) }) {
                BodyCopy("Pins keep photos in future selections. Choose Keep to save this preview.", true)
            }
            itemsIndexed(edit.gems, key = { _, frame -> frame.photo.uri }) { index, frame ->
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    val ready = inspectPhoto(frame.photo, "Enlarge suggestion ${index + 1}", enlarge)
                    BodyCopy(frame.photo.whenTaken(), true)
                    if (photos.size < MAX_PICKS) Action("Add and pin", ready && !edit.busy, secondary = true) {
                        add(frame.photo, null)
                    }
                    if (photos.size > edit.pins.size) Command("Replace instead", enabled = ready && !edit.busy) {
                        replace(frame.photo)
                    }
                }
            }
        } else {
            item(span = { GridItemSpan(maxLineSpan) }) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Box(Modifier.width(88.dp)) { inspectPhoto(replacing, "Enlarge new photo", enlarge) }
                    BodyCopy("Choose which photo to replace. The new one stays pinned. Keep ${photoCount(photos.size)}.", true)
                }
            }
            itemsIndexed(photos, key = { _, photo -> photo.uri }) { i, photo ->
                Column {
                    val ready = inspectPhoto(photo, "Enlarge photo ${i + 1}", enlarge)
                    if (photo.uri in edit.pins) BodyCopy("${i + 1} · Pinned", true)
                    else Command("Replace ${i + 1}", enabled = ready && !edit.busy) { add(replacing, photo) }
                }
            }
        }
    }
}

@Composable private fun ChangeList(t: Trip, edit: Refinement, close: () -> Unit, enlarge: (Photo) -> Unit) {
    val changes = remember(t.album, edit.preview) { albumChanges(t.album, edit.preview) }
    LazyColumn(contentPadding = PaddingValues(bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (edit.pins.isNotEmpty()) item {
            BodyCopy("${edit.pins.size} pinned · Pinned photos stay in this preview.", true)
        }
        items(changes) { change ->
            val old = change.before
            val new = change.after
            if (change.moved) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Box(Modifier.width(100.dp)) { inspectPhoto(requireNotNull(old), "Enlarge moved photo", enlarge) }
                    val pinned = if (old?.uri in edit.pins) " · Pinned" else ""
                    Text("Moved from ${requireNotNull(change.positionBefore) + 1} to ${requireNotNull(change.positionAfter) + 1}$pinned")
                }
            } else {
                val oldImage = old?.let { loadPhoto(it, 640) }
                val newImage = new?.let { loadPhoto(it, 640) }
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    if (old != null) Column(Modifier.weight(1f)) {
                        val prefix = if (new == null) "Removed" else "Before"
                        val label = "$prefix · ${requireNotNull(change.positionBefore) + 1}"
                        Text(label, fontWeight = Bold)
                        inspectPhoto(old, "Enlarge $label", enlarge, oldImage)
                        BodyCopy(old.caption(), true)
                    }
                    if (new != null) Column(Modifier.weight(1f)) {
                        val prefix = if (old == null) "Added" else "After"
                        val label = "$prefix · ${requireNotNull(change.positionAfter) + 1}"
                        Text(label, fontWeight = Bold)
                        inspectPhoto(new, "Enlarge $label", enlarge, newImage)
                        BodyCopy(new.caption(), true)
                        if (new.uri in edit.pins) Text("Pinned", color = Blue)
                        if (edit.direction.emphasis == Emphasis.PEOPLE &&
                            edit.features[new.uri]?.faces?.isNotEmpty() == true) BodyCopy("Face detected", true)
                    }
                }
                if (old != null) {
                    val swap = new?.takeUnless { it.uri in edit.pins }
                    if (swap != null || edit.preview.moments.size < MAX_PICKS) {
                        val ready = oldImage?.bitmap != null && (swap == null || newImage?.bitmap != null)
                        Command(if (swap != null) "Keep previous photo" else "Add back", enabled = ready && !edit.busy) {
                            close()
                            t.restorePick(old, swap)
                        }
                    } else BodyCopy("The album is full. This new photo is pinned.", true)
                }
            }
            HorizontalDivider()
        }
    }
}

package info.rowesk.triptych

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.*
import kotlinx.coroutines.*
import kotlin.math.roundToInt

private enum class Tool { SIZE, STYLE, TUNE, GEMS }

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable internal fun AlbumTools(t: Trip, edit: Refinement, original: Boolean) {
    var tool by remember(edit) { mutableStateOf<Tool?>(null) }
    var enlarged by remember { mutableStateOf<Photo?>(null) }
    val target = if (original) t.album.moments.size else edit.target
    val direction = if (original) edit.applied else edit.direction
    val pins = if (original) t.editor.pins else edit.pins
    val low = pins.size.coerceAtLeast(1)
    val high = edit.maximum
    val count = edit.preview.moments.size
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text("Album size", Modifier.weight(1f), fontWeight = Bold)
        TextButton({ tool = Tool.SIZE }, enabled = !original && high > low) {
            Text(photoCount(target), fontWeight = Bold, fontSize = 18.sp)
        }
    }
    if (low < high) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            TextButton({ t.resizeEdit(target - 1) }, enabled = !original && target > low,
                contentPadding = PaddingValues(horizontal = 4.dp)) { Text("Fewer") }
            val interactions = remember { MutableInteractionSource() }
            val colors = SliderDefaults.colors(activeTickColor = Color.Transparent,
                inactiveTickColor = Color.Transparent, disabledActiveTickColor = Color.Transparent,
                disabledInactiveTickColor = Color.Transparent)
            Slider(target.toFloat(), { t.resizeEdit(it.roundToInt()) },
                Modifier.weight(1f).padding(horizontal = 6.dp).semantics {
                    contentDescription = "Album size"
                    stateDescription = "$target of $high photos"
                }, enabled = !original, valueRange = low.toFloat()..high.toFloat(), steps = high - low - 1,
                interactionSource = interactions,
                thumb = { SliderDefaults.Thumb(interactions, colors = colors, enabled = !original) },
                track = { SliderDefaults.Track(it, enabled = !original, colors = colors, drawStopIndicator = null) })
            TextButton({ t.resizeEdit(target + 1) }, enabled = !original && target < high,
                contentPadding = PaddingValues(horizontal = 4.dp)) { Text("More") }
        }
    }
    if (pins.isNotEmpty()) BodyCopy("${pins.size} pinned · Always included", true)
    if (!original && edit.message.isNotBlank()) Text(edit.message, Modifier.semantics { liveRegion = LiveRegionMode.Polite },
        color = Muted, style = MaterialTheme.typography.bodyMedium)
    if (high > pins.size && high > 1) {
        FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilledTonalButton({ tool = Tool.STYLE }, enabled = !original && !edit.busy) {
                Text("Style · ${direction.style.title}", fontSize = 14.sp)
            }
            OutlinedButton({ tool = Tool.TUNE }, enabled = !original && !edit.busy) { Text("Fine-tune", fontSize = 14.sp) }
        }
        if (direction.emphasis != Emphasis.BALANCED) BodyCopy(direction.emphasis.title, true)
    }
    if (edit.editing && edit.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
    val close = { tool = null }
    when (tool) {
        Tool.SIZE -> SizeDialog(target, low, high, null, close) { t.resizeEdit(it) }
        Tool.STYLE, Tool.TUNE -> ModalBottomSheet(onDismissRequest = close, containerColor = Paper,
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
            if (tool == Tool.STYLE) StyleSheet(edit) {
                close()
                t.directEdit(edit.direction.copy(style = it))
            } else Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())
                .padding(start = 20.dp, end = 20.dp, bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Title("Fine-tune ", "my album", 30)
                BodyCopy("What would you like to see? Pinned photos stay in every version.", true)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Emphasis.entries.forEach { emphasis ->
                        FilterChip(edit.direction.emphasis == emphasis, {
                            close()
                            t.directEdit(edit.direction.copy(emphasis = emphasis))
                        }, { Text(emphasis.title) })
                    }
                }
                if (edit.gems.isNotEmpty() && edit.pins.size < MAX_PICKS) {
                    Row(Modifier.fillMaxWidth().clip(Soft).background(Sky).clickable(role = Role.Button) {
                        tool = Tool.GEMS
                    }.padding(12.dp), verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        MiniCover(edit.gems.take(3).map { it.photo })
                        Column {
                            Text("Worth another look", fontWeight = Bold)
                            BodyCopy("${photoCount(edit.gems.size)} outside your album", true)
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
        Tool.GEMS -> GemChooser(edit, close, { enlarged = it }) {
            close()
            t.addGem(it)
        }
        null -> Unit
    }
    enlarged?.let { Enlarged(it) { enlarged = null } }
}

@Composable private fun MiniCover(photos: List<Photo>) {
    Row(Modifier.size(96.dp, 72.dp).clip(RoundedCornerShape(10.dp)).background(Stone),
        horizontalArrangement = Arrangement.spacedBy(2.dp)) {
        photos.firstOrNull()?.let { Picture(it, Modifier.weight(1.6f).fillMaxHeight(), 320) }
        if (photos.size > 1) Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            photos.drop(1).take(2).forEach { Picture(it, Modifier.weight(1f).fillMaxWidth(), 220) }
        }
    }
}

@Composable private fun StyleSheet(edit: Refinement, choose: (AlbumStyle) -> Unit) {
    val direction = edit.direction
    val pool = edit.pool
    val features = edit.features
    val pins = edit.pins
    val target = edit.target
    val current = edit.preview
    val candidates = remember(pool) { pool.associateBy { it.photo.uri } }
    // Only score covers while the sheet is visible. Use the same candidates and
    // direction as the actual edit, with no decoding or second ML pass.
    val covers by produceState(emptyMap<AlbumStyle, List<Photo>>(), edit, direction, target, pins) {
        for (style in AlbumStyle.entries) {
            val photos = withContext(Dispatchers.Default) {
                val picks = if (style == direction.style) current else try {
                    curatedAlbum(pool, pins, target, features, direction.copy(style = style))
                } catch (_: ReviewError) { return@withContext emptyList() }
                styleCover(picks, style, candidates, features, pins)
            }
            value = value + (style to photos)
        }
    }
    LazyColumn(Modifier.fillMaxWidth(), contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)) {
        item { Title("Choose a ", "style", 32) }
        items(AlbumStyle.entries, key = { it.name }) { style ->
            val active = style == direction.style
            Row(Modifier.fillMaxWidth().clip(Soft).background(if (active) Sky else Paper)
                .selectable(active, role = Role.RadioButton) { choose(style) }.padding(10.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                MiniCover(covers[style].orEmpty())
                Column(Modifier.weight(1f)) {
                    Text(style.title, fontWeight = Bold, color = if (active) Blue else Ink)
                    BodyCopy(style.description, true)
                }
                RadioButton(active, null)
            }
        }
    }
}

@Composable private fun GemChooser(edit: Refinement, close: () -> Unit, enlarge: (Photo) -> Unit, add: (Photo) -> Unit) {
    val scale = windowMetrics().fontScale
    AlertDialog(onDismissRequest = close, title = { Text("Worth another look") },
        text = {
            LazyVerticalGrid(PhotoCells(136.dp * scale, edit.gems.size),
                horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (edit.preview.moments.size == MAX_PICKS) item(span = { GridItemSpan(maxLineSpan) }) {
                    BodyCopy("Adding a photo replaces an unpinned pick.", true)
                }
                itemsIndexed(edit.gems, key = { _, frame -> frame.photo.uri }) { index, frame ->
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Picture(frame.photo, Modifier.fillMaxWidth().aspectRatio(1.3f).clip(RoundedCornerShape(12.dp))
                            .clickable { enlarge(frame.photo) }.semantics {
                                contentDescription = "Enlarge suggestion ${index + 1}"
                            }, 640)
                        BodyCopy(frame.reason, true)
                        Action("Add and pin", !edit.busy && edit.pins.size < MAX_PICKS, secondary = true) {
                            add(frame.photo)
                        }
                    }
                }
            }
        },
        confirmButton = { Link("Close", close) })
}

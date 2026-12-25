package info.rowesk.triptych

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.*
import kotlin.math.roundToInt
import kotlin.math.sqrt

@Composable internal fun RefineScreen(t: Trip, edit: Refinement) {
    var enlarged by remember(edit) { mutableStateOf<Photo?>(null) }
    var choosing by remember(edit) { mutableStateOf(false) }
    var gems by remember(edit) { mutableStateOf(false) }
    val scale = windowMetrics().fontScale
    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        BoxWithConstraints(Modifier.fillMaxWidth().weight(1f)) {
            val split = maxWidth >= 620.dp && maxWidth > maxHeight
            val sheetHeight = (maxHeight - 220.dp * scale).coerceIn(192.dp, 560.dp)
            Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                if (split) ContactSheet(edit, Modifier.weight(1f).fillMaxHeight()) { enlarged = it }
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    val count = edit.preview.moments.size
                    Title("Refine ", if (count == 1) "1 photo" else "$count photos", 32)
                    if (!split) ContactSheet(edit, Modifier.fillMaxWidth().height(sheetHeight)) { enlarged = it }
                    SizeControl(edit) { t.resizeEdit(it) }
                    Box(Modifier.fillMaxWidth().height(4.dp)) {
                        if (edit.busy) LinearProgressIndicator(Modifier.fillMaxWidth().semantics {
                            contentDescription = "Updating preview"
                        })
                    }
                    if (edit.message.isNotBlank()) Text(edit.message,
                        Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                        color = Muted, style = MaterialTheme.typography.bodyMedium)
                    Action("${edit.direction.style.title} · ${edit.direction.emphasis.title}",
                        enabled = !edit.busy, secondary = true) { choosing = true }
                    RefineOptions(t, edit) { gems = true }
                }
            }
        }
        Row(Modifier.fillMaxWidth().padding(vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Link("Cancel") { t.cancelRefine() }
            Box(Modifier.weight(1f)) {
                Action("Apply", edit.dirty && !edit.busy) { t.applyRefine() }
            }
        }
    }
    if (choosing) DirectionChooser(edit.direction, { choosing = false }) {
        choosing = false
        if (it != edit.direction) t.directEdit(it)
    }
    if (gems) GemChooser(edit, { gems = false }, { enlarged = it }) {
        gems = false
        t.addGem(it)
    }
    enlarged?.let { Enlarged(it) { enlarged = null } }
}

@Composable private fun ContactSheet(edit: Refinement, modifier: Modifier, enlarge: (Photo) -> Unit) {
    val album = edit.preview
    val order = album.order
    BoxWithConstraints(modifier.clip(Soft).background(Stone)) {
        val height = maxHeight
        // Fill short sheets with whole rows. Longer edits scroll at a legible thumbnail size.
        val fit = ((maxWidth + 3.dp) / 79.dp).toInt().coerceAtLeast(1)
        val ideal = sqrt(order.size * (maxWidth / height.coerceAtLeast(1.dp))).roundToInt()
        val cells = ideal.coerceIn(1, minOf(fit, order.size.coerceAtLeast(1)))
        val rows = ((order.size + cells - 1) / cells).coerceAtLeast(1)
        val tileHeight = ((height - 3.dp * (rows - 1)) / rows).coerceAtLeast(76.dp)
        LazyVerticalGrid(GridCells.Fixed(cells), Modifier.fillMaxSize(),
            horizontalArrangement = Arrangement.spacedBy(3.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            itemsIndexed(order, key = { _, slot -> album.moments[slot].pick.photo.uri },
                span = { index, _ ->
                    val spare = rows * cells - order.size
                    GridItemSpan(if (index == order.lastIndex) 1 + spare else 1)
                }) { index, slot ->
                val photo = album.moments[slot].pick.photo
                val pinned = photo.uri in edit.pins
                Box(Modifier.height(tileHeight).clickable { enlarge(photo) }.semantics {
                    contentDescription = "Enlarge photo ${index + 1}"
                    stateDescription = photo.whenTaken() + if (pinned) ", pinned" else ""
                }) {
                    Picture(photo, Modifier.fillMaxSize(), if (order.size <= 2) 1200 else 400, fit = order.size <= 2)
                    if (pinned) Box(Modifier.align(Alignment.TopStart).padding(4.dp)
                        .size(14.dp).background(Blue, Soft).border(2.dp, Paper, Soft))
                }
            }
        }
    }
}

@Composable private fun SizeControl(edit: Refinement, resize: (Int) -> Unit) {
    val low = edit.minimum
    val high = edit.maximum
    val target = edit.target
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        IconButton({ resize(target - 1) }, Modifier.semantics { contentDescription = "One fewer photo" },
            enabled = target > low) { Text("−", fontSize = 24.sp) }
        Slider(target.toFloat(), { value ->
            val next = value.roundToInt()
            if (next != edit.target) resize(next)
        }, Modifier.weight(1f).semantics {
            contentDescription = "Album size"
            stateDescription = "$target of $high"
        }, enabled = high > low, valueRange = low.toFloat()..maxOf(low + 1, high).toFloat(),
            steps = 0)
        IconButton({ resize(target + 1) }, Modifier.semantics { contentDescription = "One more photo" },
            enabled = target < high) { Text("+", fontSize = 24.sp) }
    }
    if (target != edit.preview.moments.size) BodyCopy("Target · $target", true)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable private fun RefineOptions(t: Trip, edit: Refinement, showGems: () -> Unit) {
    FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
        TextButton({ t.refreshEdit() }, enabled = !edit.busy) { Text("Try another edit") }
        if (edit.pins.size < MAX_PICKS && edit.gems.isNotEmpty())
            TextButton(showGems, enabled = !edit.busy) { Text("Hidden gems") }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable private fun DirectionChooser(current: Direction, close: () -> Unit, choose: (Direction) -> Unit) {
    var draft by remember(current) { mutableStateOf(current) }
    AlertDialog(onDismissRequest = close, title = { Text("Style and preference") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Label("Style")
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    AlbumStyle.entries.forEach { style ->
                        FilterChip(draft.style == style, { draft = draft.copy(style = style) }, { Text(style.title) })
                    }
                }
                BodyCopy(draft.style.description, true)
                Label("Preference")
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Emphasis.entries.forEach { emphasis ->
                        FilterChip(draft.emphasis == emphasis, { draft = draft.copy(emphasis = emphasis) },
                            { Text(emphasis.title) })
                    }
                }
            }
        },
        confirmButton = { Link("Preview") { choose(draft) } },
        dismissButton = { Link("Cancel", close) })
}

@Composable private fun GemChooser(edit: Refinement, close: () -> Unit, enlarge: (Photo) -> Unit, add: (Photo) -> Unit) {
    val scale = windowMetrics().fontScale
    AlertDialog(onDismissRequest = close, title = { Text("Hidden gems") },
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
                                contentDescription = "Enlarge hidden gem ${index + 1}"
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

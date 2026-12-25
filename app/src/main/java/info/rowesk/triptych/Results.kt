package info.rowesk.triptych

import androidx.compose.foundation.*
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.*
import kotlinx.coroutines.delay
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

internal fun Photo.whenTaken(): String = if (time <= 0) "Date unknown" else
    Instant.ofEpochMilli(time).atZone(ZoneId.systemDefault()).format(DateTimeFormatter.ofPattern("d MMM yyyy, HH:mm"))

private class GridDrag {
    var source by mutableIntStateOf(-1)
    var target by mutableIntStateOf(-1)
    var pointer by mutableStateOf(Offset.Zero)

    fun track(at: Offset, state: LazyGridState) {
        pointer = at
        // Grid item zero holds the header. The rest are in story order during a drag.
        val item = state.layoutInfo.visibleItemsInfo.firstOrNull {
            at.x.toInt() in it.offset.x until it.offset.x + it.size.width &&
                at.y.toInt() in it.offset.y until it.offset.y + it.size.height
        }
        target = (item?.index ?: 0) - 1
    }
    fun end() {
        source = -1
        target = -1
    }
}

@Composable private fun Modifier.reorder(t: Trip, state: LazyGridState, drag: GridDrag): Modifier {
    if (t.album.byDate || t.album.moments.size < 2) return this
    LaunchedEffect(drag.source) {
        while (drag.source >= 0) {
            val height = state.layoutInfo.viewportSize.height
            val y = drag.pointer.y
            val edge = height * .12f
            val dy = when {
                y < edge -> -edge / 4
                y > height - edge -> edge / 4
                else -> 0f
            }
            if (dy != 0f && state.scrollBy(dy) != 0f) drag.track(drag.pointer, state)
            delay(24)
        }
    }
    return pointerInput(t.album) {
        detectDragGesturesAfterLongPress(
            onDragStart = { at ->
                if (t.editor.refinement?.editing != true) {
                    drag.track(at, state)
                    drag.source = drag.target
                }
            },
            onDragCancel = { drag.end() },
            onDragEnd = { t.move(drag.source, drag.target); drag.end() },
            onDrag = { change, _ ->
                if (drag.source >= 0) {
                    change.consume()
                    drag.track(change.position, state)
                }
            }
        )
    }
}

internal fun changeSummary(before: Album, after: Album, pins: Set<String>): String {
    val added = (after.pickIds() - before.pickIds()).size
    val removed = (before.pickIds() - after.pickIds()).size
    val summary = when {
        added > 0 && removed > 0 -> "$added in · $removed out"
        added > 0 -> "$added added"
        removed > 0 -> "$removed removed"
        before.order.map { before.moments[it].pick.photo.uri } !=
            after.order.map { after.moments[it].pick.photo.uri } -> "Order changed"
        else -> "Same photos"
    }
    return if (pins.isEmpty()) summary else "$summary · ${pins.size} pinned"
}

@OptIn(ExperimentalLayoutApi::class)
@Composable private fun ResultsHeader(t: Trip, edit: Refinement?, album: Album, original: Boolean) {
    val count = album.moments.size
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Label(if (original) "02  /  Original album" else "02  /  Make it yours")
        if (edit != null && edit.open) {
            AlbumTools(t, edit, original)
        } else {
            Title("Your ", if (count == 1) "pick" else pluralStringResource(R.plurals.editor_picks, count, count), 36)
            if (edit != null) Link("Load size and style options") { t.openRefine() }
        }
        if (edit?.editing == true) {
            BodyCopy(if (original) "You’re viewing the original. Show changes to continue editing."
                else "Tap a photo to enlarge it. Keep your changes to edit individual photos.", true)
            return@Column
        }
        album.shortOf?.let { requested ->
            BodyCopy("You asked for $requested. We found $count distinct picks worth keeping. You can add more by hand.", true)
        }
        val dated = album.moments.count { it.pick.photo.time > 0 }
        if (count > 1 && dated == 0) BodyCopy("No capture dates. You can still change the story order.", true)
        if (album.byDate && dated < count) BodyCopy("Photos without dates appear last.", true)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (count > 1 && dated > 0) {
                FilterChip(!album.byDate, { t.sort(false) }, { Text("Story") })
                FilterChip(album.byDate, { t.sort(true) }, { Text("By date") })
            }
            if (count < MAX_PICKS) Link("Add photo") { t.editor.browsing = true }
            val receipt = t.reviewState.receipt
            if (receipt.isNotBlank()) {
                var show by remember { mutableStateOf(false) }
                Link("Last AI review receipt") { show = true }
                if (show) AlertDialog(
                    onDismissRequest = { show = false },
                    title = { Text("Last AI review receipt") },
                    text = { Column(Modifier.verticalScroll(rememberScrollState())) {
                        BodyCopy("This covers your last review. Local picks and edits are free.")
                        Text(receipt)
                    } },
                    confirmButton = { Link("Close") { show = false } }
                )
            }
        }
        BodyCopy(when {
            count == 1 -> "Tap to pin or swap your photo."
            album.byDate -> "Tap to pin or swap. Switch to Story to reorder."
            else -> "Tap to pin or swap. Hold and drag to reorder."
        }, true)
    }
}

@Composable private fun PreviewBar(t: Trip, edit: Refinement, showingOriginal: Boolean,
                                   source: MutableInteractionSource, toggle: () -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(if (showingOriginal) "Original · ${photoCount(t.album.moments.size)}"
            else changeSummary(t.album, edit.preview, edit.pins),
            Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite }, fontSize = 14.sp)
        TextButton(onClick = toggle, interactionSource = source) {
            Text(if (showingOriginal) "Show changes" else "Show original")
        }
    }
    Row(Modifier.fillMaxWidth().padding(bottom = 8.dp), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        if (edit.dirty || edit.busy) Link("Discard") { t.cancelRefine() }
        Box(Modifier.weight(1f)) {
            if (!edit.dirty && !edit.busy) {
                Action("Back to album") { t.cancelRefine() }
            } else Action("Keep ${photoCount(edit.preview.moments.size)}", !showingOriginal && !edit.busy) {
                t.applyRefine()
            }
        }
    }
}

@Composable fun Results(t: Trip) {
    val editor = t.editor
    if (editor.browsing) {
        LocalPicker(t)
        return
    }
    val refinement = editor.refinement
    // Preparing cached picks is cheap. Never re-read the library on draft restore
    // unless the user explicitly asks to load the tools.
    LaunchedEffect(refinement, refinement?.open, t.album, editor.pins) {
        if (refinement != null && !refinement.open && refinement.features.keys.containsAll(t.album.pickIds()))
            t.openRefine()
    }
    val pending = refinement?.takeIf { it.editing }
    var enlarged by remember { mutableStateOf<Photo?>(null) }
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    var latched by remember(pending, pending?.preview) { mutableStateOf(false) }
    var held by remember { mutableStateOf(false) }
    LaunchedEffect(pressed) {
        if (pressed) delay(200)
        held = pressed
    }
    val comparing = pending != null && (latched || held)
    val album = if (pending != null && !comparing) pending.preview else t.album
    val pins = if (pending != null && !comparing) pending.pins else editor.pins
    val order = album.order
    val state = rememberLazyGridState(editor.scrollIndex, editor.scrollOffset)
    val drag = remember { GridDrag() }
    val active = if (pending == null) editor.active else -1
    val current = order.indexOf(active)
    DisposableEffect(state) {
        onDispose {
            editor.scrollIndex = state.firstVisibleItemIndex
            editor.scrollOffset = state.firstVisibleItemScrollOffset
        }
    }
    val keyboard = LocalInputModeManager.current.inputMode == InputMode.Keyboard
    var restoreFocus by remember(active, album) { mutableStateOf(keyboard) }
    LaunchedEffect(current, album) {
        if (current < 0) return@LaunchedEffect
        val index = current + 1
        val item = state.layoutInfo.visibleItemsInfo.firstOrNull { it.index == index }
        if (item == null || item.offset.y < 0 ||
            item.offset.y + item.size.height > state.layoutInfo.viewportEndOffset) state.scrollToItem(index)
    }
    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        // Removing the parent pointer handler on the first change interrupts
        // the slider gesture. Gate drag start instead and keep the grid stable.
        LazyVerticalGrid(PhotoCells(136.dp, order.size),
            Modifier.weight(1f).reorder(t, state, drag), state,
            horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            item(span = { GridItemSpan(maxLineSpan) }) { ResultsHeader(t, refinement, album, comparing) }
            itemsIndexed(order, key = { _, slot -> album.moments[slot].pick.photo.uri }) { pos, slot ->
                val moment = album.moments[slot]
                val photo = moment.pick.photo
                val pinned = photo.uri in pins
                val n = moment.frames.size - 1
                val summary = pluralStringResource(R.plurals.editor_alternatives, n, n) +
                    ", " + photo.whenTaken() + if (pinned) ", pinned" else ""
                val highlighted = if (drag.source >= 0) drag.target == pos else active == slot
                val shape = RoundedCornerShape(12.dp)
                val focus = remember { FocusRequester() }
                if (slot == active && restoreFocus) LaunchedEffect(slot) {
                    focus.requestFocus()
                    restoreFocus = false
                }
                Column(Modifier.animateItem()) {
                    Box(Modifier.fillMaxWidth().photoFrame(order.size, .95f)
                        .clip(shape).then(if (highlighted) Modifier.border(3.dp, Blue, shape) else Modifier)
                        .focusRequester(focus).clickable { if (pending == null) t.open(slot) else enlarged = photo }.semantics {
                            contentDescription = "Open photo ${pos + 1}"
                            stateDescription = "Photo ${pos + 1} of ${order.size}, $summary"
                            selected = active == slot
                            customActions = if (pending != null) emptyList() else buildList {
                                if (!album.byDate && pos > 0) add(CustomAccessibilityAction("Move earlier") {
                                    t.move(pos, pos - 1); true
                                })
                                if (!album.byDate && pos < order.lastIndex) add(CustomAccessibilityAction("Move later") {
                                    t.move(pos, pos + 1); true
                                })
                            }
                        }) {
                        Picture(photo, Modifier.fillMaxSize(), if (order.size <= 2) 1200 else 640, fit = true)
                        Badge("${pos + 1}", Modifier.align(Alignment.BottomStart).padding(6.dp), false)
                        if (n > 0 && pending == null) Badge(if (n == 1) "1 swap" else "$n swaps", Modifier.align(Alignment.BottomEnd).padding(6.dp), false)
                        if (pinned) Badge("Pinned", Modifier.align(Alignment.TopStart).padding(6.dp))
                        if (highlighted && drag.source >= 0) Badge("Drop here", Modifier.align(Alignment.Center))
                    }
                    if (album.byDate) BodyCopy(photo.whenTaken(), true)
                }
            }
        }
        if (pending != null) PreviewBar(t, pending, comparing, source) {
            if (!held) latched = !latched
        } else if (editor.change.isNotEmpty()) Row(Modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite },
            verticalAlignment = Alignment.CenterVertically) {
            Text(editor.change, Modifier.weight(1f).heightIn(max = 72.dp).verticalScroll(rememberScrollState()),
                fontSize = 14.sp, lineHeight = 18.sp)
            if (editor.undo != null) Link("Undo") { t.undoEdit() }
            else Link("OK") { editor.change = "" }
        }
        if (pending == null) Box(Modifier.padding(vertical = 8.dp)) {
            Action("Save ${photoCount(order.size)}", order.isNotEmpty()) { t.go(Step.NAME) }
        }
    }
    enlarged?.let { Enlarged(it) { enlarged = null } }
}

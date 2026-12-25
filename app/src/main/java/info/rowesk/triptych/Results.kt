package info.rowesk.triptych

import androidx.compose.foundation.*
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
            onDragStart = { at -> drag.track(at, state); drag.source = drag.target },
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

@OptIn(ExperimentalLayoutApi::class)
@Composable private fun ResultsHeader(t: Trip) {
    val album = t.album
    val count = album.moments.size
    Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
        Title("Your ", if (count == 1) "pick" else pluralStringResource(R.plurals.editor_picks, count, count), 36)
        BodyCopy(when {
            count == 1 -> "Open the photo to compare or replace it."
            album.byDate -> "Open a photo to edit it. Switch to Story to reorder."
            else -> "Tap to edit. Hold and drag a photo to move it."
        }, true)
        album.shortOf?.let { requested ->
            BodyCopy("You asked for $requested. We found $count distinct picks worth keeping. Use Add photo to include more for free.", true)
        }
        val dated = album.moments.count { it.pick.photo.time > 0 }
        if (count > 1 && dated == 0) BodyCopy("No capture dates. You can still change the story order.", true)
        if (album.byDate && dated < count) BodyCopy("Photos without dates appear last.", true)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (count > 1 && dated > 0) {
                FilterChip(!album.byDate, { t.sort(false) }, { Text("Story") })
                FilterChip(album.byDate, { t.sort(true) }, { Text("By date") })
            }
            if (t.editor.refinement != null) Link("Refine") { t.openRefine() }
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
    }
}

@Composable fun Results(t: Trip) {
    val editor = t.editor
    val refinement = editor.refinement
    if (refinement?.open == true) {
        RefineScreen(t, refinement)
        return
    }
    if (editor.browsing) {
        LocalPicker(t)
        return
    }
    val album = t.album
    val order = album.order
    val state = rememberLazyGridState(editor.scrollIndex, editor.scrollOffset)
    val drag = remember { GridDrag() }
    val active = editor.active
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
        LazyVerticalGrid(PhotoCells(136.dp, order.size), Modifier.weight(1f).reorder(t, state, drag), state,
            horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            item(span = { GridItemSpan(maxLineSpan) }) { ResultsHeader(t) }
            itemsIndexed(order, key = { _, slot -> album.moments[slot].pick.photo.uri }) { pos, slot ->
                val moment = album.moments[slot]
                val photo = moment.pick.photo
                val pinned = photo.uri in editor.pins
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
                Column {
                    Box(Modifier.fillMaxWidth().photoFrame(order.size, .95f)
                        .clip(shape).then(if (highlighted) Modifier.border(3.dp, Blue, shape) else Modifier)
                        .focusRequester(focus).clickable { t.open(slot) }.semantics {
                            contentDescription = "Open photo ${pos + 1}"
                            stateDescription = "Photo ${pos + 1} of ${order.size}, $summary"
                            selected = active == slot
                            customActions = buildList {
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
                        if (n > 0) Badge("+$n", Modifier.align(Alignment.BottomEnd).padding(6.dp), false)
                        if (pinned) Badge("Pinned", Modifier.align(Alignment.TopStart).padding(6.dp))
                        if (highlighted && drag.source >= 0) Badge("Drop here", Modifier.align(Alignment.Center))
                    }
                    if (album.byDate) BodyCopy(photo.whenTaken(), true)
                }
            }
        }
        if (editor.change.isNotEmpty()) Row(Modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite },
            verticalAlignment = Alignment.CenterVertically) {
            Text(editor.change, Modifier.weight(1f).heightIn(max = 72.dp).verticalScroll(rememberScrollState()),
                fontSize = 14.sp, lineHeight = 18.sp)
            if (editor.undo != null) Link("Undo") { t.undoEdit() }
            else Link("OK") { editor.change = "" }
        }
        Box(Modifier.padding(vertical = 8.dp)) {
            Action("Save to a new album", order.isNotEmpty()) { t.go(Step.NAME) }
        }
    }
}

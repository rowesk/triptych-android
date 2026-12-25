package info.rowesk.triptych

import androidx.compose.foundation.*
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

internal fun Photo.whenTaken(): String = if (captureTime == null) caption() else
    Instant.ofEpochMilli(time).atZone(ZoneId.systemDefault()).format(DateTimeFormatter.ofPattern("d MMM yyyy, HH:mm"))

internal fun Album.dateLabel(): String {
    val days = moments.mapNotNull { it.pick.photo.takeIf { p -> p.knownDate }?.time?.localDate() }
    val start = days.minOrNull() ?: return "No capture dates"
    val end = days.max()
    if (start == end) return start.displayDate()
    val pattern = when {
        start.year != end.year -> "d MMM yyyy"
        start.month != end.month -> "d MMM"
        else -> "d"
    }
    return start.format(DateTimeFormatter.ofPattern(pattern)) + " to " +
        end.format(DateTimeFormatter.ofPattern("d MMM yyyy"))
}

private fun Trip.requestTool(tool: AlbumTool) {
    val state = editor.refinement ?: return
    state.requestedTool = tool
    if (!state.open) openRefine()
}

@Composable private fun OrderMenu(t: Trip, compact: Boolean) {
    var expanded by remember { mutableStateOf(false) }
    val album = t.album
    val canSort = album.moments.size > 1 && album.moments.any { it.pick.photo.knownDate }
    val add = album.moments.size < MAX_PICKS
    if (canSort || compact && add) Box {
        Link(if (compact && add) "More" else "Order") { expanded = true }
        DropdownMenu(expanded, { expanded = false }, containerColor = Paper) {
            if (canSort) {
                listOf(false, true).forEach { date ->
                    val label = if (date) "By date" else "Story"
                    DropdownMenuItem(text = { Text(label) }, onClick = { expanded = false; t.sort(date) },
                        modifier = Modifier.focusRing().semantics { selected = album.byDate == date },
                        trailingIcon = { if (album.byDate == date) Text("✓", Modifier.clearAndSetSemantics {}) })
                }
            }
            if (canSort) Box(Modifier.widthIn(max = 240.dp).padding(horizontal = 16.dp, vertical = 8.dp)) {
                BodyCopy("Gallery may sort copies by date. Share an offline gallery to keep Story order.", true)
            }
            if (compact && add) DropdownMenuItem(text = { Text("Add photo") },
                modifier = Modifier.focusRing(), onClick = { expanded = false; t.editor.browsing = true })
        }
    }
    if (!compact && add) Link("Add photo") { t.editor.browsing = true }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable private fun AlbumCommands(t: Trip, edit: Refinement?, original: Boolean, changes: Int) {
    val count = if (edit != null && !original) edit.preview.moments.size else t.album.moments.size
    val adjustable = t.editor.refinement != null
    val scale = windowMetrics().fontScale
    BoxWithConstraints(Modifier.fillMaxWidth().background(Paper)) {
        val compact = maxWidth < 324.dp * scale
        FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
            verticalArrangement = Arrangement.Center) {
            if (adjustable) {
                Command(photoCount(count), Modifier.semantics { stateDescription = "Change album size" },
                    enabled = !original) { t.requestTool(AlbumTool.SIZE) }
                Command("Adjust", enabled = !original) { t.requestTool(AlbumTool.ADJUST) }
            } else {
                Text(photoCount(count), Modifier.padding(vertical = 12.dp), fontWeight = Bold)
            }
            if (edit == null) OrderMenu(t, compact)
            else if (changes > 0) {
                val text = if (compact) "Changes" else if (changes == 1) "See 1 change" else "See $changes changes"
                Command(text, enabled = !original && !edit.busy) { t.requestTool(AlbumTool.CHANGES) }
            }
        }
    }
}

@Composable internal fun AlbumHeading(album: Album, preview: Boolean) {
    Column {
        Text(if (preview) "Compare photos" else remember(album) { album.dateLabel() }, Modifier.semantics { heading() },
            fontFamily = Display, fontSize = 23.sp, lineHeight = 28.sp)
        if (preview) {
            BodyCopy("Tap to enlarge. Keep changes to edit photos.", true)
        } else {
            album.shortOf?.let { BodyCopy("You asked for $it. We found ${photoCount(album.moments.size)}. You can add more.", true) }
            BodyCopy(when {
                album.moments.size == 1 -> "Tap to pin or swap your photo."
                album.byDate && album.moments.any { !it.pick.photo.knownDate } ->
                    "By date, undated photos last. Use Story to reorder."
                album.byDate -> "By date. Switch to Story to reorder."
                else -> "Tap to edit. Hold and drag to reorder."
            }, true)
        }
    }
}

@Composable internal fun AlbumEnd(t: Trip, original: Boolean) {
    val edit = t.editor.refinement
    val receipt = t.reviewState.receipt
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        if (edit?.open == true && !original && edit.gems.isNotEmpty() && edit.pins.size < MAX_PICKS)
            Command("${edit.gems.size} more worth a look") { t.requestTool(AlbumTool.GEMS) }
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

@Composable private fun PreviewBar(t: Trip, edit: Refinement, original: Boolean,
                                   source: MutableInteractionSource, rail: Boolean, toggle: () -> Unit) {
    val count = edit.preview.moments.size
    val originalLabel = "Original · ${photoCount(t.album.moments.size)}"
    val description = when {
        edit.busy -> "Updating selection"
        else -> changeSummary(t.album, edit.preview, edit.pins)
    }
    val summary: @Composable () -> Unit = {
        // Measure both labels so a held comparison cannot move its own release target.
        Box(Modifier.semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite }) {
            val hidden = Modifier.alpha(0f).clearAndSetSemantics {}
            Column(if (original) hidden else Modifier) {
                Text(description, style = MaterialTheme.typography.bodyMedium)
                if (edit.message.isNotBlank()) BodyCopy(edit.message, true)
            }
            Box(if (original) Modifier else hidden) {
                Text(originalLabel, style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
    val compare: @Composable () -> Unit = {
        TextButton(onClick = toggle, modifier = Modifier.heightIn(min = 48.dp).focusRing(),
            interactionSource = source, enabled = !edit.busy) {
            Text(if (original) "Show changes" else "Show original")
        }
    }
    val narrow = windowMetrics().run { width < 290 * fontScale + 32 }
    val keep: @Composable () -> Unit = {
        if (edit.dirty || edit.busy) {
            Action(if (edit.preferenceOnly) "Keep preference" else if (narrow) "Keep $count" else "Keep ${photoCount(count)}",
                !original && !edit.busy) { t.applyRefine() }
        } else Action("Done") { t.cancelRefine() }
    }
    if (rail) {
        summary()
        compare()
        keep()
        if (edit.dirty || edit.busy) Link("Discard") { t.cancelRefine() }
    } else {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f)) { summary() }
            Box(Modifier.weight(1f), contentAlignment = Alignment.CenterEnd) { compare() }
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (edit.dirty || edit.busy) Link("Discard") { t.cancelRefine() }
            Box(Modifier.weight(1f)) { keep() }
        }
    }
}

@Composable internal fun useNavigationForUndo() = windowMetrics().run {
    width >= 530 && height < 440
}

@Composable internal fun EditFeedback(t: Trip, inNavigation: Boolean, showActive: (Int) -> Unit) {
    val editor = t.editor
    if (editor.change.isNotEmpty()) {
        var expanded by remember(editor.change) { mutableStateOf(false) }
        val position = t.album.order.indexOf(editor.active)
        val changedOrder = editor.undo?.album?.byDate != t.album.byDate && editor.undo != null
        Row(Modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite },
            verticalAlignment = Alignment.CenterVertically) {
            Text(editor.change, Modifier.weight(1f).focusRing().clickable(onClickLabel = "Edit details") { expanded = true }
                .heightIn(min = 48.dp).padding(vertical = 12.dp), style = MaterialTheme.typography.bodyMedium,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (editor.undo != null) Link("Undo") { t.undoEdit() }
            else Link("OK") { editor.change = "" }
        }
        if (expanded) AlertDialog(onDismissRequest = { expanded = false }, text = { Text(editor.change) },
            confirmButton = { Link("Close") { expanded = false } },
            dismissButton = {
                if (position >= 0) Link("Show photo ${position + 1}") { expanded = false; showActive(position) }
            })
        if (!inNavigation && changedOrder && position >= 0) Link("Show photo ${position + 1}") { showActive(position) }
    }
}

@Composable private fun SaveBar(t: Trip, rail: Boolean, showActive: (Int) -> Unit) {
    val count = t.album.moments.size
    if (!useNavigationForUndo()) EditFeedback(t, false, showActive)
    if (rail || windowMetrics().run { width < 280 * fontScale + 32 }) {
        Action("Preview", secondary = true) { t.previewAlbum() }
        Spacer(Modifier.height(if (rail) 3.dp else 6.dp))
        Action("Name and save", count > 0) { t.go(Step.NAME) }
    } else Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Box(Modifier.weight(.38f)) { Action("Preview", secondary = true) { t.previewAlbum() } }
        Box(Modifier.weight(.62f)) { Action("Name and save", count > 0) { t.go(Step.NAME) } }
    }
}

private suspend fun LazyGridState.reveal(position: Int) {
    if (position < 0) return
    val item = layoutInfo.visibleItemsInfo.firstOrNull { it.index == position + 1 }
    if (item == null || item.offset.y < 0 || item.offset.y + item.size.height > layoutInfo.viewportEndOffset)
        scrollToItem(position + 1)
}

@Composable fun Results(t: Trip) {
    val editor = t.editor
    if (editor.browsing) {
        LocalPicker(t)
        return
    }
    val refinement = editor.refinement
    // Cached preparation affects neither toolbar size nor grid placement.
    LaunchedEffect(refinement, refinement?.open, t.album, editor.pins) {
        if (refinement != null && !refinement.open && refinement.features.keys.containsAll(t.album.pickIds()))
            t.openRefine()
    }
    val pending = refinement?.takeIf { it.editing }
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    var latched by remember(pending, pending?.preview) { mutableStateOf(false) }
    var held by remember(pending, pending?.preview) { mutableStateOf(false) }
    LaunchedEffect(pressed, pending) {
        if (pressed && pending != null) delay(220)
        held = pressed
    }
    val original = pending != null && latched.xor(held)
    val proposed = pending?.preview ?: t.album
    val changes = remember(t.album, proposed) { albumChanges(t.album, proposed) }
    val state = rememberLazyGridState(editor.scrollIndex, editor.scrollOffset)
    val scope = rememberCoroutineScope()
    DisposableEffect(state) {
        onDispose {
            editor.scrollIndex = state.firstVisibleItemIndex
            editor.scrollOffset = state.firstVisibleItemScrollOffset
        }
    }
    LaunchedEffect(proposed, pending?.focusUri, editor.active, editor.revealActive) {
        if (pending != null) {
            val focus = pending.focusUri
            val position = if (focus != null) proposed.visiblePhotos().indexOfFirst { it.uri == focus }
                else changes.firstOrNull()?.let { it.positionAfter ?: it.positionBefore } ?: -1
            state.reveal(position.coerceAtMost(proposed.moments.lastIndex))
        } else if (editor.revealActive) {
            editor.revealActive = false
            state.reveal(t.album.order.indexOf(editor.active))
        }
    }
    BoxWithConstraints(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        val rail = maxWidth >= 450.dp && maxHeight < 400.dp
        val railWidth = (maxWidth * (if (windowMetrics().fontScale >= 1.5f) .46f else .36f)).coerceIn(168.dp, 320.dp)
        val height = maxHeight
        val commands: @Composable () -> Unit = { AlbumCommands(t, pending, original, changes.size) }
        val bar: @Composable () -> Unit = {
            if (pending != null) PreviewBar(t, pending, original, source, rail) {
                if (!held) latched = !latched
            } else SaveBar(t, rail) { scope.launch { state.reveal(it) } }
        }
        if (rail) Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Box(Modifier.weight(1f)) { AlbumGrid(t, state, pending, original) }
            Column(Modifier.width(railWidth)
                .verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                commands()
                bar()
            }
        } else Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
            Box(Modifier.heightIn(max = height * .27f).verticalScroll(rememberScrollState())) { commands() }
            Box(Modifier.weight(1f)) { AlbumGrid(t, state, pending, original) }
            Column(Modifier.widthIn(max = 560.dp).fillMaxWidth().background(Paper)
                .heightIn(max = height * .43f).verticalScroll(rememberScrollState()).padding(vertical = 6.dp)) {
                bar()
            }
        }
    }
    if (refinement?.open == true) refinement.requestedTool?.let { tool ->
        AlbumTools(t, refinement, tool) { refinement.requestedTool = null }
    }
}

package info.rowesk.triptych

import androidx.compose.animation.core.tween
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.*
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.*

private val PrintShape = RoundedCornerShape(8.dp)

internal fun albumColumns(width: Int, height: Int, scale: Float, count: Int): Int {
    if (count <= 1 || count == 2 && height > width * 1.3f) return 1
    val minimum = 136f * scale.coerceAtLeast(1f)
    return ((width + 8) / (minimum + 8)).toInt().coerceIn(1, count)
}

@Composable internal fun AlbumGrid(t: Trip, state: LazyGridState, pending: Refinement?, original: Boolean) {
    val editor = t.editor
    val proposed = pending?.preview ?: t.album
    val album = if (original) t.album else proposed
    val order = remember(album) { album.order }
    val pins = if (pending == null || original) editor.pins else pending.pins
    val active = if (pending == null) editor.active else -1
    val reduce = reducedMotion()
    val keyboard = LocalInputModeManager.current.inputMode == InputMode.Keyboard
    var restoreFocus by remember(active, album) { mutableStateOf(keyboard && editor.revealActive) }
    var enlarged by remember { mutableStateOf<Photo?>(null) }
    val drag = remember(pending) { AlbumDrag() }
    val before = remember(t.album) { t.album.visiblePhotos() }
    val after = remember(proposed) { proposed.visiblePhotos() }
    val inAlbum = remember(t.album) { t.album.pickIds() }
    val inPreview = remember(proposed) { proposed.pickIds() }
    val scale = windowMetrics().fontScale
    BoxWithConstraints(Modifier.fillMaxSize().clipToBounds()) {
        val count = after.size
        val columns = albumColumns(maxWidth.value.toInt(), maxHeight.value.toInt(), scale, count)
        val cellWidth = (maxWidth - 8.dp * (columns - 1)) / columns
        val frameHeight = when {
            count == 1 -> minOf(cellWidth * 1.3f, (maxHeight - 100.dp).coerceAtLeast(144.dp))
            count == 2 && columns == 1 -> minOf(cellWidth, ((maxHeight - 136.dp) / 2).coerceAtLeast(112.dp))
            count == 2 -> minOf(cellWidth, (maxHeight - 92.dp).coerceAtLeast(124.dp))
            columns == 1 -> minOf(cellWidth * 1.1f, (maxHeight - 38.dp * scale).coerceAtLeast(112.dp))
            else -> cellWidth * .91f
        }
        val edge = if (before.size <= 2) 1024 else 640
        LazyVerticalGrid(GridCells.Fixed(columns), Modifier.fillMaxSize().clipToBounds().albumReorder(t, state, drag), state,
            // Once a photo is lifted, only the drag handler may scroll at the edges.
            userScrollEnabled = drag.lift?.let { it.landing != null } ?: true,
            horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            item(span = { GridItemSpan(maxLineSpan) }) { AlbumHeading(album, pending != null) }
            // A comparison keeps both verified loads in each visible position.
            // Only a deliberate reorder follows URI keys to new positions.
            items(if (original) maxOf(before.size, count) else count, key = { index ->
                before.getOrNull(index)?.uri ?: index
            }) { position ->
                val slot = order.getOrNull(position)
                val proposedPhoto = after.getOrNull(position)
                val oldPhoto = before.getOrNull(position)
                val first = oldPhoto?.let { loadPhoto(it, edge) }
                val second = if (pending != null && oldPhoto != proposedPhoto && proposedPhoto != null)
                    loadPhoto(proposedPhoto, edge) else first
                if (slot == null) {
                    Box(Modifier.fillMaxWidth().height(frameHeight).background(Stone, PrintShape),
                        contentAlignment = Alignment.Center) {
                        BodyCopy("No photo ${position + 1}", true)
                    }
                } else {
                    val moment = album.moments[slot]
                    val photo = moment.pick.photo
                    val result = if (original) first else second
                    val held = drag.lift
                    val dim = held?.uri == photo.uri
                    val shifting = !reduce && held != null && !dim && pending == null
                    val animate = if (shifting) Modifier.animateItem(fadeInSpec = null, fadeOutSpec = null,
                        placementSpec = tween(150)) else Modifier
                    val change = when {
                        pending == null -> null
                        original && photo.uri !in inPreview -> "Out"
                        !original && photo.uri !in inAlbum -> "New"
                        else -> null
                    }
                    val pinned = photo.uri in pins
                    val cover = pending == null && t.coverUri == photo.uri
                    val alternatives = moment.frames.size - 1
                    val summary = buildList {
                        add("Photo ${position + 1} of ${order.size}")
                        add(photo.whenTaken())
                        if (cover) add("Cover")
                        if (pinned) add("Pinned")
                        if (change != null) add(change)
                        add(pluralStringResource(R.plurals.editor_alternatives, alternatives, alternatives))
                        if (result == null) add("Loading") else if (result.bitmap == null) add("Unavailable")
                    }.joinToString(", ")
                    val focus = remember { FocusRequester() }
                    if (active == slot && restoreFocus && result != null) LaunchedEffect(focus) {
                        focus.requestFocus()
                        restoreFocus = false
                    }
                    val open = { if (pending == null) t.open(slot) else enlarged = photo }
                    val moves = if (pending != null || album.byDate || result == null) emptyList() else buildList {
                        if (position > 0) add(CustomAccessibilityAction("Move earlier") {
                            t.move(position, position - 1); true
                        })
                        if (position < order.lastIndex) add(CustomAccessibilityAction("Move later") {
                            t.move(position, position + 1); true
                        })
                    }
                    Column(animate.alpha(if (dim) .3f else 1f)) {
                        val insertion = held?.takeIf { it.landing == null && it.target == position && !dim }
                        Box(Modifier.fillMaxWidth().height(frameHeight), contentAlignment = Alignment.Center) {
                            PhotoPrint(photo, result, drag, active == slot, Modifier.focusRequester(focus)
                                .focusRing(PrintShape).clickable(enabled = result != null, role = Role.Button, onClick = open)
                                .semantics {
                                    contentDescription = "Open photo ${position + 1}"
                                    stateDescription = summary
                                    selected = active == slot
                                    customActions = moves
                                })
                            if (insertion != null) {
                                val beforeTarget = insertion.source > position
                                val line = if (columns == 1)
                                    Modifier.fillMaxWidth().height(4.dp).align(if (beforeTarget) Alignment.TopCenter else Alignment.BottomCenter)
                                else Modifier.width(4.dp).fillMaxHeight().align(if (beforeTarget) Alignment.CenterStart else Alignment.CenterEnd)
                                Box(line.background(Blue))
                            }
                        }
                        AlbumCaption(position, pinned, cover, change,
                            if (pending == null) alternatives else 0, if (album.byDate && pending == null) photo else null)
                    }
                }
            }
            item(span = { GridItemSpan(maxLineSpan) }) { AlbumEnd(t, original) }
        }
        HeldPicture(drag, reduce)
    }
    enlarged?.let { Enlarged(it) { enlarged = null } }
}

@Composable private fun PhotoPrint(photo: Photo, result: PhotoLoad?, drag: AlbumDrag, selected: Boolean, modifier: Modifier) {
    var frameSize by remember { mutableStateOf(IntSize.Zero) }
    val image = result?.bitmap
    if (result != null && image != null && frameSize != IntSize.Zero) DisposableEffect(photo, result, frameSize, drag) {
        val visible = DragImage(result, frameSize)
        drag.visible[photo.uri] = visible
        onDispose { drag.visible.remove(photo.uri, visible) }
    }
    // Fit the whole picture. The neutral frame reserves space before decoding
    // and the keyboard ring follows the print, including portrait pictures.
    Box(Modifier.fillMaxSize().onSizeChanged { frameSize = it }.background(Stone, PrintShape),
        contentAlignment = Alignment.Center) {
        val print = if (image == null) Modifier.fillMaxSize()
            else Modifier.aspectRatio(image.width.toFloat() / image.height)
        val active = if (selected) Modifier.border(3.dp, Blue, PrintShape) else Modifier
        LoadedPicture(result, print.then(modifier).then(active).clip(PrintShape).clearAndSetSemantics {}, fit = true)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable private fun AlbumCaption(position: Int, pinned: Boolean, cover: Boolean, change: String?,
                                      swaps: Int, dated: Photo?) {
    Column(Modifier.clearAndSetSemantics {}) {
        FlowRow(Modifier.fillMaxWidth().padding(top = 2.dp), horizontalArrangement = Arrangement.SpaceBetween) {
            Text("${position + 1}", color = Ink, style = MaterialTheme.typography.labelMedium)
            if (cover) Text("Cover", color = Blue, style = MaterialTheme.typography.labelMedium)
            if (pinned) Text("Pinned", color = Blue, style = MaterialTheme.typography.labelMedium)
            if (change != null) Text(change, color = Blue, style = MaterialTheme.typography.labelMedium)
            if (swaps > 0) Text(if (swaps == 1) "1 swap" else "$swaps swaps", color = Muted,
                style = MaterialTheme.typography.labelMedium)
        }
        if (dated != null) BodyCopy(dated.whenTaken(), true)
    }
}

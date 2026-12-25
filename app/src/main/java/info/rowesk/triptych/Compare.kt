package info.rowesk.triptych

import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.input.key.*
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.*
import kotlinx.coroutines.*

internal fun Moment.optionLabel(index: Int): String {
    if (index == choice) return "In album"
    val number = if (index < choice) index + 1 else index
    return "Alternative $number of ${frames.size - 1}"
}

// Drafts written before the editor recorded manual swaps can still carry
// the matching explanation on the album photo.
internal fun Frame.comparisonReason(inAlbum: Boolean, pinned: Boolean): String = when {
    reason == "You pinned this photo." && (!inAlbum || !pinned) -> ""
    inAlbum && reason in listOf("Similar framing or subject to this pick.", "Similar framing and light.") ->
        "You chose this photo."
    else -> reason
}

@Composable private fun AlbumCheck(modifier: Modifier) {
    Canvas(modifier.size(23.dp).background(Color.White, CircleShape).padding(5.dp)) {
        val middle = Offset(size.width * .38f, size.height * .78f)
        drawLine(Color.Black, Offset(0f, size.height * .45f), middle, 2.dp.toPx(), StrokeCap.Round)
        drawLine(Color.Black, middle, Offset(size.width, size.height * .15f), 2.dp.toPx(), StrokeCap.Round)
    }
}

@Composable private fun Options(moment: Moment, active: Int, pinned: Boolean, choose: (Int) -> Unit) {
    if (moment.frames.size < 2) return
    val strip = rememberLazyListState()
    LaunchedEffect(active) {
        val item = strip.layoutInfo.visibleItemsInfo.firstOrNull { it.index == active }
        if (item == null || item.offset + item.size > strip.layoutInfo.viewportEndOffset || item.offset < 0)
            strip.scrollToItem(active)
    }
    LazyRow(state = strip, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        itemsIndexed(moment.frames, key = { _, frame -> frame.photo.uri }) { index, frame ->
            val current = index == moment.choice
            val load = loadPhoto(frame.photo, 256)
            val label = moment.optionLabel(index)
            Box(Modifier.size(82.dp).focusRing(Soft).clickable(enabled = load?.bitmap != null,
                role = Role.Button, onClickLabel = "Show photo") { choose(index) }
                .semantics {
                    contentDescription = "$label, ${frame.photo.whenTaken()}" + if (current && pinned) ", pinned" else ""
                    selected = active == index
                }.padding(4.dp).border(3.dp, if (index == active) Blue else Stone, Soft).padding(4.dp)) {
                LoadedPicture(load, Modifier.fillMaxSize().clip(Soft), fit = true)
                if (current) AlbumCheck(Modifier.align(Alignment.BottomEnd))
            }
        }
    }
}

// A tap, Enter or an accessibility click latches the other frame. A held
// pointer is temporary, even if the gesture is cancelled by scrolling.
@Composable private fun CompareSwitch(onAlbum: Boolean, hold: (Boolean) -> Unit, toggle: () -> Unit) {
    val switch by rememberUpdatedState(toggle)
    val setHeld by rememberUpdatedState(hold)
    Text(if (onAlbum) "Show alternative" else "Hold for current",
        Modifier.focusRing(Soft).semantics {
            role = Role.Button
            onClick(if (onAlbum) "Show alternative" else "Show photo in album") { switch(); true }
        }.onKeyEvent {
            if (it.key !in listOf(Key.Enter, Key.NumPadEnter, Key.DirectionCenter, Key.Spacebar)) false
            else {
                if (it.type == KeyEventType.KeyUp) switch()
                true
            }
        }.focusable().pointerInput(onAlbum) {
            detectTapGestures(onPress = {
                coroutineScope {
                    val timer = launch { delay(200); setHeld(true) }
                    try {
                        if (tryAwaitRelease() && timer.isActive) switch()
                    } finally {
                        timer.cancel()
                        setHeld(false)
                    }
                }
            })
        }.heightIn(min = 48.dp).wrapContentHeight().padding(horizontal = 8.dp),
        style = MaterialTheme.typography.labelLarge, color = Blue)
}

@Composable private fun InspectionImage(
    result: PhotoLoad?, label: String, modifier: Modifier, highlight: Boolean = false,
    alignTop: Boolean = false, enlarge: () -> Unit
) {
    val bitmap = result?.bitmap
    Box(modifier, contentAlignment = if (alignTop) Alignment.TopCenter else Alignment.Center) {
        val image = if (bitmap == null) Modifier.fillMaxSize()
            else Modifier.aspectRatio(bitmap.width.toFloat() / bitmap.height)
        LoadedPicture(result, image.focusRing(Soft)
            .clickable(enabled = bitmap != null, role = Role.Button, onClickLabel = "Enlarge") { enlarge() }
            .padding(4.dp).then(if (highlight) Modifier.border(3.dp, Blue, Soft) else Modifier)
            .clip(Soft), fit = true, alt = "Enlarge photo, $label")
    }
}

@Composable fun Compare(t: Trip) {
    if (t.editor.browsing) {
        LocalPicker(t)
        return
    }
    val moment = t.album.moments.getOrNull(t.slot) ?: return
    key(t.slot) {
        PhotoComparison(t, moment, t.choice, local = false, adding = false) { t.choice = it }
    }
}

@Composable internal fun LocalComparison(t: Trip, candidate: Photo, replace: Boolean) {
    val reason = if (candidate.uri in t.editor.leftOut) "You left this photo out of the review." else ""
    val proposed = Frame(candidate, reason)
    val frames = if (replace) listOf(t.album.moments[t.slot].pick, proposed) else listOf(proposed)
    var selected by rememberSaveable(candidate.uri) { mutableIntStateOf(frames.lastIndex) }
    PhotoComparison(t, Moment(frames), selected, local = true, adding = !replace) { selected = it }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable private fun PhotoComparison(
    t: Trip, moment: Moment, selected: Int, local: Boolean, adding: Boolean, select: (Int) -> Unit
) {
    val order = t.album.order
    val position = order.indexOf(t.slot)
    val current = moment.choice
    val pick = moment.pick.photo
    val pinned = !adding && pick.uri in t.editor.pins
    var last by rememberSaveable { mutableIntStateOf(-1) }
    val alternate = if (selected != current) selected else last
    var held by remember { mutableStateOf(false) }
    val active = if (held) {
        if (selected == current) alternate else current
    } else selected
    val frame = moment.frames.getOrNull(active) ?: return
    val inAlbum = !adding && active == current
    val label = if (adding) "New photo" else moment.optionLabel(active)
    val caption = "$label · ${frame.photo.whenTaken()}" + if (inAlbum && pinned) " · Pinned" else ""
    val imageLabel = if (inAlbum) "in album, ${frame.photo.whenTaken()}" else "proposed, ${frame.photo.whenTaken()}"
    val title = if (adding) "Add a photo" else "Album photo ${position + 1} of ${order.size}"
    // Keep both decodes attached while toggling. The action and the caption
    // always follow the frame actually on screen, including during a hold.
    val original = loadPhoto(pick, 1200)
    val other = moment.frames.getOrNull(alternate)?.let { loadPhoto(it.photo, 1200) }
    val image = if (active == current) original else other
    val ready = image?.bitmap != null
    var zoom by remember { mutableStateOf<Photo?>(null) }
    val choose: (Int) -> Unit = { index ->
        if (selected != current) last = selected
        if (index != current) last = index
        held = false
        select(index)
    }
    val action = when {
        adding -> "Add this photo"
        inAlbum -> "Done"
        pinned -> "Replace and pin this one"
        else -> "Use this instead"
    }
    val commit: @Composable () -> Unit = {
        Action(action, !held && (inAlbum || ready)) {
            when {
                inAlbum -> t.back()
                local -> t.useCandidate(transferPin = pinned)
                else -> t.choose(transferPin = pinned)
            }
        }
    }

    BoxWithConstraints(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        val wide = maxWidth >= 640.dp || (maxWidth >= 480.dp && maxWidth > maxHeight)
        val paired = maxWidth >= 660.dp && maxHeight >= 580.dp && alternate >= 0
        val tall = maxHeight >= 580.dp
        val rail = wide && !paired
        val height = if (rail) minOf(maxHeight, 540.dp) else (maxHeight * .41f).coerceIn(156.dp, 480.dp)
        val controls = rememberScrollState()
        Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            if (rail) InspectionImage(image, imageLabel, Modifier.weight(1.2f).height(height),
                alignTop = tall) { zoom = frame.photo }
            Column(Modifier.weight(1f).fillMaxHeight(), horizontalAlignment = Alignment.CenterHorizontally) {
                Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(controls),
                    verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(title, Modifier.semantics { heading() }, style = MaterialTheme.typography.labelLarge)
                    if (paired) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            val rival = moment.frames[alternate].photo
                            InspectionImage(original, "In album, ${pick.whenTaken()}",
                                Modifier.weight(1f).height(height), inAlbum) { zoom = pick }
                            InspectionImage(other, "proposed, ${rival.whenTaken()}",
                                Modifier.weight(1f).height(height), !inAlbum) { zoom = rival }
                        }
                    } else if (!rail) {
                        InspectionImage(image, imageLabel, Modifier.fillMaxWidth().height(height)) { zoom = frame.photo }
                    }
                    Text(caption, Modifier.semantics { liveRegion = LiveRegionMode.Polite }, fontWeight = Bold)
                    Options(moment, active, pinned, choose)
                    if (alternate >= 0) {
                        CompareSwitch(selected == current, { held = it }) {
                            choose(if (selected == current) alternate else current)
                        }
                    }
                    if (image != null && !ready) BodyCopy("Photo unavailable. Restore access or choose another photo.")
                    if (!adding && !inAlbum && pinned) BodyCopy("The pin will move to this photo.")
                    if (!inAlbum && !adding && t.album.byDate) {
                        val next = if (local) t.album.copy(moments = t.album.moments.toMutableList().apply {
                            set(t.slot, Moment(listOf(frame)))
                        }) else t.album.swap(t.slot, active)
                        val target = next.order.indexOf(t.slot)
                        if (target != position) BodyCopy("This will move to photo ${target + 1} in date order.", true)
                    }
                    val reason = frame.comparisonReason(inAlbum, pinned)
                    if (reason.isNotBlank()) BodyCopy(reason, true)
                    if (!local && inAlbum && !held) EditActions(t, position, pick, pinned, ready)
                    if (local) Link("Choose another photo") { t.back() }
                    else if (order.size > 1) FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        if (position > 0) Link("Previous") { t.open(order[position - 1]) }
                        if (position < order.lastIndex) Link("Next") { t.open(order[position + 1]) }
                        else if (!inAlbum) Link("Back to album") { t.back() }
                    }
                    if (rail && height < 144.dp) commit()
                }
                if (!rail || height >= 144.dp) Box(Modifier.widthIn(max = 440.dp).padding(vertical = 8.dp)) { commit() }
            }
        }
    }
    zoom?.let { Enlarged(it) { zoom = null } }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable private fun EditActions(t: Trip, position: Int, photo: Photo, pinned: Boolean, ready: Boolean) {
    val count = t.album.moments.size
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.Center) {
        Command(if (pinned) "Unpin photo" else "Pin to album", enabled = pinned || ready) { t.togglePin() }
        if (ready) CoverAction(t, photo)
        Link("Choose another photo") { t.editor.browsing = true }
        if (!t.album.byDate) {
            if (position > 0) Link("Move earlier") { t.move(position, position - 1) }
            if (position + 1 < count) Link("Move later") { t.move(position, position + 1) }
        }
        if (!pinned && count > 1) Link("Remove from album") { t.remove() }
    }
}

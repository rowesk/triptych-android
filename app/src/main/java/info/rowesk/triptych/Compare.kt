package info.rowesk.triptych

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.*

@Composable private fun Options(t: Trip, moment: Moment) {
    val choices = moment.frames
    if (choices.size < 2) {
        BodyCopy("No alternatives in this review.", true)
        return
    }
    val strip = rememberLazyListState()
    val count = choices.size - 1
    val alternatives = pluralStringResource(R.plurals.editor_alternatives, count, count)
    Text(if (t.choice == moment.choice) "Current pick · $alternatives"
         else "Previewing ${t.choice + 1} of ${choices.size} · $alternatives",
        Modifier.semantics { liveRegion = LiveRegionMode.Polite }, fontWeight = Bold)
    LaunchedEffect(t.choice) {
        val item = strip.layoutInfo.visibleItemsInfo.firstOrNull { it.index == t.choice }
        if (item == null || item.offset + item.size > strip.layoutInfo.viewportEndOffset || item.offset < 0)
            strip.scrollToItem(t.choice)
    }
    LazyRow(state = strip, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
        itemsIndexed(choices) { index, frame ->
            val current = index == moment.choice
            val active = t.choice == index
            Box(Modifier.size(88.dp).clip(Soft).border(3.dp, if (active) Blue else Stone, Soft)
                .clickable { t.choice = index }.padding(4.dp).semantics {
                    contentDescription = if (current) "Current pick" else "Preview option ${index + 1}"
                    selected = active
                    stateDescription = frame.photo.whenTaken()
                }) {
                Picture(frame.photo, Modifier.fillMaxSize().clip(Soft), fit = true)
                if (current) Badge("Pick", Modifier.align(Alignment.BottomCenter), false)
                if (active) Badge("${index + 1}", Modifier.align(Alignment.TopStart))
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable private fun Details(t: Trip, moment: Moment, showPick: Boolean, paired: Boolean, toggle: () -> Unit) {
    val order = t.album.order
    val pos = order.indexOf(t.slot)
    val frame = moment.frames[t.choice]
    val pinned = moment.pick.photo.uri in t.editor.pins
    val preview = t.choice != moment.choice
    Options(t, moment)
    if (preview) {
        if (!paired) Link(if (showPick) "Show preview" else "Show current pick", toggle)
        BodyCopy("Current pick · ${moment.pick.photo.whenTaken()}", true)
        Text("Preview · ${frame.photo.whenTaken()}", fontWeight = Bold)
        if (t.album.byDate) {
            val target = t.album.swap(t.slot, t.choice).order.indexOf(t.slot)
            if (target != pos) BodyCopy("This will move to photo ${target + 1} in date order.", true)
        }
    } else BodyCopy(frame.photo.whenTaken(), true)
    Text(if (showPick) moment.pick.reason else frame.reason)
    if (pinned) BodyCopy("Unpin this photo to replace or remove it.", true)
    if (!preview) {
        var more by remember { mutableStateOf(false) }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Link(if (pinned) "Unpin photo" else "Pin to album") { t.togglePin() }
            if (!pinned || (!t.album.byDate && order.size > 1))
                Link(if (more) "Fewer options" else "More options") { more = !more }
        }
        if (more) {
            if (!pinned) Action("Choose another photo", secondary = true) { t.editor.browsing = true }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                if (!t.album.byDate) {
                    if (pos > 0) Link("Move earlier") { t.move(pos, pos - 1) }
                    if (pos < order.lastIndex) Link("Move later") { t.move(pos, pos + 1) }
                }
                if (!pinned && order.size > 1) Link("Remove from album") { t.remove() }
            }
        }
    } else Link("Return to current pick") { t.choice = moment.choice }
    if (order.size > 1) FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.Center) {
        Link("Previous") { t.navigatePhoto(order[(pos + order.size - 1) % order.size]) }
        Link("Next") { t.navigatePhoto(order[(pos + 1) % order.size]) }
    }
}

@Composable fun Compare(t: Trip) {
    if (t.editor.browsing) {
        LocalPicker(t)
        return
    }
    val moment = t.album.moments.getOrNull(t.slot) ?: return
    val frame = moment.frames.getOrNull(t.choice) ?: return
    val preview = t.choice != moment.choice
    val pinned = moment.pick.photo.uri in t.editor.pins
    var zoom by remember(t.slot) { mutableStateOf<Photo?>(null) }
    var showPick by remember(t.slot, t.choice) { mutableStateOf(false) }
    val photo = if (showPick) moment.pick.photo else frame.photo
    var available by remember(photo) { mutableStateOf<Boolean?>(null) }
    val order = t.album.order
    val position = order.indexOf(t.slot) + 1
    val image: @Composable (Modifier) -> Unit = { modifier ->
        Box(modifier.clip(Soft).clickable { zoom = photo }) {
            Picture(photo, Modifier.fillMaxSize(), 1400, true, "Enlarge photo",
                onAvailability = { available = it })
            val mark = if (showPick) "Current pick" else if (preview) "Preview" else "$position of ${order.size}"
            Badge(mark, Modifier.align(Alignment.TopStart).padding(8.dp), false)
            Badge("Enlarge", Modifier.align(Alignment.BottomEnd).padding(8.dp), false)
        }
    }
    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        key(t.slot) {
            BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
                val paired = preview && !showPick && maxWidth >= 680.dp
                val wide = !paired && (maxWidth >= 640.dp || (maxWidth >= 480.dp && maxWidth > maxHeight))
                val height = (maxHeight * .43f).coerceIn(124.dp, 480.dp)
                val details: @Composable ColumnScope.() -> Unit = {
                    if (paired) {
                        Row(Modifier.fillMaxWidth().height(height), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Box(Modifier.weight(1f).fillMaxHeight().clip(Soft).clickable { zoom = moment.pick.photo }) {
                                Picture(moment.pick.photo, Modifier.fillMaxSize(), 1200, true, "Enlarge current pick")
                                Badge("Current pick", Modifier.align(Alignment.TopStart).padding(8.dp), false)
                            }
                            image(Modifier.weight(1f).fillMaxHeight())
                        }
                    } else if (!wide) image(Modifier.fillMaxWidth().height(height))
                    if (available == false) BodyCopy("Photo unavailable. Restore access or choose another photo.", true)
                    Details(t, moment, showPick, paired) { showPick = !showPick }
                }
                Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    if (wide) image(Modifier.weight(1f).fillMaxHeight())
                    Column(Modifier.weight(1f).verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(8.dp), content = details)
                }
            }
        }
        Box(Modifier.padding(vertical = 8.dp)) {
            Action(when {
                !preview && available == false -> "Back to selection"
                !preview -> "Keep this photo"
                showPick -> "Show preview"
                available == false -> "Preview unavailable"
                pinned -> "Unpin before replacing"
                else -> "Use this photo"
            }, if (preview) showPick || (!pinned && available == true) else available != null) {
                when {
                    !preview && available == false -> t.back()
                    showPick -> showPick = false
                    else -> t.choose()
                }
            }
        }
    }
    zoom?.let { Enlarged(it) { zoom = null } }
    if (t.editor.navigatingTo != null) AlertDialog(
        onDismissRequest = { t.editor.navigatingTo = null },
        title = { Text("Leave this preview?") },
        text = { Text("Your current pick will stay in the selection.") },
        dismissButton = { Link("Keep comparing") { t.editor.navigatingTo = null } },
        confirmButton = { Link("Discard preview") { t.discardPreview() } }
    )
}

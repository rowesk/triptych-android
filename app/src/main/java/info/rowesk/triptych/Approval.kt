package info.rowesk.triptych

import android.app.DatePickerDialog
import android.graphics.BitmapFactory
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.ui.platform.testTag
import androidx.core.net.toUri
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.*
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.*
import java.time.LocalDate

internal enum class ViewGroup(val label: String) {
    PREVIEWS("All previews"), APPROVED("Approved only"), EXCLUDED("Excluded"),
    SKIPPED("Skipped"), DUPLICATES("Duplicates"), UNREADABLE("Unreadable"),
    FOUND("Found"), READABLE("Readable"), PRIVATE("Possibly private"),
    CHANGED("Changed"), SIMILAR("Similar takes"), PINNED("Pinned"), UNDATED("Date unknown")
}

private class ApprovalGroups(t: Trip) {
    val sourceNumbers = t.imports.sources.mapIndexed { index, photo -> photo.uri to index + 1 }.toMap()
    val previews = t.previews.associateBy { it.photo.uri }
    val reasons = t.imports.skipped.associate { it.photo.uri to it.reason }
    val unreadable = t.imports.unreadable.mapTo(hashSetOf()) { it.uri }
    private val all = t.imports.sources
    private val prepared = t.previews.map { it.photo }
    private val groups = mapOf(
        ViewGroup.PREVIEWS to prepared,
        ViewGroup.APPROVED to prepared.filterNot { it.uri in t.excluded },
        ViewGroup.EXCLUDED to all.filter { it.uri in t.excluded },
        ViewGroup.SKIPPED to t.imports.skipped.map { it.photo },
        ViewGroup.DUPLICATES to t.imports.duplicates,
        ViewGroup.UNREADABLE to t.imports.unreadable,
        ViewGroup.FOUND to all,
        ViewGroup.READABLE to all.filterNot { it.uri in unreadable },
        ViewGroup.PRIVATE to all.filter { it.uri in t.imports.sensitive },
        ViewGroup.CHANGED to all.filter { it.uri in t.imports.changed },
        ViewGroup.SIMILAR to all.filter { it.uri in t.imports.similar },
        ViewGroup.PINNED to all.filter { it.uri in t.imports.pins },
        ViewGroup.UNDATED to all.filterNot { it.knownDate }
    )
    operator fun get(group: ViewGroup) = groups.getValue(group)
}

@Composable
internal fun ApprovalDialog(close: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    Dialog(close, DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.widthIn(max = 540.dp).fillMaxWidth().safeDrawingPadding().padding(10.dp), shape = Soft) {
            Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp), content = content)
        }
    }
}

@Composable
private fun ExactPreview(preview: Preview, modifier: Modifier, opened: (ByteArray) -> Unit = {}) {
    // Never substitute a cached original for the JPEG the provider would receive.
    var image by remember(preview) { mutableStateOf<ImageBitmap?>(null) }
    var failed by remember(preview) { mutableStateOf(false) }
    LaunchedEffect(preview) {
        val decoded = withContext(photoDecoder) {
            runCatching {
                val bytes = preview.jpeg
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap()?.let { it to bytes }
            }.getOrNull()
        }
        image = decoded?.first
        failed = decoded == null
        if (decoded != null) opened(decoded.second)
    }
    Box(modifier.background(Color.Black), contentAlignment = Alignment.Center) {
        image?.let { Image(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.Fit) }
        if (failed) Text("Preview unavailable", color = Color.White)
    }
}

@Composable
private fun InspectPhoto(t: Trip, groups: ApprovalGroups, photo: Photo, close: () -> Unit) {
    val uri = photo.uri
    val preview = groups.previews[uri]
    val excluded = uri in t.excluded
    val pinned = uri in t.imports.pins
    var bytes by remember(preview) { mutableStateOf<ByteArray?>(null) }
    var zoom by remember { mutableStateOf(false) }
    var date by remember { mutableStateOf(false) }
    var details by remember { mutableStateOf(false) }
    if (uri in groups.unreadable) {
        val replacement = rememberLauncherForActivityResult(PickVisualMedia()) { chosen ->
            if (chosen != null) {
                close()
                t.replaceUnreadable(photo, chosen)
            }
        }
        ApprovalDialog(close) {
            Title("Can’t open ", "this photo", 30)
            FileIdentity(t, photo, groups.sourceNumbers.getValue(uri))
            BodyCopy("The original may be missing, damaged or offline. Check access or download it, then try again.")
            Action("Try again") { close(); t.retryUnreadable(photo) }
            Action("Choose replacement", secondary = true) {
                runCatching { replacement.launch(PickVisualMediaRequest(PickVisualMedia.ImageOnly)) }
                    .onFailure { close(); t.error = "Could not open the photo picker." }
            }
            Link("Close", close)
        }
        return
    }
    Dialog(close, DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.widthIn(max = 640.dp).fillMaxSize().safeDrawingPadding().padding(8.dp), shape = Soft) {
            Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Link("Close", close)
                    Link("Details") { details = true }
                }
                val frame = Modifier.fillMaxWidth().weight(1f).focusRing()
                if (preview != null) {
                    ExactPreview(preview, frame.clickable(enabled = bytes != null, onClickLabel = "Enlarge") { zoom = true }
                        .semantics { contentDescription = "Complete photo preview" }) {
                        bytes = it
                        t.imports.inspected = t.imports.inspected + preview.digest
                    }
                } else {
                    val load = loadPhoto(photo, 900)
                    LoadedPicture(load, frame.clickable(enabled = load?.bitmap != null,
                        onClickLabel = "Enlarge") { zoom = true }, true, "Local photo")
                }
                Text(photo.whenTaken(), Modifier.fillMaxWidth().heightIn(max = 64.dp).verticalScroll(rememberScrollState()),
                    fontWeight = Bold, style = MaterialTheme.typography.bodyMedium)
                if (excluded) Action("Restore photo") { close(); t.toggleExclusion(photo) }
                else Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.weight(1f)) {
                        Action(if (pinned) "Unpin" else "Pin to album") { close(); t.toggleFavourite(photo) }
                    }
                    Command("Leave out", Modifier.weight(1f)) { close(); t.toggleExclusion(photo) }
                }
            }
        }
    }
    if (details) ApprovalDialog({ details = false }) {
        FileIdentity(t, photo, groups.sourceNumbers.getValue(uri))
        if (preview != null) {
            BodyCopy("Preview on this phone · ${preview.width} × ${preview.height} px")
            BodyCopy("The original can contain more detail, colour or motion.", true)
        } else BodyCopy(groups.reasons[uri] ?: "This looks like a duplicate. Pin it to use this copy instead.")
        if (photo.captureTime == null) Link("Assign a day for this trip") { date = true }
        Link("Done") { details = false }
    }
    if (zoom) {
        if (preview == null) Enlarged(photo) { zoom = false }
        else bytes?.let { EnlargedPreview(it, "Photo preview") { zoom = false } }
    }
    if (date) {
        val context = LocalContext.current
        DisposableEffect(photo) {
            val initial = t.from
            val picker = DatePickerDialog(context, { _, year, month, day ->
                close()
                t.assignDay(photo, LocalDate.of(year, month + 1, day))
            }, initial.year, initial.monthValue - 1, initial.dayOfMonth)
            picker.setOnDismissListener { date = false }
            picker.show()
            onDispose {
                picker.setOnDismissListener(null)
                picker.dismiss()
            }
        }
    }
}

internal data class ApprovalChange(
    val photo: Photo, val previousPins: Set<String>, val message: String, val leftOut: Boolean = false
)

private fun Trip.toggleExclusion(photo: Photo) {
    val pins = imports.pins
    exclude(photo)
    imports.approvalChange = if (imports.pins != pins)
        ApprovalChange(photo, pins, "Left out and unpinned", leftOut = true) else null
}

private fun Trip.toggleFavourite(photo: Photo) {
    val message = when {
        photo.uri in imports.pins -> "Unpinned this photo"
        imports.duplicates.any { it.uri == photo.uri } -> "Pinned this copy instead"
        photo.uri !in imports.shortlist && imports.shortlist.size >= MAX_PHOTOS ->
            "Pinned this photo in place of an unpinned one"
        else -> "Pinned this photo"
    }
    imports.approvalChange = ApprovalChange(photo, imports.pins, message)
    pin(photo)
}

private fun Trip.undo(change: ApprovalChange) {
    imports.approvalChange = null
    if (change.leftOut) {
        exclude(change.photo)
        imports.pins = change.previousPins
        rememberImport()
    } else {
        val previous = change.previousPins - imports.pins
        pin(imports.sources.firstOrNull { it.uri in previous } ?: change.photo)
    }
}

@Composable
private fun ScopeChoice(t: Trip, shortCount: Int, allCount: Int) {
    if (shortCount == allCount) return
    Column(Modifier.selectableGroup()) {
        for (all in listOf(false, true)) {
            val chosen = t.imports.includeSkipped == all
            val label = if (all) "All eligible · ${photoCount(allCount)}"
                else "Shortlist only · ${photoCount(shortCount)}"
            Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).focusRing()
                .selectable(chosen, role = Role.RadioButton) {
                    if (!chosen) {
                        t.imports.includeSkipped = all
                        t.rememberImport()
                    }
                }, verticalAlignment = Alignment.CenterVertically) {
                RadioButton(chosen, null, Modifier.padding(end = 10.dp))
                Text(label, fontWeight = if (chosen) Bold else null)
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun Approval(t: Trip, addMore: () -> Unit) {
    val imports = t.imports
    val groups = remember(t.previews, t.excluded, imports.sources, imports.skipped, imports.pins,
        imports.unreadable, imports.duplicates, imports.changed, imports.similar, imports.sensitive) {
        ApprovalGroups(t)
    }
    val approved = groups[ViewGroup.APPROVED].size
    val privateCount = groups[ViewGroup.PRIVATE].size
    val changed = groups[ViewGroup.CHANGED].size
    val unreadable = groups[ViewGroup.UNREADABLE].size
    val (short, all) = remember(groups, imports.blocked, imports.eligible, imports.digests, imports.shortlist) {
        t.localPool(false) to t.localPool(true)
    }
    val pool = if (imports.includeSkipped) all else short
    val localCount = pool.size
    val localIds = remember(pool) { pool.mapTo(hashSetOf()) { it.photo.uri } }
    val pins = imports.pins.size
    val target = minOf(imports.target, localCount)
    var group by imports::approvalGroup
    var filters by remember { mutableStateOf(false) }
    var inspecting by rememberSaveable { mutableStateOf<String?>(null) }
    val current = group
    val photos = groups[current]
    val change = imports.approvalChange?.takeIf { it.previousPins != imports.pins }
    fun changePreviews() {
        group = ViewGroup.PREVIEWS
        t.fullReview(!imports.full)
    }
    val quote = if (BuildConfig.CLOUD_AVAILABLE && t.hasKey && approved > 0)
        key(t.previews, t.excluded, t.provider, imports.target, t.reviewState.revision) {
            val items = remember { t.selected }
            produceState<ReviewQuote?>(null) {
                value = withContext(Dispatchers.Default) { t.reviewQuote(items) }
            }.value
        } else null
    var confirm by remember(quote) { mutableStateOf(false) }
    if (confirm && quote != null) ReviewConsent(t, quote, { confirm = false },
        { confirm = false; changePreviews() }, { confirm = false; group = ViewGroup.APPROVED })
    var replace by remember { mutableStateOf(false) }
    if (replace) AlertDialog(
        onDismissRequest = { replace = false },
        title = { Text("Replace ${t.draftTitle}?") },
        text = { Text("This replaces your unfinished work. Albums saved in Triptych and Gallery stay in place.") },
        confirmButton = { Link("Replace selection") { replace = false; t.pickOnDevice() } },
        dismissButton = { Link("Cancel") { replace = false } }
    )
    @Composable fun pickButton() {
        val label = when {
            localCount == 0 -> "No photos available"
            current != ViewGroup.PREVIEWS -> "Choose from ${photoCount(localCount)}"
            localCount == 1 -> "Use this photo"
            else -> "Suggest ${photoCount(target)}"
        }
        Action(label, target > 0 && pins <= target) {
            if (t.needsReplace) replace = true else t.pickOnDevice()
        }
    }

    BoxWithConstraints(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        val scale = LocalDensity.current.fontScale
        val narrow = maxWidth < 300.dp * scale
        val fixed = maxHeight >= 210.dp * scale
        Column {
            if (change != null) {
                Row(Modifier.fillMaxWidth().background(Sky, Soft).padding(horizontal = 10.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Text(change.message, Modifier.weight(1f).heightIn(max = 88.dp).verticalScroll(rememberScrollState())
                        .semantics { liveRegion = LiveRegionMode.Polite }, style = MaterialTheme.typography.bodyMedium)
                    Link("Undo") { t.undo(change) }
                }
            }
            // Replace the entire lazy composition on a filter switch. Changing just
            // its scroll state can leave the previous interval list interactive.
            // The final restore also replaces the scrolled grid with a fresh empty state.
            key(current, photos.isEmpty()) {
                val grid = rememberLazyGridState()
                val scrolled by remember { derivedStateOf { grid.firstVisibleItemIndex > 0 } }
                LazyVerticalGrid(if (narrow) GridCells.Fixed(1) else PhotoCells(148.dp, photos.size),
                    Modifier.weight(1f).testTag("approval-grid"), state = grid,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    item(span = { GridItemSpan(maxLineSpan) }) {
                        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text("Choose from ${photoCount(localCount)} on this phone",
                                Modifier.semantics { heading(); liveRegion = LiveRegionMode.Polite }, fontWeight = Bold)
                            if (imports.sources.size > t.previews.size) {
                                BodyCopy("${imports.sources.size} found · ${t.previews.size} previews prepared", true)
                            }
                            ScopeChoice(t, short.size, all.size)
                            when {
                                localCount == 0 -> BodyCopy("Restore a photo or choose manually.", true)
                                pins > imports.target -> BodyCopy("You pinned $pins. Set the album size to at least $pins or unpin a photo.")
                                pins > 0 -> BodyCopy("${photoCount(target)} total, including $pins pinned.", true)
                                localCount > 1 -> BodyCopy("Tap a photo to pin it. Untick it to leave it out.", true)
                            }
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                if (localCount > 1 || pins > imports.target) AlbumSize(t, pool)
                                if (localCount <= 1) RailLink("Add more photos", addMore)
                                Link("More options") { filters = true }
                            }
                            if (t.temporaryAccess) BodyCopy("Keep Triptych open until you save. Android only gave temporary access to some photos.", true)
                            if (privateCount > 0 && current != ViewGroup.PRIVATE)
                                RailLink(pluralStringResource(R.plurals.approval_private, privateCount, privateCount)) { group = ViewGroup.PRIVATE }
                            if (changed > 0 && current != ViewGroup.CHANGED)
                                RailLink(pluralStringResource(R.plurals.approval_changed, changed, changed)) { group = ViewGroup.CHANGED }
                            if (unreadable > 0 && current != ViewGroup.UNREADABLE)
                                RailLink("Unreadable · $unreadable") { group = ViewGroup.UNREADABLE }
                            if (quote != null) {
                                BodyCopy("Paid review uses only the $approved approved previews.", true)
                                ReviewRecovery(t, quote)
                                if (!quote.finished) Link("Review with ${t.provider.title}") { confirm = true }
                            }
                            if (narrow || !fixed) Link("Choose manually") { t.startManual() }
                            val heading = if (current == ViewGroup.PRIVATE && privateCount > 0)
                                pluralStringResource(R.plurals.approval_private, privateCount, privateCount)
                                else "${current.label} · ${photos.size}"
                            Text(heading, Modifier.semantics { heading() }, fontWeight = Bold)
                            if (photos.isEmpty()) BodyCopy(if (current == ViewGroup.CHANGED)
                                "All changes reviewed" else "No photos in this group.")
                            else when (current) {
                                ViewGroup.PRIVATE -> BodyCopy("These filenames suggest screenshots or documents. Leave out anything private. Other photos can be sensitive too.", true)
                                ViewGroup.CHANGED -> BodyCopy("These photos changed since the last scan. Check each one before restoring it.", true)
                                ViewGroup.SIMILAR -> BodyCopy("These may show the same scene. Pin the take you want to keep.", true)
                                ViewGroup.UNREADABLE -> BodyCopy("Open a photo to retry it or choose a replacement.", true)
                                ViewGroup.DUPLICATES -> BodyCopy("These match other previews. Pin a copy to use it instead.", true)
                                ViewGroup.SKIPPED -> BodyCopy("Pin a photo to put it on the shortlist. It can replace an unpinned photo.", true)
                                else -> Unit
                            }
                            if (current != ViewGroup.PREVIEWS) RailLink("Show all previews") { group = ViewGroup.PREVIEWS }
                        }
                    }
                    itemsIndexed(photos, key = { _, photo -> photo.uri }) { index, photo ->
                        ApprovalTile(t, groups, photo, index + 1, photos.size, photo.uri in localIds, narrow) {
                            inspecting = photo.uri
                        }
                    }
                    if (!fixed) item(span = { GridItemSpan(maxLineSpan) }) { pickButton() }
                }
                if (fixed) Row(Modifier.fillMaxWidth().padding(vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.weight(1f)) { pickButton() }
                    if (scrolled) Link("Filter") { filters = true }
                    else if (!narrow) Link("Choose manually") { t.startManual() }
                }
            }
        }
    }
    if (filters) ApprovalDialog({ filters = false }) {
        Title("Your ", "photos", 30)
        if (localCount > 1) Action("Add more photos", secondary = true) { filters = false; addMore() }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (BuildConfig.CLOUD_AVAILABLE) Link("AI settings") { filters = false; t.addKey(Step.APPROVE) }
            Link("Change dates") { filters = false; t.go(Step.DATES) }
            if (imports.full || imports.skipped.isNotEmpty()) {
                Link(if (imports.full) "Use the shortlist" else "Prepare all eligible previews") {
                    filters = false
                    changePreviews()
                }
            }
        }
        Label("Filter photos")
        BodyCopy("A photo can appear in several groups. Filtering only changes what you see.", true)
        val details = imports.skipped.isNotEmpty() || imports.duplicates.isNotEmpty() || unreadable > 0
        ViewGroup.entries.forEach { option ->
            val count = groups[option].size
            if (option == ViewGroup.FOUND && details) Label("Scan details")
            if (option in listOf(ViewGroup.FOUND, ViewGroup.READABLE) && !details) return@forEach
            if (count > 0 || option == ViewGroup.PREVIEWS) {
                TextButton({ filters = false; group = option }, Modifier.fillMaxWidth().heightIn(min = 48.dp)
                    .semantics { selected = option == current }) {
                    Text(option.label, Modifier.weight(1f), fontWeight = Bold)
                    Text(count.toString())
                }
            }
        }
        Link("Close") { filters = false }
    }
    if (inspecting != null) photos.firstOrNull { it.uri == inspecting }?.let { photo ->
        key(photo.uri) { InspectPhoto(t, groups, photo) { inspecting = null } }
    }
}

@Composable
private fun FileIdentity(t: Trip, photo: Photo, source: Int) {
    val name by produceState<String?>(null, photo.uri) {
        value = withContext(Dispatchers.IO) {
            runCatching {
                t.resolver.query(photo.uri.toUri(), arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
                    if (it.moveToFirst()) it.getString(0)?.substringAfterLast('/')?.takeIf(String::isNotBlank) else null
                }
            }.getOrNull()
        }
    }
    if (name != null) Text(name.orEmpty(), fontWeight = Bold)
    BodyCopy("Photo $source · ${photo.whenTaken()}", true)
}

@Composable
private fun ApprovalTile(
    t: Trip, groups: ApprovalGroups, photo: Photo, number: Int, count: Int, available: Boolean,
    narrow: Boolean, inspect: () -> Unit
) {
    val uri = photo.uri
    val source = groups.sourceNumbers[uri] ?: number
    val preview = groups.previews[uri]
    val unreadable = uri in groups.unreadable
    val included = uri !in t.excluded
    val status = when {
        unreadable -> "Unreadable"
        !included -> "Left out"
        uri in t.imports.pins -> "Must keep"
        available -> "Available"
        uri !in groups.reasons && preview == null -> "Duplicate"
        else -> "Outside shortlist"
    }
    val identity = "$number of $count, source $source, ${photo.whenTaken()}"
    val inspectLabel = if (preview == null) "Inspect local photo $number" else "Inspect preview $number"
    @Composable fun picture(modifier: Modifier) {
        val frame = modifier.testTag("approval-photo-$source").focusRing()
            .clickable(onClickLabel = "Inspect", onClick = inspect)
            .semantics {
                contentDescription = inspectLabel
                stateDescription = "$identity, $status"
            }
        when {
            unreadable -> Box(frame.padding(6.dp).verticalScroll(rememberScrollState()), contentAlignment = Alignment.Center) {
                Column { FileIdentity(t, photo, source) }
            }
            preview != null -> ExactPreview(preview, frame)
            else -> Box(frame) { Picture(photo, Modifier.fillMaxSize(), fit = true) }
        }
    }
    @Composable fun caption(modifier: Modifier) {
        if (preview == null) {
            Text(status, modifier.padding(8.dp), style = MaterialTheme.typography.bodyMedium)
        } else {
            Row(modifier.heightIn(min = 48.dp).focusRing()
                .toggleable(included, role = Role.Checkbox) { t.toggleExclusion(photo) }
                .semantics {
                    contentDescription = "Preview $number"
                    stateDescription = "$identity, $status"
                }.padding(horizontal = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Checkbox(included, null)
                Text(status, Modifier.padding(start = 6.dp), style = MaterialTheme.typography.bodyMedium,
                    fontWeight = Bold, color = if (included) Blue else Ink)
            }
        }
    }
    val tile = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Stone)
    if (narrow && !unreadable) {
        Row(tile, verticalAlignment = Alignment.CenterVertically) {
            picture(Modifier.size(88.dp))
            caption(Modifier.weight(1f))
        }
    } else {
        Column(tile) {
            picture(Modifier.fillMaxWidth().photoFrame(count, 1f))
            caption(Modifier.fillMaxWidth())
        }
    }
}

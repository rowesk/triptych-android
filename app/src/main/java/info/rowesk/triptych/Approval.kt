package info.rowesk.triptych

import android.app.DatePickerDialog
import android.graphics.BitmapFactory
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

private enum class ViewGroup(val label: String) {
    PREVIEWS("All previews"), APPROVED("Approved only"), EXCLUDED("Excluded"),
    SKIPPED("Skipped"), DUPLICATES("Duplicates"), UNREADABLE("Unreadable"),
    FOUND("Found"), READABLE("Readable"), PRIVATE("Possibly private"),
    CHANGED("Changed"), SIMILAR("Similar takes"), PINNED("Pinned"), UNDATED("Date unknown")
}

private class ApprovalGroups(t: Trip) {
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
        ViewGroup.UNDATED to all.filter { it.time <= 0 }
    )
    operator fun get(group: ViewGroup) = groups.getValue(group)
}

@Composable
internal fun Approval(t: Trip, addMore: () -> Unit) {
    val imports = t.imports
    val groups = remember(t.previews, t.excluded, imports.sources, imports.skipped, imports.pins,
        imports.unreadable, imports.duplicates, imports.changed, imports.similar, imports.sensitive) {
        ApprovalGroups(t)
    }
    val approved = groups[ViewGroup.APPROVED].size
    val excluded = groups[ViewGroup.EXCLUDED].size
    val skipped = groups[ViewGroup.SKIPPED].size
    var includeSkipped by rememberSaveable { mutableStateOf(true) }
    val localPool = remember(groups, imports.blocked, imports.eligible, imports.digests) {
        imports.localCandidates(groups[ViewGroup.APPROVED].mapTo(hashSetOf()) { it.uri },
            t.excluded, true)
    }
    val extra = localPool.count { it.photo.uri !in groups.previews }
    val localCount = if (imports.measured.isEmpty()) approved
        else localPool.size - if (includeSkipped) 0 else extra
    val privateCount = groups[ViewGroup.PRIVATE].size
    val changed = groups[ViewGroup.CHANGED].size
    var group by rememberSaveable { mutableStateOf(ViewGroup.PREVIEWS) }
    var filters by remember { mutableStateOf(false) }
    var inspect by remember { mutableStateOf<Photo?>(null) }
    val photos = groups[group]
    val grid = key(group) { rememberLazyGridState() }

    fun changeScope() {
        group = ViewGroup.PREVIEWS
        t.fullReview(!imports.full)
    }
    val quote = if (BuildConfig.CLOUD_AVAILABLE && t.hasKey && approved > 0)
        key(t.previews,t.excluded,t.provider,imports.target,t.reviewState.revision) {
            val items = remember { t.selected }
            produceState<ReviewQuote?>(null) {
                value = withContext(Dispatchers.Default) { t.reviewQuote(items) }
            }.value
        } else null
    var confirm by remember(quote) { mutableStateOf(false) }
    if (confirm && quote != null) ReviewConsent(t, quote, { confirm = false },
        { confirm = false; changeScope() }, { confirm = false; group = ViewGroup.APPROVED })
    var replace by remember { mutableStateOf(false) }
    if (replace) AlertDialog(
        onDismissRequest = { replace = false },
        title = { Text("Replace your selection?") },
        text = { Text("This replaces your editable picks. Saved albums stay in Gallery.") },
        confirmButton = { Link("Replace selection") { replace = false; t.pickOnDevice(includeSkipped) } },
        dismissButton = { Link("Cancel") { replace = false } }
    )
    @Composable fun pickButton() {
        Column {
            if (extra > 0) {
                Row(Modifier.fillMaxWidth().toggleable(includeSkipped, role = Role.Checkbox) {
                    includeSkipped = it
                }.heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(includeSkipped, null)
                    Text("Include ${photoCount(extra)} beyond the shortlist offline", Modifier.weight(1f))
                }
            }
            Action("Pick on this phone", localCount > 0) {
                if (t.hasDraft) replace = true else t.pickOnDevice(includeSkipped)
            }
            if (quote != null && !quote.finished) {
                Link("Review with ${t.provider.title}") { confirm = true }
            }
        }
    }

    BoxWithConstraints(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        // Keep the button in the scroll area when text or the error banner needs the space.
        val pinButton = maxHeight >= (if (extra > 0) 440.dp else 340.dp) * LocalDensity.current.fontScale
        Column {
            LazyVerticalGrid(PhotoCells(130.dp, photos.size), Modifier.weight(1f), state = grid,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)) {
                item(span = { GridItemSpan(maxLineSpan) }) {
                    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Label(if (imports.full) "02  /  Full review" else "02  /  Your shortlist")
                        Text(if (extra > 0) "${photoCount(localCount)} for offline selection"
                            else "$approved included · $excluded excluded",
                            Modifier.semantics { liveRegion = LiveRegionMode.Polite }, fontWeight = Bold)
                        AlbumSize(t, if (includeSkipped) localPool else null)
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(Modifier.weight(1f)) {
                                Link(if (group == ViewGroup.PREVIEWS) "Show groups" else group.label) { filters = true }
                            }
                            Box(Modifier.weight(1f)) { Link("Choose manually") { t.startManual() } }
                        }
                        if (localCount == 0) BodyCopy("Restore a preview or choose your own photos.", true)
                        else BodyCopy("Compare faces, scenes and sharpness offline. Tap a photo to inspect or pin it.", true)
                        if (t.temporaryAccess) BodyCopy("Android may ask you to choose some originals again if you leave. Keep this trip open until you save.", true)
                        if (privateCount > 0 && group != ViewGroup.PRIVATE)
                            Link(pluralStringResource(R.plurals.approval_private, privateCount, privateCount)) {
                                group = ViewGroup.PRIVATE
                            }
                        if (changed > 0 && group != ViewGroup.CHANGED)
                            Link(pluralStringResource(R.plurals.approval_changed, changed, changed)) {
                                group = ViewGroup.CHANGED
                            }
                        if (imports.full || skipped > 0) {
                            Link(if (imports.full) "Use the shortlist" else "Prepare all eligible previews") { changeScope() }
                        }
                        if (quote != null) {
                            BodyCopy("Paid review uses only the $approved approved previews.", true)
                            ReviewRecovery(t,quote)
                        }
                        if (BuildConfig.CLOUD_AVAILABLE) Link("AI settings") { t.addKey(Step.APPROVE) }
                        if (!pinButton) pickButton()
                        when (group) {
                            ViewGroup.PRIVATE -> Note("Check these photos", "Filenames suggest possible screenshots or documents. Exclude anything private. The check can miss sensitive photos.")
                            ViewGroup.CHANGED -> Note("Check the new preview", "These photos changed since the previous scan. Restore only the versions you want to keep.")
                            ViewGroup.SIMILAR -> BodyCopy("These photos may show the same scene, even on different days. Pin a take to keep it on the shortlist.")
                            ViewGroup.UNREADABLE -> BodyCopy("Download missing originals, reconnect storage or grant access, then add the photos again.")
                            ViewGroup.DUPLICATES -> BodyCopy("These photos match another small preview. Pin a copy to use it instead.")
                            ViewGroup.SKIPPED -> BodyCopy("Pin a photo to bring it back. If the shortlist is full, it takes an unpinned spot.")
                            else -> Unit
                        }
                        if (group != ViewGroup.PREVIEWS) Link("Show all previews") { group = ViewGroup.PREVIEWS }
                        if (photos.isEmpty()) BodyCopy("No photos in this group.")
                    }
                }
                itemsIndexed(photos, key = { _, photo -> photo.uri }) { index, photo ->
                    val uri = photo.uri
                    val preview = groups.previews[uri]
                    val status = when {
                        uri in groups.unreadable -> "Unreadable"
                        uri in t.excluded -> "Excluded"
                        preview == null -> groups.reasons[uri] ?: "Duplicate"
                        uri in imports.pins -> "Pinned"
                        else -> "Included"
                    }
                    val number = index + 1
                    Column(Modifier.clip(RoundedCornerShape(12.dp)).background(Stone)) {
                        val inspectLabel = if (preview == null) "Inspect local photo $number" else "Inspect preview $number"
                        val frame = Modifier.fillMaxWidth().photoFrame(photos.size, 1f)
                            .clickable(onClickLabel = "Inspect") { inspect = photo }
                            .semantics { contentDescription = inspectLabel }
                        if (preview != null) ExactPreview(preview, frame)
                        else if (uri in groups.unreadable) {
                            Box(frame, contentAlignment = Alignment.Center) {
                                BodyCopy("Photo $number\n${photo.time.caption()}", true)
                            }
                        } else Picture(photo, frame, fit = true)
                        if (preview == null) {
                            Text(status, Modifier.padding(8.dp), fontSize = 14.sp, lineHeight = 19.sp)
                        } else {
                            val included = uri !in t.excluded
                            Row(Modifier.fillMaxWidth().toggleable(included, role = Role.Checkbox) { t.exclude(photo) }
                                .semantics {
                                    contentDescription = "Preview $number"
                                    stateDescription = status
                                }.heightIn(min = 48.dp).padding(horizontal = 6.dp),
                                verticalAlignment = Alignment.CenterVertically) {
                                Checkbox(included, null)
                                Text(status, Modifier.padding(start = 6.dp), fontSize = 14.sp, lineHeight = 19.sp,
                                    fontWeight = Bold, color = if (included) Blue else Ink)
                            }
                        }
                    }
                }
            }
            if (pinButton) Box(Modifier.padding(vertical = 8.dp)) { pickButton() }
        }
    }

    if (filters) ApprovalDialog({ filters = false }) {
        Title("Your ", "photos", 30)
        BodyCopy("Groups can overlap. Skipped photos are outside the preview shortlist.", true)
        ViewGroup.entries.forEach { option ->
            val count = groups[option].size
            if (count > 0 || option == ViewGroup.PREVIEWS) {
                TextButton({ filters = false; group = option }, Modifier.fillMaxWidth().semantics { selected = option == group }) {
                    Text(option.label, Modifier.weight(1f), fontWeight = Bold)
                    Text(count.toString())
                }
            }
        }
        Action("Add more photos", secondary = true) { filters = false; addMore() }
        Action("Change dates", secondary = true) { filters = false; t.go(Step.DATES) }
        Link("Close") { filters = false }
    }
    inspect?.let { photo -> InspectPhoto(t, groups, photo) { inspect = null } }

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
    ApprovalDialog(close) {
        Link("Close") { close() }
        val frame = Modifier.fillMaxWidth().height(windowMetrics().height.dp * .58f)
        if (preview != null) {
            ExactPreview(preview, frame.clickable(enabled = bytes != null, onClickLabel = "Enlarge") { zoom = true }
                .semantics { contentDescription = "Complete photo preview" }) {
                bytes = it
                t.imports.inspected = t.imports.inspected + preview.digest
            }
            Text("${photo.time.caption()} · ${preview.width} × ${preview.height} px", fontWeight = Bold)
            if (bytes != null) Link("Enlarge preview") { zoom = true }
            BodyCopy("This is the complete still JPEG. The original can contain more detail, colour or motion.", true)
            Action(if (excluded) "Restore preview" else "Exclude preview") { close(); t.exclude(photo) }
        } else if (uri in groups.unreadable) {
            Text(photo.time.caption(), fontWeight = Bold)
            BodyCopy("Triptych couldn’t open this photo. Download it or check access, then add it again.")
            return@ApprovalDialog
        } else {
            Picture(photo, frame, 900, true, "Local photo")
            Text(photo.time.caption(), fontWeight = Bold)
            BodyCopy(groups.reasons[uri] ?: "This looks like a duplicate. Pin it to use this copy instead.")
            Action(if (excluded) "Remove exclusion" else "Exclude photo") { close(); t.exclude(photo) }
        }
        if (!excluded) {
            BodyCopy("Pin an approved photo to keep it in your album.", true)
            Action(if (pinned) "Unpin photo" else "Pin photo", secondary = true) { close(); t.pin(photo) }
        }
        if (photo.time <= 0) Link("Assign a day for this trip") { date = true }
    }
    if (zoom) bytes?.let { EnlargedPreview(it, "Photo preview") { zoom = false } }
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

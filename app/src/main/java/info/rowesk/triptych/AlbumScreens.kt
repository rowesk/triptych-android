package info.rowesk.triptych

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.provider.Settings
import android.text.format.Formatter
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

@Composable fun Name(t: Trip) {
    val album = t.album
    val photos = remember(album) { album.order.map { album.moments[it].pick.photo } }
    val focus = LocalFocusManager.current
    var dirty by remember(album) { mutableStateOf(false) }
    fun persistName() {
        if (dirty && t.album === album && !t.saving.started && t.remember()) dirty = false
    }
    LaunchedEffect(t.name) {
        delay(250)
        persistName()
    }
    DisposableEffect(album) { onDispose { persistName() } }
    val gallery = t.page == Step.GALLERY
    var folderName by rememberSaveable { mutableStateOf(t.name) }
    val input = if (gallery) folderName else t.name
    fun changeName(value: String) {
        if (gallery) folderName = value else {
            t.name = value
            dirty = true
        }
    }
    val trimmed = input.trim()
    val problem = nameFeedback(input)
    val access = originalAccess(t, photos)
    val saved = t.page == Step.ALBUM
    if (saved) {
        Label(if (t.inLibrary) "Saved in Triptych" else "Unsaved changes")
        Title(trimmed, size = 36)
    } else if (gallery) Title("Save to ", "Gallery", 38)
    else Title("Name your ", "album", 38)
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        t.coverPhoto()?.let { CoverPrint(t, it, Modifier.size(if (saved) 106.dp else 80.dp).clip(Soft)) }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            if (gallery) Text(pluralStringResource(R.plurals.save_copies, photos.size, photos.size), fontWeight = Bold)
            else {
                Text(photoCount(photos.size), fontWeight = Bold)
                BodyCopy("Triptych links to your originals. No photos are moved or copied.", true)
            }
        }
    }
    if (!saved) {
        val remaining = 120 - trimmed.toByteArray().size
        OutlinedTextField(input, ::changeName, Modifier.fillMaxWidth(), singleLine = true, shape = Soft,
            label = { Text(if (gallery) "Gallery folder name" else stringResource(R.string.save_name)) },
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = {
                if (input != trimmed) changeName(trimmed)
                focus.clearFocus()
                persistName()
            }),
            isError = problem != null, supportingText = if (problem == null && remaining > 20) null else ({
                Text(problem ?: pluralStringResource(R.plurals.save_remaining, remaining, remaining),
                    Modifier.semantics { liveRegion = LiveRegionMode.Polite })
            }))
        if (problem != null && trimmed.isNotEmpty()) {
            val proposal = proposedAlbumName(input)
            Action("Use “$proposal”", secondary = true) {
                changeName(proposal)
                persistName()
            }
        }
    }
    if (!gallery) {
        if (!saved || !t.inLibrary) {
            Action(if (t.libraryId == null) "Save album" else "Save changes", problem == null) {
                focus.clearFocus()
                persistName()
                t.saveAlbum()
            }
        }
        Action("View album", secondary = !saved) {
            focus.clearFocus()
            persistName()
            t.previewAlbum()
        }
        if (saved) Link("Edit album") { t.go(Step.RESULTS) }
        if (access.gaps.isNotEmpty()) {
            AccessRecovery(t, access, access.gaps)
        } else {
            ShareActions(t)
        }
        HorizontalDivider()
        Action("Save to Gallery", secondary = true) {
            focus.clearFocus()
            persistName()
            t.go(Step.GALLERY)
        }
        BodyCopy("Creates full-size copies in a new folder on your phone.", true)
        if (saved) Link("Done") { t.go(Step.WELCOME) }
        return
    }
    val space by key(photos, access.readable) {
        produceState<SpaceEstimate?>(null) {
            if (access.readable == true) value = withContext(Dispatchers.IO) { t.app.estimateSpace(photos) }
        }
    }
    val target by key(trimmed, problem, access.readable) {
        produceState<String?>(null) {
            if (problem == null) value = withContext(Dispatchers.IO) {
                runCatching { t.resolver.freeName(trimmed) }.getOrDefault("")
            }
        }
    }
    SideEffect { t.saving.previewedFolder = target.orEmpty() }
    if (problem == null) {
        when (val folder = target) {
            null -> BodyCopy("Checking folder name")
            "" -> BodyCopy("Can't check this name. Check phone storage or try a different name.")
            else -> {
                if (folder != trimmed) BodyCopy(stringResource(R.string.save_collision, folder))
                BodyCopy("$ALBUM_ROOT$folder", true)
            }
        }
    }
    if (access.readable == false) {
        AccessRecovery(t, access, photos.indices.toList())
        return
    }
    Action("View album", secondary = true) {
        focus.clearFocus()
        persistName()
        t.previewAlbum()
    }
    BodyCopy(stringResource(R.string.save_originals))
    if (photos.size > 1) BodyCopy(stringResource(R.string.save_order), true)
    space?.let { estimate ->
        val context = LocalContext.current
        val free = estimate.free?.let { Formatter.formatShortFileSize(context, it) }
        val required = Formatter.formatShortFileSize(context, estimate.required)
        val minimum = if (estimate.unknown > 0) "at least " else ""
        BodyCopy("Allow $minimum$required including spare space. " +
            if (free == null) "Free space unknown." else "$free available.", true)
        if (estimate.unknown > 0) BodyCopy(pluralStringResource(R.plurals.save_unknown, estimate.unknown, estimate.unknown), true)
        if (estimate.insufficient) Text("Free some space or go back and remove a photo.",
            color = MaterialTheme.colorScheme.error)
    } ?: BodyCopy("Checking originals and free space")
    Action(pluralStringResource(R.plurals.save_button, photos.size, photos.size),
        problem == null && !target.isNullOrEmpty() && space?.insufficient == false) {
        focus.clearFocus()
        t.saveMissing(previewedFolder = target, exportName = trimmed)
    }
}

private data class OriginalAccess(val readable: Boolean?, val gaps: List<Int>, val refresh: () -> Unit)

@Composable private fun originalAccess(t: Trip, photos: List<Photo>): OriginalAccess {
    var revision by remember { mutableIntStateOf(0) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle) {
        var away = false
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_PAUSE) away = true
            if (event == Lifecycle.Event.ON_RESUME && away) {
                revision++
                away = false
            }
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
    val checkAll = t.page == Step.ALBUM || t.page == Step.NAME
    val gaps by key(photos, revision, checkAll) {
        produceState<List<Int>?>(null) {
            value = withContext(Dispatchers.IO) {
                if (checkAll) photos.indices.filterNot { t.resolver.canReadAny(listOf(photos[it])) }
                else if (t.resolver.canReadAny(photos)) emptyList() else photos.indices.toList()
            }
        }
    }
    return OriginalAccess(gaps?.let { it.size < photos.size }, gaps.orEmpty()) { revision++ }
}

@Composable private fun AccessRecovery(t: Trip, access: OriginalAccess, gaps: List<Int>) {
    val context = LocalContext.current
    Note(pluralStringResource(R.plurals.save_access, gaps.size, gaps.size),
        "Check photo permissions or download missing originals, then check again. Your picks and album name stay here.")
    Action("Restore photo access") {
        runCatching {
            context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, "package:${context.packageName}".toUri()))
        }.onFailure { t.error = context.getString(R.string.find_settings_error) }
    }
    Action("Check again", secondary = true, onClick = access.refresh)
    if (gaps.size > 1) {
        Link(if (t.saving.showIndividual) "Hide individual photos" else "Check individual photos") {
            t.saving.showIndividual = !t.saving.showIndividual
        }
    }
    if (gaps.size == 1 || t.saving.showIndividual) Repairs(t, gaps)
}

private fun Context.copyText(label: String, value: String) {
    getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText(label, value))
}

@Composable private fun SavedFiles(t: Trip) {
    val context = LocalContext.current
    val path = "$ALBUM_ROOT${t.folder}"
    val state = t.saving
    BodyCopy(path, true)
    Link(stringResource(R.string.save_path)) { context.copyText("Album folder", path) }
    Link(stringResource(if (state.filesOpen) R.string.save_hide else R.string.save_files)) { state.filesOpen = !state.filesOpen }
    if (state.filesOpen) for ((position, uri) in t.copies.toSortedMap()) key(uri) {
        val n = position + 1
        val name = state.filenames[position].orEmpty()
        val format = name.substringAfterLast('.', "").uppercase().let { if (it == "WEBP") "WebP" else it }
        val focus = remember { FocusRequester() }
        Column {
            Row(Modifier.fillMaxWidth().focusRequester(focus).focusRing(Soft)
                .clickable(role = Role.Button) {
                    state.returnFile = position
                    t.viewPhoto(uri)
                }, horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                Picture(Photo(uri, 0), Modifier.size(72.dp).clip(Soft), 240, true)
                Column {
                    Text(listOf(n.toString().padStart(2, '0'), format).filter { it.isNotEmpty() }.joinToString(" · "), fontWeight = Bold)
                    BodyCopy(stringResource(R.string.save_view, n), true)
                }
            }
            if (name.isNotBlank()) Link("Copy filename for photo $n") { context.copyText("Photo $n", name) }
        }
        LaunchedEffect(uri) {
            if (position == state.returnFile) {
                state.returnFile = null
                focus.requestFocus()
            }
        }
    }
}

@Composable private fun RepairStrip(t: Trip) {
    val order = t.album.order
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val width = ((maxWidth - 24.dp) / 5).coerceIn(48.dp, 88.dp)
        LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            items(order.size) { index ->
                val label = when {
                    index in t.copies -> "Saved"
                    index in t.saving.omitted -> "Left out"
                    else -> "Missing"
                }
                Column(Modifier.width(width).semantics(mergeDescendants = true) {
                    stateDescription = label
                }, horizontalAlignment = Alignment.CenterHorizontally) {
                    val photo = t.copies[index]?.let { Photo(it, 0) } ?: t.album.moments[order[index]].pick.photo
                    Picture(photo, Modifier.size(width).clip(Soft), 200, true, "Photo ${index + 1}")
                    val mark = when {
                        index in t.copies -> ""
                        index in t.saving.omitted -> " −"
                        else -> " !"
                    }
                    Text("${index + 1}$mark", Modifier.clearAndSetSemantics { },
                        color = if (mark == " !") MaterialTheme.colorScheme.error else Ink,
                        style = MaterialTheme.typography.labelMedium)
                }
            }
        }
    }
}

@Composable private fun Repairs(t: Trip, gaps: List<Int>) {
    val state = t.saving
    val export = state.id
    var position by rememberSaveable(export) { mutableIntStateOf(-1) }
    val finder = rememberLauncherForActivityResult(PickVisualMedia()) { uri ->
        if (uri != null && position >= 0) t.relink(position, uri, export)
        position = -1
    }
    for (index in gaps) key(index) {
        val n = index + 1
        val original = t.pickAt(index)
        val omitted = index in state.omitted
        val reason = when {
            omitted -> "Left out by you."
            !state.started -> "Choose this original again to restore access."
            else -> state.problems[index] ?: "This photo hasn't been saved yet."
        }
        val record = state.receipts[index]
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            HorizontalDivider()
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                val thumbnail = if (record != null && reason == FileStatus.MOVED.reason)
                    Photo(record.uri, original.time) else original
                Picture(thumbnail, Modifier.size(84.dp).clip(Soft), 300, true)
                Column {
                    Text("Photo $n", Modifier.semantics { heading() }, fontWeight = Bold)
                    BodyCopy(original.caption(), true)
                }
            }
            BodyCopy(reason)
            if (state.mismatch == index) {
                val requester = remember { BringIntoViewRequester() }
                Text("This file doesn't match photo $n. Choose the same original or edit your picks.",
                    Modifier.bringIntoViewRequester(requester).semantics { liveRegion = LiveRegionMode.Assertive },
                    color = MaterialTheme.colorScheme.error)
                LaunchedEffect(requester) { requester.bringIntoView() }
            }
            if (omitted) {
                Action(stringResource(R.string.save_include, n), secondary = true) { t.leaveOut(index) }
            } else {
                if (state.started) {
                    Action(stringResource(if (record?.published == true) R.string.save_restore else R.string.save_retry_one, n),
                        secondary = true) { t.saveMissing(index) }
                    Link(if (state.repairOpen == index) "Hide options for photo $n" else "More options for photo $n") {
                        state.repairOpen = if (state.repairOpen == index) null else index
                    }
                }
                if (!state.started || state.repairOpen == index) {
                    if (record != null && reason == FileStatus.MOVED.reason) {
                        Link(stringResource(R.string.save_view_moved, n)) { t.viewPhoto(record.uri) }
                    }
                    if (index !in state.staged && t.expectedFingerprint(index) != null) Link(stringResource(R.string.save_find, n)) {
                        position = index
                        runCatching { finder.launch(PickVisualMediaRequest(PickVisualMedia.ImageOnly)) }
                            .onFailure { t.error = "Can't open the photo picker. Check access and try again." }
                    }
                    if (state.started) Link(stringResource(R.string.save_skip, n)) { t.leaveOut(index) }
                }
            }
        }
    }
}

@Composable fun Saved(t: Trip) {
    val state = t.saving
    if (state.checking) {
        BodyCopy("Checking saved files")
        return
    }
    val total = t.album.moments.size
    val omitted = state.omitted.size
    val gaps = t.album.order.indices.filterNot { it in t.copies }
    val unresolved = gaps.filterNot { it in state.omitted }
    val moved = unresolved.count { state.problems[it] == FileStatus.MOVED.reason }
    val missing = unresolved.count { state.receipts[it]?.published == true } - moved
    Label(stringResource(R.string.save_first))
    Column(Modifier.semantics { liveRegion = LiveRegionMode.Polite }) {
        Title(t.folder, size = 38)
        Text(when {
            t.saved == 0 -> stringResource(R.string.save_none)
            gaps.isEmpty() -> pluralStringResource(R.plurals.save_total, t.saved, t.saved)
            else -> "${t.saved} of $total saved to Gallery"
        })
        if (moved > 0) BodyCopy(pluralStringResource(R.plurals.save_moved, moved, moved))
        if (missing > 0) BodyCopy(pluralStringResource(R.plurals.save_missing, missing, missing))
        if (omitted > 0) BodyCopy("$omitted left out by you")
    }
    if (gaps.isNotEmpty()) RepairStrip(t)
    if (t.readyToShare) {
        if (gaps.isEmpty()) t.coverPhoto()?.let {
            val height = (windowMetrics().height * .22f).dp.coerceIn(96.dp, 220.dp)
            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                val frame = if (t.coverFocus != null && t.coverIndex() != null) Modifier.size(height)
                    else Modifier.fillMaxWidth().height(height)
                CoverPrint(t, it, frame.clip(Soft))
            }
        }
        Action("View album") { t.previewAlbum() }
        ShareActions(t)
        Link("Done") { t.go(Step.WELCOME) }
    }
    if (unresolved.isNotEmpty()) {
        val access = if (unresolved.none { it in state.staged || it in state.receipts }) {
            originalAccess(t, unresolved.map { t.pickAt(it) })
        } else null
        if (access != null && access.readable == null) {
            BodyCopy("Checking originals")
        } else if (access?.readable == false) {
            AccessRecovery(t, access, unresolved)
        } else {
            BodyCopy(stringResource(R.string.save_repair), true)
            if (unresolved.size > 1) Action(stringResource(R.string.save_retry)) { t.save() }
            Repairs(t, unresolved)
        }
        Action(stringResource(R.string.save_check), secondary = true) {
            t.work("Checking saved files") { t.verifyCopies() }
        }
    }
    if (omitted > 0) Repairs(t, gaps.filter { it in state.omitted })
    if (t.saved == 0) Link(stringResource(R.string.save_rename)) { t.editAsNew(rename = true) }
    if (t.readyToShare) Link(if (state.detailsOpen) "Hide album details" else "Album details") {
        state.detailsOpen = !state.detailsOpen
    }
    if (state.detailsOpen || !t.readyToShare) {
        if (t.saved > 0) SavedFiles(t)
        BodyCopy(stringResource(R.string.save_edit_detail), true)
        Action(stringResource(R.string.save_edit), secondary = true) { t.editAsNew() }
    }
    if (!t.readyToShare) Link("Done") { t.go(Step.WELCOME) }
}

private fun Trip.viewPhoto(value: String) {
    val uri = value.toUri()
    val intent = Intent(Intent.ACTION_VIEW).setDataAndType(uri, "image/*")
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    runCatching { app.startActivity(intent) }
        .onFailure {
            saving.returnFile = null
            error = "Can't open this photo. Check the folder in Gallery."
        }
}

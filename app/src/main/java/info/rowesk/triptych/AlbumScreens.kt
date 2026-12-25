package info.rowesk.triptych

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.text.format.Formatter
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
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
    val trimmed = t.name.trim()
    val problem = albumProblem(t.name)
    val space by produceState<SpaceEstimate?>(null, photos) {
        value = withContext(Dispatchers.IO) { t.app.estimateSpace(photos) }
    }
    val target by key(trimmed, problem) {
        produceState<String?>(null) {
            if (problem == null) value = withContext(Dispatchers.IO) {
                runCatching { t.resolver.freeName(trimmed) }.getOrDefault("")
            }
        }
    }
    Label("03  /  Save and share")
    Title("Name your ", "album", 38)
    AlbumStrip(photos)
    Text(photoCount(photos.size) + when {
        photos.size == 1 -> ""
        album.byDate -> " · By date"
        else -> " · Story order"
    }, fontWeight = Bold)
    val remaining = 120 - trimmed.toByteArray().size
    OutlinedTextField(t.name, {
        t.name = it
        dirty = true
    }, Modifier.fillMaxWidth(), singleLine = true, shape = Soft, label = { Text(stringResource(R.string.save_name)) },
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
        keyboardActions = KeyboardActions(onDone = {
            t.name = trimmed
            focus.clearFocus()
            persistName()
        }),
        isError = problem != null, supportingText = if (problem == null && remaining > 20) null else ({
            Text(problem ?: pluralStringResource(R.plurals.save_remaining, remaining, remaining))
        }))
    if (problem == null) {
        when (target) {
            null -> BodyCopy("Checking folder name")
            "" -> BodyCopy("Can't check this name. Check phone storage or try a different name.")
            else -> Text("$ALBUM_ROOT$target", fontWeight = Bold)
        }
        if (!target.isNullOrEmpty() && target != trimmed) BodyCopy(stringResource(R.string.save_collision), true)
    }
    BodyCopy(stringResource(R.string.save_originals, photoCount(photos.size)))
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
    }
    BodyCopy(stringResource(R.string.save_order), true)
    Action(stringResource(R.string.save_button), problem == null && !target.isNullOrEmpty() && space != null) {
        focus.clearFocus()
        t.saveMissing(previewedFolder = target)
    }
}

@Composable private fun AlbumStrip(photos: List<Photo>) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        photos.take(3).forEach {
            val height = (windowMetrics().height * .19f).dp.coerceIn(84.dp, 156.dp)
            Picture(it, Modifier.weight(1f).height(height).clip(Soft), if (photos.size == 1) 1024 else 500, photos.size == 1)
        }
    }
}

@Composable private fun SavedFiles(t: Trip) {
    val context = LocalContext.current
    val path = "$ALBUM_ROOT${t.folder}"
    val copyPath = stringResource(R.string.save_path)
    var show by rememberSaveable(t.saving.id) { mutableStateOf(false) }
    val copy = {
        context.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("Album folder", path))
    }
    Text(path, Modifier.clickable(onClickLabel = copyPath, role = Role.Button, onClick = copy)
        .padding(vertical = 12.dp), fontWeight = Bold)
    Link(copyPath, copy)
    val entries = t.copies.toSortedMap()
    val first = entries.values.first()
    Action(stringResource(R.string.save_view_first), secondary = true) { t.viewPhoto(first) }
    Link(stringResource(if (show) R.string.save_hide else R.string.save_files)) { show = !show }
    if (show) for ((position, uri) in entries) {
        val view = stringResource(R.string.save_view, position + 1)
        Row(Modifier.fillMaxWidth().clickable(role = Role.Button) { t.viewPhoto(uri) },
            horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Picture(Photo(uri, 0), Modifier.size(76.dp).clip(Soft), 240, true)
            Column {
                Text(view)
                t.saving.filenames[position]?.let { BodyCopy(it, true) }
            }
        }
    }
}

@Composable private fun Repairs(t: Trip, gaps: List<Int>) {
    val export = t.saving.id
    var position by rememberSaveable(export) { mutableIntStateOf(-1) }
    val finder = rememberLauncherForActivityResult(PickVisualMedia()) { uri ->
        if (uri != null && position >= 0) t.relink(position, uri, export)
        position = -1
    }
    for (index in gaps) {
        val n = index + 1
        if (index in t.saving.omitted) {
            Link(stringResource(R.string.save_include, n)) { t.leaveOut(index) }
            continue
        }
        val reason = t.saving.problems[index] ?: "This photo hasn't been saved yet."
        val record = t.saving.receipts[index]
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Note("Photo $n", reason)
            if (record != null && reason == FileStatus.MOVED.reason) {
                Link(stringResource(R.string.save_view_moved, n)) { t.viewPhoto(record.uri) }
            }
            Link(stringResource(if (record?.published == true) R.string.save_restore else R.string.save_retry_one, n)) {
                t.saveMissing(index)
            }
            if (index !in t.saving.staged && t.expectedFingerprint(index) != null) Link(stringResource(R.string.save_find, n)) {
                position = index
                runCatching { finder.launch(PickVisualMediaRequest(PickVisualMedia.ImageOnly)) }
                    .onFailure { t.error = "Can't open the photo picker. Check access and try again." }
            }
            Link(stringResource(R.string.save_skip, n)) { t.leaveOut(index) }
        }
    }
}

@Composable fun Saved(t: Trip) {
    if (t.saving.checking) {
        BodyCopy("Checking saved files")
        return
    }
    val total = t.album.moments.size
    val omitted = t.saving.omitted.size
    val gaps = t.album.order.indices.filterNot { it in t.copies }
    val missing = gaps.count { it !in t.saving.omitted && t.saving.receipts[it]?.published == true }
    Label(stringResource(R.string.save_first))
    val heading = when {
        t.saved == 0 -> R.string.save_none
        t.readyToShare -> R.string.save_done
        else -> R.string.save_some
    }
    Column(Modifier.semantics { liveRegion = LiveRegionMode.Polite }) {
        Title(stringResource(heading), size = 38)
        Text(pluralStringResource(R.plurals.save_total, total, t.saved, total), fontWeight = Bold)
        if (missing > 0) BodyCopy(pluralStringResource(R.plurals.save_missing, missing, missing))
        if (omitted > 0) BodyCopy(pluralStringResource(R.plurals.save_omitted, omitted, omitted))
    }
    if (t.saved == 0) BodyCopy(stringResource(R.string.save_empty))
    if (gaps.size > omitted) {
        BodyCopy(stringResource(R.string.save_repair), true)
        if (gaps.size - omitted > 1) Action(stringResource(R.string.save_retry)) { t.save() }
        Action(stringResource(R.string.save_check), secondary = true) {
            t.work("Checking saved files") { t.verifyCopies() }
        }
    }
    if (t.readyToShare) {
        AlbumStrip(t.savedPhotos)
        BodyCopy("Open “${t.folder}” in Gallery or share it here.")
        ShareActions(t)
    }
    if (t.saved == 0) Link(stringResource(R.string.save_rename)) { t.editAsNew(rename = true) }
    if (gaps.isNotEmpty()) Repairs(t, gaps)
    var details by rememberSaveable(t.saving.id) { mutableStateOf(false) }
    if (t.readyToShare) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Link(if (details) "Hide album details" else "Album details") { details = !details }
        Link("Done") { t.go(Step.WELCOME) }
    }
    if (details || !t.readyToShare) {
        BodyCopy(stringResource(R.string.save_edit_detail), true)
        Action(stringResource(R.string.save_edit), secondary = true) { t.editAsNew() }
        if (t.saved > 0) SavedFiles(t)
    }
    if (!t.readyToShare) Link("Done") { t.go(Step.WELCOME) }
}

private fun Trip.viewPhoto(value: String) {
    val uri = value.toUri()
    val intent = Intent(Intent.ACTION_VIEW).setDataAndType(uri, "image/*")
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    runCatching { app.startActivity(intent) }
        .onFailure { error = "Can't open this photo. Check the folder in Gallery." }
}

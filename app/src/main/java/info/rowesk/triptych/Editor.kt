package info.rowesk.triptych

import android.content.Intent
import androidx.compose.runtime.*
import androidx.core.net.toUri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal data class PreviousEdit(val album: Album, val pins: Set<String>, val slot: Int,
    val direction: Direction, val removed: Set<String>)

internal class EditorState {
    var refinement by mutableStateOf<Refinement?>(null)
    var removed = emptySet<String>()
    var pins by mutableStateOf(emptySet<String>())
    var digests = emptyMap<String, String>()
    var pool = emptyList<Photo>()
    var manual by mutableStateOf(false)
    var manualChoices by mutableStateOf(emptyList<Photo>())
    var browsing by mutableStateOf(false)
    var candidate by mutableStateOf<Photo?>(null)
    var undo by mutableStateOf<PreviousEdit?>(null)
    var change by mutableStateOf("")
    var active by mutableIntStateOf(-1)
    var scrollIndex = 0
    var scrollOffset = 0
    var navigatingTo by mutableStateOf<Int?>(null)

    fun reset() {
        refinement?.close()
        refinement = null
        removed = emptySet()
        pins = emptySet()
        digests = emptyMap()
        pool = emptyList()
        manual = false
        manualChoices = emptyList()
        browsing = false
        candidate = null
        undo = null
        change = ""
        active = -1
        scrollIndex = 0
        scrollOffset = 0
        navigatingTo = null
    }
}

internal fun Trip.beginEditSession() {
    editor.reset()
    editor.pool = imports.eligible
    editor.digests = imports.digests
    editor.pins = album.moments.map { it.pick.photo.uri }.toSet().intersect(imports.pins)
}

internal fun Trip.startManual() {
    if (page != Step.APPROVE) return
    val approved = selected.map { it.photo }
    val initial = if (approved.size <= imports.target) approved else approved.filter { it.uri in imports.pins }
    editor.manualChoices = initial.takeIf { it.size <= MAX_PICKS }.orEmpty()
    editor.manual = true
    error = if (initial.size > MAX_PICKS) "More than $MAX_PICKS photos are pinned. Choose up to $MAX_PICKS." else ""
}

internal fun Trip.finishManual() {
    val choices = editor.manualChoices
    if (!editor.manual || choices.size !in 1..MAX_PICKS) return
    work("Keeping your picks") {
        val missing = withContext(Dispatchers.IO) {
            choices.indexOfFirst { photo ->
                val digest = runCatching { resolver.measure(photo).digest }.getOrNull()
                digest == null || imports.digests[photo.uri]?.let { it != digest } == true
            }
        }
        if (missing >= 0) throw ReviewError("Photo ${missing + 1} changed or can’t open. Restore access or choose another photo.")
        acceptResult(manualAlbum(choices))
    }
}

internal fun Trip.editorBack(): Boolean {
    when {
        page == Step.RESULTS && editor.refinement?.editing == true -> cancelRefine()
        page == Step.APPROVE && editor.manual -> {
            editor.manual = false
            editor.manualChoices = emptyList()
        }
        (page == Step.RESULTS || page == Step.PHOTO) && editor.browsing -> {
            if (editor.candidate != null) editor.candidate = null else editor.browsing = false
        }
        page == Step.PHOTO && choice != album.moments.getOrNull(slot)?.choice -> editor.navigatingTo = -1
        else -> return false
    }
    error = ""
    return true
}

fun Trip.open(i: Int) {
    if (i !in album.moments.indices) return
    slot = i
    choice = album.moments[i].choice
    editor.active = i
    editor.navigatingTo = null
    go(Step.PHOTO)
}

internal fun Trip.navigatePhoto(target: Int) {
    if (choice != album.moments[slot].choice) editor.navigatingTo = target
    else open(target)
}

internal fun Trip.discardPreview() {
    val target = editor.navigatingTo ?: return
    editor.navigatingTo = null
    choice = album.moments[slot].choice
    if (target == -1) go(Step.RESULTS) else open(target)
}

// Update the grid and undo history only if the draft write succeeded.
internal fun Trip.edit(next: Album, focus: Int, message: String, pins: Set<String> = editor.pins,
                      before: Int = focus, undoing: Boolean = false,
                      direction: Direction = editor.refinement?.applied ?: Direction(),
                      removed: Set<String> = editor.removed): Boolean {
    if (folder.isNotEmpty() || copies.isNotEmpty()) {
        error = "Open the saved album and choose Edit as new first."
        return false
    }
    val previous = PreviousEdit(album, editor.pins, before, editor.refinement?.applied ?: Direction(), editor.removed)
    val position = next.order.indexOf(focus)
    val oldPosition = album.order.indexOf(focus)
    album = next
    editor.pins = pins
    editor.refinement?.applied = direction
    editor.removed = removed - next.pickIds()
    if (!remember()) {
        album = previous.album
        editor.pins = previous.pins
        editor.refinement?.applied = previous.direction
        editor.removed = previous.removed
        return false
    }
    editor.refinement?.close()
    editor.undo = if (undoing) null else previous
    editor.change = if (next.byDate && oldPosition >= 0 && position >= 0 &&
        oldPosition != position && next.moments.size == previous.album.moments.size) {
        "$message Now photo ${position + 1} in date order."
    } else message
    editor.active = focus
    editor.browsing = false
    editor.candidate = null
    editor.navigatingTo = null
    go(Step.RESULTS)
    return true
}

fun Trip.choose() {
    val current = album.moments.getOrNull(slot) ?: return
    if (choice !in current.frames.indices) return
    if (choice == current.choice) {
        go(Step.RESULTS)
    } else if (current.pick.photo.uri !in editor.pins) {
        val next = album.swap(slot, choice)
        edit(if (next.moments.none { it.pick.photo.time > 0 }) next.copy(byDate = false) else next,
            slot, "Photo replaced.")
    }
}

fun Trip.sort(date: Boolean) {
    if (date != album.byDate && album.moments.size > 1 && album.moments.any { it.pick.photo.time > 0 })
        edit(album.copy(byDate = date), editor.active, if (date) "Sorted by date." else "Story order restored.")
}

internal fun Trip.togglePin() {
    val uri = album.moments[slot].pick.photo.uri
    val pins = editor.pins
    if (uri in pins) edit(album, slot, "Photo unpinned.", pins - uri)
    else edit(album, slot, "Pinned. Unpin to replace or remove.", pins + uri)
}

internal fun Trip.remove() {
    if (album.moments.size <= 1 || album.moments[slot].pick.photo.uri in editor.pins) return
    val position = album.order.indexOf(slot)
    val next = album.removePick(slot, editor.pins)
    editor.pool = (editor.pool + album.moments[slot].frames.map { it.photo }).distinctBy { it.uri }
    edit(next, next.order[position.coerceAtMost(next.moments.lastIndex)], "Photo removed.", before = slot,
        removed = editor.removed + album.moments[slot].pick.photo.uri)
}

internal fun Trip.move(from: Int, to: Int) {
    if (album.byDate || from == to || from !in album.moments.indices || to !in album.moments.indices) return
    edit(album.movePick(from, to), to, "Moved photo ${from + 1} to ${to + 1}.", before = from)
}

internal fun Trip.undoEdit() {
    val last = editor.undo ?: return
    edit(last.album, last.slot, "Change undone.", last.pins, undoing = true,
        direction = last.direction, removed = last.removed)
}

internal fun Trip.useCandidate() {
    val photo = editor.candidate ?: return
    val target = if (page == Step.PHOTO) slot else null
    if (!editor.browsing || (target == null && album.moments.size >= MAX_PICKS)) return
    if (target != null && album.moments[target].pick.photo.uri in editor.pins) return
    work("Checking photo") {
        val digest = withContext(Dispatchers.IO) {
            runCatching { resolver.measure(photo).digest }.getOrNull()
        } ?: throw ReviewError("This photo is unavailable. Choose another photo or restore access.")
        val known = editor.digests[photo.uri]
        if (known != null && known != digest)
            throw ReviewError("This photo has changed. Choose the updated original from your library.")
        val previous = editor.digests
        val missing = album.moments.map { it.pick.photo }.filter { it.uri !in previous }
        // Version 1 drafts saved only the URI. A picker may return a new URI for the same image.
        val recovered = withContext(Dispatchers.IO) {
            missing.mapNotNull { source ->
                runCatching { source.uri to resolver.measure(source).digest }.getOrNull()
            }.toMap()
        }
        val digests = previous + recovered + (photo.uri to digest)
        if (album.containsPick(photo, digests)) throw ReviewError("This photo is already in your selection.")
        val result = album.useLocal(photo, target, editor.pins, digests)
        withContext(Dispatchers.IO) {
            runCatching {
                resolver.takePersistableUriPermission(photo.uri.toUri(), Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
        }
        editor.digests = digests
        val focus = target ?: result.moments.lastIndex
        val message = if (target != null) "Photo replaced." else "Added photo ${result.order.indexOf(focus) + 1}."
        if (!edit(result, focus, message, before = target ?: editor.active)) editor.digests = previous
    }
}

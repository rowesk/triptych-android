package info.rowesk.triptych

import android.content.Intent
import androidx.compose.runtime.*
import androidx.core.net.toUri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal data class PreviousEdit(val album: Album, val pins: Set<String>, val slot: Int,
    val direction: Direction, val removed: Set<String>, val cover: String?, val focus: Float?)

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
    var revealActive by mutableStateOf(false)
    var scrollIndex = 0
    var scrollOffset = 0
    var leftOut = emptySet<String>()
    var pickerIndex = 0
    var pickerOffset = 0
    var pickerFocus: String? = null
    var manualSource: ManualSource? = null

    fun clearManual() {
        manual = false
        manualChoices = emptyList()
        manualSource = null
    }

    fun closePicker() {
        browsing = false
        candidate = null
        pickerIndex = 0
        pickerOffset = 0
        pickerFocus = null
    }

    fun reset() {
        refinement?.close()
        refinement = null
        removed = emptySet()
        pins = emptySet()
        digests = emptyMap()
        pool = emptyList()
        clearManual()
        closePicker()
        leftOut = emptySet()
        undo = null
        change = ""
        active = -1
        revealActive = false
        scrollIndex = 0
        scrollOffset = 0
    }
}

internal fun Trip.beginEditSession() {
    editor.reset()
    editor.pool = imports.eligible
    editor.leftOut = excluded
    editor.digests = imports.digests
    editor.pins = album.moments.map { it.pick.photo.uri }.toSet().intersect(imports.pins)
}

internal data class ManualSource(
    val eligible: List<Photo>, val previews: List<Photo>, val versions: Map<String, String>,
    val excluded: Set<String>, val pins: Set<String>
)

internal fun Trip.startManual() {
    if (page != Step.APPROVE) return
    val source = ManualSource(imports.eligible, previews.map { it.photo }, imports.digests, excluded, imports.pins)
    editor.manual = true
    if (source == editor.manualSource) {
        error = ""
        return
    }
    editor.manualSource = source
    val approved = selected.map { it.photo }
    val initial = if (approved.size <= imports.target) approved else approved.filter { it.uri in imports.pins }
    editor.manualChoices = initial.takeIf { it.size <= MAX_PICKS }.orEmpty()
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
        page == Step.APPROVE && editor.manual -> editor.manual = false
        (page == Step.RESULTS || page == Step.PHOTO) && editor.browsing -> {
            if (editor.candidate != null) editor.candidate = null else editor.closePicker()
        }
        page == Step.PHOTO -> {
            choice = album.moments[slot].choice
            go(Step.RESULTS)
        }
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
    editor.revealActive = true
    go(Step.PHOTO)
}

// Update the grid and undo history only if the draft write succeeded.
internal fun Trip.edit(next: Album, focus: Int, message: String, pins: Set<String> = editor.pins,
                      before: Int = focus, undoing: Boolean = false,
                      direction: Direction = editor.refinement?.applied ?: Direction(),
                      removed: Set<String> = editor.removed,
                      cover: String? = coverUri, crop: Float? = coverFocus): Boolean {
    if (folder.isNotEmpty() || copies.isNotEmpty()) {
        error = "Open the saved album and choose Edit as new first."
        return false
    }
    val previous = PreviousEdit(album, editor.pins, before, editor.refinement?.applied ?: Direction(), editor.removed, coverUri, coverFocus)
    val position = next.order.indexOf(focus)
    val oldPosition = album.order.indexOf(focus)
    album = next
    coverUri = cover?.takeIf { it in next.pickIds() }
    coverFocus = crop.takeIf { coverUri != null }
    editor.pins = pins
    editor.refinement?.applied = direction
    editor.removed = removed - next.pickIds()
    if (!remember()) {
        album = previous.album
        coverUri = previous.cover
        coverFocus = previous.focus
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
    editor.revealActive = true
    editor.closePicker()
    go(Step.RESULTS)
    return true
}

fun Trip.choose(transferPin: Boolean = false) {
    val current = album.moments.getOrNull(slot) ?: return
    val frame = current.frames.getOrNull(choice) ?: return
    if (choice == current.choice) {
        go(Step.RESULTS)
        return
    }
    val pins = editor.pins.afterReplacement(current.pick.photo, frame.photo, transferPin) ?: return
    val next = album.swap(slot, choice).markChosen(slot)
    edit(if (next.moments.none { it.pick.photo.knownDate }) next.copy(byDate = false) else next,
        slot, if (transferPin) "Replaced and pinned." else "Photo replaced.", pins)
}

fun Trip.sort(date: Boolean) {
    if (date != album.byDate && album.moments.size > 1 && album.moments.any { it.pick.photo.knownDate })
        edit(album.copy(byDate = date), editor.active, if (date) "Sorted by date." else "Story order restored.")
}

internal fun Trip.togglePin() {
    val uri = album.moments[slot].pick.photo.uri
    val pins = editor.pins
    if (uri in pins) edit(album, slot, "Photo unpinned.", pins - uri)
    else edit(album, slot, "Photo pinned.", pins + uri)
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
    edit(album.movePick(from, to), to, "Moved to ${to + 1} of ${album.moments.size}.", before = from)
}

internal fun Trip.undoEdit() {
    val last = editor.undo ?: return
    edit(last.album, last.slot, "Change undone.", last.pins, undoing = true,
        direction = last.direction, removed = last.removed, cover = last.cover, crop = last.focus)
}

internal fun Trip.useCandidate(transferPin: Boolean = false) {
    val photo = editor.candidate ?: return
    val target = if (page == Step.PHOTO) slot else null
    if (!editor.browsing || (target == null && album.moments.size >= MAX_PICKS)) return
    val pins = if (target == null) editor.pins else
        editor.pins.afterReplacement(album.moments[target].pick.photo, photo, transferPin) ?: return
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
        val focus = target ?: album.moments.size
        val result = album.useLocal(photo, target, pins, digests).markChosen(focus)
        withContext(Dispatchers.IO) {
            runCatching {
                resolver.takePersistableUriPermission(photo.uri.toUri(), Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
        }
        editor.digests = digests
        val message = when {
            target == null -> "Added photo ${result.order.indexOf(focus) + 1}."
            transferPin -> "Replaced and pinned."
            else -> "Photo replaced."
        }
        if (!edit(result, focus, message, pins, before = target ?: editor.active)) editor.digests = previous
    }
}

package info.rowesk.triptych

import androidx.compose.runtime.*
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.*

internal class Refinement(
    val id: String,
    var candidates: List<Candidate>,
    var features: Map<String, Signals>,
    var applied: Direction = Direction()
) {
    // Prepared tools may coexist with normal grid actions. Only an explicit
    // change enters preview mode, which Back can discard without a draft write.
    var editing by mutableStateOf(false)
    var open by mutableStateOf(false)
    var requestedTool by mutableStateOf<AlbumTool?>(null)
    var preview by mutableStateOf(Album(emptyList()))
    var direction by mutableStateOf(applied)
    var target by mutableIntStateOf(1)
    var pins by mutableStateOf(emptySet<String>())
    var gems by mutableStateOf(emptyList<Frame>())
    var busy by mutableStateOf(false)
    var message by mutableStateOf("")
    var dirty by mutableStateOf(false)
    var preferenceOnly by mutableStateOf(false)
    var focusUri by mutableStateOf<String?>(null)
    var lockedFirst by mutableStateOf<String?>(null)
    var lockedLast by mutableStateOf<String?>(null)
    var pool = emptyList<Candidate>()
    val minimum get() = pins.size.coerceAtLeast(1)
    val maximum get() = pool.size.coerceIn(minimum, MAX_PICKS)
    var base = Album(emptyList())
    var previous = emptySet<String>()
    var job: Job? = null

    fun close() {
        job?.cancel()
        job = null
        open = false
        requestedTool = null
        editing = false
        dirty = false
        preferenceOnly = false
        focusUri = null
        lockedFirst = null
        lockedLast = null
        busy = false
        gems = emptyList()
        pool = emptyList()
    }
}

internal fun Album.pickIds() = moments.mapTo(linkedSetOf()) { it.pick.photo.uri }

// A size change edits the current selection. Shrinking chooses only from the
// current picks. Growing keeps all of them, including manual swaps and order.
internal suspend fun resizeAlbum(
    base: Album, pool: List<Candidate>, features: Map<String, Signals>,
    pins: Set<String>, target: Int, direction: Direction
): Album {
    if (target == base.moments.size) return base
    val current = base.pickIds()
    val smaller = target < current.size
    val keep = if (smaller) {
        val selected = pool.filter { it.photo.uri in current }
        val strongest = try {
            curatedAlbum(selected, pins, target, features, direction).pickIds()
        } catch (_: ReviewError) {
            // A manually assembled selection may contain only low-light frames.
            pins
        }
        // Manual choices can include similar takes. Drop only the number requested.
        (strongest + current).take(target).toSet()
    } else current
    // Rebuild alternatives against the entire approved pool, never against
    // a shortened list of just the winners. Temporary locks aren't user pins.
    val result = curatedAlbum(pool, keep, if (smaller) keep.size else target, features, direction)
    val originals = base.moments.filter { it.pick.photo.uri in keep }
    val ranked = result.moments.associateBy { it.pick.photo.uri }
    val ordered = originals.iterator()
    val moments = result.moments.map { m ->
        if (m.pick.photo.uri !in keep) m else {
            val original = ordered.next().pick
            val alternatives = ranked.getValue(original.photo.uri).frames.drop(1)
            Moment(listOf(original) + alternatives)
        }
    }
    return Album(moments, base.byDate && moments.size > 1 && moments.any { it.pick.photo.knownDate },
        target.takeIf { moments.size < it })
}

internal fun Trip.openRefine() {
    val state = editor.refinement ?: return
    if (state.open || page != Step.RESULTS || saving.started || progress.isNotEmpty()) return
    val known = state.features.keys
    if (known.isEmpty() || !known.containsAll(album.pickIds())) {
        work("Opening the original selection", true) {
            try {
                reloadAnalysis(state)
                startRefine(state)
            } finally {
                if (!state.open) state.requestedTool = null
            }
        }
    } else startRefine(state)
}

private fun Trip.startRefine(state: Refinement) {
    val current = album.pickIds()
    state.pool = state.candidates.filter { it.photo.uri !in editor.removed || it.photo.uri in current }
        .sortedByDescending { it.photo.uri in current }.distinctBy { it.digest }
    if (!state.pool.mapTo(hashSetOf()) { it.photo.uri }.containsAll(current)) {
        state.requestedTool = null
        error = "A pick is no longer accessible. Restore access or replace it before refining."
        return
    }
    state.preview = album
    state.direction = state.applied
    state.base = album
    state.previous = emptySet()
    state.target = current.size
    state.pins = editor.pins
    if (!album.byDate && current.size > 1) {
        state.lockedFirst = current.first().takeIf { it in state.pins }
        state.lockedLast = current.last().takeIf { it in state.pins }
    }
    state.open = true
    state.dirty = false
    updatePreview(state, gemsOnly = true)
}

internal fun Trip.cancelRefine() {
    editor.refinement?.close()
    error = ""
}

internal fun Trip.resizeEdit(count: Int) {
    val state = editor.refinement?.takeIf { it.open } ?: return
    val next = count.coerceIn(state.minimum, state.maximum)
    if (next == state.target && state.message.isBlank()) return
    state.editing = true
    state.target = next
    updatePreview(state, resize = true)
}

internal fun Trip.directEdit(direction: Direction) {
    val state = editor.refinement?.takeIf { it.open } ?: return
    if (state.direction == direction) return
    state.editing = true
    val morePeople = direction.emphasis == Emphasis.PEOPLE && state.direction.emphasis != Emphasis.PEOPLE
    state.direction = direction
    state.base = Album(emptyList())
    state.previous = emptySet()
    updatePreview(state, morePeople = morePeople)
}

internal fun Trip.refreshEdit() {
    val state = editor.refinement?.takeIf { it.open && !it.busy } ?: return
    state.editing = true
    state.base = Album(emptyList())
    state.previous = state.preview.pickIds() - state.pins
    updatePreview(state)
}

// Both actions are provisional. Replacing a suggestion needs an explicit
// unpinned destination, including at capacity. Never eject an unseen pick.
internal fun Trip.addGem(photo: Photo, replace: Photo? = null) {
    val state = editor.refinement?.takeIf { it.open && !it.busy } ?: return
    val old = state.preview
    if (state.gems.none { it.photo == photo } || old.containsPick(photo, editor.digests)) return
    val slot = replace?.let { p ->
        if (p.uri in state.pins) return
        old.moments.indexOfFirst { it.pick.photo == p }.takeIf { it >= 0 } ?: return
    }
    if (slot == null && old.moments.size >= MAX_PICKS) return
    val next = old.useLocal(photo, slot, state.pins, editor.digests).markChosen(slot ?: old.moments.size)
    state.pins = state.pins + photo.uri
    previewChoice(state, next, photo, if (slot == null) "Added and pinned" else "Replaced and pinned")
}

internal fun Trip.restorePick(old: Photo, replacement: Photo?) {
    val state = editor.refinement?.takeIf { it.open && !it.busy } ?: return
    val next = state.preview.restorePhoto(album, old, replacement, state.pins, editor.digests) ?: return
    previewChoice(state, next, old, "Restored")
}

internal fun Trip.pinEnd(first: Boolean) {
    val state = editor.refinement?.takeIf { it.open && !it.busy } ?: return
    val photos = state.preview.visiblePhotos()
    val photo = if (first) photos.first() else photos.last()
    if (photo.uri in state.pins) return
    state.pins = state.pins + photo.uri
    if (!state.preview.byDate) {
        if (first) state.lockedFirst = photo.uri else state.lockedLast = photo.uri
    }
    previewChoice(state, state.preview, photo, "Pinned")
}

private fun Trip.previewChoice(state: Refinement, next: Album, photo: Photo, action: String) {
    state.editing = true
    state.preview = next.protectEnds(state.lockedFirst, state.lockedLast)
    // A resize can cancel the suggestion refresh immediately after this tap.
    // Its base must already include the new pin and the explicit replacement.
    state.base = state.preview
    state.target = next.moments.size
    state.focusUri = photo.uri
    val position = state.preview.visiblePhotos().indexOfFirst { it.uri == photo.uri } + 1
    updatePreview(state, gemsOnly = true, notice = "$action at $position · ${state.target} total")
}

private fun Trip.updatePreview(
    state: Refinement, resize: Boolean = false, gemsOnly: Boolean = false, notice: String = "",
    morePeople: Boolean = false
) {
    state.job?.cancel()
    state.busy = true
    state.message = ""
    state.gems = emptyList()
    if (!gemsOnly) state.focusUri = null
    val target = state.target
    val direction = state.direction
    val pins = state.pins
    val base = state.base
    val previous = state.previous
    val before = state.preview
    val pool = state.pool
    val features = state.features
    val original = album
    val first = state.lockedFirst
    val last = state.lockedLast
    state.job = viewModelScope.launch {
        try {
            if (resize) delay(45)
            val result = withContext(Dispatchers.Default) {
                when {
                    gemsOnly -> before
                    resize && base.moments.isNotEmpty() -> resizeAlbum(base,pool,features,pins,target,direction)
                    else -> curatedAlbum(pool,pins,target,features,direction,previous)
                }
            }
            val noNewPeople = morePeople && result.peopleCount(features) <= before.peopleCount(features)
            val next = if (noNewPeople) before else result.copy(
                byDate = original.byDate && result.moments.any { it.pick.photo.knownDate }
            ).protectEnds(first, last).keepUnchanged(original)
            check(next.pickIds().containsAll(pins))
            state.preview = next
            if (!resize || base.moments.isEmpty()) state.base = next
            state.preferenceOnly = next == original && direction != state.applied && pins == editor.pins
            state.dirty = next != original || direction != state.applied || pins != editor.pins
            val portraitPosition = if (morePeople) {
                val existing = before.pickIds()
                next.visiblePhotos().indexOfFirst { it.uri !in existing && features[it.uri]?.faces?.isNotEmpty() == true } + 1
            } else 0
            if (portraitPosition > 0) state.focusUri = next.visiblePhotos()[portraitPosition - 1].uri
            state.message = when {
                notice.isNotEmpty() -> notice
                noNewPeople -> "No extra photos with detected faces. Your sequence stays the same."
                next.moments.size < target -> "Found ${next.moments.size} for your target of $target."
                state.preferenceOnly -> "${direction.style.title} · ${direction.emphasis.title}"
                !state.dirty && state.editing -> "No changes to your album."
                portraitPosition > 0 -> "Photo $portraitPosition adds a view with detected faces."
                else -> ""
            }
            state.gems = withContext(Dispatchers.Default) { hiddenGems(pool,features,next) }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            state.message = "Couldn’t finish this edit. Try another size or go back."
            state.dirty = false
            state.preferenceOnly = false
        } finally {
            if (isActive) state.busy = false
        }
    }
}

internal fun Trip.applyRefine() {
    val state = editor.refinement?.takeIf { it.open && it.dirty && !it.busy } ?: return
    val next = state.preview
    if (!next.pickIds().containsAll(state.pins)) return
    work("Checking your picks", true) {
        val newPhotos = next.moments.map { it.pick.photo }
        withContext(Dispatchers.IO) {
            newPhotos.forEachIndexed { i, photo ->
                tick("Checking picks",i,newPhotos.size)
                if (runCatching { resolver.measure(photo).digest }.getOrNull() != editor.digests[photo.uri])
                    throw ReviewError("A pick changed or can’t open. Restore access or try a different edit.")
            }
            retainEdits(newPhotos.mapTo(linkedSetOf()) { it.uri })
        }
        val summary = when {
            state.preferenceOnly -> "Saved ${state.direction.style.title} · ${state.direction.emphasis.title}."
            next == album && state.pins != editor.pins -> "${state.pins.size} pinned."
            else -> changeSummary(album, next, state.pins)
        }
        val focus = next.moments.indexOfFirst { it.pick.photo.uri == state.focusUri }
        edit(next, focus, summary, state.pins, before = editor.active, direction = state.direction)
    }
}

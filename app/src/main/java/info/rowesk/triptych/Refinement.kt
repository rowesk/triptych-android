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
    var preview by mutableStateOf(Album(emptyList()))
    var direction by mutableStateOf(applied)
    var target by mutableIntStateOf(1)
    var pins by mutableStateOf(emptySet<String>())
    var gems by mutableStateOf(emptyList<Frame>())
    var busy by mutableStateOf(false)
    var message by mutableStateOf("")
    var dirty by mutableStateOf(false)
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
        editing = false
        dirty = false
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
    return Album(moments, base.byDate && moments.size > 1 && moments.any { it.pick.photo.time > 0 },
        target.takeIf { moments.size < it })
}

internal fun Trip.openRefine() {
    val state = editor.refinement ?: return
    if (state.open || page != Step.RESULTS || saving.started || progress.isNotEmpty()) return
    val known = state.features.keys
    if (known.isEmpty() || !known.containsAll(album.pickIds())) {
        work("Opening the original selection", true) {
            reloadAnalysis(state)
            startRefine(state)
        }
    } else startRefine(state)
}

private fun Trip.startRefine(state: Refinement) {
    val current = album.pickIds()
    state.pool = state.candidates.filter { it.photo.uri !in editor.removed || it.photo.uri in current }
        .sortedByDescending { it.photo.uri in current }.distinctBy { it.digest }
    if (!state.pool.mapTo(hashSetOf()) { it.photo.uri }.containsAll(current)) {
        error = "A pick is no longer accessible. Restore access or replace it before refining."
        return
    }
    state.preview = album
    state.direction = state.applied
    state.base = album
    state.previous = emptySet()
    state.target = current.size
    state.pins = editor.pins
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
    state.direction = direction
    state.base = Album(emptyList())
    state.previous = emptySet()
    updatePreview(state)
}

internal fun Trip.refreshEdit() {
    val state = editor.refinement?.takeIf { it.open && !it.busy } ?: return
    state.editing = true
    state.base = Album(emptyList())
    state.previous = state.preview.pickIds() - state.pins
    updatePreview(state)
}

internal fun Trip.addGem(photo: Photo) {
    val state = editor.refinement?.takeIf { it.open && !it.busy } ?: return
    if (state.gems.none { it.photo == photo } || state.pins.size >= MAX_PICKS) return
    state.editing = true
    val old = state.preview
    state.pins = state.pins + photo.uri
    state.target = (old.moments.size + 1).coerceAtMost(state.maximum)
    if (old.moments.size < MAX_PICKS) {
        val added = old.useLocal(photo, null, state.pins, editor.digests)
        val position = if (photo.time <= 0) -1 else old.moments.indexOfFirst {
            val time = it.pick.photo.time
            time <= 0 || time > photo.time
        }
        state.preview = if (position < 0 || added.byDate) added
            else added.movePick(added.moments.lastIndex,position)
        state.base = state.preview
        updatePreview(state, gemsOnly = true)
    } else {
        // At capacity keep the other 99 strongest existing picks.
        updatePreview(state, replaceWith = photo)
    }
}

private fun Trip.updatePreview(
    state: Refinement, resize: Boolean = false, gemsOnly: Boolean = false, replaceWith: Photo? = null
) {
    state.job?.cancel()
    state.busy = true
    state.message = ""
    val target = state.target
    val direction = state.direction
    val pins = state.pins
    val base = state.base
    val previous = state.previous
    val before = state.preview
    val pool = state.pool
    val features = state.features
    val original = album
    state.job = viewModelScope.launch {
        try {
            if (resize) delay(45)
            val next = withContext(Dispatchers.Default) {
                when {
                    gemsOnly -> before
                    replaceWith != null -> {
                        val shrunk = resizeAlbum(before,pool,features,pins - replaceWith.uri,MAX_PICKS - 1,direction)
                        shrunk.useLocal(replaceWith,null,pins,editor.digests)
                    }
                    resize && base.moments.isNotEmpty() -> resizeAlbum(base,pool,features,pins,target,direction)
                    else -> {
                        val result = curatedAlbum(pool,pins,target,features,direction,previous)
                        result.copy(byDate = original.byDate && result.moments.size > 1 &&
                            result.moments.any { it.pick.photo.time > 0 })
                    }
                }
            }
            check(next.pickIds().containsAll(pins))
            state.preview = next
            if (!resize || base.moments.isEmpty()) state.base = next
            state.dirty = next != original || direction != state.applied || pins != editor.pins
            state.message = when {
                next.moments.size < target -> "Found ${next.moments.size} distinct picks worth keeping."
                !resize && !gemsOnly && next.pickIds() == before.pickIds() -> "These are still the strongest picks."
                else -> ""
            }
            state.gems = withContext(Dispatchers.Default) { hiddenGems(pool,features,next) }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            state.message = "Couldn’t finish this edit. Try another size or go back."
            state.dirty = false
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
        if (edit(next,-1,changeSummary(album, next, state.pins),state.pins,before = editor.active, direction = state.direction)) {
            editor.scrollIndex = 0
            editor.scrollOffset = 0
        }
    }
}

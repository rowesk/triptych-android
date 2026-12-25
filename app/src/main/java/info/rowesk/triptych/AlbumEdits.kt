package info.rowesk.triptych

/** Slot numbers always refer to the story, even while the grid shows capture dates. */
internal fun Album.movePick(from: Int, to: Int): Album {
    require(!byDate && from in moments.indices && to in moments.indices)
    return copy(moments = moments.toMutableList().apply { add(to, removeAt(from)) })
}

internal fun Album.removePick(slot: Int, pins: Set<String>): Album {
    require(moments.size > 1 && moments[slot].pick.photo.uri !in pins)
    val remaining = moments.toMutableList().apply { removeAt(slot) }
    return copy(moments = remaining, shortOf = null, byDate = byDate && remaining.size > 1 && remaining.any { it.pick.photo.time > 0 })
}

internal fun manualAlbum(photos: List<Photo>): Album {
    require(photos.size in 1..MAX_PICKS && photos.distinctBy { it.uri }.size == photos.size)
    return Album(photos.map { Moment(listOf(Frame(it, "You chose this photo."))) })
}

internal fun Album.containsPick(photo: Photo, digests: Map<String, String>): Boolean {
    val fingerprint = digests[photo.uri]
    return moments.any { moment ->
        val uri = moment.pick.photo.uri
        uri == photo.uri || (fingerprint != null && fingerprint == digests[uri])
    }
}

// Moving an alternative into a new slot must not leave a second copy in the old strip.
// Keep the previous pick and as many of its alternatives as fit in a saved moment.
internal fun Album.useLocal(photo: Photo, slot: Int?, pins: Set<String>, digests: Map<String, String>): Album {
    require(!containsPick(photo, digests))
    if (slot == null) require(moments.size < MAX_PICKS)
    else {
        val current = moments[slot]
        require(current.pick.photo.uri !in pins)
        val alternate = current.frames.indexOfFirst { it.photo.uri == photo.uri }
        if (alternate >= 0) {
            val next = swap(slot, alternate)
            return next.copy(byDate = byDate && next.moments.any { it.pick.photo.time > 0 })
        }
    }

    val fingerprint = digests[photo.uri]
    val cleaned = moments.map { moment ->
        val remaining = moment.frames.filterNot { frame ->
            frame.photo.uri == photo.uri || (fingerprint != null && digests[frame.photo.uri] == fingerprint)
        }
        if (remaining.size == moment.frames.size) moment
        else Moment(remaining, remaining.indexOf(moment.pick))
    }.toMutableList()
    val frame = moments.flatMap { it.frames }.firstOrNull { it.photo.uri == photo.uri }
        ?: Frame(photo, "You chose this photo.")
    if (slot == null) cleaned.add(Moment(listOf(frame)))
    else {
        val old = cleaned[slot]
        val others = old.frames.filterIndexed { index, _ -> index != old.choice }
        cleaned[slot] = Moment(listOf(frame, old.pick) + others.take(5))
    }
    return copy(moments = cleaned, shortOf = if (slot == null) null else shortOf, byDate = byDate && cleaned.any { it.pick.photo.time > 0 })
}

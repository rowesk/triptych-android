package info.rowesk.triptych

internal data class AlbumChange(
    val before: Photo?,
    val after: Photo?,
    val positionBefore: Int?,
    val positionAfter: Int?
) {
    val moved get() = before != null && before.uri == after?.uri
}

internal fun Album.visiblePhotos() = order.map { moments[it].pick.photo }

// Pair actual departures with arrivals. A simple insertion shifts the following
// numbers but doesn't reorder the retained photos. Compare their relative order.
internal fun albumChanges(before: Album, after: Album): List<AlbumChange> {
    val old = before.visiblePhotos()
    val new = after.visiblePhotos()
    val from = old.mapIndexed { i, photo -> photo.uri to i }.toMap()
    val to = new.mapIndexed { i, photo -> photo.uri to i }.toMap()
    val removed = old.filter { it.uri !in to }
    val added = new.filter { it.uri !in from }
    val retained = old.filter { it.uri in to }
    val newOrder = new.filter { it.uri in from }
    val changes = buildList {
        repeat(maxOf(removed.size, added.size)) { i ->
            val out = removed.getOrNull(i)
            val inside = added.getOrNull(i)
            add(AlbumChange(out, inside, out?.let { from[it.uri] }, inside?.let { to[it.uri] }))
        }
        retained.forEachIndexed { i, photo ->
            if (newOrder[i].uri != photo.uri && from[photo.uri] != to[photo.uri])
                add(AlbumChange(photo, photo, from[photo.uri], to[photo.uri]))
        }
    }
    return changes.sortedWith(compareBy<AlbumChange> { it.moved }.thenBy { it.positionAfter ?: it.positionBefore })
}

internal fun changeSummary(before: Album, after: Album, pins: Set<String>): String {
    val added = (after.pickIds() - before.pickIds()).size
    val removed = (before.pickIds() - after.pickIds()).size
    val summary = when {
        added > 0 && removed > 0 -> "$added in · $removed out"
        added > 0 -> "$added added"
        removed > 0 -> "$removed removed"
        before.visiblePhotos().map { it.uri } != after.visiblePhotos().map { it.uri } -> "Same photos, new order"
        else -> "Same photos"
    }
    return if (pins.isEmpty()) summary else "$summary · ${pins.size} pinned"
}

// Compare what the user will see. Scoring can rewrite reasons and the list of
// alternatives even when no photo changed. Don't overwrite those manual edits.
internal fun Album.keepUnchanged(original: Album): Album =
    if (visiblePhotos().map { it.uri } == original.visiblePhotos().map { it.uri }) original else this

internal fun Album.restorePhoto(
    original: Album, old: Photo, replacement: Photo?, pins: Set<String>, digests: Map<String, String>
): Album? {
    val position = original.moments.indexOfFirst { it.pick.photo == old }
    if (position < 0 || containsPick(old, digests)) return null
    val slot = replacement?.let { new ->
        if (new.uri in pins || new.uri in original.pickIds()) return null
        moments.indexOfFirst { it.pick.photo == new }.takeIf { it >= 0 } ?: return null
    }
    if (slot == null && moments.size == MAX_PICKS) return null
    val next = useLocal(old, slot, pins, digests)
    val story = if (slot != null) next.moments else next.moments.toMutableList().apply {
        val restored = removeAt(lastIndex)
        add(position.coerceAtMost(size), restored)
    }
    return next.copy(moments = story, byDate = original.byDate && story.any { it.pick.photo.knownDate })
        .keepUnchanged(original)
}

internal fun Album.protectEnds(first: String?, last: String?): Album {
    if (byDate || (first == null && last == null)) return this
    return copy(moments = moments.sortedBy {
        when (it.pick.photo.uri) {
            first -> -1
            last -> 1
            else -> 0
        }
    })
}

internal fun Album.peopleCount(features: Map<String, Signals>) =
    moments.count { features[it.pick.photo.uri]?.faces?.isNotEmpty() == true }

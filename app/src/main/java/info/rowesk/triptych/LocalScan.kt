package info.rowesk.triptych

// Only an explicit shortlist omission can extend local consent. A missing
// prepared preview is otherwise a failure, never permission to reopen a file.
internal fun ImportState.localCandidates(
    approved: Set<String>, excluded: Set<String>, includeSkipped: Boolean
): List<Candidate> {
    val allowed = eligible.mapTo(hashSetOf()) { it.uri }
    val extra = if (includeSkipped) skipped.mapTo(hashSetOf()) { it.photo.uri } else emptySet()
    val denied = exclusions(digests, excluded + changed, blocked)
    val privateDigests = sensitive.mapNotNullTo(hashSetOf()) { digests[it] }
    val failed = unreadable.mapTo(hashSetOf()) { it.uri }
    return measured.filter { item ->
        val uri = item.photo.uri
        uri in allowed && uri !in failed && uri !in denied.uris && item.digest !in denied.digests &&
            digests[uri] == item.digest && (uri in approved ||
                (uri in extra && item.digest !in privateDigests && !item.photo.privateHint))
    }.distinctBy { it.digest }.take(MAX_SOURCE)
}

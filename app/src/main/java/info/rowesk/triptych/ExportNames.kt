package info.rowesk.triptych

private fun Char.invalidInFolder() = this < ' ' || this in "\\/:*?\"<>|"

internal fun nameFeedback(input: String): String? {
    val problem = albumProblem(input) ?: return null
    val name = input.trim()
    if (name.isEmpty()) return problem
    val symbols = input.filter { it.invalidInFolder() }.map { if (it < ' ') "control characters" else it.toString() }
        .distinct()
    val remove = buildList {
        addAll(symbols)
        if (name.startsWith('.')) add("the leading dot")
        if (name.endsWith('.') && name.length > 1) add("the trailing dot")
    }
    if (remove.isNotEmpty()) {
        val list = if (remove.size == 1) remove.single() else remove.dropLast(1).joinToString() + " and " + remove.last()
        return "Remove $list from the name."
    }
    return "Shorten the name to 120 bytes. It uses ${name.toByteArray().size} bytes."
}

// Never split a Unicode code point to fit the folder limit. A collision suffix can
// legitimately make the final folder longer, so preserve it in the HTML filename.
private fun safeStem(input: String, limit: Int): String {
    val clean = input.filterNot { it.invalidInFolder() }.trim { it == '.' || it.isWhitespace() }
    var end = 0
    var bytes = 0
    while (end < clean.length) {
        val next = end + Character.charCount(clean.codePointAt(end))
        bytes += clean.substring(end, next).toByteArray().size
        if (bytes > limit) break
        end = next
    }
    return clean.take(end).trimEnd { it == '.' || it.isWhitespace() }.ifEmpty { "Trip" }
}

internal fun proposedAlbumName(input: String) = safeStem(input, 120)
internal fun galleryFilename(title: String) = safeStem(title, 160) + ".html"

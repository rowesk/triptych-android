package info.rowesk.triptych

internal enum class AlbumStyle(val title: String) {
    HIGHLIGHTS("Highlights"), POSTCARD("Postcards"), SOCIAL("Social favourites"),
    FAMILY("Family album"), PHOTOGRAPHER("Photographer's picks"), DETAILS("Little details"),
    STORY("Trip story")
}

internal val AlbumStyle.description: String get() = when (this) {
    AlbumStyle.HIGHLIGHTS -> "A mix of people, places and details from your trip."
    AlbumStyle.POSTCARD -> "Wide views, landmarks and evening light."
    AlbumStyle.SOCIAL -> "Smiles, bold subjects and clear contrasts."
    AlbumStyle.FAMILY -> "More photos of people together."
    AlbumStyle.PHOTOGRAPHER -> "More weight on framing, light and clean edges."
    AlbumStyle.DETAILS -> "A closer look at food, flowers, art and everyday details."
    AlbumStyle.STORY -> "Give each outing a chance, even on busy days."
}

internal enum class Emphasis(val title: String) {
    BALANCED("Balanced"), PEOPLE("More people"), PLACES("More scenery"),
    CANDID("More candid moments"), VARIETY("More variety")
}

internal data class Direction(
    val style: AlbumStyle = AlbumStyle.HIGHLIGHTS,
    val emphasis: Emphasis = Emphasis.BALANCED
)

private val activityLabels = setOf("dance", "dancing", "sport", "sports", "running", "swimming",
    "cycling", "hiking", "playing", "party", "festival", "concert")

// These are preferences, never evidence of a family relationship or an unposed photo.
internal fun Direction.bonus(role: String, signals: Signals): Double {
    if (style == AlbumStyle.HIGHLIGHTS && emphasis == Emphasis.BALANCED) return 0.0
    val people = role == "people"
    val scenic = role == "place" || role == "evening"
    val smile = people && signals.faces.any { (it.smile ?: 0f) > .78f }
    val composition = signals.composition
    val styleBonus = when (style) {
        AlbumStyle.HIGHLIGHTS, AlbumStyle.STORY -> 0.0
        AlbumStyle.POSTCARD -> if (scenic) 1.35 else 0.0
        AlbumStyle.SOCIAL -> (if (smile) .85 else 0.0) +
            .45 * composition.separation + .35 * composition.range + (if (role == "evening") .4 else 0.0)
        AlbumStyle.FAMILY -> if (!people) 0.0 else if (signals.faces.size > 1) 1.05 else .55
        AlbumStyle.PHOTOGRAPHER -> 1.6 * composition.score
        AlbumStyle.DETAILS -> if (role == "detail") 1.25 else .25 * composition.separation
    }
    return styleBonus + when (emphasis) {
        Emphasis.BALANCED, Emphasis.VARIETY -> 0.0
        Emphasis.PEOPLE -> if (people) .85 else 0.0
        Emphasis.PLACES -> if (scenic) 1.2 else 0.0
        Emphasis.CANDID -> when {
            signals.labels.any { it in activityLabels } -> 1.0
            smile -> .65
            else -> 0.0
        }
    }
}

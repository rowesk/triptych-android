package info.rowesk.triptych

import kotlin.math.*

// A 25 km chord fits inside adjacent grid cells on a sphere, even at the
// international date line. Use exact surface distance for the final decision.
private data class Cell(val x: Int, val y: Int, val z: Int)

private fun Geo.cell(): Cell {
    val latitude = Math.toRadians(lat)
    val longitude = Math.toRadians(lon)
    val radius = 6371.0 / 25.0
    val ring = radius * cos(latitude)
    return Cell(floor(ring * cos(longitude)).toInt(),
        floor(ring * sin(longitude)).toInt(), floor(radius * sin(latitude)).toInt())
}

internal fun groupPlaces(tags: Map<Photo, Geo>): Pair<List<Area>, Map<Geo, Set<String>>> {
    val index = hashMapOf<Cell, MutableList<Geo>>()
    val covers = linkedMapOf<Geo, Photo>()
    fun nearby(point: Geo): List<Geo> = buildList {
        val cell = point.cell()
        for (x in cell.x - 1..cell.x + 1) for (y in cell.y - 1..cell.y + 1) for (z in cell.z - 1..cell.z + 1) {
            index[Cell(x, y, z)]?.filterTo(this) { it.near(point) }
        }
    }
    for ((photo, point) in tags) {
        if (nearby(point).isNotEmpty()) continue
        index.getOrPut(point.cell()) { mutableListOf() }.add(point)
        covers[point] = photo
    }
    // A later centre can also cover an earlier photo. Count distinct membership
    // after discovering all centres and union the sets when a person picks several.
    val members = covers.keys.associateWith { hashSetOf<String>() }
    for ((photo, point) in tags) {
        for (centre in nearby(point)) members.getValue(centre).add(photo.uri)
    }
    val photos = tags.keys.associateBy { it.uri }
    val areas = covers.map { (geo, cover) ->
        val ordered = members.getValue(geo).map { photos.getValue(it) }.sortedWith(photoOrder)
        val frames = if (ordered.size <= 3) ordered
            else listOf(ordered.first(), ordered[ordered.size / 2], ordered.last())
        Area(geo, cover, ordered.size, frames)
    }
        .sortedByDescending { it.count }
    return areas to members
}

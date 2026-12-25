package info.rowesk.triptych

import org.json.JSONArray
import org.json.JSONObject

// Preserve the version 1 format. Parse a complete record before touching the current project.
internal data class Project(
    val album: Album, val name: String, val folder: String, val copies: Map<Int, String>,
    val pins: Set<String>, val digests: Map<String, String>, val export: JSONObject?,
    val recipe: EditRecipe? = null, val coverUri: String? = null,
    val coverFocus: Float? = null, val updatedAt: Long = 0L, val libraryId: String? = null
) {
    fun encode(): String {
        val moments = JSONArray()
        val uris = hashSetOf<String>()
        album.moments.forEach { m ->
            val frames = JSONArray()
            m.frames.forEach { f ->
                uris.add(f.photo.uri)
                frames.put(JSONArray().put(f.photo.uri).put(f.photo.time).put(f.reason).put(f.photo.dateSource.name))
            }
            moments.put(JSONObject().put("frames",frames).put("choice",m.choice))
        }
        return JSONObject().put("name",name).put("folder",folder).put("date",album.byDate)
            .put("shortOf", album.shortOf).put("moments",moments).put("copies",JSONObject(copies.mapKeys { it.key.toString() }))
            .put("libraryId",libraryId).put("updatedAt",updatedAt).put("cover",coverUri?.takeIf { it in album.pickIds() })
            .put("focus",coverFocus?.toDouble())
            .put("pins",JSONArray(pins.intersect(uris)))
            .put("digests",JSONObject(digests.filterKeys { it in uris }))
            .put("export",export).put("recipe",recipe?.encode()).toString()
    }

    companion object {
        private fun source(value: Any): String {
            require(value is String && value.startsWith("content://") && value.length in 11..8192)
            return value
        }

        fun decode(raw: String): Project {
            val json = JSONObject(raw)
            val items = json.getJSONArray("moments")
            require(items.length() in 1..MAX_PICKS)
            val seen = mutableSetOf<String>()
            val album = Album(List(items.length()) { i ->
                val m = items.getJSONObject(i)
                val frames = m.getJSONArray("frames")
                require(frames.length() in 1..7)
                val index = m.get("choice") as Int
                require(index in 0 until frames.length())
                Moment(List(frames.length()) { j ->
                    val f = frames.getJSONArray(j)
                    val uri = source(f.get(0))
                    require(seen.add(uri))
                    Frame(Photo(uri, f.getLong(1)).withDateSource(f.optString(3)), f.get(2) as String)
                }, index)
            }, json.get("date") as Boolean, json.optInt("shortOf").takeIf { it in (items.length()+1)..MAX_PICKS })
            val folder = json.get("folder") as String
            require(folder.isEmpty() || folder.length <= 160 && folder != "." && folder != ".." &&
                folder.none { it < ' ' || it in "/\\" })
            val files = json.getJSONObject("copies")
            val copies = files.keys().asSequence().associate { key ->
                val position = key.toInt()
                require(position in album.moments.indices && position.toString() == key && folder.isNotEmpty())
                position to source(files.get(key))
            }
            require(copies.values.distinct().size == copies.size)
            val pinned = json.optJSONArray("pins") ?: JSONArray()
            val pins = List(pinned.length()) { source(pinned.get(it)) }.toSet()
            require(seen.containsAll(pins))
            val hashes = json.optJSONObject("digests")
            val digests = seen.mapNotNull { uri -> hashes?.optString(uri)?.takeIf { it.isNotBlank() }?.let { uri to it } }.toMap()
            val cover = json.optString("cover").takeIf { it in album.pickIds() }
            return Project(album,json.get("name") as String,folder,copies,pins,digests,json.optJSONObject("export"),
                json.optJSONObject("recipe")?.let { runCatching { EditRecipe.decode(it) }.getOrNull() },
                cover, json.optDouble("focus").toFloat().takeIf { cover != null && it in 0f..1f },
                json.optLong("updatedAt"), json.optString("libraryId").takeIf { it.isNotEmpty() }?.let {
                    java.util.UUID.fromString(it).toString()
                })
        }
    }
}

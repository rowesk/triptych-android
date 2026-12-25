package info.rowesk.triptych

import kotlinx.coroutines.*
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

// The draft names an immutable pool so a failed replacement cannot corrupt
// the previous edit. Never persist model vectors, face scores or thumbnails.
internal data class EditRecipe(val id: String, val direction: Direction, val removed: Set<String>) {
    fun encode() = JSONObject().put("id",id).put("style",direction.style.name)
        .put("emphasis",direction.emphasis.name).put("removed",JSONArray(removed))

    companion object {
        fun decode(json: JSONObject): EditRecipe {
            val id = UUID.fromString(json.getString("id")).toString()
            val direction = Direction(AlbumStyle.valueOf(json.getString("style")),
                Emphasis.valueOf(json.getString("emphasis")))
            val removed = json.getJSONArray("removed")
            return EditRecipe(id,direction,List(removed.length()) { removed.getString(it) }.toSet())
        }
    }
}

private val Trip.poolDir get() = app.noBackupFilesDir.resolve("edit-pools")
internal fun Trip.prunePools(keep: String?) {
    val saved = albums.mapNotNullTo(hashSetOf()) { it.pool }
    poolDir.listFiles()?.filter { it.name != keep && it.name !in saved }?.forEach { it.delete() }
}

internal fun Trip.writePool(state: Refinement) {
    val rows = JSONArray()
    for (c in state.candidates) {
        rows.put(JSONArray().put(c.photo.uri).put(c.photo.time).put(c.hash).put(c.light)
            .put(c.focus).put(c.digest).put(c.pixels).put(c.photo.dateSource.name))
    }
    poolDir.mkdirs()
    File(poolDir,state.id).outputStream().use {
        it.write(rows.toString().toByteArray())
        it.fd.sync()
    }
}

internal fun Trip.readPool(recipe: EditRecipe): Refinement? = runCatching {
    val rows = JSONArray(File(poolDir,recipe.id).readText())
    require(rows.length() in 1..MAX_SOURCE)
    val pool = List(rows.length()) { i ->
        val row = rows.getJSONArray(i)
        val uri = row.getString(0)
        require(uri.startsWith("content://"))
        Candidate(Photo(uri,row.getLong(1)).withDateSource(row.optString(7)),row.getLong(2),row.getInt(3),row.getDouble(4),
            row.getString(5),row.getLong(6))
    }
    Refinement(recipe.id,pool,emptyMap(),recipe.direction)
}.getOrNull()

internal suspend fun Trip.acceptLocal(result: Album, candidates: List<Candidate>, features: Map<String,Signals>) {
    val state = Refinement(UUID.randomUUID().toString(),candidates,features)
    acceptResult(result,state)
}

// Only rebuild after process death or an explicit addition from outside
// the original set. Keep this work separate from any unfinished import.
internal suspend fun Trip.reloadAnalysis(state: Refinement) {
    val known = state.candidates.associateBy { it.photo.uri }
    val additions = album.moments.map { it.pick.photo }.filterNot { it.uri in known }
    val extra = withContext(Dispatchers.IO) {
        additions.map { photo ->
            val item = resolver.measure(photo)
            if (editor.digests[photo.uri]?.let { it != item.digest } == true)
                throw ReviewError("A photo changed. Replace it before refining.")
            item
        }
    }
    val pool = state.candidates + extra
    val missing = pool.filter { it.photo.uri !in state.features && it.photo.uri !in editor.removed }
    val scan = analyse(missing,emptyMap(),mutableMapOf())
    val features = state.features + scan.features
    if (!features.keys.containsAll(album.pickIds()))
        throw ReviewError("Couldn’t reopen every pick. Check photo access or replace missing photos.")
    state.candidates = pool.filter { it.photo.uri in features }
    state.features = features
    editor.digests = editor.digests + state.candidates.associate { it.photo.uri to it.digest }
    if (state.candidates.size < pool.size - editor.removed.size)
        error = "Some originals changed or could not be opened. Only available photos will appear."
}

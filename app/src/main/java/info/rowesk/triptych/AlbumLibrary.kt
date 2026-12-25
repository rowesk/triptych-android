package info.rowesk.triptych

import android.util.AtomicFile
import java.io.File
import java.util.UUID

internal data class AlbumEntry(
    val id: String, val title: String, val count: Int, val cover: Photo,
    val focus: Float?, val updatedAt: Long, val pool: String?
)

internal fun Project.entry(): AlbumEntry {
    val cover = album.moments.firstOrNull { it.pick.photo.uri == coverUri } ?: album.moments[album.order.first()]
    return AlbumEntry(requireNotNull(libraryId), name, album.moments.size, cover.pick.photo, coverFocus, updatedAt, recipe?.id)
}

// Only the working draft changes on individual edits. Saving replaces one record,
// even when two trips have the same title. Gallery receipts stay with the draft.
internal class AlbumLibrary(private val directory: File) {
    val exists get() = directory.exists()

    private fun record(id: String): AtomicFile {
        require(UUID.fromString(id).toString() == id)
        return AtomicFile(File(directory, id))
    }

    fun read(id: String) = Project.decode(record(id).readFully().decodeToString()).also {
        require(it.libraryId == id && it.folder.isEmpty() && it.copies.isEmpty() && it.export == null)
    }

    fun entries(): List<AlbumEntry> = directory.listFiles().orEmpty().asSequence()
        .filter { it.isFile && !it.name.endsWith(".new") }
        .map { it.name.removeSuffix(".bak") }.distinct()
        .mapNotNull { runCatching { read(it).entry() }.getOrNull() }
        .sortedByDescending { it.updatedAt }.toList()

    fun save(project: Project): String {
        require(project.folder.isEmpty() && project.copies.isEmpty() && project.export == null)
        val raw = project.encode()
        val id = requireNotNull(Project.decode(raw).libraryId)
        val file = record(id)
        val stream = file.startWrite()
        try {
            stream.write(raw.toByteArray())
            stream.fd.sync()
            file.finishWrite(stream)
        } catch (failure: Exception) {
            file.failWrite(stream)
            throw failure
        }
        check(file.readFully().decodeToString() == raw)
        return raw
    }

    fun remove(id: String) {
        val file = record(id)
        file.delete()
        check(!file.baseFile.exists())
    }
}

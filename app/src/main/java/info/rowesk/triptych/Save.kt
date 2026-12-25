package info.rowesk.triptych

import android.content.ContentResolver
import android.content.Intent
import android.net.Uri
import androidx.compose.runtime.*
import androidx.core.net.toUri
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.FileNotFoundException
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.UUID

internal fun Album.suggestedName(): String {
    val first = moments.mapNotNull { it.pick.photo.takeIf { p -> p.knownDate }?.time }.minOrNull()?.localDate() ?: LocalDate.now()
    val date = first.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM))
    val suggested = "Trip $date"
    return if (albumProblem(suggested) == null) suggested else "Trip $first"
}

// Size metadata can be missing even for a readable image. Stop as soon as a
// single original opens. A partial grant should still allow the accessible copies.
internal fun ContentResolver.canReadAny(photos: List<Photo>): Boolean = photos.any { photo ->
    try {
        openInputStream(photo.uri.toUri())?.use { it.read() >= 0 } == true
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        false
    }
}

internal class SaveState {
    // Screen state survives the verification pass after returning from another app.
    var previewedFolder by mutableStateOf("")
    var detailsOpen by mutableStateOf(false)
    var filesOpen by mutableStateOf(false)
    var returnFile: Int? = null
    var repairOpen by mutableStateOf<Int?>(null)
    var showIndividual by mutableStateOf(false)
    var mismatch by mutableStateOf<Int?>(null)
    var id by mutableStateOf("")
    val started get() = id.isNotEmpty()
    var running by mutableStateOf(false)
    var stopping by mutableStateOf(false)
    var omitted by mutableStateOf(emptySet<Int>())
    var receipts by mutableStateOf(emptyMap<Int, Receipt>())
    var filenames by mutableStateOf(emptyMap<Int, String>())
    var problems by mutableStateOf(emptyMap<Int, String>())
    var staged by mutableStateOf(emptySet<Int>())
    var checking by mutableStateOf(false)

    fun stop() { if (running) stopping = true }

    fun reset() {
        previewedFolder = ""
        detailsOpen = false
        filesOpen = false
        returnFile = null
        repairOpen = null
        showIndividual = false
        mismatch = null
        id = ""
        running = false
        stopping = false
        checking = false
        omitted = emptySet()
        receipts = emptyMap()
        staged = emptySet()
        filenames = emptyMap()
        problems = emptyMap()
    }

    fun begin() {
        id = UUID.randomUUID().toString()
    }

    fun toJson(): JSONObject {
        val records = JSONArray()
        for ((position, receipt) in receipts) {
            records.put(JSONObject().put("position", position).put("uri", receipt.uri)
                .put("fingerprint", receipt.fingerprint).put("checksum", receipt.checksum)
                .put("published", receipt.published))
        }
        return JSONObject().put("id", id).put("omitted", JSONArray(omitted.toList()))
            .put("receipts", records).put("problems", JSONObject(problems.mapKeys { it.key.toString() }))
    }

    // Validate the entire record before replacing a working session. A pending URI
    // can later be published, so it must refer to an actual primary image row.
    fun restore(data: JSONObject?, folder: String, copies: Map<Int, String>, albumSize: Int = MAX_PICKS) {
        require(albumSize in 1..MAX_PICKS)
        val positions = 0 until albumSize
        val destination = Regex("content://media/external_primary/images/media/[1-9][0-9]*")
        require(copies.all { (i, uri) -> i in positions && destination.matches(uri) })
        require(copies.values.toSet().size == copies.size)
        require(folder.isNotEmpty() || copies.isEmpty())
        if (data == null) {
            reset()
            if (folder.isNotEmpty()) begin()
            receipts = copies.mapValues { Receipt(it.value) }
            return
        }
        val export = data.get("id") as String
        require(if (folder.isEmpty()) export.isEmpty() else UUID.fromString(export).toString() == export)
        val skipped = data.getJSONArray("omitted")
        val records = data.getJSONArray("receipts")
        val errors = data.getJSONObject("problems")
        val limit = if (export.isEmpty()) 0 else albumSize
        require(skipped.length() <= limit && records.length() <= limit && errors.length() <= limit)
        val ignored = List(skipped.length()) { skipped.get(it) as Int }.toSet()
        require(ignored.size == skipped.length() && ignored.all { it in positions && it !in copies })
        val parsed = mutableMapOf<Int, Receipt>()
        val hash = Regex("[A-Za-z0-9+/]{43}=")
        repeat(records.length()) {
            val item = records.getJSONObject(it)
            val position = item.get("position") as Int
            require(position in positions && position !in parsed)
            val receipt = Receipt(item.get("uri") as String, item.get("fingerprint") as String,
                item.get("checksum") as String, item.get("published") as Boolean)
            require(destination.matches(receipt.uri))
            require((hash.matches(receipt.fingerprint) && hash.matches(receipt.checksum)) ||
                (receipt.published && receipt.fingerprint.isEmpty() && receipt.checksum.isEmpty()))
            parsed[position] = receipt
        }
        require(parsed.values.map { it.uri }.toSet().size == parsed.size)
        require(copies.all { (i, uri) -> parsed[i]?.uri == uri && parsed[i]?.published == true })
        val reasons = errors.keys().asSequence().associate { key ->
            val index = key.toInt()
            require(index in positions && index.toString() == key)
            index to (errors.get(key) as String).also { require(it.length <= 512) }
        }
        reset()
        id = export
        omitted = ignored
        receipts = parsed
        problems = reasons
    }

}

internal val Trip.readyToShare: Boolean
    get() = !saving.checking && saved > 0 && album.order.indices.all { it in copies || it in saving.omitted }

internal fun Trip.pickAt(position: Int) = album.moments[album.order[position]].pick.photo

internal fun Trip.expectedFingerprint(position: Int): String? {
    val uri = pickAt(position).uri
    return saving.receipts[position]?.fingerprint?.takeIf { it.isNotEmpty() }
        ?: editor.digests[uri] ?: imports.digests[uri]
}

// Receipts survive loss of access. Only rows verified in this pass enter the share list.
// Reopening a draft never publishes, deletes or restores a file.
internal suspend fun Trip.verifyCopies() {
    if (!saving.started) return
    val export = saving.id
    val target = folder
    val records = saving.receipts
    val intended = album.order.indices.filterNot { it in saving.omitted }
    saving.checking = true
    try {
        val checks = withContext(Dispatchers.IO) {
            records.filterKeys { it in intended }.mapValues { resolver.checkFile(it.value, target) }
        }
        if (saving.id != export || records != saving.receipts) return
        val updated = records + checks.mapValues { it.value.receipt }
        saving.receipts = updated
        saving.staged = checks.filterValues { it.status == FileStatus.STAGED }.keys
        saving.problems = saving.problems.filterKeys { it !in checks } +
            checks.filterValues { it.status != FileStatus.SAVED }.mapValues { it.value.status.reason }
        saving.filenames = checks.mapValues { it.value.name }
        copies = checks.filterValues { it.status == FileStatus.SAVED }.mapValues { it.value.receipt.uri }
        saved = copies.size
        if (updated != records) remember()
    } finally {
        if (saving.id == export) saving.checking = false
    }
}

private const val NO_SPACE = "Free up space on your phone and retry."
private const val NO_RECEIPT = "Triptych couldn't record the save. Free some space before trying again."

private suspend fun Trip.saveOne(position: Int) {
    val previous = saving.receipts[position]
    val source = pickAt(position)
    val expected = expectedFingerprint(position)
    val receipt = if (position in saving.staged) {
        checkNotNull(previous)
    } else {
        val pending = withContext(Dispatchers.IO) {
            resolver.stagePhoto(source, folder, position, saving.id, expected, previous)
        }
        val old = saving.receipts
        saving.receipts = old + (position to pending)
        // The durable receipt closes the process-death gap on either side of publish.
        if (!remember()) {
            saving.receipts = old
            withContext(Dispatchers.IO) { resolver.discardPending(pending.uri.toUri()) }
            throw ReviewError(NO_RECEIPT)
        }
        pending
    }
    withContext(Dispatchers.IO) { resolver.publish(receipt, folder) }
}

private suspend fun Trip.failureReason(failure: Exception, position: Int): String {
    if (failure is ReviewError) return failure.message.orEmpty()
    if (failure is SecurityException) return "Access changed. Choose the original again to allow access."
    val space = withContext(Dispatchers.IO) { app.estimateSpace(listOf(pickAt(position))) }
    return when {
        space.insufficient -> NO_SPACE
        failure is FileNotFoundException -> "The file is offline or missing. Download it or find the original."
        else -> "Couldn't copy the file. Check storage and access, or choose the original again."
    }
}

fun Trip.save() = saveMissing()

// A retry covers only the gaps the user saw. If another copy disappeared in the
// meantime, report it and wait for a fresh decision before recreating it.
internal fun Trip.saveMissing(only: Int? = null, previewedFolder: String? = null, exportName: String = name) {
    if (albumProblem(exportName) != null || album.moments.isEmpty() || saving.checking || saving.running) return
    val targets = album.order.indices.filter {
        it !in copies && it !in saving.omitted && (only == null || it == only)
    }
    if (targets.isEmpty()) return
    work("Checking your album") {
        saving.mismatch = null
        saving.repairOpen = null
        saving.running = true
        saving.stopping = false
        try {
            if (!saving.started) {
                val actual = withContext(Dispatchers.IO) { resolver.freeName(exportName.trim()) }
                if (previewedFolder != null && previewedFolder != actual) {
                    throw ReviewError("That folder is now in use. Change the name and check the new path.")
                }
                name = exportName.trim()
                folder = actual
                saving.begin()
                if (!remember()) {
                    saving.reset()
                    folder = ""
                    throw ReviewError(NO_RECEIPT)
                }
            } else verifyCopies()
            val missing = targets.filterNot { it in copies }
            val newFiles = missing.filterNot { it in saving.staged }.map { pickAt(it) }
            val space = withContext(Dispatchers.IO) { app.estimateSpace(newFiles) }
            val failures = mutableMapOf<Int, String>()
            var stopped = false
            for ((attempt, position) in missing.withIndex()) {
                if (saving.stopping) {
                    stopped = true
                    break
                }
                updateProgress("Saving photo", position + 1, album.moments.size)
                try {
                    if (space.insufficient && position !in saving.staged) throw ReviewError(NO_SPACE)
                    saveOne(position)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (failure: Exception) {
                    val reason = failureReason(failure, position)
                    failures[position] = reason
                    if (reason == NO_RECEIPT) break
                }
            }
            progress = "Checking saved files"
            verifyCopies()
            saving.problems += failures.filterKeys { it !in copies && it !in saving.staged }
            go(Step.SAVED)
            val recorded = remember()
            error = when {
                !recorded -> NO_RECEIPT
                stopped -> "Save stopped. You can finish the remaining photos here."
                saved == 0 -> "No photos saved. Check the details below."
                !readyToShare -> "Check the missing photos below."
                else -> ""
            }
        } finally {
            saving.running = false
            saving.stopping = false
        }
    }
}

internal fun Trip.leaveOut(position: Int) {
    if (position in copies || position !in album.order.indices || saving.checking) return
    saving.repairOpen = null
    saving.mismatch = null
    val before = saving.omitted
    saving.omitted = if (position in before) before - position else before + position
    if (!remember()) {
        saving.omitted = before
        error = NO_RECEIPT
    } else error = ""
}

internal fun Trip.editAsNew(rename: Boolean = false) {
    if (saving.checking || saving.running) return
    val previous = saving.toJson()
    val target = folder
    val existing = copies
    val previousId = libraryId
    libraryId = null
    saving.reset()
    copies = emptyMap()
    saved = 0
    folder = ""
    if (remember()) {
        go(if (rename) Step.NAME else Step.RESULTS)
    } else {
        libraryId = previousId
        folder = target
        copies = existing
        saved = existing.size
        saving.restore(previous, target, existing)
        error = NO_RECEIPT
    }
}

internal fun Trip.relink(position: Int, uri: Uri, exportId: String) {
    val naming = (page == Step.NAME || page == Step.ALBUM || page == Step.GALLERY) && !saving.started
    if (saving.id != exportId || (!naming && page != Step.SAVED) ||
        position in copies || position !in album.order.indices || position in saving.omitted) return
    work("Checking photo ${position + 1}") {
        val expected = expectedFingerprint(position)
        val picked = withContext(Dispatchers.IO) { resolver.measure(resolver.picked(uri)) }
        if (expected == null || expected != picked.digest) {
            saving.mismatch = position
            saving.repairOpen = position
            saving.showIndividual = true
            return@work
        }
        withContext(Dispatchers.IO) {
            runCatching { resolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
        }
        // Preserve the original capture time so date ordering cannot move any receipts.
        val index = album.order[position]
        val previous = album
        val old = album.moments[index]
        val oldUri = old.pick.photo.uri
        val previousCover = coverUri
        val previousPins = editor.pins
        val previousDigests = editor.digests
        val frames = old.frames.toMutableList()
        frames[old.choice] = old.pick.copy(photo = old.pick.photo.copy(uri = uri.toString()))
        album = album.copy(moments = album.moments.toMutableList().apply { set(index, old.copy(frames = frames)) })
        editor.digests = editor.digests + (uri.toString() to picked.digest)
        if (previousCover == oldUri) coverUri = uri.toString()
        if (oldUri in previousPins) editor.pins = previousPins - oldUri + uri.toString()
        if (!remember()) {
            coverUri = previousCover
            editor.pins = previousPins
            editor.digests = previousDigests
            album = previous
            throw ReviewError(NO_RECEIPT)
        }
        editor.undo = null
        editor.change = ""
        saving.mismatch = null
        saving.repairOpen = null
        if (!naming) saving.problems = saving.problems + (position to "Found the original. Restore a copy when you're ready.")
    }
}

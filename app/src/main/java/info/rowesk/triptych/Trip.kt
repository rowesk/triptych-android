package info.rowesk.triptych

import android.app.Application
import android.content.Intent
import android.util.AtomicFile
import androidx.compose.runtime.*
import androidx.core.net.toUri
import androidx.core.content.edit
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.*
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate

enum class Step { WELCOME, KEY, SOURCE, DATES, PLACE, APPROVE, RESULTS, PHOTO, NAME, LIBRARY, ALBUM, GALLERY, SAVED, HELP }
data class Area(val geo: Geo, val cover: Photo, val count: Int, val frames: List<Photo> = listOf(cover))

class Trip(internal val app: Application) : AndroidViewModel(app) {
    internal val resolver = app.contentResolver
    internal val prefs = app.getSharedPreferences("project",0)
    internal var provider by mutableStateOf(Provider.TERRA)
        private set
    internal var key by mutableStateOf("")
    internal var transport: ((String, ByteArray) -> String)? = null
    private var afterKey = Step.SOURCE
    private var beforeHelp = Step.WELCOME
    internal var fromPicker = false
    private var job: Job? = null
    private var cancellable by mutableStateOf(false)
    internal var batch by mutableStateOf(emptyList<Photo>())
    internal var tags by mutableStateOf(emptyMap<Photo,Geo>())
    internal var copies by mutableStateOf(emptyMap<Int, String>())
    internal var imports by mutableStateOf(ImportState())
    internal val editor = EditorState()
    internal val saving = SaveState()
    internal val sharing = ShareState(app)
    internal val reviewState = ReviewState(prefs)
    var page by mutableStateOf(Step.WELCOME)
    var lastErrorCode by mutableStateOf("")
    private var message by mutableStateOf("")
    var error: String
        get() = message
        set(value) {
            if (value.isNotBlank()) lastErrorCode = diagnosticCode(page)
            message = value
        }
    internal var viewingAlbum by mutableStateOf(false)
    internal var coverUri by mutableStateOf<String?>(null)
    internal var coverFocus by mutableStateOf<Float?>(null)
    internal var draftUpdatedAt by mutableLongStateOf(0L)
    internal var importUpdatedAt by mutableLongStateOf(0L)
    internal var stage by mutableStateOf<ProgressStage?>(null)
        private set
    private var status by mutableStateOf("")
    var progress: String
        get() = status
        set(value) {
            stage = null
            status = value
        }

    internal fun updateProgress(action: String, current: Int, total: Int) {
        stage = ProgressStage(action, current, total)
        status = "$action $current of $total"
    }

    var from by mutableStateOf(LocalDate.now().minusDays(6))
    var through by mutableStateOf(LocalDate.now())
    var usePlace by mutableStateOf(false)
    var includeUnknown by mutableStateOf(false)
    var areas by mutableStateOf(emptyList<Area>())
    var previews by mutableStateOf(emptyList<Preview>())
    var excluded by mutableStateOf(emptySet<String>())
    var originalCount by mutableIntStateOf(0)
    var failed by mutableIntStateOf(0)
    var album by mutableStateOf(Album(emptyList()))
    var name by mutableStateOf("")
    var slot by mutableIntStateOf(0)
    var choice by mutableIntStateOf(0)
    var saved by mutableIntStateOf(0)
    var folder by mutableStateOf("")
    var hasDraft by mutableStateOf(false)
    internal val library = AlbumLibrary(app.noBackupFilesDir.resolve("albums"))
    internal var albums by mutableStateOf(emptyList<AlbumEntry>())
        private set
    internal var libraryId by mutableStateOf<String?>(null)
    internal val inLibrary get() = libraryId != null && !saving.started &&
        albums.any { it.id == libraryId && it.updatedAt == draftUpdatedAt }
    internal val needsReplace get() = hasDraft && !inLibrary && !readyToShare
    private var beforeGallery = Step.NAME
    private var beforeAlbum = Step.LIBRARY
    var hasImport by mutableStateOf(false)
    var temporaryAccess by mutableStateOf(false)
        private set
    var draftTitle by mutableStateOf("")
    val hasKey get() = key.isNotEmpty()
    val unknownCount get() = batch.size-tags.size
    val selected get() = previews.filterNot { it.photo.uri in excluded }
    val canCancel get() = cancellable || reviewState.running || saving.running
    val savedPhotos get() = copies.toSortedMap().values.map { Photo(it,0) }
    private val manifest = AtomicFile(app.noBackupFilesDir.resolve("selection.json"))
    private companion object {
        // A replacement activity must read behind any write or deletion still in progress.
        @OptIn(ExperimentalCoroutinesApi::class)
        val storage = Dispatchers.IO.limitedParallelism(1)
    }
    private var writer: Job? = null
    private var loaded = false

    fun go(step: Step) {
        viewingAlbum = false
        if (step == Step.HELP && page != Step.HELP) beforeHelp = page
        if (step == Step.GALLERY && page != step) beforeGallery = page
        if (step == Step.ALBUM && page != Step.GALLERY && page != Step.ALBUM)
            beforeAlbum = if (page == Step.WELCOME) Step.WELCOME else Step.LIBRARY
        if (page != step && (page == Step.SAVED || page == Step.NAME || page == Step.ALBUM)) sharing.reset()
        if (page == Step.APPROVE && step == Step.WELCOME && hasImport) rememberImport()
        error = ""
        page = step
    }

    fun addKey(next: Step) {
        afterKey = next
        go(Step.KEY)
    }
    internal fun acceptKey(raw: String, chosen: Provider = provider) {
        val text = raw.trim()
        if (!chosen.accepts(text)) {
            error = "Paste a valid ${chosen.company} API key. Check the selected provider."
            return
        }
        provider = chosen
        key = text
        go(afterKey)
    }
    fun forget() { key = ""; go(if (page == Step.KEY) afterKey else Step.WELCOME) }
    fun start() {
        discardImport()
        from = LocalDate.now().minusDays(6)
        through = LocalDate.now()
        go(Step.SOURCE)
    }
    fun back() {
        if (viewingAlbum) { viewingAlbum = false; return }
        if (progress.isNotEmpty()) {
            when {
                reviewState.running -> { reviewState.stop(); progress = "Stopping after this request" }
                saving.running -> { saving.stop(); progress = "Stopping after this photo" }
                cancellable -> job?.cancel()
            }
            return
        }
        if (editorBack()) return
        go(when (page) {
            Step.KEY -> afterKey
            Step.HELP -> beforeHelp
            Step.WELCOME,Step.SOURCE,Step.RESULTS,Step.SAVED,Step.LIBRARY -> Step.WELCOME
            Step.GALLERY -> beforeGallery
            Step.ALBUM -> beforeAlbum
            Step.DATES -> Step.SOURCE
            Step.PLACE -> Step.DATES
            Step.APPROVE -> if (fromPicker) Step.SOURCE else if (usePlace && areas.isNotEmpty()) Step.PLACE else Step.DATES
            Step.PHOTO,Step.NAME -> Step.RESULTS
        })
    }
    internal fun work(title: String, cancel: Boolean = false, run: suspend () -> Unit) {
        if (job?.isActive == true) return
        error = ""
        progress = title
        cancellable = cancel
        job = viewModelScope.launch {
            try { run() }
            catch (e: CancellationException) { throw e }
            catch (e: ReviewError) { error = e.message.orEmpty() }
            catch (_: Exception) { error = "Could not read or write these photos. Check access and free space, then try again." }
            finally { progress = ""; cancellable = false }
        }
    }

    private fun project() = Project(album,name,folder,copies,editor.pins,editor.digests,saving.toJson(),
        editor.refinement?.let { EditRecipe(it.id,it.applied,editor.removed) },
        coverUri, coverFocus, maxOf(System.currentTimeMillis(), draftUpdatedAt + 1), libraryId)

    // A pending MediaStore row must never be published if commit failed.
    private fun storeDraft(encoded: String?): Boolean {
        val edit = prefs.edit()
        edit.putString("draft",encoded)
        return edit.commit()
    }

    internal fun remember(): Boolean {
        val record = project()
        val ok = runCatching {
            val encoded = record.encode()
            Project.decode(encoded)
            storeDraft(encoded)
        }.getOrDefault(false)
        if (ok) {
            draftUpdatedAt = record.updatedAt
            hasDraft = true
            draftTitle = folder.ifBlank { name }
        } else error = "Couldn’t keep that change. Free some space and try again."
        return ok
    }

    private fun install(p: Project) {
        saving.restore(p.export,p.folder,p.copies,p.album.moments.size)
        libraryId = p.libraryId?.takeIf { id -> albums.any { it.id == id } }
        album = p.album
        coverUri = p.coverUri
        coverFocus = p.coverFocus
        draftUpdatedAt = p.updatedAt
        name = p.name
        folder = p.folder
        copies = p.copies
        saved = 0
        slot = 0
        choice = album.moments.first().choice
        editor.reset()
        editor.pins = p.pins
        editor.digests = p.digests
        draftTitle = folder.ifBlank { name }
        hasDraft = true
    }

    // The previous project and its grants remain usable until the new record is durable.
    internal suspend fun acceptResult(result: Album, state: Refinement? = null) {
        val keep = result.moments.flatMap { it.frames }.mapTo(mutableSetOf()) { it.photo.uri }
        val pins = imports.pins.intersect(result.moments.map { it.pick.photo.uri }.toSet())
        val next = Project(result,result.suggestedName(),"",emptyMap(),pins,
            imports.digests.filterKeys { it in keep },null,
            state?.let { EditRecipe(it.id,it.applied,emptySet()) }, updatedAt = System.currentTimeMillis())
        val success = withContext(storage) {
            if (imports.direct.isNotEmpty()) retain(keep)
            val encoded = next.encode()
            Project.decode(encoded)
            if (state != null) writePool(state)
            storeDraft(encoded).also { if (it) prunePools(state?.id) }
        }
        if (!success) throw ReviewError("Free some space and reopen your picks.")
        install(next)
        beginEditSession()
        editor.refinement = state
        discardImport()
        go(Step.RESULTS)
    }

    private suspend fun readProject() {
        val raw = prefs.getString("draft",null) ?: return
        val parsed = withContext(storage) { Project.decode(raw) }
        loadAlbum(parsed)
    }

    private suspend fun loadAlbum(parsed: Project) {
        val state = withContext(storage) { parsed.recipe?.let { readPool(it) } }
        install(parsed)
        if (state != null) {
            editor.refinement = state
            editor.removed = parsed.recipe?.removed.orEmpty()
            editor.pool = state.candidates.map { it.photo }
            editor.digests = state.candidates.associate { it.photo.uri to it.digest } + editor.digests
        }
    }

    internal fun saveAlbum() {
        if (saving.started || album.moments.isEmpty() || nameFeedback(name) != null) return
        work("Saving your album") {
            val record = project().copy(name = name.trim(), export = null,
                libraryId = libraryId ?: java.util.UUID.randomUUID().toString())
            val linked = withContext(storage) {
                val encoded = library.save(record)
                storeDraft(encoded)
            }
            albums = listOf(record.entry()) + albums.filterNot { it.id == record.libraryId }
            libraryId = record.libraryId
            draftUpdatedAt = record.updatedAt
            name = record.name
            draftTitle = name
            hasDraft = true
            go(Step.ALBUM)
            if (!linked) error = "Album saved. Reopen it from My albums if your last draft looks different."
        }
    }

    internal fun openAlbum(id: String) {
        work("Opening your album") {
            val record = withContext(storage) {
                val saved = library.read(id)
                if (!storeDraft(saved.encode())) throw ReviewError("Free some space to open this album.")
                saved
            }
            loadAlbum(record)
            tidyLibrary()
            go(Step.ALBUM)
        }
    }

    internal fun removeAlbum(id: String) {
        work("Removing album") {
            val clear = libraryId == id && inLibrary
            withContext(storage) {
                if (clear && !storeDraft(null))
                    throw ReviewError("Couldn’t clear your last album. Try again.")
                library.remove(id)
            }
            albums = albums.filterNot { it.id == id }
            if (clear) resetDraft() else if (libraryId == id) libraryId = null
            tidyLibrary()
            if (albums.isEmpty()) go(Step.WELCOME)
        }
    }

    private suspend fun tidyLibrary() {
        val keep = draftGrants()
        imports.direct.mapTo(keep) { it.uri }
        val pool = editor.refinement?.id
        withContext(storage) {
            prunePools(pool)
            runCatching { releaseExcept(keep) }
        }
    }

    fun restore() {
        work("Checking your album") {
            if (!hasDraft) readProject()
            if (!hasDraft) throw ReviewError("There’s no saved selection on this phone.")
            go(if (saving.started) Step.SAVED else if (inLibrary) Step.ALBUM else Step.RESULTS)
            if (saving.started) verifyCopies()
        }
    }

    fun onResume() {
        if (!loaded) {
            loaded = true
            if (!library.exists && !prefs.contains("draft") &&
                !manifest.baseFile.exists() && !app.noBackupFilesDir.resolve("selection.json.bak").exists()) return
            work("Opening your trip") {
                albums = withContext(storage) { library.entries() }
                try {
                    readProject()
                    if (saving.started) verifyCopies()
                } catch (e: CancellationException) { throw e }
                catch (_: Exception) { error = "Couldn’t open your last album. Your Gallery copies are still on your phone." }
                try { readImport() }
                catch (e: CancellationException) { throw e }
                catch (_: Exception) { error = "Couldn’t reopen the unfinished selection." }
            }
        } else if (saving.started && (page == Step.WELCOME || page == Step.SAVED)) {
            work("Checking your album") { verifyCopies() }
        }
    }

    fun resumeImport() {
        if (previews.isNotEmpty()) go(Step.APPROVE)
        else error = "Choose photos to start a selection."
    }

    // Only the newest immutable snapshot goes to disk. Never write a credential or raw GPS tag.
    internal fun rememberImport() {
        hasImport = previews.isNotEmpty()
        importUpdatedAt = System.currentTimeMillis()
        writer?.cancel()
        writer = viewModelScope.launch {
            yield()
            if (!writeImport()) error = "Free some space to keep this selection if you leave the app."
        }
    }

    internal suspend fun flushImport(): Boolean {
        writer?.cancelAndJoin()
        return writeImport()
    }

    private suspend fun writeImport(): Boolean {
        if (previews.isEmpty()) return false
        val state = imports.snapshot()
        val direct = imports.direct
        val frozen = previews
        val omitted = excluded
        val header = JSONObject().put("from",from.toEpochDay()).put("through",through.toEpochDay())
            .put("picker",fromPicker).put("place",usePlace).put("unknown",includeUnknown)
            .put("updatedAt",importUpdatedAt).put("count",originalCount).put("failed",failed)
        return withContext(storage) {
            try {
                val json = header.put("source",state()).put("previews",JSONArray(frozen.map { it.record() }))
                    .put("excluded",JSONArray(omitted))
                val stream = manifest.startWrite()
                try {
                    stream.write(json.toString().toByteArray())
                    manifest.finishWrite(stream)
                } catch (e: Exception) {
                    manifest.failWrite(stream)
                    throw e
                }
                reclaimPreviews(frozen)
                val picked = direct.mapTo(hashSetOf()) { it.uri }
                // Keep the reviewed shortlist ahead of skipped shots without evicting the last album.
                val priority = frozen.asSequence().map { it.photo.uri }.filter { it in picked && it !in omitted }
                val granted = retain((priority + picked.asSequence()).distinct().take(MAX_PHOTOS).toSet())
                if (previews === frozen) temporaryAccess = !granted || picked.size > MAX_PHOTOS
                true
            } catch (_: Exception) { false }
        }
    }

    private suspend fun readImport() {
        val raw = withContext(storage) {
            try { JSONObject(String(manifest.readFully())) }
            catch (_: java.io.FileNotFoundException) { null }
        } ?: return
        val (state,frozen,omitted) = withContext(storage) {
            val state = ImportState().apply { restore(raw.getJSONObject("source")) }
            val rows = raw.getJSONArray("previews")
            require(rows.length() in 1..MAX_SOURCE)
            val previews = List(rows.length()) { restorePreview(rows.getJSONObject(it)) }
            require(previews.map { it.photo.uri }.toSet().size == previews.size)
            require(previews.all { it.photo.uri in state.digests })
            val omitted = raw.getJSONArray("excluded")
            Triple(state,previews,List(omitted.length()) { omitted.getString(it) }.toSet())
        }
        val start = LocalDate.ofEpochDay(raw.getLong("from"))
        val end = LocalDate.ofEpochDay(raw.getLong("through"))
        require(!end.isBefore(start))
        importUpdatedAt = raw.optLong("updatedAt")
        fromPicker = raw.getBoolean("picker")
        usePlace = raw.getBoolean("place")
        includeUnknown = raw.getBoolean("unknown")
        originalCount = raw.getInt("count")
        failed = raw.getInt("failed")
        from = start
        through = end
        imports = state
        val retained = withContext(storage) { resolver.persistedUriPermissions.map { it.uri.toString() }.toSet() }
        temporaryAccess = state.direct.any { it.uri !in retained }
        previews = frozen
        excluded = omitted
        hasImport = true
    }

    internal suspend fun retainEdits(uris: Set<String>) = withContext(storage) {
        retain(uris)
    }

    private fun retain(uris: Set<String>): Boolean {
        val retained = resolver.persistedUriPermissions.mapTo(hashSetOf()) { it.uri.toString() }
        var complete = true
        for (uri in uris) if (uri !in retained) {
            val link = uri.toUri()
            if (link.authority == app.packageName + ".share") continue
            runCatching { resolver.takePersistableUriPermission(link,Intent.FLAG_GRANT_READ_URI_PERMISSION) }
                .onFailure { complete = false }
        }
        return complete
    }
    private fun releaseExcept(keep: Set<String>) {
        val unused = resolver.persistedUriPermissions.associateBy { it.uri.toString() }.toMutableMap()
        unused.keys.removeAll(keep)
        for (entry in albums) {
            if (unused.isEmpty()) return
            val saved = library.read(entry.id)
            saved.album.moments.forEach { moment -> moment.frames.forEach { unused.remove(it.photo.uri) } }
            saved.recipe?.let { readPool(it) }?.candidates?.forEach { unused.remove(it.photo.uri) }
        }
        unused.values.forEach {
            runCatching { resolver.releasePersistableUriPermission(it.uri,Intent.FLAG_GRANT_READ_URI_PERMISSION) }
        }
    }
    private fun draftGrants(): MutableSet<String> {
        val keep = album.moments.flatMap { it.frames }.mapTo(hashSetOf()) { it.photo.uri }
        editor.refinement?.candidates?.mapTo(keep) { it.photo.uri }
        return keep
    }

    fun discardImport() {
        writer?.cancel()
        clearThumbs()
        hasImport = false
        importUpdatedAt = 0L
        temporaryAccess = false
        imports.reset()
        usePlace = false
        includeUnknown = false
        previews = emptyList()
        excluded = emptySet()
        originalCount = 0
        failed = 0
        batch = emptyList()
        tags = emptyMap()
        areas = emptyList()
        editor.clearManual()
        val keep = draftGrants()
        // Finish explicit deletion even if the activity closes immediately.
        CoroutineScope(storage).launch {
            manifest.delete()
            reviewState.discard()
            reclaimPreviews(emptyList())
            runCatching { releaseExcept(keep) }
        }
    }

    fun clearProject() {
        if (progress.isNotEmpty()) return
        prefs.edit { clear() }
        CoroutineScope(storage).launch { prunePools(null) }
        reviewState.reset()
        resetDraft()
        Reminders.cancel(app)
        lastErrorCode = ""
        discardImport()
        go(Step.WELCOME)
    }

    private fun resetDraft() {
        libraryId = null
        saving.reset()
        sharing.reset()
        editor.reset()
        hasDraft = false
        draftUpdatedAt = 0L
        coverUri = null
        coverFocus = null
        album = Album(emptyList())
        copies = emptyMap()
        saved = 0
        folder = ""
        name = ""
        draftTitle = ""
    }
    override fun onCleared() {
        key = ""
        sharing.reset()
    }
}

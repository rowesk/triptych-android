package info.rowesk.triptych

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import android.text.format.Formatter
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.CreateDocument
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.*
import java.io.File
import java.io.IOException

internal data class SavedGallery(val uri: Uri, val name: String?, val folder: String?)

private fun Context.savedGallery(uri: Uri): SavedGallery {
    // The document picker may rename the file. Only report what the provider confirms.
    val name = runCatching {
        contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
            if (it.moveToFirst()) it.getString(0)?.takeIf(String::isNotBlank) else null
        }
    }.getOrNull()
    val folder = when (uri.authority) {
        "com.android.externalstorage.documents" -> runCatching {
            DocumentsContract.getDocumentId(uri).substringAfter(':').substringBeforeLast('/', "").ifBlank { null }
        }.getOrNull()
        "com.android.providers.downloads.documents" -> "Downloads"
        else -> null
    }
    return SavedGallery(uri, name, folder)
}

class ShareState(private val app: Context) {
    internal var prepared by mutableStateOf<PreparedShare?>(null)
    internal var openChooser by mutableStateOf(false)
    internal var problem by mutableStateOf("")
    internal var savedFile by mutableStateOf<SavedGallery?>(null)

    init { reset() }

    fun reset() {
        val unused = prepared
        prepared = null
        openChooser = false
        problem = ""
        savedFile = null
        // File cleanup must outlive the screen and view model.
        CoroutineScope(Dispatchers.IO).launch {
            unused?.discard()
            app.pruneShares()
        }
    }
}

private suspend fun Trip.checkShare(previous: PreparedShare? = null) {
    if (saving.started) {
        verifyCopies()
        if (!readyToShare || (previous != null && copies != previous.sources)) {
            sharing.reset()
            val missing = album.order.indices.firstOrNull { it !in copies && it !in saving.omitted }
            val problem = if (missing == null) "The album changed." else "Check saved photo ${missing + 1}."
            throw ReviewError("$problem Repair any missing copies or leave them out before sharing.")
        }
    } else {
        if (previous != null && previous.sources != shareSources()) {
            sharing.reset()
            throw ReviewError("Your picks changed. Prepare the share again.")
        }
        val photos = album.order.indices.map { pickAt(it) to expectedFingerprint(it) }
        if (photos.isEmpty()) throw ReviewError("Choose photos first.")
        val invalid = withContext(Dispatchers.IO) {
            photos.indexOfFirst { (photo, expected) ->
                ensureActive()
                val actual = runCatching { resolver.measure(photo).digest }.getOrNull()
                actual == null || expected != null && expected != actual
            }
        }
        if (invalid >= 0) {
            sharing.reset()
            throw ReviewError("Photo ${invalid + 1} changed or is unavailable. Restore access or replace it before sharing.")
        }
    }
    if (previous != null && withContext(Dispatchers.IO) {
            previous.files.any { !it.canRead() || it.length() == 0L } ||
                previous.files.sumOf { it.length() } != previous.size
        }) {
        sharing.reset()
        throw ReviewError("The temporary files expired. Prepare the share again.")
    }
}

private fun Trip.shareSources() = if (saving.started) copies.toSortedMap()
    else album.order.indices.associateWith { pickAt(it).uri }

private val Trip.shareTitle get() = folder.ifBlank { name.trim().ifBlank { "My trip" } }
private val Trip.canPrepareShare get() = if (saving.started) page == Step.SAVED
    else page == Step.ALBUM || page == Step.NAME

fun Trip.share(format: ShareFormat = ShareFormat.JPEG) {
    if (!canPrepareShare) return
    work("Checking photos", true) {
        sharing.reset()
        checkShare()
        val sources = shareSources()
        val title = shareTitle
        val cover = coverIndex()
        val focus = coverFocus
        progress = if (format == ShareFormat.GALLERY) "Preparing the offline gallery" else "Preparing photos"
        // If Back wins the race with the IO dispatcher returning, discard its finished files.
        var pending: PreparedShare? = null
        try {
            withContext(Dispatchers.IO) {
                pending = app.prepareShare(format, title, sources, coverIndex = cover, coverFocus = focus) { ensureActive() }
            }
            sharing.prepared = pending
            pending = null
        } finally {
            pending?.let { withContext(NonCancellable + Dispatchers.IO) { it.discard() } }
        }
    }
}

private fun Trip.send(prepared: PreparedShare, destination: Uri? = null) {
    if (prepared !== sharing.prepared || !canPrepareShare) return
    work("Checking photos") {
        checkShare(prepared)
        if (destination == null) {
            sharing.openChooser = true
        } else {
            try {
                val saved = withContext(Dispatchers.IO) {
                    val bytes = app.contentResolver.openOutputStream(destination, "wt")?.use { output ->
                        prepared.files.single().inputStream().use { it.copyTo(output) }
                    }
                    if (bytes != prepared.size) throw IOException()
                    app.savedGallery(destination)
                }
                sharing.reset()
                sharing.savedFile = saved
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                sharing.problem = "Could not save the gallery. Check free space or choose another folder."
            }
        }
    }
}

@Composable fun ShareActions(t: Trip) {
    val context = LocalContext.current
    val state = t.sharing
    val prepared = state.prepared
    val save = rememberLauncherForActivityResult(CreateDocument("text/html")) { uri ->
        if (uri != null && prepared?.format == ShareFormat.GALLERY) t.send(prepared, uri)
    }
    Action("Share ${photoCount(if (t.saving.started) t.saved else t.album.moments.size)}", secondary = true) { t.share() }
    if (t.saving.started) {
        BodyCopy("Keep your order in one offline HTML file. Anyone with the file can see the title and photos.", true)
        Action("Save gallery file", secondary = true) { t.share(ShareFormat.GALLERY) }
    } else Link("Export offline webpage") { t.share(ShareFormat.GALLERY) }
    state.savedFile?.let { saved ->
        val filename = saved.name ?: "Gallery file"
        val destination = saved.folder?.let { " in $it" }.orEmpty()
        Text("$filename saved$destination.", Modifier.semantics { liveRegion = LiveRegionMode.Polite })
        Link("Open gallery file") {
            val intent = Intent(Intent.ACTION_VIEW).setDataAndType(saved.uri, "text/html")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            runCatching { context.startActivity(intent) }
                .onFailure { t.error = "No app could open the gallery file. Try opening it in a browser." }
        }
    }

    if (prepared == null) return
    if (prepared.sources != t.shareSources()) {
        LaunchedEffect(prepared) { state.reset() }
        return
    }
    val gallery = prepared.format == ShareFormat.GALLERY
    if (state.openChooser) {
        LaunchedEffect(prepared) {
            state.openChooser = false
            try {
                val intent = context.shareIntent(prepared)
                if (intent.resolveActivity(context.packageManager) == null) throw IOException()
                context.startActivity(Intent.createChooser(intent, if (gallery) "Share gallery" else "Share photos"))
                // Only a successful handoff earns a grace period. Do not delete while another app reads.
                state.prepared = null
                state.reset()
            } catch (_: Exception) {
                state.problem = if (gallery) "No app could share the gallery. Save it or share the photos instead."
                    else "No app could share these files. Try a different format or share from Gallery."
            }
        }
    }
    val count = prepared.sources.size
    val quantity = context.resources.getQuantityString(R.plurals.share_photo_count, count, count)
    val original = prepared.format == ShareFormat.ORIGINAL
    var preview by remember(prepared) { mutableStateOf(false) }
    if (preview) {
        GalleryPreview(prepared.files.single()) { preview = false }
        return
    }
    Dialog(onDismissRequest = { if (original) t.share() else state.reset() }) {
        Surface(shape = Soft, color = Paper) {
            Column(Modifier.verticalScroll(rememberScrollState()).padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Label(if (gallery) "Offline gallery" else if (original) "Original files" else "JPEG copies")
                val summary = if (gallery) "1 HTML file · $quantity" else quantity
                Text("$summary · ${Formatter.formatFileSize(context, prepared.size)}", fontWeight = Bold)
                when (prepared.format) {
                    ShareFormat.JPEG -> BodyCopy("Triptych removes the original photo metadata, including location and camera details, and strips motion. JPEG stills keep up to 2,048 pixels on the longest side.")
                    ShareFormat.ORIGINAL -> Note("Include private details?",
                        "These full-size files may include exact GPS locations, dates, camera details and motion footage.")
                    ShareFormat.GALLERY -> {
                        BodyCopy("This HTML file includes \"${t.shareTitle}\" and JPEG stills up to 1,600 pixels. It omits original metadata and motion. The title and filename could reveal a location.")
                        BodyCopy("Some apps block HTML or only show a static page. Open the file in a browser for full controls. This creates no public link.", true)
                        Action("Preview offline", secondary = true) { preview = true }
                    }
                }
                if (!gallery) BodyCopy("Other apps can reorder, compress or reject files.", true)
                BodyCopy("People and places may still be recognisable. Recipients can keep or forward copies.", true)
                if (state.problem.isNotEmpty()) Text(state.problem, Modifier.semantics {
                    liveRegion = LiveRegionMode.Polite
                }, color = MaterialTheme.colorScheme.error)
                when (prepared.format) {
                    ShareFormat.JPEG -> {
                        Action("Send JPEGs without photo metadata") { t.send(prepared) }
                        Link("Review original files") { t.share(ShareFormat.ORIGINAL) }
                    }
                    ShareFormat.ORIGINAL -> {
                        Action("Review JPEGs without photo metadata") { t.share() }
                        Action("Send originals with location and camera details", secondary = true) { t.send(prepared) }
                    }
                    ShareFormat.GALLERY -> {
                        BodyCopy("You can change the filename in the next step.", true)
                        Action("Choose where to save") {
                            try { save.launch(galleryFilename(t.shareTitle)) }
                            catch (_: Exception) { state.problem = "No file picker is available. Try another app." }
                        }
                        Action("Send gallery file", secondary = true) { t.send(prepared) }
                    }
                }
                Link("Cancel") { state.reset() }
            }
        }
    }
}

// Preview the actual attachment. Serve one local stream, with no file, content or network access.
@Composable private fun GalleryPreview(file: File, close: () -> Unit) {
    val context = LocalContext.current
    val view = remember(file) {
        runCatching {
            WebView(context).apply {
                settings.apply {
                    allowFileAccess = false
                    allowContentAccess = false
                    blockNetworkLoads = true
                    builtInZoomControls = true
                    displayZoomControls = false
                    cacheMode = android.webkit.WebSettings.LOAD_NO_CACHE
                }
                val page = "https://triptych.invalid/gallery.html"
                webViewClient = object : WebViewClient() {
                    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) = true
                    override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse {
                        val input = if (request.isForMainFrame && request.url.toString() == page)
                            runCatching { file.inputStream() }.getOrNull() else null
                        return WebResourceResponse("text/html", "utf-8", input)
                    }
                }
                loadUrl(page)
            }
        }.getOrNull()
    }
    DisposableEffect(view) { onDispose { view?.destroy() } }
    Dialog(close, DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(color = Paper) {
            Column(Modifier.fillMaxSize().safeDrawingPadding().padding(12.dp)) {
                Link("Close preview") { close() }
                if (view != null) {
                    BodyCopy("Static preview. Pinch to zoom.", true)
                    AndroidView(factory = { view }, modifier = Modifier.fillMaxWidth().weight(1f))
                } else BodyCopy("Preview unavailable. Save the gallery and open it in a browser.")
            }
        }
    }
}

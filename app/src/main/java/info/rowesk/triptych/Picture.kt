package info.rowesk.triptych

import android.content.ContentResolver
import android.database.ContentObserver
import android.graphics.Bitmap
import android.graphics.ColorSpace
import android.graphics.ImageDecoder
import android.os.Handler
import android.os.Looper
import android.system.Os
import android.system.OsConstants
import android.system.StructTimespec
import android.util.LruCache
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.*
import androidx.core.net.toUri
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.*
import java.io.IOException
import java.util.concurrent.Callable
import kotlin.math.roundToInt

private data class ThumbnailKey(
    val photo: Photo, val edge: Int, val device: Long, val inode: Long,
    val size: Long, val modified: StructTimespec, val changed: StructTimespec
)

private val budget = minOf(Runtime.getRuntime().maxMemory() / 12, 12L * 1024 * 1024).toInt()
private class Thumbnails : LruCache<ThumbnailKey, Bitmap>(budget) {
    override fun sizeOf(key: ThumbnailKey, value: Bitmap) = value.allocationByteCount

    fun invalidate(uri: String) {
        snapshot().keys.filter { it.photo.uri == uri }.forEach { remove(it) }
    }
}

private var thumbnails by mutableStateOf(Thumbnails())

fun clearThumbs() {
    // Older decodes can only finish into the detached cache. Visible tiles also drop remembered images.
    val old = thumbnails
    thumbnails = Thumbnails()
    old.evictAll()
}

@OptIn(ExperimentalCoroutinesApi::class)
internal val photoDecoder = Dispatchers.IO.limitedParallelism(2)

@Composable internal fun ObservePhotoAccess() {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME || event == Lifecycle.Event.ON_STOP) clearThumbs()
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
}

private fun ContentResolver.thumbnail(photo: Photo, edge: Int, cache: Thumbnails): Bitmap {
    val uri = photo.uri.toUri()
    // Open first, even for a cache hit. A URI alone proves neither access nor file identity.
    val asset = if (uri.scheme == ContentResolver.SCHEME_CONTENT)
        openTypedAssetFileDescriptor(uri, "image/*", null)
    else openAssetFileDescriptor(uri, "r")
    return (asset ?: throw IOException()).use { file ->
        val stat = runCatching { Os.fstat(file.fileDescriptor) }.getOrNull()
        val key = stat?.takeIf {
            OsConstants.S_ISREG(it.st_mode) && it.st_size > 0 && it.st_ino != 0L &&
                it.st_mtime > 0 && file.startOffset == 0L
        }?.let { ThumbnailKey(photo, edge, it.st_dev, it.st_ino, it.st_size, it.st_mtim, it.st_ctim) }
        // Pipes and providers with no stable version are decoded afresh.
        key?.let { cache.get(it) }?.let { return@use it }
        val source = ImageDecoder.createSource(Callable { file })
        val bitmap = ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
            val size = info.size
            val scale = edge.toDouble() / maxOf(size.width, size.height)
            if (scale < 1) decoder.setTargetSize(
                (size.width * scale).roundToInt().coerceAtLeast(1),
                (size.height * scale).roundToInt().coerceAtLeast(1)
            )
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            decoder.setTargetColorSpace(ColorSpace.get(ColorSpace.Named.SRGB))
        }
        if (key != null && bitmap.allocationByteCount <= budget) cache.put(key, bitmap)
        bitmap
    }
}

internal data class PhotoLoad(val bitmap: Bitmap?)

@Composable internal fun loadPhoto(photo: Photo, edge: Int): PhotoLoad? {
    val resolver = LocalContext.current.contentResolver
    val cache = thumbnails
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val state by lifecycle.currentStateFlow.collectAsState()
    if (!state.isAtLeast(Lifecycle.State.STARTED)) return null
    val uri = remember(photo.uri) { photo.uri.toUri() }
    var revision by remember(uri) { mutableIntStateOf(0) }
    if (uri.scheme == ContentResolver.SCHEME_CONTENT) DisposableEffect(resolver, uri) {
        val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) {
                thumbnails.invalidate(photo.uri)
                revision++
            }
        }
        // Some picker providers allow reading a URI but reject change observers.
        val registered = runCatching { resolver.registerContentObserver(uri, false, observer) }.isSuccess
        onDispose { if (registered) resolver.unregisterContentObserver(observer) }
    }
    var result by remember(photo, edge, cache, revision) { mutableStateOf<PhotoLoad?>(null) }
    LaunchedEffect(photo, edge, cache, revision) {
        result = withContext(photoDecoder) {
            val image = try {
                if (edge > 1024 || revision != 0) resolver.bitmap(photo, edge)
                else resolver.thumbnail(photo, edge, cache)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            }
            PhotoLoad(image)
        }
    }
    return result
}

@Composable fun Picture(
    photo: Photo, modifier: Modifier, edge: Int = 300, fit: Boolean = false, alt: String? = null,
    onAvailability: ((Boolean) -> Unit)? = null
) {
    val result = loadPhoto(photo, edge)
    val notify by rememberUpdatedState(onAvailability)
    if (onAvailability != null && result != null) LaunchedEffect(photo, result) {
        notify?.invoke(result.bitmap != null)
    }
    Box(modifier.background(if (fit) Color(0xff141515) else Stone), contentAlignment = Alignment.Center) {
        val image = result?.bitmap
        when {
            image != null -> Image(image.asImageBitmap(), alt, Modifier.fillMaxSize(),
                contentScale = if (fit) ContentScale.Fit else ContentScale.Crop)
            result == null -> {
                var waiting by remember(photo) { mutableStateOf(false) }
                LaunchedEffect(photo) { delay(350); waiting = true }
                if (waiting) CircularProgressIndicator(Modifier.size(24.dp), color = if (fit) Color.White else Blue, strokeWidth = 2.dp)
            }
            else -> {
                val missing = stringResource(R.string.ui_unavailable)
                val description = if (alt == null) missing else stringResource(R.string.ui_missing_photo, alt)
                val color = if (fit) Color.White else Muted
                BoxWithConstraints {
                    if (maxWidth < 84.dp * LocalDensity.current.fontScale) {
                        Text("!", Modifier.clearAndSetSemantics { contentDescription = description },
                            fontSize = 20.sp, fontWeight = Bold, lineHeight = 1.2.em, color = color)
                    } else {
                        Text(missing, Modifier.semantics { if (alt != null) contentDescription = description },
                            textAlign = TextAlign.Center, fontSize = 13.sp, lineHeight = 17.sp, color = color)
                    }
                }
            }
        }
    }
}

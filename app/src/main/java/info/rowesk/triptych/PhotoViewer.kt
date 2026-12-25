package info.rowesk.triptych

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.*
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.*
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.withContext
import java.text.NumberFormat
import java.io.IOException

@Composable fun Enlarged(photo: Photo, close: () -> Unit) {
    val edge = if (Runtime.getRuntime().maxMemory() < 192L * 1024 * 1024) 1536 else 2048
    Viewer(loadPhoto(photo, edge), stringResource(R.string.viewer_photo), false, close)
}

@Composable fun EnlargedPreview(jpeg: ByteArray, alt: String, close: () -> Unit) {
    PreviewViewer(jpeg, alt, close) { jpeg }
}

@Composable fun EnlargedPreview(preview: Preview, alt: String, close: () -> Unit) {
    PreviewViewer(preview, alt, close) { preview.jpeg }
}

@Composable private fun PreviewViewer(source: Any, alt: String, close: () -> Unit, read: () -> ByteArray) {
    var result by remember(source) { mutableStateOf<PhotoLoad?>(null) }
    LaunchedEffect(source) {
        result = withContext(photoDecoder) {
            try {
                val jpeg = read()
                PhotoLoad(BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size))
            } catch (_: IOException) {
                PhotoLoad(null)
            }
        }
    }
    Viewer(result, alt, true, close)
}

private const val MAX_ZOOM = 5f

private class Viewport(size: IntSize, bitmap: IntSize) {
    val center = Offset(size.width / 2f, size.height / 2f)
    private val fit = minOf(size.width.toFloat() / bitmap.width, size.height.toFloat() / bitmap.height)
    private val halfImage = Offset(bitmap.width * fit / 2, bitmap.height * fit / 2)
    var zoom by mutableFloatStateOf(1f)
        private set
    var offset by mutableStateOf(Offset.Zero)
        private set

    // The fitted image may be shorter or narrower than the viewport, even after zooming.
    private val limitX get() = (halfImage.x * zoom - center.x).coerceAtLeast(0f)
    private val limitY get() = (halfImage.y * zoom - center.y).coerceAtLeast(0f)

    fun transform(scale: Float, focus: Offset = center, pan: Offset = Offset.Zero) {
        val next = (zoom * scale).coerceIn(1f, MAX_ZOOM)
        val ratio = next / zoom
        zoom = next
        val moved = offset * ratio + (focus - center) * (1 - ratio) + pan
        offset = if (zoom == 1f) Offset.Zero else Offset(
            moved.x.coerceIn(-limitX, limitX), moved.y.coerceIn(-limitY, limitY)
        )
    }

    fun reset() {
        zoom = 1f
        offset = Offset.Zero
    }

    fun pan(x: Int, y: Int): Boolean {
        val before = offset
        transform(1f, pan = Offset(x * center.x * .6f, y * center.y * .6f))
        return offset != before
    }

    fun actions(left: String, right: String, up: String, down: String) = buildList {
        if (offset.x < limitX) add(CustomAccessibilityAction(left) { pan(1, 0) })
        if (offset.x > -limitX) add(CustomAccessibilityAction(right) { pan(-1, 0) })
        if (offset.y < limitY) add(CustomAccessibilityAction(up) { pan(0, 1) })
        if (offset.y > -limitY) add(CustomAccessibilityAction(down) { pan(0, -1) })
    }
}

@Composable private fun Viewer(result: PhotoLoad?, alt: String, preview: Boolean, close: () -> Unit) {
    Dialog(close, DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        val bitmap = result?.bitmap
        var size by remember { mutableStateOf(IntSize.Zero) }
        val view = remember(bitmap, size) { bitmap?.let { Viewport(size, IntSize(it.width, it.height)) } }
        val locale = LocalConfiguration.current.locales[0]
        val formatter = remember(locale) { NumberFormat.getNumberInstance(locale).apply { maximumFractionDigits = 2 } }
        val zoom = view?.zoom ?: 1f
        val zoomLabel = if (zoom == 1f) stringResource(R.string.viewer_fit) else "${formatter.format(zoom)}×"
        Column(Modifier.fillMaxSize().background(Color.Black).safeDrawingPadding()
            .semantics { paneTitle = alt },
            horizontalAlignment = Alignment.CenterHorizontally) {
            Box(Modifier.weight(1f).fillMaxWidth().clipToBounds().onSizeChanged { size = it },
                contentAlignment = Alignment.Center) {
                when {
                    result == null -> {
                        val loading = stringResource(R.string.viewer_loading)
                        CircularProgressIndicator(Modifier.semantics { contentDescription = loading }, color = Color.White)
                    }
                    bitmap == null || view == null -> Text(
                        stringResource(if (preview) R.string.viewer_preview_failed else R.string.viewer_failed),
                        Modifier.verticalScroll(rememberScrollState()).padding(20.dp)
                            .semantics { liveRegion = LiveRegionMode.Polite },
                        color = Color.White, textAlign = TextAlign.Center
                    )
                    else -> ZoomImage(bitmap, alt, view, zoomLabel)
                }
            }
            if (bitmap != null && (preview || maxOf(bitmap.width, bitmap.height) < 1024)) {
                Text(stringResource(if (preview) R.string.viewer_preview else R.string.viewer_low_resolution,
                    bitmap.width, bitmap.height), Modifier.padding(horizontal = 8.dp),
                    color = Color.White, textAlign = TextAlign.Center, style = MaterialTheme.typography.bodyMedium)
            }
            ViewerControls(view, zoomLabel, close)
        }
    }
}

@Composable private fun ZoomImage(bitmap: Bitmap, alt: String, view: Viewport, zoomLabel: String) {
    val moves = view.actions(stringResource(R.string.viewer_left), stringResource(R.string.viewer_right),
        stringResource(R.string.viewer_up), stringResource(R.string.viewer_down))
    Box(Modifier.fillMaxSize()
        .focusRing()
        .semantics {
            contentDescription = alt
            stateDescription = zoomLabel
            customActions = moves
        }
        .onKeyEvent {
            if (it.type != KeyEventType.KeyDown) false else when (it.key) {
                Key.DirectionLeft -> view.pan(1, 0)
                Key.DirectionRight -> view.pan(-1, 0)
                Key.DirectionUp -> view.pan(0, 1)
                Key.DirectionDown -> view.pan(0, -1)
                Key.Plus, Key.Equals -> { view.transform(1.5f); true }
                Key.Minus -> { view.transform(1 / 1.5f); true }
                Key.Zero -> { view.reset(); true }
                else -> false
            }
        }
        .focusable()
        .pointerInput(view) {
            detectTapGestures(onDoubleTap = { if (view.zoom > 1f) view.reset() else view.transform(2f, it) })
        }
        .pointerInput(view) {
            detectTransformGestures { focus, pan, scale, _ -> view.transform(scale, focus, pan) }
        }) {
        Image(bitmap.asImageBitmap(), null, Modifier.fillMaxSize().graphicsLayer {
            scaleX = view.zoom
            scaleY = view.zoom
            translationX = view.offset.x
            translationY = view.offset.y
        }, contentScale = ContentScale.Fit)
    }
}

@Composable private fun ViewerControls(view: Viewport?, zoomLabel: String, close: () -> Unit) {
    BoxWithConstraints(Modifier.fillMaxWidth().background(Color(0xff181a1a)), contentAlignment = Alignment.Center) {
        val room = maxWidth >= 192.dp + 56.dp * LocalDensity.current.fontScale
        Row(Modifier.widthIn(max = 460.dp).fillMaxWidth().horizontalScroll(rememberScrollState()),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceEvenly) {
            ViewerButton(R.string.viewer_zoom_out, view != null && view.zoom > 1f) { view?.transform(1 / 1.5f) }
            if (room && view != null) Text(zoomLabel, color = Color.White, style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
            ViewerButton(R.string.viewer_zoom_in, view != null && view.zoom < MAX_ZOOM) { view?.transform(1.5f) }
            ViewerButton(R.string.viewer_reset, view != null && view.zoom > 1f) { view?.reset() }
            ViewerButton(R.string.viewer_close, true, close)
        }
    }
}

@Composable private fun ViewerButton(label: Int, enabled: Boolean, click: () -> Unit) {
    val description = stringResource(label)
    IconButton(click, Modifier.size(48.dp).focusRing(CircleShape).semantics { contentDescription = description },
        enabled = enabled, colors = IconButtonDefaults.iconButtonColors(
            contentColor = Color.White, disabledContentColor = Color(0xff838a87)
        )) {
        val color = LocalContentColor.current
        Canvas(Modifier.size(22.dp)) {
            fun line(x: Float, y: Float, dx: Float, dy: Float) {
                drawLine(color, Offset(size.width * x, size.height * y),
                    Offset(size.width * (x + dx), size.height * (y + dy)), 2.dp.toPx(), StrokeCap.Round)
            }
            when (label) {
                R.string.viewer_close -> {
                    line(.16f, .16f, .68f, .68f)
                    line(.84f, .16f, -.68f, .68f)
                }
                R.string.viewer_reset -> {
                    for (x in listOf(.09f, .91f)) for (y in listOf(.09f, .91f)) {
                        line(x, y, if (x < .5f) .25f else -.25f, 0f)
                        line(x, y, 0f, if (y < .5f) .25f else -.25f)
                    }
                }
                else -> {
                    line(.1f, .5f, .8f, 0f)
                    if (label == R.string.viewer_zoom_in) line(.5f, .1f, 0f, .8f)
                }
            }
        }
    }
}

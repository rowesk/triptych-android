package info.rowesk.triptych

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.*
import kotlinx.coroutines.delay

internal fun edgeSpeed(y: Float, height: Int): Float {
    if (height <= 0 || y !in 0f..height.toFloat()) return 0f
    val edge = height * .14f
    return ((y - height + edge).coerceAtLeast(0f) - (edge - y).coerceAtLeast(0f)) * .17f
}

// The gutter belongs to the nearest picture. Never claim a header, the
// suggestions below the grid, or the blank space after an incomplete row.
internal fun dropDistance(point: Offset, bounds: IntRect): Float {
    val dx = (point.x - point.x.coerceIn(bounds.left.toFloat(), bounds.right.toFloat()))
    val dy = (point.y - point.y.coerceIn(bounds.top.toFloat(), bounds.bottom.toFloat()))
    return dx * dx + dy * dy
}

private fun LazyGridState.destination(at: Offset, count: Int, tolerance: Float, source: Int = -1): Int {
    val info = layoutInfo
    if (at.x !in 0f..info.viewportSize.width.toFloat() || at.y !in 0f..info.viewportSize.height.toFloat())
        return -1
    val nearest = info.visibleItemsInfo.asSequence().filter {
        it.index in 1..count && (it.index != source + 1 || dropDistance(at, IntRect(it.offset, it.size)) == 0f)
    }
        .minByOrNull { dropDistance(at, IntRect(it.offset, it.size)) } ?: return -1
    return if (dropDistance(at, IntRect(nearest.offset, nearest.size)) <= tolerance * tolerance)
        nearest.index - 1 else -1
}

internal data class DragImage(val load: PhotoLoad, val size: IntSize)

internal class Lift(val uri: String, val source: Int, val image: DragImage, val grab: Offset, at: Offset) {
    var pointer by mutableStateOf(at)
    var target by mutableIntStateOf(source)
    var landing by mutableStateOf<IntOffset?>(null)
}

internal class AlbumDrag {
    val visible = mutableMapOf<String, DragImage>()
    var lift by mutableStateOf<Lift?>(null)
}

@Composable internal fun Modifier.albumReorder(t: Trip, state: LazyGridState, drag: AlbumDrag): Modifier {
    val album = t.album
    val count = album.moments.size
    if (album.byDate || count < 2 || t.editor.refinement?.editing == true) return this
    val gutter = with(LocalDensity.current) { 8.dp.toPx() }
    val active = drag.lift?.takeIf { it.landing == null }
    LaunchedEffect(active) {
        if (active == null) return@LaunchedEffect
        while (active.landing == null) {
            val velocity = edgeSpeed(active.pointer.y, state.layoutInfo.viewportSize.height)
            if (velocity != 0f && state.scrollBy(velocity) != 0f)
                active.target = state.destination(active.pointer, count, gutter, active.source)
            delay(16)
        }
    }
    return pointerInput(album, drag) {
        fun finish(cancel: Boolean) {
            val held = drag.lift?.takeIf { it.landing == null } ?: return
            val move = !cancel && held.target in 0 until count && held.target != held.source
            if (move) {
                // Keep a moved first item from taking the viewport with it.
                state.requestScrollToItem(state.firstVisibleItemIndex, state.firstVisibleItemScrollOffset)
                t.move(held.source, held.target)
            }
            val committed = move && t.album.moments[held.target].pick.photo.uri == held.uri
            val end = if (committed) held.target else held.source
            val slot = state.layoutInfo.visibleItemsInfo.firstOrNull { it.index == end + 1 }
            if (slot == null) {
                drag.lift = null
                state.requestScrollToItem(end + 1)
            } else held.landing = slot.offset
        }
        detectDragGesturesAfterLongPress(
            onDragStart = { at ->
                val index = state.destination(at, count, 0f)
                val slot = state.layoutInfo.visibleItemsInfo.firstOrNull { it.index == index + 1 }
                val uri = album.moments.getOrNull(index)?.pick?.photo?.uri
                val image = drag.visible[uri]
                if (uri != null && slot != null && image != null)
                    drag.lift = Lift(uri, index, image, at - slot.offset.toOffset(), at)
            },
            onDrag = { change, _ ->
                drag.lift?.takeIf { it.landing == null }?.let { held ->
                    change.consume()
                    held.pointer = change.position
                    held.target = state.destination(change.position, count, gutter, held.source)
                }
            },
            onDragCancel = { finish(true) },
            onDragEnd = { finish(false) }
        )
    }
}

@Composable internal fun HeldPicture(drag: AlbumDrag, reduce: Boolean) {
    val held = drag.lift ?: return
    val bitmap = held.image.load.bitmap ?: return
    val landing = held.landing
    key(held) {
        val lift = remember { Animatable(0f) }
        val settle = remember { Animatable(0f) }
        LaunchedEffect(landing, reduce) {
            if (landing != null) {
                if (!reduce) settle.animateTo(1f, tween(130))
                if (drag.lift === held) drag.lift = null
            } else if (!reduce) lift.animateTo(1f, tween(90))
        }
        val size = with(LocalDensity.current) { held.image.size.toSize().toDpSize() }
        Image(bitmap.asImageBitmap(), null, Modifier.requiredSize(size).graphicsLayer {
            val start = held.pointer - held.grab
            val location = if (landing == null) start else start + (landing.toOffset() - start) * settle.value
            translationX = location.x
            translationY = location.y
            val amount = if (reduce) 0f else lift.value * (1f - settle.value)
            transformOrigin = androidx.compose.ui.graphics.TransformOrigin(
                (held.grab.x / size.width.toPx()).coerceIn(0f, 1f),
                (held.grab.y / size.height.toPx()).coerceIn(0f, 1f))
            scaleX = 1f + amount * .02f
            scaleY = scaleX
            shadowElevation = 8.dp.toPx() * amount
            shape = RoundedCornerShape(10.dp)
            clip = true
        })
    }
}

package info.rowesk.triptych

import android.database.ContentObserver
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner

private val motionScales = listOf(
    Settings.Global.ANIMATOR_DURATION_SCALE,
    Settings.Global.TRANSITION_ANIMATION_SCALE,
    Settings.Global.WINDOW_ANIMATION_SCALE
)

internal val LocalReducedMotion = compositionLocalOf { false }

@Composable internal fun reducedMotion(): Boolean = LocalReducedMotion.current

// Android's Remove animations switch also applies while the editor is open.
// Read before the first frame and share one observer across every grid cell.
@Composable internal fun observeReducedMotion(): Boolean {
    val resolver = LocalContext.current.contentResolver
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    fun read() = motionScales.any { Settings.Global.getFloat(resolver, it, 1f) == 0f }
    var reduced by remember(resolver) { mutableStateOf(read()) }
    DisposableEffect(lifecycle, resolver) {
        val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) { reduced = read() }
        }
        motionScales.forEach {
            resolver.registerContentObserver(Settings.Global.getUriFor(it), false, observer)
        }
        val resume = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) reduced = read()
        }
        lifecycle.addObserver(resume)
        onDispose {
            lifecycle.removeObserver(resume)
            resolver.unregisterContentObserver(observer)
        }
    }
    return reduced
}

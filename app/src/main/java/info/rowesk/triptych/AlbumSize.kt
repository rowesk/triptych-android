package info.rowesk.triptych

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp

// Count visually distinct shots up to the point where the recommendation saturates.
// Keep every pin and allow more room for longer trips.
internal fun suggestedSize(photos: List<Candidate>, pins: Set<String>): Int {
    val days = photos.mapNotNull { it.photo.takeIf { photo -> photo.knownDate }?.time?.localDate() }.distinct().size
    val pinned = photos.count { it.photo.uri in pins }
    val scenes = mutableListOf<Candidate>()
    for (item in photos) {
        if (item.light in 6..249 && item.focus > 1 && scenes.none { item.sameScene(it) }) scenes += item
        if (scenes.size == 400) break
    }
    val highlights = (scenes.size + 3) / 4 + 2 * days
    return maxOf(pinned, minOf(scenes.size, highlights)).coerceIn(1, MAX_PICKS)
}

@Composable internal fun AlbumSize(t: Trip, localPool: List<Candidate>) {
    val state = t.imports
    var open by rememberSaveable { mutableStateOf(false) }
    RailLink("Album size · ${state.target}") { open = true }
    if (!open) return
    val minimum = state.pins.size.coerceIn(1, MAX_PICKS)
    val suggestion = remember(localPool, state.pins) {
        suggestedSize(localPool, state.pins).coerceAtLeast(minimum)
    }
    SizeDialog(state.target, minimum, MAX_PICKS, suggestion, { open = false }, localPool.size) {
        state.target = it
        t.rememberImport()
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable internal fun SizeDialog(initial: Int, low: Int, high: Int, suggestion: Int?,
                                   close: () -> Unit, available: Int = high, choose: (Int) -> Unit) {
    var entry by rememberSaveable { mutableStateOf(initial.toString()) }
    val target = entry.toIntOrNull()
    val valid = target != null && target in low..high
    fun applySize() {
        if (valid) {
            choose(requireNotNull(target))
            close()
        }
    }
    // Keep the field, error and actions in one scroll area above the keyboard.
    Dialog(close, DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        Surface(Modifier.safeDrawingPadding().imePadding().padding(12.dp).widthIn(max = 480.dp)
            .fillMaxWidth(), shape = Soft) {
            Column(Modifier.verticalScroll(rememberScrollState()).padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Album size", Modifier.semantics { heading() }, style = MaterialTheme.typography.headlineSmall)
                suggestion?.let { n ->
                    RailLink("Use suggestion · $n") { entry = n.toString() }
                    BodyCopy("Based on different views, days and pinned photos.", true)
                }
                if (low > 1) BodyCopy("Keep at least $low photos to include every pin.", true)
                val presets = listOf(5, 10, 20, 30, 50).filter { it in low..minOf(high, available) }
                if (presets.isNotEmpty()) FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (n in presets) Choice(n.toString(), target == n) { entry = n.toString() }
                }
                val errorText = "Enter $low to $high"
                OutlinedTextField(entry, { if (it.all(Char::isDigit)) entry = it },
                    Modifier.fillMaxWidth().semantics { if (!valid) error(errorText) },
                    label = { Text("Photos") }, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { applySize() }),
                    isError = !valid,
                    supportingText = {
                        Text(when {
                            !valid -> errorText
                            target > available -> "Only ${photoCount(available)} available. Triptych will stop early."
                            suggestion != null -> "Enter $low to $high. You may get fewer if shots repeat."
                            else -> "Enter $low to $high."
                        }, Modifier.semantics { liveRegion = LiveRegionMode.Polite })
                    })
                Action("Set size", valid) { applySize() }
                Link("Cancel", close)
            }
        }
    }
}

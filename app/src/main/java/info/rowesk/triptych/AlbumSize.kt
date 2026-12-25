package info.rowesk.triptych

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp

// Count visually distinct shots up to the point where the recommendation saturates.
// Keep every pin and allow more room for longer trips.
internal fun suggestedSize(photos: List<Candidate>, pins: Set<String>): Int {
    val days = photos.mapNotNull { it.photo.time.takeIf { n -> n > 0 }?.localDate() }.distinct().size
    val pinned = photos.count { it.photo.uri in pins }
    val scenes = mutableListOf<Candidate>()
    for (item in photos) {
        if (item.light in 6..249 && item.focus > 1 && scenes.none { item.sameScene(it) }) scenes += item
        if (scenes.size == 400) break
    }
    val highlights = (scenes.size + 3) / 4 + 2 * days
    return maxOf(pinned, minOf(scenes.size, highlights)).coerceIn(1, MAX_PICKS)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable internal fun AlbumSize(t: Trip, localPool: List<Candidate>? = null) {
    val state = t.imports
    var open by rememberSaveable { mutableStateOf(false) }
    Link("Album size · ${state.target}") { open = true }
    if (!open) return
    val photos = localPool ?: remember(t.previews, t.excluded) {
        val included = t.selected.mapTo(hashSetOf()) { it.photo.uri }
        state.measured.filter { it.photo.uri in included }
    }
    val pins = state.pins
    val suggestion = remember(photos, pins) {
        photos.takeIf { it.isNotEmpty() }?.let { suggestedSize(it, pins) }
    }
    SizeDialog(state.target, 1, MAX_PICKS, suggestion, { open = false }) {
        state.target = it
        t.rememberImport()
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable internal fun SizeDialog(initial: Int, low: Int, high: Int, suggestion: Int?,
                                   close: () -> Unit, choose: (Int) -> Unit) {
    var entry by rememberSaveable { mutableStateOf(initial.toString()) }
    val target = entry.toIntOrNull()
    val valid = target != null && target in low..high
    AlertDialog(
        onDismissRequest = close,
        title = { Text("Album size") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                BodyCopy("How many highlights would you like? We’ll pick fewer if there aren’t enough strong shots.", true)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    for (n in listOf(5, 10, 20, 30, 50).filter { it in low..high })
                        FilterChip(target == n, { entry = n.toString() }, { Text(n.toString()) })
                }
                OutlinedTextField(entry, { if (it.length <= 3 && it.all(Char::isDigit)) entry = it },
                    label = { Text("Photos ($low to $high)") }, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    isError = !valid && entry.isNotEmpty())
                if (low > 1) BodyCopy("Your $low pinned photos stay in the album.", true)
                suggestion?.let { n ->
                    Link("Use suggestion · $n") { entry = n.toString() }
                    BodyCopy("Based on different views, trip days and pinned photos. You can add more later for free.", true)
                }
            }
        },
        confirmButton = { TextButton(enabled = valid, onClick = {
            choose(requireNotNull(target))
            close()
        }) { Text("Set size") } },
        dismissButton = { Link("Cancel", close) }
    )
}

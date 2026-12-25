package info.rowesk.triptych

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.*
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp

internal fun combinedCount(matches: List<Photo>, direct: List<Photo>): Int {
    if (direct.isEmpty()) return matches.size
    val selected = matches.mapTo(hashSetOf()) { it.uri }
    return matches.size + direct.count { it.uri !in selected }
}

@Composable internal fun Places(t: Trip, library: PhotoLibrary) {
    val selected = t.imports.places
    val chosen = t.imports.unknown
    val unknown = remember(t.batch, t.tags) { t.untagged }
    val direct = remember(t.imports.direct, t.imports.omittedDirect) { t.imports.directForSearch() }
    val matches = remember(t.batch, selected, chosen, t.includeUnknown) { t.placeMatches() }
    val total = remember(t.batch, direct) { combinedCount(t.batch, direct) }
    val count = remember(matches, direct) { combinedCount(matches, direct) }
    var labelFor by rememberSaveable { mutableStateOf<String?>(null) }
    var individually by rememberSaveable { mutableStateOf(chosen.isNotEmpty() && !t.includeUnknown) }
    val available = library.locationAllowed && library.scope != PhotoScope.NONE
    fun clear() {
        t.imports.places = emptySet()
        t.imports.unknown = emptySet()
        t.includeUnknown = false
        individually = false
    }

    Column(Modifier.fillMaxSize()) {
        LazyColumn(Modifier.weight(1f).fillMaxWidth(), contentPadding = PaddingValues(20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item {
                Label(stringResource(R.string.find_source))
                Title(stringResource(R.string.find_places), stringResource(R.string.find_places_accent), 36)
            }
            if (!available) {
                item { BodyCopy(stringResource(R.string.find_lost_tags)) }
                item { Action(stringResource(R.string.find_dates)) { t.go(Step.DATES) } }
                item { Link(stringResource(R.string.find_settings), library.settings) }
                item { Link(stringResource(R.string.find_choose), library.pick) }
                return@LazyColumn
            }
            item {
                val detail = when {
                    t.areas.isNotEmpty() -> R.string.find_radius
                    t.imports.tagErrors > 0 -> R.string.find_no_readable
                    else -> R.string.find_no_tags
                }
                BodyCopy(stringResource(detail), true)
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.weight(1f)) {
                        val all = stringResource(R.string.find_use_all, photoCount(total))
                        if (count < total) Link(all) { t.near(null) }
                        else BodyCopy("All ${photoCount(total)} selected", true)
                    }
                    Command(stringResource(R.string.find_reset_place), enabled = selected.isNotEmpty() ||
                        chosen.isNotEmpty() || t.includeUnknown || individually, onClick = ::clear)
                }
            }
            itemsIndexed(t.areas, key = { _, area -> area.cover.uri }) { index, area ->
                val id = area.cover.uri
                val checked = area in selected
                val label = t.imports.labels[id] ?: stringResource(R.string.find_area, index + 1)
                Column(Modifier.fillMaxWidth().clip(Soft).background(if (checked) Sky else Stone).padding(10.dp)) {
                    Column(Modifier.fillMaxWidth().focusRing(Soft).toggleable(checked, role = Role.Checkbox) {
                        t.imports.places = if (it) selected + area else selected - area
                    }, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(label, Modifier.weight(1f), fontWeight = Bold)
                            Checkbox(checked, null)
                        }
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            for (photo in area.frames)
                                Picture(photo, Modifier.weight(1f).height(96.dp).clip(Soft), fit = true)
                        }
                        BodyCopy(dateRange(area.frames.first().time.localDate(), area.frames.last().time.localDate()), true)
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(photoCount(area.count), Modifier.weight(1f), fontWeight = Bold)
                        Box(Modifier.weight(1.5f), contentAlignment = Alignment.CenterEnd) {
                            Link(stringResource(R.string.find_rename, label)) { labelFor = id }
                        }
                    }
                }
            }
            if (unknown.isNotEmpty()) item {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(stringResource(R.string.find_untagged, photoCount(unknown.size)), fontWeight = Bold)
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf("None", "All", "Choose").forEachIndexed { index, title ->
                            val mode = if (t.includeUnknown) 1 else if (individually) 2 else 0
                            Choice(title, mode == index, Modifier.weight(if (index == 2) 1.3f else 1f)) {
                                t.includeUnknown = index == 1
                                individually = index == 2
                                if (!individually) t.imports.unknown = emptySet()
                            }
                        }
                    }
                    if (individually) {
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            itemsIndexed(unknown, key = { _, photo -> photo.uri }) { index, photo ->
                                val checked = photo.uri in chosen
                                Column(Modifier.width(140.dp).clip(Soft).background(if (checked) Sky else Stone)
                                    .focusRing(Soft).toggleable(checked, role = Role.Checkbox) {
                                        t.imports.unknown = if (it) chosen + photo.uri else chosen - photo.uri
                                    }.padding(8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                                    Picture(photo, Modifier.fillMaxWidth().height(100.dp).clip(Soft),
                                        fit = true, alt = stringResource(R.string.find_untagged_photo, index + 1, unknown.size))
                                    Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                                        Checkbox(checked, null, Modifier.padding(end = 6.dp))
                                        BodyCopy(photo.caption(), true)
                                    }
                                }
                            }
                        }
                    }
                }
            }
            if (t.imports.tagErrors > 0) item {
                BodyCopy(stringResource(R.string.find_tags_error, photoCount(t.imports.tagErrors)), true)
            }
        }
        if (available) Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp)
            .semantics { liveRegion = LiveRegionMode.Polite }) {
            if (count > matches.size)
                BodyCopy(stringResource(R.string.find_extra, photoCount(count - matches.size)), true)
            Action(stringResource(R.string.find_use_subset, photoCount(count)), enabled = count > 0) { t.applyPlaces() }
        }
    }
    labelFor?.takeIf { available }?.let { id ->
        var text by rememberSaveable(id) { mutableStateOf(t.imports.labels[id].orEmpty()) }
        AlertDialog(onDismissRequest = { labelFor = null },
            title = { Text(stringResource(R.string.find_label)) },
            text = {
                OutlinedTextField(text, { text = it.take(80) }, singleLine = true,
                    label = { Text(stringResource(R.string.find_label_field)) })
            },
            confirmButton = {
                Link(stringResource(R.string.find_label_save)) {
                    t.imports.labels = if (text.isBlank()) t.imports.labels - id else t.imports.labels + (id to text.trim())
                    labelFor = null
                }
            },
            dismissButton = { Link(stringResource(android.R.string.cancel)) { labelFor = null } })
    }
}

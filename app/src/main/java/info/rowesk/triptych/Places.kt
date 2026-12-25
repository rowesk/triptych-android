package info.rowesk.triptych

import android.Manifest.permission.ACCESS_MEDIA_LOCATION
import android.content.pm.PackageManager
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.*
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp

@Composable internal fun Places(t: Trip, library: PhotoLibrary) {
    val context = LocalContext.current
    val location = remember(library.revision) {
        context.checkSelfPermission(ACCESS_MEDIA_LOCATION) == PackageManager.PERMISSION_GRANTED
    }
    val selected = t.imports.places
    val chosen = t.imports.unknown
    val unknown = remember(t.batch, t.tags) { t.untagged }
    val count = remember(t.batch, selected, chosen, t.includeUnknown) { t.placeCount }
    var labelFor by rememberSaveable { mutableStateOf<String?>(null) }
    val available = location && library.scope != PhotoScope.NONE

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(20.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)) {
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
            BodyCopy(stringResource(detail))
        }
        if (t.imports.tagErrors > 0) item {
            BodyCopy(stringResource(R.string.find_tags_error, photoCount(t.imports.tagErrors)), true)
        }
        if (t.imports.direct.isNotEmpty()) item {
            BodyCopy(stringResource(R.string.find_extra, photoCount(t.imports.direct.size)), true)
        }
        if (t.areas.isNotEmpty()) {
            item {
                Column(Modifier.semantics { liveRegion = LiveRegionMode.Polite }) {
                    Action(stringResource(R.string.find_use_places, photoCount(count)), enabled = count > 0) { t.applyPlaces() }
                }
            }
            if (selected.isNotEmpty() || chosen.isNotEmpty() || t.includeUnknown) item {
                Link(stringResource(R.string.find_reset_place)) {
                    t.imports.places = emptySet()
                    t.imports.unknown = emptySet()
                    t.includeUnknown = false
                }
            }
        }
        item {
            val total = photoCount(t.batch.size)
            val text = if (unknown.isEmpty()) stringResource(R.string.find_use_all, total)
                else stringResource(R.string.find_use_unknown, total, photoCount(unknown.size))
            Action(text, secondary = t.areas.isNotEmpty()) { t.near(null) }
        }
        if (t.areas.isNotEmpty() && unknown.isNotEmpty()) item {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                CheckRow(stringResource(R.string.find_untagged, photoCount(unknown.size)), t.includeUnknown) {
                    t.includeUnknown = it
                }
                if (!t.includeUnknown) {
                    BodyCopy(stringResource(R.string.find_individual), true)
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        itemsIndexed(unknown, key = { _, photo -> photo.uri }) { index, photo ->
                            val checked = photo.uri in chosen
                            Column(Modifier.width(132.dp).clip(Soft).background(if (checked) Sky else Stone)
                                .toggleable(checked, role = Role.Checkbox) {
                                    t.imports.unknown = if (it) chosen + photo.uri else chosen - photo.uri
                                }.padding(8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                                Picture(photo, Modifier.fillMaxWidth().height(100.dp).clip(Soft),
                                    fit = true, alt = stringResource(R.string.find_untagged_photo, index + 1, unknown.size))
                                Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Checkbox(checked, null, Modifier.padding(end = 6.dp))
                                    BodyCopy(photo.time.localDate().displayDate(), true)
                                }
                            }
                        }
                    }
                }
            }
        }
        itemsIndexed(t.areas, key = { _, area -> area.cover.uri }) { index, area ->
            val id = area.cover.uri
            val checked = area in selected
            val label = t.imports.labels[id] ?: stringResource(R.string.find_area, index + 1)
            Column(Modifier.fillMaxWidth().clip(Soft).background(if (checked) Sky else Stone)) {
                Row(Modifier.fillMaxWidth().toggleable(checked, role = Role.Checkbox) {
                    t.imports.places = if (it) selected + area else selected - area
                }.padding(12.dp), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Picture(area.cover, Modifier.size(76.dp).clip(Soft))
                    Column(Modifier.weight(1f)) {
                        Text(label, fontWeight = Bold)
                        BodyCopy(area.cover.time.localDate().displayDate(), true)
                        BodyCopy(photoCount(area.count), true)
                    }
                    Checkbox(checked, null)
                }
                Link(stringResource(R.string.find_rename, label)) { labelFor = id }
            }
        }
        if (t.areas.isNotEmpty() && count > 0) item {
            Action(stringResource(R.string.find_apply_places, photoCount(count))) { t.applyPlaces() }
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

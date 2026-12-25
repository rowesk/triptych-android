package info.rowesk.triptych

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable internal fun Library(t: Trip) {
    var remove by remember { mutableStateOf<AlbumEntry?>(null) }
    var open by remember { mutableStateOf<AlbumEntry?>(null) }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(horizontal = 22.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)) {
        item {
            Title("My ", "albums", 40)
            Spacer(Modifier.height(8.dp))
            BodyCopy("Albums link to your photos. Deleting an original leaves a gap in the album.", true)
        }
        items(t.albums, key = { it.id }) { entry ->
            Column {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Row(Modifier.weight(1f).clip(Soft).clickable(role = Role.Button, onClickLabel = "Open album") {
                        when {
                            entry.id == t.libraryId && !t.saving.started -> t.restore()
                            t.needsReplace -> open = entry
                            else -> t.openAlbum(entry.id)
                        }
                    }.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                        PrintImage(entry.cover, entry.focus, "Cover of ${entry.title}", Modifier.size(104.dp).clip(Soft))
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(entry.title, Modifier.semantics { heading() }, fontWeight = Bold)
                            BodyCopy(photoCount(entry.count), true)
                            if (entry.id == t.libraryId && !t.saving.started && !t.inLibrary) Label("Continue editing")
                        }
                    }
                    Box {
                        var expanded by remember { mutableStateOf(false) }
                        IconButton({ expanded = true }, Modifier.semantics {
                            contentDescription = "Options for ${entry.title}"
                        }) { Text("•••", color = Ink, fontSize = 17.sp) }
                        DropdownMenu(expanded, { expanded = false }, containerColor = Paper) {
                            DropdownMenuItem(text = { Text("Remove album") }, onClick = {
                                expanded = false
                                remove = entry
                            })
                        }
                    }
                }
                HorizontalDivider()
            }
        }
    }
    remove?.let { entry ->
        AlertDialog(onDismissRequest = { remove = null }, title = { Text("Remove “${entry.title}”?") },
            text = { Text("This removes the album from Triptych. Your original photos and any Gallery copies stay in place." +
                if (entry.id == t.libraryId && !t.inLibrary) " Your current work stays on Home." else "") },
            confirmButton = { Link("Remove from Triptych") { remove = null; t.removeAlbum(entry.id) } },
            dismissButton = { Link("Cancel") { remove = null } })
    }
    open?.let { entry ->
        AlertDialog(onDismissRequest = { open = null }, title = { Text("Open “${entry.title}”?") },
            text = { Text("This replaces unfinished work on “${t.draftTitle}”. Your saved albums and any Gallery copies stay in place.") },
            confirmButton = { Link("Replace and open") { open = null; t.openAlbum(entry.id) } },
            dismissButton = { Link("Cancel") { open = null } })
    }
}

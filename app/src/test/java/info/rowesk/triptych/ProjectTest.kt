package info.rowesk.triptych

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class ProjectTest {
    private val first = Photo("content://camera/1",100)
    private val second = Photo("content://camera/2",200)
    private val project = Project(
        Album(listOf(Moment(listOf(Frame(first,"A"), Frame(second,"B")),1)),true),
        "Paris", "Paris", mapOf(0 to "content://gallery/5"), setOf(second.uri),
        mapOf(first.uri to "a", second.uri to "b"),null
    )

    @Test fun olderSelectionKeepsChoicesAndCopyPositions() {
        val legacy = JSONObject(project.encode()).apply { remove("pins"); remove("digests") }
        val restored = Project.decode(legacy.toString())
        assertEquals(project.album, restored.album)
        assertEquals(second, restored.album.moments.single().pick.photo)
        assertEquals(project.copies, restored.copies)
        assertTrue(restored.pins.isEmpty())
        assertEquals(project, Project.decode(project.encode()))
    }

    @Test fun savedAlbumKeepsChosenAlternativeAndCoverWithoutExportState() {
        val id = java.util.UUID.randomUUID().toString()
        val saved = project.copy(libraryId = id, folder = "", copies = emptyMap(),
            coverUri = second.uri, coverFocus = .65f, updatedAt = 100L)
        val restored = Project.decode(saved.encode())
        assertEquals(saved, restored)
        assertEquals(AlbumEntry(id, "Paris", 1, second, .65f, 100L, null), restored.entry())
        assertNull(Project.decode(project.encode()).libraryId)
    }

    @Test fun corruptedSelectionsCannotReachTheViewer() {
        fun invalid(change: (JSONObject) -> Unit) {
            val json = JSONObject(project.encode()).also(change)
            assertTrue(runCatching { Project.decode(json.toString()) }.isFailure)
        }
        invalid { it.getJSONArray("moments").getJSONObject(0).put("choice",2) }
        invalid { it.getJSONObject("copies").put("-1","content://other/1") }
        invalid { it.put("moments",JSONArray()) }
        invalid { it.put("folder","../other") }
        invalid { it.put("libraryId","../other") }
        invalid { it.getJSONArray("moments").apply { put(getJSONObject(0)) } }
        invalid { it.getJSONArray("moments").getJSONObject(0).getJSONArray("frames").getJSONArray(0).put(0,"file:///tmp") }
    }

    @Test fun largeDraftAndShortfallSurviveRestore() {
        val items = List(100) { Photo("content://test/$it", it.toLong()) }
        val full = project.copy(album = manualAlbum(items), pins = emptySet(), digests = emptyMap())
        assertEquals(full, Project.decode(full.encode()))
        val fewer = full.copy(album = manualAlbum(items.take(37)).copy(shortOf = 50))
        assertEquals(fewer, Project.decode(fewer.encode()))
    }
}

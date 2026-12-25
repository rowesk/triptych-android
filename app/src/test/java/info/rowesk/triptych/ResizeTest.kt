package info.rowesk.triptych

import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import java.util.Random

class ResizeTest {
    private val pool = List(105) { i ->
        Candidate(Photo("content://test/$i",1_700_000_000_000L + i*60000L),
            Random(i.toLong()).nextLong(),110,15.0,"digest$i")
    }
    private val features = pool.mapIndexed { i,c ->
        c.photo.uri to Signals(FloatArray(105) { if (it==i) 1f else 0f },emptySet(),emptyList())
    }.toMap()

    @Test fun growingPreservesManualOrderAndDoesNotClaimTemporaryPins() = runBlocking {
        val photos = pool.take(6).map { it.photo }.reversed()
        val album = manualAlbum(photos).copy(byDate=true)
        val result = resizeAlbum(album,pool,features,emptySet(),100,Direction())
        assertEquals(100,result.moments.size)
        assertTrue(result.byDate)
        assertEquals(photos,result.moments.map { it.pick.photo }.filter { it in photos })
        assertTrue(result.moments.none { it.pick.reason.contains("pinned") })
        assertEquals(result,Project.decode(Project(result,"Trip","",emptyMap(),emptySet(),emptyMap(),null).encode()).album)
    }

    @Test fun shrinkToPinsPreservesTheirRelativeOrder() = runBlocking {
        val album = manualAlbum(pool.take(8).map { it.photo }.reversed())
        val pins = setOf(pool[2].photo.uri,pool[7].photo.uri)
        val result = resizeAlbum(album,pool,features,pins,2,Direction())
        assertEquals(pins,result.pickIds())
        assertEquals(pool[7].photo,result.moments.first().pick.photo)
    }

    @Test fun styleAndRemovedPhotosRoundTripIndependentlyOfOldDrafts() {
        val recipe = EditRecipe(java.util.UUID.randomUUID().toString(),Direction(AlbumStyle.SOCIAL,Emphasis.PEOPLE),setOf(pool.last().photo.uri))
        val draft = Project(manualAlbum(listOf(pool.first().photo)),"Trip","",emptyMap(),emptySet(),emptyMap(),null,recipe)
        assertEquals(draft,Project.decode(draft.encode()))
    }
}

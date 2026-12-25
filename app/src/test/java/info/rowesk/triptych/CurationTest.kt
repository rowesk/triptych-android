package info.rowesk.triptych

import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class CurationTest {
    private fun shot(i: Int, light: Int = 120) = Candidate(
        Photo("local:$i", 1_700_000_000_000L + i*86_400_000L), java.util.Random(i.toLong()).nextLong(),
        light, 18.0, "id$i")
    private fun signals(index: Int, vararg faces: Portrait) =
        Signals(FloatArray(110) { if (it == index) 1f else 0f }, emptySet(), faces.toList())

    @Test fun expressionAndFaceQuality() {
        val blink = Portrait(.06f, .1f, 8.0, false)
        val open = blink.copy(eyes=.95f)
        assertTrue(open.score > blink.score)
        assertTrue(blink.copy(smile=.96f).score > blink.score)
        assertTrue(blink.copy(eyes=null).score > blink.score)
        assertTrue(open.score > open.copy(cropped=true).score)
        assertTrue(open.score > open.copy(detail=1.0).score)
    }

    @Test fun crossDayTakesBelongToOnePickAndStrongestExpressionWins() = runBlocking {
        val pool = List(3) { shot(it) }
        val signals = mapOf("local:0" to signals(0, Portrait(.05f,.1f,5.0,false)),
            "local:1" to signals(0, Portrait(.95f,.95f,6.0,false)), "local:2" to signals(2))
        val album = curatedAlbum(pool,emptySet(),3,signals)
        assertEquals(3,album.shortOf)
        assertEquals(2,album.moments.size)
        val group = album.moments.single { it.frames.size == 2 }
        assertEquals(pool[1].photo,group.pick.photo)
        assertEquals(pool[0].photo,group.frames.last().photo)
    }

    @Test fun pinnedDarkFrameSurvivesAndAlternativesStayUnique() = runBlocking {
        val pool = List(15) { shot(it, if (it == 0) 1 else 130) }
        val features = pool.associate { it.photo.uri to signals(1) }
        val album = curatedAlbum(pool,setOf("local:0"),10,features)
        assertEquals("local:0",album.moments.single().pick.photo.uri)
        assertEquals(7,album.moments.single().frames.distinctBy { it.photo.uri }.size)
    }

    @Test fun unrelatedScenesDoNotFillEmptySwapSlots() = runBlocking {
        val pool = List(105) { shot(it) }
        val features = pool.mapIndexed { i,c -> c.photo.uri to signals(i) }.toMap()
        for (target in listOf(1,20,100)) {
            val album = curatedAlbum(pool,emptySet(),target,features)
            assertEquals(target,album.moments.size)
            assertTrue(album.moments.all { it.frames.size == 1 })
        }
    }

    @Test(expected=ReviewError::class) fun tooManyPins() {
        runBlocking {
            val pool = List(2) { shot(it) }
            val features = pool.associate { it.photo.uri to signals(0) }
            curatedAlbum(pool, features.keys, 1, features)
        }
    }
}

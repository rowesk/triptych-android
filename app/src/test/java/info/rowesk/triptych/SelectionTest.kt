package info.rowesk.triptych

import org.json.*
import org.junit.Assert.*
import org.junit.Test
import java.util.Base64

class SelectionTest {
    private val photos=List(205) { Photo("content://photos/$it",it*500_000L+1) }
    private fun candidate(i:Int)=Candidate(photos[i],i.toLong(),100,25.0,"pic$i")
    private fun frame(id:Int)=JSONObject().put("id",id).put("reason","Clear foreground")
    private fun response(ids:List<Int>,alts:List<Int> = emptyList()):String {
        val moments=ids.map { JSONObject().put("pick",frame(it)).put("alternatives",JSONArray(alts.map(::frame))) }
        val body=JSONObject().put("moments",JSONArray(moments)).toString()
        val message=JSONObject().put("type","message").put("content",JSONArray().put(
            JSONObject().put("type","output_text").put("text",body)))
        return JSONObject().put("status","completed").put("output",JSONArray().put(message)).toString()
    }
    @Test fun budgetAndCoverage(){
        val list=shortlist(photos.indices.map(::candidate))
        assertEquals(MAX_PHOTOS,list.size)
        assertEquals(photos.first(),list.first().photo)
        assertTrue(list.last().photo.time>=photos[203].time)
    }
    @Test fun duplicatesBlanksAndBursts(){
        val first=candidate(1)
        val burst=List(12) { first.copy(photo=Photo("p$it",1000L+it),focus=it.toDouble(),digest="x$it") }
        val result=shortlist(burst+burst+candidate(5).copy(light=0,focus=0.0))
        assertEquals(7,result.size)
        assertEquals(11.0,result.maxOf { it.focus },0.01)
    }
    @Test fun geoBoundaries(){
        assertTrue(Geo(0.0,179.99).near(Geo(0.0,-179.99)))
        assertFalse(Geo(0.0,0.0).near(Geo(1.0,0.0)))
    }
    @Test fun limitedRequest(){
        val bytes=byteArrayOf(1,2,3)
        val body=String(Vision.request(listOf(1 to bytes)))
        val data=JSONObject(body)
        assertEquals("gpt-6.1-terra",data.getString("model"))
        assertEquals("high",data.getJSONObject("reasoning").getString("effort"))
        assertFalse(data.getBoolean("store"))
        assertFalse(body.contains("content://"))
        assertFalse(body.contains("Bearer"))
        assertEquals(8000,data.getInt("max_output_tokens"))
        assertTrue(data.getJSONObject("text").getJSONObject("format").getBoolean("strict"))
        val content=data.getJSONArray("input").getJSONObject(0).getJSONArray("content")
        assertEquals(2,content.length())
        assertEquals("data:image/jpeg;base64,"+Base64.getEncoder().encodeToString(bytes),content.getJSONObject(1).getString("image_url"))
        for (count in listOf(0,201)) assertThrows(IllegalArgumentException::class.java) {
            Vision.request(List(count){1 to bytes})
        }
    }
    @Test fun refusesInvalidOrRepeatedAnswers(){
        listOf(response(listOf(0)),response(listOf(206)),response(listOf(1,1)),response(listOf(1,2),listOf(2)),
            response((1..21).toList()),response(listOf(1),(2..8).toList()),"{}","not JSON",
            response(listOf(2)).replace("completed","incomplete")).forEach {
            assertThrows(Exception::class.java) { Vision.parse(it,photos) }
        }
    }
    @Test fun qualityOverQuotaAndConfirmedSwap(){
        val album=Vision.parse(response(listOf(2),listOf(1,3)),photos)
        assertEquals(1,album.moments.size)
        val swapped=album.swap(0,1)
        assertEquals(photos[1],album.moments.single().pick.photo)
        assertEquals(photos[0],swapped.moments.single().pick.photo)
        assertEquals(2,swapped.moments.single().frames.size-1)
        assertEquals(0,Vision.parse(response(emptyList()),photos).moments.size)
    }
    @Test fun dateOrderDoesNotMutateStory(){
        val a=Vision.parse(response(listOf(9,1,4)),photos)
        assertEquals(listOf(1,2,0),a.copy(byDate=true).order)
        assertEquals(listOf(0,1,2),a.order)
    }
    @Test fun safeFolder(){
        listOf("","  ",".","..","../x","a/b","a\\b","bad:","hidden.","a".repeat(121)).forEach { assertNotNull(albumProblem(it)) }
        assertNull(albumProblem("Amalfi 2026"))
    }
}

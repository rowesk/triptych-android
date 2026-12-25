package info.rowesk.triptych

import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.io.IOException
import java.util.Base64

class ReviewEngineTest {
    private val today = TerraPrice.checked
    private fun plan(count: Int) = ReviewPlan(List(count) {
        ReviewImage(Photo("content://private/$it",0),512,384,30_000,"jpeg$it")
    })
    private fun ReviewPlan.quoteFor(engine: ReviewEngine) = quote(engine.progress,today)
    private fun frame(id: Int) = JSONObject().put("id",id).put("reason","Distinctive foreground")
    private fun answer(count: Int = 20, swaps: Boolean = false): String {
        val rows = List(count) { i ->
            val alternatives = JSONArray()
            if (swaps) alternatives.put(frame(count+i+1))
            JSONObject().put("pick",frame(i+1)).put("alternatives",alternatives)
        }
        val body = JSONObject().put("moments",JSONArray(rows)).toString()
        val part = JSONObject().put("type","output_text").put("text",body)
        val message = JSONObject().put("type","message").put("content",JSONArray().put(part))
        val usage = JSONObject().put("input_tokens",1000).put("output_tokens",500)
        return JSONObject().put("status","completed").put("output",JSONArray().put(message))
            .put("usage",usage).toString()
    }

    @Test fun pricesUseDimensionsEachRequestAndAge() {
        val standard = plan(200)
        val slim = ReviewPlan(standard.images.map { it.copy(height = 100) })
        val initial = ReviewProgress()
        assertNotEquals(standard.quote(initial,today).estimate,slim.quote(initial,today).estimate)
        assertEquals(0.272005,TerraPrice.usd(272000,1),1e-9)
        assertEquals(0.5440095,TerraPrice.usd(272001,1),1e-9)
        assertEquals(0.00005,TerraPrice.usd(1000,0,1000),1e-9)
        assertFalse(TerraPrice.current(today,"other"))
        assertFalse(plan(0).quote(initial,today).available)
        assertFalse(plan(5001).quote(initial,today).available)
        assertTrue(standard.quote(initial,today.plusDays(91)).estimate.contains("unavailable"))
        val full = plan(5000)
        assertTrue(full.quote(initial,today).available)
        assertFalse(full.quote(initial,today.plusDays(91)).available)
        assertFalse(full.quote(initial,today.minusDays(1)).available)
        assertEquals(1,standard.maximum)
        assertEquals(3,plan(201).maximum)
        assertEquals(29,full.maximum)
        assertEquals(listOf(167,167,166),groups((0 until 500).toList()).map { it.size })
    }

    @Test fun streamingLengthAndShapeMatchActual200PreviewRequest() {
        val previews = List(200) { i -> i to ByteArray(700+i) { 127 } }
        val request = Vision.request(previews)
        assertEquals(request.size.toLong(),Vision.size(previews.map { it.first },previews.map { it.second.size }))
        val json = JSONObject(String(request))
        assertFalse(json.getBoolean("store"))
        val parts = json.getJSONArray("input").getJSONObject(0).getJSONArray("content")
        assertEquals(400,parts.length())
        assertEquals("Photo 1, day unknown",parts.getJSONObject(0).getString("text"))
        previews.forEachIndexed { i, (_,bytes) ->
            val image = parts.getJSONObject(2*i+1)
            assertEquals("high",image.getString("detail"))
            assertArrayEquals(bytes,Base64.getDecoder().decode(image.getString("image_url").substringAfter(',')))
        }
    }

    @Test fun interruptedFullReviewRequiresFreshApprovalAndNeverRepeatsCompletedBatches() = runBlocking<Unit> {
        val plan = plan(5000)
        var disk: Checkpoint? = null
        fun restore() = ReviewEngine(plan,disk?.record,{ today }) { disk = it }
        val first = restore()
        val original = plan.quoteFor(first)
        val sent = mutableListOf<List<Int>>()
        val failure = runCatching {
            first.run(original,false,{ _,_ -> }) { ids, batch ->
                assertTrue(disk!!.progress.unknown)
                if (batch == 13) throw IOException()
                sent += ids
                answer(swaps = true)
            }
        }
        assertTrue(failure.exceptionOrNull() is ReviewError)
        val resumed = restore()
        val remaining = plan.quoteFor(resumed)
        assertTrue(remaining.unknown && remaining.partial)
        assertEquals(17,remaining.requests)
        assertEquals(20,resumed.album.moments.size)
        assertNotEquals(original.estimate,remaining.estimate)
        var retries = 0
        for ((quote,approved) in listOf(original to true,remaining to false)) {
            val refused = runCatching {
                resumed.run(quote,approved,{ _,_ -> }) { _,_ -> retries++; answer() }
            }
            assertTrue(refused.exceptionOrNull() is ReviewError)
        }
        assertEquals(0,retries)
        val result = resumed.run(remaining,true,{ _,_ -> }) { ids, number ->
            sent += ids
            answer(swaps = number <= 25)
        }
        assertEquals((0 until 5000).toList(),sent.take(25).flatten())
        assertEquals(listOf(167,167,166,60),sent.drop(25).map { it.size })
        assertEquals(20,result.moments.size)
        val frames = result.moments.flatMap { it.frames }
        assertEquals(40,frames.size)
        assertEquals(40,frames.distinctBy { it.photo.uri }.size)
        assertEquals(result,restore().album)
        assertTrue(disk!!.receipt.contains("29000 input"))
        assertFalse(disk!!.record.contains("content://"))
        assertTrue(disk!!.progress.finished)
        assertFalse(plan.quoteFor(restore()).available)
        assertThrows(Exception::class.java) { ReviewEngine(plan(4999),disk!!.record) { } }
    }

    @Test fun storageFailurePreventsPaymentAndBadResponseNeverReplays() = runBlocking<Unit> {
        val plan = plan(2)
        val blocked = ReviewEngine(plan,null,{ today }) { throw IOException() }
        var count = 0
        val failed = runCatching { blocked.run(plan.quoteFor(blocked),false,{ _,_ -> }) { _,_ ->
            count++
            answer(2)
        } }
        assertTrue(failed.exceptionOrNull() is ReviewError)
        assertEquals(0,count)
        for (invalid in listOf("{}",answer(2).replace("completed","incomplete"),"bad JSON")) {
            val engine = ReviewEngine(plan,null,{ today }) {}
            val error = runCatching { engine.run(plan.quoteFor(engine),false,{ _,_ -> }) { _,_ -> count++; invalid } }
            assertTrue(error.exceptionOrNull() is ReviewError)
            assertTrue(engine.progress.unknown)
        }
        assertEquals(3,count)
    }

    @Test fun avoidExtraComparisonAndRetainValidPicks() = runBlocking<Unit> {
        val plan = plan(201)
        val engine = ReviewEngine(plan,null,{ today }) {}
        val album = engine.run(plan.quoteFor(engine),false,{ _,_ -> }) { _,number ->
            if (number == 1) answer(1) else answer(0)
        }
        assertEquals(2,engine.progress.completed)
        assertEquals(1,album.moments.size)
        val reply = Vision.read(answer(2,true),plan.images.take(2).map { it.photo })
        assertEquals(2,reply.album.moments.size)
        assertEquals(2,reply.skipped)
        assertTrue(reply.album.moments.all { it.frames.size == 1 })
    }

    @Test fun providerCodesNeverExposeRawMessages() {
        val text = """{"error":{"code":"insufficient_quota","message":"sk-private"}}"""
        val quota = Vision.rejected(429,text)
        assertFalse(quota.contains("sk-private"))
        assertTrue(quota.contains("balance"))
        assertNotEquals(quota,Vision.rejected(429,""))
        assertNotEquals(Vision.rejected(401,""),Vision.rejected(403,""))
        assertNotEquals(Vision.rejected(400,""),Vision.rejected(413,""))
    }

    @Test fun preserveEarlierNominationsWhenTheFinalComparisonIsEmpty() = runBlocking<Unit> {
        val plan = plan(201)
        var disk: Checkpoint? = null
        val engine = ReviewEngine(plan,null,{ today }) { disk = it }
        val stopped = runCatching {
            engine.run(plan.quoteFor(engine),false,{ _,_ -> }) { _,number ->
                if (number == 3) answer(0) else answer(2)
            }
        }
        assertTrue(stopped.exceptionOrNull() is ReviewError)
        val restored = ReviewEngine(plan,disk!!.record,{ today }) { fail("No additional request expected") }
        assertTrue(restored.progress.finished && restored.progress.partial)
        assertEquals(4,restored.album.moments.size)
    }

    @Test fun stopBeforeTheNextBatchAndRejectAChangedSelection() = runBlocking<Unit> {
        val plan = plan(201)
        var disk: Checkpoint? = null
        val engine = ReviewEngine(plan,null,{ today }) { disk = it }
        var sent = 0
        val stopped = runCatching {
            engine.run(plan.quoteFor(engine),false,{ _,number ->
                if (number == 2) throw ReviewError("Stopped")
            }) { _,_ -> sent++; answer() }
        }
        assertTrue(stopped.exceptionOrNull() is ReviewError)
        assertEquals(1,sent)
        assertEquals(1,disk!!.progress.completed)
        assertFalse(disk!!.progress.unknown)
        val changed = ReviewPlan(plan.images.mapIndexed { i, image ->
            if (i == 200) image.copy(digest = "new bytes") else image
        })
        assertThrows(Exception::class.java) { ReviewEngine(changed,disk!!.record) {} }
        val refused = runCatching {
            engine.run(changed.quoteFor(engine),false,{ _,_ -> }) { _,_ -> sent++; answer() }
        }
        assertTrue(refused.exceptionOrNull() is ReviewError)
        assertEquals(1,sent)
    }

    @Test fun distinguishExplicitRejectionFromUncertainServiceFailure() = runBlocking<Unit> {
        val plan = plan(2)
        var disk: Checkpoint? = null
        val engine = ReviewEngine(plan,null,{ today }) { disk = it }
        val denied = runCatching {
            engine.run(plan.quoteFor(engine),false,{ _,_ -> }) { _,_ -> throw ReviewError("Denied") }
        }
        assertEquals("Denied",denied.exceptionOrNull()?.message)
        assertFalse(disk!!.progress.unknown)
        val outage = runCatching {
            engine.run(plan.quoteFor(engine),false,{ _,_ -> }) { _,_ -> throw UncertainReview("Outage.") }
        }
        assertTrue(outage.exceptionOrNull()?.message.orEmpty().contains("charged"))
        assertTrue(disk!!.progress.unknown)
        assertTrue(disk!!.receipt.contains("charged"))
        assertFalse(disk!!.receipt.contains("content://"))
    }

    @Test fun sizeTravelsThroughPlanRequestAndValidation() {
        val small = ReviewPlan(plan(200).images, 10)
        val large = ReviewPlan(small.images, 100)
        assertNotEquals(small.signature, large.signature)
        assertNotEquals(small.quote(ReviewProgress(),today).estimate, large.quote(ReviewProgress(),today).estimate)
        assertEquals(52, ReviewPlan(plan(5000).images, 100).maximum)
        val out = java.io.ByteArrayOutputStream()
        Vision.write(out, listOf(1), 37) { byteArrayOf(1,2,3) }
        assertEquals(out.size().toLong(), Vision.size(listOf(1),listOf(3),37))
        val json = JSONObject(out.toString("UTF-8"))
        assertTrue(json.getString("instructions").contains("Pick 37 "))
        assertEquals(37, json.getJSONObject("text").getJSONObject("format").getJSONObject("schema")
            .getJSONObject("properties").getJSONObject("moments").getInt("maxItems"))
        assertEquals(Vision.outputLimit(37), json.getInt("max_output_tokens"))
        assertThrows(IllegalArgumentException::class.java) {
            Vision.read(answer(11), small.images.map { it.photo }, target = 10)
        }
        assertEquals(100, Vision.read(answer(100), large.images.map { it.photo }, target = 100).album.moments.size)
    }
}

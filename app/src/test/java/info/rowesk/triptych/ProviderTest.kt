package info.rowesk.triptych

import java.io.ByteArrayOutputStream
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class ProviderTest {
    @Test fun previewBodiesMatchQuotedBytes() {
        for (provider in Provider.entries) {
            val out = ByteArrayOutputStream()
            val days = listOf(0,2)
            Vision.write(out,days,2,provider) { byteArrayOf(1,2) }
            assertEquals(Vision.size(days,listOf(2,2),2,provider),out.size().toLong())
            val body = JSONObject(out.toString("UTF-8"))
            assertEquals(provider.model,body.getString("model"))
            val messages = body.getJSONArray(if (provider == Provider.TERRA) "input" else "messages")
            val parts = messages.getJSONObject(messages.length()-1).getJSONArray("content")
            assertEquals(4,parts.length())
            assertEquals("Photo 2, day 2",parts.getJSONObject(2).getString("text"))
            val image = parts.getJSONObject(3)
            val data = when(provider) {
                Provider.SONNET -> image.getJSONObject("source").getString("data")
                Provider.FLASH -> image.getJSONObject("image_url").getString("url")
                Provider.TERRA -> image.getString("image_url")
            }
            assertEquals("AQI=",data.substringAfter(','))
            assertEquals(provider == Provider.SONNET, "x-api-key" in provider.headers("fixture"))
        }
    }

    @Test fun completedResponsesAndUsage() {
        val sonnet = JSONObject("""{"stop_reason":"end_turn","content":[{"type":"text","text":"{}"}],"usage":{"input_tokens":10,"output_tokens":8}}""")
        val flash = JSONObject("""{"choices":[{"finish_reason":"stop","message":{"content":"{}"}}],"usage":{"prompt_tokens":10,"completion_tokens":8}}""")
        for ((provider, response) in listOf(Provider.SONNET to sonnet,Provider.FLASH to flash)) {
            assertEquals("{}",provider.text(response))
            assertEquals(Usage(10,8,0),provider.usage(response))
        }
        sonnet.put("stop_reason","max_tokens")
        flash.getJSONArray("choices").getJSONObject(0).put("finish_reason","length")
        assertThrows(IllegalArgumentException::class.java) { Provider.SONNET.text(sonnet) }
        assertThrows(IllegalArgumentException::class.java) { Provider.FLASH.text(flash) }
    }

    @Test fun aQuoteCannotBeReusedWithAnotherProvider() {
        val image = ReviewImage(Photo("local:1",0),512,384,1024,"a")
        val quotes = Provider.entries.map {
            ReviewPlan(listOf(image),1,it).quote(ReviewProgress(),TerraPrice.checked)
        }
        assertEquals(3,quotes.map { it.signature }.distinct().size)
        assertEquals(3,quotes.map { it.estimate }.distinct().size)
        assertTrue(quotes.all { it.available })
    }
}

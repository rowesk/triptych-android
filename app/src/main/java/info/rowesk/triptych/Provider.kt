package info.rowesk.triptych

import org.json.JSONObject

internal enum class Provider(
    val company: String, val title: String, val model: String, val endpoint: String,
    val console: String, val bodyLimit: Long, val inputRate: Double, val outputRate: Double
) {
    TERRA("OpenAI", Vision.DISPLAY_MODEL, Vision.MODEL, Vision.ENDPOINT,
        "https://platform.openai.com/usage", 512_000_000, 1.0, 5.0),
    SONNET("Anthropic", "Claude Sonnet 5.6", "claude-sonnet-5-6", "https://api.anthropic.com/v1/messages",
        "https://platform.claude.com/settings/usage", 32_000_000, 2.0, 10.0),
    FLASH("OpenCode", "DeepSeek V4.1 Flash", "deepseek-v4.1-flash",
        "https://opencode.ai/inference/openai/v1/chat/completions", "https://opencode.ai/console",
        48L * 1024 * 1024, .12, .48);

    fun cost(input: Int, output: Int, cached: Int = 0) =
        if (this == TERRA) TerraPrice.usd(input,output,cached)
        else (inputRate * input + outputRate * output) / 1_000_000

    fun accepts(key: String): Boolean {
        if (key.length !in 20..512 || key.any { it.code !in 33..126 }) return false
        return when (this) {
            SONNET -> key.startsWith("sk-ant-")
            TERRA -> key.startsWith("sk-") && !key.startsWith("sk-ant-") && !key.startsWith("sk-opencode-")
            FLASH -> !key.startsWith("sk-ant-") && !key.startsWith("sk-proj-")
        }
    }

    fun headers(key: String): Map<String,String> = when (this) {
        SONNET -> mapOf("x-api-key" to key, "anthropic-version" to "2023-06-01")
        else -> mapOf("Authorization" to "Bearer $key")
    }

    // Only a completed turn can enter the shared pick and duplicate validator.
    fun text(data: JSONObject): String = when (this) {
        SONNET -> {
            require(data.getString("stop_reason") == "end_turn")
            val parts = data.getJSONArray("content")
            (0 until parts.length()).map { parts.getJSONObject(it) }
                .filter { it.getString("type") == "text" }.joinToString("") { it.getString("text") }
        }
        FLASH -> {
            val choice = data.getJSONArray("choices").getJSONObject(0)
            require(choice.getString("finish_reason") == "stop")
            choice.getJSONObject("message").getString("content")
        }
        TERRA -> {
            require(data.optString("status") == "completed")
            val output = data.getJSONArray("output")
            val message = (0 until output.length()).map { output.getJSONObject(it) }
                .single { it.optString("type") == "message" }
            val parts = message.getJSONArray("content")
            require(parts.length() == 1 && parts.getJSONObject(0).getString("type") == "output_text")
            parts.getJSONObject(0).getString("text")
        }
    }.trim().removePrefix("```json").removePrefix("```").removeSuffix("```").trim()

    fun usage(data: JSONObject): Usage? {
        val raw = data.optJSONObject("usage") ?: return null
        if (this != FLASH) return Usage.read(raw)
        return Usage.read(JSONObject().put("input_tokens",raw.opt("prompt_tokens"))
            .put("output_tokens",raw.opt("completion_tokens")))
    }
}

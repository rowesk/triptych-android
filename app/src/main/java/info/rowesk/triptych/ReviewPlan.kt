package info.rowesk.triptych

import java.security.MessageDigest
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import java.util.Base64
import java.util.Locale
import kotlin.math.ceil
import org.json.JSONObject

// https://developers.openai.com/api/docs/models/gpt-6.1-terra
internal object TerraPrice {
    val checked: LocalDate = LocalDate.of(2026,12,25)
    fun current(today: LocalDate, model: String = Vision.MODEL) =
        model == "gpt-6.1-terra" && ChronoUnit.DAYS.between(checked,today) in 0L..90L

    fun usd(input: Int, output: Int, cached: Int = 0): Double {
        val long = input > 272_000
        return ((input - cached + cached * 0.05) * (if (long) 2.0 else 1.0) +
            output * (if (long) 7.5 else 5.0)) / 1_000_000
    }

    fun format(usd: Double) = String.format(Locale.US,"$%.3f",ceil(usd * 1000) / 1000)
}

data class Usage(val input: Int, val output: Int, val cached: Int) {
    companion object {
        fun read(raw: JSONObject?): Usage? {
            val input = raw?.opt("input_tokens") as? Int ?: return null
            val output = raw.opt("output_tokens") as? Int ?: return null
            val cached = raw.optJSONObject("input_tokens_details")?.opt("cached_tokens") as? Int ?: 0
            if (input !in 0..1_050_000 || output !in 0..128_000 || cached !in 0..input) return null
            return Usage(input,output,cached)
        }
    }
}

data class ReviewQuote(
    val count: Int, val totalRequests: Int, val completed: Int, val estimate: String,
    val upload: String, val details: String, val available: Boolean, val unknown: Boolean,
    val partial: Boolean, val finished: Boolean, internal val signature: String, internal val attempt: Int
) {
    val requests get() = if (finished) 0 else totalRequests - completed
    val large get() = totalRequests > 1
}

internal data class ReviewImage(
    val photo: Photo, val width: Int, val height: Int, val size: Int, val digest: String
) {
    // The image guide gives the GPT-5.6 Terra multiplier, but no separate 6.1 row.
    val tokens get() = ceil(((width + 31)/32) * ((height + 31)/32) * 1.2).toInt()
}

internal data class ReviewProgress(
    val completed: Int = 0, val unknown: Boolean = false, val partial: Boolean = false,
    val finished: Boolean = false, val attempts: Int = 0
)

// Keep adjacent takes together without leaving a tiny final group.
internal fun <T> groups(items: List<T>): List<List<T>> {
    val count = (items.size + MAX_PHOTOS - 1) / MAX_PHOTOS
    return List(count) { i ->
        val from = (items.size*i + count - 1) / count
        val through = (items.size*(i+1) + count - 1) / count
        items.subList(from,through)
    }
}

internal class ReviewPlan(val images: List<ReviewImage>, val target: Int = DEFAULT_PICKS, val provider: Provider = Provider.TERRA) {
    init { require(target in 1..MAX_PICKS) }
    private val origin = images.asSequence().filter { it.photo.knownDate }.map { it.photo.time }.minOrNull()?.localDate()
    val days = images.map {
        if (it.photo.knownDate && origin != null)
            ChronoUnit.DAYS.between(origin,it.photo.time.localDate()).toInt()+1 else 0
    }
    val signature: String = run {
        val sha = MessageDigest.getInstance("SHA-256")
        sha.update("album-v1/${provider.model}/$MAX_PHOTOS/$target\n".toByteArray())
        // A change of device time zone must not make completed batches look new.
        images.forEach { item ->
            sha.update("${item.photo.uri.length}:${item.photo.uri}:${item.photo.time}:${item.digest}\n".toByteArray())
        }
        Base64.getUrlEncoder().withoutPadding().encodeToString(sha.digest())
    }
    private data class Pass(val bytes: Long, val tokens: Int)
    private val passes = buildList {
        if (images.isEmpty() || images.size > MAX_SOURCE) return@buildList
        val first = groups(images.indices.toList())
        first.forEach { ids ->
            val labels = ids.map { days[it] }
            add(Pass(Vision.size(labels,ids.map { images[it].size },target,provider),
                Vision.textTokens(labels,target,provider) + ids.sumOf { images[it].tokens }))
        }
        // Until nominations arrive, budget each finalist at the largest preview size.
        val largest = images.maxOf { it.size }
        val maxTokens = images.maxOf { it.tokens }
        var batches = first.size
        while (batches > 1) {
            val next = groups(List(batches * target) { 0 })
            next.forEach { ids ->
                val labels = List(ids.size) { Int.MAX_VALUE }
                add(Pass(Vision.size(labels,List(ids.size) { largest },target,provider),
                    Vision.textTokens(labels,target,provider) + ids.size * maxTokens))
            }
            batches = next.size
        }
    }
    val maximum get() = passes.size

    fun quote(progress: ReviewProgress, today: LocalDate = LocalDate.now()): ReviewQuote {
        val valid = maximum > 0 && images.distinctBy { it.photo.uri }.size == images.size &&
            images.all { it.width in 1..512 && it.height in 1..512 && it.size in 1..524288 && it.digest.isNotEmpty() } &&
            passes.all { it.bytes <= provider.bodyLimit && it.tokens + Vision.outputLimit(target) <= 1_050_000 }
        val current = TerraPrice.current(today)
        val remaining = if (progress.finished) emptyList() else passes.drop(progress.completed)
        val estimate = when {
            !valid -> "Estimate unavailable"
            progress.finished -> "No new charge"
            !current -> "Estimate unavailable. Check current ${provider.company} pricing."
            else -> {
                val typical = remaining.sumOf { provider.cost(it.tokens,1000 + 50 * target) }
                val high = remaining.sumOf { provider.cost(it.tokens,Vision.outputLimit(target)) }
                "USD ${TerraPrice.format(typical)} to ${TerraPrice.format(high)}"
            }
        }
        val bytes = remaining.sumOf { it.bytes }
        val upload = if (bytes < 1_000_000L) "${(bytes+999)/1000} KB" else
            String.format(Locale.US,"%.1f MB",bytes/1_000_000.0)
        val details = when {
            !valid -> "Select readable previews up to 512 pixels. Choose fewer if the set is too large."
            progress.finished -> "This review has finished. You can edit your selection locally."
            else -> buildString {
                append("${provider.company} standard rates checked ${TerraPrice.checked}. ")
                if (!current) append("Rates need a new check before a multi-request review. ")
                append("USD ${provider.inputRate} per million input tokens and ${provider.outputRate} per million output tokens. ")
                append("We approximate image tokens using 32 px patches × 1.2. Actual image costs vary by provider. ")
                append("Each request includes labels, instructions, the reply format and ${1000 + 50 * target} to ${Vision.outputLimit(target)} output tokens including reasoning. ")
                if (maximum > 1) append("Later comparisons budget for the largest previews. ")
                append("Your bill can differ. This excludes retries and previous charges.")
            }
        }
        return ReviewQuote(images.size,maximum,progress.completed,estimate,upload,details,
            valid && !progress.finished && (current || maximum == 1),progress.unknown,progress.partial,
            progress.finished,signature,progress.attempts)
    }
}

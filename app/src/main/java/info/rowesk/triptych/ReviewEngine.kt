package info.rowesk.triptych

import kotlinx.coroutines.CancellationException
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

internal data class Checkpoint(val progress: ReviewProgress, val record: String, val receipt: String)

// Keep one serial queue. Restore by replaying validated local IDs, never network
// calls. IDs in a provider reply are local to its batch; journal IDs span the plan.
internal class ReviewEngine(
    private val plan: ReviewPlan,
    record: String?,
    private val today: () -> java.time.LocalDate = { java.time.LocalDate.now() },
    private val persist: (Checkpoint) -> Unit
) {
    private val positions = plan.images.mapIndexed { i, item -> item.photo.uri to i }.toMap()
    private var previous = emptyList<Moment>()
    private val nominees = mutableListOf<Moment>()
    private var round = groups(plan.images.indices.toList())
    private var batch = 0
    private var attempts = 0
    private var uncertain = false
    private var skipped = 0
    private var submissions = 0
    private val usage = mutableListOf<Usage>()
    private val results = JSONArray()
    private val done get() = round.isEmpty()
    private val current get() = round[batch]
    private val completed get() = results.length()
    val progress get() = ReviewProgress(completed,uncertain,nominees.isNotEmpty() || previous.isNotEmpty(),done,attempts)
    val album get() = Album(nominees.ifEmpty { previous }.take(plan.target))
    val warning get() = if (skipped == 0) "" else
        "Triptych skipped $skipped invalid or repeated choices. Check the picks and add your own."

    init {
        require(positions.size == plan.images.size && plan.maximum > 0)
        if (record != null) {
            val stored = JSONObject(record)
            require(stored.getString("plan") == plan.signature)
            val history = stored.getJSONArray("results")
            require(history.length() <= plan.maximum)
            repeat(history.length()) { advance(history.getJSONObject(it)) }
            attempts = stored.getInt("attempts")
            uncertain = stored.getBoolean("uncertain")
            require(attempts >= completed && !(done && uncertain))
        }
    }

    private fun save() {
        val json = JSONObject().put("plan",plan.signature).put("results",results)
            .put("uncertain",uncertain).put("attempts",attempts)
        val receipt = buildString {
            append(LocalDateTime.now().format(DateTimeFormatter.ofPattern("d MMM yyyy HH:mm")))
            append(" · ${plan.provider.title} · ${plan.images.size} approved previews. ")
            append("$completed completed, $attempts attempted. $submissions previews in completed requests including comparisons. ")
            if (usage.isEmpty()) append("No token usage reported.")
            else {
                append("${plan.provider.company} reported ${usage.sumOf { it.input }} input and ${usage.sumOf { it.output }} output tokens")
                append(" for ${usage.size} of $completed replies. ")
                if (TerraPrice.current(today())) {
                    val cost = usage.sumOf { plan.provider.cost(it.input,it.output,it.cached) }
                    append("Estimated USD ${TerraPrice.format(cost)} for reported usage.")
                }
            }
            if (uncertain) append(" The last request may have been charged. Check ${plan.provider.company} usage before retrying.")
            else if (attempts > completed) append(" Check ${plan.provider.company} usage for any other charges.")
            if (skipped > 0) append(" $warning")
        }
        try {
            persist(Checkpoint(progress,json.toString(),receipt))
        } catch (_: Exception) {
            throw ReviewError("Could not save review progress. Free some space and check ${plan.provider.company} usage before retrying.")
        }
    }

    private fun encode(reply: Vision.Reply): JSONObject {
        val rows = reply.album.moments.map { moment ->
            JSONArray(moment.frames.map { frame -> JSONArray().put(positions.getValue(frame.photo.uri)).put(frame.reason) })
        }
        return JSONObject().put("rows",JSONArray(rows)).put("skipped",reply.skipped).apply {
            reply.usage?.let { put("tokens",JSONArray().put(it.input).put(it.output).put(it.cached)) }
        }
    }

    private fun advance(result: JSONObject) {
        require(!done && completed < plan.maximum)
        val remaining = current.toMutableSet()
        val inherited = previous.associateBy { it.pick.photo.uri }
        val rows = result.getJSONArray("rows")
        require(rows.length() <= plan.target)
        repeat(rows.length()) { i ->
            val row = rows.getJSONArray(i)
            require(row.length() in 1..7)
            val frames = List(row.length()) { j ->
                val value = row.getJSONArray(j)
                val index = value.get(0) as Int
                val reason = value.get(1) as String
                require(remaining.remove(index) && reason.isNotBlank() && reason.length <= 400)
                Frame(plan.images[index].photo,reason)
            }
            // Prior swaps never entered the next round, so cannot conflict with
            // any winning ID. Keep them when comparison left empty swap slots.
            val earlier = inherited[frames.first().photo.uri]?.frames?.drop(1).orEmpty()
            nominees += Moment((frames + earlier).take(7))
        }
        result.optJSONArray("tokens")?.let { usage += Usage(it.getInt(0),it.getInt(1),it.getInt(2)) }
        skipped += result.getInt("skipped")
        submissions += current.size
        results.put(result)
        uncertain = false
        if (++batch < round.size) return
        if (round.size == 1 || nominees.size < 2) {
            round = emptyList()
            return
        }
        previous = nominees.toList()
        nominees.clear()
        round = groups(previous.map { positions.getValue(it.pick.photo.uri) }.sorted())
        batch = 0
    }

    suspend fun run(
        confirmation: ReviewQuote,
        allowRetry: Boolean,
        prepare: suspend (List<Int>, Int) -> Unit,
        post: (List<Int>, Int) -> String
    ): Album {
        if (plan.quote(progress,today()) != confirmation || !confirmation.available || (uncertain && !allowRetry))
            throw ReviewError("The review changed. Check the previews and price again.")
        val limit = attempts + confirmation.requests
        while (!done) {
            if (attempts >= limit || completed >= plan.maximum)
                throw ReviewError("The approved requests are complete. Check the remaining review before continuing.")
            val number = completed + 1
            prepare(current,number)
            if (plan.maximum > 1 && !TerraPrice.current(today()))
                throw ReviewError("The price check expired. Open your partial picks or update pricing before continuing.")
            val priorRisk = uncertain
            uncertain = true
            attempts++
            save() // Must reach disk before opening the connection.
            val response = try {
                post(current,number)
            } catch (failure: ReviewError) {
                uncertain = priorRisk
                save()
                throw failure
            } catch (failure: CancellationException) {
                throw failure
            } catch (failure: UncertainReview) {
                throw ReviewError("${failure.explanation} You may have been charged. Check usage before retrying.")
            } catch (_: Exception) {
                throw ReviewError("No reply arrived. The connection or ${plan.provider.company} service may have failed. You may have been charged. Check usage before trying again.")
            }
            val reply = try {
                Vision.read(response,current.map { plan.images[it].photo },target = plan.target, provider = plan.provider)
            } catch (_: Exception) {
                throw ReviewError("${plan.provider.company} returned an incomplete or unusable review. You may have been charged. Check usage before retrying.")
            }
            advance(encode(reply))
            save()
        }
        // An empty final comparison must not silently replace the old draft
        // with first-round nominees. Keep them available by explicit choice.
        if (nominees.isEmpty() && previous.isNotEmpty())
            throw ReviewError("${plan.provider.title} returned no final picks. ${plan.provider.company} may still charge for the review. You can use the earlier picks locally.")
        return album
    }
}

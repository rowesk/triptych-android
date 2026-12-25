package info.rowesk.triptych

import android.content.SharedPreferences
import androidx.core.content.edit
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.ByteArrayOutputStream

class ReviewState(private val prefs: SharedPreferences) {
    var receipt by mutableStateOf(prefs.getString("reviewReceipt",null).orEmpty())
        private set
    var pending by mutableStateOf(prefs.getString("reviewPending",null).orEmpty())
        private set
    var revision by mutableIntStateOf(0)
        private set
    var running by mutableStateOf(false)
        internal set
    var stopping by mutableStateOf(false)
        internal set

    fun stop() { if (running) stopping = true }

    // Discard the private review history with its import. Keep a redacted receipt,
    // including any charge warning, until the person forgets the project.
    internal fun discard() {
        prefs.edit {
            remove("reviewPending")
            prefs.all.keys.filter { it.startsWith("reviewStatus-") || it.startsWith("reviewRecord-") }
                .forEach { remove(it) }
        }
        pending = ""
        revision++
    }

    // Trip.clearProject also clears the project preferences.
    fun reset() {
        receipt = ""
        pending = ""
        revision++
    }

    // Only the small summary is needed to recalculate an approval quote.
    internal fun status(plan: ReviewPlan): ReviewProgress {
        val summary = prefs.getString("reviewStatus-${plan.signature}",null) ?: return ReviewProgress()
        return try {
            val json = JSONObject(summary)
            ReviewProgress(json.getInt("completed"),json.getBoolean("unknown"),json.getBoolean("partial"),
                json.getBoolean("finished"),json.getInt("attempts")).also {
                require(it.completed in 0..plan.maximum && it.attempts >= it.completed)
            }
        } catch (_: Exception) { ReviewProgress(unknown = true) }
    }

    internal fun restore(plan: ReviewPlan): ReviewEngine {
        val id = plan.signature
        val record = prefs.getString("reviewRecord-$id",null)
        val engine = try {
            ReviewEngine(plan,record) { checkpoint ->
                val state = checkpoint.progress
                val summary = JSONObject().put("completed",state.completed).put("unknown",state.unknown)
                    .put("partial",state.partial).put("finished",state.finished).put("attempts",state.attempts)
                val notice = when {
                    state.unknown -> "${plan.provider.company} may have charged for a request. Check usage before retrying."
                    state.finished -> ""
                    state.completed > 0 -> "${state.completed} review requests complete. Check the remaining cost to continue."
                    else -> ""
                }
                val saved = prefs.edit().putString("reviewRecord-$id",checkpoint.record)
                    .putString("reviewStatus-$id",summary.toString())
                    .putString("reviewPending",notice).putString("reviewReceipt",checkpoint.receipt).commit()
                receipt = checkpoint.receipt
                pending = notice
                revision++
                check(saved)
            }
        } catch (_: Exception) { null }
        if (engine == null || engine.progress != status(plan))
            throw ReviewError("Could not verify previous review progress. Check usage and choose photos locally.")
        return engine
    }
}

private fun Trip.reviewPlan(previews: List<Preview>, target: Int = imports.target) = ReviewPlan(previews.map {
    ReviewImage(it.photo,it.width,it.height,it.size,it.digest)
},target,provider)

fun Trip.reviewQuote(approved: List<Preview> = selected): ReviewQuote {
    val plan = reviewPlan(approved)
    return plan.quote(reviewState.status(plan))
}

fun Trip.usePartialReview() {
    if (page != Step.APPROVE || selected.isEmpty()) return
    val approved = selected
    work("Opening saved picks") {
        val result = withContext(Dispatchers.IO) { reviewState.restore(reviewPlan(approved)).album }
        if (result.moments.isEmpty()) throw ReviewError("No saved picks for these previews. Choose photos locally.")
        acceptResult(result)
    }
}

fun Trip.review(allowLarge: Boolean = false, allowRetry: Boolean = false, confirmation: ReviewQuote? = null) {
    if (transport == null && (!BuildConfig.CLOUD_AVAILABLE || confirmation == null)) return
    if (page != Step.APPROVE || reviewState.running) return
    val approved = selected
    if (approved.isEmpty()) return
    if (key.isEmpty()) { addKey(Step.APPROVE); return }
    val sessionKey = key
    val selectedProvider = provider
    val requested = imports.target
    work("Checking your review") {
        reviewState.running = true
        reviewState.stopping = false
        try {
            if (!flushImport()) throw ReviewError("Free some space to save your selection before sending.")
            val result = withContext(Dispatchers.IO) {
                val plan = reviewPlan(approved,requested)
                val engine = reviewState.restore(plan)
                val quote = plan.quote(engine.progress)
                if (quote.large && (!allowLarge || confirmation == null))
                    throw ReviewError("Check the full review cost and confirm all requests first.")
                if (quote.unknown && (!allowRetry || confirmation == null))
                    throw ReviewError("Check ${provider.company} usage before approving a new charge.")
                val album = engine.run(confirmation ?: quote,allowRetry,
                    prepare = { ids, _ ->
                        currentCoroutineContext().ensureActive()
                        if (reviewState.stopping) throw ReviewError("Review paused. Nothing else will be sent.")
                        verifySources(ids.map { approved[it] })
                        currentCoroutineContext().ensureActive()
                        if (reviewState.stopping || page != Step.APPROVE || selected != approved || imports.target != requested || key != sessionKey || provider != selectedProvider)
                            throw ReviewError("Review paused. Check the selection before continuing.")
                    },
                    post = { ids, number ->
                        if (reviewState.stopping) throw ReviewError("Review paused. Nothing else will be sent.")
                        val batch = ids.map { approved[it] }
                        val days = ids.map { plan.days[it] }
                        val bytes = Vision.size(days,batch.map { it.size },requested,plan.provider)
                        val step = "request $number of up to ${plan.maximum}"
                        progress = "Sending ${ids.size} previews · $step"
                        val write = { stream: java.io.OutputStream -> Vision.write(stream,days,requested,plan.provider) { batch[it].jpeg } }
                        val waiting = { progress = "Waiting for ${plan.provider.title} · $step" }
                        val fixture = transport
                        if (fixture == null) {
                            if (BuildConfig.CLOUD_AVAILABLE) Vision.send(plan.provider,sessionKey,bytes,write,waiting)
                            else throw ReviewError("Online review is disabled in this build.")
                        } else {
                            val body = ByteArrayOutputStream(bytes.toInt()).also(write).toByteArray()
                            waiting()
                            fixture(sessionKey,body)
                        }
                    })
                album to engine.warning
            }
            if (result.first.moments.isEmpty())
                throw ReviewError("${provider.title} found no strong picks. ${provider.company} may have charged for the review. Choose your own photos or change the selection.")
            acceptResult(result.first.copy(shortOf = requested.takeIf { result.first.moments.size < it }))
            if (result.second.isNotEmpty()) error = result.second
        } finally {
            reviewState.running = false
            reviewState.stopping = false
        }
    }
}

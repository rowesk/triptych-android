package info.rowesk.triptych

import android.content.Intent
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.core.net.toUri

@Composable
private fun CheckUsage(t: Trip) {
    val context = LocalContext.current
    var unavailable by remember { mutableStateOf(false) }
    Link("Check ${t.provider.company} usage in browser") {
        runCatching {
            context.startActivity(Intent(Intent.ACTION_VIEW, t.provider.console.toUri()))
        }.onFailure { unavailable = true }
    }
    if (unavailable) BodyCopy("Open ${t.provider.console} on a device with a browser.")
}

@Composable
private fun PreviousDraft(t: Trip, close: () -> Unit) {
    if (t.hasDraft) {
        Note("Replace ${t.draftTitle}?", "Keeping the new picks replaces this editable selection. Copies in Gallery stay in place.")
        Link("Finish the previous selection first") { close(); t.restore() }
    }
}

@Composable
internal fun ReviewRecovery(t: Trip, quote: ReviewQuote) {
    var useLocal by remember(quote) { mutableStateOf(false) }
    when {
        quote.unknown -> {
            Note("No usable reply", "${t.provider.company} may have charged for the last request. Check usage before you try again.")
            CheckUsage(t)
        }
        quote.finished -> BodyCopy(if (quote.partial) "This review has finished. Open the picks without another charge."
            else "This review returned no picks. ${t.provider.company} may still charge for it. Choose manually or change the selection.")
        quote.completed > 0 -> BodyCopy(pluralStringResource(R.plurals.approval_completed, quote.completed, quote.completed))
        t.reviewState.pending.isNotBlank() -> {
            Note("An earlier selection has unfinished work", "Changing the selection starts a separate review. Check usage before sending these previews.")
            CheckUsage(t)
        }
    }
    if (quote.partial) {
        Link(if (quote.finished) "Open reviewed picks" else "Use partial results") { useLocal = true }
    }
    if (useLocal) ApprovalDialog({ useLocal = false }) {
        Title(if (quote.finished) "Open " else "Use partial ", "picks?", 30)
        BodyCopy("Open up to ${t.imports.target} picks from the available results. This sends nothing to ${t.provider.company}.")
        PreviousDraft(t) { useLocal = false }
        Action("Open picks") { useLocal = false; t.usePartialReview() }
        Link("Cancel") { useLocal = false }
    }
}

@Composable
internal fun ReviewConsent(t: Trip, quote: ReviewQuote, close: () -> Unit,
    shortlist: () -> Unit, showApproved: () -> Unit) {
    var details by remember(quote) { mutableStateOf(false) }
    var large by remember(quote) { mutableStateOf(false) }
    var retry by remember(quote) { mutableStateOf(false) }
    val previews = pluralStringResource(R.plurals.approval_previews, quote.count, quote.count)
    val requests = pluralStringResource(R.plurals.approval_requests, quote.requests, quote.requests)
    val remaining = quote.completed > 0
    val unseen = t.selected.count { it.digest !in t.imports.inspected }
    val flagged = t.selected.count { it.photo.uri in t.imports.sensitive }
    ApprovalDialog(close) {
        Title(if (remaining) "Continue with " else "Send to ", "${t.provider.company}?", 30)
        Text("$previews approved · ${t.provider.title}", fontWeight = Bold)
        Text(quote.estimate, fontWeight = Bold, color = Blue)
        if (remaining) {
            BodyCopy(pluralStringResource(R.plurals.approval_completed, quote.completed, quote.completed))
            BodyCopy("Triptych skips completed batches. The estimate covers only the remaining work.")
        }
        BodyCopy("Up to $requests · About ${quote.upload} to upload. Your ${t.provider.company} API account pays.")
        if (t.hasKey) {
            BodyCopy("Key added for this session. ${t.provider.company} checks access when you send.", true)
            Link("Change API key") { close(); t.addKey(Step.APPROVE) }
        }
        if (quote.unknown) {
            Note("Another charge is possible", "${t.provider.company} may have processed the last request. Triptych has no usable reply.")
            CheckUsage(t)
            if (quote.available) CheckRow("Retry that request even if ${t.provider.company} charges again", retry) { retry = it }
        } else {
            BodyCopy("If you lose the connection, ${t.provider.company} may charge even if no reply arrives. Triptych won’t retry on its own.", true)
        }
        if (quote.large) {
            Note("Review in batches", "This can take several minutes and cost more than the shortlist. Triptych sends finalists again for comparison. If it stops, you may have only partial picks.")
            if (t.imports.full) Link("Use the shortlist of up to $MAX_PHOTOS instead") { shortlist() }
            if (quote.available) CheckRow("I approve up to $requests for this selection", large) { large = it }
        }
        if (flagged > 0) Text(pluralStringResource(R.plurals.approval_private, flagged, flagged), fontWeight = Bold)
        if (unseen > 0) BodyCopy("You haven’t opened ${pluralStringResource(R.plurals.approval_previews, unseen, unseen)} in full this session.")
        BodyCopy("Faces, places and documents may be recognisable.")
        Link("Inspect approved previews") { showApproved() }
        BodyCopy("Triptych sends still JPEGs up to 512 px and relative trip days. Filenames and GPS tags stay on your phone.", true)
        BodyCopy("${t.provider.company} can suggest up to ${t.imports.target} picks. It can charge even if it returns none.", true)
        if (quote.available) Link(if (details) "Hide estimate and privacy details" else "Estimate and privacy details") { details = !details }
        if (details || !quote.available) {
            BodyCopy(quote.details, true)
            BodyCopy("Your provider may retain request data under its policy. OpenCode routes requests to its inference providers.", true)
        }
        if (quote.available && t.hasKey) {
            PreviousDraft(t, close)
            val send = if (remaining) "Continue review" else
                pluralStringResource(R.plurals.approval_send, quote.count, quote.count)
            Action(send, enabled = (!quote.large || large) && (!quote.unknown || retry)) {
                close()
                t.review(allowLarge = large, allowRetry = retry, confirmation = quote)
            }
        }
        Link("Cancel") { close() }
    }
}

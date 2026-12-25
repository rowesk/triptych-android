package info.rowesk.triptych

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.provider.Settings
import android.widget.Toast
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.core.net.toUri

// Only the screen identifier crosses the clipboard boundary. Never copy raw failure messages.
internal fun diagnosticCode(page: Step): String = "TRIP-" + page.name

@Composable private fun Heading(id: Int) {
    Text(stringResource(id), Modifier.semantics { heading() }, fontWeight = Bold)
}

@Composable internal fun Help(t: Trip) {
    val context = LocalContext.current
    val version = remember(context) {
        context.packageManager.getPackageInfo(context.packageName, 0).versionName.orEmpty()
    }
    fun open(url: String) {
        runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, url.toUri())) }
            .onFailure { t.error = context.getString(R.string.help_url_error, url) }
    }
    Title(stringResource(R.string.help_heading), size = 36)
    Label(stringResource(R.string.help_build, version, Vision.DISPLAY_MODEL))
    BodyCopy(stringResource(R.string.help_limits, photoCount(MAX_SOURCE),
        androidx.compose.ui.res.pluralStringResource(R.plurals.approval_previews, MAX_PHOTOS, MAX_PHOTOS),
        androidx.compose.ui.res.pluralStringResource(R.plurals.editor_picks, MAX_PICKS, MAX_PICKS)))
    BodyCopy(stringResource(R.string.help_support))
    val code = t.lastErrorCode
    if (code.isEmpty()) BodyCopy(stringResource(R.string.help_no_error), true)
    else {
        Note(stringResource(R.string.help_last_error, code), stringResource(R.string.help_diagnostics))
        Link(stringResource(R.string.help_copy)) {
            (context.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as ClipboardManager)
                .setPrimaryClip(ClipData.newPlainText("Triptych", code))
            if (android.os.Build.VERSION.SDK_INT < 33)
                Toast.makeText(context, R.string.help_copied, Toast.LENGTH_SHORT).show()
        }
    }
    Heading(R.string.help_library)
    BodyCopy(stringResource(R.string.help_photos))
    Link(stringResource(R.string.help_access)) {
        runCatching {
            context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                "package:${context.packageName}".toUri()))
        }.onFailure { t.error = context.getString(R.string.help_settings_error) }
    }
    var enabled by remember { mutableStateOf(suggestionsEnabled(context)) }
    CheckRow(stringResource(R.string.help_suggest), enabled) {
        setSuggestionsEnabled(context, it)
        enabled = it
    }
    BodyCopy(stringResource(R.string.help_suggest_details), true)
    if (enabled) ReminderSummary(t, help = true)
    Heading(R.string.help_ai)
    BodyCopy(stringResource(R.string.help_review))
    BodyCopy(stringResource(R.string.help_billing))
    if (t.reviewState.receipt.isNotBlank())
        Note(stringResource(R.string.help_receipt), t.reviewState.receipt)
    Link(stringResource(R.string.help_usage)) { open("https://platform.openai.com/usage") }
    Link(stringResource(R.string.help_policy)) { open("https://developers.openai.com/api/docs/guides/your-data") }
    Heading(R.string.help_remember)
    BodyCopy(stringResource(R.string.help_key))
    BodyCopy(stringResource(R.string.help_local))
    Heading(R.string.help_sharing)
    BodyCopy(stringResource(R.string.help_copies))
    BodyCopy(stringResource(R.string.help_delete))
}

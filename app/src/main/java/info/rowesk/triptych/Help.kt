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
    Title(stringResource(R.string.help_heading), size = 36)
    Label(stringResource(R.string.help_build, version, "Offline"))
    BodyCopy("Choose up to $MAX_SOURCE photos. Compare up to $MAX_PHOTOS on the shortlist or include all eligible photos. Save up to $MAX_PICKS.")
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
    BodyCopy("After picking on this phone, drag Album size or tap the count. Choose a style or open Fine-tune to see more people, scenery or candid moments. Worth another look shows photos you missed. Pins stay in every version. Compare with Show original, then keep or discard your changes. Undo reverses the last edit.")
    if (BuildConfig.CLOUD_AVAILABLE) BodyCopy("Settings lets you add a session key for optional AI review. Only confirming a review sends previews and relative trip days to the chosen provider. Your account pays for each request.")
    Heading(R.string.help_remember)
    BodyCopy(stringResource(R.string.help_local))
    Heading(R.string.help_sharing)
    BodyCopy(stringResource(R.string.help_copies))
    BodyCopy(stringResource(R.string.help_delete))
}

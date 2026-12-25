package info.rowesk.triptych

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.provider.Settings
import android.widget.Toast
import androidx.compose.material3.HorizontalDivider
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
    Label(stringResource(R.string.help_build, version, when {
        !BuildConfig.CLOUD_AVAILABLE -> "Offline only"
        t.hasKey -> "Optional review with ${t.provider.company}"
        else -> "On-device selection"
    }))
    Heading(R.string.help_using)
    BodyCopy(stringResource(R.string.help_review))
    BodyCopy(stringResource(R.string.help_edit))
    BodyCopy(stringResource(R.string.help_limits, photoCount(MAX_SOURCE), photoCount(MAX_PHOTOS), MAX_PICKS))

    HorizontalDivider()
    Heading(R.string.help_privacy)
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
    ReminderSummary(t, help = true)
    if (BuildConfig.CLOUD_AVAILABLE) BodyCopy(stringResource(R.string.help_optional))
    BodyCopy(stringResource(R.string.help_local))
    BodyCopy(stringResource(R.string.help_copies))
    BodyCopy(stringResource(R.string.help_delete))

    HorizontalDivider()
    Heading(R.string.help_troubleshooting)
    val code = t.lastErrorCode
    if (code.isEmpty()) BodyCopy(stringResource(R.string.help_no_error), true)
    else {
        Note(stringResource(R.string.help_last_error, code), stringResource(R.string.help_diagnostics))
        Command(stringResource(R.string.help_copy)) {
            (context.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as ClipboardManager)
                .setPrimaryClip(ClipData.newPlainText("Triptych", code))
            if (android.os.Build.VERSION.SDK_INT < 33)
                Toast.makeText(context, R.string.help_copied, Toast.LENGTH_SHORT).show()
        }
    }
    BodyCopy(stringResource(R.string.help_support), true)
    Link(stringResource(R.string.help_issues)) {
        val issues = "https://github.com/rowesk/triptych-android/issues"
        runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, issues.toUri())) }
            .onFailure { t.error = context.getString(R.string.help_issues_error, issues) }
    }
}

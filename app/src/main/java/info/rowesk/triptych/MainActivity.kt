package info.rowesk.triptych

import android.os.Bundle
import android.view.WindowManager
import androidx.activity.*
import androidx.activity.compose.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.*

class MainActivity : ComponentActivity() {
    val trip by viewModels<Trip>()
    private var revision by mutableIntStateOf(0)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (android.os.Build.VERSION.SDK_INT >= 33) setRecentsScreenshotEnabled(false)
        setContent {
            Theme {
                if (trip.page == Step.KEY) DisposableEffect(window) {
                    window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
                    onDispose { window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE) }
                }
                Triptych(trip, photoLibrary(trip, revision))
            }
        }
    }

    override fun onResume() {
        super.onResume()
        revision++
        trip.onResume()
    }
}

@Composable private fun Triptych(t: Trip, library: PhotoLibrary) {
    val page = t.page
    val working = t.progress.isNotEmpty()
    BackHandler(page != Step.WELCOME || working) { t.back() }
    ScanWarning(t)
    val wide = page == Step.RESULTS || page == Step.PHOTO || page == Step.APPROVE
    Column(Modifier.fillMaxSize().background(Paper).safeDrawingPadding().imePadding(),
        horizontalAlignment = Alignment.CenterHorizontally) {
        Column(Modifier.widthIn(max = if (wide) 1080.dp else 620.dp).fillMaxSize()) {
            if (page != Step.WELCOME && !working) {
                val home = (page == Step.RESULTS && !t.editor.browsing && t.editor.refinement?.editing != true) || page == Step.SAVED
                Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp).heightIn(min = 48.dp),
                    horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Link(stringResource(if (home) R.string.find_home else R.string.find_back)) { t.back() }
                    if (LocalDensity.current.fontScale < 1.4f) Wordmark()
                }
            }
            if (t.error.isNotEmpty()) {
                Row(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.errorContainer)
                    .padding(horizontal = 16.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(t.error, Modifier.weight(1f).heightIn(max = 120.dp).verticalScroll(rememberScrollState())
                        .semantics { liveRegion = LiveRegionMode.Polite },
                        color = MaterialTheme.colorScheme.onErrorContainer, fontSize = 14.sp, lineHeight = 19.sp)
                    Link(stringResource(android.R.string.ok)) { t.error = "" }
                }
            }
            key(page) {
                when {
                    working -> Busy(t)
                    page == Step.APPROVE && t.editor.manual -> ManualPicker(t)
                    page == Step.APPROVE -> Approval(t, library.pick)
                    page == Step.RESULTS -> Results(t)
                    page == Step.PHOTO -> Compare(t)
                    page == Step.WELCOME -> Home(t, library)
                    page == Step.PLACE -> Places(t, library)
                    else -> Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())
                        .padding(start = 22.dp, end = 22.dp, top = 12.dp, bottom = 32.dp),
                        verticalArrangement = Arrangement.spacedBy(16.dp)) {
                        when (page) {
                            Step.KEY -> Key(t)
                            Step.SOURCE -> Source(t, library)
                            Step.DATES -> Dates(t, library)
                            Step.NAME -> Name(t)
                            Step.SAVED -> Saved(t)
                            Step.HELP -> Help(t)
                            else -> Unit
                        }
                    }
                }
            }
        }
    }
}

@Composable private fun Busy(t: Trip) {
    val reviewing = t.reviewState.running
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp, Alignment.CenterVertically)) {
        if (reviewing) Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            t.selected.take(3).forEach {
                Picture(it.photo, Modifier.weight(1f).aspectRatio(.84f).clip(Soft))
            }
        }
        CircularProgressIndicator(color = Blue)
        Box(Modifier.semantics { liveRegion = LiveRegionMode.Polite }) {
            Title(t.progress, "", 34)
        }
        when {
            t.reviewState.stopping && reviewing -> BodyCopy(stringResource(R.string.find_stopping_review))
            t.saving.stopping && t.saving.running -> BodyCopy(stringResource(R.string.find_stopping_save))
            else -> {
                if (reviewing) BodyCopy(stringResource(R.string.find_reviewing, t.provider.title))
                else if (!t.canCancel) BodyCopy(stringResource(R.string.find_working))
                if (t.canCancel) Link(stringResource(when {
                    reviewing -> R.string.find_stop_batch
                    t.saving.running -> R.string.find_stop_save
                    else -> android.R.string.cancel
                })) { t.back() }
            }
        }
    }
}

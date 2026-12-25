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
    if (t.viewingAlbum) AlbumPreview(t)
    val savedScroll = key(t.saving.id) { rememberScrollState() }
    val wide = page == Step.RESULTS || page == Step.PHOTO || page == Step.APPROVE
    Column(Modifier.fillMaxSize().background(Paper).safeDrawingPadding().imePadding(),
        horizontalAlignment = Alignment.CenterHorizontally) {
        Column(Modifier.widthIn(max = if (wide) 1080.dp else 620.dp).fillMaxSize()) {
            if (page != Step.WELCOME && !working) {
                val home = (page == Step.RESULTS && !t.editor.browsing && t.editor.refinement?.editing != true) || page == Step.SAVED || page == Step.LIBRARY
                Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp).heightIn(min = 48.dp),
                    horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Link(stringResource(if (home) R.string.find_home else R.string.find_back)) { t.back() }
                    if (home && page == Step.RESULTS && useNavigationForUndo() && t.editor.change.isNotEmpty()) {
                        Box(Modifier.weight(1f).padding(start = 12.dp)) {
                            EditFeedback(t, true) { t.editor.revealActive = true }
                        }
                    } else if (LocalDensity.current.fontScale < 1.4f) Wordmark()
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
                    page == Step.LIBRARY -> Library(t)
                    page == Step.PLACE -> Places(t, library)
                    else -> Column(Modifier.fillMaxWidth().verticalScroll(if (page == Step.SAVED) savedScroll else rememberScrollState())
                        .padding(start = 22.dp, end = 22.dp, top = 12.dp, bottom = 32.dp),
                        verticalArrangement = Arrangement.spacedBy(16.dp)) {
                        when (page) {
                            Step.KEY -> Key(t)
                            Step.SOURCE -> Source(t, library)
                            Step.DATES -> Dates(t, library)
                            Step.NAME, Step.GALLERY, Step.ALBUM -> Name(t)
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

internal data class ProgressStage(val action: String, val current: Int, val total: Int)

@Composable private fun Busy(t: Trip) {
    val reviewing = t.reviewState.running
    val stage = t.stage
    val scanning = t.page == Step.DATES || t.page == Step.PLACE || t.page == Step.SOURCE
    val stopping = (reviewing && t.reviewState.stopping) || (t.saving.running && t.saving.stopping)
    Column(Modifier.fillMaxSize().padding(horizontal = 24.dp)) {
        Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(vertical = 18.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically)) {
            if (reviewing) Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                t.selected.take(3).forEach {
                    Picture(it.photo, Modifier.weight(1f).aspectRatio(.84f).clip(Soft))
                }
            }
            if (scanning && t.page != Step.SOURCE && !t.fromPicker) Label(dateRange(t.from, t.through))
            Title(when {
                reviewing -> "Reviewing photos"
                t.saving.running -> "Saving your album"
                scanning || t.page == Step.APPROVE -> "Finding highlights"
                else -> "Your album"
            }, size = 34)
            val action = when (stage?.action) {
                "Checking" -> "Checking photos"
                "Preparing previews" -> "Preparing shortlist previews"
                else -> stage?.action ?: t.progress
            }
            Text(action, Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                fontFamily = Body, fontSize = 18.sp, lineHeight = 24.sp)
            if (stage != null && stage.total > 0) {
                LinearProgressIndicator(progress = { stage.current.toFloat() / stage.total },
                    modifier = Modifier.fillMaxWidth(), color = Blue, trackColor = Stone, drawStopIndicator = {})
                Text("${stage.current} of ${stage.total}", fontFamily = Body, fontWeight = Bold)
            } else if (!reducedMotion()) {
                LinearProgressIndicator(Modifier.fillMaxWidth(), color = Blue, trackColor = Stone)
            }
            when {
                reviewing && stopping -> BodyCopy(stringResource(R.string.find_stopping_review))
                stopping -> BodyCopy(stringResource(R.string.find_stopping_save))
                reviewing -> BodyCopy(stringResource(R.string.find_reviewing, t.provider.title))
                scanning && t.canCancel -> {
                    if (stage?.action == "Preparing previews" || (stage?.total ?: 0) > MAX_PHOTOS)
                        BodyCopy("Triptych prepares up to $MAX_PHOTOS previews for you to review. It keeps the other photos available for editing.")
                    BodyCopy("Cancelling leaves your previous album and original photos untouched.", true)
                }
                !t.canCancel -> BodyCopy(stringResource(R.string.find_working))
            }
        }
        if (t.canCancel && !stopping) Box(Modifier.padding(vertical = 12.dp)) {
            Action(stringResource(when {
                reviewing -> R.string.find_stop_batch
                t.saving.running -> R.string.find_stop_save
                else -> android.R.string.cancel
            }), secondary = true) { t.back() }
        }
    }
}

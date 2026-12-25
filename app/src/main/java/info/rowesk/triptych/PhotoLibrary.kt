package info.rowesk.triptych

import android.Manifest.permission.*
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.ext.SdkExtensions
import android.provider.MediaStore
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts.*
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.res.stringResource
import androidx.core.content.edit
import androidx.core.net.toUri

internal enum class PhotoScope { NONE, SELECTED, FULL }

internal class PhotoLibrary(
    val scope: PhotoScope,
    val revision: Int,
    val blocked: Boolean,
    val locationBlocked: Boolean,
    val denied: Boolean,
    val locationDenied: Boolean,
    val locationAllowed: Boolean,
    val canSuggest: Boolean,
    val pick: () -> Unit,
    val access: () -> Unit,
    val search: () -> Unit,
    val settings: () -> Unit
)

private fun Context.granted(permission: String) = checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED

internal fun Context.photoScope(): PhotoScope = when {
    Build.VERSION.SDK_INT >= 33 && granted(READ_MEDIA_IMAGES) -> PhotoScope.FULL
    Build.VERSION.SDK_INT >= 34 && granted(READ_MEDIA_VISUAL_USER_SELECTED) -> PhotoScope.SELECTED
    Build.VERSION.SDK_INT < 33 && granted(READ_EXTERNAL_STORAGE) -> PhotoScope.FULL
    else -> PhotoScope.NONE
}

internal fun pickerLimit(): Int? = when {
    Build.VERSION.SDK_INT >= 33 -> MediaStore.getPickImagesMaxLimit()
    Build.VERSION.SDK_INT >= 30 && SdkExtensions.getExtensionVersion(Build.VERSION_CODES.R) >= 2 ->
        MediaStore.getPickImagesMaxLimit()
    else -> null
}

@Composable internal fun MainActivity.photoLibrary(t: Trip, resume: Int): PhotoLibrary {
    val prefs = remember { getSharedPreferences("photo-access", Context.MODE_PRIVATE) }
    val photos = remember {
        when {
            Build.VERSION.SDK_INT >= 34 -> arrayOf(READ_MEDIA_IMAGES, READ_MEDIA_VISUAL_USER_SELECTED)
            Build.VERSION.SDK_INT >= 33 -> arrayOf(READ_MEDIA_IMAGES)
            else -> arrayOf(READ_EXTERNAL_STORAGE)
        }
    }
    var changes by remember { mutableIntStateOf(0) }
    val scope = remember(resume, changes) { photoScope() }
    val canSuggest = scope != PhotoScope.NONE
    var pendingPlaces by rememberSaveable { mutableStateOf(false) }
    val locationAllowed = remember(resume, changes) { granted(ACCESS_MEDIA_LOCATION) }
    LaunchedEffect(resume, t.page, t.usePlace) {
        if (pendingPlaces) {
            pendingPlaces = false
            if (t.usePlace && t.page == Step.DATES && locationAllowed && scope != PhotoScope.NONE) t.find()
        }
    }
    fun blocked(permission: String) = prefs.getBoolean(permission, false) &&
        !granted(permission) && !shouldShowRequestPermissionRationale(permission)
    val settings = {
        runCatching {
            startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, "package:$packageName".toUri()))
        }.onFailure { t.error = getString(R.string.find_settings_error) }
        Unit
    }
    val picker = rememberLauncherForActivityResult(PickMultipleVisualMedia()) { uris ->
        if (uris.isNotEmpty()) t.pick(uris)
    }
    val request = rememberLauncherForActivityResult(RequestMultiplePermissions()) {
        val current = photoScope()
        prefs.edit { putBoolean(photos.first(), current == PhotoScope.NONE) }
        changes++
        if (current != PhotoScope.NONE && t.page == Step.SOURCE) t.go(Step.DATES)
    }
    val location = rememberLauncherForActivityResult(RequestMultiplePermissions()) {
        val allowed = granted(ACCESS_MEDIA_LOCATION)
        prefs.edit { putBoolean(ACCESS_MEDIA_LOCATION, !allowed) }
        changes++
        if (allowed && t.usePlace && photoScope() != PhotoScope.NONE && t.page == Step.DATES) t.find()
    }
    val denied = scope == PhotoScope.NONE && prefs.contains(photos.first())
    val blockedPhotos = remember(resume, changes) { denied && blocked(photos.first()) }
    val locationDenied = remember(resume, changes) { blocked(ACCESS_MEDIA_LOCATION) }
    return PhotoLibrary(
        scope, resume + changes, blockedPhotos, locationDenied, denied,
        !locationAllowed && prefs.getBoolean(ACCESS_MEDIA_LOCATION, false), locationAllowed, canSuggest,
        pick = {
            runCatching { picker.launch(PickVisualMediaRequest(PickVisualMedia.ImageOnly)) }
                .onFailure { t.error = getString(R.string.find_picker_error) }
        },
        access = {
            when {
                blockedPhotos -> settings()
                scope == PhotoScope.FULL -> t.go(Step.DATES)
                else -> request.launch(photos)
            }
        },
        search = {
            when {
                photoScope() == PhotoScope.NONE -> changes++
                !t.usePlace || granted(ACCESS_MEDIA_LOCATION) -> t.find()
                locationDenied -> {
                    pendingPlaces = true
                    settings()
                }
                else -> location.launch(if (Build.VERSION.SDK_INT >= 34 && scope == PhotoScope.SELECTED)
                    photos + ACCESS_MEDIA_LOCATION else arrayOf(ACCESS_MEDIA_LOCATION))
            }
        },
        settings = settings
    )
}

@Composable internal fun AccessNotice(library: PhotoLibrary) {
    when (library.scope) {
        PhotoScope.FULL -> Unit
        PhotoScope.SELECTED -> {
            Note(stringResource(R.string.find_selected), stringResource(R.string.find_selected_detail))
            Link(stringResource(R.string.find_change), library.access)
        }
        PhotoScope.NONE -> {
            BodyCopy(stringResource(R.string.find_denied))
            Action(stringResource(if (library.blocked) R.string.find_settings else R.string.find_grant),
                secondary = true, onClick = library.access)
        }
    }
}

@Composable internal fun Source(t: Trip, library: PhotoLibrary) {
    Label(stringResource(R.string.find_source))
    Title(stringResource(R.string.find_your), stringResource(R.string.find_trip), 40)
    val count = t.imports.sources.size
    val limit = remember { pickerLimit() }
    @Composable fun Direct() {
        Action(stringResource(if (count > 0) R.string.find_add else R.string.find_choose),
            secondary = !library.denied, onClick = library.pick)
        BodyCopy(if (limit == null) stringResource(R.string.find_picker_generic)
            else stringResource(R.string.find_picker_detail, photoCount(limit)), true)
    }
    if (library.denied) Direct()
    Action(stringResource(when {
        library.blocked -> R.string.find_settings
        library.denied -> R.string.find_grant
        else -> R.string.find_search
    }), secondary = library.denied) {
        if (library.scope != PhotoScope.NONE) t.go(Step.DATES) else library.access()
    }
    when {
        library.scope == PhotoScope.SELECTED -> AccessNotice(library)
        library.denied -> BodyCopy(stringResource(R.string.find_denied), true)
        library.scope == PhotoScope.FULL -> BodyCopy(stringResource(R.string.find_full), true)
        else -> BodyCopy(stringResource(R.string.find_search_detail), true)
    }
    if (!library.denied) Direct()
    if (count > 0 && t.previews.isNotEmpty()) {
        Link(stringResource(R.string.find_resume, photoCount(count))) { t.go(Step.APPROVE) }
    }
    Note(stringResource(R.string.find_local), stringResource(R.string.find_local_detail))
    Link(stringResource(R.string.find_help)) { t.go(Step.HELP) }
}

@Composable internal fun ScanWarning(t: Trip) {
    val count = t.imports.pendingCount
    if (count <= 0) return
    AlertDialog(
        onDismissRequest = { t.cancelScan() },
        title = { Text(stringResource(R.string.find_many, photoCount(count))) },
        text = { Text(stringResource(R.string.find_many_detail)) },
        confirmButton = { Link(stringResource(R.string.find_scan)) { t.continueScan() } },
        dismissButton = { Link(stringResource(
            if (t.page == Step.DATES) R.string.find_narrow_dates else R.string.find_fewer
        )) { t.cancelScan() } }
    )
}

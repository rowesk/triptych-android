package info.rowesk.triptych

import android.content.ContentResolver
import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.StatFs
import android.os.storage.StorageManager
import android.provider.MediaStore
import android.provider.MediaStore.Images.Media
import android.provider.OpenableColumns
import android.webkit.MimeTypeMap
import androidx.core.net.toUri
import java.io.File
import java.io.IOException
import java.security.DigestInputStream
import java.security.MessageDigest
import java.util.Base64

private val destination get() = Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
internal const val ALBUM_ROOT = "Pictures/Triptych/"

internal fun availableName(base: String, existing: Collection<String>): String {
    require(base == base.trim() && albumProblem(base) == null)
    val used = existing.toSortedSet(String.CASE_INSENSITIVE_ORDER)
    for (suffix in 1..1000) {
        val name = if (suffix == 1) base else "$base ($suffix)"
        if (name !in used) return name
    }
    throw ReviewError("Choose another album name. This one already has too many versions.")
}

@Suppress("DEPRECATION")
fun ContentResolver.freeName(base: String): String {
    // The media index omits empty directories. Android can also hide another app's folders.
    val pictures = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES)
    val used = File(pictures, "Triptych").list()?.toMutableSet() ?: mutableSetOf()
    val path = Media.RELATIVE_PATH
    query(destination, arrayOf(path), "$path LIKE ?", arrayOf("$ALBUM_ROOT%"), null)?.use { rows ->
        while (rows.moveToNext()) {
            val relative = rows.getString(0) ?: continue
            used.add(relative.drop(ALBUM_ROOT.length).substringBefore('/'))
        }
    } ?: throw IOException()
    return availableName(base, used)
}

internal data class SpaceEstimate(val bytes: Long, val unknown: Int, val free: Long?) {
    val required get() = bytes + maxOf(bytes / 20, 1_048_576L)
    val insufficient get() = free != null && free < required
}

private fun Context.availableSpace(): Long? {
    val primary = getExternalFilesDir(null) ?: return null
    val storage = getSystemService(StorageManager::class.java)
    return runCatching { storage.getAllocatableBytes(storage.getUuidForPath(primary)) }
        .recoverCatching { StatFs(primary.path).availableBytes }.getOrNull()
}

internal fun Context.estimateSpace(photos: List<Photo>): SpaceEstimate {
    var bytes = 0L
    var unknown = 0
    for (photo in photos) {
        val size = runCatching {
            contentResolver.query(photo.uri.toUri(), arrayOf(OpenableColumns.SIZE), null, null, null)
                ?.use { if (it.moveToFirst()) it.getLong(0) else 0L }
        }.getOrNull()
        if (size == null || size !in 1..Long.MAX_VALUE / (MAX_PICKS + 1)) unknown++ else bytes += size
    }
    return SpaceEstimate(bytes, unknown, availableSpace())
}

internal data class Receipt(
    val uri: String,
    val fingerprint: String = "",
    val checksum: String = "",
    val published: Boolean = true
)

internal enum class FileStatus(val reason: String) {
    SAVED(""),
    STAGED("The copy is ready. Retry to finish saving it."),
    MOVED("The copy moved to a different folder."),
    CHANGED("The saved file changed. Check it before making another copy."),
    MISSING("Android can't open the copy. It may have been deleted or access may have changed.")
}

private fun ContentResolver.checksum(uri: Uri): String {
    val hash = MessageDigest.getInstance("SHA-256")
    openInputStream(uri)?.use { input ->
        val buffer = ByteArray(65536)
        var count = 0L
        while (true) {
            val n = input.read(buffer)
            if (n < 0) break
            hash.update(buffer, 0, n)
            count += n
        }
        if (count == 0L) throw IOException()
    } ?: throw IOException()
    return Base64.getEncoder().encodeToString(hash.digest())
}

internal data class FileCheck(val status: FileStatus, val receipt: Receipt, val name: String = "")

// Old drafts contain only URIs. Check their folder and decode each image before adopting a checksum.
internal fun ContentResolver.checkFile(receipt: Receipt, folder: String): FileCheck {
    val uri = receipt.uri.toUri()
    return try {
        val columns = arrayOf(Media.RELATIVE_PATH, Media.IS_PENDING, Media.DISPLAY_NAME)
        val projection = if (Build.VERSION.SDK_INT >= 30) columns + Media.IS_TRASHED else columns
        val (pending, name) = query(uri, projection, null, null, null)?.use {
            if (!it.moveToFirst() || (it.columnCount > 3 && it.getInt(3) != 0))
                return FileCheck(FileStatus.MISSING, receipt)
            if (it.getString(0) != "$ALBUM_ROOT$folder/") return FileCheck(FileStatus.MOVED, receipt)
            (it.getInt(1) != 0) to it.getString(2).orEmpty()
        } ?: return FileCheck(FileStatus.MISSING, receipt)
        if (pending && receipt.published) return FileCheck(FileStatus.MISSING, receipt)
        val hash = checksum(uri)
        if (receipt.checksum.isNotEmpty() && receipt.checksum != hash) return FileCheck(FileStatus.CHANGED, receipt)
        val fingerprint = receipt.fingerprint.ifEmpty { measure(Photo(receipt.uri, 0)).digest }
        FileCheck(if (pending) FileStatus.STAGED else FileStatus.SAVED,
            Receipt(receipt.uri, fingerprint, hash, !pending), name)
    } catch (_: Exception) {
        FileCheck(FileStatus.MISSING, receipt)
    }
}

private const val CHANGED_SOURCE = "The original changed since you chose it. Find the original or edit your picks."

// Never publish here. The caller must first commit the URI and hashes to the draft.
internal fun ContentResolver.stagePhoto(
    source: Photo, folder: String, position: Int, exportId: String,
    fingerprint: String?, previous: Receipt?
): Receipt {
    val uri = source.uri.toUri()
    val mime = getType(uri) ?: throw IOException()
    val ext = MimeTypeMap.getSingleton().getExtensionFromMimeType(mime)
        ?.takeIf { mime.startsWith("image/") }
        ?: throw ReviewError("This file type can't be copied. Choose another image.")
    val values = ContentValues().apply {
        put(Media.DISPLAY_NAME, "Triptych-${(position + 1).toString().padStart(2, '0')}-$exportId.$ext")
        put(Media.MIME_TYPE, mime)
        put(Media.RELATIVE_PATH, "$ALBUM_ROOT$folder/")
        put(Media.IS_PENDING, 1)
        if (source.time > 0) put(Media.DATE_TAKEN, source.time)
    }
    val dest = insert(destination, values) ?: throw IOException()
    try {
        val hash = MessageDigest.getInstance("SHA-256")
        val size = openInputStream(uri)?.use { input ->
            openOutputStream(dest, "w")?.use { output -> DigestInputStream(input, hash).copyTo(output) }
        } ?: throw IOException()
        val actual = openFileDescriptor(dest, "r")?.use { it.statSize }
        if (size <= 0 || actual != size) throw IOException()
        val digest = Base64.getEncoder().encodeToString(hash.digest())
        val staged = measure(Photo(dest.toString(), source.time)).digest
        if (fingerprint != null && staged != fingerprint ||
            previous != null && previous.checksum.isNotEmpty() && digest != previous.checksum) {
            throw ReviewError(CHANGED_SOURCE)
        }
        return Receipt(dest.toString(), staged, digest, published = false)
    } catch (failure: Exception) {
        discardPending(dest)
        throw failure
    }
}

internal fun ContentResolver.discardPending(uri: Uri) {
    // Only called for a row inserted by this operation, before any attempt to publish it.
    runCatching { delete(uri, "${Media.IS_PENDING} = ?", arrayOf("1")) }
}

internal fun ContentResolver.publish(receipt: Receipt, folder: String) {
    require(!receipt.published)
    val uri = receipt.uri.toUri()
    val values = ContentValues().apply { put(Media.IS_PENDING, 0) }
    val where = "${Media.IS_PENDING} = ? AND ${Media.RELATIVE_PATH} = ?"
    if (update(uri, values, where, arrayOf("1", "$ALBUM_ROOT$folder/")) != 1) throw IOException()
}

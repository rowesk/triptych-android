package info.rowesk.triptych

import android.app.Application
import android.graphics.BitmapFactory
import org.json.JSONObject
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File
import java.io.IOException
import java.security.MessageDigest

private fun ByteArray.fingerprint(): String {
    val hex = "0123456789abcdef"
    val hash = MessageDigest.getInstance("SHA-256").digest(this)
    return buildString(64) {
        for (b in hash) {
            append(hex[(b.toInt() ushr 4) and 15])
            append(hex[b.toInt() and 15])
        }
    }
}

private val Trip.previewDirectory: File
    get() = getApplication<Application>().noBackupFilesDir.resolve("previews")

// The review grid and upload read the same immutable bytes. A list of 5,000 entries
// holds dimensions and file references, never all of the JPEGs in memory.
class Preview private constructor(
    val photo: Photo, val width: Int, val height: Int, val size: Int, val digest: String,
    private val file: File?, private val bytes: ByteArray?
) {
    constructor(photo: Photo, jpeg: ByteArray, width: Int = 512, height: Int = 512) :
        this(photo, width, height, jpeg.size, jpeg.fingerprint(), null, jpeg.copyOf())

    val jpeg: ByteArray get() {
        if (file != null && file.length() != size.toLong()) throw IOException("Missing preview")
        val data = bytes?.copyOf() ?: checkNotNull(file).readBytes()
        if (data.size != size || data.fingerprint() != digest) throw IOException("Changed preview")
        return data
    }

    fun record(): JSONObject = JSONObject().put("uri", photo.uri).put("time", photo.time).put("private", photo.privateHint)
        .put("dateSource", photo.dateSource.name).put("width", width).put("height", height).put("size", size).put("digest", digest)

    companion object {
        internal fun freeze(photo: Photo, data: ByteArray, directory: File): Preview {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(data, 0, data.size, bounds)
            if (bounds.outWidth !in 1..512 || bounds.outHeight !in 1..512) throw IOException()
            val digest = data.fingerprint()
            val file = directory.resolve(digest)
            if (!directory.isDirectory && !directory.mkdirs()) throw IOException()
            val temp = File.createTempFile("preview", ".tmp", directory)
            try {
                temp.writeBytes(data)
                if (!temp.renameTo(file)) throw IOException()
            } finally {
                temp.delete()
            }
            return Preview(photo, bounds.outWidth, bounds.outHeight, data.size, digest, file, null)
        }

        internal fun restore(record: JSONObject, directory: File): Preview {
            val digest = record.getString("digest")
            require(digest.matches(Regex("[a-f0-9]{64}")))
            val photo = Photo(record.getString("uri"), record.getLong("time"), record.optBoolean("private"))
                .withDateSource(record.optString("dateSource"))
            val w = record.getInt("width")
            val h = record.getInt("height")
            val size = record.getInt("size")
            require(photo.uri.startsWith("content://") && w in 1..512 && h in 1..512 && size in 1..2_000_000)
            return Preview(photo, w, h, size, digest, directory.resolve(digest), null)
        }
    }
}

internal fun Trip.freeze(photo: Photo, data: ByteArray) = Preview.freeze(photo, data, previewDirectory)

fun Trip.restorePreview(record: JSONObject): Preview = Preview.restore(record, previewDirectory)

private val staging = Mutex()

// Never reclaim a file while a new selection is being assembled. Cancellation
// can discard its own new files, but the previous manifest may still need others.
internal suspend fun Trip.stagePreviews(block: suspend () -> Unit) = staging.withLock {
    val existing = withContext(Dispatchers.IO) {
        if (!previewDirectory.exists()) emptySet() else previewDirectory.list()?.toSet() ?: throw IOException()
    }
    try {
        block()
    } catch (failure: Exception) {
        withContext(NonCancellable + Dispatchers.IO) {
            previewDirectory.listFiles()?.forEach { if (it.name !in existing) it.delete() }
        }
        throw failure
    }
}

internal suspend fun Trip.reclaimPreviews(keep: List<Preview>) = staging.withLock {
    if (previews === keep) clearPreviews(keep)
}

internal fun Trip.clearPreviews(keep: List<Preview>) {
    val active = keep.mapTo(hashSetOf()) { it.digest }
    previewDirectory.listFiles()?.forEach { if (it.name !in active) it.delete() }
}

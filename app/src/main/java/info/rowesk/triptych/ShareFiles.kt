package info.rowesk.triptych

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.webkit.MimeTypeMap
import androidx.core.content.FileProvider
import androidx.core.net.toUri
import androidx.core.text.htmlEncode
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.util.Base64
import java.util.concurrent.CancellationException

enum class ShareFormat { JPEG, ORIGINAL, GALLERY }

internal data class PreparedShare(
    val format: ShareFormat,
    val sources: Map<Int, String>,
    val files: List<File>,
    val mime: String,
    val size: Long = files.sumOf { it.length() }
) {
    fun discard() {
        if (format == ShareFormat.GALLERY) files.single().delete()
        else files.first().parentFile?.deleteRecursively()
    }
}

private val Context.shareDir get() = File(cacheDir, "shared")

// A chooser returning tells us nothing about when the receiving app finishes reading.
internal fun Context.pruneShares(now: Long = System.currentTimeMillis()) {
    shareDir.listFiles()?.forEach { file ->
        if (file.name.startsWith("Triptych-") && file.lastModified() < now - 86_400_000L) {
            file.deleteRecursively()
        }
    }
}

private inline fun <T> forPhoto(position: Int, block: () -> T): T {
    try {
        return block()
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        throw ReviewError("Could not prepare photo ${position + 1}. Check the saved copy and free space, or leave it out.")
    }
}

fun Context.sharePage(title: String, photos: List<Photo>): File =
    writeGallery(title, photos.mapIndexed { i, p -> i to p.uri }.toMap()) {}

private fun Context.writeGallery(title: String, sources: Map<Int, String>,
    coverIndex: Int? = null, coverFocus: Float? = null, check: () -> Unit): File {
    require(sources.isNotEmpty())
    val template = assets.open("gallery.html").bufferedReader().use { it.readText() }
    val quantity = resources.getQuantityString(R.plurals.share_photo_count, sources.size, sources.size)
    val head = template.substringBefore("<!--frames-->")
        .replace("{{quantity}}", quantity.htmlEncode()).replace("{{title}}", title.htmlEncode())
    val file = File.createTempFile("Triptych-", ".html", shareDir.apply { mkdirs() })
    try {
        file.bufferedWriter().use { out ->
            out.write(head.substringBefore("<!--cover-->"))
            coverIndex?.let { sources[it] }?.let { source ->
                check()
                forPhoto(coverIndex) {
                    val position = ((coverFocus ?: .5f).coerceIn(0f, 1f) * 100).toInt()
                    val fit = if (coverFocus == null) "contain" else "cover"
                    val jpeg = contentResolver.jpeg(Photo(source, 0), 400, 88)
                    out.write("""<img class="print" alt="" style="object-fit:$fit;object-position:$position% $position%" src="data:image/jpeg;base64,""")
                    out.write(Base64.getEncoder().encodeToString(jpeg))
                    out.write("""">""")
                }
            }
            out.write(head.substringAfter("<!--cover-->", ""))
            sources.entries.forEachIndexed { index, (position, uri) ->
                check()
                forPhoto(position) {
                    val jpeg = contentResolver.jpeg(Photo(uri, 0), 1600, 87)
                    val label = "photo ${index + 1} of ${sources.size}"
                    val number = (index + 1).toString().padStart(2, '0')
                    out.write("""<figure><img loading="lazy" alt="$label" src="data:image/jpeg;base64,""")
                    out.write(Base64.getEncoder().encodeToString(jpeg))
                    out.write(""""><span aria-hidden="true">$number</span></figure>""")
                }
            }
            out.write(template.substringAfter("<!--frames-->"))
        }
        return file
    } catch (failure: Throwable) {
        file.delete()
        throw failure
    }
}

internal fun Context.prepareShare(
    format: ShareFormat,
    title: String,
    sources: Map<Int, String>,
    coverIndex: Int? = null,
    coverFocus: Float? = null,
    check: () -> Unit = {}
): PreparedShare {
    require(sources.isNotEmpty())
    pruneShares()
    if (format == ShareFormat.GALLERY) {
        return PreparedShare(format, sources, listOf(writeGallery(title, sources, coverIndex, coverFocus, check)), "text/html")
    }
    // Even the original-file option gets neutral names and temporary, read-only grants.
    val dir = Files.createTempDirectory(shareDir.apply { mkdirs() }.toPath(), "Triptych-").toFile()
    try {
        val types = mutableSetOf<String>()
        val files = sources.entries.mapIndexed { index, (position, source) ->
            check()
            forPhoto(position) {
                val uri = source.toUri()
                val original = format == ShareFormat.ORIGINAL
                val mime = if (original) contentResolver.getType(uri)?.takeIf { it.startsWith("image/") }
                    ?: throw IOException() else "image/jpeg"
                val extension = MimeTypeMap.getSingleton().getExtensionFromMimeType(mime) ?: throw IOException()
                val file = File(dir, "Triptych-${(index + 1).toString().padStart(2, '0')}.$extension")
                if (original) {
                    contentResolver.openInputStream(uri)?.use { input ->
                        file.outputStream().use { output ->
                            val bytes = input.copyTo(output)
                            if (bytes == 0L || bytes != file.length()) throw IOException()
                        }
                    } ?: throw IOException()
                } else file.writeBytes(contentResolver.jpeg(Photo(source, 0), 2048, 90))
                types.add(mime)
                file
            }
        }
        return PreparedShare(format, sources, files, types.singleOrNull() ?: "image/*")
    } catch (failure: Throwable) {
        dir.deleteRecursively()
        throw failure
    }
}

internal fun Context.shareIntent(prepared: PreparedShare): Intent {
    val uris = prepared.files.mapTo(ArrayList<Uri>()) {
        FileProvider.getUriForFile(this, "$packageName.share", it)
    }
    val many = uris.size > 1
    return Intent(if (many) Intent.ACTION_SEND_MULTIPLE else Intent.ACTION_SEND).apply {
        type = prepared.mime
        if (many) putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
        else putExtra(Intent.EXTRA_STREAM, uris.single())
        clipData = ClipData.newUri(contentResolver, "Triptych", uris.first()).apply {
            uris.drop(1).forEach { addItem(ClipData.Item(it)) }
        }
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
}

package info.rowesk.triptych

import android.content.ContentResolver
import android.content.ContentUris
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Bundle
import android.os.CancellationSignal
import androidx.core.net.toUri
import androidx.core.graphics.scale
import androidx.core.graphics.get
import android.provider.MediaStore
import androidx.exifinterface.media.ExifInterface
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.security.MessageDigest
import java.time.*
import java.util.Base64
import kotlin.math.*

private val images = MediaStore.Images.Media.EXTERNAL_CONTENT_URI
private const val id = MediaStore.Images.Media._ID
private const val taken = MediaStore.Images.Media.DATE_TAKEN
private const val path = MediaStore.Images.Media.RELATIVE_PATH

private const val displayName = MediaStore.Images.Media.DISPLAY_NAME
private const val PAGE = 256
private val privateName = Regex(
    "screenshot|screen[-_ ]?(shot|capture)|passport|receipt|invoice|statement|ticket|boarding|prescription|medical|(?:^|[^a-z])scan(?:ned)?(?:[^a-z]|$)",
    RegexOption.IGNORE_CASE
)

// Read bounded pages in a stable order. A missing or deleted row between pages
// cannot shift the next page back over an already visited row.
internal fun ContentResolver.visitTrip(
    from: LocalDate, through: LocalDate, signal: CancellationSignal? = null, onPage: (List<Photo>) -> Unit
) {
    require(!from.isAfter(through))
    val first = from.start()
    val end = through.plusDays(1).start()
    var after = first
    var lastId = -1L
    while (true) {
        val options = Bundle().apply {
            putString(ContentResolver.QUERY_ARG_SQL_SELECTION,
                "($taken > ? OR ($taken = ? AND $id > ?)) AND $taken < ? AND ($path IS NULL OR $path NOT LIKE ?)")
            putStringArray(ContentResolver.QUERY_ARG_SQL_SELECTION_ARGS,
                arrayOf(after.toString(), after.toString(), lastId.toString(), end.toString(), "Pictures/Triptych/%"))
            putString(ContentResolver.QUERY_ARG_SQL_SORT_ORDER, "$taken ASC, $id ASC")
            putInt(ContentResolver.QUERY_ARG_LIMIT, PAGE)
        }
        val page = ArrayList<Photo>(PAGE)
        query(images, arrayOf(id, taken, displayName), options, signal)?.use { cursor ->
            while (page.size < PAGE && cursor.moveToNext()) {
                val row = cursor.getLong(0)
                val time = cursor.getLong(1)
                if (time < after || (time == after && row <= lastId)) throw IOException()
                after = time
                lastId = row
                page.add(Photo(ContentUris.withAppendedId(images, row).toString(), time,
                    privateName.containsMatchIn(cursor.getString(2).orEmpty()), DateSource.CAPTURE))
            }
        } ?: throw IOException()
        if (page.isNotEmpty()) onPage(page)
        if (page.size < PAGE) return
    }
}

internal fun ContentResolver.earliestDate(signal: CancellationSignal? = null): LocalDate? {
    val options = Bundle().apply {
        putString(ContentResolver.QUERY_ARG_SQL_SELECTION, "$taken IS NOT NULL AND ($path IS NULL OR $path NOT LIKE ?)")
        putStringArray(ContentResolver.QUERY_ARG_SQL_SELECTION_ARGS, arrayOf("Pictures/Triptych/%"))
        putString(ContentResolver.QUERY_ARG_SQL_SORT_ORDER, "$taken ASC")
        putInt(ContentResolver.QUERY_ARG_LIMIT, 1)
    }
    return query(images, arrayOf(taken), options, signal)?.use {
        if (it.moveToFirst()) it.getLong(0).localDate() else null
    }
}

fun ContentResolver.trip(from: LocalDate, through: LocalDate): List<Photo> = buildList {
    visitTrip(from, through) { addAll(it) }
}

fun ContentResolver.picked(uri: Uri): Photo {
    var hint = false
    val time = runCatching {
        query(uri, arrayOf(taken, displayName), null, null, null)?.use {
            if (!it.moveToFirst()) return@use null
            hint = privateName.containsMatchIn(it.getString(1).orEmpty())
            if (it.isNull(0)) null else it.getLong(0)
        }
    }.getOrNull()
    // A picker or an older media index can omit a date that exists in the file.
    val capture = time ?: runCatching {
        openInputStream(uri)?.use { input ->
            val exif = ExifInterface(input)
            val date = exif.getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL) ?: return@use null
            parseCaptureTime(date, exif.getAttribute(ExifInterface.TAG_OFFSET_TIME_ORIGINAL))
        }
    }.getOrNull()
    return if (capture == null) Photo(uri.toString(), 0L, hint)
        else Photo(uri.toString(), capture, hint, DateSource.CAPTURE)
}

internal fun parseCaptureTime(date: String, offset: String?): Long {
    val zone = offset?.let { runCatching { ZoneOffset.of(it) }.getOrNull() } ?: ZoneId.systemDefault()
    val format = java.time.format.DateTimeFormatter.ofPattern("uuuu:MM:dd HH:mm:ss", java.util.Locale.ROOT)
        .withResolverStyle(java.time.format.ResolverStyle.STRICT)
    return LocalDateTime.parse(date, format).atZone(zone).toInstant().toEpochMilli()
}

fun ContentResolver.coordinates(photo: Photo): Geo? = runCatching { readLocation(photo) }.getOrNull()

internal fun ContentResolver.readLocation(photo: Photo): Geo? {
    val uri = MediaStore.setRequireOriginal(photo.uri.toUri())
    return (openInputStream(uri) ?: throw IOException()).use { input ->
        ExifInterface(input).latLong?.let { Geo(it[0],it[1]) }
    }
}

fun ContentResolver.bitmap(photo: Photo, edge: Int, dimensions: ((Long) -> Unit)? = null): Bitmap {
    val source = ImageDecoder.createSource(this, photo.uri.toUri())
    return ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
        val size = info.size
        dimensions?.invoke(size.width.toLong() * size.height)
        val scale = edge.toDouble() / max(size.width, size.height)
        if (scale < 1) decoder.setTargetSize(max(1,(size.width * scale).roundToInt()),max(1,(size.height * scale).roundToInt()))
        decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        decoder.setTargetColorSpace(android.graphics.ColorSpace.get(android.graphics.ColorSpace.Named.SRGB))
    }
}

fun ContentResolver.jpeg(photo: Photo, edge: Int, quality: Int): ByteArray {
    val image = bitmap(photo,edge)
    try {
        val output = ByteArrayOutputStream()
        if (!image.compress(Bitmap.CompressFormat.JPEG,quality,output)) throw IOException()
        return output.toByteArray()
    } finally { image.recycle() }
}

fun ContentResolver.measure(photo: Photo): Candidate {
    var pixels = 0L
    val image = bitmap(photo,192) { pixels = it }
    try {
        val w = image.width
        val h = image.height
        if (min(w,h) < 1) throw IOException()
        val rgb = IntArray(w*h)
        image.getPixels(rgb,0,w,0,0,w,h)
        val light = IntArray(rgb.size) { i ->
            val c = rgb[i]
            (Color.red(c)*77 + Color.green(c)*150 + Color.blue(c)*29) shr 8
        }
        var contrast = 0L
        for (y in 1 until h-1) for (x in 1 until w-1) {
            val i = y*w+x
            contrast += abs(4*light[i] - light[i-1] - light[i+1] - light[i-w] - light[i+w])
        }
        val small = image.scale(9,8,true)
        var hash = 0L
        for (y in 0..7) for (x in 0..7) {
            hash = hash shl 1
            if (Color.green(small[x,y]) > Color.green(small[x+1,y])) hash++
        }
        if (small !== image) small.recycle()
        val digest = MessageDigest.getInstance("SHA-256")
        val bytes = java.nio.ByteBuffer.allocate(rgb.size*4+8).putInt(w).putInt(h)
        bytes.asIntBuffer().put(rgb)
        val fingerprint = Base64.getEncoder().encodeToString(digest.digest(bytes.array()))
        return Candidate(photo,hash,light.average().toInt(),contrast.toDouble()/light.size,fingerprint,pixels)
    } finally { image.recycle() }
}

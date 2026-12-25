package info.rowesk.triptych

import android.content.pm.PackageManager
import android.net.Uri
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.json.*
import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate

class OfflineBenchmarkTest {
    private val instrument = InstrumentationRegistry.getInstrumentation()
    private val context = instrument.targetContext
    private val resolver = context.contentResolver

    @Test fun bundledModelsAndAlbum() = runBlocking {
        assertEquals(if (BuildConfig.CLOUD_AVAILABLE) PackageManager.PERMISSION_GRANTED else PackageManager.PERMISSION_DENIED,
            context.checkSelfPermission("android.permission.INTERNET"))
        val extra = InstrumentationRegistry.getArguments().getString("italy") == "yes"
        val dir = context.cacheDir.resolve("benchmark")
        val days = if (extra) dir.resolve("days").readLines() else emptyList()
        val names = if (extra) (1..200).map { "$it.jpg" } else instrument.context.assets.list("trip")!!.sorted()
        val data = mutableMapOf<String,Signals>()
        val readings = mutableListOf<Candidate>()
        val report = JSONObject()
        val rows = JSONArray()
        var duration = 0L
        val start = System.nanoTime()
        OfflineVision(context).use { engine ->
            val stage = context.cacheDir.resolve("sample.webp")
            try {
                for ((index,name) in names.withIndex()) {
                    val file = if (extra) dir.resolve(name) else stage.also {
                        instrument.context.assets.open("trip/$name").use { input -> it.outputStream().use(input::copyTo) }
                    }
                    val day = if (extra) days[index].toLong() else index/17L
                    val time = LocalDate.of(2026,6,1).plusDays(day).atTime(9,0).plusMinutes(4L*index).atZone(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()
                    val original = Photo(Uri.fromFile(file).toString(),time)
                    val photo = Photo(name,time)
                    readings += resolver.measure(original).copy(photo=photo)
                    val preview = Preview(photo,resolver.jpeg(original,512,82))
                    val begin = System.nanoTime()
                    val signals = engine.read(preview)
                    duration += System.nanoTime()-begin
                    data[name] = signals
                    assertTrue(signals.similarity(signals) > .99)
                    rows.put(JSONObject().put("name",name).put("labels",JSONArray(signals.labels))
                        .put("subject",signals.subject).put("faces",signals.faces.size))
                }
            } finally { stage.delete() }
        }
        if (InstrumentationRegistry.getArguments().getString("diagnose") == "yes") {
            report.put("similarities",JSONArray(names.map { a ->
                JSONArray(names.map { b -> (1000 * data.getValue(a).similarity(data.getValue(b))).toInt() })
            }))
        }
        val old = onDeviceAlbum(readings,emptySet())
        val album = curatedAlbum(readings,emptySet(),20,data)
        val elapsed = (System.nanoTime()-start)/1_000_000
        fun dump(a: Album) = JSONArray(a.moments.map { m -> JSONArray(m.frames.map { it.photo.uri }) })
        report.put("old",dump(old)).put("album",dump(album)).put("rows",rows)
            .put("elapsedMs",elapsed).put("modelMs",duration/1_000_000)
        context.cacheDir.resolve("offline-${names.size}.json").writeText(report.toString())
        assertEquals(20,album.moments.size)
        val frames = album.moments.flatMap { it.frames }
        assertEquals(frames.size,frames.distinctBy { it.photo.uri }.size)
        assertTrue(data.values.count { it.labels.isNotEmpty() } > names.size/2)
        if (!extra) assertTrue(data.values.count { it.faces.isNotEmpty() } >= 4)
    }
}

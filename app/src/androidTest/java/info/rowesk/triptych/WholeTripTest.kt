package info.rowesk.triptych

import android.app.Application
import android.net.Uri
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate

class WholeTripTest {
    // Optional private fixture adds 200 Italy photographs to the 81 bundled takes.
    @Test fun entireTripAndCachedEdits() = runBlocking {
        val instrument = InstrumentationRegistry.getInstrumentation()
        val app = instrument.targetContext.applicationContext as Application
        val trip = Trip(app)
        val dir = app.cacheDir.resolve("benchmark")
        val sample = app.cacheDir.resolve("whole-trip").apply { mkdirs() }
        try {
            val italy = InstrumentationRegistry.getArguments().getString("italy") == "yes"
            val photos = instrument.context.assets.list("trip")!!.sorted().map { name ->
                sample.resolve(name).also { file ->
                    instrument.context.assets.open("trip/$name").use { input -> file.outputStream().use(input::copyTo) }
                }
            } + if (italy) (1..200).map { dir.resolve("$it.jpg") } else emptyList()
            val readings = photos.mapIndexed { i, file ->
                val date = LocalDate.of(2026,6,1).plusDays(i/25L)
                app.contentResolver.measure(Photo(Uri.fromFile(file).toString(),date.start()+i*240000L))
            }
            val selection = selectPhotos(readings)
            trip.imports.update(readings.map { it.photo },emptyList(),readings,selection,false)
            val approved = selection.keep.associate { c ->
                c.photo.uri to Preview(c.photo,app.contentResolver.jpeg(c.photo,512,82))
            }
            val pool = trip.imports.localCandidates(approved.keys,emptySet(),true)
            val scan = trip.analyse(pool,approved)
            assertEquals(pool.size,scan.features.size)
            val album = curatedAlbum(pool,emptySet(),20,scan.features)
            trip.verifyLocal(album,scan.versions)
            val start = System.nanoTime()
            val edits = AlbumStyle.entries.map {
                curatedAlbum(pool,emptySet(),20,scan.features,Direction(it))
            }
            val elapsed = (System.nanoTime()-start)/1_000_000
            edits.forEachIndexed { i, edit -> android.util.Log.i("TripEdit", "${AlbumStyle.entries[i]} same as ${AlbumStyle.entries[edits.indexOfFirst { it.pickIds() == edit.pickIds() }]}") }
            val outside = edits.flatMap { it.pickIds() }.toSet() - approved.keys
            android.util.Log.i("TripEdit","Analysed ${pool.size}, shortlist ${approved.size}, outside winners ${outside.size}, seven edits ${elapsed}ms, distinct ${edits.distinctBy { it.pickIds() }.size}")
            assertTrue(edits.distinctBy { it.pickIds() }.size >= 4)
            if (italy) {
                assertTrue(pool.size > MAX_PHOTOS)
                assertTrue(outside.isNotEmpty())
            }
        } finally { sample.deleteRecursively() }
    }
}

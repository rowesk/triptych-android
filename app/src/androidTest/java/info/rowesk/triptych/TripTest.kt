package info.rowesk.triptych

import android.content.ContentValues
import androidx.exifinterface.media.ExifInterface
import android.graphics.BitmapFactory
import android.net.Uri
import android.provider.MediaStore
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import org.json.*
import org.junit.*
import org.junit.Assert.*
import java.time.LocalDate
import java.util.Base64

class TripTest {
    @get:Rule val ui = createAndroidComposeRule<MainActivity>()
    private val instrument = InstrumentationRegistry.getInstrumentation()
    private val context = instrument.targetContext
    private val resolver = context.contentResolver
    private val trip get() = ui.activity.trip
    private val created = mutableListOf<Uri>()
    private val date = LocalDate.of(2026,6,12)
    private val names = instrument.context.assets.list("trip")!!.sorted()
    private val stamp = System.currentTimeMillis().toString()
    private fun seed(index:Int, jpeg:Boolean=false):Uri {
        val name=names[index]
        val values=ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME,if (jpeg) "Camera.jpg" else name)
            put(MediaStore.Images.Media.RELATIVE_PATH,"Pictures/Fixture-$stamp/")
            put(MediaStore.Images.Media.MIME_TYPE,if (jpeg) "image/jpeg" else "image/webp")
            put(MediaStore.Images.Media.DATE_TAKEN,date.start()+3600000+index*240000L)
            put(MediaStore.Images.Media.IS_PENDING,1)
        }
        val uri=resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI,values)!!
        created.add(uri)
        val staged=context.cacheDir.resolve(if(jpeg)"fixture.jpg" else "fixture.webp")
        instrument.context.assets.open("trip/$name").use { input -> staged.outputStream().use { output ->
            if(jpeg) BitmapFactory.decodeStream(input).compress(android.graphics.Bitmap.CompressFormat.JPEG,90,output)
            else input.copyTo(output)
        } }
        ExifInterface(staged).apply {
            val time=date.atTime(9,0).plusDays(index/17L).plusMinutes(4L*index)
            setAttribute(ExifInterface.TAG_DATETIME_ORIGINAL,time.format(java.time.format.DateTimeFormatter.ofPattern("yyyy:MM:dd HH:mm:ss")))
            setAttribute(ExifInterface.TAG_OFFSET_TIME_ORIGINAL,"+01:00")
            setAttribute(ExifInterface.TAG_DATETIME, getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL))
            if (index==0) setLatLong(40.63,14.48)
            saveAttributes()
        }
        resolver.openOutputStream(uri,"wt")!!.use { out -> staged.inputStream().use { it.copyTo(out) } }
        staged.delete()
        resolver.update(uri,ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING,0) },null,null)
        return uri
    }
    private fun onScreen(page:Step) {
        ui.waitUntil(45000) { trip.progress.isEmpty() && (trip.page==page || trip.error.isNotEmpty()) }
        ui.waitForIdle()
        assertEquals(trip.error,page,trip.page)
    }
    private fun click(s:String) { ui.onNodeWithText(s).performClick() }
    private fun capture(name:String) {
        if (InstrumentationRegistry.getArguments().getString("capture")!="yes") return
        ui.waitForIdle()
        Thread.sleep(450)
        val screen=instrument.uiAutomation.takeScreenshot()
        context.openFileOutput("$name.png",0).use { screen.compress(android.graphics.Bitmap.CompressFormat.PNG,100,it) }
        screen.recycle()
    }
    @After fun clean(){
        ui.runOnIdle {
            created.addAll(trip.savedPhotos.map { Uri.parse(it.uri) })
            trip.clearProject()
        }
        created.distinct().forEach { resolver.delete(it,null,null) }
    }

    @Test fun offlineAlbumWithoutCredentials() {
        val photos = names.indices.map(::seed)
        var requests = 0
        ui.runOnIdle {
            trip.transport = { _, _ -> requests++; error("Unexpected network request") }
            trip.pick(photos)
        }
        onScreen(Step.APPROVE)
        val removed = trip.selected.first().photo
        ui.runOnIdle { trip.exclude(removed) }
        click("Pick on this phone")
        onScreen(Step.RESULTS)
        assertFalse(trip.hasKey)
        assertEquals(20, trip.album.moments.size)
        assertFalse(trip.album.moments.flatMap { it.frames }.any { it.photo.uri == removed.uri })
        capture("offline")
        ui.runOnIdle { trip.name = "Offline $stamp"; trip.save() }
        onScreen(Step.SAVED)
        assertEquals(20, trip.saved)
        assertEquals(0, requests)
    }

    @Test fun tripFromSelectionToAlbum() {
        if (InstrumentationRegistry.getArguments().getString("replay") == "200") return replayRecordedTrip()
        assertEquals(81,names.size)
        val photos=names.indices.map(::seed)
        var requests=0
        capture("home")
        click("Find my holiday")
        onScreen(Step.SOURCE)
        capture("source")
        ui.runOnIdle {
            trip.transport = { _, _ -> requests++; error("Network access") }
            trip.pick(photos)
        }
        onScreen(Step.APPROVE)
        assertEquals(81,trip.selected.size)
        ui.onNodeWithContentDescription("Preview 1").performClick()
        assertEquals(80,trip.selected.size)
        ui.onNodeWithContentDescription("Preview 1").performClick()
        capture("approve")
        click("Pick on this phone")
        onScreen(Step.RESULTS)
        assertEquals(20,trip.album.moments.size)
        capture("results")
        click("By date")
        click("Story")
        val slot = trip.album.moments.indexOfFirst { it.frames.size > 1 }
        assertTrue(slot >= 0)
        ui.onNodeWithContentDescription("Open photo ${slot+1}").performScrollTo().performClick()
        ui.waitUntil(12000) { ui.onAllNodes(hasText("Keep this photo") and isEnabled()).fetchSemanticsNodes().isNotEmpty() }
        capture("compare")
        ui.onAllNodesWithText("Unavailable").assertCountEquals(0)
        ui.onNodeWithContentDescription("Preview option 2").performClick()
        assertEquals(0,trip.album.moments[slot].choice)
        ui.waitUntil(5000) { ui.onAllNodes(hasText("Use this photo") and isEnabled()).fetchSemanticsNodes().isNotEmpty() }
        click("Use this photo")
        assertEquals(1,trip.album.moments[slot].choice)
        assertEquals(0,requests)
        click("Save 20 photos")
        onScreen(Step.NAME)
        val folder = if (InstrumentationRegistry.getArguments().getString("capture") == "yes" &&
            resolver.freeName("Amalfi in June") == "Amalfi in June") "Amalfi in June" else "Amalfi $stamp"
        ui.onNode(hasSetTextAction()).performTextReplacement(folder)
        ui.onNode(hasSetTextAction()).performImeAction()
        ui.waitForIdle()
        ui.waitUntil(5000) { ui.onAllNodes(hasText("Create album") and isEnabled()).fetchSemanticsNodes().isNotEmpty() }
        capture("name")
        ui.onNodeWithText("Create album").performScrollTo().assertIsDisplayed().performClick()
        onScreen(Step.SAVED)
        assertEquals(trip.error,20,trip.saved)
        capture("saved")
        assertEquals("$folder (2)",resolver.freeName(folder))
        fun read(uri:Uri)=resolver.openInputStream(uri)!!.use { it.readBytes() }
        val copies=trip.savedPhotos
        copies.forEachIndexed { i,p ->
            val source=trip.album.moments[i].pick.photo
            assertArrayEquals(read(Uri.parse(source.uri)),read(Uri.parse(p.uri)))
        }
        val gallery=context.sharePage("Sea & sun",copies)
        val html=gallery.readText()
        assertEquals(20,"data:image/jpeg;base64,".toRegex().findAll(html).count())
        assertTrue(html.contains("Sea &amp; sun"))
        assertFalse(html.contains("content://"))
        if(InstrumentationRegistry.getArguments().getString("capture")=="yes")
            gallery.copyTo(context.filesDir.resolve("test-gallery.html"),overwrite=true)
        gallery.delete()
        ui.runOnIdle { trip.forget();trip.restore() }
        onScreen(Step.SAVED)
        assertEquals(20,trip.saved)
        assertFalse(trip.hasKey)
        assertEquals(1,trip.album.moments[slot].choice)
        assertEquals(0,requests)
    }

    @Test fun onlyMissingCopiesAreRetried() {
        val first=resolver.picked(seed(0,true))
        val second=resolver.picked(seed(1,true))
        val broken=Photo("content://media/external/images/media/999999999",0)
        fun group(p:Photo)=Moment(listOf(Frame(p,"Good light.")))
        ui.runOnIdle {
            trip.name="Retry $stamp"
            trip.album=Album(listOf(group(first),group(broken)))
            trip.go(Step.NAME)
            trip.save()
        }
        onScreen(Step.SAVED)
        assertEquals(1,trip.saved)
        assertTrue(trip.error.isNotBlank())
        val originalCopy=trip.savedPhotos.first()
        ui.runOnIdle {
            trip.go(Step.WELCOME)
            trip.restore()
        }
        onScreen(Step.SAVED)
        ui.runOnIdle {
            assertEquals(1,trip.saved)
            // Simulate access being restored for just the missing source.
            trip.album=Album(listOf(group(first),group(second)))
            trip.save()
        }
        onScreen(Step.SAVED)
        assertEquals(2,trip.saved)
        assertEquals(originalCopy,trip.savedPhotos.first())
        assertEquals(2,trip.savedPhotos.distinct().size)
    }

    @Test fun dateToolsAndPermissionRecovery() {
        val scope = context.photoScope()
        if (scope == PhotoScope.NONE) {
            ui.runOnIdle { trip.go(Step.PLACE) }
            ui.onNodeWithText("Back to trip dates").performScrollTo().performClick()
            onScreen(Step.DATES)
            ui.onNodeWithText("Choose from Gallery").performScrollTo().assertIsDisplayed()
            return
        }
        seed(1)
        ui.runOnIdle {
            trip.from = date
            trip.through = date.plusDays(3)
            trip.go(Step.DATES)
        }
        ui.waitUntil(10000) { trip.imports.stats != null }
        capture("dates")
        ui.onNodeWithText("Date shortcuts").performScrollTo().performClick()
        ui.onNodeWithText(context.getString(R.string.find_week)).performScrollTo().performClick()
        assertEquals(LocalDate.now().minusDays(6), trip.from)
        ui.onNodeWithText(context.getString(R.string.find_undo)).performScrollTo().performClick()
        assertEquals(date, trip.from)
        assertEquals(date.plusDays(3), trip.through)
    }

    @Test fun dateSearchAndRejectionNeverRetry() {
        val webp=seed(0)
        assertEquals(date,resolver.picked(webp).time.localDate())
        val photo=seed(0,true)
        val embedded=resolver.openInputStream(photo)!!.use { ExifInterface(it).getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL) }
        val provider=resolver.query(photo, arrayOf(MediaStore.Images.Media.DATE_TAKEN),null,null,null)!!.use { it.moveToFirst();it.getLong(0) }
        val time=resolver.picked(photo).time
        assertTrue("Missing capture date, EXIF=$embedded, provider=$provider",time>0)
        assertEquals(date,time.localDate())
        val day=time.localDate()
        val location=resolver.coordinates(resolver.picked(photo))
        assertTrue("Expected fixture GPS on owned photo",location?.near(Geo(40.63,14.48)) == true)
        val stripped=resolver.jpeg(resolver.picked(photo),512,82)
        assertNull(ExifInterface(stripped.inputStream()).latLong)
        assertTrue(resolver.trip(day,day).any { it.uri==photo.toString() })
        assertFalse(resolver.trip(day.plusDays(1),day.plusDays(1)).any { it.uri==photo.toString() })
        var calls=0
        ui.runOnIdle {
            trip.acceptKey("sk-"+"fixture".repeat(4))
            trip.transport={_,_->calls++;throw ReviewError("Limit reached")}
            trip.from=day
            trip.through=day
            trip.usePlace=true
            trip.find()
        }
        onScreen(Step.PLACE)
        assertTrue(trip.areas.isNotEmpty())
        ui.runOnIdle { trip.near(trip.areas.first()) }
        onScreen(Step.APPROVE)
        ui.runOnIdle { trip.review();trip.review() }
        ui.waitUntil(10000) { trip.error=="Limit reached" }
        assertEquals(1,calls)
        assertEquals(Step.APPROVE,trip.page)
        assertFalse(trip.hasDraft)
    }

    @Test fun interruptedReviewRestoresTheSameExclusionsAndPreviousDraftWithoutASessionKey() {
        val first = seed(0)
        val second = seed(1)
        val third = seed(2)
        val secret = "sk-" + "privatefixture".repeat(2)
        var requests = 0
        ui.runOnIdle {
            trip.album = manualAlbum(listOf(Photo(first.toString(),0)))
            trip.name = "Previous trip"
            assertTrue(trip.remember())
            trip.pick(listOf(first, second))
        }
        onScreen(Step.APPROVE)
        ui.runOnIdle {
            trip.exclude(trip.previews.single { it.photo.uri == second.toString() }.photo)
            trip.back()
            trip.pick(listOf(first, third))
        }
        onScreen(Step.APPROVE)
        assertEquals(3, trip.originalCount)
        val expected = trip.selected.map { it.digest }
        assertEquals(2,expected.size)
        ui.runOnIdle {
            trip.addKey(Step.APPROVE)
            trip.acceptKey(secret)
            trip.transport = { _, _ -> requests++; throw java.io.IOException("offline") }
            trip.review(confirmation = trip.reviewQuote())
        }
        ui.waitUntil(20000) { trip.progress.isBlank() }
        assertEquals(1, requests)
        assertTrue(trip.error, trip.reviewQuote().unknown)
        assertFalse(trip.prefs.all.toString().contains(secret))
        assertFalse(context.noBackupFilesDir.resolve("selection.json").readText().contains(secret))

        // A new ViewModel has only the committed record and private files.
        val next = ui.runOnIdle { Trip(trip.app).apply { onResume() } }
        ui.waitUntil(10000) { next.progress.isBlank() }
        ui.runOnIdle {
            assertFalse(next.hasKey)
            assertTrue(next.error, next.hasImport)
            assertEquals("Previous trip", next.draftTitle)
            next.resumeImport()
            assertEquals(expected, next.selected.map { it.digest })
            assertTrue(second.toString() in next.excluded)
            assertTrue(next.reviewQuote().unknown)
            next.transport = { _, _ -> requests++; error("No implicit retry") }
            next.addKey(Step.APPROVE)
            next.acceptKey(secret)
            next.review()
        }
        ui.waitUntil(10000) { next.progress.isEmpty() }
        assertEquals(1,requests)
        assertTrue(next.error, next.error.contains("usage", ignoreCase = true))
    }

    // Optional offline benchmark. The images and recorded decisions stay outside the APK.
    private fun replayRecordedTrip() {
        val root = context.cacheDir.resolve("shared/replay")
        val images = (1..200).map { i ->
            val file = root.resolve("$i.jpg")
            check(file.isFile)
            androidx.core.content.FileProvider.getUriForFile(context, context.packageName + ".share", file)
        }
        val reply = JSONObject(root.resolve("review.json").readText())
        val rows = reply.getJSONArray("moments")
        val expected = List(rows.length()) { i ->
            images[rows.getJSONObject(i).getJSONObject("pick").getInt("id") - 1].toString()
        }
        val start = android.os.SystemClock.elapsedRealtime()
        var received = 0
        images.chunked(100).forEach { batch ->
            ui.runOnIdle { trip.pick(batch) }
            onScreen(Step.APPROVE)
        }
        assertEquals(200, trip.selected.size)
        val positions = trip.selected.map { images.indexOf(Uri.parse(it.photo.uri)) + 1 }
        assertEquals((1..200).toSet(), positions.toSet())
        fun remap(item: JSONObject) {
            val id = positions.indexOf(item.getInt("id")) + 1
            check(id > 0)
            item.put("id",id)
        }
        repeat(rows.length()) { i ->
            val row = rows.getJSONObject(i)
            remap(row.getJSONObject("pick"))
            val alternatives = row.getJSONArray("alternatives")
            repeat(alternatives.length()) { j -> remap(alternatives.getJSONObject(j)) }
        }
        val quote = trip.reviewQuote()
        assertEquals(1,quote.requests)
        ui.runOnIdle {
            trip.transport = { _, bytes ->
                received++
                val payload = JSONObject(String(bytes))
                val parts = payload.getJSONArray("input").getJSONObject(0).getJSONArray("content")
                check(parts.length() == 400)
                val part = JSONObject().put("type", "output_text").put("text",reply.toString())
                val msg = JSONObject().put("type","message").put("content",JSONArray().put(part))
                android.util.Log.i("TriptychReplay", "payload=${bytes.size} elapsedMs=${android.os.SystemClock.elapsedRealtime()-start}")
                JSONObject().put("status","completed").put("output",JSONArray().put(msg)).toString()
            }
            trip.addKey(Step.APPROVE)
            trip.acceptKey("sk-" + "fixture".repeat(4))
            trip.review(confirmation = quote)
        }
        onScreen(Step.RESULTS)
        assertEquals(1, received)
        assertEquals(expected,trip.album.moments.map { it.pick.photo.uri })
        assertEquals(20,trip.album.moments.size)
        val alternates = trip.album.moments.sumOf { it.frames.size-1 }
        assertEquals((0 until rows.length()).sumOf { rows.getJSONObject(it).getJSONArray("alternatives").length() }, alternates)
        android.util.Log.i("TriptychReplay", "picks=20 swaps=$alternates")
    }

    @Test fun customSizeAndGallerySave() {
        val photos = names.indices.map(::seed)
        ui.runOnIdle { trip.pick(photos) }
        onScreen(Step.APPROVE)
        click("Album size · 20")
        val suggestion = hasText("Use suggestion", substring = true)
        ui.waitUntil(10000) { ui.onAllNodes(suggestion).fetchSemanticsNodes().isNotEmpty() }
        ui.onNode(suggestion).assertIsDisplayed()
        capture("size")
        ui.onNode(suggestion).performClick()
        ui.onNode(hasSetTextAction()).assertTextContains(trip.imports.let {
            suggestedSize(it.measured, it.pins).toString()
        })
        click("50")
        ui.onNode(hasSetTextAction()).performTextReplacement("101")
        ui.onNodeWithText("Set size").assertIsNotEnabled()
        ui.onNode(hasSetTextAction()).performTextReplacement("37")
        click("Set size")
        ui.onNodeWithText("Album size · 37").assertExists()
        click("Pick on this phone")
        onScreen(Step.RESULTS)
        assertEquals(37, trip.album.moments.size)
        ui.onNodeWithText("Add photo").assertExists()
        ui.runOnIdle { trip.name = "Custom $stamp"; trip.save() }
        onScreen(Step.SAVED)
        assertEquals(37, trip.saved)
    }

    @Test fun smallerThanRequestedStillOffersFreeAdditions() {
        val photos = List(4) { seed(it) }
        ui.runOnIdle { trip.pick(photos) }
        onScreen(Step.APPROVE)
        click("Album size · 20")
        click("30")
        click("Set size")
        ui.runOnIdle {
            val restored = ImportState()
            restored.restore(trip.imports.toJson())
            assertEquals(30, restored.target)
            restored.restore(trip.imports.toJson().apply { remove("target") })
            assertEquals(20, restored.target)
        }
        click("Pick on this phone")
        onScreen(Step.RESULTS)
        ui.onNodeWithText("You asked for 30", substring = true).assertExists()
        click("Add photo")
        ui.runOnIdle { assertTrue(trip.editor.browsing) }
    }
    @Test fun refineWithoutRescanningOrLosingPins() {
        val photos = names.indices.filter { it % 2 == 0 }.map(::seed)
        ui.runOnIdle {
            trip.transport = { _, _ -> error("Unexpected network request") }
            trip.pick(photos)
        }
        onScreen(Step.APPROVE)
        ui.runOnIdle { trip.imports.target = 8 }
        click("Pick on this phone")
        onScreen(Step.RESULTS)
        val first = trip.album
        val pin = first.moments.first().pick.photo.uri
        val state = checkNotNull(trip.editor.refinement)
        val originalFeatures = state.features
        fun ready() {
            ui.waitUntil(12000) { state.open && !state.busy }
            ui.waitForIdle()
        }
        ui.runOnIdle { trip.open(0); trip.togglePin() }
        ready()
        capture("refine")
        ui.onNodeWithContentDescription("Album size").performTouchInput {
            // Start on the thumb. Material extends the accessibility bounds
            // past the interactive track on both sides.
            val fraction = (state.target - state.minimum).toFloat() / (state.maximum - state.minimum)
            swipe(center.copy(x = width * fraction), center.copy(x = width * .80f), 400)
        }
        ready()
        capture("drag")
        assertTrue("After drag target=${state.target}, max=${state.maximum}, preview=${state.preview.moments.size}",state.target >= 28)
        assertTrue(state.preview.pickIds().containsAll(first.pickIds()))
        click("Discard")
        ready()
        click("Fewer")
        ready()
        assertEquals(7,state.preview.moments.size)
        assertTrue(pin in state.preview.pickIds())
        assertTrue(first.pickIds().containsAll(state.preview.pickIds()))
        click("7 photos")
        ui.onNode(hasSetTextAction()).performTextReplacement("9")
        click("Set size")
        ready()
        assertEquals(9,state.preview.moments.size)
        assertTrue(state.preview.pickIds().containsAll(first.pickIds()))
        click("Show original")
        ui.onNodeWithText("Original · 8 photos").assertExists()
        click("Show changes")
        click("Discard")
        ready()
        assertEquals(first,trip.album)
        click("Fewer")
        ready()
        click("Style · Highlights")
        capture("styles")
        ui.onNodeWithText("Postcards").performScrollTo().performClick()
        ready()
        click("Fine-tune")
        capture("tune")
        click("More scenery")
        ready()
        assertEquals(AlbumStyle.POSTCARD,state.direction.style)
        assertEquals(Emphasis.PLACES,state.direction.emphasis)
        click("Fine-tune")
        ui.onNodeWithText("Try a different selection").performScrollTo().performClick()
        ready()
        assertTrue(pin in state.preview.pickIds())
        assertEquals(first,trip.album)
        capture("preview")
        val gem = state.gems.first().photo.uri
        click("Fine-tune")
        ui.onNodeWithText("Worth another look").performScrollTo().performClick()
        capture("gems")
        ui.onAllNodesWithText("Add and pin")[0].performClick()
        ready()
        assertTrue(gem in state.preview.pickIds() && gem in state.pins)
        assertSame(originalFeatures,state.features)
        click("Keep 8 photos")
        onScreen(Step.RESULTS)
        ready()
        assertFalse(state.editing)
        assertEquals(setOf(pin,gem),trip.editor.pins)
        val committed = trip.album
        val next = ui.runOnIdle { Trip(trip.app).apply { restore() } }
        ui.waitUntil(10000) { next.progress.isBlank() }
        assertEquals(committed,next.album)
        ui.runOnIdle { next.openRefine() }
        ui.waitUntil(30000) { next.progress.isBlank() && next.editor.refinement?.busy != true }
        assertTrue(next.error,next.editor.refinement?.open == true)
        assertEquals(state.direction,next.editor.refinement?.direction)
        ui.runOnIdle { next.back() }
        assertEquals(committed,next.album)
        click("Undo")
        assertEquals(first,trip.album)
        assertEquals(setOf(pin),trip.editor.pins)
        ready()
        ui.runOnIdle { trip.resizeEdit(12); trip.resizeEdit(2); trip.back() }
        assertEquals(first,trip.album)
        assertFalse(state.editing)
    }

}

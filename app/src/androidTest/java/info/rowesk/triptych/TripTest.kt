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
    private val linked = mutableSetOf<String>()

    @After fun clean(){
        ui.runOnIdle {
            created.addAll(trip.savedPhotos.map { Uri.parse(it.uri) })
            trip.clearProject()
        }
        linked.forEach { trip.library.remove(it) }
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
        click("Suggest 20 photos")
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
        click("Suggest 20 photos")
        onScreen(Step.RESULTS)
        assertEquals(20,trip.album.moments.size)
        capture("results")
        click("Preview")
        ui.onNode(hasText("20 photos") and hasAnyAncestor(isDialog())).assertIsDisplayed()
        capture("readthrough")
        click("Close")
        assertFalse(trip.viewingAlbum)
        click("Order")
        click("By date")
        click("Order")
        click("Story")
        val slot = trip.album.moments.indexOfFirst { it.frames.size > 1 }
        assertTrue(slot >= 0)
        ui.onNodeWithContentDescription("Open photo ${slot+1}").performScrollTo().performClick()
        ui.waitUntil(12000) { ui.onAllNodes(hasContentDescription("Enlarge photo",substring=true) and isEnabled()).fetchSemanticsNodes().isNotEmpty() }
        capture("compare")
        ui.onAllNodesWithText("Unavailable").assertCountEquals(0)
        val rival = hasContentDescription("Alternative 1 of ", substring = true) and isEnabled()
        ui.waitUntil(5000) { ui.onAllNodes(rival).fetchSemanticsNodes().isNotEmpty() }
        ui.onNode(rival).performClick()
        assertEquals(0,trip.album.moments[slot].choice)
        ui.waitUntil(5000) { ui.onAllNodes(hasText("Use this instead") and isEnabled()).fetchSemanticsNodes().isNotEmpty() }
        click("Use this instead")
        assertEquals(1,trip.album.moments[slot].choice)
        assertEquals(0,requests)
        click("Name and save")
        onScreen(Step.NAME)
        val folder = if (InstrumentationRegistry.getArguments().getString("capture") == "yes")
            listOf("Amalfi in June", "The Amalfi Coast", "Days in Amalfi", "Our Italian summer")
                .firstOrNull { resolver.freeName(it) == it } ?: "Amalfi $stamp"
        else "Amalfi $stamp"
        ui.onNode(hasSetTextAction()).performTextReplacement(folder)
        ui.onNode(hasSetTextAction()).performImeAction()
        ui.waitForIdle()
        capture("name")
        val beforeSave = mediaCount()
        ui.onNodeWithText("Save album").performScrollTo().performClick()
        onScreen(Step.ALBUM)
        linked.add(requireNotNull(trip.libraryId))
        assertTrue(trip.inLibrary)
        assertEquals(beforeSave, mediaCount())
        capture("saved")
        ui.onNodeWithText("Save to Gallery").performScrollTo().performClick()
        ui.waitUntil(5000) { ui.onAllNodes(hasText("Save 20 copies") and isEnabled()).fetchSemanticsNodes().isNotEmpty() }
        capture("gallery-export")
        ui.onNodeWithText("Save 20 copies").performScrollTo().assertIsDisplayed().performClick()
        onScreen(Step.SAVED)
        assertEquals(trip.error,20,trip.saved)
        capture("gallery-saved")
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
            ui.onNodeWithText(context.getString(R.string.find_choose)).performScrollTo().assertIsDisplayed()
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
        click("Suggest 37 photos")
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
        click("Album size · 4")
        ui.onNode(hasSetTextAction()).performTextReplacement("30")
        click("Set size")
        ui.runOnIdle {
            val restored = ImportState()
            restored.restore(trip.imports.toJson())
            assertEquals(30, restored.target)
            restored.restore(trip.imports.toJson().apply { remove("target") })
            assertEquals(20, restored.target)
        }
        click("Suggest 4 photos")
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
        click("Suggest 8 photos")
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
        click("Adjust")
        capture("adjust")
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
        click("Adjust")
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
        click("Adjust")
        click("Fewer")
        ready()
        click("Adjust")
        click("Style · Highlights")
        capture("styles")
        ui.waitUntil(6000) { ui.onAllNodes(hasText("Postcards") and isEnabled()).fetchSemanticsNodes().isNotEmpty() }
        ui.onNodeWithText("Postcards").performScrollTo().performClick()
        ready()
        click("Adjust")
        click("Fine-tune")
        capture("tune")
        click("More scenery")
        ready()
        assertEquals(AlbumStyle.POSTCARD,state.direction.style)
        assertEquals(Emphasis.PLACES,state.direction.emphasis)
        click("Adjust")
        click("Fine-tune")
        ui.onNodeWithText("Try a different selection").performScrollTo().performClick()
        ready()
        assertTrue(pin in state.preview.pickIds())
        assertEquals(first,trip.album)
        capture("preview")
        val gem = state.gems.first().photo.uri
        click("Adjust")
        ui.onNodeWithText("${state.gems.size} more worth a look").performScrollTo().performClick()
        capture("gems")
        ui.waitUntil(6000) { ui.onAllNodes(hasText("Add and pin") and isEnabled()).fetchSemanticsNodes().isNotEmpty() }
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


    @Test fun coverChangesNeverReorderOrCropTheSavedPhotographs() {
        val photos = listOf(3, 0, 4, 7).map { resolver.picked(seed(it)) }
        val initial = manualAlbum(photos)
        ui.runOnIdle {
            trip.album = initial
            trip.name = "Amalfi in June"
            assertTrue(trip.remember())
            trip.go(Step.RESULTS)
        }
        fun waitFor(query: SemanticsMatcher) {
            ui.waitUntil(8000) { ui.onAllNodes(query).fetchSemanticsNodes().isNotEmpty() }
        }
        val first = hasContentDescription("Open photo 1") and isEnabled()
        val second = hasContentDescription("Open photo 2") and isEnabled()
        waitFor(first)
        waitFor(second)
        capture("four")
        // Exercise a long press and cross the gutter with the real pointer handler.
        val delta = ui.onNode(second).fetchSemanticsNode().boundsInRoot.center -
            ui.onNode(first).fetchSemanticsNode().boundsInRoot.center
        ui.onNode(first).performTouchInput { down(center) }
        ui.mainClock.advanceTimeBy(800)
        ui.onNode(first).performTouchInput {
            advanceEventTime(800)
            moveTo(center + delta * .5f, delayMillis = 100)
            moveTo(center + delta, delayMillis = 100)
            up()
        }
        ui.waitUntil(3500) { trip.album.moments[1].pick.photo == photos[0] }
        click("Undo")
        assertEquals(initial, trip.album)
        waitFor(second)
        ui.onNode(second).performClick()
        waitFor(hasText("Make cover"))
        ui.onNodeWithText("Make cover").performScrollTo().performClick()
        onScreen(Step.RESULTS)
        assertEquals(1, trip.coverIndex())
        assertEquals(initial, trip.album)
        ui.onNode(second).performClick()
        waitFor(hasText("Adjust cover"))
        ui.onNodeWithText("Adjust cover").performScrollTo().performClick()
        click("Crop to square")
        ui.onNodeWithContentDescription("Crop position").performSemanticsAction(
            androidx.compose.ui.semantics.SemanticsActions.SetProgress) { it(.75f) }
        capture("crop")
        click("Apply")
        assertEquals(.75f, trip.coverFocus)
        ui.runOnIdle { trip.sort(true) }
        assertEquals(0, trip.coverIndex())
        assertEquals(photos[1], trip.coverPhoto())
        ui.runOnIdle { trip.open(1); trip.remove() }
        assertNull(trip.coverIndex())
        click("Undo")
        assertEquals(photos[1], trip.coverPhoto())
        assertEquals(.75f, trip.coverFocus)
        click("Preview")
        waitFor(hasContentDescription("Photo 1 of 4"))
        capture("album")
        ui.onNodeWithContentDescription("Photo 1 of 4").performClick()
        val zoom = hasContentDescription(context.getString(R.string.viewer_zoom_in)) and isEnabled()
        waitFor(zoom)
        ui.onNode(zoom).performClick()
        ui.onNodeWithContentDescription(context.getString(R.string.viewer_reset)).assertIsEnabled()
        ui.onNodeWithContentDescription(context.getString(R.string.viewer_close)).performClick()
        click("Close")
        click("Name and save")
        onScreen(Step.NAME)
        ui.onNodeWithText("View album").performScrollTo().performClick()
        waitFor(hasContentDescription("Photo 1 of 4"))
        click("Close")
        ui.onNodeWithText("Save to Gallery").performScrollTo().performClick()
        waitFor(hasText("Save 4 copies") and isEnabled())
        ui.onNodeWithText("Save 4 copies").performScrollTo().performClick()
        onScreen(Step.SAVED)
        assertEquals(trip.error, 4, trip.saved)
        assertEquals(trip.savedPhotos.first(), trip.coverPhoto())
        ui.onNodeWithText("View album").performScrollTo().performClick()
        waitFor(hasContentDescription("Photo 1 of 4"))
        click("Close")
        val next = ui.runOnIdle { Trip(trip.app).apply { restore() } }
        ui.waitUntil(10000) { next.progress.isEmpty() }
        assertEquals(Step.SAVED, next.page)
        assertEquals(trip.coverPhoto(), next.coverPhoto())
        assertEquals(.75f, next.coverFocus)
        assertTrue(next.draftUpdatedAt > 0L)
        ui.runOnIdle { trip.back() }
        capture("returning")
        for ((position, slot) in initial.copy(byDate = true).order.withIndex()) {
            fun bytes(photo: Photo) = resolver.openInputStream(Uri.parse(photo.uri))!!.use { it.readBytes() }
            assertArrayEquals(bytes(photos[slot]), bytes(next.savedPhotos[position]))
        }
    }

    @Test fun oldDraftsKeepMissingDatesAndNewOnesDistinguishAssignedDaysFromCaptureTimes() {
        val photos = listOf(Photo("content://test/unknown", 0),
            Photo("content://test/archive", -59397928000L),
            Photo("content://test/epoch", 0, dateSource = DateSource.CAPTURE),
            Photo("content://test/trip", date.start(), dateSource = DateSource.TRIP_DAY))
        val record = Project(manualAlbum(photos).copy(byDate = true), "Archive", "", emptyMap(),
            emptySet(), emptyMap(), null, coverUri = photos[2].uri, coverFocus = .6f, updatedAt = 23)
        val persisted = record.encode()
        assertEquals(record, Project.decode(persisted))
        assertEquals(listOf(1, 2, 3, 0), Project.decode(persisted).album.order)
        assertNull(photos[3].captureTime)
        val legacy = JSONObject(persisted).apply {
            remove("updatedAt")
            remove("cover")
            remove("focus")
            val items = getJSONArray("moments")
            for (i in photos.indices) items.getJSONObject(i).getJSONArray("frames").getJSONArray(0).remove(3)
        }
        val old = Project.decode(legacy.toString())
        assertFalse(old.album.moments.first().pick.photo.knownDate)
        assertTrue(old.album.moments[1].pick.photo.knownDate)
        assertNull(old.coverUri)
        assertEquals(0L, old.updatedAt)
    }

    @Test fun gridAndViewerRetainSelectionOnRecreation() {
        val photos = listOf(7, 0, 4, 3, 14, 6).map { resolver.picked(seed(it)) }
        val album = manualAlbum(photos)
        ui.runOnIdle {
            trip.album = album
            trip.name = "Six days by the sea"
            trip.makeCover(photos[3])
        }
        val first = hasContentDescription("Open photo 4") and isEnabled()
        ui.waitUntil(8000) { ui.onAllNodes(first).fetchSemanticsNodes().isNotEmpty() }
        capture("layout")
        ui.onNode(first).performClick()
        onScreen(Step.PHOTO)
        ui.waitUntil(8000) { ui.onAllNodesWithText("Adjust cover").fetchSemanticsNodes().isNotEmpty() }
        capture("detail")
        ui.onNodeWithText("Done").assertIsDisplayed().performClick()
        ui.onNodeWithText("Preview").performScrollTo().performClick()
        ui.activityRule.scenario.recreate()
        ui.onNodeWithText("Close").assertIsDisplayed()
        capture("reading")
        click("Close")
        ui.runOnIdle {
            assertEquals(photos[3], trip.coverPhoto())
            assertEquals(album, trip.album)
        }
        ui.onNodeWithText("Name and save").performScrollTo().performClick()
        ui.onNodeWithText("Save to Gallery").performScrollTo().performClick()
        val button = hasText("Save 6 copies") and isEnabled()
        ui.waitUntil(6000) { ui.onAllNodes(button).fetchSemanticsNodes().isNotEmpty() }
        ui.onNode(button).performScrollTo().assertIsDisplayed()
    }

    private fun mediaCount() = resolver.query(MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
        arrayOf(MediaStore.Images.Media._ID), null, null, null)!!.use { it.count }

    @Test fun linkedAlbumsSurviveNewTripsAndShareWithoutGallery() {
        val photos = (0..3).map { resolver.picked(seed(it)) }
        val count = mediaCount()
        val originals = photos.map { readPhoto(it.uri) }
        fun newTrip(picks: List<Photo>) {
            val candidates = picks.map { resolver.measure(it) }
            ui.runOnIdle {
                trip.work("Selecting") { trip.acceptLocal(manualAlbum(picks), candidates, emptyMap()) }
            }
            onScreen(Step.RESULTS)
            ui.runOnIdle {
                trip.name = "Italian summer"
                trip.makeCover(picks.last(), .3f)
                trip.go(Step.NAME)
            }
        }
        fun save(): String {
            ui.onNodeWithText("Save album").performScrollTo().performClick()
            onScreen(Step.ALBUM)
            return requireNotNull(trip.libraryId).also { linked.add(it) }
        }
        newTrip(photos.take(3))
        capture("linked-name")
        val first = save()
        capture("linked-saved")
        assertTrue(trip.inLibrary)
        assertFalse(trip.needsReplace)
        val pool = trip.editor.refinement!!.id
        ui.onNodeWithText("Share 3 photos").performScrollTo().performClick()
        ui.waitUntil(15000) { trip.progress.isEmpty() && trip.sharing.prepared != null }
        val prepared = trip.sharing.prepared!!
        assertEquals(photos.take(3).map { it.uri }, prepared.sources.values.toList())
        assertEquals(ShareFormat.JPEG, prepared.format)
        assertTrue(prepared.files.all { it.canonicalPath.startsWith(context.cacheDir.canonicalPath) })
        click("Cancel")
        ui.onNodeWithText("Export offline webpage").performScrollTo().performClick()
        ui.waitUntil(15000) { trip.progress.isEmpty() && trip.sharing.prepared != null }
        assertTrue(trip.sharing.prepared!!.files.single().readText().contains("Italian summer"))
        click("Cancel")
        ui.runOnIdle { trip.go(Step.WELCOME) }
        newTrip(photos.drop(2))
        val second = save()
        assertNotEquals(first, second)
        val fresh = ui.runOnIdle { Trip(trip.app).apply { onResume() } }
        ui.waitUntil(10000) { fresh.progress.isEmpty() }
        assertEquals(listOf(second, first), fresh.albums.map { it.id })
        assertTrue(fresh.inLibrary)
        assertEquals(second, fresh.libraryId)
        ui.runOnIdle { trip.clearProject() }
        assertFalse(trip.hasDraft)
        ui.onNodeWithText("My albums").performScrollTo().performClick()
        onScreen(Step.LIBRARY)
        capture("linked-library")
        ui.onNodeWithText("3 photos").performClick()
        onScreen(Step.ALBUM)
        assertEquals(first, trip.libraryId)
        assertEquals(pool, trip.editor.refinement!!.id)
        assertEquals(photos[2], trip.coverPhoto())
        assertEquals(.3f, trip.coverFocus)
        assertEquals(photos.take(3).map { it.uri }, trip.album.order.indices.map { trip.pickAt(it).uri })
        click("Edit album")
        onScreen(Step.RESULTS)
        ui.runOnIdle { trip.makeCover(photos[0]); trip.go(Step.LIBRARY) }
        assertTrue(trip.needsReplace)
        ui.onNodeWithText("2 photos").performClick()
        ui.onNodeWithText("Replace and open").assertExists()
        click("Cancel")
        assertEquals(first, trip.libraryId)
        assertEquals(photos[0], trip.coverPhoto())
        assertEquals(photos[2].uri, trip.library.read(first).coverUri)
        ui.runOnIdle { trip.go(Step.NAME) }
        ui.onNodeWithText("Save changes").performScrollTo().performClick()
        onScreen(Step.ALBUM)
        assertEquals(photos[0].uri, trip.library.read(first).coverUri)
        assertEquals(2, trip.library.entries().size)
        ui.runOnIdle { trip.back() }
        ui.onAllNodesWithContentDescription("Options for Italian summer")[0].performClick()
        click("Remove album")
        click("Remove from Triptych")
        ui.waitUntil(10000) { trip.albums.size == 1 && trip.progress.isEmpty() }
        assertEquals(second, trip.library.entries().single().id)
        assertFalse(trip.hasDraft)
        assertEquals(count, mediaCount())
        photos.forEachIndexed { i, photo -> assertArrayEquals(originals[i], readPhoto(photo.uri)) }
        assertFalse(context.noBackupFilesDir.resolve("edit-pools/$pool").exists())
    }

    @Test fun linkedAlbumRejectsChangedPhotoAndOffersRepairForMissingPhoto() {
        val photos = (0..1).map { resolver.picked(seed(it)) }
        val hashes = photos.associate { it.uri to resolver.measure(it).digest }
        ui.runOnIdle {
            trip.album = manualAlbum(photos)
            trip.editor.digests = hashes
            trip.name = "Two photos"
            trip.go(Step.NAME)
            trip.saveAlbum()
        }
        onScreen(Step.ALBUM)
        linked.add(requireNotNull(trip.libraryId))
        ui.runOnIdle {
            trip.editor.digests = hashes + (photos.first().uri to "changed")
            trip.share()
        }
        ui.waitUntil(10000) { trip.progress.isEmpty() }
        assertTrue(trip.error, trip.error.contains("Photo 1 changed"))
        assertNull(trip.sharing.prepared)
        assertEquals(1, resolver.delete(Uri.parse(photos.last().uri), null, null))
        created.remove(Uri.parse(photos.last().uri))
        ui.runOnIdle { trip.openAlbum(linked.single()) }
        onScreen(Step.ALBUM)
        ui.waitUntil(10000) { ui.onAllNodesWithText("Find original for photo 2").fetchSemanticsNodes().isNotEmpty() }
        ui.onNodeWithText("Share 2 photos").assertDoesNotExist()
        assertEquals(2, trip.album.moments.size)
        assertTrue(trip.inLibrary)

        val replacement = seed(1)
        ui.runOnIdle { trip.relink(1, replacement, trip.saving.id) }
        onScreen(Step.ALBUM)
        assertEquals(replacement.toString(), trip.pickAt(1).uri)
        ui.onNodeWithText("Save changes").performScrollTo().performClick()
        ui.waitUntil(10000) { trip.progress.isEmpty() && trip.inLibrary }
        assertEquals(replacement.toString(), trip.library.read(linked.single()).album.moments[1].pick.photo.uri)
    }

    private fun readPhoto(source: String) = resolver.openInputStream(Uri.parse(source))!!.use { it.readBytes() }

    @Test fun failedGalleryExportAndAlbumRemovalPreserveOriginalsAndPublishedCopies() {
        // The app owns these media rows and could delete them. Compare the actual bytes
        // after each cleanup, so Android's protection of other apps' files cannot mask a bug.
        val original = resolver.picked(seed(0, true))
        val bytes = readPhoto(original.uri)
        val title = "Original safety $stamp"
        val count = mediaCount()
        ui.runOnIdle {
            trip.album = manualAlbum(listOf(original))
            trip.name = title
            trip.go(Step.NAME)
            trip.saveAlbum()
        }
        onScreen(Step.ALBUM)
        val id = requireNotNull(trip.libraryId)
        linked.add(id)
        ui.runOnIdle {
            trip.go(Step.GALLERY)
            trip.editor.digests = mapOf(original.uri to "mismatch")
            trip.save()
        }
        onScreen(Step.SAVED)
        assertTrue(trip.saving.problems.getValue(0).contains("changed"))
        assertEquals(0, trip.saved)
        assertEquals(count, mediaCount())
        assertArrayEquals(bytes, readPhoto(original.uri))
        val digest = resolver.measure(original).digest
        ui.runOnIdle {
            trip.editor.digests = mapOf(original.uri to digest)
            trip.save()
        }
        ui.waitUntil(15000) { trip.progress.isEmpty() && trip.saved == 1 }
        val published = trip.copies.getValue(0)
        created.add(Uri.parse(published))
        assertNotEquals(original.uri, published)
        assertArrayEquals(bytes, readPhoto(published))
        ui.runOnIdle { trip.removeAlbum(id) }
        ui.waitUntil(10000) { trip.progress.isEmpty() && trip.albums.none { it.id == id } }
        ui.runOnIdle { trip.clearProject() }
        assertEquals(count + 1, mediaCount())
        assertArrayEquals(bytes, readPhoto(original.uri))
        assertArrayEquals(bytes, readPhoto(published))
    }
}

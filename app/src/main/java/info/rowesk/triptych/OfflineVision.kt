package info.rowesk.triptych

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.core.graphics.get
import androidx.core.graphics.scale
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.face.FaceDetection
import com.google.mlkit.vision.face.FaceDetectorOptions
import com.google.mlkit.vision.label.ImageLabeling
import com.google.mlkit.vision.label.defaults.ImageLabelerOptions
import kotlinx.coroutines.*
import org.tensorflow.lite.Interpreter
import java.io.Closeable
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.*

// One worker, one decoded preview. No face crops or descriptors are written to disk.
internal class OfflineVision(context: Context) : Closeable {
    private val model = context.assets.open("scene.tflite").use { it.readBytes() }
        .let { ByteBuffer.allocateDirect(it.size).order(ByteOrder.nativeOrder()).apply { put(it); rewind() } }
    private val interpreter = Interpreter(model, Interpreter.Options().setNumThreads(2))
    private val faces = FaceDetection.getClient(FaceDetectorOptions.Builder()
        .setClassificationMode(FaceDetectorOptions.CLASSIFICATION_MODE_ALL)
        .setMinFaceSize(.10f).build())
    private val labels = ImageLabeling.getClient(ImageLabelerOptions.Builder().setConfidenceThreshold(.52f).build())
    private val rgb = IntArray(224 * 224)
    private val input = ByteBuffer.allocateDirect(rgb.size * 12).order(ByteOrder.nativeOrder())
    private val output = ByteBuffer.allocateDirect(interpreter.getOutputTensor(0).numBytes()).order(ByteOrder.nativeOrder())

    private fun embed(bitmap: Bitmap): FloatArray {
        val scaled = bitmap.scale(224, 224, true)
        scaled.getPixels(rgb, 0, 224, 0, 0, 224, 224)
        if (scaled !== bitmap) scaled.recycle()
        input.rewind()
        for (pixel in rgb) {
            input.putFloat((pixel shr 16 and 255) / 255f)
            input.putFloat((pixel shr 8 and 255) / 255f)
            input.putFloat((pixel and 255) / 255f)
        }
        input.rewind()
        output.rewind()
        interpreter.run(input, output)
        output.rewind()
        val vector = FloatArray(output.capacity()/4)
        output.asFloatBuffer().get(vector)
        val norm = sqrt(vector.sumOf { (it * it).toDouble() }).toFloat().coerceAtLeast(1e-8f)
        for (i in vector.indices) vector[i] /= norm
        return vector
    }

    fun read(preview: Preview): Signals {
        val bytes = preview.jpeg
        val bitmap = requireNotNull(BitmapFactory.decodeByteArray(bytes, 0, bytes.size))
        try {
            val image = InputImage.fromBitmap(bitmap, 0)
            val subjects = Tasks.await(labels.process(image)).sortedByDescending { it.confidence }
                .map { it.text.lowercase() }.take(8).toSet()
            val people = Tasks.await(faces.process(image)).mapNotNull { face ->
                val box = face.boundingBox
                if (!box.intersect(0, 0, bitmap.width, bitmap.height) || box.width() < 48 || box.height() < 48)
                    return@mapNotNull null
                val frontal = abs(face.headEulerAngleY) <= 18 && abs(face.headEulerAngleX) < 22
                val left = face.leftEyeOpenProbability
                val right = face.rightEyeOpenProbability
                val eyes = if (frontal && left != null && right != null) min(left,right) else null
                // Measure detail on the face itself, ignoring the edges of the bounding box.
                var contrast = 0L
                var count = 0
                for (y in box.top+8 until box.bottom-8 step 2) for (x in box.left+8 until box.right-8 step 2) {
                    fun g(dx: Int, dy: Int) = bitmap[x+dx,y+dy] shr 8 and 255
                    contrast += abs(4*g(0,0)-g(-1,0)-g(1,0)-g(0,-1)-g(0,1))
                    count++
                }
                Portrait(eyes, if (frontal) face.smilingProbability else null,
                    contrast.toDouble()/count.coerceAtLeast(1),
                    box.left == 0 || box.top == 0 || box.right == bitmap.width || box.bottom == bitmap.height)
            }
            return Signals(embed(bitmap), subjects, people, Composition.measure(rgb, 224))
        } finally { bitmap.recycle() }
    }

    override fun close() {
        faces.close()
        labels.close()
        interpreter.close()
    }
}

internal data class LocalScan(
    val readable: List<Candidate>,
    val versions: Map<String, String>,
    val features: Map<String, Signals>
)

private fun Trip.localPreview(item: Candidate, prepared: Preview?): Preview {
    val photo = item.photo
    if (prepared == null) check(resolver.measure(photo).digest == item.digest)
    val current = resolver.jpeg(photo, 512, 82)
    if (prepared == null) return Preview(photo, current)
    check(current.contentEquals(prepared.jpeg))
    return prepared
}

internal suspend fun Trip.analyse(
    pool: List<Candidate>, approved: Map<String, Preview>,
    cache: MutableMap<String, Signals> = imports.analysis
): LocalScan {
    return withContext(Dispatchers.IO) {
        val versions = mutableMapOf<String, String>()
        val features = mutableMapOf<String, Signals>()
        var worker: OfflineVision? = null
        var unavailable = false
        try {
            for ((index, item) in pool.withIndex()) {
                tick("Comparing faces and scenes", index, pool.size)
                val uri = item.photo.uri
                val preview = try { localPreview(item, approved[uri]) }
                catch (e: CancellationException) { throw e }
                catch (_: Exception) { continue }
                versions[uri] = preview.digest
                ensureActive()
                try {
                    val cached = cache[preview.digest]
                    if (cached != null) features[uri] = cached
                    else if (!unavailable) {
                        val engine = worker ?: OfflineVision(app).also { worker = it }
                        val signals = engine.read(preview)
                        ensureActive()
                        cache[preview.digest] = signals
                        features[uri] = signals
                    }
                } catch (e: CancellationException) { throw e }
                catch (_: LinkageError) { unavailable = true }
                catch (_: Exception) {
                    // A bad frame can fail independently of model initialisation.
                    if (worker == null) unavailable = true
                }
            }
        } finally { worker?.close() }
        LocalScan(pool.filter { it.photo.uri in versions }, versions, features)
    }
}

// Reopen all picks and swaps after ranking, even on a cache hit. The 512px
// digest binds each skipped original to the actual JPEG used for inference.
internal suspend fun Trip.verifyLocal(result: Album, versions: Map<String, String>) =
    withContext(Dispatchers.IO) {
        val frames = result.moments.flatMap { it.frames }
        frames.forEachIndexed { index, frame ->
            tick("Checking access", index, frames.size)
            val photo = frame.photo
            val digest = try { Preview(photo, resolver.jpeg(photo, 512, 82)).digest }
            catch (e: CancellationException) { throw e }
            catch (_: Exception) { null }
            if (digest == null || digest != versions[photo.uri])
                throw ReviewError("A photo changed or is unavailable. Check access and select it again.")
        }
    }

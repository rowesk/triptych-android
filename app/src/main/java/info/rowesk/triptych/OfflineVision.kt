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

internal suspend fun Trip.analyse(previews: Collection<Preview>): Map<String, Signals> {
    val cache = imports.analysis
    return withContext(Dispatchers.IO) {
        val result = mutableMapOf<String, Signals>()
        var worker: OfflineVision? = null
        try {
            for ((index, preview) in previews.withIndex()) {
                tick("Comparing faces and scenes", index, previews.size)
                val signals = cache.getOrPut(preview.digest) {
                    val engine = worker ?: OfflineVision(app).also { worker = it }
                    engine.read(preview)
                }
                result[preview.photo.uri] = signals
            }
        } finally { worker?.close() }
        result
    }
}

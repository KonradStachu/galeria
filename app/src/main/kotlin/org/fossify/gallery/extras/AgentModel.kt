package org.fossify.gallery.extras

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import androidx.exifinterface.media.ExifInterface
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.nio.channels.FileChannel

/** Tags the model knows. [canPropose] is off for those that fit half of any gallery, or that nobody wants to see added by itself. */
class KnownTag(val index: Int, val name: String, val isCharacter: Boolean, val count: Int, val canPropose: Boolean)

class Sight(val features: FloatArray, val scores: FloatArray)

/** Looks at one picture at a time. */
interface Eyes : AutoCloseable {
    /** Null when the file cannot be read as a picture. */
    fun look(path: String): Sight?

    /** Also looks at parts of the picture, to see things too small in the whole one. Takes several times longer. */
    fun lookClosely(path: String): Sight? = look(path)

    /** Only what is in the middle of the picture. */
    fun lookAtMiddle(path: String): Sight? = null

    /** How much it looks like made by an image generator, from 0 to 1, where 0.35 is just enough. Null when it cannot be told. */
    fun madeByAi(path: String): Float? = null
}

private val OFF_LIMITS = Regex("\\b(loli|shota)(s|con)?\\b")

/** Labels that the model learned from its own data and that have no place here: never given, offered or learned. */
fun isOffLimits(tag: String) = OFF_LIMITS.containsMatchIn(tag.lowercase())

/** Each stands at the number that the model has for it. Those off limits have no name. */
fun knownTags(context: Context): List<KnownTag> = context.assets.open("agent/tags.tsv").bufferedReader().useLines { lines ->
    lines.mapIndexed { i, line ->
        val (name, category, count, use) = line.split('\t')
        KnownTag(i, if (isOffLimits(name)) "" else name, category == "4", count.toInt(), use == "1")
    }.toList()
}

/** WD ViT Tagger v3 by SmilingWolf (Apache 2.0), weights rounded to 8 bits. Runs on the phone, from a file inside the app. */
class ModelEyes(private val context: Context) : Eyes {
    private val environment = OrtEnvironment.getEnvironment()
    private val session: OrtSession
    private val pixels = IntArray(SIDE * SIDE)
    private val input: FloatBuffer = ByteBuffer.allocateDirect(SIDE * SIDE * 3 * 4).order(ByteOrder.nativeOrder()).asFloatBuffer()
    private val square = Bitmap.createBitmap(SIDE, SIDE, Bitmap.Config.ARGB_8888)
    private val paint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)

    init {
        val options = OrtSession.SessionOptions().apply {
            // the four faster cores, the rest stay free for the phone
            setIntraOpNumThreads(Runtime.getRuntime().availableProcessors().coerceIn(1, 4))
            addConfigEntry("session.intra_op.allow_spinning", "0")
        }
        session = environment.createSession(modelFile(context, MODEL), options)
    }

    private fun modelFile(context: Context, name: String): ByteBuffer = try {
        context.assets.openFd(name).use { file ->
            file.createInputStream().channel.use { it.map(FileChannel.MapMode.READ_ONLY, file.startOffset, file.declaredLength) }
        }
    } catch (_: java.io.FileNotFoundException) {
        val bytes = context.assets.open(name).use { it.readBytes() }
        ByteBuffer.allocateDirect(bytes.size).apply {
            put(bytes)
            rewind()
        }
    }

    private fun lookThrough(path: String): Sight? = framesOf(path, SIDE).map { frame ->
        paint(frame, 0, 0.5f, 0.5f, 1f)
        frame.recycle()
        see()
    }.takeIf { it.isNotEmpty() }?.let(::together)

    override fun look(path: String): Sight? {
        // a GIF too long for its frames still has the first one
        if (fileTagOf(path) != null) lookThrough(path)?.let { return it }
        val picture = open(path, SIDE) ?: return null
        val turn = turnOf(path)
        paint(picture, turn, 0.5f, 0.5f, 1f)
        picture.recycle()
        return see()
    }

    override fun lookAtMiddle(path: String): Sight? {
        if (fileTagOf(path) != null) return null
        val picture = open(path, (SIDE / PART).toInt()) ?: return null
        paint(picture, turnOf(path), 0.5f, 0.5f, PART)
        picture.recycle()
        return see()
    }

    override fun lookClosely(path: String): Sight? {
        if (fileTagOf(path) != null) return look(path)
        val picture = open(path, (SIDE / PART).toInt()) ?: return null
        val turn = turnOf(path)
        paint(picture, turn, 0.5f, 0.5f, 1f)
        val whole = see()
        val scores = whole.scores.copyOf()
        val near = PART / 2
        for ((x, y) in listOf(near to near, 1 - near to near, near to 1 - near, 1 - near to 1 - near)) {
            paint(picture, turn, x, y, PART)
            // a part alone is easier to mistake for something else, so it counts a little less
            see().scores.forEachIndexed { i, score -> scores[i] = maxOf(scores[i], score * 0.85f) }
        }
        picture.recycle()
        // the features stay those of the whole picture, to be comparable with every other photo
        return Sight(whole.features, scores)
    }

    private fun see(): Sight {
        square.getPixels(pixels, 0, SIDE, 0, 0, SIDE, SIDE)
        input.rewind()
        pixels.forEach {
            // blue, green, red, as in training
            input.put((it and 0xFF).toFloat()).put((it shr 8 and 0xFF).toFloat()).put((it shr 16 and 0xFF).toFloat())
        }
        input.rewind()
        OnnxTensor.createTensor(environment, input, longArrayOf(1, SIDE.toLong(), SIDE.toLong(), 3)).use { tensor ->
            session.run(mapOf("input" to tensor)).use { result ->
                return Sight(numbers(result, "features"), numbers(result, "output"))
            }
        }
    }

    private fun numbers(result: OrtSession.Result, name: String): FloatArray {
        val buffer = (result.get(name).get() as OnnxTensor).floatBuffer
        return FloatArray(buffer.remaining()).also(buffer::get)
    }

    private fun open(path: String, needed: Int): Bitmap? {
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(path, options)
        val longer = maxOf(options.outWidth, options.outHeight)
        if (longer <= 0) return null
        options.inJustDecodeBounds = false
        options.inSampleSize = 1
        while (longer / (options.inSampleSize * 2) >= needed) options.inSampleSize *= 2
        return BitmapFactory.decodeFile(path, options)
    }

    private fun turnOf(path: String) = try {
        ExifInterface(path).rotationDegrees
    } catch (_: Exception) {
        0
    }

    /** The [part] of the picture around a point goes to the middle of a white square, turned the way it is shown. */
    private fun paint(picture: Bitmap, turn: Int, x: Float, y: Float, part: Float) {
        val scale = SIDE.toFloat() / (maxOf(picture.width, picture.height) * part)
        val matrix = Matrix().apply {
            postTranslate(-picture.width * x, -picture.height * y)
            postScale(scale, scale)
            postRotate(turn.toFloat())
            postTranslate(SIDE / 2f, SIDE / 2f)
        }
        Canvas(square).apply {
            drawColor(Color.WHITE)
            drawBitmap(picture, matrix, paint)
        }
    }

    private var detector: AiDetector? = null

    override fun madeByAi(path: String): Float? {
        if (fileTagOf(path) != null) return null
        val picture = open(path, AiDetector.SIDE) ?: return null
        return (detector ?: AiDetector(environment, modelFile(context, AiDetector.MODEL)).also { detector = it }).judge(picture, turnOf(path)).also { picture.recycle() }
    }

    override fun close() {
        session.close()
        detector?.close()
    }

    private companion object {
        const val SIDE = 448
        const val PART = 0.6f
        const val MODEL = "agent/model.onnx"
    }
}

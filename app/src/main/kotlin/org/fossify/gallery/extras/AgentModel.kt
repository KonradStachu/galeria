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
}

fun knownTags(context: Context): List<KnownTag> = context.assets.open("agent/tags.tsv").bufferedReader().useLines { lines ->
    lines.mapIndexed { i, line ->
        val (name, category, count, use) = line.split('\t')
        KnownTag(i, name, category == "4", count.toInt(), use == "1")
    }.toList()
}

/** WD ViT Tagger v3 by SmilingWolf (Apache 2.0), weights rounded to 8 bits. Runs on the phone, from a file inside the app. */
class ModelEyes(context: Context) : Eyes {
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
        session = environment.createSession(modelFile(context), options)
    }

    private fun modelFile(context: Context): ByteBuffer = try {
        context.assets.openFd(MODEL).use { file ->
            file.createInputStream().channel.use { it.map(FileChannel.MapMode.READ_ONLY, file.startOffset, file.declaredLength) }
        }
    } catch (_: java.io.FileNotFoundException) {
        val bytes = context.assets.open(MODEL).use { it.readBytes() }
        ByteBuffer.allocateDirect(bytes.size).apply {
            put(bytes)
            rewind()
        }
    }

    override fun look(path: String): Sight? {
        if (!paintSquare(path)) return null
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

    /** The whole picture in the middle of a white square, turned the way it is shown. */
    private fun paintSquare(path: String): Boolean {
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(path, options)
        val longer = maxOf(options.outWidth, options.outHeight)
        if (longer <= 0) return false
        options.inJustDecodeBounds = false
        options.inSampleSize = 1
        while (longer / (options.inSampleSize * 2) >= SIDE) options.inSampleSize *= 2
        val picture = BitmapFactory.decodeFile(path, options) ?: return false
        val turn = try {
            ExifInterface(path).rotationDegrees
        } catch (_: Exception) {
            0
        }
        val scale = SIDE.toFloat() / maxOf(picture.width, picture.height)
        val matrix = Matrix().apply {
            postTranslate(-picture.width / 2f, -picture.height / 2f)
            postScale(scale, scale)
            postRotate(turn.toFloat())
            postTranslate(SIDE / 2f, SIDE / 2f)
        }
        Canvas(square).apply {
            drawColor(Color.WHITE)
            drawBitmap(picture, matrix, paint)
        }
        picture.recycle()
        return true
    }

    override fun close() = session.close()

    private companion object {
        const val SIDE = 448
        const val MODEL = "agent/model.onnx"
    }
}

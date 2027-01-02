package org.fossify.gallery.extras

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import kotlin.math.exp
import kotlin.math.ln

/** The tag for pictures made by an image generator. */
const val MADE_BY_AI = "ai generated"

/** Where the answer of [AiDetector] stands among what the tagger saw in a photo. Far behind all its words. */
const val MADE_BY_AI_NUMBER = 1_000_000

/**
 * Tells drawings made by an image generator from those made by people: anime_ai_check by deepghs (MIT). It misses many, and it is
 * here only to make a start. The rest is learned from what the owner accepts and refuses.
 */
class AiDetector(private val environment: OrtEnvironment, model: ByteBuffer, options: OrtSession.SessionOptions) : AutoCloseable {
    private val session = environment.createSession(model, options)

    /** Called from several threads at once, each with its own place for the picture. */
    private class Desk {
        val pixels = IntArray(SIDE * SIDE)
        val input: FloatBuffer = ByteBuffer.allocateDirect(SIDE * SIDE * 3 * 4).order(ByteOrder.nativeOrder()).asFloatBuffer()
        val square: Bitmap = Bitmap.createBitmap(SIDE, SIDE, Bitmap.Config.ARGB_8888)
        val paint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
    }

    private val desks = object : ThreadLocal<Desk>() {
        override fun initialValue() = Desk()
    }

    fun judge(picture: Bitmap, turn: Int): Float = with(desks.get()!!) {
        // the whole picture is squeezed into the square, as in training
        val isSideways = turn % 180 != 0
        val matrix = Matrix().apply {
            postTranslate(-picture.width / 2f, -picture.height / 2f)
            postRotate(turn.toFloat())
            postScale(SIDE.toFloat() / (if (isSideways) picture.height else picture.width), SIDE.toFloat() / (if (isSideways) picture.width else picture.height))
            postTranslate(SIDE / 2f, SIDE / 2f)
        }
        Canvas(square).apply {
            drawColor(Color.WHITE)
            drawBitmap(picture, matrix, paint)
        }
        square.getPixels(pixels, 0, SIDE, 0, 0, SIDE, SIDE)
        for (colour in 0..2) pixels.forEachIndexed { i, it -> input.put(colour * SIDE * SIDE + i, (it shr (16 - 8 * colour) and 0xFF) / 127.5f - 1) }
        input.rewind()
        OnnxTensor.createTensor(environment, input, longArrayOf(1, 3, SIDE.toLong(), SIDE.toLong())).use { tensor ->
            session.run(mapOf("input" to tensor)).use { result -> return careful((result.get(0) as OnnxTensor).floatBuffer.get(0)) }
        }
    }

    override fun close() = session.close()

    companion object {
        const val SIDE = 384
        const val MODEL = "agent/madebyai.onnx"

        // of drawings made by people, 3 in 100 get at least a half from the model, but hardly any this much
        private const val ENOUGH = 0.97f

        /** The model is sure of itself too early, so what it gives is moved down until [ENOUGH] is just enough for the tag. */
        fun careful(raw: Float): Float {
            fun odds(p: Float) = p.coerceIn(1e-6f, 1 - 1e-6f).let { ln(it / (1 - it)) }
            return 1 / (1 + exp(-(odds(raw) - odds(ENOUGH) + odds(0.35f))))
        }
    }
}

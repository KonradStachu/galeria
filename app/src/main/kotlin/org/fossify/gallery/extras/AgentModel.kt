package org.fossify.gallery.extras

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.app.ActivityManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import androidx.exifinterface.media.ExifInterface
import org.fossify.gallery.extensions.config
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

    /** How many pictures can be looked at at the same time. */
    val lanes: Int get() = 1

    /** Before looking at [count] pictures one after another. */
    fun getReady(count: Int) = Unit
}

private val OFF_LIMITS = Regex("\\b(loli|shota)(s|con)?\\b")

/** Labels that the model learned from its own data and that have no place here: never given, offered or learned. */
fun isOffLimits(tag: String) = OFF_LIMITS.containsMatchIn(tag.lowercase())

/** Each stands at the number that the model has for it. Those off limits have no name. */
fun knownTags(context: Context): List<KnownTag> = knownTags?.get() ?: readKnownTags(context).also { knownTags = java.lang.ref.SoftReference(it) }

@Volatile
private var knownTags: java.lang.ref.SoftReference<List<KnownTag>>? = null

private fun readKnownTags(context: Context): List<KnownTag> = context.assets.open("agent/tags.tsv").bufferedReader().useLines { lines ->
    lines.mapIndexed { i, line ->
        val (name, category, count, use) = line.split('\t')
        KnownTag(i, if (isOffLimits(name)) "" else name, category == "4", count.toInt(), use == "1")
    }.toList()
}

private fun optionsFor(threads: Int) = OrtSession.SessionOptions().apply {
    setIntraOpNumThreads(threads)
    addConfigEntry("session.intra_op.allow_spinning", "0")
}

/** How the model works on this phone: [threads] for one picture, [lanes] pictures at a time. [ms] is what one picture took then, 0 if not timed. */
class Pace(val threads: Int, val lanes: Int, val ms: Int) {
    fun save(context: Context) {
        context.config.agentPace = "${key()} $threads $lanes $ms"
    }

    companion object {
        // another system may work in another way
        private fun key() = "1-${android.os.Build.VERSION.SDK_INT}-${Runtime.getRuntime().availableProcessors()}"

        fun usual() = Pace(spareCores.coerceAtMost(4), if (spareCores > 1) 2 else 1, 0)

        fun saved(context: Context): Pace? = context.config.agentPace.split(' ').takeIf { it.size == 4 && it[0] == key() }?.let { Pace(it[1].toInt(), it[2].toInt(), it[3].toInt()) }

        /** From one picture with everything there is, to a picture for each core. */
        fun candidates(): List<Pace> = listOf(spareCores to 1, 4 to 1, 4 to 2, 2 to (spareCores + 1) / 2, 1 to (spareCores + 1) / 2, 1 to spareCores)
            .map { (threads, lanes) -> Pace(threads.coerceAtMost(spareCores), lanes.coerceAtLeast(1), 0) }.distinctBy { it.threads to it.lanes }
    }
}

/** WD ViT Tagger v3 by SmilingWolf (Apache 2.0), weights rounded to 8 bits. Runs on the phone, from a file inside the app. */
class ModelEyes(private val context: Context) : Eyes {
    private val environment = OrtEnvironment.getEnvironment()
    private val memory = context.getSystemService(ActivityManager::class.java)
    private var pace = Pace.saved(context) ?: Pace.usual()
    private var session = open(pace.threads)

    /** Each lane needs its own place for the picture. */
    private class Desk {
        val pixels = IntArray(SIDE * SIDE)
        val input: FloatBuffer = ByteBuffer.allocateDirect(SIDE * SIDE * 3 * 4).order(ByteOrder.nativeOrder()).asFloatBuffer()
        val square: Bitmap = Bitmap.createBitmap(SIDE, SIDE, Bitmap.Config.ARGB_8888)
        val paint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
    }

    private val desks = object : ThreadLocal<Desk>() {
        override fun initialValue() = Desk()
    }
    private val desk get() = desks.get()!!

    // with little memory left the system would close other apps, or this one
    override val lanes: Int
        get() {
            val now = ActivityManager.MemoryInfo().also(memory::getMemoryInfo)
            return if (now.lowMemory) 1 else pace.lanes.coerceAtMost(((now.availMem - now.threshold) / LANE_MEMORY).toInt().coerceAtLeast(1))
        }

    private fun open(threads: Int) = environment.createSession(modelFile(context, MODEL), optionsFor(threads))

    /** Every phone is fastest in another way, so a few ways are timed once, before the first longer work. The answers are always the same. */
    override fun getReady(count: Int) {
        if (count < WORTH_A_TRIAL || Pace.saved(context) != null) return
        try {
            session.close()
            val times = Pace.candidates().groupBy { it.threads }.flatMap { (threads, ways) ->
                open(threads).use { trial ->
                    fun run() = Desk().let { desk -> see(trial, desk) }
                    run()
                    ways.map { way ->
                        val started = System.nanoTime()
                        inLanes(way.lanes, List(way.lanes * 2) { it }, work = { run() }) { }
                        Pace(way.threads, way.lanes, ((System.nanoTime() - started) / 1_000_000 / (way.lanes * 2)).toInt().coerceAtLeast(1))
                    }
                }
            }
            pace = times.minBy { it.ms }
            pace.save(context)
        } finally {
            session = open(pace.threads)
        }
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

    private fun see() = see(session, desk)

    private fun see(session: OrtSession, desk: Desk): Sight {
        desk.square.getPixels(desk.pixels, 0, SIDE, 0, 0, SIDE, SIDE)
        val input = desk.input
        input.rewind()
        desk.pixels.forEach {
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
        Canvas(desk.square).apply {
            drawColor(Color.WHITE)
            drawBitmap(picture, matrix, desk.paint)
        }
    }

    private val detector = lazy { AiDetector(environment, modelFile(context, AiDetector.MODEL), optionsFor(pace.threads)) }

    override fun madeByAi(path: String): Float? {
        if (fileTagOf(path) != null) framesOf(path, AiDetector.SIDE).map { frame -> detector.value.judge(frame, 0).also { frame.recycle() } }.takeIf { it.isNotEmpty() }?.let { return it.average().toFloat() }
        val picture = open(path, AiDetector.SIDE) ?: return null
        return detector.value.judge(picture, turnOf(path)).also { picture.recycle() }
    }

    override fun close() {
        session.close()
        if (detector.isInitialized()) detector.value.close()
    }

    private companion object {
        const val SIDE = 448
        const val PART = 0.6f

        // in bytes, with a reserve for reading large photos
        const val LANE_MEMORY = 200_000_000L
        const val WORTH_A_TRIAL = 100
        const val MODEL = "agent/model.onnx"
    }
}

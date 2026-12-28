package app.tasr

import android.content.Context
import android.media.*
import android.net.Uri
import org.json.JSONArray
import java.io.File
import java.nio.ByteOrder

object Native {
    init { System.loadLibrary("bridge") }
    external fun load(asr: String, vad: String): Long
    external fun detect(lid: String, vad: String, pcm: FloatArray, n: Int): String
    external fun start(m: Long, lang: String): Long
    external fun push(f: Long, pcm: FloatArray, n: Int)
    external fun finish(f: Long)
    external fun next(f: Long): ByteArray?
    external fun close(f: Long)
    external fun sNew(m: Long, lang: String): Long
    external fun sPush(s: Long, pcm: FloatArray, n: Int): ByteArray?
    external fun sFinish(s: Long): ByteArray?
    external fun sFree(s: Long)
}

/** Takes 16 kHz mono chunks. With lang == null it keeps the first 60 s to detect the language. */
class Recognizer(private val ctx: Context, private var lang: String?, private val onText: (String) -> Unit) {
    private var file = 0L
    private var head = FloatArray(if (lang == null) 16000 * 60 else 0)
    private var headLen = 0
    private val text = StringBuilder()

    fun push(a: FloatArray, n: Int) {
        var from = 0
        if (file == 0L && lang == null) {
            from = minOf(n, head.size - headLen)
            a.copyInto(head, headLen, 0, from)
            headLen += from
            if (headLen < head.size) return
            begin()
        } else if (file == 0L) begin()
        if (from < n) feed(a.copyOfRange(from, n), n - from)
    }

    private fun begin() {
        val l = lang ?: Native.detect(path("lid.bin"), path("vad.onnx"), head, headLen)
            .ifEmpty { error("زبان تشخیص داده نشد؛ دستی انتخاب کنید") }
        lang = l
        file = Native.start(model(l), l)
        if (headLen > 0) feed(head, headLen)
        head = FloatArray(0)
    }

    private fun feed(a: FloatArray, n: Int) { Native.push(file, a, n); drain() }

    private fun drain() {
        while (true) {
            val arr = JSONArray(String(Native.next(file) ?: return))
            for (i in 0 until arr.length()) text.append(arr.getJSONObject(i).getString("text")).append(' ')
            onText(text.toString())
        }
    }

    fun finish(): String {
        if (file == 0L) begin()
        Native.finish(file)
        drain()
        return text.toString().trim()
    }

    fun close() { if (file != 0L) Native.close(file); file = 0L }

    private fun path(name: String): String {
        val stamp = ctx.packageManager.getPackageInfo(ctx.packageName, 0).lastUpdateTime
        val out = File(ctx.filesDir, "$stamp-$name")
        if (!out.exists()) {
            val tmp = File(ctx.filesDir, "tmp")
            ctx.assets.open(name).use { i -> tmp.outputStream().use { i.copyTo(it) } }
            check(tmp.renameTo(out))
            ctx.filesDir.listFiles()?.filter { it.name.endsWith("-$name") && it != out }?.forEach { it.delete() }
        }
        return out.path
    }

    fun model(l: String): Long = models.getOrPut(l) { Native.load(path("$l.tzf"), path("vad.onnx")) }

    // Models stay loaded, so a running session never loses its model. Used only on the asr thread.
    companion object { private val models = HashMap<String, Long>() }
}

/** Every recognition call runs on this one thread. */
val asr: java.util.concurrent.ExecutorService = java.util.concurrent.Executors.newSingleThreadExecutor()

/** Decodes any audio Android can read, as mono 16 kHz chunks. */
fun decode(ctx: Context, uri: Uri, sink: (FloatArray, Int) -> Unit) {
    val ex = MediaExtractor()
    var codec: MediaCodec? = null
    try {
        ex.setDataSource(ctx, uri, null)
        val track = (0 until ex.trackCount).firstOrNull {
            ex.getTrackFormat(it).getString(MediaFormat.KEY_MIME)!!.startsWith("audio/")
        } ?: error("فایل صدا ندارد")
        ex.selectTrack(track)
        var fmt = ex.getTrackFormat(track)
        val c = MediaCodec.createDecoderByType(fmt.getString(MediaFormat.KEY_MIME)!!)
        codec = c
        c.configure(fmt, null, null, 0); c.start()
        val info = MediaCodec.BufferInfo()
        val out = FloatArray(16000); var n = 0
        var sum = 0f; var count = 0; var phase = 0L
        var inputDone = false
        while (true) {
            if (!inputDone) {
                val i = c.dequeueInputBuffer(10000)
                if (i >= 0) {
                    val size = ex.readSampleData(c.getInputBuffer(i)!!, 0)
                    if (size < 0) { c.queueInputBuffer(i, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM); inputDone = true }
                    else { c.queueInputBuffer(i, 0, size, ex.sampleTime, 0); ex.advance() }
                }
            }
            val o = c.dequeueOutputBuffer(info, 10000)
            if (o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) fmt = c.outputFormat
            if (o < 0) continue
            val rate = fmt.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            val ch = fmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            val isFloat = fmt.containsKey(MediaFormat.KEY_PCM_ENCODING) &&
                fmt.getInteger(MediaFormat.KEY_PCM_ENCODING) == AudioFormat.ENCODING_PCM_FLOAT
            val b = c.getOutputBuffer(o)!!.order(ByteOrder.nativeOrder())
            b.position(info.offset); b.limit(info.offset + info.size)
            while (b.remaining() >= ch * (if (isFloat) 4 else 2)) {
                var s = 0f
                repeat(ch) { s += if (isFloat) b.float else b.short / 32768f }
                sum += s / ch; count++; phase += 16000
                if (phase >= rate) {
                    val v = sum / count
                    while (phase >= rate) {
                        phase -= rate
                        out[n++] = v
                        if (n == out.size) { sink(out, n); n = 0 }
                    }
                    sum = 0f; count = 0
                }
            }
            c.releaseOutputBuffer(o, false)
            if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
        }
        if (n > 0) sink(out, n)
    } finally { codec?.release(); ex.release() }
}

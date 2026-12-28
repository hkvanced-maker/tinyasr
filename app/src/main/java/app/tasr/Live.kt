package app.tasr

import android.annotation.SuppressLint
import android.content.Context
import android.media.*
import android.os.Handler
import android.os.Looper
import org.json.JSONObject
import org.json.JSONArray
import kotlin.concurrent.thread

/** Microphone to text. onText gets newly final text and the current unfinished tail. */
@SuppressLint("MissingPermission")
class Live(ctx: Context, lang: String, private val onText: (String, String) -> Unit, private val onDone: (String?) -> Unit) {
    @Volatile private var running = true
    @Volatile private var error: String? = null
    private var session = 0L
    private val main = Handler(Looper.getMainLooper())

    fun stop() { running = false }

    init {
        asr.execute {
            try { session = Native.sNew(Recognizer(ctx, lang) {}.model(lang), lang) }
            catch (e: Throwable) { error = "خطا: ${e.message}"; running = false }
        }
        thread {
            var mic: AudioRecord? = null
            try {
                val m = AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, 16000, AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT, 64000)
                mic = m
                m.startRecording()
                val buf = ShortArray(3200) // 200 ms
                while (running) {
                    val n = m.read(buf, 0, buf.size)
                    if (n <= 0) error("میکروفن در دسترس نیست")
                    val pcm = FloatArray(n) { buf[it] / 32768f }
                    asr.execute { if (session != 0L) emit(Native.sPush(session, pcm, n)) }
                }
            } catch (e: Throwable) { error = "خطا: ${e.message}" }
            finally { mic?.release() }
            asr.execute {
                if (session != 0L) { emit(Native.sFinish(session)); Native.sFree(session); session = 0L }
                main.post { onDone(error) }
            }
        }
    }

    private fun words(a: JSONArray?): String {
        if (a == null) return ""
        return (0 until a.length()).joinToString("") { a.getJSONObject(it).getString("text") + " " }
    }

    private fun emit(json: ByteArray?) {
        if (json == null) return
        val events = JSONArray(String(json))
        val new = StringBuilder()
        var partial: String? = null
        for (i in 0 until events.length()) {
            val ev: JSONObject = events.getJSONObject(i)
            when (ev.getString("type")) {
                "commit" -> { new.append(words(ev.optJSONArray("words"))); if (partial == null) partial = "" }
                "partial" -> partial = words(ev.optJSONArray("open")) + words(ev.optJSONArray("tail"))
            }
        }
        val p = partial ?: return
        main.post { onText(new.toString(), p) }
    }
}

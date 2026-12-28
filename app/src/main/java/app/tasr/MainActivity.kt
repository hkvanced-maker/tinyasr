package app.tasr

import android.Manifest
import android.app.Activity
import android.content.*
import android.content.pm.PackageManager
import android.media.*
import android.net.Uri
import android.os.Bundle
import android.view.View
import android.widget.*
import kotlin.concurrent.thread

class MainActivity : Activity() {
    private var live: Live? = null
    private lateinit var liveButton: Button
    private val codes = listOf("fa", "en", "ar", null)
    private lateinit var lang: Spinner
    private lateinit var pick: Button
    private lateinit var rec: Button
    private lateinit var status: TextView
    private lateinit var result: TextView
    @Volatile private var recording = false
    private var busy = false

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(40, 40, 40, 40); fitsSystemWindows = true
            layoutDirection = View.LAYOUT_DIRECTION_RTL }
        fun <T : View> add(v: T): T { box.addView(v); return v }
        fun button(t: String, f: () -> Unit) = add(Button(this).apply { text = t; setOnClickListener { f() } })
        lang = add(Spinner(this))
        lang.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item,
            listOf("فارسی", "English", "العربية", "تشخیص خودکار"))
        pick = button("انتخاب فایل صوتی") {
            startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                .setType("*/*").putExtra(Intent.EXTRA_MIME_TYPES, arrayOf("audio/*", "video/*", "application/ogg")), 1)
        }
        rec = button("ضبط ویس") { toggle() }
        liveButton = button("تبدیل زنده") { toggleLive() }
        button("فعال‌سازی کیبورد صوتی") {
            if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED)
                requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 2)
            else startActivity(Intent(android.provider.Settings.ACTION_INPUT_METHOD_SETTINGS))
        }
        status = add(TextView(this))
        button("کپی متن") {
            getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("text", result.text))
        }
        button("اشتراک‌گذاری") {
            startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain")
                .putExtra(Intent.EXTRA_TEXT, result.text.toString()), null))
        }
        result = TextView(this).apply { textSize = 18f; setTextIsSelectable(true); textDirection = View.TEXT_DIRECTION_FIRST_STRONG }
        add(ScrollView(this).apply { addView(result) })
        setContentView(box)
        if (state == null) shared(intent)
    }

    override fun onNewIntent(i: Intent) { super.onNewIntent(i); shared(i) }

    private fun shared(i: Intent) {
        if (i.action == Intent.ACTION_SEND) i.getParcelableExtra<Uri>(Intent.EXTRA_STREAM)?.let { fromFile(it) }
    }

    override fun onActivityResult(req: Int, res: Int, data: Intent?) {
        if (res == RESULT_OK) data?.data?.let { fromFile(it) }
    }

    private fun fromFile(uri: Uri) = transcribe { r -> decode(this, uri, r::push) }

    private fun transcribe(source: (Recognizer) -> Unit) {
        if (busy || recording || live != null) return
        busy = true; pick.isEnabled = false; rec.isEnabled = false
        status.text = "در حال تبدیل…"; result.text = ""
        val l = codes[lang.selectedItemPosition]
        asr.execute {
            val r = Recognizer(applicationContext, l) { t -> runOnUiThread { result.text = t } }
            val msg = try {
                source(r)
                val t = r.finish()
                runOnUiThread { result.text = t }
                if (t.isEmpty()) "گفتاری پیدا نشد" else "تمام شد"
            } catch (e: Throwable) { "خطا: ${e.message}" } finally { r.close() }
            runOnUiThread { status.text = msg; busy = false; pick.isEnabled = true; rec.isEnabled = true }
        }
    }

    private fun toggle() {
        if (recording) { recording = false; return }
        if (live != null || busy) return
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 2); return
        }
        val min = AudioRecord.getMinBufferSize(16000, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val mic = AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, 16000, AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT, maxOf(min, 32000))
        if (mic.state != AudioRecord.STATE_INITIALIZED) { mic.release(); status.text = "میکروفن در دسترس نیست"; return }
        recording = true; mic.startRecording()
        rec.text = "پایان ضبط"; pick.isEnabled = false; status.text = "در حال ضبط…"
        thread {
            val chunks = ArrayList<ShortArray>()
            val buf = ShortArray(1600)
            while (recording && chunks.size < 6000) { // max 10 min
                val n = mic.read(buf, 0, buf.size)
                if (n <= 0) break
                chunks.add(buf.copyOf(n))
            }
            mic.stop(); mic.release()
            runOnUiThread {
                recording = false; rec.text = "ضبط ویس"
                transcribe { r -> chunks.forEach { c -> r.push(FloatArray(c.size) { c[it] / 32768f }, c.size) } }
            }
        }
    }

    private fun toggleLive() {
        live?.let { it.stop(); return }
        if (busy || recording) return
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 2); return
        }
        val l = codes[lang.selectedItemPosition] ?: run { status.text = "برای حالت زنده زبان را انتخاب کنید"; return }
        val done = StringBuilder()
        result.text = ""; pick.isEnabled = false; rec.isEnabled = false
        liveButton.text = "توقف"; status.text = "گوش می‌دهم…"
        live = Live(applicationContext, l, { new, partial -> done.append(new); result.text = "$done$partial" }) { err ->
            live = null; liveButton.text = "تبدیل زنده"; pick.isEnabled = true; rec.isEnabled = true
            status.text = err ?: "تمام شد"
        }
    }

    override fun onStop() { live?.stop(); recording = false; super.onStop() }
}

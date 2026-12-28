package app.tasr

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.inputmethodservice.InputMethodService
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.*

class Keyboard : InputMethodService() {
    private val codes = listOf("fa", "en", "ar")
    private val names = listOf("فارسی", "English", "العربية")
    private var live: Live? = null
    private var field = 0 // changes when the text field is left, so late text is dropped
    private lateinit var mic: Button

    override fun onCreateInputView(): View {
        val prefs = getSharedPreferences("kb", MODE_PRIVATE)
        var i = prefs.getInt("lang", 0)
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(24, 16, 24, 48) }
        mic = Button(this).apply { text = "🎤"; textSize = 32f; minHeight = 240; setOnClickListener { toggle(codes[prefs.getInt("lang", 0)]) } }
        box.addView(mic)
        val row = LinearLayout(this)
        fun small(t: String, f: (Button) -> Unit) = row.addView(Button(this).apply { text = t; setOnClickListener { f(this) } },
            LinearLayout.LayoutParams(0, -2, 1f))
        small(names[i]) { b -> live?.stop(); i = (i + 1) % 3; prefs.edit().putInt("lang", i).apply(); b.text = names[i] }
        small("␣") { currentInputConnection?.commitText(" ", 1) }
        small("⌫") { sendDownUpKeyEvents(android.view.KeyEvent.KEYCODE_DEL) }
        small("⌨") { live?.stop(); switchToPreviousInputMethod() }
        box.addView(row)
        return box
    }

    private fun toggle(lang: String) {
        live?.let { it.stop(); return }
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); return
        }
        val mine = field
        mic.text = "⏹"
        live = Live(applicationContext, lang, { new, partial ->
            val ic = currentInputConnection
            if (mine == field && ic != null) {
                if (new.isNotEmpty()) ic.commitText(new, 1)
                ic.setComposingText(partial, 1)
            }
        }) { err ->
            live = null; mic.text = "🎤"
            if (mine == field) currentInputConnection?.finishComposingText()
            if (err != null) Toast.makeText(this, err, Toast.LENGTH_LONG).show()
        }
    }

    private fun leave() { field++; live?.stop() }
    override fun onStartInput(info: EditorInfo?, restarting: Boolean) { if (!restarting) leave() }
    override fun onFinishInputView(finishing: Boolean) { currentInputConnection?.finishComposingText(); leave() }
}

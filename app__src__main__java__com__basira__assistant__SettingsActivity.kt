package com.basira.assistant

import android.os.Bundle
import android.view.View
import android.widget.EditText
import androidx.appcompat.app.AppCompatActivity

class SettingsActivity : AppCompatActivity() {
    private lateinit var speaker: Speaker

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_settings)
        speaker = Speaker(this)
        val input = findViewById<EditText>(R.id.keyInput)
        input.setText(Prefs.apiKey(this))
        findViewById<View>(R.id.btnSave).setOnClickListener {
            Prefs.setApiKey(this, input.text.toString())
            speaker.speak(getString(R.string.settings_saved))
        }
        speaker.speak(getString(R.string.settings_opened))
    }

    override fun onStop() {
        speaker.stop()
        super.onStop()
    }

    override fun onDestroy() {
        speaker.shutdown()
        super.onDestroy()
    }
}

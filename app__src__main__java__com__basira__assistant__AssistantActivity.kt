package com.basira.assistant

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.view.View
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import java.util.Locale
import java.util.concurrent.Executors

class AssistantActivity : AppCompatActivity() {
    private lateinit var speaker: Speaker
    private lateinit var status: TextView
    private var recognizer: SpeechRecognizer? = null
    private val io = Executors.newSingleThreadExecutor()
    private var lastSpoken = ""
    private var failures = 0
    private var active = true
    private var notFound: String? = null

    private val micPermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (granted) greetAndListen() else say(getString(R.string.assistant_need_mic)) { finish() }
        }

    private val locPermission =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
            if (result.values.any { it }) whereAmI()
            else say(getString(R.string.need_location)) { listenNow() }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_assistant)
        status = findViewById(R.id.status)
        speaker = Speaker(this)
        findViewById<View>(R.id.talk).setOnClickListener { listenNow() }
        val hasMic = ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
        if (!SpeechRecognizer.isRecognitionAvailable(this)) {
            say(getString(R.string.assistant_unavailable)) { finish() }
        } else if (hasMic) {
            greetAndListen()
        } else {
            micPermission.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    private fun say(text: String, then: (() -> Unit)? = null) {
        lastSpoken = text
        status.text = text
        speaker.speak(text, true, then)
    }

    private fun greetAndListen() {
        say(getString(R.string.assistant_ready)) { listenNow() }
    }

    private fun listenNow() {
        if (!active) return
        speaker.stop()
        recognizer?.destroy()
        val r = SpeechRecognizer.createSpeechRecognizer(this)
        recognizer = r
        r.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) {
                status.text = getString(R.string.assistant_listening)
            }
            override fun onBeginningOfSpeech() {}
            override fun onRmsChanged(rmsdB: Float) {}
            override fun onBufferReceived(buffer: ByteArray?) {}
            override fun onEndOfSpeech() {}
            override fun onEvent(eventType: Int, params: Bundle?) {}
            override fun onPartialResults(partialResults: Bundle?) {}
            override fun onError(error: Int) {
                if (error == SpeechRecognizer.ERROR_CLIENT) return
                retry(getString(R.string.assistant_not_heard))
            }
            override fun onResults(results: Bundle?) {
                val list = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION).orEmpty()
                if (list.isNotEmpty()) status.text = list[0]
                if (!handleAny(list)) retry(getString(R.string.assistant_not_understood))
            }
        })
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, Locale.getDefault().toLanguageTag())
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 5)
        }
        r.startListening(intent)
    }

    private fun retry(message: String) {
        failures++
        if (failures >= 2) {
            failures = 0
            say(message + " " + getString(R.string.assistant_tap))
        } else {
            say(message) { listenNow() }
        }
    }

    private fun handleAny(list: List<String>): Boolean {
        notFound = null
        for (t in list) {
            if (handle(t)) {
                failures = 0
                return true
            }
        }
        val nf = notFound
        if (nf != null) {
            failures = 0
            say(getString(R.string.assistant_not_found, nf)) { listenNow() }
            return true
        }
        return false
    }

    /** Words of the sentence after the first one, without filler words. */
    private fun rest(raw: String, fillers: Set<String>): String =
        raw.trim().split(Regex("\\s+")).drop(1)
            .filter { AppLauncher.normalize(it) !in fillers }
            .joinToString(" ")

    private fun handle(raw: String): Boolean {
        val text = AppLauncher.normalize(raw)
        val words = text.split(" ").filter { it.isNotEmpty() }
        if (words.isEmpty()) return false
        val first = words.first()

        if (first in OPEN) {
            val matchName = words.drop(1).filter { it !in FILLERS }.joinToString(" ")
            val shown = raw.trim().split(Regex("\\s+")).drop(1).joinToString(" ")
            if (matchName.isEmpty()) return false
            val intent = AppLauncher.find(this, matchName)
            if (intent == null) {
                if (notFound == null) notFound = shown
                return false
            }
            say(getString(R.string.assistant_opening, shown)) {
                if (!AppLauncher.start(this, intent)) {
                    say(getString(R.string.assistant_not_found, shown)) { listenNow() }
                }
            }
            return true
        }
        if (first in NAV) {
            val dest = rest(raw, NAV_FILLERS)
            if (dest.isEmpty()) return false
            navigateTo(dest)
            return true
        }
        if (first in SEARCH) {
            val query = rest(raw, SEARCH_FILLERS)
            if (query.isEmpty()) return false
            search(query)
            return true
        }
        if (words.any { it in BACK }) {
            say(getString(R.string.assistant_back)) { finish() }
            return true
        }
        if (words.any { it in HELP }) {
            say(getString(R.string.assistant_help)) { listenNow() }
            return true
        }
        if (words.any { it in REPEAT }) {
            val previous = lastSpoken
            say(previous) { listenNow() }
            return true
        }
        if (words.any { it in WALK } || WALK_PHRASES.any { text.contains(it) }) {
            speaker.stop()
            startActivity(Intent(this, WalkActivity::class.java))
            return true
        }
        if (WHERE_PHRASES.any { text.contains(it) }) {
            whereAmI()
            return true
        }
        if (words.any { it in DESCRIBE } || DESCRIBE_PHRASES.any { text.contains(it) }) {
            speaker.stop()
            startActivity(Intent(this, DescribeActivity::class.java))
            return true
        }
        return false
    }

    private fun search(query: String) {
        val key = Prefs.apiKey(this)
        if (key.isEmpty()) {
            say(getString(R.string.describe_no_key)) { listenNow() }
            return
        }
        say(getString(R.string.search_searching, query))
        val system = getString(R.string.search_system)
        io.execute {
            val outcome = ClaudeVision.search(key, query, system)
            runOnUiThread {
                if (active && !isDestroyed) searchDone(outcome)
            }
        }
    }

    private fun searchDone(outcome: Result<String>) {
        outcome.onSuccess { text ->
            if (text.isBlank()) say(getString(R.string.search_nothing)) { listenNow() }
            else say(text) { listenNow() }
        }.onFailure { e ->
            say(getString(apiErrorRes(e))) { listenNow() }
        }
    }

    private fun whereAmI() {
        if (!LocationHelper.hasPermission(this)) {
            locPermission.launch(
                arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
            )
            return
        }
        say(getString(R.string.where_locating))
        PlaceInfo.describe(this) { text ->
            if (active && !isDestroyed) say(text) { listenNow() }
        }
    }

    private fun navigateTo(dest: String) {
        val maps = Intent(
            Intent.ACTION_VIEW,
            Uri.parse("google.navigation:q=" + Uri.encode(dest) + "&mode=w")
        ).setPackage("com.google.android.apps.maps")
        val generic = Intent(Intent.ACTION_VIEW, Uri.parse("geo:0,0?q=" + Uri.encode(dest)))
        say(getString(R.string.nav_starting, dest)) {
            if (!AppLauncher.start(this, maps) && !AppLauncher.start(this, generic)) {
                say(getString(R.string.nav_failed)) { listenNow() }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        active = true
    }

    override fun onStop() {
        active = false
        speaker.stop()
        recognizer?.destroy()
        recognizer = null
        super.onStop()
    }

    override fun onDestroy() {
        speaker.shutdown()
        io.shutdown()
        super.onDestroy()
    }

    private companion object {
        // All words are written in normalized form (see AppLauncher.normalize).
        val OPEN = setOf("افتح", "فتح", "شغل", "اطلق", "open", "launch", "start", "run")
        val NAV = setOf("خذني", "وجهني", "ارشدني", "وصلني", "navigate", "directions", "take")
        val NAV_FILLERS = setOf("الي", "الى", "to", "the", "me", "لي", "من", "فضلك", "please", "نحو", "باتجاه")
        val SEARCH = setOf("ابحث", "ابحثي", "بحث", "search", "google", "look")
        val SEARCH_FILLERS = setOf("لي", "عن", "about", "for", "من", "فضلك", "please", "في", "on", "up")
        val BACK = setOf("رجوع", "ارجع", "خروج", "اخرج", "اغلاق", "back", "exit", "close", "quit")
        val HELP = setOf("مساعده", "ساعدني", "help")
        val REPEAT = setOf("كرر", "اعد", "اعاده", "repeat")
        val WALK = setOf("مشي", "امشي", "walk", "walking")
        val WALK_PHRASES = listOf("وضع المشي", "walk mode")
        val WHERE_PHRASES = listOf("اين انا", "مكاني", "موقعي", "حولي", "where am i", "my location", "around me", "near me")
        val DESCRIBE = setOf("صف", "وصف", "describe")
        val DESCRIBE_PHRASES = listOf(
            "ما امامي", "ماذا امامي", "ماذا يوجد", "in front", "what do you see", "what is this", "look at"
        )
        val FILLERS = setOf("تطبيق", "برنامج", "لي", "من", "فضلك", "app", "application", "the", "please", "my")
    }
}

package com.basira.assistant

import android.Manifest
import android.content.pm.PackageManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.KeyEvent
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import java.util.concurrent.Executors

/** Walk mode: looks through the camera every few seconds and speaks hazards and useful changes. */
class WalkActivity : AppCompatActivity() {
    private lateinit var speaker: Speaker
    private lateinit var preview: PreviewView
    private lateinit var status: TextView
    private lateinit var toggle: Button
    private var imageCapture: ImageCapture? = null
    private val io = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    private val tick = Runnable { runTick() }
    private var running = true
    @Volatile private var inFlight = false
    private var previous = ""
    private var failures = 0

    private val camPermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (granted) startCamera() else speaker.speak(getString(R.string.describe_need_camera))
        }

    private val locPermission =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
            if (result.values.any { it }) whereAmI() else speaker.speak(getString(R.string.need_location))
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        setContentView(R.layout.activity_walk)
        preview = findViewById(R.id.preview)
        status = findViewById(R.id.status)
        toggle = findViewById(R.id.btnToggle)
        speaker = Speaker(this)
        toggle.setOnClickListener { toggleRunning() }
        findViewById<View>(R.id.btnWhere).setOnClickListener { whereAmI() }
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) ==
            PackageManager.PERMISSION_GRANTED
        ) {
            startCamera()
        } else {
            camPermission.launch(Manifest.permission.CAMERA)
        }
    }

    private fun startCamera() {
        val future = ProcessCameraProvider.getInstance(this)
        future.addListener({
            try {
                val provider = future.get()
                val previewUseCase = Preview.Builder().build()
                previewUseCase.setSurfaceProvider(preview.surfaceProvider)
                val capture = ImageCapture.Builder()
                    .setCaptureMode(ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY)
                    .build()
                provider.unbindAll()
                provider.bindToLifecycle(this, CameraSelector.DEFAULT_BACK_CAMERA, previewUseCase, capture)
                imageCapture = capture
                speaker.speak(getString(R.string.walk_start))
                schedule(4000)
            } catch (e: Exception) {
                speaker.speak(getString(R.string.camera_error))
            }
        }, ContextCompat.getMainExecutor(this))
    }

    private fun schedule(ms: Long) {
        main.removeCallbacks(tick)
        if (running) main.postDelayed(tick, ms)
    }

    private fun runTick() {
        if (!running) return
        val ic = imageCapture
        if (ic == null || inFlight) {
            schedule(1000)
            return
        }
        val key = Prefs.apiKey(this)
        if (key.isEmpty()) {
            running = false
            updateToggle()
            speaker.speak(getString(R.string.describe_no_key))
            return
        }
        inFlight = true
        val prompt = getString(R.string.walk_prompt, if (previous.isEmpty()) "-" else previous)
        ic.takePicture(io, object : ImageCapture.OnImageCapturedCallback() {
            override fun onCaptureSuccess(image: ImageProxy) {
                val outcome: Result<String> = try {
                    ClaudeVision.describe(key, ImageUtil.toBase64(image, 768), prompt, 150)
                } catch (e: Exception) {
                    Result.failure(e)
                }
                runOnUiThread {
                    inFlight = false
                    if (!isDestroyed) {
                        handleResult(outcome)
                        schedule(INTERVAL_MS)
                    }
                }
            }

            override fun onError(exception: ImageCaptureException) {
                runOnUiThread {
                    inFlight = false
                    schedule(2000)
                }
            }
        })
    }

    private fun isOk(text: String): Boolean =
        text.trimEnd('.', '!', ' ').equals(getString(R.string.walk_ok_word), ignoreCase = true)

    private fun handleResult(outcome: Result<String>) {
        outcome.onSuccess { raw ->
            failures = 0
            val text = raw.trim()
            if (text.isEmpty() || isOk(text)) return@onSuccess
            status.text = text
            val hazard = text.startsWith(getString(R.string.walk_hazard_word), ignoreCase = true)
            // A hazard always interrupts; ordinary descriptions never cut off speech in progress.
            if (hazard || !speaker.isSpeaking()) {
                previous = text
                speaker.speak(text)
            }
        }.onFailure { e ->
            failures++
            if (e is ApiException && (e.code == 401 || e.code == 403)) {
                running = false
                updateToggle()
            }
            if (failures == 1 || failures % 5 == 0 || !running) speaker.speak(getString(apiErrorRes(e)))
        }
    }

    private fun updateToggle() {
        toggle.setText(if (running) R.string.btn_pause else R.string.btn_resume)
    }

    private fun toggleRunning() {
        running = !running
        updateToggle()
        if (running) {
            speaker.speak(getString(R.string.walk_resumed))
            schedule(1500)
        } else {
            main.removeCallbacks(tick)
            speaker.speak(getString(R.string.walk_paused))
        }
    }

    private fun whereAmI() {
        if (!LocationHelper.hasPermission(this)) {
            locPermission.launch(
                arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
            )
            return
        }
        speaker.speak(getString(R.string.where_locating))
        PlaceInfo.describe(this) { text ->
            if (!isDestroyed) {
                status.text = text
                speaker.speak(text)
            }
        }
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        return when (keyCode) {
            KeyEvent.KEYCODE_VOLUME_UP -> { whereAmI(); true }
            KeyEvent.KEYCODE_VOLUME_DOWN -> { toggleRunning(); true }
            else -> super.onKeyDown(keyCode, event)
        }
    }

    override fun onStart() {
        super.onStart()
        if (running) schedule(1500)
    }

    override fun onStop() {
        main.removeCallbacks(tick)
        speaker.stop()
        super.onStop()
    }

    override fun onDestroy() {
        speaker.shutdown()
        io.shutdown()
        super.onDestroy()
    }

    private companion object {
        const val INTERVAL_MS = 4000L
    }
}

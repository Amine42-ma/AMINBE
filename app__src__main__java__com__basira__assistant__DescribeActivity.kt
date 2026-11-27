package com.basira.assistant

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Matrix
import android.os.Bundle
import android.util.Base64
import android.view.KeyEvent
import android.view.View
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
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.concurrent.Executors

class DescribeActivity : AppCompatActivity() {
    private lateinit var speaker: Speaker
    private lateinit var preview: PreviewView
    private lateinit var result: TextView
    private var imageCapture: ImageCapture? = null
    private val io = Executors.newSingleThreadExecutor()
    @Volatile private var busy = false
    private var lastDescription = ""

    private val camPermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (granted) startCamera() else say(getString(R.string.describe_need_camera))
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_describe)
        preview = findViewById(R.id.preview)
        result = findViewById(R.id.result)
        speaker = Speaker(this)
        findViewById<View>(R.id.btnCapture).setOnClickListener { capture() }
        findViewById<View>(R.id.btnRepeat).setOnClickListener { repeatLast() }
        preview.setOnClickListener { capture() }
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) ==
            PackageManager.PERMISSION_GRANTED
        ) {
            startCamera()
        } else {
            camPermission.launch(Manifest.permission.CAMERA)
        }
    }

    private fun say(text: String) {
        result.text = text
        speaker.speak(text)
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
                say(getString(R.string.describe_ready))
            } catch (e: Exception) {
                say(getString(R.string.camera_error))
            }
        }, ContextCompat.getMainExecutor(this))
    }

    private fun capture() {
        val ic = imageCapture ?: return
        if (busy) return
        val key = Prefs.apiKey(this)
        if (key.isEmpty()) {
            say(getString(R.string.describe_no_key))
            return
        }
        busy = true
        say(getString(R.string.describe_analyzing))
        val prompt = getString(R.string.describe_prompt)
        ic.takePicture(io, object : ImageCapture.OnImageCapturedCallback() {
            override fun onCaptureSuccess(image: ImageProxy) {
                val outcome: Result<String> = try {
                    ClaudeVision.describe(key, ImageUtil.toBase64(image, 1024), prompt)
                } catch (e: Exception) {
                    Result.failure(e)
                }
                runOnUiThread {
                    busy = false
                    finishWith(outcome)
                }
            }

            override fun onError(exception: ImageCaptureException) {
                runOnUiThread {
                    busy = false
                    say(getString(R.string.camera_error))
                }
            }
        })
    }

    private fun finishWith(outcome: Result<String>) {
        outcome.onSuccess { text ->
            if (text.isBlank()) {
                say(getString(R.string.describe_nothing))
            } else {
                lastDescription = text
                say(text)
            }
        }.onFailure { e ->
            val msg = when {
                e is ApiException && (e.code == 401 || e.code == 403) -> R.string.err_key
                e is ApiException && e.code == 429 -> R.string.err_busy
                e is IOException -> R.string.err_network
                else -> R.string.err_generic
            }
            say(getString(msg))
        }
    }

    private fun repeatLast() {
        if (lastDescription.isNotEmpty()) say(lastDescription)
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        if (keyCode == KeyEvent.KEYCODE_VOLUME_DOWN || keyCode == KeyEvent.KEYCODE_VOLUME_UP) {
            capture()
            return true
        }
        return super.onKeyDown(keyCode, event)
    }

    override fun onStop() {
        speaker.stop()
        super.onStop()
    }

    override fun onDestroy() {
        speaker.shutdown()
        io.shutdown()
        super.onDestroy()
    }
}

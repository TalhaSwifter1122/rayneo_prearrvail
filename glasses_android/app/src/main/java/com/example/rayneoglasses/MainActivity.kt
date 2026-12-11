package com.example.rayneoglasses

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.content.BroadcastReceiver
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.SurfaceTexture
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.res.ColorStateList
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureRequest
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.speech.tts.TextToSpeech
import android.util.Log
import android.view.Gravity
import android.view.Surface
import android.view.TextureView
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import com.vuzix.sdk.speechrecognitionservice.VuzixSpeechClient
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.util.Locale
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Android smart-glasses proof of concept.
 * Uses Android Camera2 + standard Android networking/TTS, with Vuzix speech
 * recognition for hands-free controls. ARDK-specific spatial rendering is
 * intentionally a later integration; this app shows a 2D status overlay.
 */
class MainActivity : Activity(), TextureView.SurfaceTextureListener, TextToSpeech.OnInitListener {
    private val http = OkHttpClient.Builder().connectTimeout(10, TimeUnit.SECONDS).readTimeout(20, TimeUnit.SECONDS).build()
    private lateinit var preview: TextureView
    private lateinit var detectionOverlay: DetectionOverlayView
    private lateinit var status: TextView
    private lateinit var urlInput: EditText
    private lateinit var startButton: Button
    private lateinit var enrollButton: Button
    private lateinit var clearTargetButton: Button
    private lateinit var voiceButton: Button
    private lateinit var voiceStatus: TextView
    private var camera: CameraDevice? = null
    private var session: CameraCaptureSession? = null
    private var cameraThread: HandlerThread? = null
    private var cameraHandler: Handler? = null
    private var streaming = false
    private var lastUpload = 0L
    private var socket: WebSocket? = null
    private var tts: TextToSpeech? = null
    private var ttsReady = false
    private var lastTargetAlertAt = 0L
    private var targetEnrolled = false
    private var appResumed = false
    private var voiceEnabled = true
    private var voiceListening = false
    private var voiceCommandsConfigured = false
    private var voiceReceiverRegistered = false
    private var originalRecognizerEnabled: Boolean? = null
    private var speechClient: VuzixSpeechClient? = null
    private var voiceReceiver: BroadcastReceiver? = null
    private val uploadInFlight = AtomicBoolean(false)
    private val uploadIntervalMs = 1000L
    private val voiceHandler by lazy { Handler(mainLooper) }
    private val voicePhrases = listOf(
        "enroll target" to "enroll_target",
        "start matching" to "start_matching",
        "start detection" to "start_matching",
        "stop matching" to "stop_matching",
        "stop detection" to "stop_matching",
        "clear target" to "clear_target",
        "voice commands off" to "voice_commands_off",
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.decorView.setBackgroundColor(Color.rgb(5, 10, 18))
        tts = TextToSpeech(this, this)
        buildUi()
        preview.surfaceTextureListener = this
        requestRequiredPermissions()
    }

    private fun buildUi() {
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(22, 18, 22, 18); gravity = Gravity.CENTER }
        val title = TextView(this).apply { text = "TARGET MATCHING"; textSize = 20f; setTextColor(Color.WHITE); gravity = Gravity.CENTER }
        voiceStatus = TextView(this).apply { textSize = 10f; gravity = Gravity.CENTER_VERTICAL or Gravity.END }
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(title, LinearLayout.LayoutParams(0, -2, 1f))
            addView(voiceStatus, LinearLayout.LayoutParams(-2, -2))
        }
        val savedBackendUrl = getPreferences(MODE_PRIVATE).getString("backend_url", "http://192.168.1.100:8000")
        urlInput = EditText(this).apply { setText(savedBackendUrl); hint = "Backend URL"; setTextColor(Color.WHITE); setHintTextColor(0xFF9AA4B2.toInt()); setSingleLine(true) }
        status = TextView(this).apply { text = "Say enroll target, start matching, stop matching, or clear target"; textSize = 14f; setTextColor(0xFF58D6B0.toInt()); gravity = Gravity.CENTER; setPadding(0, 10, 0, 10) }
        preview = TextureView(this)
        detectionOverlay = DetectionOverlayView(this)
        val cameraPreview = FrameLayout(this).apply {
            addView(preview, FrameLayout.LayoutParams(-1, -1))
            addView(detectionOverlay, FrameLayout.LayoutParams(-1, -1))
        }
        enrollButton = Button(this).apply {
            text = "ENROLL"
            setTextSize(10f)
            setOnClickListener { enrollTarget() }
        }
        startButton = Button(this).apply {
            text = "START"
            setTextSize(10f)
            setOnClickListener { if (streaming) stopDetection() else startDetection() }
        }
        clearTargetButton = Button(this).apply {
            text = "CLEAR"
            setTextSize(10f)
            setOnClickListener { clearTarget() }
        }
        voiceButton = Button(this).apply {
            text = "VOICE OFF"
            setTextSize(10f)
            setOnClickListener { toggleVoiceCommands() }
        }
        val actions = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            addView(enrollButton, LinearLayout.LayoutParams(0, -2, 1f))
            addView(startButton, LinearLayout.LayoutParams(0, -2, 1f))
            addView(clearTargetButton, LinearLayout.LayoutParams(0, -2, 1f))
            addView(voiceButton, LinearLayout.LayoutParams(0, -2, 1f))
        }
        root.addView(header)
        root.addView(urlInput)
        root.addView(status)
        root.addView(actions)
        root.addView(cameraPreview, LinearLayout.LayoutParams(-1, 160))
        setContentView(root)
        updateVoiceUi()
        updateButtonStyles()
    }

    private fun requestRequiredPermissions() {
        val missing = mutableListOf<String>()
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            missing.add(Manifest.permission.CAMERA)
        }
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            missing.add(Manifest.permission.RECORD_AUDIO)
        }
        if (missing.isNotEmpty()) ActivityCompat.requestPermissions(this, missing.toTypedArray(), 100)
    }

    private fun updateButtonStyles() {
        if (!::startButton.isInitialized) return
        enrollButton.text = if (targetEnrolled) "ENROLLED" else "ENROLL"
        startButton.text = if (streaming) "STOP" else "START"
        voiceButton.text = if (voiceEnabled && voiceListening) "VOICE ON" else "VOICE OFF"
        styleButton(enrollButton, targetEnrolled)
        styleButton(startButton, streaming)
        styleButton(clearTargetButton, targetEnrolled, destructive = true)
        styleButton(voiceButton, voiceEnabled && voiceListening)
    }

    private fun styleButton(button: Button, active: Boolean, destructive: Boolean = false) {
        val color = when {
            active -> Color.rgb(20, 132, 103)
            destructive -> Color.rgb(170, 55, 55)
            else -> Color.LTGRAY
        }
        button.backgroundTintList = ColorStateList.valueOf(color)
        button.setTextColor(if (active || destructive) Color.WHITE else Color.BLACK)
    }

    private fun updateVoiceUi(message: String? = null) {
        if (!::voiceStatus.isInitialized) return
        voiceButton.text = if (voiceEnabled && voiceListening) "VOICE ON" else "VOICE OFF"
        voiceStatus.text = if (voiceEnabled && voiceListening) "MIC ON" else "MIC OFF"
        voiceStatus.setTextColor(if (voiceEnabled && voiceListening) 0xFF58D6B0.toInt() else Color.LTGRAY)
        if (message != null) status.text = message
        updateButtonStyles()
    }

    override fun onResume() {
        super.onResume()
        appResumed = true
        if (voiceEnabled) startVoiceRecognition()
    }

    private fun startVoiceRecognition() {
        if (!appResumed || !voiceEnabled) return
        if (voiceListening) return
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            voiceStatus.text = "MIC PERMISSION NEEDED"
            voiceStatus.setTextColor(Color.RED)
            return
        }
        if (!configureVoiceCommands()) return
        try {
            voiceHandler.removeCallbacksAndMessages(null)
            VuzixSpeechClient.TriggerVoiceAudio(this, true)
            voiceListening = true
            updateVoiceUi()
        } catch (e: Exception) {
            voiceListening = false
            updateVoiceUi("Voice start failed: ${e.message ?: "unknown error"}")
        }
    }

    private fun configureVoiceCommands(): Boolean {
        if (voiceCommandsConfigured) return true
        return try {
            val client = VuzixSpeechClient(this)
            val receiver = object : BroadcastReceiver() {
                override fun onReceive(context: Context?, intent: Intent?) {
                    if (intent == null) return
                    val phrase = intent.getStringExtra(VuzixSpeechClient.PHRASE_STRING_EXTRA)
                    if (phrase != null) {
                        runOnUiThread { handleVoiceCommand(phrase) }
                    } else if (intent.hasExtra(VuzixSpeechClient.RECOGNIZER_ACTIVE_BOOL_EXTRA)) {
                        val active = intent.getBooleanExtra(VuzixSpeechClient.RECOGNIZER_ACTIVE_BOOL_EXTRA, false)
                        runOnUiThread {
                            voiceListening = active && voiceEnabled
                            updateVoiceUi()
                        }
                        if (!active && voiceEnabled && appResumed) {
                            voiceHandler.postDelayed({
                                if (voiceEnabled && appResumed && !voiceListening) startVoiceRecognition()
                            }, 750L)
                        }
                    }
                }
            }
            voiceReceiver = receiver
            val filter = IntentFilter(VuzixSpeechClient.ACTION_VOICE_COMMAND)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                registerReceiver(receiver, filter, Context.RECEIVER_EXPORTED)
            } else {
                registerReceiver(receiver, filter)
            }
            voiceReceiverRegistered = true

            originalRecognizerEnabled = VuzixSpeechClient.isRecognizerEnabled(this)
            voicePhrases.forEach { (phrase, substitution) -> client.insertPhrase(phrase, substitution) }
            if (originalRecognizerEnabled == false) VuzixSpeechClient.EnableRecognizer(this, true)
            speechClient = client
            voiceCommandsConfigured = true
            true
        } catch (e: Exception) {
            unregisterVoiceReceiver()
            updateVoiceUi("Voice setup failed: ${e.message ?: "unknown error"}")
            false
        } catch (e: LinkageError) {
            unregisterVoiceReceiver()
            updateVoiceUi("Vuzix voice service unavailable")
            false
        }
    }

    private fun handleVoiceCommand(command: String) {
        when (command) {
            "enroll_target" -> {
                if (streaming) stopDetection()
                enrollTarget()
            }
            "start_matching" -> startDetection()
            "stop_matching" -> stopDetection()
            "clear_target" -> clearTarget()
            "voice_commands_off" -> {
                voiceEnabled = false
                stopVoiceRecognition()
                updateVoiceUi("Voice commands off")
            }
        }
    }

    private fun toggleVoiceCommands() {
        voiceEnabled = !voiceEnabled
        if (voiceEnabled) {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                ActivityCompat.requestPermissions(this, arrayOf(Manifest.permission.RECORD_AUDIO), 100)
            } else {
                startVoiceRecognition()
            }
        } else {
            stopVoiceRecognition()
            updateVoiceUi("Voice commands off")
        }
    }

    private fun stopVoiceRecognition() {
        voiceHandler.removeCallbacksAndMessages(null)
        if (voiceListening) {
            try {
                VuzixSpeechClient.TriggerVoiceAudio(this, false)
            } catch (e: Exception) {
                Log.e("TargetMatching", "Unable to stop Vuzix voice recognition", e)
            }
        }
        voiceListening = false
        updateVoiceUi()
    }

    private fun unregisterVoiceReceiver() {
        if (voiceReceiverRegistered) {
            voiceReceiver?.let { unregisterReceiver(it) }
        }
        voiceReceiverRegistered = false
        voiceReceiver = null
    }

    private fun releaseVoiceCommands() {
        stopVoiceRecognition()
        if (voiceCommandsConfigured) {
            voicePhrases.forEach { (phrase, _) ->
                try {
                    speechClient?.deletePhrase(phrase)
                } catch (e: Exception) {
                    Log.e("TargetMatching", "Unable to remove voice phrase: $phrase", e)
                }
            }
            originalRecognizerEnabled?.let { wasEnabled ->
                try {
                    VuzixSpeechClient.EnableRecognizer(this, wasEnabled)
                } catch (e: Exception) {
                    Log.e("TargetMatching", "Unable to restore Vuzix recognizer state", e)
                }
            }
        }
        unregisterVoiceReceiver()
        speechClient = null
        voiceCommandsConfigured = false
    }

    override fun onInit(result: Int) { ttsReady = result == TextToSpeech.SUCCESS; if (ttsReady) tts?.language = Locale.US }

    override fun onSurfaceTextureAvailable(surface: SurfaceTexture, width: Int, height: Int) {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) openCamera()
    }
    override fun onSurfaceTextureSizeChanged(surface: SurfaceTexture, width: Int, height: Int) {}
    override fun onSurfaceTextureDestroyed(surface: SurfaceTexture): Boolean { closeCamera(); return true }
    override fun onSurfaceTextureUpdated(surface: SurfaceTexture) {
        if (!streaming) return
        val now = System.currentTimeMillis()
        if (now - lastUpload < uploadIntervalMs) return
        lastUpload = now
        val bitmap = preview.getBitmap(1280, 720) ?: return
        if (!uploadInFlight.compareAndSet(false, true)) {
            bitmap.recycle()
            return
        }
        Thread {
            try {
                uploadFrame(bitmap)
            } finally {
                bitmap.recycle()
                uploadInFlight.set(false)
            }
        }.start()
    }

    @SuppressLint("MissingPermission")
    private fun openCamera() {
        try {
            cameraThread = HandlerThread("GlassesCamera").also { it.start() }
            cameraHandler = Handler(cameraThread!!.looper)
            val manager = getSystemService(CAMERA_SERVICE) as CameraManager
            val id = manager.cameraIdList.firstOrNull { manager.getCameraCharacteristics(it).get(android.hardware.camera2.CameraCharacteristics.LENS_FACING) == android.hardware.camera2.CameraCharacteristics.LENS_FACING_BACK }
                ?: manager.cameraIdList.first()
            manager.openCamera(id, object : CameraDevice.StateCallback() {
                override fun onOpened(device: CameraDevice) { camera = device; createPreviewSession() }
                override fun onDisconnected(device: CameraDevice) { device.close(); camera = null; runOnUiThread { status.text = "Camera disconnected" } }
                override fun onError(device: CameraDevice, error: Int) { device.close(); camera = null; runOnUiThread { status.text = "Camera error: $error" } }
            }, cameraHandler)
        } catch (e: Exception) { status.text = "Camera unavailable: ${e.message}" }
    }

    private fun createPreviewSession() {
        val texture = preview.surfaceTexture ?: return
        texture.setDefaultBufferSize(1280, 720)
        val surface = Surface(texture)
        val device = camera ?: return
        try {
            val request = device.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW).apply { addTarget(surface); set(CaptureRequest.CONTROL_MODE, CaptureRequest.CONTROL_MODE_AUTO) }
            device.createCaptureSession(listOf(surface), object : CameraCaptureSession.StateCallback() {
                override fun onConfigured(s: CameraCaptureSession) { session = s; try { s.setRepeatingRequest(request.build(), null, cameraHandler) } catch (_: Exception) {} }
                override fun onConfigureFailed(s: CameraCaptureSession) { runOnUiThread { status.text = "Camera preview configuration failed" } }
            }, cameraHandler)
        } catch (e: Exception) { status.text = "Preview error: ${e.message}" }
    }

    private fun startDetection() {
        if (streaming) {
            status.text = "Matching is already active"
            return
        }
        val base = urlInput.text.toString().trim().trimEnd('/')
        if (!base.startsWith("http://") && !base.startsWith("https://")) { status.text = "Enter a valid http(s) backend URL"; return }
        streaming = true
        startButton.text = "STOP"
        status.text = "Matching active — uploading one frame/second"
        updateButtonStyles()
        val wsUrl = base.replaceFirst("https://", "wss://").replaceFirst("http://", "ws://") + "/ws/glasses"
        val request = Request.Builder().url(wsUrl).build()
        socket = http.newWebSocket(request, object : WebSocketListener() {
            override fun onMessage(webSocket: WebSocket, text: String) { handleEvent(text) }
            override fun onFailure(webSocket: WebSocket, t: Throwable, response: okhttp3.Response?) { runOnUiThread { status.text = "Event socket: ${t.message}" } }
        })
    }

    private fun enrollTarget() {
        if (streaming) {
            status.text = "Stop matching before enrolling a target"
            return
        }
        val base = urlInput.text.toString().trim().trimEnd('/')
        if (!base.startsWith("http://") && !base.startsWith("https://")) {
            status.text = "Enter a valid http(s) backend URL"
            return
        }
        val bitmap = preview.getBitmap(1280, 720)
        if (bitmap == null) {
            status.text = "Camera preview is not ready"
            return
        }
        status.text = "Enrolling — keep one consenting face in view"
        Thread {
            try {
                val out = ByteArrayOutputStream()
                bitmap.compress(Bitmap.CompressFormat.JPEG, 85, out)
                val body = MultipartBody.Builder().setType(MultipartBody.FORM)
                    .addFormDataPart("frame", "target-${System.currentTimeMillis()}.jpg", out.toByteArray().toRequestBody("image/jpeg".toMediaType()))
                    .build()
                val request = Request.Builder().url("$base/api/target/enroll").post(body).build()
                http.newCall(request).execute().use { response ->
                    if (!response.isSuccessful) throw IllegalStateException("HTTP ${response.code}")
                }
                runOnUiThread {
                    targetEnrolled = true
                    status.text = "Target enrolled — start matching"
                    updateButtonStyles()
                }
            } catch (e: Exception) {
                runOnUiThread { status.text = "Enrollment failed: ${e.message ?: "unknown error"}" }
            } finally {
                bitmap.recycle()
            }
        }.start()
    }

    private fun clearTarget() {
        if (streaming) stopDetection()
        val base = urlInput.text.toString().trim().trimEnd('/')
        if (!base.startsWith("http://") && !base.startsWith("https://")) {
            status.text = "Enter a valid http(s) backend URL"
            return
        }
        Thread {
            try {
                val request = Request.Builder().url("$base/api/target").delete().build()
                http.newCall(request).execute().use { response ->
                    if (!response.isSuccessful) throw IllegalStateException("HTTP ${response.code}")
                }
                runOnUiThread {
                    targetEnrolled = false
                    detectionOverlay.setBoxes(emptyList())
                    status.text = "Enrolled target cleared"
                    updateButtonStyles()
                }
            } catch (e: Exception) {
                runOnUiThread { status.text = "Clear target failed: ${e.message ?: "unknown error"}" }
            }
        }.start()
    }

    private fun uploadFrame(bitmap: Bitmap) {
        if (!streaming) return
        try {
            val out = ByteArrayOutputStream()
            bitmap.compress(Bitmap.CompressFormat.JPEG, 65, out)
            val body = MultipartBody.Builder().setType(MultipartBody.FORM)
                .addFormDataPart("frame", "glasses-${System.currentTimeMillis()}.jpg", out.toByteArray().toRequestBody("image/jpeg".toMediaType()))
                .build()
            val base = urlInput.text.toString().trim().trimEnd('/')
            val request = Request.Builder().url("$base/api/frame").post(body).build()
            http.newCall(request).execute().use { response ->
                if (!response.isSuccessful) runOnUiThread { status.text = "Frame upload failed: HTTP ${response.code}" }
            }
        } catch (e: Exception) { runOnUiThread { status.text = "Upload error: ${e.message}" } }
    }

    private fun handleEvent(raw: String) {
        try {
            val json = JSONObject(raw)
            when (json.optString("event")) {
                "person_detection" -> {
                    val boxes = parseDetectionBoxes(json)
                    val enrolled = json.optBoolean("target_enrolled", false)
                    runOnUiThread {
                        targetEnrolled = enrolled
                        detectionOverlay.setBoxes(boxes)
                        status.text = if (boxes.isEmpty()) {
                            if (enrolled) "Searching for enrolled target" else "Enroll a target first"
                        } else {
                            if (enrolled) "PERSON DETECTED (${boxes.size})" else "Person detected — enroll target"
                        }
                        updateButtonStyles()
                    }
                }
                "target_matched" -> {
                    val name = json.optString("name", "target")
                    val similarity = json.optDouble("similarity", json.optDouble("confidence", 0.0))
                    runOnUiThread {
                        targetEnrolled = true
                        if (json.has("box")) {
                            detectionOverlay.setBoxes(listOf(parseDetectionBox(json.getJSONObject("box"))))
                        }
                        status.text = "MATCH: $name (${(similarity * 100).toInt()}% similarity)"
                        val now = System.currentTimeMillis()
                        if (ttsReady && now - lastTargetAlertAt >= 10000L) {
                            tts?.speak("Target matched. $name", TextToSpeech.QUEUE_FLUSH, null, "target-match")
                            lastTargetAlertAt = now
                        }
                        updateButtonStyles()
                    }
                }
                "target_enrolled" -> runOnUiThread {
                    targetEnrolled = true
                    status.text = "Target enrolled — start matching"
                    updateButtonStyles()
                }
                "target_cleared" -> runOnUiThread {
                    targetEnrolled = false
                    detectionOverlay.setBoxes(emptyList())
                    status.text = "Enrolled target cleared"
                    updateButtonStyles()
                }
                "status" -> runOnUiThread { status.text = json.optString("message", "Connected") }
            }
        } catch (e: Exception) {
            runOnUiThread { status.text = "Invalid event: ${e.message ?: "unknown error"}" }
        }
    }

    private fun parseDetectionBoxes(event: JSONObject): List<RectF> {
        val detections = event.getJSONArray("detections")
        val boxes = mutableListOf<RectF>()
        for (index in 0 until detections.length()) {
            boxes.add(parseDetectionBox(detections.getJSONObject(index).getJSONObject("box")))
        }
        return boxes
    }

    private fun parseDetectionBox(box: JSONObject): RectF {
        val x = box.getDouble("x").toFloat()
        val y = box.getDouble("y").toFloat()
        val width = box.getDouble("width").toFloat()
        val height = box.getDouble("height").toFloat()
        if (!x.isFinite() || !y.isFinite() || !width.isFinite() || !height.isFinite() ||
            x < 0f || y < 0f || width <= 0f || height <= 0f ||
            x + width > 1f || y + height > 1f
        ) {
            throw IllegalArgumentException("Invalid face bounding box")
        }
        return RectF(x, y, x + width, y + height)
    }

    private fun stopDetection() {
        streaming = false
        socket?.close(1000, "Stopped by user")
        socket = null
        detectionOverlay.setBoxes(emptyList())
        startButton.text = "START"
        status.text = "Matching stopped"
        updateButtonStyles()
    }

    private fun closeCamera() {
        try { session?.close(); camera?.close() } catch (_: Exception) {}
        session = null; camera = null
        cameraThread?.quitSafely(); cameraThread = null; cameraHandler = null
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode != 100) return
        val cameraGranted = ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
        val audioGranted = ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        if (cameraGranted && preview.isAvailable && camera == null) openCamera()
        if (audioGranted && appResumed && voiceEnabled) {
            startVoiceRecognition()
        } else if (!audioGranted) {
            voiceEnabled = false
            updateVoiceUi("Microphone permission denied")
        }
    }

    override fun onPause() {
        appResumed = false
        stopVoiceRecognition()
        if (::urlInput.isInitialized) {
            getPreferences(MODE_PRIVATE).edit().putString("backend_url", urlInput.text.toString()).apply()
        }
        super.onPause()
    }

    override fun onDestroy() {
        stopDetection()
        releaseVoiceCommands()
        closeCamera()
        tts?.stop()
        tts?.shutdown()
        http.dispatcher.executorService.shutdown()
        super.onDestroy()
    }
}

private class DetectionOverlayView(context: Context) : View(context) {
    private var boxes: List<RectF> = emptyList()
    private val boxPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.GREEN
        style = Paint.Style.STROKE
        strokeWidth = 4f
    }
    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.GREEN
        textSize = 22f
        style = Paint.Style.FILL
    }

    fun setBoxes(boxes: List<RectF>) {
        this.boxes = boxes
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        for (box in boxes) {
            val bounds = RectF(
                box.left * width,
                box.top * height,
                box.right * width,
                box.bottom * height,
            )
            canvas.drawRect(bounds, boxPaint)
            canvas.drawText("Person", bounds.left, (bounds.top - 8f).coerceAtLeast(22f), labelPaint)
        }
    }
}

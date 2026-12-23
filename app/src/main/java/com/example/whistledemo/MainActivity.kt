package com.example.whistledemo

import android.Manifest
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.view.Gravity
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import com.cactus.CactusContextInitializer
import com.cactus.CactusInitParams
import com.cactus.CactusSTT
import com.cactus.CactusTranscriptionParams
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.Locale

class MainActivity : AppCompatActivity() {
    private var isRecording = false
    private var recorder: AudioRecord? = null
    private var audioStream = ByteArrayOutputStream()
    private val stt = CactusSTT()
    private val activityScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private lateinit var tts: TextToSpeech
    private lateinit var statusText: TextView
    private lateinit var btn: Button

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        btn = Button(this).apply { text = "Loading Whistle..."; isEnabled = false }
        statusText = TextView(this).apply { text = "Initializing model..."; textSize = 20f; setPadding(0, 40, 0, 0) }
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(48, 48, 48, 48)
            addView(btn)
            addView(statusText)
        }
        setContentView(layout)

        ActivityCompat.requestPermissions(this, arrayOf(Manifest.permission.RECORD_AUDIO), 1)
        tts = TextToSpeech(this) { if (it == TextToSpeech.SUCCESS) tts.language = Locale.US }

        CactusContextInitializer.initialize(this)

        activityScope.launch {
            try {
                withContext(Dispatchers.IO) {
                    // Place whistle.cact in Cactus's local models directory so it never triggers a download
                    val modelsDir = File(filesDir, "models").apply { mkdirs() }
                    val whistleDir = File(modelsDir, "whistle").apply { mkdirs() }
                    val targetFile1 = File(modelsDir, "whistle.cact")
                    val targetFile2 = File(whistleDir, "whistle.cact")

                    if (!targetFile1.exists() || targetFile1.length() == 0L) {
                        assets.open("whistle.cact").use { input ->
                            targetFile1.outputStream().use { output -> input.copyTo(output) }
                        }
                    }
                    if (!targetFile2.exists() || targetFile2.length() == 0L) {
                        targetFile1.copyTo(targetFile2, overwrite = true)
                    }

                    stt.initializeModel(CactusInitParams(model = "whistle"))
                }
                btn.text = "Start Listening"
                btn.isEnabled = true
                statusText.text = "Tap button & speak"
            } catch (e: Exception) {
                statusText.text = android.util.Log.getStackTraceString(e)
            }
        }

        btn.setOnClickListener {
            if (!isRecording) startListening() else stopAndSpeak()
        }
    }

    private fun startListening() {
        if (ActivityCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) return
        val sampleRate = 16000
        val bufSize = AudioRecord.getMinBufferSize(sampleRate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        recorder = AudioRecord(MediaRecorder.AudioSource.MIC, sampleRate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, bufSize)
        audioStream = ByteArrayOutputStream()
        isRecording = true
        btn.text = "Stop Listening"
        statusText.text = "Listening..."
        recorder?.startRecording()

        Thread {
            val buffer = ByteArray(bufSize)
            while (isRecording) {
                val read = recorder?.read(buffer, 0, buffer.size) ?: 0
                if (read > 0) audioStream.write(buffer, 0, read)
            }
        }.start()
    }

    private fun stopAndSpeak() {
        isRecording = false
        recorder?.stop()
        recorder?.release()
        recorder = null
        btn.text = "Transcribing..."
        btn.isEnabled = false

        val pcmData = audioStream.toByteArray()
        activityScope.launch {
            val spoken = try {
                withContext(Dispatchers.IO) {
                    val result = stt.transcribe(
                        params = CactusTranscriptionParams(),
                        audioBuffer = pcmData
                    )
                    result?.text?.trim().takeUnless { it.isNullOrEmpty() } ?: "(No speech detected)"
                }
            } catch (e: Exception) {
                "Error: ${e.message}"
            }

            statusText.text = spoken
            btn.text = "Start Listening"
            btn.isEnabled = true
            tts.speak(spoken, TextToSpeech.QUEUE_FLUSH, null, "tts_id")
        }
    }

    override fun onDestroy() {
        activityScope.cancel()
        stt.reset()
        tts.shutdown()
        super.onDestroy()
    }
}

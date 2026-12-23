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
import com.cactus.*
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.Locale

class MainActivity : AppCompatActivity() {
    private var isRecording = false
    private var recorder: AudioRecord? = null
    private var audioStream = ByteArrayOutputStream()
    private var modelHandle: Long = 0L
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

        Thread {
            try {
                val modelFile = File(filesDir, "whistle.cact")
                if (!modelFile.exists() || modelFile.length() < 1_000_000L) {
                    assets.open("whistle.cact").use { input ->
                        modelFile.outputStream().use { output -> input.copyTo(output) }
                    }
                }
                modelHandle = cactusInit(modelFile.absolutePath, null, false)
                runOnUiThread {
                    if (modelHandle != 0L) {
                        btn.text = "Start Listening"
                        btn.isEnabled = true
                        statusText.text = "Tap button & speak"
                    } else {
                        statusText.text = "Failed to load whistle.cact"
                    }
                }
            } catch (e: Exception) {
                runOnUiThread { statusText.text = "Error: ${e.message}" }
            }
        }.start()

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
        Thread {
            val json = cactusTranscribe(modelHandle, null, null, null, null, pcmData)
            val spoken = JSONObject(json).optString("text", "(No speech detected)").trim()
            runOnUiThread {
                statusText.text = spoken
                btn.text = "Start Listening"
                btn.isEnabled = true
                tts.speak(spoken, TextToSpeech.QUEUE_FLUSH, null, "tts_id")
            }
        }.start()
    }

    override fun onDestroy() {
        if (modelHandle != 0L) cactusDestroy(modelHandle)
        tts.shutdown()
        super.onDestroy()
    }
}

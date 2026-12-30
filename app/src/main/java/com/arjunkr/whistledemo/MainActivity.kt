package com.arjunkr.whistledemo

import android.Manifest
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.view.Gravity
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Locale

class MainActivity : AppCompatActivity() {
    companion object {
        init {
            System.loadLibrary("whistle_jni")
        }
    }

    private external fun nativeLoad(data: ByteArray): Int
    private external fun nativeLastError(): String
    private external fun nativeTranscribe(pcm: FloatArray, keywords: String): String

    private var isRecording = false
    private var recorder: AudioRecord? = null
    private var audioStream = ByteArrayOutputStream()
    private lateinit var tts: TextToSpeech
    private lateinit var keywordInput: EditText
    private lateinit var statusText: TextView
    private lateinit var btn: Button

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        keywordInput = EditText(this).apply {
            hint = "[Optional] Keywords (e.g. Acsia, Rider, Banana)"
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                bottomMargin = 32
            }
        }

        btn = Button(this).apply {
            text = "Loading Whistle..."
            isEnabled = false
        }

        statusText = TextView(this).apply {
            text = "Initializing model..."
            textSize = 20f
            setPadding(0, 40, 0, 0)
        }

        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(48, 48, 48, 48)
            addView(keywordInput)
            addView(btn)
            addView(statusText)
        }
        setContentView(layout)

        ActivityCompat.requestPermissions(this, arrayOf(Manifest.permission.RECORD_AUDIO), 1)
        tts = TextToSpeech(this) { if (it == TextToSpeech.SUCCESS) tts.language = Locale.US }

        Thread {
            try {
                val modelBytes = assets.open("whistle.cact").use { it.readBytes() }
                val loadResult = nativeLoad(modelBytes)
                runOnUiThread {
                    if (loadResult >= 0) {
                        btn.text = "Start Listening"
                        btn.isEnabled = true
                        statusText.text = "Tap button & speak"
                    } else {
                        statusText.text = "Load failed (code $loadResult): ${nativeLastError()}"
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

        val formattedKeywords = keywordInput.text.toString()
            .split(",")
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .joinToString("\n")

        val pcmBytes = audioStream.toByteArray()
        Thread {
            val shortBuf = ByteBuffer.wrap(pcmBytes).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
            val floatPcm = FloatArray(shortBuf.remaining()) { shortBuf.get() / 32768.0f }

            val rawResult = nativeTranscribe(floatPcm, formattedKeywords).trim()
            val spoken = if (rawResult.startsWith("{")) {
                JSONObject(rawResult).optString("text", rawResult).trim()
            } else {
                rawResult
            }.ifEmpty { "(No speech detected)" }

            runOnUiThread {
                statusText.text = spoken
                btn.text = "Start Listening"
                btn.isEnabled = true
                tts.speak(spoken, TextToSpeech.QUEUE_FLUSH, null, "tts_id")
            }
        }.start()
    }

    override fun onDestroy() {
        tts.shutdown()
        super.onDestroy()
    }
}

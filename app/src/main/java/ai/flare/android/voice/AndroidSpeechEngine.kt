package ai.flare.android.voice

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import java.util.Locale

/**
 * Native Android SpeechRecognizer wrapper delivering N-best alternatives (up to 5)
 * into Flare's multilingual `SpeechGrounding` engine, plus optional TTS readout.
 *
 * Explicitly releases the microphone on `stopAndRelease()` and never records in the background.
 */
class AndroidSpeechEngine(
    private val context: Context,
    private val onPartialText: (String) -> Unit,
    private val onFinalResult: (primary: String, alternatives: List<String>) -> Unit,
    private val onError: (String) -> Unit
) {
    private var recognizer: SpeechRecognizer? = null
    private var tts: TextToSpeech? = null
    private var ttsReady: Boolean = false

    val isRecognitionAvailable: Boolean
        get() = SpeechRecognizer.isRecognitionAvailable(context)

    fun initTts() {
        if (tts != null) return
        tts = TextToSpeech(context.applicationContext) { status ->
            ttsReady = status == TextToSpeech.SUCCESS
            if (ttsReady) {
                tts?.language = Locale("en", "PK")
            }
        }
    }

    fun speak(text: String) {
        if (!ttsReady || text.isBlank()) return
        tts?.speak(text, TextToSpeech.QUEUE_FLUSH, null, "flare_reply")
    }

    fun stopSpeaking() {
        try {
            tts?.stop()
        } catch (_: Throwable) {
        }
    }

    fun startListening(languageTag: String = "ur-PK") {
        if (!isRecognitionAvailable) {
            onError("Android SpeechRecognizer is not available on this device.")
            return
        }
        stopListeningOnly()
        val sr = SpeechRecognizer.createSpeechRecognizer(context.applicationContext)
        sr.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) = Unit
            override fun onBeginningOfSpeech() = Unit
            override fun onRmsChanged(rmsdB: Float) = Unit
            override fun onBufferReceived(buffer: ByteArray?) = Unit
            override fun onEndOfSpeech() = Unit

            override fun onPartialResults(partialResults: Bundle?) {
                val partial = partialResults
                    ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                    ?.firstOrNull()
                    .orEmpty()
                if (partial.isNotBlank()) {
                    onPartialText(partial)
                }
            }

            override fun onResults(results: Bundle?) {
                val list = results
                    ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                    ?.map { it.trim() }
                    ?.filter { it.isNotEmpty() }
                    .orEmpty()
                if (list.isEmpty()) {
                    onError("Koi aawaz samajh nahi aayi. Dobara bolein.")
                } else {
                    onFinalResult(list.first(), list.drop(1))
                }
            }

            override fun onError(error: Int) {
                val msg = when (error) {
                    SpeechRecognizer.ERROR_AUDIO -> "Microphone audio error."
                    SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "Microphone permission required."
                    SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> "Network error during speech recognition."
                    SpeechRecognizer.ERROR_NO_MATCH -> "Aawaz clear nahi thi — dobara try karein."
                    SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "Koi speech detect nahi hui."
                    else -> "Speech recognition stopped (code $error)."
                }
                onError(msg)
            }

            override fun onEvent(eventType: Int, params: Bundle?) = Unit
        })

        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, languageTag)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, languageTag)
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            // Request up to 5 N-best recognition alternatives for SpeechGrounding!
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 5)
        }
        recognizer = sr
        sr.startListening(intent)
    }

    fun stopListeningOnly() {
        try {
            recognizer?.stopListening()
            recognizer?.cancel()
            recognizer?.destroy()
        } catch (_: Throwable) {
        } finally {
            recognizer = null
        }
    }

    /** Immediately release microphone & stop any active TTS playback. */
    fun stopAndRelease() {
        stopListeningOnly()
        stopSpeaking()
    }

    fun shutdown() {
        stopAndRelease()
        try {
            tts?.shutdown()
        } catch (_: Throwable) {
        } finally {
            tts = null
            ttsReady = false
        }
    }
}

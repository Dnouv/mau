package dev.mau.assistant.voice

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import java.util.Locale

/** Spoken replies (TextToSpeech) and push-to-talk input (SpeechRecognizer). No always-on listening. */
object Voice {
    private var tts: TextToSpeech? = null
    private var ready = false
    private val pending = ArrayDeque<String>()

    private val main = android.os.Handler(android.os.Looper.getMainLooper())

    fun speak(ctx: Context, text: String) { main.post { speakOnMain(ctx, text) } }

    private fun speakOnMain(ctx: Context, text: String) {
        val t = tts
        if (t == null) {
            pending.add(text)
            tts = TextToSpeech(ctx.applicationContext) { status ->
                ready = status == TextToSpeech.SUCCESS
                if (ready) {
                    tts?.language = Locale.getDefault()
                    while (pending.isNotEmpty()) tts?.speak(pending.removeFirst(), TextToSpeech.QUEUE_ADD, null, "mau")
                }
            }
            return
        }
        if (ready) t.speak(text, TextToSpeech.QUEUE_ADD, null, "mau") else pending.add(text)
    }

    fun stopSpeaking() { tts?.stop() }

    /** Starts one listening session; must be called on the main thread (Activity). */
    fun listen(ctx: Context, onPartial: (String) -> Unit, onResult: (String?) -> Unit): SpeechRecognizer? {
        if (!SpeechRecognizer.isRecognitionAvailable(ctx)) { onResult(null); return null }
        val sr = SpeechRecognizer.createSpeechRecognizer(ctx)
        sr.setRecognitionListener(object : RecognitionListener {
            override fun onResults(b: Bundle?) { onResult(b?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()); sr.destroy() }
            override fun onPartialResults(b: Bundle?) { b?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.let(onPartial) }
            override fun onError(error: Int) { onResult(null); sr.destroy() }
            override fun onReadyForSpeech(p: Bundle?) {}
            override fun onBeginningOfSpeech() {}
            override fun onRmsChanged(v: Float) {}
            override fun onBufferReceived(b: ByteArray?) {}
            override fun onEndOfSpeech() {}
            override fun onEvent(t: Int, p: Bundle?) {}
        })
        sr.startListening(Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, Locale.getDefault().toLanguageTag())
        })
        return sr
    }
}

package dev.learnlang.app

import android.content.Context
import android.speech.tts.TextToSpeech
import java.util.Locale

/**
 * Pronunciation with the phone's built-in text-to-speech (offline once the English voice is installed).
 * speak() returns false when no English voice is available, so the UI can tell the user how to add one.
 */
class Speaker(context: Context) {
    @Volatile private var ready = false
    @Volatile private var failed = false
    private var pending: String? = null

    private val tts: TextToSpeech = TextToSpeech(context.applicationContext) { status ->
        if (status == TextToSpeech.SUCCESS) {
            val result = tts.setLanguage(Locale.US)
            ready = result != TextToSpeech.LANG_MISSING_DATA && result != TextToSpeech.LANG_NOT_SUPPORTED
            failed = !ready
            if (ready) {
                tts.setSpeechRate(0.9f)
                pending?.let { say(it) }
            }
        } else {
            failed = true
        }
        pending = null
    }

    /** false = no usable English voice on this phone. */
    fun speak(text: String): Boolean {
        if (failed) return false
        if (!ready) { pending = text; return true }  // still starting up: speak as soon as it is ready
        say(text)
        return true
    }

    fun stop() {
        pending = null
        tts.stop()
    }

    fun listen(text: String, times: Int): Boolean {
        if (!ready) return false
        val offline = tts.voice?.takeIf { !it.isNetworkConnectionRequired }
            ?: tts.voices?.firstOrNull { it.locale.language == "en" && !it.isNetworkConnectionRequired }
            ?: return false
        if (tts.setVoice(offline) != TextToSpeech.SUCCESS) return false
        stop()
        repeat(times) { index ->
            if (index > 0) tts.playSilentUtterance(1200, TextToSpeech.QUEUE_ADD, "gap")
            if (tts.speak(text, TextToSpeech.QUEUE_ADD, null, "phrase-$index") == TextToSpeech.ERROR) return false
        }
        return true
    }

    private fun say(text: String) {
        tts.speak(text, TextToSpeech.QUEUE_FLUSH, null, "word")
    }
}

package dev.sysmoon.harbour.link

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.util.Log
import dev.sysmoon.harbour.core.Heard

/**
 * Listens for something to look for, with whatever the TV has for turning speech into words. Only from when it's asked
 * to until they've finished speaking. All of it on the main thread. [free] is for a question, which can be anything at all
 * and is wanted just as it was said.
 */
class Ears(private val context: Context, private val screen: Screen, private val free: Boolean = false) {
    interface Screen {
        /** It can hear them now. Speaking any sooner is wasted breath. */
        fun ready()
        /** What they've said so far. */
        fun words(text: String)
        /** How loud it is, from 0 to 1. */
        fun loud(level: Float)
        /** It has stopped listening. [why] is for when it heard nothing, and says so. */
        fun over(why: String?)
    }

    /** Whether this TV has anything to listen with. */
    val can get() = SpeechRecognizer.isRecognitionAvailable(context)
    val on get() = ear != null
    private val main = Handler(Looper.getMainLooper())
    private var ear: SpeechRecognizer? = null
    private var text = ""
    private var began = 0L
    private val late = Runnable { stop(if (text.isEmpty()) Heard.SILENT else null) }

    fun listen() = listen(again = true)

    private fun listen(again: Boolean) {
        hush()
        text = ""
        began = SystemClock.elapsedRealtime()
        val e = SpeechRecognizer.createSpeechRecognizer(context)
        ear = e
        e.setRecognitionListener(Listener(e, again))
        val how = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, if (free) RecognizerIntent.LANGUAGE_MODEL_FREE_FORM else RecognizerIntent.LANGUAGE_MODEL_WEB_SEARCH)
            .putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true).putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, context.packageName)
        main.postDelayed(late, PATIENCE)
        runCatching { e.startListening(how) }.onFailure { Log.w("Harbour", "Listening: ${it.message}"); stop(Heard.BROKEN) }
    }

    /** They've said all they're going to. What it made of that is still to come. */
    fun enough() { ear?.stopListening() }

    /** Stops at once, and nothing more is heard of it. */
    fun hush() {
        main.removeCallbacks(late)
        ear?.run { ear = null; runCatching { cancel() }; runCatching { destroy() } }
    }

    private fun stop(why: String?) { if (on) { hush(); screen.over(why) } }

    private inner class Listener(private val mine: SpeechRecognizer, private val again: Boolean) : RecognitionListener {
        private val live get() = ear === mine

        override fun onReadyForSpeech(b: Bundle?) {
            if (!live) return
            Log.i("Harbour", "Listening after ${SystemClock.elapsedRealtime() - began} ms")
            main.removeCallbacks(late)
            main.postDelayed(late, LONGEST)
            screen.ready()
        }

        override fun onRmsChanged(db: Float) { if (live) screen.loud(((db + 2f) / 12f).coerceIn(0f, 1f)) }
        override fun onPartialResults(b: Bundle?) { if (live) heard(b) }

        override fun onResults(b: Bundle?) {
            if (!live) return
            heard(b)
            stop(if (text.isEmpty()) Heard.NOTHING else null)
        }

        override fun onError(code: Int) {
            if (!live) return
            Log.w("Harbour", "Listening: error $code after ${SystemClock.elapsedRealtime() - began} ms")
            // Whatever listened last hasn't quite let go of it.
            if (code == SpeechRecognizer.ERROR_RECOGNIZER_BUSY && again) { main.postDelayed({ if (live) listen(again = false) }, 400); return }
            stop(if (text.isEmpty()) Heard.why(code) else null)
        }

        override fun onBeginningOfSpeech() = Unit
        override fun onBufferReceived(b: ByteArray?) = Unit
        override fun onEndOfSpeech() = Unit
        override fun onEvent(what: Int, b: Bundle?) = Unit
    }

    private fun heard(b: Bundle?) {
        fun first(key: String) = b?.getStringArrayList(key)?.firstOrNull().orEmpty()
        // Google gives what it's sure of, and apart from that, what it isn't yet.
        val now = (first(SpeechRecognizer.RESULTS_RECOGNITION) + first("android.speech.extra.UNSTABLE_TEXT")).let { if (free) it.trim() else Heard.plain(it) }
        if (now.isEmpty() || now == text) return
        text = now
        screen.words(now)
    }

    private companion object {
        /** Long enough for a remote's microphone to wake up. */
        const val PATIENCE = 6_000L
        const val LONGEST = 20_000L
    }
}

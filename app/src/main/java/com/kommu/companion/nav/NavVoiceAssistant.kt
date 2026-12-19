package com.kommu.companion.nav

import android.content.Context
import android.speech.tts.TextToSpeech
import java.util.Locale

/**
 * On-phone turn-by-turn voice assistant using Android TextToSpeech.
 */
class NavVoiceAssistant(context: Context) : TextToSpeech.OnInitListener {
    private var tts: TextToSpeech? = TextToSpeech(context.applicationContext, this)
    private var ready = false
    var muted: Boolean = false

    private var lastSpokenKey: String = ""

    override fun onInit(status: Int) {
        if (status == TextToSpeech.SUCCESS) {
            tts?.language = Locale.ENGLISH
            ready = true
        }
    }

    fun setMalayLanguage(useMalay: Boolean) {
        if (!ready) return
        val locale = if (useMalay) Locale("ms", "MY") else Locale.ENGLISH
        tts?.language = locale
    }

    fun announceStepIfNeeded(stepIndex: Int, distanceToStepM: Double, instruction: String) {
        if (!ready || muted || instruction.isBlank()) return
        val bucket = when {
            distanceToStepM <= 60 -> "now"
            distanceToStepM <= 300 -> "300m"
            else -> return
        }
        val key = "$stepIndex:$bucket"
        if (key == lastSpokenKey) return
        lastSpokenKey = key

        val phrase = if (bucket == "300m") {
            "In ${distanceToStepM.toInt()} meters, $instruction"
        } else {
            instruction
        }
        tts?.speak(phrase, TextToSpeech.QUEUE_FLUSH, null, key)
    }

    fun speak(text: String) {
        if (!ready || muted || text.isBlank()) return
        tts?.speak(text, TextToSpeech.QUEUE_FLUSH, null, "manual-${System.currentTimeMillis()}")
    }

    fun shutdown() {
        tts?.stop()
        tts?.shutdown()
        tts = null
        ready = false
    }
}

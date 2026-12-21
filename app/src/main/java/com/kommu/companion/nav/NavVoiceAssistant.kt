package com.kommu.companion.nav

import android.content.Context
import android.speech.tts.TextToSpeech
import java.util.Locale
import kotlin.math.roundToInt

/**
 * On-phone turn-by-turn voice assistant using Android TextToSpeech.
 */
class NavVoiceAssistant(context: Context) : TextToSpeech.OnInitListener {
    private var tts: TextToSpeech? = TextToSpeech(context.applicationContext, this)
    private var ready = false
    private var malay = false
    var muted: Boolean = false

    private var lastSpokenKey: String = ""

    override fun onInit(status: Int) {
        if (status == TextToSpeech.SUCCESS) {
            ready = true
            applyLanguage()
        }
    }

    fun setMalayLanguage(useMalay: Boolean) {
        malay = useMalay
        applyLanguage()
    }

    // TTS init is async, so keep the requested locale and apply it once ready.
    private fun applyLanguage() {
        if (!ready) return
        tts?.language = if (malay) Locale("ms", "MY") else Locale.ENGLISH
    }

    fun announceStepIfNeeded(stepIndex: Int, distanceToStepM: Double, instruction: String) {
        if (!ready || muted || instruction.isBlank()) return
        val bucket = when {
            distanceToStepM <= 80 -> "now"
            distanceToStepM <= 250 -> "short"
            distanceToStepM <= 1000 -> "far"
            else -> return
        }
        val key = "$stepIndex:$bucket"
        if (key == lastSpokenKey) return
        lastSpokenKey = key

        val spoken = spokenOrdinals(instruction)
        val phrase = if (bucket == "now") {
            spoken
        } else {
            "In ${spokenDistance(distanceToStepM)}, $spoken"
        }
        tts?.speak(phrase, TextToSpeech.QUEUE_FLUSH, null, key)
    }

    /** Some TTS engines read "2nd" as "2 n d"; spell small ordinals out for natural speech. */
    private fun spokenOrdinals(text: String): String {
        val words = mapOf(
            "1st" to "first", "2nd" to "second", "3rd" to "third", "4th" to "fourth",
            "5th" to "fifth", "6th" to "sixth", "7th" to "seventh", "8th" to "eighth",
            "9th" to "ninth", "10th" to "tenth",
        )
        return Regex("\\b(1st|2nd|3rd|4th|5th|6th|7th|8th|9th|10th)\\b")
            .replace(text) { words[it.value] ?: it.value }
    }

    private fun spokenDistance(meters: Double): String {
        if (meters >= 1000.0) return "%.1f kilometers".format(meters / 1000.0)
        val step = if (meters > 100.0) 50 else 10
        return "${((meters / step).roundToInt() * step)} meters"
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

package com.uch.android.ime

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.speech.RecognizerIntent
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts

object UchVoiceBridge {
    @Volatile
    var pendingText: String? = null
    @Volatile
    var pendingStatus: String? = null

    fun consumeText(): String? {
        val t = pendingText
        pendingText = null
        return t
    }

    fun consumeStatus(): String? {
        val s = pendingStatus
        pendingStatus = null
        return s
    }
}

class VoiceInputActivity : ComponentActivity() {
    private val speechLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            val matches = result.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)
            val spoken = matches?.firstOrNull()?.trim()
            if (!spoken.isNullOrEmpty()) {
                UchVoiceBridge.pendingText = spoken
            }
        }
        finish()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_PROMPT, "Speak to insert text")
        }
        runCatching {
            speechLauncher.launch(intent)
        }.onFailure {
            UchVoiceBridge.pendingStatus = "Voice typing requires Google Speech Services on this phone."
            finish()
        }
    }
}

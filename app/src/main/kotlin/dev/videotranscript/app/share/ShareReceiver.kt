package dev.videotranscript.app.share

import android.content.Intent

data class IncomingShareEvent(
    val rawText: String,
    val isFromShareAction: Boolean,
    val eventId: Long = System.nanoTime(),
)

/**
 * Parses Android ACTION_SEND and ACTION_VIEW intents from Bilibili, YouTube, browsers,
 * and other apps without requiring users to edit or strip share copy manually.
 */
object ShareReceiver {

    fun parseIntent(intent: Intent?): IncomingShareEvent? {
        if (intent == null) return null
        return when (intent.action) {
            Intent.ACTION_SEND -> {
                val extraText = intent.getStringExtra(Intent.EXTRA_TEXT)?.trim().orEmpty()
                val extraSubject = intent.getStringExtra(Intent.EXTRA_SUBJECT)?.trim().orEmpty()
                val combined = when {
                    extraText.isNotEmpty() -> extraText
                    extraSubject.isNotEmpty() -> extraSubject
                    else -> ""
                }
                if (combined.isNotEmpty()) {
                    IncomingShareEvent(rawText = combined, isFromShareAction = true)
                } else {
                    null
                }
            }
            Intent.ACTION_VIEW -> {
                val uriText = intent.dataString?.trim().orEmpty()
                if (uriText.isNotEmpty()) {
                    IncomingShareEvent(rawText = uriText, isFromShareAction = false)
                } else {
                    null
                }
            }
            else -> null
        }
    }
}

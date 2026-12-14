package com.opendroid.ai.core.agent

import com.opendroid.ai.actions.base.ActionResult
import java.util.concurrent.atomic.AtomicLong

/**
 * Centralized single response & speech controller modeled on Sebastian's ConversationManager.
 *
 * Guarantees:
 * - At most one final spoken response is authorized per turn (preventing double acks,
 *   post-failure summaries + extra essays stacking on top of each other).
 * - Starting or cancelling a turn invalidates any earlier turn and stops stale speech.
 * - Deterministic execution outcomes are phrased in one consistent Matrix/Jarvis register.
 */
class MatrixResponseController(
    private val speak: (String) -> Unit,
    private val stopSpeaking: () -> Unit
) {
    private val lock = Any()
    private val turnSeq = AtomicLong(0L)

    @Volatile
    private var activeTurnId: Long = 0L

    @Volatile
    private var finalEmittedForActiveTurn: Boolean = false

    fun beginTurn(): Long {
        val id = turnSeq.incrementAndGet()
        synchronized(lock) {
            activeTurnId = id
            finalEmittedForActiveTurn = false
        }
        stopSpeaking()
        return id
    }

    fun currentTurnId(): Long = activeTurnId

    fun cancelCurrentTurn() {
        synchronized(lock) {
            turnSeq.incrementAndGet()
            activeTurnId = 0L
            finalEmittedForActiveTurn = true
        }
        stopSpeaking()
    }

    /**
     * Authorizes an interim user prompt (e.g., contact disambiguation or missing parameter)
     * without consuming the turn's final response slot.
     */
    fun speakPrompt(turnId: Long, text: String): Boolean {
        val clean = text.trim()
        if (clean.isEmpty()) return false
        synchronized(lock) {
            if (turnId == 0L || turnId != activeTurnId) return false
        }
        speak(clean)
        return true
    }

    /**
     * Authorizes the single final spoken reply for [turnId]. Any subsequent attempt in the same
     * turn (or from an invalidated older turn) is suppressed cleanly.
     */
    fun speakFinal(turnId: Long, text: String): Boolean {
        val clean = text.trim()
        if (clean.isEmpty()) return false
        synchronized(lock) {
            if (turnId == 0L || turnId != activeTurnId || finalEmittedForActiveTurn) {
                return false
            }
            finalEmittedForActiveTurn = true
        }
        speak(clean)
        return true
    }

    /** Marks the final reply slot as handled when only a non-spoken chat error is shown. */
    fun markFinalHandled(turnId: Long) {
        synchronized(lock) {
            if (turnId != 0L && turnId == activeTurnId) {
                finalEmittedForActiveTurn = true
            }
        }
    }

    fun hasSpokenFinal(turnId: Long): Boolean {
        synchronized(lock) {
            return turnId != 0L && turnId == activeTurnId && finalEmittedForActiveTurn
        }
    }

    companion object {
        /**
         * Formats one deterministic, consistent Matrix response directly from an executor outcome.
         */
        fun formatDirectOutcome(
            action: String,
            params: Map<String, String>,
            result: ActionResult,
            fallbackAck: String? = null
        ): String {
            val targetApp = params["appName"]?.trim().orEmpty()
            val contact = params["contact"]?.trim().orEmpty()
            val query = params["query"]?.trim().orEmpty()

            if (result is ActionResult.PendingUserAction) {
                return when (action) {
                    "MAKE_CALL" -> {
                        if (contact.isNotEmpty()) {
                            "The dialer is open for $contact, Sir. Tap Call, or enable Phone permission in Settings."
                        } else {
                            "The dialer is open, Sir. Tap Call, or enable Phone permission in Settings."
                        }
                    }
                    else -> result.message
                }
            }

            if (result is ActionResult.Declined) {
                return "Understood, Sir. Cancelled."
            }

            if (result is ActionResult.UserActionRequired) {
                return result.error?.takeIf { it.isNotBlank() }
                    ?: "Ready for you to complete on screen, Sir."
            }

            if (result.success) {
                return when (action) {
                    "MUTE_DEAFEN" -> fallbackAck?.takeIf { it.isNotBlank() } ?: "Muting and deafening now, Sir."
                    "MATRIX_SHUTDOWN" -> fallbackAck?.takeIf { it.isNotBlank() } ?: "Shutting down Matrix, Sir."
                    "OPEN_APP" -> if (targetApp.isNotEmpty()) "$targetApp is open, Sir." else "Opened it, Sir."
                    "CLOSE_APP" -> if (targetApp.isNotEmpty()) "$targetApp is closed, Sir." else "Returned home, Sir."
                    "MAKE_CALL" -> if (contact.isNotEmpty()) "Calling $contact, Sir." else "Calling now, Sir."
                    "TAKE_SCREENSHOT" -> "Screenshot captured, Sir."
                    "LOCK_SCREEN" -> "Screen locked, Sir."
                    "WEB_SEARCH", "GET_WEATHER", "GET_LOCATION", "GET_NEWS",
                    "SUMMARIZE_URL", "FACT_CHECK", "GET_SYSTEM_INFO",
                    "LIST_CALENDAR_TODAY", "LIST_CALENDAR_WEEK",
                    "RECALL_MEMORY", "FORGET_MEMORY",
                    "GO_BACK", "GO_HOME", "SWITCH_APP", "GET_ACTIVE_APP",
                    "ANSWER_INCOMING_CALL", "END_ACTIVE_CALL",
                    "PLAY_MUSIC", "PAUSE_MUSIC", "RESUME_MUSIC", "NEXT_TRACK", "PREV_TRACK",
                    "TOGGLE_WIFI", "TOGGLE_BLUETOOTH", "TOGGLE_FLASHLIGHT", "TOGGLE_DND",
                    "TOGGLE_MOBILE_DATA", "TOGGLE_HOTSPOT", "TOGGLE_AUTO_BRIGHTNESS",
                    "SET_BRIGHTNESS", "SET_VOLUME", "SET_RINGER_MODE" -> {
                        result.data?.trim()?.takeIf { it.isNotEmpty() }
                            ?: fallbackAck?.takeIf { it.isNotBlank() }
                            ?: "Done, Sir."
                    }
                    "UPDATE_PREFERENCE" -> {
                        val valText = params["value"]?.trim().orEmpty()
                        if (valText.isNotEmpty()) "I'll remember that: $valText, Sir."
                        else result.data?.trim().orEmpty().ifEmpty { "Saved to memory, Sir." }
                    }
                    else -> {
                        val msg = result.data?.trim().orEmpty()
                        when {
                            msg.isNotEmpty() -> msg
                            !fallbackAck.isNullOrBlank() -> fallbackAck
                            else -> "Done, Sir."
                        }
                    }
                }
            }

            // Consistent deterministic failure phrasing — no verbose LLM essays.
            val err = result.error?.trim().orEmpty()
            val needsAccessibility = err.contains("accessibility", ignoreCase = true) ||
                action in setOf("CLOSE_APP", "TAKE_SCREENSHOT", "LOCK_SCREEN") &&
                (err.isEmpty() || err.contains("couldn't", ignoreCase = true) || err.contains("service", ignoreCase = true))

            return when (action) {
                "CLOSE_APP" -> {
                    val what = if (targetApp.isNotEmpty()) targetApp else "that app"
                    if (needsAccessibility) {
                        "I couldn't close $what, Sir. Accessibility permission may be required."
                    } else {
                        "I couldn't close $what, Sir. ${cleanSentence(err)}"
                    }.trim()
                }
                "TAKE_SCREENSHOT" -> {
                    if (needsAccessibility) {
                        "I couldn't take a screenshot, Sir. Accessibility permission may be required."
                    } else {
                        "I couldn't take a screenshot, Sir."
                    }
                }
                "LOCK_SCREEN" -> "I couldn't lock your screen, Sir. Accessibility permission may be required."
                "OPEN_APP" -> {
                    val what = if (targetApp.isNotEmpty()) targetApp else "that app"
                    if (err.contains("not found", ignoreCase = true) || err.contains("installed", ignoreCase = true)) {
                        "I couldn't find $what installed on your phone, Sir."
                    } else {
                        "I couldn't open $what, Sir."
                    }
                }
                "MAKE_CALL" -> {
                    val who = if (contact.isNotEmpty()) contact else "that contact"
                    if (err.contains("permission", ignoreCase = true)) {
                        "I couldn't call $who, Sir. Phone permission may be required."
                    } else if (err.isNotEmpty()) {
                        err
                    } else {
                        "I couldn't place the call to $who, Sir."
                    }
                }
                else -> cleanSentence(err).ifEmpty { "I couldn't complete that action, Sir." }
            }
        }

        private fun cleanSentence(raw: String): String {
            val trimmed = raw.trim()
            if (trimmed.isEmpty()) return ""
            return if (trimmed.endsWith('.') || trimmed.endsWith('!') || trimmed.endsWith('?')) {
                trimmed
            } else {
                "$trimmed."
            }
        }
    }
}

package com.opendroid.ai.core.agent

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 0ms deterministic offline fast-path for common phone commands so Matrix works
 * instantaneously without waiting on cloud APIs or loading a heavy on-device LLM.
 */
object FastOfflineCommandRouter {

    sealed class FastResult {
        data class DirectAction(
            val action: String,
            val params: Map<String, String>,
            val spokenAck: String
        ) : FastResult()

        data class InstantReply(
            val replyText: String
        ) : FastResult()
    }

    private val compoundJoiner = Regex("""\b(?:and\s+then|then|and|after\s+that)\b""", RegexOption.IGNORE_CASE)
    private val politePrefix = Regex(
        """^(?:(?:hey|hi|ok|okay)\s+(?:matrix|mat|matt)\s*[,:]?\s*|(?:matrix|mat|matt)\s*[,:]?\s*|please\s+|can\s+you\s+|could\s+you\s+|would\s+you\s+)+""",
        RegexOption.IGNORE_CASE
    )
    private val openAppPattern = Regex(
        """^(?:open|launch|start)\s+(?:the\s+)?(.+?)(?:\s+app)?[\.\!\?]*$""",
        RegexOption.IGNORE_CASE
    )
    private val closeAppPattern = Regex(
        """^(?:close|kill|exit|force\s+stop)\s+(?:the\s+)?(.+?)(?:\s+app)?[\.\!\?]*$""",
        RegexOption.IGNORE_CASE
    )
    private val callPattern = Regex(
        """^(?:call|dial|phone|ring|give\s+a\s+call\s+to)\s+(.+?)[\.\!\?]*$""",
        RegexOption.IGNORE_CASE
    )
    private val searchPattern = Regex(
        """^(?:search(?:\s+for|\s+the\s+web\s+for|\s+google\s+for)?|google|look\s+up)\s+(.+?)[\.\!\?]*$""",
        RegexOption.IGNORE_CASE
    )
    private val timeQueryPattern = Regex(
        """^(?:what(?:'s|\s+is)\s+the\s+time(?:\s+right\s+now)?|tell\s+me\s+the\s+time|current\s+time)[\.\!\?]*$""",
        RegexOption.IGNORE_CASE
    )
    private val dateQueryPattern = Regex(
        """^(?:what(?:'s|\s+is)\s+(?:today'?s\s+date|the\s+date(?:\s+today)?)|what\s+day\s+is\s+it)[\.\!\?]*$""",
        RegexOption.IGNORE_CASE
    )
    private val lockScreenPattern = Regex(
        """^(?:lock(?:\s+(?:my|the))?\s*(?:phone|screen|device)?|turn\s+off\s+(?:the\s+)?screen|screen\s+off)[\.\!\?]*$""",
        RegexOption.IGNORE_CASE
    )
    private val muteDeafenPattern = Regex(
        """^(?:mute(?:\s+yourself)?|shut\s+up|shut|be\s+quiet|go\s+silent|deafen(?:\s+yourself)?|stop\s+listening)[\.\!\?]*$""",
        RegexOption.IGNORE_CASE
    )
    private val shutdownPattern = Regex(
        """^(?:shut\s*down(?:\s+(?:matrix|mat|yourself|everything))?|turn\s+off(?:\s+(?:matrix|mat|yourself))?|power\s+off(?:\s+(?:matrix|mat))?)[\.\!\?]*$""",
        RegexOption.IGNORE_CASE
    )

    private val reservedOpenTargets = setOf(
        "clipboard", "wifi", "wi-fi", "bluetooth", "flash", "flashlight", "torch",
        "torchlight", "light", "camera", "settings", "hotspot", "mobile data", "dnd"
    )

    fun resolve(rawInput: String, now: Date = Date()): FastResult? {
        val trimmed = rawInput.trim()
        if (trimmed.isEmpty()) return null
        val cleaned = trimmed.replace(politePrefix, "").trim()
        if (cleaned.isEmpty()) return null

        if (timeQueryPattern.matches(cleaned)) {
            val formatted = SimpleDateFormat("hh:mm a", Locale.getDefault()).format(now)
            return FastResult.InstantReply("It is $formatted, Sir.")
        }
        if (dateQueryPattern.matches(cleaned)) {
            val formatted = SimpleDateFormat("EEEE, MMMM d, yyyy", Locale.getDefault()).format(now)
            return FastResult.InstantReply("Today is $formatted, Sir.")
        }

        // Multi-step commands go to the full planner.
        if (compoundJoiner.containsMatchIn(cleaned)) return null

        if (muteDeafenPattern.matches(cleaned)) {
            return FastResult.DirectAction(
                action = "MUTE_DEAFEN",
                params = emptyMap(),
                spokenAck = "Muting and deafening now, Sir."
            )
        }
        if (shutdownPattern.matches(cleaned)) {
            return FastResult.DirectAction(
                action = "MATRIX_SHUTDOWN",
                params = emptyMap(),
                spokenAck = "Shutting down Matrix, Sir."
            )
        }
        if (lockScreenPattern.matches(cleaned)) {
            return FastResult.DirectAction(
                action = "LOCK_SCREEN",
                params = emptyMap(),
                spokenAck = "Yes, Sir. Locking your phone."
            )
        }

        callPattern.matchEntire(cleaned)?.let { m ->
            val contact = m.groupValues[1].trim()
            if (contact.isNotEmpty() && !contact.contains("?")) {
                return FastResult.DirectAction(
                    action = "MAKE_CALL",
                    params = mapOf("contact" to contact),
                    spokenAck = "Right away, Sir. Calling $contact now."
                )
            }
        }

        openAppPattern.matchEntire(cleaned)?.let { m ->
            val target = m.groupValues[1].trim()
            if (target.isNotEmpty() && target.lowercase() !in reservedOpenTargets) {
                return FastResult.DirectAction(
                    action = "OPEN_APP",
                    params = mapOf("appName" to target),
                    spokenAck = "Yes, Sir. Opening $target."
                )
            }
        }

        closeAppPattern.matchEntire(cleaned)?.let { m ->
            val target = m.groupValues[1].trim()
            if (target.isNotEmpty()) {
                return FastResult.DirectAction(
                    action = "CLOSE_APP",
                    params = mapOf("appName" to target),
                    spokenAck = "OK, Sir. Closing $target."
                )
            }
        }

        searchPattern.matchEntire(cleaned)?.let { m ->
            val query = m.groupValues[1].trim()
            if (query.isNotEmpty()) {
                return FastResult.DirectAction(
                    action = "WEB_SEARCH",
                    params = mapOf("query" to query),
                    spokenAck = "Yes, Sir. Searching for $query."
                )
            }
        }

        return null
    }
}

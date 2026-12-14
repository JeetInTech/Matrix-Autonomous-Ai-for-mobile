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
    private val answerCallPattern = Regex(
        """^(?:answer|pick\s*up|accept)\s+(?:the\s+)?(?:incoming\s+)?(?:call|phone)[\.\!\?]*$""",
        RegexOption.IGNORE_CASE
    )
    private val endCallPattern = Regex(
        """^(?:end|reject|decline|hang\s*up|cut)\s+(?:the\s+)?(?:call|phone)?[\.\!\?]*$""",
        RegexOption.IGNORE_CASE
    )
    private val searchBrowserPattern = Regex(
        """^(?:open\s+google\s+(?:and\s+search\s+)?(?:for\s+)?|show\s+(?:me\s+)?google\s+results\s+for\s+)(.+?)[\.\!\?]*$""",
        RegexOption.IGNORE_CASE
    )
    private val searchPattern = Regex(
        """^(?:search(?:\s+for|\s+the\s+web\s+for|\s+google\s+for)?|google|look\s+up(?:\s+the\s+specifications\s+of|\s+info\s+on)?|find\s+(?:information\s+about|info\s+on))\s+(.+?)[\.\!\?]*$""",
        RegexOption.IGNORE_CASE
    )
    private val weatherPattern = Regex(
        """^(?:(?:how(?:'s|\s+is)|what(?:'s|\s+is)|check|tell\s+me)\s+(?:the\s+)?weather(?:\s+like)?(?:\s+today)?(?:\s+in\s+(.+?))?|weather(?:\s+today)?(?:\s+in\s+(.+?))?)[\.\!\?]*$""",
        RegexOption.IGNORE_CASE
    )
    private val spotifyExplicitPattern = Regex(
        """^(?:open\s+spotify(?:\s+and\s+play)?|play(?:\s+music|\s+songs?)?\s+(?:on|in)\s+spotify)\s*(.*?)[\.\!\?]*$""",
        RegexOption.IGNORE_CASE
    )
    private val playSpotifySongPattern = Regex(
        """^play\s+(.+?)\s+(?:on|in)\s+spotify[\.\!\?]*$""",
        RegexOption.IGNORE_CASE
    )
    private val playMusicPattern = Regex(
        """^(?:play(?:\s+(?:music|some\s+songs?|song))?|play\s+(.+?)(?:\s+on\s+(?:youtube|brave))?)[\.\!\?]*$""",
        RegexOption.IGNORE_CASE
    )
    private val batteryPattern = Regex(
        """^(?:what(?:'s|\s+is)\s+(?:my\s+|the\s+)?battery(?:\s+level|\s+percentage|\s+status)?|check\s+battery|battery\s+status|system\s+info)[\.\!\?]*$""",
        RegexOption.IGNORE_CASE
    )
    private val goBackPattern = Regex("""^(?:go\s+back|navigate\s+back)[\.\!\?]*$""", RegexOption.IGNORE_CASE)
    private val goHomePattern = Regex("""^(?:go\s+home|return\s+(?:to\s+)?home(?:\s+screen)?|home\s+screen)[\.\!\?]*$""", RegexOption.IGNORE_CASE)
    private val switchAppPattern = Regex(
        """^(?:switch\s+(?:app|to\s+(.+?))|recent\s+apps|open\s+recent\s+apps|app\s+switcher)[\.\!\?]*$""",
        RegexOption.IGNORE_CASE
    )
    private val activeAppPattern = Regex(
        """^(?:what\s+app\s+(?:am\s+i\s+in|is\s+open)|which\s+app\s+is\s+(?:open|active)|current\s+app)[\.\!\?]*$""",
        RegexOption.IGNORE_CASE
    )
    private val toggleRadioPattern = Regex(
        """^(?:turn|switch|toggle|enable|disable)\s+(on|off)?\s*(?:the\s+|my\s+)?(wi-?fi|bluetooth|flash\s*light|torch|dnd|do\s+not\s+disturb|mobile\s+data|hotspot|auto[\s\-]?brightness)\s*(on|off)?[\.\!\?]*$""",
        RegexOption.IGNORE_CASE
    )
    private val brightnessPattern = Regex(
        """^(?:set\s+)?brightness\s+(?:to\s+)?(\d{1,3})\s*%?[\.\!\?]*$""",
        RegexOption.IGNORE_CASE
    )
    private val volumePattern = Regex(
        """^(?:set\s+)?(?:(ringtone|ring|alarm|media|music|notification|system)\s+)?volume\s+(?:to\s+)?(\d{1,3})\s*%?[\.\!\?]*$""",
        RegexOption.IGNORE_CASE
    )
    private val ringerModePattern = Regex(
        """^(?:set\s+(?:phone|ringer)\s+(?:mode\s+)?to\s+|put\s+phone\s+on\s+|switch\s+to\s+)(silent|vibrate|normal|ring)|^(?:mute\s+(?:the\s+)?(?:phone|volume)|silent\s+mode|vibrate\s+mode)[\.\!\?]*$""",
        RegexOption.IGNORE_CASE
    )
    private val calendarTodayPattern = Regex(
        """^(?:what(?:'s|\s+is)\s+on\s+my\s+(?:calendar|schedule)\s+today|check\s+(?:my\s+)?(?:calendar|schedule)(?:\s+today)?|today'?s\s+(?:calendar|events|schedule))[\.\!\?]*$""",
        RegexOption.IGNORE_CASE
    )
    private val calendarWeekPattern = Regex(
        """^(?:what(?:'s|\s+is)\s+on\s+my\s+(?:calendar|schedule)\s+this\s+week|check\s+(?:my\s+)?weekly\s+schedule|upcoming\s+events)[\.\!\?]*$""",
        RegexOption.IGNORE_CASE
    )
    private val rememberPrefPattern = Regex(
        """^remember\s+(?:that\s+)?(.+?)[\.\!\?]*$""",
        RegexOption.IGNORE_CASE
    )
    private val recallPrefPattern = Regex(
        """^(?:what\s+(?:theme|preference|did\s+i\s+(?:say|prefer|ask)|do\s+i\s+prefer|you\s+remember)(?:\s+.+)?|recall\s+(.+?))[\.\!\?]*$""",
        RegexOption.IGNORE_CASE
    )
    private val forgetPrefPattern = Regex(
        """^forget\s+(?:that\s+|my\s+)?(.+?)[\.\!\?]*$""",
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
    private val screenshotPattern = Regex(
        """^(?:(?:take|capture|snap|grab)(?:\s+a)?\s+screen\s*shot|capture\s+(?:my|the)\s+screen|screen\s*shot)[\.\!\?]*$""",
        RegexOption.IGNORE_CASE
    )
    private val muteDeafenPattern = Regex(
        """^(?:mute(?:\s+yourself)?|shut\s+up|shut|be\s+quiet|go\s+silent|deafen(?:\s+yourself)?|stop\s+listening)[\.\!\?]*$""",
        RegexOption.IGNORE_CASE
    )
    private val shutdownPattern = Regex(
        """^(?:shut\s*down(?:\s+(?:matrix|mat|yourself|everything))?|turn\s+off\s+(?:matrix|mat|yourself|everything)|(?:matrix|mat)\s+(?:shut\s*down|power\s+off|turn\s+off)|power\s+off\s+(?:matrix|mat|yourself))[\.\!\?]*$""",
        RegexOption.IGNORE_CASE
    )
    private val locationPattern = Regex(
        """^(?:what(?:'s|\s+is)\s+(?:my\s+)?current\s+location|my\s+current\s+location|where\s+am\s+i(?:\s+right\s+now)?)[\.\!\?]*$""",
        RegexOption.IGNORE_CASE
    )
    private val newsPattern = Regex(
        """^(?:(?:what(?:'s|\s+is)\s+the\s+|get\s+|check\s+|tell\s+me\s+)?(?:latest\s+|today'?s\s+)?news(?:\s+(?:about|on|for)\s+(.+?))?|(.+?)\s+news)[\.\!\?]*$""",
        RegexOption.IGNORE_CASE
    )

    private val reservedOpenTargets = setOf(
        "clipboard", "wifi", "wi-fi", "bluetooth", "flash", "flashlight", "torch",
        "torchlight", "light", "camera", "settings", "hotspot", "mobile data", "dnd",
        "battery saver", "airplane mode", "location", "recent apps"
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

        // Spotify explicit phrase like "open spotify and play Daft Punk" contains "and" so check before compoundJoiner
        playSpotifySongPattern.matchEntire(cleaned)?.let { m ->
            val song = m.groupValues[1].trim()
            return FastResult.DirectAction("PLAY_MUSIC", mapOf("app" to "spotify", "query" to song), "Opening Spotify, Sir.")
        }
        spotifyExplicitPattern.matchEntire(cleaned)?.let { m ->
            val song = m.groupValues[1].trim()
            return FastResult.DirectAction("PLAY_MUSIC", mapOf("app" to "spotify", "query" to song), "Opening Spotify, Sir.")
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
        if (answerCallPattern.matches(cleaned)) {
            return FastResult.DirectAction("ANSWER_INCOMING_CALL", emptyMap(), "Answering the call, Sir.")
        }
        if (endCallPattern.matches(cleaned)) {
            return FastResult.DirectAction("END_ACTIVE_CALL", emptyMap(), "Ending the call, Sir.")
        }
        if (goBackPattern.matches(cleaned)) {
            return FastResult.DirectAction("GO_BACK", emptyMap(), "Going back, Sir.")
        }
        if (goHomePattern.matches(cleaned)) {
            return FastResult.DirectAction("GO_HOME", emptyMap(), "Returning home, Sir.")
        }
        switchAppPattern.matchEntire(cleaned)?.let { m ->
            val target = m.groupValues[1].trim()
            val params = if (target.isNotEmpty()) mapOf("appName" to target) else emptyMap()
            return FastResult.DirectAction("SWITCH_APP", params, "Switching apps, Sir.")
        }
        if (activeAppPattern.matches(cleaned)) {
            return FastResult.DirectAction("GET_ACTIVE_APP", emptyMap(), "Checking active app, Sir.")
        }
        if (batteryPattern.matches(cleaned)) {
            return FastResult.DirectAction("GET_SYSTEM_INFO", emptyMap(), "Checking device status, Sir.")
        }
        if (locationPattern.matches(cleaned)) {
            return FastResult.DirectAction("GET_LOCATION", emptyMap(), "Checking your location, Sir.")
        }
        newsPattern.matchEntire(cleaned)?.let { m ->
            val topic = (m.groupValues[1].ifBlank { m.groupValues[2] }).trim()
            val params = if (topic.isNotEmpty()) mapOf("topic" to topic) else emptyMap()
            return FastResult.DirectAction("GET_NEWS", params, "Checking the news, Sir.")
        }
        playMusicPattern.matchEntire(cleaned)?.let { m ->
            val song = m.groupValues[1].trim()
            return FastResult.DirectAction("PLAY_MUSIC", mapOf("app" to "brave_youtube", "query" to song), "Opening YouTube in Brave, Sir.")
        }
        if (calendarTodayPattern.matches(cleaned)) {
            return FastResult.DirectAction("LIST_CALENDAR_TODAY", emptyMap(), "Checking today's schedule, Sir.")
        }
        if (calendarWeekPattern.matches(cleaned)) {
            return FastResult.DirectAction("LIST_CALENDAR_WEEK", emptyMap(), "Checking this week's schedule, Sir.")
        }
        weatherPattern.matchEntire(cleaned)?.let { m ->
            val city = (m.groupValues[1].ifBlank { m.groupValues[2] }).trim()
            val params = if (city.isNotEmpty()) mapOf("location" to city) else emptyMap()
            return FastResult.DirectAction("GET_WEATHER", params, "Checking the weather, Sir.")
        }
        toggleRadioPattern.matchEntire(cleaned)?.let { m ->
            val stateHint = (m.groupValues[1].ifBlank { m.groupValues[3] }).lowercase().trim()
            val state = when {
                stateHint == "on" || cleaned.startsWith("enable", true) -> "on"
                stateHint == "off" || cleaned.startsWith("disable", true) -> "off"
                else -> "toggle"
            }
            val target = m.groupValues[2].lowercase().replace(Regex("[\\s\\-]+"), "")
            val action = when (target) {
                "wifi" -> "TOGGLE_WIFI"
                "bluetooth" -> "TOGGLE_BLUETOOTH"
                "flashlight", "torch" -> "TOGGLE_FLASHLIGHT"
                "dnd", "donotdisturb" -> "TOGGLE_DND"
                "mobiledata" -> "TOGGLE_MOBILE_DATA"
                "hotspot" -> "TOGGLE_HOTSPOT"
                "autobrightness" -> "TOGGLE_AUTO_BRIGHTNESS"
                else -> null
            }
            if (action != null) {
                return FastResult.DirectAction(action, mapOf("state" to state), "Updating setting, Sir.")
            }
        }
        brightnessPattern.matchEntire(cleaned)?.let { m ->
            val level = m.groupValues[1].toIntOrNull()?.coerceIn(0, 100)?.toString() ?: "50"
            return FastResult.DirectAction("SET_BRIGHTNESS", mapOf("level" to level), "Setting brightness to $level percent, Sir.")
        }
        volumePattern.matchEntire(cleaned)?.let { m ->
            val type = m.groupValues[1].ifBlank { "media" }.lowercase()
            val level = m.groupValues[2].toIntOrNull()?.coerceIn(0, 100)?.toString() ?: "50"
            return FastResult.DirectAction("SET_VOLUME", mapOf("type" to type, "level" to level), "Setting volume, Sir.")
        }
        ringerModePattern.matchEntire(cleaned)?.let { m ->
            val explicit = m.groupValues[1].lowercase().trim()
            val mode = when {
                explicit.isNotEmpty() -> if (explicit == "ring") "normal" else explicit
                cleaned.contains("vibrate", true) -> "vibrate"
                else -> "silent"
            }
            return FastResult.DirectAction("SET_RINGER_MODE", mapOf("mode" to mode), "Setting ringer mode to $mode, Sir.")
        }
        rememberPrefPattern.matchEntire(cleaned)?.let { m ->
            val statement = m.groupValues[1].trim()
            if (statement.isNotEmpty()) {
                val cleanKey = statement.take(40).lowercase().replace(Regex("[^a-z0-9]+"), "_").trim('_').ifEmpty { "preference" }
                return FastResult.DirectAction(
                    action = "UPDATE_PREFERENCE",
                    params = mapOf("key" to cleanKey, "value" to statement, "category" to "USER_PREFERENCE"),
                    spokenAck = "Remembered, Sir."
                )
            }
        }
        forgetPrefPattern.matchEntire(cleaned)?.let { m ->
            val target = m.groupValues[1].trim()
            if (target.isNotEmpty()) {
                return FastResult.DirectAction("FORGET_MEMORY", mapOf("query" to target), "Removing memory, Sir.")
            }
        }
        recallPrefPattern.matchEntire(cleaned)?.let { m ->
            val target = m.groupValues[1].ifBlank { cleaned }.trim()
            if (target.isNotEmpty()) {
                return FastResult.DirectAction("RECALL_MEMORY", mapOf("query" to target), "Checking memory, Sir.")
            }
        }
        if (lockScreenPattern.matches(cleaned)) {
            return FastResult.DirectAction(
                action = "LOCK_SCREEN",
                params = emptyMap(),
                spokenAck = "Yes, Sir. Locking your phone."
            )
        }
        if (screenshotPattern.matches(cleaned)) {
            return FastResult.DirectAction(
                action = "TAKE_SCREENSHOT",
                params = emptyMap(),
                spokenAck = "Taking a screenshot, Sir."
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

        searchBrowserPattern.matchEntire(cleaned)?.let { m ->
            val query = m.groupValues[1].trim()
            if (query.isNotEmpty()) {
                return FastResult.DirectAction(
                    action = "WEB_SEARCH",
                    params = mapOf("query" to query, "openBrowser" to "true"),
                    spokenAck = "Opening Google for $query, Sir."
                )
            }
        }

        searchPattern.matchEntire(cleaned)?.let { m ->
            val query = m.groupValues[1].trim()
            if (query.isNotEmpty()) {
                return FastResult.DirectAction(
                    action = "WEB_SEARCH",
                    params = mapOf("query" to query),
                    spokenAck = "Searching for $query, Sir."
                )
            }
        }

        return null
    }
}

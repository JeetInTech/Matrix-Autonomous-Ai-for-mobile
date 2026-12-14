package com.opendroid.ai.core.agent

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/**
 * Sebastian-inspired deterministic 0ms Skill Registry & User Skill Allotment engine.
 * Maps spoken/typed trigger phrases directly to device actions or instant spoken replies,
 * bypassing multi-second cloud LLM round-trips whenever a skill matches.
 */
object MatrixSkillRegistry {

    data class BuiltInSkill(
        val id: String,
        val title: String,
        val triggerSummary: String,
        val targetAction: String,
        val enabled: Boolean
    )

    data class CustomSkill(
        val id: String,
        val triggerPhrase: String,
        val action: String,
        val paramValue: String,
        val spokenAck: String,
        val enabled: Boolean = true
    )

    sealed class SkillMatch {
        data class InstantReply(val skillName: String, val replyText: String) : SkillMatch()
        data class DirectAction(
            val skillName: String,
            val action: String,
            val params: Map<String, String>,
            val spokenAck: String
        ) : SkillMatch()
    }

    private const val PREFS_NAME = "matrix_skills_registry"
    private const val KEY_DISABLED_BUILTINS = "disabled_builtins"
    private const val KEY_CUSTOM_SKILLS = "custom_skills_json"

    private val defaultBuiltIns = listOf(
        BuiltInSkill("greeting", "Instant Greeting & Status", "hi, hello, how are you, what are you doing", "QUICK_REPLY", true),
        BuiltInSkill("open_app", "Open / Reopen App", "open <app>, launch <app>, start <app>", "OPEN_APP", true),
        BuiltInSkill("close_app", "Close App", "close <app>, kill <app>, exit <app>", "CLOSE_APP", true),
        BuiltInSkill("navigation", "Back / Home / Switch App", "go back, go home, switch app, active app", "GO_BACK / GO_HOME / SWITCH_APP", true),
        BuiltInSkill("system_controls", "System Controls & Battery", "wifi, bluetooth, flashlight, brightness, volume, battery", "TOGGLE_* / SET_*", true),
        BuiltInSkill("media_music", "Media (Brave YouTube / Explicit Spotify)", "play music, play <song>, open spotify and play <song>", "PLAY_MUSIC", true),
        BuiltInSkill("weather", "Weather Lookup", "how is the weather, weather today, weather in <city>", "GET_WEATHER", true),
        BuiltInSkill("make_call", "Call / Answer / End Call", "call <name>, answer the call, end call", "MAKE_CALL / ANSWER_INCOMING_CALL / END_ACTIVE_CALL", true),
        BuiltInSkill("calendar", "Google Calendar & Reminders", "calendar today, calendar week, remind me", "LIST_CALENDAR_* / SET_REMINDER", true),
        BuiltInSkill("memory", "Long-Term Memory", "remember that <fact>, what do i prefer, forget <topic>", "UPDATE_PREFERENCE / RECALL_MEMORY / FORGET_MEMORY", true),
        BuiltInSkill("lock_phone", "Lock Phone Screen", "lock phone, lock screen, screen off", "LOCK_SCREEN", true),
        BuiltInSkill("take_screenshot", "Take Screenshot", "take a screenshot, screenshot", "TAKE_SCREENSHOT", true),
        BuiltInSkill("web_search", "Web Search", "search <query>, google <query>", "WEB_SEARCH", true),
        BuiltInSkill("time_date", "Time & Date", "what time is it, today's date", "QUICK_REPLY", true),
        BuiltInSkill("voice_control", "Mute / Shutdown", "matrix shut up, mat shut, mat shutdown", "MUTE_DEAFEN / MATRIX_SHUTDOWN", true)
    )

    private val greetingExact = mapOf(
        "hi" to "Hi, Sir. Ready at your command.",
        "hii" to "Hi, Sir. Ready at your command.",
        "hey" to "Yes, Sir?",
        "hello" to "Hello, Sir. How can I help?",
        "hey matrix" to "At your service, Sir.",
        "hey mat" to "Yes, Sir?",
        "hi matrix" to "Hi, Sir. Online and listening.",
        "hello matrix" to "Hello, Sir. Ready when you are.",
        "what are you doing" to "Standing by on your device, Sir, ready for your command.",
        "what r u doing" to "Standing by on your device, Sir.",
        "how are you" to "All systems optimal, Sir.",
        "who are you" to "I am Matrix One, your autonomous Android assistant created by Sangramjeet Ghosh.",
        "what is your name" to "I am Matrix One, your autonomous Android assistant, Sir.",
        "what's your name" to "I am Matrix One, your autonomous Android assistant, Sir.",
        "whats your name" to "I am Matrix One, your autonomous Android assistant, Sir.",
        "tell me your name" to "I am Matrix One, Sir.",
        "who made you" to "Sangramjeet Ghosh — my Absolute Creator and Supervisor, Sir.",
        "who is your creator" to "Sangramjeet Ghosh, Sir."
    )

    private val _builtInSkills = MutableStateFlow(defaultBuiltIns)
    val builtInSkills: StateFlow<List<BuiltInSkill>> = _builtInSkills.asStateFlow()

    private val _customSkills = MutableStateFlow<List<CustomSkill>>(emptyList())
    val customSkills: StateFlow<List<CustomSkill>> = _customSkills.asStateFlow()

    @Volatile private var loaded = false

    fun ensureLoaded(context: Context) {
        if (loaded) return
        synchronized(this) {
            if (loaded) return
            val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val disabled = prefs.getStringSet(KEY_DISABLED_BUILTINS, emptySet()).orEmpty()
            _builtInSkills.value = defaultBuiltIns.map { it.copy(enabled = it.id !in disabled) }
            _customSkills.value = parseCustomSkills(prefs.getString(KEY_CUSTOM_SKILLS, "[]").orEmpty())
            loaded = true
        }
    }

    fun setBuiltInEnabled(context: Context, skillId: String, enabled: Boolean) {
        ensureLoaded(context)
        val updated = _builtInSkills.value.map {
            if (it.id == skillId) it.copy(enabled = enabled) else it
        }
        _builtInSkills.value = updated
        val disabled = updated.filterNot { it.enabled }.map { it.id }.toSet()
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putStringSet(KEY_DISABLED_BUILTINS, disabled)
            .apply()
    }

    fun addCustomSkill(
        context: Context,
        triggerPhrase: String,
        action: String,
        paramValue: String,
        spokenAck: String = ""
    ) {
        ensureLoaded(context)
        val cleanTrigger = triggerPhrase.trim()
        if (cleanTrigger.isEmpty()) return
        val newItem = CustomSkill(
            id = UUID.randomUUID().toString(),
            triggerPhrase = cleanTrigger,
            action = action.trim().uppercase(),
            paramValue = paramValue.trim(),
            spokenAck = spokenAck.trim(),
            enabled = true
        )
        val next = listOf(newItem) + _customSkills.value
        persistCustomSkills(context, next)
    }

    fun toggleCustomSkill(context: Context, id: String, enabled: Boolean) {
        ensureLoaded(context)
        persistCustomSkills(
            context,
            _customSkills.value.map { if (it.id == id) it.copy(enabled = enabled) else it }
        )
    }

    fun deleteCustomSkill(context: Context, id: String) {
        ensureLoaded(context)
        persistCustomSkills(context, _customSkills.value.filterNot { it.id == id })
    }

    fun match(context: Context, rawInput: String): SkillMatch? {
        ensureLoaded(context)
        val norm = rawInput.trim().lowercase().trimEnd('.', '!', '?', ',')
        if (norm.isEmpty()) return null

        // 1. User-allotted custom skills take top priority
        for (custom in _customSkills.value) {
            if (!custom.enabled) continue
            val trig = custom.triggerPhrase.trim().lowercase()
            if (trig.isNotEmpty() && (norm == trig || norm.startsWith("$trig "))) {
                val remainder = rawInput.trim().drop(trig.length).trim()
                val argVal = custom.paramValue.ifBlank { remainder }
                return when (custom.action) {
                    "QUICK_REPLY" -> SkillMatch.InstantReply(
                        skillName = "Custom(${custom.triggerPhrase})",
                        replyText = custom.spokenAck.ifBlank { custom.paramValue.ifBlank { "Yes, Sir." } }
                    )
                    else -> SkillMatch.DirectAction(
                        skillName = "Custom(${custom.action})",
                        action = custom.action,
                        params = paramMapForAction(custom.action, argVal),
                        spokenAck = custom.spokenAck.ifBlank { "On it, Sir." }
                    )
                }
            }
        }

        val enabledIds = _builtInSkills.value.filter { it.enabled }.map { it.id }.toSet()

        // 2. Instant greeting & creator replies (0ms)
        if ("greeting" in enabledIds) {
            greetingExact[norm]?.let { reply ->
                return SkillMatch.InstantReply("Greeting", reply)
            }
        }

        // 3. Built-in fast device skills via FastOfflineCommandRouter
        val fast = FastOfflineCommandRouter.resolve(rawInput) ?: return null
        return when (fast) {
            is FastOfflineCommandRouter.FastResult.InstantReply -> {
                if ("time_date" in enabledIds) SkillMatch.InstantReply("Time/Date", fast.replyText) else null
            }
            is FastOfflineCommandRouter.FastResult.DirectAction -> {
                val category = when (fast.action) {
                    "OPEN_APP" -> "open_app"
                    "CLOSE_APP" -> "close_app"
                    "GO_BACK", "GO_HOME", "SWITCH_APP", "GET_ACTIVE_APP" -> "navigation"
                    "TOGGLE_WIFI", "TOGGLE_BLUETOOTH", "TOGGLE_FLASHLIGHT", "TOGGLE_DND",
                    "TOGGLE_MOBILE_DATA", "TOGGLE_HOTSPOT", "TOGGLE_AUTO_BRIGHTNESS",
                    "SET_BRIGHTNESS", "SET_VOLUME", "SET_RINGER_MODE", "GET_SYSTEM_INFO" -> "system_controls"
                    "PLAY_MUSIC", "PAUSE_MUSIC", "RESUME_MUSIC", "NEXT_TRACK", "PREV_TRACK" -> "media_music"
                    "GET_WEATHER" -> "weather"
                    "MAKE_CALL", "ANSWER_INCOMING_CALL", "END_ACTIVE_CALL" -> "make_call"
                    "LIST_CALENDAR_TODAY", "LIST_CALENDAR_WEEK", "SET_REMINDER",
                    "CREATE_CALENDAR_EVENT", "CREATE_TASK" -> "calendar"
                    "UPDATE_PREFERENCE", "RECALL_MEMORY", "FORGET_MEMORY" -> "memory"
                    "LOCK_SCREEN" -> "lock_phone"
                    "TAKE_SCREENSHOT" -> "take_screenshot"
                    "WEB_SEARCH" -> "web_search"
                    "MUTE_DEAFEN", "MATRIX_SHUTDOWN" -> "voice_control"
                    else -> null
                }
                if (category == null || category in enabledIds) {
                    SkillMatch.DirectAction("Skill(${fast.action})", fast.action, fast.params, fast.spokenAck)
                } else {
                    null
                }
            }
        }
    }

    private fun paramMapForAction(action: String, value: String): Map<String, String> = when (action) {
        "OPEN_APP", "CLOSE_APP" -> mapOf("appName" to value)
        "MAKE_CALL" -> mapOf("contact" to value)
        "WEB_SEARCH" -> mapOf("query" to value)
        else -> if (value.isNotBlank()) mapOf("value" to value) else emptyMap()
    }

    private fun persistCustomSkills(context: Context, list: List<CustomSkill>) {
        _customSkills.value = list
        val arr = JSONArray()
        list.forEach { item ->
            arr.put(JSONObject().apply {
                put("id", item.id)
                put("triggerPhrase", item.triggerPhrase)
                put("action", item.action)
                put("paramValue", item.paramValue)
                put("spokenAck", item.spokenAck)
                put("enabled", item.enabled)
            })
        }
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_CUSTOM_SKILLS, arr.toString())
            .apply()
    }

    private fun parseCustomSkills(raw: String): List<CustomSkill> = runCatching {
        val arr = JSONArray(raw)
        buildList {
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                add(
                    CustomSkill(
                        id = o.optString("id", UUID.randomUUID().toString()),
                        triggerPhrase = o.optString("triggerPhrase", ""),
                        action = o.optString("action", "OPEN_APP"),
                        paramValue = o.optString("paramValue", ""),
                        spokenAck = o.optString("spokenAck", ""),
                        enabled = o.optBoolean("enabled", true)
                    )
                )
            }
        }
    }.getOrDefault(emptyList())
}

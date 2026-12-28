package com.example.jarvisroamie

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale
import java.util.UUID

data class Commitment(
    val id: String,
    val task: String,
    val remindAtMillis: Long,
    val reminded: Boolean = false,
    val done: Boolean = false
)

data class ChatMessage(val role: String, val content: String)

data class AiConfig(
    val mode: String = "OFFLINE",
    val endpoint: String = "",
    val apiKey: String = "",
    val model: String = ""
) {
    val isGemini: Boolean
        get() = mode.equals("GEMINI", true) ||
            endpoint.contains("generativelanguage.googleapis.com", true)

    val isConfigured: Boolean
        get() = mode != "OFFLINE" && endpoint.isNotBlank() &&
            (!isGemini || apiKey.isNotBlank())
}

enum class OrbCharacter {
    ARC_REACTOR,
    HAL_EYE,
    CUTE_BOT,
    PULSE_DOT,
    TRIANGLE
}

enum class JarvisTheme(
    val primary: String,
    val background: String,
    val panel: String,
    val border: String,
    val label: String
) {
    JARVIS_BLUE("#00D4FF", "#060D1A", "#0C1A2E", "#1A3A5C", "JARVIS Blue"),
    FRIDAY_ORANGE("#FF9100", "#1A0F00", "#2E1A0C", "#5C3A1A", "FRIDAY Orange"),
    EDITH_RED("#FF1744", "#1A0008", "#2E0C14", "#5C1A2A", "EDITH Red"),
    ULTRON_DARK("#B388FF", "#0A0014", "#1A0C2E", "#3A1A5C", "ULTRON Dark")
}

/** Private, on-device memory. API keys are never written to logs or backup. */
class MemoryStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences(
        "jarvis_prefs",
        Context.MODE_PRIVATE
    )

    fun saveAiConfig(config: AiConfig) {
        prefs.edit()
            .putString("ai_mode", config.mode.uppercase(Locale.ROOT))
            .putString("ai_endpoint", config.endpoint.trim().removeSuffix("/"))
            .putString("ai_key", config.apiKey.trim())
            .putString("ai_model", config.model.trim())
            .apply()
    }

    fun getAiConfig(): AiConfig {
        val mode = prefs.getString("ai_mode", "OFFLINE")?.uppercase(Locale.ROOT) ?: "OFFLINE"
        val endpoint = prefs.getString("ai_endpoint", "")?.trim().orEmpty()
        val model = prefs.getString("ai_model", "")?.trim().orEmpty()
        return AiConfig(
            mode = mode,
            endpoint = endpoint,
            apiKey = prefs.getString("ai_key", "")?.trim().orEmpty(),
            model = model.ifBlank { defaultModel(mode, endpoint) }
        )
    }

    private fun defaultModel(mode: String, endpoint: String): String = when {
        mode == "GEMINI" || endpoint.contains("generativelanguage.googleapis.com", true) ->
            "gemini-3.8-flash"
        else -> "gpt-4o-mini"
    }

    fun saveCharacter(character: OrbCharacter) {
        prefs.edit().putString("orb_character", character.name).apply()
    }

    fun getCharacter(): OrbCharacter = enumOrDefault(
        prefs.getString("orb_character", OrbCharacter.ARC_REACTOR.name),
        OrbCharacter.ARC_REACTOR
    )

    fun saveTheme(theme: JarvisTheme) {
        prefs.edit().putString("theme", theme.name).apply()
    }

    fun getTheme(): JarvisTheme = enumOrDefault(
        prefs.getString("theme", JarvisTheme.JARVIS_BLUE.name),
        JarvisTheme.JARVIS_BLUE
    )

    private fun <T : Enum<T>> enumOrDefault(value: String?, default: T): T {
        if (value == null) return default
        return default.javaClass.enumConstants?.firstOrNull { it.name == value } ?: default
    }

    fun saveUserName(name: String) {
        prefs.edit().putString("user_name", name.trim().take(40)).apply()
    }

    fun getUserName(): String = prefs.getString("user_name", "") ?: ""

    fun savePreference(key: String, value: String) {
        val normalizedKey = key.lowercase(Locale.ROOT).trim().take(40)
        if (normalizedKey.isBlank() || value.isBlank()) return
        val preferences = getPreferences().toMutableMap()
        preferences[normalizedKey] = value.trim()
        val json = JSONObject()
        preferences.forEach { (key, value) -> json.put(key, value) }
        prefs.edit().putString("user_preferences", json.toString()).apply()
    }

    fun getPreferences(): Map<String, String> {
        val raw = prefs.getString("user_preferences", "{}") ?: return emptyMap()
        return try {
            val json = JSONObject(raw)
            buildMap {
                val keys = json.keys()
                while (keys.hasNext()) {
                    val key = keys.next()
                    json.optString(key).takeIf { it.isNotBlank() }?.let { put(key, it) }
                }
            }
        } catch (_: Exception) {
            emptyMap()
        }
    }

    fun getPreferencesSummary(): String {
        val preferences = getPreferences()
        if (preferences.isEmpty()) return "No saved preferences."
        return preferences.entries.joinToString("; ") { "${it.key}: ${it.value}" }
    }

    fun addCommitment(task: String, delayMinutes: Int = 10): Commitment {
        val cleanTask = task.trim()
        if (cleanTask.isBlank()) throw IllegalArgumentException("Reminder task is empty")
        val commitment = Commitment(
            id = UUID.randomUUID().toString(),
            task = cleanTask,
            remindAtMillis = System.currentTimeMillis() + delayMinutes.coerceAtLeast(1) * 60_000L
        )
        saveCommitments(getCommitments() + commitment)
        return commitment
    }

    fun addReminder(request: ReminderRequest): Commitment {
        val commitment = Commitment(
            id = UUID.randomUUID().toString(),
            task = request.task,
            remindAtMillis = request.remindAtMillis
        )
        saveCommitments(getCommitments() + commitment)
        return commitment
    }

    fun getCommitments(): List<Commitment> {
        val raw = prefs.getString("commitments", "[]") ?: return emptyList()
        return try {
            val array = JSONArray(raw)
            buildList {
                for (index in 0 until array.length()) {
                    val item = array.optJSONObject(index) ?: continue
                    val id = item.optString("id").ifBlank { UUID.randomUUID().toString() }
                    val task = item.optString("task").trim()
                    val time = item.optLong("remindAtMillis", 0L)
                    if (task.isNotBlank() && time > 0) {
                        add(Commitment(
                            id = id,
                            task = task,
                            remindAtMillis = time,
                            reminded = item.optBoolean("reminded"),
                            done = item.optBoolean("done")
                        ))
                    }
                }
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun getActiveCommitments(): List<Commitment> = getCommitments().filter { !it.done }

    fun getDueReminders(nowMillis: Long = System.currentTimeMillis()): List<Commitment> =
        getCommitments().filter { !it.done && !it.reminded && it.remindAtMillis <= nowMillis }

    fun markReminded(id: String) {
        saveCommitments(getCommitments().map { if (it.id == id) it.copy(reminded = true) else it })
    }

    fun markDoneByKeyword(keyword: String): Boolean {
        val key = keyword.lowercase(Locale.ROOT).trim()
        if (key.isBlank()) return false
        var matched = false
        val updated = getCommitments().map { item ->
            if (!item.done && (key == "all" || item.task.lowercase(Locale.ROOT).contains(key))) {
                matched = true
                item.copy(done = true)
            } else item
        }
        if (matched) saveCommitments(updated)
        return matched
    }

    fun clearAllCommitments() {
        saveCommitments(emptyList())
    }

    private fun saveCommitments(list: List<Commitment>) {
        val array = JSONArray()
        list.forEach { item ->
            array.put(JSONObject()
                .put("id", item.id)
                .put("task", item.task)
                .put("remindAtMillis", item.remindAtMillis)
                .put("reminded", item.reminded)
                .put("done", item.done))
        }
        prefs.edit().putString("commitments", array.toString()).apply()
    }

    /** A bounded conversation window keeps follow-up questions in context. */
    fun addChatMessage(role: String, content: String) {
        val cleanRole = if (role == "assistant") "assistant" else "user"
        val cleanContent = content.trim()
        if (cleanContent.isBlank()) return
        val messages = getConversation().toMutableList()
        messages.add(ChatMessage(cleanRole, cleanContent))
        while (messages.size > 24) messages.removeAt(0)
        val array = JSONArray()
        messages.forEach { array.put(JSONObject().put("role", it.role).put("content", it.content)) }
        prefs.edit().putString("conversation", array.toString()).apply()
    }

    fun getConversation(): List<ChatMessage> {
        val raw = prefs.getString("conversation", "[]") ?: return emptyList()
        return try {
            val array = JSONArray(raw)
            buildList {
                for (index in 0 until array.length()) {
                    val item = array.optJSONObject(index) ?: continue
                    val content = item.optString("content").trim()
                    if (content.isNotBlank()) {
                        add(ChatMessage(
                            role = if (item.optString("role") == "assistant") "assistant" else "user",
                            content = content
                        ))
                    }
                }
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun clearConversation() {
        prefs.edit().remove("conversation").apply()
    }

    fun saveSelectedFolder(uri: String?) {
        prefs.edit().putString("selected_folder", uri).apply()
    }

    fun getSelectedFolder(): String? = prefs.getString("selected_folder", null)
}

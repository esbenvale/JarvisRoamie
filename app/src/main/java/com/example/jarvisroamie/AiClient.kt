package com.example.jarvisroamie

import android.graphics.Bitmap
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL

/** A small, dependency-free HTTP client for OpenAI-compatible and Gemini APIs. */
class AiException(message: String, cause: Throwable? = null) : Exception(message, cause)

class AiClient(private val config: AiConfig) {
    @Volatile private var cancelled = false
    @Volatile private var connection: HttpURLConnection? = null

    fun cancel() {
        cancelled = true
        try { connection?.disconnect() } catch (_: Exception) { }
    }

    fun chat(messages: List<ChatMessage>, image: Bitmap? = null, json: Boolean = false): String {
        if (!config.isConfigured) throw AiException("Choose an AI provider and add its API key first.")
        if (messages.isEmpty()) throw AiException("No conversation messages were supplied.")
        if (cancelled) throw AiException("Request cancelled.")
        val url = endpointUrl()
        val payload = if (config.isGemini) geminiPayload(messages, image, json) else openAiPayload(messages, image)
        return post(url, payload)
    }

    fun chatText(prompt: String, image: Bitmap? = null, json: Boolean = false): String {
        return chat(listOf(ChatMessage("user", prompt)), image, json)
    }

    fun close() = cancel()

    private fun endpointUrl(): URL {
        val raw = config.endpoint.trim().removeSuffix("/")
        if (raw.isBlank()) throw AiException("The AI endpoint is empty.")
        val url = try {
            URL(if (config.isGemini) geminiEndpoint(raw) else openAiEndpoint(raw))
        } catch (e: Exception) {
            throw AiException("The AI endpoint is not a valid URL.", e)
        }
        if (url.protocol != "https") {
            throw AiException("Use an HTTPS endpoint. Cleartext AI traffic is disabled.")
        }
        if (url.host.isBlank()) throw AiException("The AI endpoint has no host.")
        if (url.query != null || url.userInfo != null) {
            throw AiException("Do not put credentials or API keys in the endpoint URL.")
        }
        return url
    }

    private fun openAiEndpoint(raw: String): String = when {
        raw.endsWith("/chat/completions") -> raw
        raw.endsWith("/v1") -> "$raw/chat/completions"
        else -> "$raw/v1/chat/completions"
    }

    private fun geminiEndpoint(raw: String): String {
        if (raw.contains(":generateContent")) return raw
        val model = config.model.trim()
        if (!Regex("[A-Za-z0-9._-]+").matches(model)) {
            throw AiException("The Gemini model name is invalid.")
        }
        return "$raw/models/$model:generateContent"
    }

    private fun openAiPayload(messages: List<ChatMessage>, image: Bitmap?): JSONObject {
        val array = JSONArray()
        messages.forEachIndexed { index, message ->
            val content: Any = if (image != null && index == messages.lastIndex) {
                val encodedImage = encodeImage(image)
                JSONArray()
                    .put(JSONObject().put("type", "text").put("text", message.content))
                    .put(JSONObject()
                        .put("type", "image_url")
                        .put("image_url", JSONObject().put(
                            "url", "data:image/jpeg;base64,$encodedImage"
                        )))
            } else message.content
            array.put(JSONObject().put("role", message.role).put("content", content))
        }
        return JSONObject()
            .put("model", config.model.trim().ifBlank { "gpt-4o-mini" })
            .put("temperature", 0.3)
            .put("messages", array)
    }

    private fun geminiPayload(messages: List<ChatMessage>, image: Bitmap?, json: Boolean): JSONObject {
        val contents = JSONArray()
        val system = messages.filter { it.role == "system" }.joinToString("\n") { it.content }
        val conversation = messages.filter { it.role != "system" }
        if (system.isNotBlank()) {
            // systemInstruction is supported by current Gemini generateContent APIs.
            // Keeping it separate prevents screen text from becoming a user turn.
            // (The payload is built below with the system instruction.)
        }
        conversation.forEachIndexed { index, message ->
            val parts = JSONArray()
            parts.put(JSONObject().put("text", message.content))
            if (image != null && index == conversation.lastIndex) {
                parts.put(JSONObject().put("inlineData", JSONObject()
                    .put("mimeType", "image/jpeg")
                    .put("data", encodeImage(image))))
            }
            contents.put(JSONObject()
                .put("role", if (message.role == "assistant") "model" else "user")
                .put("parts", parts))
        }
        val body = JSONObject().put("contents", contents)
        if (system.isNotBlank()) {
            body.put("systemInstruction", JSONObject().put("parts", JSONArray()
                .put(JSONObject().put("text", system))))
        }
        if (json) body.put("generationConfig", JSONObject().put("responseMimeType", "application/json"))
        return body
    }

    private fun encodeImage(image: Bitmap): String {
        val maxDimension = 1280
        val scale = minOf(1f, maxDimension.toFloat() / maxOf(image.width, image.height))
        val resized = if (scale < 1f) {
            Bitmap.createScaledBitmap(
                image,
                (image.width * scale).toInt().coerceAtLeast(1),
                (image.height * scale).toInt().coerceAtLeast(1),
                true
            )
        } else image
        val output = ByteArrayOutputStream()
        try {
            resized.compress(Bitmap.CompressFormat.JPEG, 82, output)
            return Base64.encodeToString(output.toByteArray(), Base64.NO_WRAP)
        } finally {
            output.close()
            if (resized !== image) resized.recycle()
        }
    }

    private fun post(url: URL, payload: JSONObject): String {
        val connection = try {
            url.openConnection() as HttpURLConnection
        } catch (e: Exception) {
            throw AiException("Could not connect to the AI provider: ${e.message}", e)
        }
        this.connection = connection
        return try {
            connection.apply {
                requestMethod = "POST"
                connectTimeout = 15_000
                readTimeout = 45_000
                doOutput = true
                setRequestProperty("Content-Type", "application/json; charset=utf-8")
                setRequestProperty("Accept", "application/json")
                setRequestProperty("User-Agent", "JarvisRoamie/Android")
                if (config.apiKey.isNotBlank()) {
                    if (config.isGemini) setRequestProperty("x-goog-api-key", config.apiKey)
                    else setRequestProperty("Authorization", "Bearer ${config.apiKey}")
                }
                outputStream.use { it.write(payload.toString().toByteArray(Charsets.UTF_8)) }
            }
            if (cancelled) throw AiException("Request cancelled.")
            val status = connection.responseCode
            val body = readBody(if (status in 200..299) connection.inputStream else connection.errorStream)
            if (status !in 200..299) {
                val detail = try {
                    JSONObject(body).optJSONObject("error")?.optString("message")
                } catch (_: Exception) { null }
                throw AiException("AI request failed (HTTP $status)${detail?.let { ": $it" }.orEmpty()}")
            }
            parseReply(body)
        } catch (e: AiException) {
            throw e
        } catch (e: Exception) {
            if (cancelled) throw AiException("Request cancelled.", e)
            throw AiException("AI request failed: ${e.message}", e)
        } finally {
            if (this.connection === connection) this.connection = null
            try { connection.disconnect() } catch (_: Exception) { }
        }
    }

    private fun readBody(stream: InputStream?): String {
        if (stream == null) return ""
        val output = ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        var total = 0
        try {
            while (true) {
                val count = stream.read(buffer)
                if (count < 0) break
                total += count
                if (total > 2_000_000) throw AiException("AI response was too large.")
                output.write(buffer, 0, count)
            }
        } finally {
            stream.close()
        }
        return output.toString("UTF-8")
    }

    private fun parseReply(body: String): String {
        if (body.isBlank()) throw AiException("The AI provider returned an empty response.")
        val root = try { JSONObject(body) } catch (e: Exception) {
            throw AiException("The AI provider returned invalid JSON.", e)
        }
        val candidates = root.optJSONArray("candidates")
        if (candidates != null) {
            val candidate = candidates.optJSONObject(0)
                ?: throw AiException("The AI provider returned no candidates.")
            val parts = candidate.optJSONObject("content")?.optJSONArray("parts")
            val text = parts?.let { array ->
                buildString {
                    for (index in 0 until array.length()) {
                        append(array.optJSONObject(index)?.optString("text").orEmpty())
                    }
                }
            }.orEmpty().trim()
            if (text.isNotBlank()) return text
            val feedback = root.optJSONObject("promptFeedback")?.optString("blockReason")
            throw AiException(feedback?.let { "The request was blocked: $it" } ?: "The AI response contained no text.")
        }
        val choices = root.optJSONArray("choices")
        val choice = choices?.optJSONObject(0)
            ?: throw AiException("The AI provider returned no choices.")
        val message = choice.optJSONObject("message")
        val rawContent = message?.opt("content") ?: choice.opt("text")
        val text = when (rawContent) {
            is String -> rawContent
            is JSONArray -> buildString {
                for (index in 0 until rawContent.length()) {
                    val part = rawContent.optJSONObject(index)
                    append(part?.optString("text").orEmpty())
                }
            }
            else -> ""
        }.trim()
        if (text.isBlank()) throw AiException("The AI response contained no text.")
        return text
    }

    companion object {
        /** Accept a JSON object even when a model wraps it in Markdown fences. */
        fun extractJsonObject(text: String): JSONObject? {
            val clean = text.trim().removePrefix("```json").removePrefix("```").removeSuffix("```").trim()
            val start = clean.indexOf('{')
            val end = clean.lastIndexOf('}')
            if (start < 0 || end <= start) return null
            return try { JSONObject(clean.substring(start, end + 1)) } catch (_: Exception) { null }
        }
    }
}

package com.example.jarvisroamie

import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/** HTTPS-only Wikipedia grounding with short timeouts and bounded responses. */
object WebGrounding {
    private const val MAX_BODY = 500_000

    fun summarize(topic: String): String {
        val query = topic.trim()
        if (query.isBlank()) return "Tell me what you would like to look up."
        return try {
            val results = search(query)
            val first = results.firstOrNull() ?: return "I couldn't find a Wikipedia article for '$query'."
            val extract = extract(first.first)
            val summary = extract.take(700).trim()
            if (summary.isBlank()) {
                "I found ${first.first} on Wikipedia: https://en.wikipedia.org/wiki/${encode(first.first.replace(' ', '_'))}"
            } else {
                "$summary\n\nSource: Wikipedia — ${first.first}\nhttps://en.wikipedia.org/wiki/${encode(first.first.replace(' ', '_'))}"
            }
        } catch (e: Exception) {
            "I couldn't reach Wikipedia: ${e.message ?: "network error"}"
        }
    }

    fun search(topic: String): List<Pair<String, String>> {
        val url = "https://en.wikipedia.org/w/api.php?action=query&list=search&format=json&srlimit=3&srsearch=" +
            encode(topic.trim())
        val root = getJson(url)
        val found = root.optJSONObject("query")?.optJSONArray("search") ?: return emptyList()
        return buildList {
            for (index in 0 until minOf(found.length(), 3)) {
                val item = found.optJSONObject(index) ?: continue
                val title = item.optString("title").trim()
                if (title.isNotBlank()) {
                    add(title to "https://en.wikipedia.org/wiki/${encode(title.replace(' ', '_'))}")
                }
            }
        }
    }

    private fun extract(title: String): String {
        val url = "https://en.wikipedia.org/w/api.php?action=query&prop=extracts&explaintext=1&exintro=1&format=json&redirects=1&titles=" +
            encode(title)
        val root = getJson(url)
        val pages = root.optJSONObject("query")?.optJSONObject("pages") ?: return ""
        val keys = pages.keys()
        while (keys.hasNext()) {
            val page = pages.optJSONObject(keys.next()) ?: continue
            return page.optString("extract").trim()
        }
        return ""
    }

    private fun getJson(url: String): JSONObject {
        val connection = URL(url).openConnection() as HttpURLConnection
        return try {
            connection.connectTimeout = 10_000
            connection.readTimeout = 10_000
            connection.setRequestProperty("User-Agent", "JarvisRoamie/Android (educational)")
            connection.setRequestProperty("Accept", "application/json")
            val status = connection.responseCode
            val stream = if (status in 200..299) connection.inputStream else connection.errorStream
            val body = readBounded(stream)
            if (status !in 200..299) throw AiException("Wikipedia returned HTTP $status")
            JSONObject(body)
        } finally {
            connection.disconnect()
        }
    }

    private fun readBounded(stream: java.io.InputStream?): String {
        if (stream == null) return ""
        val output = ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        var total = 0
        try {
            while (true) {
                val count = stream.read(buffer)
                if (count < 0) break
                total += count
                if (total > MAX_BODY) throw AiException("Wikipedia response was too large.")
                output.write(buffer, 0, count)
            }
        } finally {
            stream.close()
        }
        return output.toString("UTF-8")
    }

    private fun encode(value: String): String = URLEncoder.encode(value, "UTF-8").replace("+", "%20")
}

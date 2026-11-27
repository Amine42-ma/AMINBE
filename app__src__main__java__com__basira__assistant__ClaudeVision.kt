package com.basira.assistant

import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

class ApiException(val code: Int) : Exception("HTTP $code")

/** Maps an API/network failure to a spoken message. */
fun apiErrorRes(e: Throwable): Int = when {
    e is ApiException && (e.code == 401 || e.code == 403) -> R.string.err_key
    e is ApiException && e.code == 429 -> R.string.err_busy
    e is IOException -> R.string.err_network
    else -> R.string.err_generic
}

object ClaudeVision {
    private const val MODEL = "claude-haiku-5-5"
    private const val API_URL = "https://api.anthropic.com/v1/messages"

    /** Sends one JPEG (base64) with a prompt. Call off the main thread. */
    fun describe(apiKey: String, jpegBase64: String, prompt: String, maxTokens: Int = 500): Result<String> =
        runCatching {
            val image = JSONObject()
                .put("type", "image")
                .put(
                    "source",
                    JSONObject()
                        .put("type", "base64")
                        .put("media_type", "image/jpeg")
                        .put("data", jpegBase64)
                )
            val text = JSONObject().put("type", "text").put("text", prompt)
            val body = JSONObject()
                .put("model", MODEL)
                .put("max_tokens", maxTokens)
                .put(
                    "messages",
                    JSONArray().put(
                        JSONObject()
                            .put("role", "user")
                            .put("content", JSONArray().put(image).put(text))
                    )
                )
            post(apiKey, body, 45000)
        }

    /** Answers a question using Claude with web search (falls back to no search). Off the main thread. */
    fun search(apiKey: String, query: String, system: String): Result<String> {
        fun body(withSearch: Boolean): JSONObject {
            val b = JSONObject()
                .put("model", MODEL)
                .put("max_tokens", 700)
                .put("system", system)
                .put(
                    "messages",
                    JSONArray().put(JSONObject().put("role", "user").put("content", query))
                )
            if (withSearch) {
                b.put(
                    "tools",
                    JSONArray().put(
                        JSONObject()
                            .put("type", "web_search_20250305")
                            .put("name", "web_search")
                            .put("max_uses", 3)
                    )
                )
            }
            return b
        }

        val first = runCatching { post(apiKey, body(true), 60000) }
        val err = first.exceptionOrNull()
        if (err is ApiException && err.code == 400) {
            return runCatching { post(apiKey, body(false), 45000) }
        }
        return first
    }

    private fun post(apiKey: String, body: JSONObject, readTimeout: Int): String {
        val conn = URL(API_URL).openConnection() as HttpURLConnection
        try {
            conn.requestMethod = "POST"
            conn.connectTimeout = 15000
            conn.readTimeout = readTimeout
            conn.doOutput = true
            conn.setRequestProperty("content-type", "application/json")
            conn.setRequestProperty("x-api-key", apiKey)
            conn.setRequestProperty("anthropic-version", "2023-06-01")
            conn.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }

            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val response = stream?.bufferedReader()?.use { it.readText() } ?: ""
            if (code !in 200..299) throw ApiException(code)

            val content = JSONObject(response).getJSONArray("content")
            return buildString {
                for (i in 0 until content.length()) {
                    val block = content.getJSONObject(i)
                    if (block.optString("type") == "text") append(block.getString("text"))
                }
            }.trim()
        } finally {
            conn.disconnect()
        }
    }
}

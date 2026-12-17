package com.myfinance.ai

import com.myfinance.core.AssistantAnswer
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * Optional rewrite of an answer the app has already calculated.
 * The model is instructed not to change figures. The local answer remains the source of the numbers.
 */
object AiNarrator {
    fun rewrite(answer: AssistantAnswer, baseUrl: String, apiKey: String): String? {
        if (!baseUrl.startsWith("https://")) return null
        if (apiKey.isBlank()) return null
        val facts = JSONObject()
            .put("title", answer.title)
            .put("summary", answer.summary)
            .put("action", answer.action)
            .put("effect", answer.effect)
            .put("assumptions", answer.assumptions.joinToString("\n"))
            .put(
                "figures",
                answer.figures.joinToString("\n") { "${it.label}: ${it.amountMinor} minor units" }
            )
        val body = JSONObject()
            .put("model", "gpt-4o-mini")
            .put(
                "messages",
                org.json.JSONArray()
                    .put(
                        JSONObject()
                            .put("role", "system")
                            .put(
                                "content",
                                "You explain a personal finance answer. Use only the numbers in the user message. Do not invent income, expenses, balances, or dates. If a figure is missing, say it is not in the records. Keep the same meaning."
                            )
                    )
                    .put(JSONObject().put("role", "user").put("content", facts.toString()))
            )
        val endpoint = baseUrl.trimEnd('/') + "/v1/chat/completions"
        val connection = (URL(endpoint).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 15000
            readTimeout = 20000
            doOutput = true
            setRequestProperty("Content-Type", "application/json")
            setRequestProperty("Authorization", "Bearer $apiKey")
        }
        return try {
            connection.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
            if (connection.responseCode !in 200..299) return null
            val text = connection.inputStream.bufferedReader().readText()
            JSONObject(text).getJSONArray("choices").getJSONObject(0).getJSONObject("message").getString("content")
        } catch (_: Exception) {
            null
        } finally {
            connection.disconnect()
        }
    }
}

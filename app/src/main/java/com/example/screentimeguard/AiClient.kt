package com.example.screentimeguard

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/** Erreur renvoyée par le service (code HTTP + message lisible). */
class AiHttpException(val code: Int, message: String) : Exception(message)

/**
 * Client minimal pour tout service qui accepte le format « /chat/completions »
 * (Gemini en mode compatible OpenAI, Groq, OpenRouter, Mistral, Ollama...).
 * Utilisé par le bilan IA (AiInsights.kt) et la vérification de la raison (ReasonJudge.kt).
 */
object AiClient {

    // Erreurs temporaires du service : cela vaut la peine de réessayer.
    private val RETRYABLE_CODES = setOf(429, 500, 502, 503, 504)

    /**
     * Envoie un message et renvoie l'objet JSON contenu dans la réponse du modèle.
     * [retries] = nombre de nouveaux essais en cas d'erreur temporaire (503, 429...),
     * avec une attente de plus en plus longue entre les essais.
     */
    suspend fun chatJson(
        config: AiConfig,
        systemPrompt: String,
        userContent: String,
        connectTimeoutMs: Int = 15_000,
        readTimeoutMs: Int = 30_000,
        retries: Int = 2
    ): Result<JSONObject> = withContext(Dispatchers.IO) {
        var attempt = 0
        while (true) {
            try {
                return@withContext Result.success(
                    request(config, systemPrompt, userContent, connectTimeoutMs, readTimeoutMs)
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: AiHttpException) {
                if (e.code in RETRYABLE_CODES && attempt < retries) {
                    attempt++
                    delay(1_500L * attempt)
                    continue
                }
                return@withContext Result.failure(e)
            } catch (e: Exception) {
                return@withContext Result.failure(e)
            }
        }
        @Suppress("UNREACHABLE_CODE")
        Result.failure(IllegalStateException("Erreur inattendue."))
    }

    private fun request(
        config: AiConfig,
        systemPrompt: String,
        userContent: String,
        connectTimeoutMs: Int,
        readTimeoutMs: Int
    ): JSONObject {
        val body = JSONObject()
            .put("model", config.model)
            .put("temperature", 0.2)
            .put(
                "messages",
                JSONArray()
                    .put(JSONObject().put("role", "system").put("content", systemPrompt))
                    .put(JSONObject().put("role", "user").put("content", userContent))
            )

        val url = URL(config.baseUrl.trimEnd('/') + "/chat/completions")
        val conn = url.openConnection() as HttpURLConnection
        try {
            conn.requestMethod = "POST"
            conn.connectTimeout = connectTimeoutMs
            conn.readTimeout = readTimeoutMs
            conn.doOutput = true
            conn.setRequestProperty("Content-Type", "application/json")
            conn.setRequestProperty("Authorization", "Bearer ${config.apiKey}")
            conn.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }

            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val text = stream?.bufferedReader()?.use { it.readText() } ?: ""

            if (code !in 200..299) throw AiHttpException(code, describeError(code, text))
            return extractJson(text)
        } finally {
            conn.disconnect()
        }
    }

    private fun describeError(code: Int, body: String): String {
        val base = when (code) {
            400 -> "Requête refusée (400) : vérifiez le nom du modèle."
            401, 403 -> "Clé API refusée ($code) : vérifiez la clé."
            404 -> "Adresse ou modèle introuvable (404)."
            429 -> "Limite gratuite atteinte (429) : réessayez plus tard."
            500, 502, 503, 504 ->
                "Service temporairement indisponible ($code) : réessayez dans un instant ou changez de modèle."
            else -> "Erreur du service ($code)."
        }
        val detail = providerMessage(body)
        return if (detail.isBlank()) base else "$base Détail : $detail"
    }

    /** Lit le message d'erreur du fournisseur, qu'il soit dans un objet ou dans un tableau. */
    private fun providerMessage(body: String): String {
        return try {
            val trimmed = body.trim()
            val obj = if (trimmed.startsWith("[")) JSONArray(trimmed).getJSONObject(0) else JSONObject(trimmed)
            obj.optJSONObject("error")?.optString("message").orEmpty().take(160)
        } catch (e: Exception) {
            ""
        }
    }

    /** Extrait le JSON de la réponse, même si le modèle l'entoure de ```json ... ```. */
    private fun extractJson(rawResponse: String): JSONObject {
        val content = JSONObject(rawResponse)
            .getJSONArray("choices")
            .getJSONObject(0)
            .getJSONObject("message")
            .getString("content")

        val start = content.indexOf('{')
        val end = content.lastIndexOf('}')
        if (start < 0 || end <= start) throw IllegalStateException("Réponse inattendue du modèle.")
        return JSONObject(content.substring(start, end + 1))
    }
}
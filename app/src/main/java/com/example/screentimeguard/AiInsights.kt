package com.example.screentimeguard

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

/*
 * Bilan d'usage rédigé par un modèle de langage (LLM).
 *
 * Principe : l'application n'envoie QUE des totaux (nom de l'app, minutes, nombre
 * d'ouvertures) pour la période affichée. Aucune horodatage détaillé, aucun contenu.
 * Le fournisseur est interchangeable : tout service qui accepte le format
 * « /chat/completions » (Gemini, Groq, OpenRouter, Mistral, Ollama...) fonctionne.
 */

// ---------------------------------------------------------------------------
// 1. Réglages (clé API, adresse du fournisseur, nom du modèle)
// ---------------------------------------------------------------------------

data class AiConfig(
    val baseUrl: String,
    val model: String,
    val apiKey: String
) {
    val isComplete: Boolean
        get() = baseUrl.isNotBlank() && model.isNotBlank() && apiKey.isNotBlank()
}

object AiSettingsRepository {

    private const val PREFS_NAME = "ai_prefs"

    // Adresse du mode compatible OpenAI de Gemini ; modifiable dans l'écran.
    private const val DEFAULT_BASE_URL = "https://generativelanguage.googleapis.com/v1beta/openai"

    fun load(context: Context): AiConfig {
        val p = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return AiConfig(
            baseUrl = p.getString("base_url", DEFAULT_BASE_URL) ?: DEFAULT_BASE_URL,
            model = p.getString("model", "") ?: "",
            apiKey = p.getString("api_key", "") ?: ""
        )
    }

    fun save(context: Context, config: AiConfig) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString("base_url", config.baseUrl.trim())
            .putString("model", config.model.trim())
            .putString("api_key", config.apiKey.trim())
            .apply()
    }
}

// ---------------------------------------------------------------------------
// 2. Appel du modèle
// ---------------------------------------------------------------------------

data class AiInsight(val summary: String, val tips: List<String>)

object AiInsightsRepository {

    private const val MAX_APPS_SENT = 8

    /** Données minimales envoyées au modèle : totaux par application, rien d'autre. */
    fun buildUsagePayload(data: StatsData, periodLabel: String): JSONObject {
        val apps = JSONArray()
        data.summaries.take(MAX_APPS_SENT).forEach { s ->
            apps.put(
                JSONObject()
                    .put("app", s.appName)
                    .put("minutes", s.totalDurationMs / 60_000L)
                    .put("ouvertures", s.sessionCount)
            )
        }
        return JSONObject()
            .put("periode", periodLabel)
            .put("total_minutes", data.totalMs / 60_000L)
            .put("applications", apps)
    }

    private const val SYSTEM_PROMPT =
        "Tu es un coach bienveillant de bien-être numérique. " +
                "On te donne le temps d'écran d'une période. Réponds en français, " +
                "uniquement avec un objet JSON de la forme " +
                "{\"resume\": \"2 phrases maximum\", \"conseils\": [\"...\", \"...\", \"...\"]}. " +
                "Les conseils sont concrets, courts, sans culpabiliser."

    suspend fun generate(config: AiConfig, usage: JSONObject): Result<AiInsight> =
        AiClient.chatJson(config, SYSTEM_PROMPT, usage.toString()).mapCatching { json ->
            val tipsArray = json.optJSONArray("conseils") ?: JSONArray()
            val tips = (0 until minOf(tipsArray.length(), 3)).map { tipsArray.getString(it) }
            AiInsight(summary = json.optString("resume", ""), tips = tips)
        }
}

// ---------------------------------------------------------------------------
// 3. Carte d'interface (Compose), à placer dans StatsScreen
// ---------------------------------------------------------------------------

@Composable
fun AiInsightCard(data: StatsData, periodLabel: String) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var config by remember { mutableStateOf(AiSettingsRepository.load(context)) }
    var showSettings by remember { mutableStateOf(!config.isComplete) }
    var loading by remember { mutableStateOf(false) }
    var insight by remember { mutableStateOf<AiInsight?>(null) }
    var error by remember { mutableStateOf<String?>(null) }

    // Si l'utilisateur change de période (jour/semaine/mois), l'ancien bilan n'est plus valable.
    LaunchedEffect(data.range) {
        insight = null
        error = null
    }

    AppCard(modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = "Bilan IA",
                    color = AppColors.TextPrimary,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.SemiBold
                )
                TextButton(onClick = { showSettings = !showSettings }) {
                    Text(if (showSettings) "Fermer" else "Réglages", color = AppColors.TextSecondary)
                }
            }

            if (showSettings) {
                Text(
                    text = "Utilisez la clé gratuite d'un fournisseur. Elle reste sur ce téléphone.",
                    color = AppColors.TextSecondary,
                    fontSize = 12.sp
                )
                Spacer(modifier = Modifier.height(8.dp))
                OutlinedTextField(
                    value = config.baseUrl,
                    onValueChange = { config = config.copy(baseUrl = it) },
                    label = { Text("Adresse du service") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = config.model,
                    onValueChange = { config = config.copy(model = it) },
                    label = { Text("Nom du modèle") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = config.apiKey,
                    onValueChange = { config = config.copy(apiKey = it) },
                    label = { Text("Clé API") },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(modifier = Modifier.height(8.dp))
                Button(
                    onClick = {
                        AiSettingsRepository.save(context, config)
                        showSettings = false
                    },
                    enabled = config.isComplete
                ) { Text("Enregistrer") }
                Spacer(modifier = Modifier.height(8.dp))
            }

            Button(
                onClick = {
                    scope.launch {
                        loading = true
                        error = null
                        val usage = AiInsightsRepository.buildUsagePayload(data, periodLabel)
                        AiInsightsRepository.generate(config, usage)
                            .onSuccess { insight = it }
                            .onFailure { error = it.message ?: "Erreur inconnue." }
                        loading = false
                    }
                },
                enabled = config.isComplete && !loading && data.summaries.isNotEmpty()
            ) { Text(if (loading) "Analyse en cours..." else "Générer le bilan") }

            error?.let {
                Spacer(modifier = Modifier.height(8.dp))
                Text(text = it, color = AppColors.Red, fontSize = 13.sp)
            }

            insight?.let { result ->
                Spacer(modifier = Modifier.height(12.dp))
                Text(text = result.summary, color = AppColors.TextPrimary, fontSize = 14.sp)
                result.tips.forEach { tip ->
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(text = "• $tip", color = AppColors.TextSecondary, fontSize = 13.sp)
                }
            }
        }
    }
}
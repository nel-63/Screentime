package com.example.screentimeguard

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.addCallback
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.example.screentimeguard.ui.theme.ScreenTimeGuardTheme
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import android.util.Log

class InterstitialActivity : ComponentActivity() {

    private var trackedPackageName: String? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val appName = intent.getStringExtra("appName") ?: "cette application"
        trackedPackageName = intent.getStringExtra("packageName")

        onBackPressedDispatcher.addCallback(this) {
            goToHomeScreen()
        }

        setContent {
            ScreenTimeGuardTheme {
                InterstitialScreen(
                    appName = appName,
                    waitSeconds = 10,
                    onContinue = {

                        trackedPackageName?.let { packageName ->

                            OverlayState.completedFor = packageName

                            Log.d(
                                "OverlayState",
                                "Utilisateur a validé l'interstitiel pour $packageName"
                            )
                        }

                        finish()
                    },
                    onCancel = { goToHomeScreen() }
                )
            }
        }
    }

    override fun onStart() {
        super.onStart()

        trackedPackageName?.let { packageName ->
            OverlayState.activeFor = packageName

            Log.d(
                "OverlayState",
                "Interstitial VISIBLE pour $packageName"
            )
        }
    }

    override fun onStop() {
        super.onStop()

        trackedPackageName?.let { packageName ->

            if (OverlayState.activeFor == packageName) {
                OverlayState.activeFor = null

                Log.d(
                    "OverlayState",
                    "Interstitial PLUS VISIBLE pour $packageName"
                )
            }
        }
    }

    override fun onDestroy() {
        super.onDestroy()

        trackedPackageName?.let { packageName ->

            if (OverlayState.activeFor == packageName) {
                OverlayState.activeFor = null
            }
        }
    }

    private fun goToHomeScreen() {
        val homeIntent = Intent(Intent.ACTION_MAIN).apply {
            addCategory(Intent.CATEGORY_HOME)
            flags = Intent.FLAG_ACTIVITY_NEW_TASK
        }
        startActivity(homeIntent)
        finish()
    }
}

// Les 3 étapes possibles de l'écran
private enum class InterstitialStep {
    QUESTION,   // l'utilisateur doit répondre avant de pouvoir continuer
    WAITING,    // compte à rebours en cours
    READY       // peut continuer
}

@Composable
fun InterstitialScreen(
    appName: String,
    waitSeconds: Int,
    onContinue: () -> Unit,
    onCancel: () -> Unit
) {
    var step by remember { mutableStateOf(InterstitialStep.QUESTION) }
    var answer by remember { mutableStateOf("") }
    var secondsLeft by remember { mutableStateOf(waitSeconds) }
    // Vérification de la raison par l'IA (voir ReasonJudge.kt)
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var checking by remember { mutableStateOf(false) }
    var feedback by remember { mutableStateOf<String?>(null) }

    // Le compte à rebours ne démarre QUE quand on passe à l'étape WAITING
    LaunchedEffect(step) {
        if (step == InterstitialStep.WAITING) {
            while (secondsLeft > 0) {
                delay(1000)
                secondsLeft--
            }
            step = InterstitialStep.READY
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF1A1A2E))
            .padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        when (step) {
            InterstitialStep.QUESTION -> {
                Text(
                    text = "🤔",
                    style = MaterialTheme.typography.displayLarge
                )
                Spacer(modifier = Modifier.height(24.dp))
                Text(
                    text = "Pourquoi voulez-vous ouvrir $appName ?",
                    style = MaterialTheme.typography.headlineSmall,
                    color = Color.White
                )
                Spacer(modifier = Modifier.height(20.dp))
                OutlinedTextField(
                    value = answer,
                    onValueChange = {
                        answer = it
                        feedback = null
                    },
                    placeholder = { Text("Votre réponse...") },
                    enabled = !checking,
                    modifier = Modifier.fillMaxWidth()
                )
                feedback?.let {
                    Spacer(modifier = Modifier.height(10.dp))
                    Text(text = it, color = Color(0xFFFFB74D))
                }
                Spacer(modifier = Modifier.height(20.dp))
                Button(
                    onClick = {
                        scope.launch {
                            checking = true
                            feedback = null
                            val verdict = ReasonJudge.judge(context, appName, answer)
                            checking = false
                            if (verdict.accepted) {
                                step = InterstitialStep.WAITING
                            } else {
                                feedback = verdict.message
                            }
                        }
                    },
                    enabled = answer.trim().length >= 3 && !checking // réponse minimale requise
                ) {
                    Text(if (checking) "Vérification..." else "Valider")
                }
                Spacer(modifier = Modifier.height(12.dp))
                Button(onClick = onCancel) {
                    Text("Annuler, retour à l'accueil")
                }
            }

            InterstitialStep.WAITING -> {
                Text(
                    text = "⏳",
                    style = MaterialTheme.typography.displayLarge
                )
                Spacer(modifier = Modifier.height(24.dp))
                Text(
                    text = "Patiente $secondsLeft s...",
                    style = MaterialTheme.typography.headlineSmall,
                    color = Color.White
                )
                Spacer(modifier = Modifier.height(16.dp))
                Button(onClick = onCancel) {
                    Text("Annuler, retour à l'accueil")
                }
            }

            InterstitialStep.READY -> {
                Text(
                    text = "✅",
                    style = MaterialTheme.typography.displayLarge
                )
                Spacer(modifier = Modifier.height(24.dp))
                Text(
                    text = "Tu peux continuer",
                    style = MaterialTheme.typography.headlineSmall,
                    color = Color.White
                )
                Spacer(modifier = Modifier.height(20.dp))
                Button(onClick = onContinue) {
                    Text("Continuer")
                }
                Spacer(modifier = Modifier.height(12.dp))
                Button(onClick = onCancel) {
                    Text("Annuler, retour à l'accueil")
                }
            }
        }
    }
}
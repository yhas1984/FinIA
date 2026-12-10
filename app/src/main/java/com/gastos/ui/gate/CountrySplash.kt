package com.gastos.ui.gate

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

/** Splash mientras se resuelve el país de Play; no hace preguntas. */
@Composable
fun CountrySplash() {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
        contentAlignment = Alignment.Center
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Text("FinAI", style = MaterialTheme.typography.headlineMedium, color = MaterialTheme.colorScheme.onBackground)
            CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
        }
    }
}

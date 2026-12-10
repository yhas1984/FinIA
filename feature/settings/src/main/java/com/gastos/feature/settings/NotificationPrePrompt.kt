package com.gastos.feature.settings

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable

/**
 * S12.1: Pre-prompt antes de pedir POST_NOTIFICATIONS al sistema.
 * Nunca se muestra en el arranque; solo al activar Recordatorios diarios.
 */
@Composable
fun NotificationPrePrompt(
    onAllow: () -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Activa los recordatorios") },
        text = {
            Text(
                "Te avisaremos una vez al día para que no se te escape ningún gasto. " +
                    "Puedes desactivarlo cuando quieras."
            )
        },
        confirmButton = {
            Button(onClick = onAllow) {
                Text("Permitir notificaciones")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Ahora no")
            }
        }
    )
}

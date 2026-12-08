package com.gastos.feature.settings

import com.gastos.common.design.brandFilterChipColors
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.focusable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp

private val GoogleBlue = Color(0xFF1A73E8)

/**
 * Hoja de cuenta Pro (v4.4). Estática: no crea cuentas ni llama a Firebase.
 * Google primero, correo después; sin «Continuar sin cuenta» en este punto.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ProAccountSheet(
    mode: ProAccountMode,
    action: ProFlowAction,
    onDismiss: () -> Unit,
    onBackToPro: () -> Unit
) {
    val copy = proAccountCopy(mode, action)
    var loginTab by remember { mutableStateOf(mode == ProAccountMode.LOGIN) }
    var email by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var name by remember { mutableStateOf("") }
    var passwordVisible by remember { mutableStateOf(false) }
    var legalAccepted by remember { mutableStateOf(false) }
    var notice by remember { mutableStateOf<String?>(null) }
    val firstAction = remember { FocusRequester() }

    LaunchedEffect(Unit) { runCatching { firstAction.requestFocus() } }

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = if (loginTab) "Entra en tu cuenta" else copy.title,
                style = MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.Bold),
                color = MaterialTheme.colorScheme.onSurface,
                // Foco al abrir en el título: a 200 % no desplaza la cabecera fuera de vista.
                modifier = Modifier.focusRequester(firstAction).focusable()
            )
            Text(
                text = copy.subtitle,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.secondaryContainer,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = "Fase B · la cuenta aún no es operativa en este prototipo.",
                    modifier = Modifier.padding(12.dp),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSecondaryContainer
                )
            }

            Button(
                onClick = { notice = "Google estará disponible en Fase B. No se ha creado ninguna cuenta." },
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 52.dp),
                colors = ButtonDefaults.buttonColors(containerColor = GoogleBlue, contentColor = Color.White)
            ) {
                Surface(shape = CircleShape, color = Color.White, modifier = Modifier.size(24.dp)) {
                    Box(contentAlignment = Alignment.Center) {
                        Text("G", color = GoogleBlue, fontWeight = FontWeight.Bold)
                    }
                }
                Spacer(Modifier.width(10.dp))
                Text("Continuar con Google", style = MaterialTheme.typography.labelLarge)
            }

            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                HorizontalDivider(modifier = Modifier.weight(1f))
                Text(
                    "o usa tu correo",
                    modifier = Modifier.padding(horizontal = 8.dp),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                HorizontalDivider(modifier = Modifier.weight(1f))
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                if (mode != ProAccountMode.LINK) {
                    FilterChip(
                        selected = !loginTab,
                        onClick = { loginTab = false },
                        label = { Text("Crear cuenta") },
                        modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                        colors = brandFilterChipColors()
                    )
                    FilterChip(
                        selected = loginTab,
                        onClick = { loginTab = true },
                        label = { Text("Ya tengo cuenta") },
                        modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                        colors = brandFilterChipColors()
                    )
                }
            }

            if (!loginTab) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Nombre (opcional)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp)
                )
            }
            OutlinedTextField(
                value = email,
                onValueChange = { email = it },
                label = { Text("Correo") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email, imeAction = ImeAction.Next),
                modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp)
            )
            OutlinedTextField(
                value = password,
                onValueChange = { password = it },
                label = { Text("Contraseña") },
                singleLine = true,
                visualTransformation = if (passwordVisible) VisualTransformation.None else PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done),
                trailingIcon = {
                    IconButton(onClick = { passwordVisible = !passwordVisible }, modifier = Modifier.size(48.dp)) {
                        Icon(
                            if (passwordVisible) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                            contentDescription = if (passwordVisible) "Ocultar contraseña" else "Mostrar contraseña"
                        )
                    }
                },
                modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp)
            )

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Checkbox(checked = legalAccepted, onCheckedChange = { legalAccepted = it })
                Text(
                    text = "Acepto los términos y la privacidad de FinAI.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            Button(
                onClick = {
                    notice = "Cuenta no operativa (Fase B). No se ha enviado ningún dato."
                },
                modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
                enabled = legalAccepted && email.isNotBlank() && password.length >= 8
            ) {
                Text(if (loginTab) copy.cta else "Crear cuenta y continuar")
            }
            Text(
                text = copy.helper,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            notice?.let {
                Text(
                    text = it,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary
                )
            }

            TextButton(
                onClick = onBackToPro,
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
            ) { Text("Volver a Pro") }
        }
    }
}

/** Hoja con los estados estáticos de compra/restauración de la v4.4. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ProStateSheet(
    state: ProPurchaseState,
    onPrimary: () -> Unit,
    onSecondary: (() -> Unit)?,
    onDismiss: () -> Unit
) {
    val copy = proPurchaseCopy(state)
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp)
                .padding(bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = copy.title,
                style = MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.Bold),
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                text = copy.message,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Button(
                onClick = onPrimary,
                modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)
            ) { Text(copy.primary) }
            copy.secondary?.let { label ->
                TextButton(
                    onClick = { onSecondary?.invoke() ?: onDismiss() },
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                ) { Text(label) }
            }
            Text(
                text = "Vista previa de la hoja. No inicia ni modifica ninguna compra.",
                modifier = Modifier.fillMaxWidth(),
                textAlign = TextAlign.Center,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

/** Diálogo de borrado de cuenta: la compra de Play se conserva. */
@Composable
fun DeleteAccountDialog(
    hasAccount: Boolean,
    onDismiss: () -> Unit,
    onConfirm: (deleteLocalData: Boolean) -> Unit
) {
    val copy = deleteAccountCopy()
    var deleteLocal by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(copy.title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(copy.accountScope, style = MaterialTheme.typography.bodyMedium)
                Text(copy.purchaseScope, style = MaterialTheme.typography.bodyMedium)
                Text(copy.localDataScope, style = MaterialTheme.typography.bodySmall)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Checkbox(checked = deleteLocal, onCheckedChange = { deleteLocal = it })
                    Text(copy.checkboxLabel, style = MaterialTheme.typography.bodySmall)
                }
                if (!hasAccount) {
                    Text(
                        "Solo si creas cuenta podrás borrarla. Esta acción estará disponible en Fase B.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onConfirm(deleteLocal) },
                enabled = hasAccount,
                modifier = Modifier.heightIn(min = 48.dp)
            ) { Text(copy.confirmLabel) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, modifier = Modifier.heightIn(min = 48.dp)) { Text("Cancelar") }
        }
    )
}

/** Icono/estado reutilizable para las filas de la hoja Pro. */
@Composable
fun ProFeatureRow(text: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Icon(Icons.Default.Check, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
        Text(text, style = MaterialTheme.typography.bodyMedium)
    }
}

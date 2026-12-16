package com.gastos.feature.settings

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material.icons.outlined.Cloud
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.gastos.common.design.brandFilterChipColors
import com.gastos.domain.account.SubscriptionInfo

/**
 * Cuenta real Fase B: Google (Credential Manager), correo/contraseña y borrado in-app.
 * El uso gratuito no necesita cuenta; aquí solo se gestiona perfil, Pro y suscripción IA.
 */
@Composable
fun AccountSettingsSection(
    viewModel: AccountViewModel = hiltViewModel(),
    onAccountDeleted: () -> Unit = {},
    onDialogVisibilityChanged: (Any, Boolean) -> Unit = { _, _ -> }
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var signupTab by remember { mutableStateOf(false) }
    var email by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var name by remember { mutableStateOf("") }
    var passwordVisible by remember { mutableStateOf(false) }
    var showDelete by remember { mutableStateOf(false) }
    var showReauth by remember { mutableStateOf(false) }
    var showRecoverDevice by remember { mutableStateOf(false) }
    var legalAccepted by remember { mutableStateOf(false) }
    val uriHandler = LocalUriHandler.current

    val dialogInstanceKey = remember { Any() }
    val hasOpenDialog = accountHasOpenDialog(
        deleteAccountDialog = showDelete,
        reauthDialog = showReauth,
        recoverDeviceDialog = showRecoverDevice
    )
    val currentOnDialogVisibilityChanged by rememberUpdatedState(onDialogVisibilityChanged)
    SideEffect { currentOnDialogVisibilityChanged(dialogInstanceKey, hasOpenDialog) }
    DisposableEffect(dialogInstanceKey) {
        onDispose { currentOnDialogVisibilityChanged(dialogInstanceKey, false) }
    }

    LaunchedEffect(state.reauthRequired) {
        if (state.reauthRequired) showReauth = true
    }
    LaunchedEffect(showReauth, state.reauthRequired) {
        if (showReauth && !state.reauthRequired) showReauth = false
    }
    // La confirmación se queda en pantalla: si falló la limpieza local, el usuario debe verlo.

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Icon(Icons.Outlined.Cloud, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
            Text("Cuenta y sincronización", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        }
        Text(
            "Tu perfil y tu compra se guardan en la nube para poder restaurarlos en otro móvil. " +
                "Tus movimientos, facturas y datos fiscales siguen solo en este dispositivo.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )

        state.message?.let { Notice(it, isError = false, onDismiss = viewModel::clearMessage) }
        val linkError = state.linkError
        (linkError ?: state.error)?.let { message ->
            Notice(
                text = noticeSummary(message),
                isError = true,
                onDismiss = {
                    viewModel.clearMessage()
                    viewModel.clearLinkError()
                },
                actionLabel = if (linkError != null) "Reintentar" else null,
                onAction = if (linkError != null) viewModel::linkSubscription else null
            )
        }

        if (state.accountDeleted) {
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)) {
                Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Cuenta eliminada", fontWeight = FontWeight.Bold)
                    Text(
                        state.message ?: "La cuenta se eliminó en FinAI.",
                        style = MaterialTheme.typography.bodySmall
                    )
                    Button(
                        onClick = {
                            viewModel.consumeAccountDeleted()
                            onAccountDeleted()
                        },
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                    ) { Text("Volver a Ajustes") }
                }
            }
            return
        }

        when (val auth = state.authState) {
            is com.gastos.domain.account.AccountAuthState.Unavailable -> {
                Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("Cuenta no disponible en este build", fontWeight = FontWeight.Bold)
                        Text(
                            "Falta google-services.json o Firebase no está inicializado. " +
                                "El uso gratuito y la IA con tu propia clave siguen funcionando.",
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                }
            }
            com.gastos.domain.account.AccountAuthState.SignedOut -> {
                TermsAcceptance(
                    accepted = legalAccepted,
                    onAcceptedChange = { legalAccepted = it },
                    onTerms = { runCatching { uriHandler.openUri("https://finai.finkit.eu/terms.html") } },
                    onPrivacy = { runCatching { uriHandler.openUri("https://finai.finkit.eu/privacy.html") } }
                )
                if (state.googleConfigured) {
                    Button(
                        onClick = { viewModel.signInWithGoogle(context) },
                        enabled = !state.isBusy && legalAccepted,
                        modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)
                    ) { Text("Continuar con Google") }
                    Text(
                        "Google primero; también puedes usar correo y contraseña.",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = !signupTab,
                        onClick = { signupTab = false },
                        label = { Text("Entrar") },
                        colors = brandFilterChipColors(),
                        modifier = Modifier.weight(1f).heightIn(min = 48.dp)
                    )
                    FilterChip(
                        selected = signupTab,
                        onClick = { signupTab = true },
                        label = { Text("Crear cuenta") },
                        colors = brandFilterChipColors(),
                        modifier = Modifier.weight(1f).heightIn(min = 48.dp)
                    )
                }
                if (signupTab) {
                    OutlinedTextField(
                        value = name,
                        onValueChange = { name = it },
                        label = { Text("Nombre (opcional)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                OutlinedTextField(
                    value = email,
                    onValueChange = { email = it },
                    label = { Text("Correo") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email, imeAction = ImeAction.Next),
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = password,
                    onValueChange = { password = it },
                    label = { Text("Contraseña") },
                    singleLine = true,
                    visualTransformation = if (passwordVisible) VisualTransformation.None else PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done),
                    trailingIcon = {
                        IconButton(onClick = { passwordVisible = !passwordVisible }) {
                            Icon(
                                if (passwordVisible) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                                contentDescription = if (passwordVisible) "Ocultar" else "Mostrar"
                            )
                        }
                    },
                    modifier = Modifier.fillMaxWidth()
                )
                Button(
                    onClick = {
                        if (signupTab) viewModel.signUpWithEmail(email, password, name)
                        else viewModel.signInWithEmail(email, password)
                    },
                    enabled = !state.isBusy && email.contains("@") && password.length >= 8 &&
                        (!signupTab || legalAccepted),
                    modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)
                ) { Text(if (signupTab) "Crear cuenta" else "Entrar") }
                TextButton(
                    onClick = { viewModel.sendPasswordReset(email) },
                    enabled = !state.isBusy && email.contains("@"),
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                ) { Text("He olvidado mi contraseña") }
            }
            is com.gastos.domain.account.AccountAuthState.SignedIn -> {
                Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(auth.user.email ?: "Cuenta iniciada", fontWeight = FontWeight.Bold)
                        Text(
                            "Métodos: " + auth.user.providers.joinToString().ifBlank { "cuenta FinAI" },
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                }
                OutlinedButton(
                    onClick = { viewModel.syncProfileNow() },
                    enabled = !state.isBusy,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                ) { Text("Sincronizar perfil ahora") }
                if (state.isPremium) {
                    OutlinedButton(
                        onClick = { viewModel.linkLegacyPro() },
                        enabled = !state.isBusy,
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                    ) { Text("Vincular mi Pro existente a esta cuenta") }
                }
                SubscriptionStatusCard(
                    state = state,
                    onLink = { viewModel.linkSubscription() },
                    onRecover = { showRecoverDevice = true }
                )
                TextButton(
                    onClick = { viewModel.signOut() },
                    enabled = !state.isBusy,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                ) { Text("Cerrar sesión") }
                HorizontalDivider()
                TextButton(
                    onClick = { showDelete = true },
                    enabled = !state.isBusy,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                ) {
                    Text("Eliminar cuenta", color = MaterialTheme.colorScheme.error)
                }
            }
        }
    }

    if (showDelete) {
        DeleteAccountDialog(
            hasAccount = true,
            onDismiss = { showDelete = false },
            onConfirm = { deleteLocal ->
                showDelete = false
                viewModel.deleteAccount(deleteLocal)
            }
        )
    }

    if (showReauth) {
        ReauthDialog(
            isBusy = state.isBusy,
            providers = (state.authState as? com.gastos.domain.account.AccountAuthState.SignedIn)
                ?.user?.providers.orEmpty(),
            error = state.error,
            onGoogle = {
                viewModel.clearMessage()
                viewModel.reauthenticateWithGoogle(context)
            },
            onPassword = {
                viewModel.clearMessage()
                viewModel.reauthenticateWithPassword(it)
            },
            onDismiss = {
                showReauth = false
                viewModel.dismissReauth()
            }
        )
    }

    if (showRecoverDevice) {
        AlertDialog(
            onDismissRequest = { showRecoverDevice = false },
            title = { Text("Recuperar este móvil") },
            text = { Text(DEVICE_RECOVERY_DIALOG_TEXT) },
            confirmButton = {
                TextButton(
                    onClick = {
                        showRecoverDevice = false
                        viewModel.recoverDeviceSlot()
                    }
                ) { Text("Recuperar") }
            },
            dismissButton = {
                TextButton(onClick = { showRecoverDevice = false }) { Text("Cancelar") }
            }
        )
    }
}

@Composable
private fun TermsAcceptance(
    accepted: Boolean,
    onAcceptedChange: (Boolean) -> Unit,
    onTerms: () -> Unit,
    onPrivacy: () -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Checkbox(checked = accepted, onCheckedChange = onAcceptedChange)
            Text(
                "Acepto los términos y la privacidad de FinAI.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TextButton(onClick = onTerms, modifier = Modifier.heightIn(min = 48.dp)) { Text("Términos") }
            TextButton(onClick = onPrivacy, modifier = Modifier.heightIn(min = 48.dp)) { Text("Privacidad") }
        }
    }
}

/** Línea de estado sin exponer el SKU interno (`finai_ai_150`). */
internal fun managedAiStatusLine(
    subscription: SubscriptionInfo?,
    deviceUnlinked: Boolean
): String = when {
    subscription == null -> "Sesión sin suscripción activa"
    deviceUnlinked -> "Activa en tu cuenta · este móvil sin vincular"
    else -> "IA Incluida · ${subscription.estado}"
}

/**
 * Con el móvil desvinculado la cuota es de la cuenta, no de este móvil. El espacio duro entre
 * número y unidad evita que a 200 % se parta «142 / escaneos».
 */
internal fun managedAiQuotaLine(
    escaneos: Int?,
    consultas: Int?,
    deviceUnlinked: Boolean
): String? {
    if (!deviceUnlinked) return null
    val parts = listOfNotNull(
        escaneos?.let { "$it\u00A0escaneos" },
        consultas?.let { "$it\u00A0consultas" }
    )
    return parts.takeIf { it.isNotEmpty() }
        ?.joinToString(" · ", prefix = "Cuota restante de tu cuenta: ")
}

@Composable
private fun SubscriptionStatusCard(
    state: AccountUiState,
    onLink: () -> Unit,
    onRecover: () -> Unit
) {
    val subscription = state.session.subscription
    if (subscription == null && state.session.sessionToken == null && !state.playSubscriptionActive) return
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f))) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("IA Gestionada", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
            Text(
                managedAiStatusLine(subscription, state.session.deviceUnlinked),
                style = MaterialTheme.typography.bodySmall
            )
            val unlinkedQuota = managedAiQuotaLine(
                escaneos = state.session.quota.escaneosRestantes,
                consultas = state.session.quota.consultasRestantes,
                deviceUnlinked = state.session.deviceUnlinked
            )
            if (unlinkedQuota != null) {
                Text(unlinkedQuota, style = MaterialTheme.typography.bodySmall)
            } else {
                state.session.quota.escaneosRestantes?.let {
                    Text("Escaneos restantes: $it", style = MaterialTheme.typography.bodySmall)
                }
                state.session.quota.consultasRestantes?.let {
                    Text("Consultas restantes: $it", style = MaterialTheme.typography.bodySmall)
                }
            }
            if (state.session.quota.aviso80) {
                Text(
                    "Has alcanzado el 80 % de tu cuota mensual.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error
                )
            }
            if (state.linkError == null) {
                state.session.warning?.let {
                    Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                }
            }
            if (state.session.deviceUnlinked) {
                // Recuperación explícita: /session sustituye al móvil más antiguo. Nunca un
                // reintento ciego de /status, que seguiría devolviendo el mismo 403.
                Button(
                    onClick = onRecover,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                ) { Text("Recuperar este móvil", textAlign = TextAlign.Center) }
            } else if (state.playSubscriptionActive &&
                (state.session.sessionToken == null || state.session.needsRelink)
            ) {
                Text(
                    "Google Play tiene una suscripción activa. Inicia sesión o vincúlala para usar la cuota.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.tertiary
                )
                OutlinedButton(
                    onClick = onLink,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                ) { Text("Vincular suscripción") }
            } else if (state.session.needsRelink) {
                OutlinedButton(
                    onClick = onLink,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                ) { Text("Reintentar vinculación") }
            }
        }
    }
}

/**
 * El aviso superior debe caber a fontScale 200 %. El detalle largo se queda en la tarjeta;
 * aquí solo va la causa en una línea.
 */
internal fun noticeSummary(message: String): String =
    if (message.startsWith("No se pudo verificar tu suscripción de IA con Google Play")) {
        "No pudimos verificar tu suscripción con Google Play."
    } else {
        message
    }

@Composable
internal fun Notice(
    text: String,
    isError: Boolean,
    onDismiss: () -> Unit,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null
) {
    Surface(
        shape = MaterialTheme.shapes.medium,
        color = if (isError) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.secondaryContainer,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Text(text, style = MaterialTheme.typography.bodySmall)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically
            ) {
                // En Material 3 la acción que confirma va la última: primero se descarta.
                TextButton(
                    onClick = onDismiss,
                    modifier = Modifier.heightIn(min = 48.dp)
                ) { Text("Cerrar") }
                if (actionLabel != null && onAction != null) {
                    TextButton(
                        onClick = onAction,
                        modifier = Modifier.heightIn(min = 48.dp)
                    ) { Text(actionLabel) }
                }
            }
        }
    }
}

@Composable
private fun ReauthDialog(
    isBusy: Boolean,
    providers: List<String>,
    error: String?,
    onGoogle: () -> Unit,
    onPassword: (String) -> Unit,
    onDismiss: () -> Unit
) {
    var password by remember { mutableStateOf("") }
    val showGoogle = providers.isEmpty() || providers.any { it == "google.com" }
    val showPassword = providers.isEmpty() || providers.any { it == "password" }
    AlertDialog(
        onDismissRequest = { if (!isBusy) onDismiss() },
        title = { Text("Confirma que eres tú") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    "Por seguridad, vuelve a iniciar sesión para borrar la cuenta. " +
                        "Después reintentaremos el borrado automáticamente.",
                    style = MaterialTheme.typography.bodySmall
                )
                if (showGoogle) {
                    Button(
                        onClick = onGoogle,
                        enabled = !isBusy,
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                    ) { Text("Reautenticar con Google") }
                }
                if (showPassword) {
                    OutlinedTextField(
                        value = password,
                        onValueChange = { password = it },
                        label = { Text("Contraseña actual") },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        modifier = Modifier.fillMaxWidth()
                    )
                    TextButton(
                        onClick = { onPassword(password) },
                        enabled = !isBusy && password.isNotBlank(),
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                    ) { Text("Reautenticar con contraseña") }
                }
                error?.let {
                    Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                }
            }
        },
        confirmButton = {},
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !isBusy) { Text("Cancelar") }
        }
    )
}

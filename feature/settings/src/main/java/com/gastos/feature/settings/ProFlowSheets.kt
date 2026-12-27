package com.gastos.feature.settings

import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.TextObfuscationMode
import com.gastos.common.design.brandFilterChipColors
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.gastos.extension.runBestEffort
import kotlinx.coroutines.launch

private val GoogleBlue = Color(0xFF1A73E8)

/**
 * Cuenta Pro real (Fase B): Google vía Credential Manager o correo/contraseña.
 * El uso gratuito no necesita cuenta; al volver `onAuthenticated` el flujo Pro continúa.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ProAccountSheet(
    mode: ProAccountMode,
    action: ProFlowAction,
    onDismiss: () -> Unit,
    onBackToPro: () -> Unit,
    onAuthenticated: () -> Unit = {},
    viewModel: AccountViewModel = hiltViewModel()
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val uriHandler = LocalUriHandler.current
    val scope = rememberCoroutineScope()
    val copy = proAccountCopy(mode, action, staticFlow = false)
    var loginTab by remember { mutableStateOf(mode == ProAccountMode.LOGIN) }
    var email by remember { mutableStateOf("") }
    val password = remember { TextFieldState() }
    var name by remember { mutableStateOf("") }
    var passwordVisible by remember { mutableStateOf(false) }
    var legalAccepted by remember { mutableStateOf(false) }
    val firstAction = remember { FocusRequester() }

    LaunchedEffect(Unit) { runBestEffort("Focus first action") { firstAction.requestFocus() } }

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberBottomSheetState(SheetValue.Hidden, setOf(SheetValue.Hidden, SheetValue.Expanded))) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = if (state.isSignedIn) "Cuenta lista" else if (loginTab) "Entra en tu cuenta" else copy.title,
                style = MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.Bold),
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.focusRequester(firstAction).focusable()
            )
            Text(
                text = copy.subtitle,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            state.error?.let { message ->
                Text(message, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            }
            state.message?.let { message ->
                Text(message, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
            }

            if (state.isSignedIn) {
                Text(
                    state.email ?: "Sesión iniciada",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    "Tu perfil y tu compra se guardan en la nube. Tus movimientos siguen en este móvil.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Button(
                    onClick = onAuthenticated,
                    enabled = !state.isBusy,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)
                ) { Text(if (action == ProFlowAction.LINK) "Vincular ahora" else "Continuar") }
            } else {
                if (state.googleConfigured) {
                    Button(
                        onClick = { viewModel.signInWithGoogle(context) },
                        enabled = !state.isBusy && legalAccepted,
                        colors = ButtonDefaults.buttonColors(containerColor = GoogleBlue),
                        modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)
                    ) {
                        Text("Continuar con Google", color = Color.White)
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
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
                OutlinedSecureTextField(
                    state = password,
                    label = { Text("Contraseña") },
                    textObfuscationMode = if (passwordVisible) TextObfuscationMode.Visible else TextObfuscationMode.Hidden,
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
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(
                        onClick = { runBestEffort("Open terms") { uriHandler.openUri("https://finai.finkit.eu/terms.html") } },
                        modifier = Modifier.heightIn(min = 48.dp)
                    ) { Text("Términos") }
                    TextButton(
                        onClick = { runBestEffort("Open privacy policy") { uriHandler.openUri("https://finai.finkit.eu/privacy.html") } },
                        modifier = Modifier.heightIn(min = 48.dp)
                    ) { Text("Privacidad") }
                }

                Button(
                    onClick = {
                        if (loginTab) {
                            viewModel.signInWithEmail(email, password.text.toString())
                        } else {
                            viewModel.signUpWithEmail(email, password.text.toString(), name)
                        }
                    },
                    modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
                    enabled = !state.isBusy &&
                        email.contains("@") &&
                        password.text.length >= 8 &&
                        (loginTab || legalAccepted)
                ) {
                    Text(if (loginTab) copy.cta else "Crear cuenta y continuar")
                }
                TextButton(
                    onClick = { viewModel.sendPasswordReset(email) },
                    enabled = !state.isBusy && email.contains("@"),
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                ) { Text("He olvidado mi contraseña") }
                Text(
                    text = copy.helper,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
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
    val uriHandler = androidx.compose.ui.platform.LocalUriHandler.current
    var deleteLocal by remember {
        mutableStateOf(com.gastos.domain.onboarding.OnboardingConfig.DELETE_LOCAL_DATA_CHECKED_BY_DEFAULT)
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(copy.title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(copy.accountScope, style = MaterialTheme.typography.bodyMedium)
                Text(copy.purchaseScope, style = MaterialTheme.typography.bodySmall)
                Text(
                    copy.subscriptionWarning,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error
                )
                TextButton(
                    onClick = { runBestEffort("Open subscription management") { uriHandler.openUri(GOOGLE_PLAY_SUBSCRIPTIONS_URL) } },
                    modifier = Modifier.heightIn(min = 48.dp)
                ) { Text("Gestionar suscripción en Google Play") }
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
                Text(
                    "Si no marcas la casilla, tus movimientos se conservan en este móvil.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onConfirm(deleteLocal) },
                enabled = hasAccount,
                modifier = Modifier.heightIn(min = 48.dp)
            ) { Text(copy.confirmLabel, color = MaterialTheme.colorScheme.error) }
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

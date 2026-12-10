package com.gastos.feature.settings

import com.gastos.domain.onboarding.OnboardingConfig

/**
 * Copia y estados estáticos del flujo Pro v4.4 (Fase A). No hay auth ni compra real:
 * toda la UI es navegable y los estados se pueden previsualizar.
 */
enum class ProAccountMode { REGISTER, LOGIN, LINK }

// Lista de espera local de Fase A: se guarda en DataStore, sin red ni aviso real.
const val PRO_WAITLIST_CTA = "Guardar interés"
const val PRO_WAITLIST_NOTE =
    "Lista de espera local: tu correo se guarda solo en este móvil y no se envía. " +
        "No habrá aviso real hasta la Fase B."
const val PRO_WAITLIST_DIALOG_HELP =
    "Déjanos un correo para la Fase B. Se guarda solo en este móvil; no se envía a ningún servidor."
const val PRO_WAITLIST_SAVED = "Guardado en este móvil hasta la Fase B."

enum class ProFlowAction { PURCHASE, RESTORE, LINK, SUBSCRIBE }

enum class ProPurchaseState {
    PENDING,
    NETWORK_ERROR,
    CANCELLED,
    REJECTED,
    ACTIVATING,
    ACTIVATED,
    RESTORE_SUCCESS,
    RESTORE_NOT_FOUND,
    NOT_OPERATIVE
}

data class ProAccountCopy(
    val title: String,
    val subtitle: String,
    val cta: String,
    val helper: String
)

data class ProStateCopy(
    val title: String,
    val message: String,
    val primary: String,
    val secondary: String?
)

data class DeleteAccountCopy(
    val title: String,
    val accountScope: String,
    val purchaseScope: String,
    val subscriptionWarning: String,
    val localDataScope: String,
    val confirmLabel: String,
    val checkboxLabel: String
)

fun proAccountCopy(
    mode: ProAccountMode,
    action: ProFlowAction,
    staticFlow: Boolean = OnboardingConfig.STATIC_PRO_FLOW
): ProAccountCopy {
    if (staticFlow) {
        return ProAccountCopy(
            title = "Cuenta y Pro · próximamente",
            subtitle = "La cuenta y la compra de Pro todavía no están disponibles. Tus movimientos siguen en este móvil.",
            cta = "Próximamente",
            helper = "El uso gratuito no necesita cuenta; la IA usa tu propia clave de Gemini."
        )
    }
    return when (mode) {
    ProAccountMode.REGISTER -> ProAccountCopy(
        title = "Cuenta para guardar Pro",
        subtitle = "La compra y el estado Pro se guardan en la nube para poder restaurarlos en otro móvil. " +
            "Tus movimientos siguen en este móvil.",
        cta = "Crear cuenta y continuar",
        helper = "El uso gratuito no necesita cuenta. Solo Pro la pide para guardar y restaurar la compra."
    )
    ProAccountMode.LOGIN -> ProAccountCopy(
        title = when (action) {
            ProFlowAction.RESTORE -> "Entra para restaurar Pro"
            ProFlowAction.LINK -> "Vincula tu cuenta para no perder Pro"
            ProFlowAction.SUBSCRIBE -> "Entra para activar IA Gestionada"
            ProFlowAction.PURCHASE -> "Entra para guardar Pro"
        },
        subtitle = "Tu perfil y tu compra Pro, disponibles en otro móvil. Tus movimientos siguen aquí.",
        cta = when (action) {
            ProFlowAction.RESTORE -> "Entrar y restaurar"
            ProFlowAction.LINK -> "Entrar y vincular"
            ProFlowAction.SUBSCRIBE -> "Entrar y activar IA"
            ProFlowAction.PURCHASE -> "Entrar y continuar"
        },
        helper = "La cuenta guarda tu perfil y tu compra; el uso gratuito sigue sin cuenta."
    )
    ProAccountMode.LINK -> ProAccountCopy(
        title = "Vincula tu cuenta para no perder Pro",
        subtitle = "Mantén tu compra Pro al cambiar de móvil. Tus datos locales están intactos y no se borran.",
        cta = "Entrar y vincular",
        helper = "Puedes seguir usando Pro sin vincular; este aviso no bloquea nada."
    )
    }
}

fun proPurchaseCopy(state: ProPurchaseState): ProStateCopy = when (state) {
    ProPurchaseState.PENDING -> ProStateCopy(
        title = "Compra pendiente",
        message = "Google Play está confirmando el pago. Cuando se complete, Pro se activará solo. " +
            "Puedes restaurar la compra si ya se cobró.",
        primary = "Entendido · volver al Inicio",
        secondary = "Restaurar compra"
    )
    ProPurchaseState.NETWORK_ERROR -> ProStateCopy(
        title = "Sin conexión",
        message = "No pudimos conectar con Google Play. No se ha completado ninguna compra; comprueba tu red y reintenta.",
        primary = "Reintentar",
        secondary = "Volver al Inicio"
    )
    ProPurchaseState.CANCELLED -> ProStateCopy(
        title = "Compra cancelada",
        message = "No se completó el pago y no se te ha cobrado nada. Puedes intentarlo de nuevo cuando quieras.",
        primary = "Reintentar",
        secondary = "Seguir sin Pro"
    )
    ProPurchaseState.REJECTED -> ProStateCopy(
        title = "Pago rechazado",
        message = "Google Play rechazó el pago; no se ha cobrado nada. Prueba otro método de pago.",
        primary = "Cambiar método",
        secondary = "Seguir sin Pro"
    )
    ProPurchaseState.ACTIVATING -> ProStateCopy(
        title = "Pago recibido; activando Pro…",
        message = "El cobro se completó. Estamos activando Pro; al reintentar quedará activo sin volver a cobrar.",
        primary = "Reintentar activación",
        secondary = "Volver al Inicio"
    )
    ProPurchaseState.ACTIVATED -> ProStateCopy(
        title = "Pro activado",
        message = "Ya puedes usar CSV, libro con NIF en Sheets y las funciones Pro disponibles en tu versión.",
        primary = "Empezar a usar Pro",
        secondary = null
    )
    ProPurchaseState.RESTORE_SUCCESS -> ProStateCopy(
        title = "Pro restaurado",
        message = "Encontramos tu compra y Pro vuelve a estar activo en este móvil.",
        primary = "Empezar a usar Pro",
        secondary = null
    )
    ProPurchaseState.RESTORE_NOT_FOUND -> ProStateCopy(
        title = "No encontramos una compra",
        message = "No hay una compra Pro asociada a esta cuenta. Puedes comprar Pro o volver al Inicio.",
        primary = "Volver a Pro",
        secondary = "Volver al Inicio"
    )
    ProPurchaseState.NOT_OPERATIVE -> ProStateCopy(
        title = "Fase B · compra no operativa",
        message = "Esta pantalla es una vista previa del flujo Pro. Todavía no se puede comprar ni restaurar.",
        primary = "Entendido",
        secondary = null
    )
}

/** Decisión única de la acción del botón Comprar: con STATIC_PRO_FLOW nunca llega a Billing. */
sealed interface ProPurchaseDecision {
    data object NotOperative : ProPurchaseDecision
    data object Account : ProPurchaseDecision
    data object Billing : ProPurchaseDecision
}

fun proPurchaseDecision(
    staticFlow: Boolean = OnboardingConfig.STATIC_PRO_FLOW,
    accountRequired: Boolean = false,
    hasProduct: Boolean = false
): ProPurchaseDecision = when {
    staticFlow -> ProPurchaseDecision.NotOperative
    accountRequired -> ProPurchaseDecision.Account
    hasProduct -> ProPurchaseDecision.Billing
    else -> ProPurchaseDecision.Account
}

/**
 * Mapea el estado real de Play Billing (sin tocar BillingManager) a la hoja estática de v4.4.
 * `purchaseError` llega de BillingManager.purchaseError; no distingue red de rechazo, así que
 * se usa el texto que ya muestra la app.
 */
fun proPurchaseStateFromBilling(
    purchaseError: String?,
    hasPendingPurchase: Boolean
): ProPurchaseState? {
    val error = purchaseError?.lowercase().orEmpty()
    return when {
        error.contains("cancelada") -> ProPurchaseState.CANCELLED
        error.contains("rechaz") || error.contains("error en la compra") -> ProPurchaseState.REJECTED
        error.contains("conexión") || error.contains("conexion") ||
            error.contains("red") || error.contains("no está listo") ||
            error.contains("conectar con google play") -> ProPurchaseState.NETWORK_ERROR
        error.contains("no se pudo cargar") || error.contains("no se pudo iniciar") -> ProPurchaseState.REJECTED
        hasPendingPurchase -> ProPurchaseState.PENDING
        else -> null
    }
}

fun deleteAccountCopy(): DeleteAccountCopy = DeleteAccountCopy(
    title = "Eliminar cuenta",
    accountScope = "Se borran tu perfil y el acceso a Pro.",
    purchaseScope = "La compra única finai_premium (5,99 €, pago único) se conserva en Google Play y se puede restaurar.",
    subscriptionWarning = "Si tienes la Suscripción IA finai_ai_150 activa, borrar la cuenta NO cancela la renovación en Google Play. Cáncelala en Play → Suscripciones antes de borrar si no quieres seguir pagando.",
    localDataScope = "Tus movimientos y datos de este móvil se borran solo si marcas la casilla.",
    confirmLabel = "Eliminar cuenta",
    checkboxLabel = "Borrar también los datos de este móvil"
)

/** Enlace oficial para gestionar/cancelar la suscripción comprada con esta app. */
const val GOOGLE_PLAY_SUBSCRIPTIONS_URL =
    "https://play.google.com/store/account/subscriptions?package=com.gastos.ingresos"

/**
 * El gate de cuenta solo aplica a comprar/restaurar/vincular Pro. En Fase A está
 * inactivo, así que la cuenta Pro es una vista previa y la compra real no cambia.
 */
fun proAccountGateActive(): Boolean = OnboardingConfig.requiresAccountForPremium()

/**
 * Decide qué hoja mostrar al pulsar una acción Pro. Con el gate activo (Fase B) siempre
 * pasa por cuenta; en Fase A devuelve null y la acción sigue su curso.
 */
fun proAccountModeFor(action: ProFlowAction): ProAccountMode? = when {
    !proAccountGateActive() -> null
    action == ProFlowAction.RESTORE -> ProAccountMode.LOGIN
    action == ProFlowAction.LINK -> ProAccountMode.LINK
    else -> ProAccountMode.REGISTER
}
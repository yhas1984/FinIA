package com.gastos.review

/**
 * Puerta de presentación de la reseña in-app: además de la elegibilidad persistida, exige que la
 * app esté en una pantalla de aterrizaje estable y sin hojas/diálogos abiertos. Así el aviso no
 * interrumpe el onboarding, la edición de un movimiento, el paywall/Premium, el chat ni un flujo
 * modal a medias.
 */
object ReviewShowGate {

    /** Rutas donde ya se ha completado una tarea y es seguro mostrar el flujo nativo de Play. */
    private val SAFE_ROUTES = setOf(
        "dashboard",
        "invoices",
        "incomes",
        "movements",
        "statistics",
        "quarter_detail",
        "settings",
        "settings/{section}",
        "backup",
        "backup/{section}"
    )

    fun canShow(
        route: String?,
        isResumed: Boolean,
        isLoading: Boolean,
        onboardingSeen: Boolean,
        profileSelected: Boolean,
        overlayVisible: Boolean
    ): Boolean =
        isResumed &&
            !isLoading &&
            onboardingSeen &&
            profileSelected &&
            !overlayVisible &&
            route in SAFE_ROUTES
}

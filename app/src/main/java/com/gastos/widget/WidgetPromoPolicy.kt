package com.gastos.widget

import com.gastos.domain.widget.WidgetPromoState

/**
 * Lógica pura de visibilidad del aviso del widget en Inicio. Separada de Compose y Android para
 * cubrir con tests los casos de arranque en frío, onboarding, widget ya colocado, flujo del widget
 * activo y aviso ya resuelto.
 */
internal fun widgetPromoContextReady(
    onboardingSeen: Boolean,
    profileSelected: Boolean,
    isLoading: Boolean,
    onDashboard: Boolean,
    isResumed: Boolean,
    captureSavedInSession: Boolean,
    promoState: WidgetPromoState?,
    widgetFlowActive: Boolean
): Boolean =
    onboardingSeen &&
        profileSelected &&
        !isLoading &&
        onDashboard &&
        isResumed &&
        captureSavedInSession &&
        promoState?.canOffer == true &&
        !widgetFlowActive

internal fun shouldShowWidgetPromo(
    contextReady: Boolean,
    widgetAlreadyPinned: Boolean?
): Boolean = contextReady && widgetAlreadyPinned == false

internal fun shouldShowWidgetPinFallback(
    onboardingSeen: Boolean,
    profileSelected: Boolean,
    isLoading: Boolean,
    onDashboard: Boolean,
    isResumed: Boolean,
    fallbackRequested: Boolean,
    widgetFlowActive: Boolean
): Boolean =
    onboardingSeen &&
        profileSelected &&
        !isLoading &&
        onDashboard &&
        isResumed &&
        fallbackRequested &&
        !widgetFlowActive

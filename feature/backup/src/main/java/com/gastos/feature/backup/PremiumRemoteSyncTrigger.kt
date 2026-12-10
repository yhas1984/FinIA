package com.gastos.feature.backup

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/**
 * Cuando Pro pasa de no tener acceso a tenerlo, adelanta el outbox de Sheets al instante
 * en vez de esperar al backoff de WorkManager. Vive fuera de `GastosApp` para poder probar
 * la transición false → true sin arrancar la app entera.
 */
fun CoroutineScope.launchPremiumRemoteSyncTrigger(
    premium: StateFlow<Boolean>,
    scheduleAfter: (Long) -> Unit
): Job = launch {
    var wasPremium = premium.value
    premium.collect { current ->
        if (current && !wasPremium) scheduleAfter(0L)
        wasPremium = current
    }
}

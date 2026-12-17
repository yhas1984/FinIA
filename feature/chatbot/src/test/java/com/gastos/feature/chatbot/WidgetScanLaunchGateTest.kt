package com.gastos.feature.chatbot

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WidgetScanLaunchGateTest {

    @Test
    fun `allows widget launch only when chat and capture are idle`() {
        assertTrue(canLaunchWidgetScan(hasCaptureContent = false, isAiProcessing = false, externalScanBusy = false))
    }

    @Test
    fun `blocks widget launch while capturing, responding or another external launcher runs`() {
        assertFalse(canLaunchWidgetScan(hasCaptureContent = true, isAiProcessing = false, externalScanBusy = false))
        assertFalse(canLaunchWidgetScan(hasCaptureContent = false, isAiProcessing = true, externalScanBusy = false))
        assertFalse(canLaunchWidgetScan(hasCaptureContent = false, isAiProcessing = false, externalScanBusy = true))
        assertFalse(canLaunchWidgetScan(hasCaptureContent = false, isAiProcessing = false, externalScanBusy = false, hasPendingImport = true))
    }

    @Test
    fun `initial history restore is not treated as an AI response in flight`() {
        assertFalse(isAiResponseInFlight(isProcessing = true, isRestoringHistory = true))
        assertTrue(isAiResponseInFlight(isProcessing = true, isRestoringHistory = false))
        assertFalse(isAiResponseInFlight(isProcessing = false, isRestoringHistory = false))
        assertTrue(
            canLaunchWidgetScan(
                hasCaptureContent = false,
                isAiProcessing = isAiResponseInFlight(isProcessing = true, isRestoringHistory = true),
                externalScanBusy = false
            )
        )
    }
}

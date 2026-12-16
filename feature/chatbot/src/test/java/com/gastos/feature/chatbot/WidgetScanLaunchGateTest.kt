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
    }
}

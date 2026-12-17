package com.gastos.widget

import com.gastos.common.scan.QuickScanAction
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WidgetScanContractTest {

    @Test
    fun `parses only explicit widget scan action and known targets`() {
        assertEquals(
            QuickScanAction.CAMERA,
            WidgetScanContract.parse(WidgetScanContract.ACTION_WIDGET_SCAN, WidgetScanContract.TARGET_CAMERA)
        )
        assertEquals(
            QuickScanAction.DOCUMENT,
            WidgetScanContract.parse(WidgetScanContract.ACTION_WIDGET_SCAN, WidgetScanContract.TARGET_DOCUMENT)
        )
        assertEquals(WidgetScanContract.TARGET_CAMERA, WidgetScanContract.targetValue(QuickScanAction.CAMERA))
        assertEquals(WidgetScanContract.TARGET_DOCUMENT, WidgetScanContract.targetValue(QuickScanAction.DOCUMENT))
    }

    @Test
    fun `rejects other actions, unknown targets and missing extras`() {
        assertNull(WidgetScanContract.parse(null, WidgetScanContract.TARGET_CAMERA))
        assertNull(WidgetScanContract.parse("android.intent.action.MAIN", WidgetScanContract.TARGET_CAMERA))
        assertNull(WidgetScanContract.parse(WidgetScanContract.ACTION_WIDGET_SCAN, null))
        assertNull(WidgetScanContract.parse(WidgetScanContract.ACTION_WIDGET_SCAN, "gallery"))
        assertNull(WidgetScanContract.parse("android.intent.action.SEND", WidgetScanContract.TARGET_DOCUMENT))
    }

    @Test
    fun `consumes widget intent and returns cleaned MAIN action for Activity recreation`() {
        val camera = WidgetScanContract.consume(WidgetScanContract.ACTION_WIDGET_SCAN, WidgetScanContract.TARGET_CAMERA)
        assertEquals(QuickScanAction.CAMERA, camera?.action)
        assertEquals(WidgetScanContract.CLEAN_ACTION, camera?.nextAction)
        assertEquals("android.intent.action.MAIN", camera?.nextAction)
        assertNull(camera?.nextTarget)

        val document = WidgetScanContract.consume(WidgetScanContract.ACTION_WIDGET_SCAN, WidgetScanContract.TARGET_DOCUMENT)
        assertEquals(QuickScanAction.DOCUMENT, document?.action)
        assertEquals(WidgetScanContract.CLEAN_ACTION, document?.nextAction)
        assertNull(document?.nextTarget)

        // ACTION_SEND y acciones ajenas no se consumen ni se limpian.
        assertNull(WidgetScanContract.consume("android.intent.action.SEND", WidgetScanContract.TARGET_CAMERA))
        assertNull(WidgetScanContract.consume(WidgetScanContract.ACTION_WIDGET_SCAN, null))
        assertNull(WidgetScanContract.consume(null, null))
    }

    @Test
    fun `new intent replaces pending request and resets confirmation state`() {
        val awaiting = WidgetScanFlowState(
            action = QuickScanAction.CAMERA,
            phase = WidgetScanPhase.WAITING_ACCESS,
            setupVisited = true
        )
        val replaced = WidgetScanFlow.receive(awaiting, QuickScanAction.DOCUMENT)
        assertEquals(QuickScanAction.DOCUMENT, replaced.action)
        assertEquals(WidgetScanPhase.PENDING, replaced.phase)
        assertFalse(replaced.setupVisited)

        assertEquals(replaced, WidgetScanFlow.receive(replaced, null))
        val fresh = WidgetScanFlow.receive(WidgetScanFlow.EMPTY, QuickScanAction.CAMERA)
        assertEquals(QuickScanAction.CAMERA, fresh.action)
        assertEquals(WidgetScanPhase.PENDING, fresh.phase)
        assertTrue(WidgetScanFlow.receive(awaiting, QuickScanAction.DOCUMENT).isActive)
    }
}

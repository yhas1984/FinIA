package com.gastos.di

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.net.Uri
import com.gastos.domain.model.*
import com.gastos.storage.CaptureStart
import java.io.File

/** Draw the printed facts independently from the persisted extraction reopened by the UI. */
internal suspend fun IndependentLedger.newDraft(payroll: Boolean): String {
    val lines = if (payroll) listOf(
        "NOMINA MENSUAL - PRUEBA SINTETICA",
        "Empresa: Empresa QA SL. Trabajador: Persona de prueba.",
        "Periodo del 1 al 31 de enero de 2026. Moneda EUR.",
        "Salario base: 990,00 EUR",
        "TOTAL DEVENGADO BRUTO: 990,00 EUR",
        "Seguridad Social trabajador: 100,00 EUR",
        "TOTAL DEDUCCIONES: 100,00 EUR",
        "LIQUIDO NETO A PERCIBIR: 890,00 EUR"
    ) else listOf(
        "FACTURA RECIBIDA DE COMPRA - PRUEBA SINTETICA",
        "Proveedor QA. Factura QA-D-2026. Fecha 07/09/2026.",
        "Moneda EUR. Precios sin IVA.",
        "Material QA     1 x 991,73 EUR = 991,73 EUR   IVA 21 %",
        "Descuento total: -454,55 EUR",
        "BASE IMPONIBLE DESPUES DEL DESCUENTO: 537,18 EUR",
        "IVA 21 % sobre 537,18 EUR: 112,81 EUR",
        "TOTAL A PAGAR: 649,99 EUR"
    )
    val source = File.createTempFile("recovery-", ".png", context.cacheDir)
    try {
        val image = Bitmap.createBitmap(1500, 900, Bitmap.Config.ARGB_8888)
        try {
            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.BLACK; textSize = 34f }
            Canvas(image).apply {
                drawColor(Color.WHITE)
                lines.forEachIndexed { index, line -> drawText(line, 40f, 85f + 71f * index, paint) }
            }
            source.outputStream().use { check(image.compress(Bitmap.CompressFormat.PNG, 100, it)) }
        } finally { image.recycle() }
        val draft = (captureStore().start(Uri.fromFile(source)) as CaptureStart.Draft).value
        if (!payroll) {
            val extraction = DocumentValidator.validate(ScannedDocument(
                kind = "factura_recibida", number = "QA-D-2026", date = "2026-09-07", issuer = "Proveedor QA",
                currency = "EUR", total = 649.99, taxBase = 537.18, vatAmount = 112.81, vatPercent = 21.0,
                taxes = listOf(DocumentTax("IVA", 21.0, 537.18, 112.81, TaxTreatment.TAXABLE)), taxesComplete = true,
                linesComplete = true, lines = listOf(ScannedLine("Material QA", 1.0, 991.73, 991.73, 21.0),
                    ScannedLine("Descuento total", 1.0, -454.55, -454.55, 21.0))
            ))
            check(extraction.issues.isEmpty())
            captureStore().update(draft.uuid, DocumentEvidence(extraction.document,
                sourceSha256 = draft.sourceSha256, originalExtraction = "QA-D-2026"))
        }
        return draft.uuid
    } finally { source.delete() }
}

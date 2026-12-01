package com.gastos.local.database

import android.content.ContentValues
import android.database.sqlite.SQLiteDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.gastos.domain.model.DocumentEvidence
import com.gastos.domain.model.DocumentEvidenceCodec
import com.gastos.domain.model.ScannedDocument

/**
 * Migración 18 → 19: mueve de forma atómica todas las filas legacy de `invoices` con
 * `tipo = 'INGRESO'` a la tabla `incomes`, deduplicando por `documentUuid` y eliminando
 * después las filas `INGRESO` de `invoices`.
 */
val MIGRATION_18_19: Migration = object : Migration(18, 19) {
    override fun migrate(db: SupportSQLiteDatabase) {
        val existingIncomeUuids = mutableSetOf<String>()
        db.query("SELECT documentUuid FROM incomes WHERE documentUuid IS NOT NULL AND documentUuid != ''").use { cursor ->
            while (cursor.moveToNext()) {
                existingIncomeUuids += cursor.getString(0)
            }
        }

        val query = """
            SELECT
                id, categoryId, subcategoryId, sourceMimeType, sourceName,
                origin, manualAmountAdjusted, financialRevision, taxesJson, evidenceJson,
                documentKey, sourceSha256, documentUuid, driveAccountId, driveContentHash,
                driveSyncError, fecha, proveedor, categoria, subcategoria, moneda, total,
                numeroFactura, baseImponible, cuotaIva, ivaPercent, irpfPercent,
                paisCodigo, nifEmisor, nifReceptor, imagenUri, driveFileId,
                driveWebViewLink, driveUploadPending, notas, createdAt, updatedAt
            FROM invoices
            WHERE tipo = 'INGRESO'
        """.trimIndent()

        db.query(query).use { c ->
            while (c.moveToNext()) {
                val id = c.getLong(0)
                val rawUuid = c.getStringOrNull(12)?.takeIf { it.isNotBlank() }
                val documentUuid = rawUuid ?: "legacy-invoice-$id"
                if (!existingIncomeUuids.add(documentUuid)) {
                    continue
                }

                val proveedor = c.getStringOrNull(17).orEmpty()
                val numeroFactura = c.getStringOrNull(22)
                val baseImponible = c.getDoubleOrNull(23)
                val cuotaIva = c.getDoubleOrNull(24)
                val ivaPercent = c.getDoubleOrNull(25)
                val paisCodigo = c.getStringOrNull(27) ?: "ES"
                val nifEmisor = c.getStringOrNull(28)
                val nifReceptor = c.getStringOrNull(29)
                val existingEvidence = c.getStringOrNull(9)

                val evidenceJson = existingEvidence ?: buildLegacyEvidenceJson(
                    paisCodigo = paisCodigo,
                    numeroFactura = numeroFactura,
                    proveedor = proveedor,
                    nifEmisor = nifEmisor,
                    nifReceptor = nifReceptor,
                    baseImponible = baseImponible,
                    cuotaIva = cuotaIva,
                    ivaPercent = ivaPercent
                )

                val moneda = c.getStringOrNull(20) ?: "EUR"
                val existingNotas = c.getStringOrNull(34)
                val mergedNotas = mergeProductLinesIntoNotes(db, id, moneda, existingNotas)

                val values = ContentValues().apply {
                    put("categoryId", c.getStringOrNull(1))
                    put("subcategoryId", c.getStringOrNull(2))
                    put("sourceMimeType", c.getStringOrNull(3))
                    put("sourceName", c.getStringOrNull(4))
                    put("origin", c.getStringOrNull(5) ?: "MANUAL")
                    put("manualAmountAdjusted", c.getInt(6))
                    put("financialRevision", c.getLong(7))
                    put("taxesJson", c.getStringOrNull(8) ?: "[]")
                    put("evidenceJson", evidenceJson)
                    put("documentKey", c.getStringOrNull(10))
                    put("sourceSha256", c.getStringOrNull(11))
                    put("documentUuid", documentUuid)
                    put("driveAccountId", c.getStringOrNull(13))
                    put("driveContentHash", c.getStringOrNull(14))
                    put("driveSyncError", c.getStringOrNull(15))
                    put("fecha", c.getLong(16))
                    put("concepto", proveedor)
                    put("monto", c.getDouble(21))
                    put("totalDevengado", 0.0)
                    put("totalNeto", 0.0)
                    put("moneda", moneda)
                    put("fuente", proveedor)
                    put("categoria", c.getStringOrNull(18))
                    put("subcategoria", c.getStringOrNull(19))
                    if (ivaPercent != null) put("ivaPercent", ivaPercent) else putNull("ivaPercent")
                    put("irpfPercent", c.getDouble(26))
                    put("imagenUri", c.getStringOrNull(30))
                    put("driveFileId", c.getStringOrNull(31))
                    put("driveWebViewLink", c.getStringOrNull(32))
                    put("driveUploadPending", c.getInt(33))
                    put("notas", mergedNotas)
                    put("createdAt", c.getLong(35))
                    put("updatedAt", c.getLong(36))
                }
                db.insert("incomes", SQLiteDatabase.CONFLICT_IGNORE, values)
            }
        }

        db.execSQL(
            """
            DELETE FROM products
            WHERE invoiceId IN (
                SELECT id FROM invoices WHERE tipo = 'INGRESO'
            )
            """.trimIndent()
        )
        db.execSQL("DELETE FROM invoices WHERE tipo = 'INGRESO'")
    }

    private fun mergeProductLinesIntoNotes(
        db: SupportSQLiteDatabase,
        invoiceId: Long,
        currency: String,
        existingNotes: String?
    ): String? {
        val lines = mutableListOf<String>()
        db.query(
            "SELECT descripcion, cantidad, subtotal FROM products WHERE invoiceId = ?",
            arrayOf(invoiceId)
        ).use { cursor ->
            while (cursor.moveToNext()) {
                val desc = cursor.getStringOrNull(0).orEmpty()
                val qty = cursor.getDouble(1)
                val subtotal = cursor.getDouble(2)
                lines += "- $desc x$qty ($subtotal $currency)"
            }
        }
        if (lines.isEmpty()) return existingNotes
        val prefix = if (existingNotes.isNullOrBlank()) "" else "$existingNotes\n\n"
        return prefix + "Líneas migradas de la factura original:\n" + lines.joinToString("\n")
    }

    private fun buildLegacyEvidenceJson(
        paisCodigo: String,
        numeroFactura: String?,
        proveedor: String,
        nifEmisor: String?,
        nifReceptor: String?,
        baseImponible: Double?,
        cuotaIva: Double?,
        ivaPercent: Double?
    ): String? {
        val hasMetadata = numeroFactura != null ||
            nifEmisor != null ||
            nifReceptor != null ||
            baseImponible != null ||
            cuotaIva != null
        if (!hasMetadata) return null
        val evidence = DocumentEvidence(
            document = ScannedDocument(
                kind = "factura_emitida",
                country = paisCodigo,
                number = numeroFactura,
                issuer = proveedor.ifBlank { null },
                issuerTaxId = nifEmisor,
                recipientTaxId = nifReceptor,
                taxBase = baseImponible,
                vatAmount = cuotaIva,
                vatPercent = ivaPercent
            )
        )
        return DocumentEvidenceCodec.encode(evidence)
    }

    private fun android.database.Cursor.getStringOrNull(index: Int): String? =
        if (isNull(index)) null else getString(index)

    private fun android.database.Cursor.getDoubleOrNull(index: Int): Double? =
        if (isNull(index)) null else getDouble(index)
}

package com.gastos.local.database

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.gastos.domain.model.DocumentEvidenceCodec

/**
 * 20→21: justificante y afectación del gasto; base fiscal revisable en ingresos.
 *
 * - `documentKind`: COMPLETA / SIMPLIFICADA_CON_NIF / TICKET / UNKNOWN (filas antiguas).
 * - `vatDeductiblePct` / `irpfDeductiblePct`: 100 por defecto; turismos 50/0.
 * - `needsBaseReview`: los ingresos antiguos con IVA o IRPF pero sin base fiscal declarada no
 *   se interpretan por «monto»; se marcan para revisión y el motor los excluye con aviso.
 */
val MIGRATION_20_21: Migration = object : Migration(20, 21) {
    override fun migrate(db: SupportSQLiteDatabase) {
        listOf(
            "ALTER TABLE invoices ADD COLUMN documentKind TEXT NOT NULL DEFAULT 'UNKNOWN'",
            "ALTER TABLE invoices ADD COLUMN vatDeductiblePct INTEGER NOT NULL DEFAULT 100",
            "ALTER TABLE invoices ADD COLUMN irpfDeductiblePct INTEGER NOT NULL DEFAULT 100",
            "ALTER TABLE incomes ADD COLUMN needsBaseReview INTEGER NOT NULL DEFAULT 0"
        ).forEach(db::execSQL)
        db.execSQL(
            """
            UPDATE invoices
            SET vatDeductiblePct = 50, irpfDeductiblePct = 0
            WHERE (
                LOWER(COALESCE(subcategoria, '')) IN (
                    'combustible', 'fuel', 'gasolina', 'diesel', 'diésel',
                    'mantenimiento', 'maintenance', 'seguro del coche', 'car insurance',
                    'aparcamiento', 'parking', 'peajes', 'tolls',
                    'vehiculo', 'vehículo', 'coche', 'taller', 'itv'
                )
                OR (
                    LOWER(COALESCE(categoria, '')) IN ('transporte', 'transport', 'vehiculo', 'vehículo', 'coche')
                    AND LOWER(COALESCE(subcategoria, '')) NOT IN (
                        'transporte público', 'transporte publico', 'public transport',
                        'taxi', 'tren', 'metro', 'bus', 'autobús', 'autobus', 'vuelo', 'avión', 'avion'
                    )
                )
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            UPDATE incomes SET needsBaseReview = 1
            WHERE (ivaPercent IS NOT NULL AND ivaPercent > 0) OR irpfPercent > 0
            """.trimIndent()
        )
        // El SQL anterior no puede leer el JSON de evidencia. Se desmarcan los ingresos que ya
        // tenían una base fiscal declarada: el usuario no tiene que revisar lo que ya era correcto.
        val withBase = mutableListOf<Long>()
        db.query("SELECT id, evidenceJson FROM incomes WHERE needsBaseReview = 1").use { cursor ->
            while (cursor.moveToNext()) {
                val id = cursor.getLong(0)
                val evidence = DocumentEvidenceCodec.decode(cursor.getString(1))
                if (evidence?.document?.taxBase != null) withBase += id
            }
        }
        withBase.chunked(900).forEach { ids ->
            db.execSQL("UPDATE incomes SET needsBaseReview = 0 WHERE id IN (${ids.joinToString(",")})")
        }
    }
}

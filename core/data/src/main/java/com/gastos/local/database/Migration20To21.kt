package com.gastos.local.database

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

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
            UPDATE incomes SET needsBaseReview = 1
            WHERE (ivaPercent IS NOT NULL AND ivaPercent > 0) OR irpfPercent > 0
            """.trimIndent()
        )
    }
}

package com.gastos.local.database

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

/** Fase A: clasificación fiscal explícita. Las filas existentes quedan en UNKNOWN. */
val MIGRATION_19_20: Migration = object : Migration(19, 20) {
    override fun migrate(db: SupportSQLiteDatabase) {
        listOf(
            "ALTER TABLE invoices ADD COLUMN activityScope TEXT NOT NULL DEFAULT 'UNKNOWN'",
            "ALTER TABLE invoices ADD COLUMN vatTreatment TEXT NOT NULL DEFAULT 'UNKNOWN'",
            "ALTER TABLE invoices ADD COLUMN withholdingState TEXT NOT NULL DEFAULT 'UNKNOWN'",
            "ALTER TABLE invoices ADD COLUMN vatDeductible TEXT NOT NULL DEFAULT 'UNKNOWN'",
            "ALTER TABLE incomes ADD COLUMN activityScope TEXT NOT NULL DEFAULT 'UNKNOWN'",
            "ALTER TABLE incomes ADD COLUMN vatTreatment TEXT NOT NULL DEFAULT 'UNKNOWN'",
            "ALTER TABLE incomes ADD COLUMN withholdingState TEXT NOT NULL DEFAULT 'UNKNOWN'"
        ).forEach(db::execSQL)
    }
}

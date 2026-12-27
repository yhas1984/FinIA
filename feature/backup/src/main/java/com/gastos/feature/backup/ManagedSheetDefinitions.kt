package com.gastos.feature.backup

internal fun managedSheetDefinitions(
    locale: SheetsSchema.LocaleCode,
    profile: SheetsFiscalProfile = SheetsFiscalProfile.GENERIC
): List<ManagedSheet> {
    val descriptor = SheetsSchema.descriptor(locale)
    val spanish = locale == SheetsSchema.LocaleCode.ES
    val taxTitle = if (spanish) "Impuestos" else "Taxes"
    val fiscal = profile == SheetsFiscalProfile.ES_AUTONOMO
    val datePattern = if (fiscal) "dd/MM/yyyy" else "yyyy-mm-dd"
    val expenseFiscalAliases = if (spanish) {
        mapOf("Total del documento" to "Total del documento (a pagar)")
    } else {
        mapOf("Document total" to "Document total (to pay)")
    }
    val incomeFiscalAliases = if (spanish) {
        mapOf("Importe" to "Importe cobrado")
    } else {
        mapOf("Amount" to "Amount received")
    }
    val expenseFiscalMarkers = SheetsSchema.recibidasHeaders(locale, SheetsFiscalProfile.ES_AUTONOMO)
        .drop(30).take(4).map { it.toString() }.toSet()
    val incomeFiscalMarkers = SheetsSchema.ingresosHeaders(locale, SheetsFiscalProfile.ES_AUTONOMO)
        .drop(28).take(5).map { it.toString() }.toSet()
    val sheets = listOf(
        ManagedSheet(
            descriptor.recibidasTitle, SheetsSchema.recibidasHeaders(locale, profile), 14,
            dateColumns = setOf(1), rateColumns = setOf(18),
            numberColumns = setOf(5,6,7,8,9,10,16) + if (fiscal) setOf(30,37,38) else emptySet(),
            percentColumns = setOf(6,9) + if (fiscal) setOf(35,36) else emptySet(),
            integerColumns = if (fiscal) setOf(33) else emptySet(), key = SheetMetadata.EXPENSES, datePattern = datePattern,
            legacyHeaderSets = if (fiscal) listOf(SheetsSchema.recibidasHeaders(locale, SheetsFiscalProfile.GENERIC),
                SheetsSchema.recibidasHeaders(locale, profile).take(34)) else emptyList(),
            strictAliasMatch = fiscal, fiscalCanonicalHeaders = expenseFiscalAliases,
            fiscalMarkers = expenseFiscalMarkers
        ),
        ManagedSheet(
            descriptor.ingresosTitle, SheetsSchema.ingresosHeaders(locale, profile), 10,
            dateColumns = setOf(1), rateColumns = setOf(15),
            numberColumns = setOf(2,3,4,5,11,12,13) + if (fiscal) setOf(28,30,31,35) else emptySet(),
            percentColumns = setOf(5) + if (fiscal) setOf(29) else emptySet(),
            key = SheetMetadata.INCOMES, datePattern = datePattern,
            legacyHeaderSets = if (fiscal) listOf(SheetsSchema.ingresosHeaders(locale, SheetsFiscalProfile.GENERIC),
                SheetsSchema.ingresosHeaders(locale, profile).take(33)) else emptyList(),
            strictAliasMatch = fiscal, fiscalCanonicalHeaders = incomeFiscalAliases,
            fiscalMarkers = incomeFiscalMarkers
        ),
        ManagedSheet(
            descriptor.productosTitle, descriptor.productosHeaders, 8,
            dateColumns = setOf(17), rateColumns = setOf(13),
            numberColumns = setOf(1,2,3,4,5,9,10,11), percentColumns = setOf(4),
            key = SheetMetadata.PRODUCTS, datePattern = datePattern
        ),
        ManagedSheet(
            taxTitle,
            if (spanish) listOf("UUID", "Documento UUID", "Tipo", "Ámbito", "Impuesto", "Porcentaje", "Base original", "Cuota original", "Moneda", "Tratamiento", "Efecto", "Mes", "Año")
            else listOf("UUID", "Document UUID", "Kind", "Scope", "Tax", "Rate", "Original base", "Original amount", "Currency", "Treatment", "Effect", "Month", "Year"),
            0, numberColumns = setOf(5,6,7), percentColumns = setOf(5),
            key = SheetMetadata.TAXES, datePattern = datePattern
        )
    )
    return if (fiscal) sheets + listOf(
        ManagedSheet(
            "Trimestres", SheetsSchema.trimestresHeaders, 0,
            numberColumns = setOf(2), key = SheetMetadata.TRIMESTRES, datePattern = datePattern
        ),
        ManagedSheet(
            "Notas", SheetsSchema.notasHeaders, 0,
            key = SheetMetadata.NOTAS, datePattern = datePattern
        )
    ) else sheets
}

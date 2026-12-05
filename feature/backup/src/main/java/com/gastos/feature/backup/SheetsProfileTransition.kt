package com.gastos.feature.backup

import com.google.api.services.sheets.v4.model.Request
import com.google.api.services.sheets.v4.model.SheetProperties
import com.google.api.services.sheets.v4.model.Spreadsheet
import com.google.api.services.sheets.v4.model.UpdateSheetPropertiesRequest

/**
 * Fiscal tabs are hidden, never deleted, when the profile leaves ES_AUTONOMO. Their data and
 * titles stay in the workbook so switching back restores them without a migration.
 */
internal object SheetsProfileTransition {
    fun requests(book: Spreadsheet, previous: SheetsFiscalProfile?, current: SheetsFiscalProfile): List<Request> {
        if (previous == null || previous == current) return emptyList()
        val visible: Boolean = current == SheetsFiscalProfile.ES_AUTONOMO
        return listOf(SheetMetadata.TRIMESTRES, SheetMetadata.NOTAS).mapNotNull { key ->
            val sheet = SheetMetadata.keyed(book, key) ?: return@mapNotNull null
            val properties = sheet.properties
            if ((properties.hidden ?: false) == !visible) return@mapNotNull null
            Request().setUpdateSheetProperties(UpdateSheetPropertiesRequest()
                .setProperties(SheetProperties().setSheetId(properties.sheetId).setHidden(!visible))
                .setFields("hidden"))
        }
    }
}

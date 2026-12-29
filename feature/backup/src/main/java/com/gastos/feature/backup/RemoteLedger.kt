package com.gastos.feature.backup

import com.gastos.domain.model.UserProfileMode
import com.gastos.storage.LedgerSlot

/** Slots describe on-device storage only. New remote identities follow the selected role. */
internal data class RemoteLedger(val mode: UserProfileMode, val slot: LedgerSlot = LedgerSlot.current) {
    val tag: String get() = mode.name

    fun matches(properties: Map<String, String>?, linked: Boolean = false): Boolean {
        val role = properties?.get("finaiSpace")
        return role == tag || (linked && mode != UserProfileMode.NEGOCIO && slot.acceptsRemote(role))
    }

    fun checkWorkbook(properties: Map<String, String>, linked: Boolean, auditOnly: Boolean) {
        val marker = properties["finaiAudit"]
        if (auditOnly) {
            check(!marker.isNullOrBlank() && properties["finaiBackupOf"] == "qa-$marker") { "SHEETS_OTHER_SPACE" }
        } else {
            check(marker == null && properties["finaiBackupOf"] == null) { "SHEETS_OTHER_SPACE" }
        }
        check(matches(properties, linked)) { "SHEETS_OTHER_SPACE" }
    }
}

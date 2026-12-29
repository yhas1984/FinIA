package com.gastos.feature.backup

import com.gastos.domain.model.UserProfileMode
import com.gastos.storage.LedgerSlot
import org.junit.Assert.*
import org.junit.Test

class RemoteLedgerTest {
    @Test fun identitiesSurviveReversedOnboardingOrder() {
        for (role in UserProfileMode.entries) {
            val source = RemoteLedger(role, LedgerSlot.ORIGINAL)
            val properties = mapOf("finaiSpace" to source.tag)
            assertTrue(RemoteLedger(role, LedgerSlot.SECOND).matches(properties))
            UserProfileMode.entries.filterNot { it == role }.forEach {
                assertFalse(RemoteLedger(it, LedgerSlot.ORIGINAL).matches(properties, linked = true))
            }
        }
    }

    @Test fun businessNeverAdoptsAnUntaggedOrLegacyFiscalBook() {
        for (slot in LedgerSlot.entries) {
            val business = RemoteLedger(UserProfileMode.NEGOCIO, slot)
            assertFalse(business.matches(emptyMap(), linked = true))
            for (tag in listOf(slot.name, "PARTICULAR", "AUTONOMO")) {
                assertFalse(business.matches(mapOf("finaiSpace" to tag), linked = true))
            }
            assertTrue(business.matches(mapOf("finaiSpace" to "NEGOCIO")))
        }
    }

    @Test fun unlinkedLegacyFilesAndOtherSpacesCannotBeClaimed() {
        val ledger = RemoteLedger(UserProfileMode.PARTICULAR, LedgerSlot.ORIGINAL)
        assertFalse(ledger.matches(emptyMap()))
        assertFalse(ledger.matches(mapOf("finaiSpace" to "ORIGINAL")))
        assertTrue(ledger.matches(emptyMap(), linked = true))
        assertThrows(IllegalStateException::class.java) {
            ledger.checkWorkbook(mapOf("finaiSpace" to "AUTONOMO"), linked = true, auditOnly = false)
        }
    }

    @Test fun aBackupOrTestBookNeverBecomesALiveDestination() {
        val ledger = RemoteLedger(UserProfileMode.PARTICULAR)
        val ordinary = mapOf("finaiSpace" to ledger.tag)
        val qa = ordinary + mapOf("finaiAudit" to "id", "finaiBackupOf" to "qa-id")
        ledger.checkWorkbook(ordinary, linked = true, auditOnly = false)
        ledger.checkWorkbook(qa, linked = true, auditOnly = true)
        assertThrows(IllegalStateException::class.java) { ledger.checkWorkbook(qa, true, false) }
        assertThrows(IllegalStateException::class.java) { ledger.checkWorkbook(ordinary, true, true) }
        assertThrows(IllegalStateException::class.java) { ledger.checkWorkbook(qa + ("finaiAudit" to "other"), true, true) }
    }

    @Test fun onlyOwningGraphMayProcessJobsIncludingLegacyJobs() {
        for (slot in LedgerSlot.entries) {
            assertTrue(slot.ownsWork(slot.name))
            assertFalse(slot.ownsWork(slot.other.name))
            assertFalse(slot.ownsWork("invalid"))
            assertEquals(slot == LedgerSlot.ORIGINAL, slot.ownsWork(null))
            for (name in listOf("finai_remote_sync", "finai_remote_sync.timer", "finai_encrypted_cloud_backup", "wallet:1")) {
                assertNotEquals(slot.nameFor(name), slot.other.nameFor(name))
            }
        }
    }
}

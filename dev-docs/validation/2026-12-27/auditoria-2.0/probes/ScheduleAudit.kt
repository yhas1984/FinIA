package com.gastos.di

import android.os.Bundle
import androidx.test.platform.app.InstrumentationRegistry
import androidx.work.WorkManager
import com.gastos.extension.commitChanges
import com.gastos.feature.backup.CloudBackupPreferences
import com.gastos.feature.backup.CloudBackupScheduler
import com.gastos.storage.LedgerSlot
import dagger.hilt.android.EntryPointAccessors
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Test

/** Two invocations separated by the actual UI switch, isolated package only. */
class ScheduleAudit {
    /** Run after checkWork, once per process, starting at ORIGINAL with SECOND enabled. */
    @Test fun combinations() {
        val args = InstrumentationRegistry.getArguments()
        val step = checkNotNull(args.getString("matrixStep")?.toIntOrNull())
        val inst = InstrumentationRegistry.getInstrumentation()
        val context = inst.targetContext
        check(context.packageName == "com.gastos.ingresos.uitest.dev")
        val app = EntryPointAccessors.fromApplication(context, LiveAccountTestEntryPoint::class.java)
        check(!app.sheets().isSignedIn())
        val settings = EntryPointAccessors.fromApplication(context, ChatHistoryTestEntryPoint::class.java).settingsRepository()
        val current = LedgerSlot.current
        check(current == if (step % 2 == 0) LedgerSlot.ORIGINAL else LedgerSlot.SECOND)
        val flags = listOf("01", "11", "10", "00", "01", "01", "00")
        val manager = WorkManager.getInstance(context)
        fun verify(expected: String) {
            for ((i, slot) in LedgerSlot.entries.withIndex()) {
                val work = manager.getWorkInfosForUniqueWork(slot.nameFor("finai_encrypted_cloud_backup")).get()
                check(work.count { !it.state.isFinished } == expected[i].digitToInt()) { "step=$step space=$slot" }
            }
        }
        verify(flags[step])
        val prefs = CloudBackupPreferences(context)
        prefs.selectAccount("qa-only-no-google-account")
        prefs.setEnabled(flags[step+1][current.ordinal] == '1')
        check(context.getSharedPreferences(current.nameFor("finai_cloud_backup"), android.content.Context.MODE_PRIVATE)
            .commitChanges { putInt("qa-matrix",step) })
        CloudBackupScheduler(context,prefs).reconcile()
        verify(flags[step+1])
        runBlocking { check(settings.openOtherSpace()) }
        inst.sendStatus(2,Bundle().apply { putString("audit","step=$step space=$current flags=${flags[step+1]}") })
    }

    @Test fun checkWork() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        check(context.packageName == "com.gastos.ingresos.uitest.dev")
        val app = EntryPointAccessors.fromApplication(context, LiveAccountTestEntryPoint::class.java)
        check(!app.sheets().isSignedIn())
        val settings = EntryPointAccessors.fromApplication(context, ChatHistoryTestEntryPoint::class.java).settingsRepository()
        val prefs = CloudBackupPreferences(context)
        val scheduler = CloudBackupScheduler(context,prefs)
        val wm = WorkManager.getInstance(context)
        val source = LedgerSlot.valueOf(checkNotNull(InstrumentationRegistry.getArguments().getString("source")))
        val original = context.getSharedPreferences(source.nameFor("finai_cloud_backup"),android.content.Context.MODE_PRIVATE)
        val prepare = InstrumentationRegistry.getArguments().getString("prepare") == "true"
        check(LedgerSlot.current == if (prepare) source else source.other)
        if (prepare) {
            runBlocking {
                check(settings.settings.first().defaultCountry == "ES")
            }
            prefs.selectAccount("qa-only-no-google-account")
            prefs.setEnabled(true)
            check(original.commitChanges { putBoolean("qa-barrier",true) })
        }
        scheduler.reconcile()
        val work = wm.getWorkInfosForUniqueWork(source.nameFor("finai_encrypted_cloud_backup")).get()
        val active = work.count { !it.state.isFinished }
        check(active == 1) { "The source space must retain its periodic backup" }
        val value = "space=" + LedgerSlot.current + " currentBackup=" + prefs.status().enabled +
            " sourceFlag=" + original.all.any { it.key.endsWith(":qa-only-no-google-account") && it.value == true } +
            " scheduled=" + active + " states=" + work.map { it.state }
        if (prepare) runBlocking { check(settings.openOtherSpace()) }
        instrumentation.sendStatus(2,Bundle().apply { putString("audit",value) })
    }
}

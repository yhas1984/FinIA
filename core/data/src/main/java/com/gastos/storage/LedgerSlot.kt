package com.gastos.storage

import android.content.Context
import com.gastos.extension.commitChanges

/**
 * One immutable namespace per application process. In particular a sync worker that is
 * already running can never follow a UI switch into another ledger. The original slot
 * keeps all pre-2.0 paths, including absolute paths embedded in existing receipts.
 */
enum class LedgerSlot(private val prefix: String) {
    ORIGINAL(""), SECOND("second_");

    fun nameFor(file: String) = prefix + file
    val other get() = if (this == ORIGINAL) SECOND else ORIGINAL
    fun acceptsRemote(tag: String?): Boolean = tag == name || (tag == null && this == ORIGINAL)

    /** Work scheduled before independent spaces always belongs to the original database. */
    fun ownsWork(origin: String?): Boolean = origin == name || (origin == null && this == ORIGINAL)

    companion object {
        const val WORK_ORIGIN = "finai_work_origin"
        private const val PREFERENCES = "finai_workspaces"
        @Volatile var current = ORIGINAL
            private set

        fun initialize(context: Context) {
            val prefs = context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)
            current = if (prefs.getBoolean("second", false)) SECOND else ORIGINAL
        }

        fun selectForNextLaunch(context: Context): Boolean =
            context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)
                .commitChanges { putBoolean("second", current.other == SECOND) }

        fun file(name: String) = current.nameFor(name)
    }
}

package com.gastos.extension

import android.annotation.SuppressLint
import android.content.SharedPreferences

/** Unlike KTX edit(commit = true), propagate the disk write result to the caller. */
@SuppressLint("UseKtx")
inline fun SharedPreferences.commitChanges(changes: SharedPreferences.Editor.() -> Unit): Boolean =
    edit().apply(changes).commit()

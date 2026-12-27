package com.gastos.extension

import android.os.StatFs
import java.io.File

/**
 * Measure immediately writable space on the destination volume. Backup and rollback
 * can both depend on cached files, so do not count caches Android could reclaim.
 * StatFs also supports frequent checks while streaming an archive.
 */
fun availableBackupBytes(directory: File): Long = StatFs(directory.absolutePath).availableBytes

package com.gastos.feature.backup

import androidx.compose.foundation.text.input.TextObfuscationMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class BackupPasswordFieldTest {
    @Test
    fun `last character reveal honors the Android password setting`() {
        assertEquals(TextObfuscationMode.System, backupPasswordMode(enabled = true))
    }

    @Test
    fun `all characters are masked while restoring`() {
        assertEquals(TextObfuscationMode.Hidden, backupPasswordMode(enabled = false))
    }

    @Test
    fun `confirmation compares text contents across independent field buffers`() {
        assertNull(validateBackupPassword(StringBuilder("12345678"), StringBuilder("12345678")))
        assertEquals(R.string.backup_password_mismatch, validateBackupPassword("12345678", "12345679"))
        assertEquals(R.string.backup_password_too_short, validateBackupPassword("1234567", "1234567"))
    }
}

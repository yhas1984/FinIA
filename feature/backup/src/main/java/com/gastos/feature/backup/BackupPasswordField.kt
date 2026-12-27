package com.gastos.feature.backup

import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.TextObfuscationMode
import androidx.compose.material3.OutlinedSecureTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable

// Let Android decide whether to reveal the last typed character. Never reveal it during restore.
internal fun backupPasswordMode(enabled: Boolean): TextObfuscationMode =
    if (enabled) TextObfuscationMode.System else TextObfuscationMode.Hidden

@Composable
internal fun BackupPasswordField(state: TextFieldState, label: String, enabled: Boolean = true) {
    OutlinedSecureTextField(
        state = state,
        label = { Text(label) },
        textObfuscationMode = backupPasswordMode(enabled),
        textObfuscationCharacter = '*',
        enabled = enabled
    )
}

internal fun validateBackupPassword(password: CharSequence, confirmation: CharSequence): Int? =
    when {
        password.length < 8 -> R.string.backup_password_too_short
        !password.contentEquals(confirmation) -> R.string.backup_password_mismatch
        else -> null
    }

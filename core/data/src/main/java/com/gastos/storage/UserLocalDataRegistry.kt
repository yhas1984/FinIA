package com.gastos.storage

/**
 * Registro único de almacenamiento local con datos del usuario fuera de Room.
 *
 * El borrado de cuenta y su test se alimentan de esta lista: un nombre nuevo debe
 * añadirse aquí para que el barrido lo cubra y el test lo exija.
 */
object UserLocalDataRegistry {

    /** SharedPreferences con email, IDs de Google, libro, consentimiento o importes fiscales. */
    const val SHEETS_SYNC_PREFERENCES = "finai_sheets_sync"
    const val DRIVE_SYNC_PREFERENCES = "finai_drive_sync"
    const val CLOUD_BACKUP_PREFERENCES = "finai_cloud_backup"
    const val FISCAL_MANUAL_INPUTS_PREFERENCES = "finai_fiscal_manual_inputs"
    const val DEVICE_INSTANCE_PREFERENCES = "finai_device_instance"
    const val WALLET_CAPTURE_PREFERENCES = "finai_wallet_capture"
    const val BILLING_PREFERENCES = "finai_billing"
    const val ENCRYPTED_BILLING_PREFERENCES = "finai_billing_secure"

    val sharedPreferencesNames: List<String> = listOf(
        SHEETS_SYNC_PREFERENCES,
        DRIVE_SYNC_PREFERENCES,
        CLOUD_BACKUP_PREFERENCES,
        FISCAL_MANUAL_INPUTS_PREFERENCES,
        DEVICE_INSTANCE_PREFERENCES,
        WALLET_CAPTURE_PREFERENCES,
        BILLING_PREFERENCES,
        ENCRYPTED_BILLING_PREFERENCES
    )

    const val CACHE_DRIVE_IMAGES = "drive_images"
    const val CACHE_FISCAL_EXPORTS = "fiscal_exports"
    const val CACHE_CLOUD_RESTORE_PREFIX = "cloud_restore_"
    const val CACHE_BACKUP_RESTORE_PREFIX = "backup_restore_"
    const val CACHE_PDF_PREVIEW_PREFIX = "pdf_preview_"

    /** Prefijos de caché: imágenes de Drive, exportaciones fiscales, restauraciones y previews. */
    val cachePrefixes: List<String> = listOf(
        CACHE_DRIVE_IMAGES,
        CACHE_FISCAL_EXPORTS,
        CACHE_CLOUD_RESTORE_PREFIX,
        CACHE_BACKUP_RESTORE_PREFIX,
        CACHE_PDF_PREVIEW_PREFIX
    )
}

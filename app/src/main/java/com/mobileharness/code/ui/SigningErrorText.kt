package com.mobileharness.code.ui

import com.mobileharness.code.R
import com.mobileharness.code.signing.BackupException
import com.mobileharness.code.signing.BackupExceptionCodes
import com.mobileharness.code.signing.KeystoreException
import com.mobileharness.code.signing.KeystoreExceptionCodes
import com.mobileharness.code.signing.VaultLockedException

/**
 * B15: the single place that turns a stable signing/backup error code into a user-visible string.
 *
 * The app renders these screens in English (`translatable="false"` resources, matching the rest of
 * the signing block), so user-visible text must never come from `Throwable.message`: those messages
 * are internal diagnostics written in Serbian and used to leak untranslated text into the UI.
 *
 * The mapping is kept out of `MainViewModel` so it can be exercised by a plain JVM test without
 * Android: [text] resolves a string resource id.
 */
internal object SigningErrorText {

    /** Text for any signing/backup failure. */
    fun of(e: Throwable, text: (Int) -> String): String = when (e) {
        is VaultLockedException -> text(R.string.signing_vault_locked)
        is KeystoreException -> keystore(e.code, text)
        is BackupException -> backup(e.code, text)
        // Only an explicitly marked [UserFacingException] carries localised copy. Anything else is a
        // platform/JCA failure whose message is internal diagnostics (paths, algorithm names, stack
        // fragments) and is therefore replaced by a generic sentence. The full throwable still
        // reaches the debug-only log from the call site.
        is UserFacingException -> e.message?.takeIf { it.isNotBlank() } ?: text(R.string.signing_vault_failed)
        else -> text(R.string.signing_vault_failed)
    }

    /** Text for a [KeystoreExceptionCodes] value. */
    fun keystore(code: String, text: (Int) -> String): String = when (code) {
        KeystoreExceptionCodes.WRONG_STORE_PASSWORD -> text(R.string.signing_vault_wrong_store_password)
        KeystoreExceptionCodes.WRONG_KEY_PASSWORD -> text(R.string.signing_vault_wrong_key_password)
        KeystoreExceptionCodes.NOT_A_KEYSTORE -> text(R.string.signing_vault_not_a_keystore)
        KeystoreExceptionCodes.NO_PRIVATE_KEY -> text(R.string.signing_vault_no_private_key)
        KeystoreExceptionCodes.MISSING_FILE -> text(R.string.signing_vault_missing_file)
        KeystoreExceptionCodes.KEY_CERT_MISMATCH -> text(R.string.signing_vault_key_cert_mismatch)
        KeystoreExceptionCodes.FINGERPRINT_MISMATCH -> text(R.string.signing_vault_fingerprint_mismatch)
        KeystoreExceptionCodes.KEY_NOT_FOUND -> text(R.string.signing_vault_missing)
        KeystoreExceptionCodes.INVALID_SPEC -> text(R.string.signing_vault_invalid_spec)
        KeystoreExceptionCodes.STORE_WRITE_FAILED -> text(R.string.signing_vault_store_write_failed)
        KeystoreExceptionCodes.DELETE_FAILED -> text(R.string.signing_vault_delete_failed)
        KeystoreExceptionCodes.REIMPORT_MISMATCH -> text(R.string.signing_vault_reimport_mismatch)
        KeystoreExceptionCodes.RESTORE_FAILED -> text(R.string.signing_vault_restore_failed)
        else -> text(R.string.signing_vault_failed)
    }

    /**
     * Text for a [BackupExceptionCodes] value. Every known code maps to its own resource; the
     * fallback is a generic sentence, never the exception message.
     */
    fun backup(code: String, text: (Int) -> String): String = when (code) {
        BackupExceptionCodes.NO_KEYS -> text(R.string.signing_vault_no_keys)
        BackupExceptionCodes.NO_BACKUPS -> text(R.string.signing_cloud_no_backups)
        BackupExceptionCodes.WEAK_PASSPHRASE -> text(R.string.signing_vault_weak_passphrase)
        BackupExceptionCodes.WRONG_PASSPHRASE -> text(R.string.signing_vault_wrong_passphrase)
        BackupExceptionCodes.MISSING_FILE -> text(R.string.signing_vault_missing_file)
        BackupExceptionCodes.NOT_A_BACKUP -> text(R.string.signing_vault_not_a_backup)
        BackupExceptionCodes.UNSUPPORTED_VERSION -> text(R.string.signing_vault_unsupported_backup)
        BackupExceptionCodes.TOO_LARGE -> text(R.string.signing_vault_backup_too_large)
        BackupExceptionCodes.INVALID_BACKUP -> text(R.string.signing_vault_invalid_backup)
        BackupExceptionCodes.VERIFY_FAILED -> text(R.string.signing_vault_backup_verify_failed)
        BackupExceptionCodes.ENCRYPTION_UNSUPPORTED -> text(R.string.signing_vault_encryption_unsupported)
        BackupExceptionCodes.NO_PROJECT_KEY -> text(R.string.project_backup_no_key)
        BackupExceptionCodes.NO_PROJECT_BACKUPS -> text(R.string.project_backup_no_backups)
        BackupExceptionCodes.NOT_A_PROJECT_BACKUP -> text(R.string.project_backup_not_a_project_backup)
        else -> text(R.string.signing_vault_backup_failed)
    }
}

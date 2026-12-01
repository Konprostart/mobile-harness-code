package com.mobileharness.code.signing

/**
 * Encrypts small secrets (keystore passwords) with a device bound key.
 *
 * The Android implementation is backed by the Android Keystore (AES-256-GCM). Keeping
 * this behind an interface means [KeyRepository] stays plain JVM code and is unit tested.
 */
interface SecretCipher {
    /** True when encrypt/decrypt can be used at all on this device. */
    val isAvailable: Boolean

    fun encrypt(plaintext: String): String

    /** Returns null when the secret cannot be decrypted (e.g. device key was lost). */
    fun decrypt(token: String): String?
}

/** A keystore password stored on disk can no longer be decrypted on this device. */
class VaultLockedException(message: String, cause: Throwable? = null) : Exception(message, cause)

/**
 * Stand-in used when the device backed cipher cannot even be created (for example a broken or
 * locked Android Keystore). Every operation fails closed with a [VaultLockedException] instead of
 * crashing the app, so the rest of the app keeps working and the vault shows an honest error.
 */
class UnavailableSecretCipher(private val cause: Throwable? = null) : SecretCipher {
    override val isAvailable: Boolean get() = false

    override fun encrypt(plaintext: String): String = throw VaultLockedException(
        "Skladište lozinki (Android Keystore) nije dostupno na ovom uređaju.",
        cause,
    )

    override fun decrypt(token: String): String? = null
}

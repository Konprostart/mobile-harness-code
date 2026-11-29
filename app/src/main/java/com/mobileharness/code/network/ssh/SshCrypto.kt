package com.mobileharness.code.network.ssh

import org.bouncycastle.jce.provider.BouncyCastleProvider
import java.security.Security

/**
 * JCA-provider bootstrap for the SSH layer.
 *
 * sshj negotiates `curve25519-sha256` (and verifies `ssh-ed25519` host keys) by default, and both
 * of those primitives are implemented by the full BouncyCastle provider. On Android the platform
 * ships its own, feature-limited `BC` provider that does NOT expose the X25519 `KeyPairGenerator` /
 * `KeyAgreement` (or Ed25519 in a form sshj can use), so a fresh connect fails with
 * `NoSuchAlgorithmException` ("No such algorithm: X25519") before any credential is sent.
 *
 * This helper registers the full bundled BouncyCastle under the same `BC` name and at the same
 * position as the platform provider — mirroring the signing layer's [com.mobileharness.code.signing
 * .KeystoreTools.ensureProviders] — so sshj's `Security.getProvider("BC")` check keeps working and
 * the JCA provider order is unchanged. It is idempotent and safe to call from any thread, before
 * every SSH handshake.
 */
object SshCrypto {

    private const val BC_NAME = BouncyCastleProvider.PROVIDER_NAME // "BC"

    @Volatile
    private var ready = false

    @Synchronized
    fun ensureBouncyCastle() {
        if (ready) return
        runCatching {
            val existing = Security.getProvider(BC_NAME)
            when {
                existing == null -> Security.addProvider(BouncyCastleProvider())
                existing !is BouncyCastleProvider -> {
                    // Android's platform BC is a different class. Replace it with the full bundled
                    // provider at the exact same position so provider order (and therefore default
                    // crypto resolution) is preserved.
                    val position = Security.getProviders().indexOfFirst { it.name == BC_NAME }
                    Security.removeProvider(BC_NAME)
                    if (position >= 0) {
                        Security.insertProviderAt(BouncyCastleProvider(), position + 1)
                    } else {
                        Security.addProvider(BouncyCastleProvider())
                    }
                }
                // else: the full bundled provider is already present — nothing to do.
            }
            ready = true
        }
    }

    /**
     * Maps a low-level handshake failure to a user-facing message without leaking secret material.
     * The raw exception text for a missing key-exchange/host-key algorithm is cryptic ("No such
     * algorithm: X25519"), so it is translated into an actionable explanation. Any other failure
     * passes through its original (never credential-bearing) message.
     */
    fun friendlyFailure(cause: Throwable?): String {
        var current: Throwable? = cause
        var sawNoSuchAlgorithm = false
        var sawX25519 = false
        while (current != null) {
            val message = current.message.orEmpty()
            if (message.contains("NoSuchAlgorithm", ignoreCase = true) ||
                message.contains("No such algorithm", ignoreCase = true)
            ) {
                sawNoSuchAlgorithm = true
            }
            if (message.contains("X25519", ignoreCase = true) ||
                message.contains("x25519", ignoreCase = true) ||
                message.contains("curve25519", ignoreCase = true) ||
                message.contains("Ed25519", ignoreCase = true)
            ) {
                sawX25519 = true
            }
            current = current.cause
        }
        return when {
            sawNoSuchAlgorithm && sawX25519 ->
                "This server requires a modern key-exchange algorithm (curve25519-sha256) " +
                    "that could not be initialized. Update the app and retry."
            sawNoSuchAlgorithm ->
                "This server requires a cryptographic algorithm that is not available on this device."
            else -> cause?.message?.takeIf(String::isNotBlank) ?: "SSH connection failed"
        }
    }
}

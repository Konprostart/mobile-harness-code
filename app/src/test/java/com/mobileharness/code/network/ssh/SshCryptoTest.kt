package com.mobileharness.code.network.ssh

import java.security.KeyPairGenerator
import java.security.NoSuchAlgorithmException
import java.security.Security
import javax.crypto.KeyAgreement
import org.bouncycastle.jce.provider.BouncyCastleProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SshCryptoTest {

    @Test
    fun ensureBouncyCastleRegistersFullProvider() {
        SshCrypto.ensureBouncyCastle()
        val provider = Security.getProvider("BC")
        assertNotNull("full BouncyCastle should be registered under 'BC'", provider)
        assertTrue("provider should be the full bundled BouncyCastle", provider is BouncyCastleProvider)
    }

    @Test
    fun ensureBouncyCastleIsIdempotent() {
        SshCrypto.ensureBouncyCastle()
        SshCrypto.ensureBouncyCastle()
        assertTrue(Security.getProvider("BC") is BouncyCastleProvider)
    }

    @Test
    fun x25519KeyAgreementAndKeyPairAreAvailableAfterRegistration() {
        SshCrypto.ensureBouncyCastle()
        // These are exactly the JCA lookups sshj's Curve25519DH performs during curve25519-sha256.
        val keyAgreement = KeyAgreement.getInstance("X25519", "BC")
        val keyPairGenerator = KeyPairGenerator.getInstance("X25519", "BC")
        assertNotNull(keyAgreement)
        assertNotNull(keyPairGenerator)
    }

    @Test
    fun friendlyFailureMapsUnsupportedX25519ToActionableMessage() {
        val message = SshCrypto.friendlyFailure(NoSuchAlgorithmException("No such algorithm: X25519"))
        assertTrue(message.contains("curve25519-sha256"))
        assertTrue(message.contains("could not be initialized"))
    }

    @Test
    fun friendlyFailureMapsEd25519HostKeyToActionableMessage() {
        val message = SshCrypto.friendlyFailure(NoSuchAlgorithmException("No such algorithm: Ed25519"))
        assertTrue(message.contains("curve25519-sha256"))
    }

    @Test
    fun friendlyFailureMapsGenericUnsupportedAlgorithmWithoutNamingCrypto() {
        val message = SshCrypto.friendlyFailure(NoSuchAlgorithmException("No such algorithm: banana"))
        assertTrue(message.contains("not available on this device"))
    }

    @Test
    fun friendlyFailurePassesThroughOrdinaryMessages() {
        assertEquals("connection refused", SshCrypto.friendlyFailure(RuntimeException("connection refused")))
    }

    @Test
    fun friendlyFailureHandlesNullCause() {
        assertEquals("SSH connection failed", SshCrypto.friendlyFailure(null))
    }
}

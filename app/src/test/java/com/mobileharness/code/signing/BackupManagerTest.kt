package com.mobileharness.code.signing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.File

class BackupManagerTest {

    private fun entries(dir: File, count: Int = 2): List<BackupEntry> =
        (0 until count).map { index ->
            val (file, identity) = Fixtures.identity(dir, alias = "key$index", password = "pass-$index-123")
            BackupEntry(
                id = "id$index",
                displayName = "Test ključ $index",
                storeType = KeystoreTools.detectType(file),
                keystoreBytes = file.readBytes(),
                storePassword = "pass-$index-123".toCharArray(),
                primaryAlias = identity.alias,
                aliases = listOf(identity.alias),
                keyPasswords = mapOf(identity.alias to "pass-$index-123".toCharArray()),
                fingerprintSha256 = CertUtils.sha256Fingerprint(identity.certificate),
                source = "generated",
            )
        }

    @Test
    fun `backup roundtrip restores usable keystores`() {
        val dir = Fixtures.tempDir("backup")
        val backup = File(Fixtures.tempDir("backup-out"), "signiffia-backup.sgnbak")

        BackupManager.write(backup, "correct horse battery".toCharArray(), entries(dir))
        assertTrue(backup.exists())
        assertTrue(BackupManager.isBackupFile(backup))
        assertFalse("backup must not leak plain passwords",
            String(backup.readBytes(), Charsets.ISO_8859_1).contains("pass-0-123"))

        val summary = BackupManager.read(backup, "correct horse battery".toCharArray())
        assertEquals(2, summary.keys.size)
        assertEquals("Test ključ 1", summary.keys[1].displayName)

        // Every restored keystore must open with its password and be usable.
        summary.keys.forEach { entry ->
            val temp = File(dir, "restored-${entry.id}.p12")
            temp.writeBytes(entry.keystoreBytes)
            val ks = KeystoreTools.load(temp, entry.storeType, entry.storePassword)
            val (key, chain) = KeystoreTools.privateKey(ks, entry.primaryAlias, entry.storePassword)
            SigningEngine.signApk(
                Fixtures.apkFile(dir, "for-${entry.id}.apk"),
                File(dir, "signed-${entry.id}.apk"),
                SigningIdentity(entry.primaryAlias, key, chain),
                SchemeOptions(),
                minSdk = 26,
            )
        }
    }

    @Test
    fun `wrong backup password is rejected`() {
        val dir = Fixtures.tempDir("backup-wrong")
        val backup = File(dir, "b.sgnbak")
        BackupManager.write(backup, "correct horse battery".toCharArray(), entries(dir, 1))

        try {
            BackupManager.read(backup, "wrong passphrase".toCharArray())
            fail("Expected BackupException")
        } catch (e: BackupException) {
            assertTrue(e.message!!.contains("lozinka", ignoreCase = true))
        }
    }

    @Test
    fun `corrupted backup is rejected`() {
        val dir = Fixtures.tempDir("backup-corrupt")
        val backup = File(dir, "b.sgnbak")
        BackupManager.write(backup, "correct horse battery".toCharArray(), entries(dir, 1))
        val bytes = backup.readBytes()
        bytes[bytes.size - 5] = (bytes[bytes.size - 5] + 1).toByte()
        backup.writeBytes(bytes)

        try {
            BackupManager.read(backup, "correct horse battery".toCharArray())
            fail("Expected BackupException")
        } catch (e: BackupException) {
            assertTrue(e.message!!.isNotBlank())
        }
    }

    @Test
    fun `backup with a fingerprint mismatch is rejected`() {
        val dir = Fixtures.tempDir("backup-fp")
        val backup = File(dir, "b.sgnbak")
        val broken = entries(dir, 1).map { it.copy(fingerprintSha256 = "AA:BB:CC") }
        BackupManager.write(backup, "correct horse battery".toCharArray(), broken, verifyAfterWrite = false)

        try {
            BackupManager.read(backup, "correct horse battery".toCharArray())
            fail("Expected BackupException")
        } catch (e: BackupException) {
            assertTrue(e.message!!.contains("Fingerprint"))
        }
    }

    @Test
    fun `writing a backup without keys reports the stable no-keys code`() {
        val dir = Fixtures.tempDir("backup-none")
        try {
            BackupManager.write(File(dir, "b.sgnbak"), "long-enough-pass".toCharArray(), emptyList())
            fail("Expected BackupException")
        } catch (e: BackupException) {
            assertEquals(BackupExceptionCodes.NO_KEYS, e.code)
        }
    }

    @Test
    fun `short passphrase is refused`() {
        val dir = Fixtures.tempDir("backup-short")
        try {
            BackupManager.write(File(dir, "b.sgnbak"), "short".toCharArray(), entries(dir, 1))
            fail("Expected BackupException")
        } catch (e: BackupException) {
            assertTrue(e.message!!.contains("najmanje"))
            assertEquals(BackupExceptionCodes.WEAK_PASSPHRASE, e.code)
        }
    }

    @Test
    fun `random file is not detected as a backup`() {
        val dir = Fixtures.tempDir("backup-random")
        val file = File(dir, "random.bin")
        file.writeBytes(ByteArray(256) { 0x7F })
        assertFalse(BackupManager.isBackupFile(file))
        try {
            BackupManager.read(file, "whatever123".toCharArray())
            fail("Expected BackupException")
        } catch (e: BackupException) {
            assertTrue(e.message!!.contains("nije Mobile Harness backup"))
        }
    }

    // ---------------------------------------------------------------- B1 / B8

    @Test
    fun `B8 a truncated backup file is rejected before it can be reported as success`() {
        val dir = Fixtures.tempDir("b8-truncated")
        val backup = File(dir, "b.sgnbak")
        BackupManager.write(backup, "correct horse battery".toCharArray(), entries(dir, 1))
        val bytes = backup.readBytes()
        // A provider that cut the upload short: valid header, missing payload.
        backup.writeBytes(bytes.copyOf(bytes.size / 2))

        try {
            BackupManager.read(backup, "correct horse battery".toCharArray())
            fail("Expected BackupException")
        } catch (e: BackupException) {
            assertTrue(e.message!!.isNotBlank())
        }
    }

    @Test
    fun `B1 backup round trip keeps a different password per alias`() {
        val dir = Fixtures.tempDir("b1-backup-multi")
        val (_, idA) = Fixtures.identity(dir, alias = "alias-a", password = "key-pass-a-1")
        val (_, idB) = Fixtures.identity(dir, alias = "alias-b", password = "key-pass-b-1")
        KeystoreTools.ensureProviders()
        val storePassword = "store-password-1"
        val jks = java.security.KeyStore.getInstance(
            KeystoreTools.TYPE_JKS,
            JksKeyStoreSpi.PROVIDER_NAME,
        )
        jks.load(null, storePassword.toCharArray())
        jks.setKeyEntry("alias-a", idA.privateKey, "key-pass-a-1".toCharArray(), arrayOf(idA.certificate))
        jks.setKeyEntry("alias-b", idB.privateKey, "key-pass-b-1".toCharArray(), arrayOf(idB.certificate))
        val source = File(dir, "multi.jks")
        source.outputStream().use { jks.store(it, storePassword.toCharArray()) }

        val entry = BackupEntry(
            id = "multi1",
            displayName = "Multi alias",
            storeType = KeystoreTools.TYPE_JKS,
            keystoreBytes = source.readBytes(),
            storePassword = storePassword.toCharArray(),
            primaryAlias = "alias-a",
            aliases = listOf("alias-a", "alias-b"),
            keyPasswords = mapOf(
                "alias-a" to "key-pass-a-1".toCharArray(),
                "alias-b" to "key-pass-b-1".toCharArray(),
            ),
            fingerprintSha256 = CertUtils.sha256Fingerprint(idA.certificate),
            source = "imported",
        )
        val backup = File(Fixtures.tempDir("b1-backup-multi-out"), "multi.sgnbak")
        // verifyAfterWrite = true exercises the per-alias verification on the way in.
        BackupManager.write(backup, "correct horse battery".toCharArray(), listOf(entry))

        val summary = BackupManager.read(backup, "correct horse battery".toCharArray())
        val restored = summary.keys.single()
        assertEquals(listOf("alias-a", "alias-b"), restored.aliases)
        // Every alias opens with its own password, taken from the manifest.
        val temp = File(dir, "restored-multi.keystore")
        temp.writeBytes(restored.keystoreBytes)
        val ks = KeystoreTools.load(temp, restored.storeType, restored.storePassword)
        for (alias in restored.aliases) {
            val (key, chain) = KeystoreTools.privateKey(
                ks,
                alias,
                restored.keyPasswords[alias] ?: restored.storePassword,
                restored.storePassword,
            )
            val outcome = SigningEngine.signApk(
                Fixtures.apkFile(dir, "backup-$alias.apk"),
                File(dir, "backup-$alias-signed.apk"),
                SigningIdentity(alias, key, chain),
                SchemeOptions(),
                minSdk = 26,
            )
            assertTrue("$alias must sign after restore", outcome.report.verified)
        }
    }
}

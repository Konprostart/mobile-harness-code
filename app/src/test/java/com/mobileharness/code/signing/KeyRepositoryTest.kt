package com.mobileharness.code.signing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.File
import java.io.FileOutputStream
import java.security.KeyStore

class KeyRepositoryTest {

    private fun spec(alias: String = "release", password: String = "super-secret-1") =
        KeystoreTools.KeyGenSpec(
            alias = alias,
            password = password.toCharArray(),
            keyAlgorithm = "RSA",
            keySize = 2048,
            validityDays = 365,
            commonName = "Signiffia test",
            organization = "Signiffia",
            countryCode = "RS",
        )

    private fun repository(
        dir: File = Fixtures.tempDir("repo"),
        cipher: SecretCipher = Fixtures.FakeCipher(),
    ) = KeyRepository(dir, cipher) to dir

    @Test
    fun `generated key is stored encrypted and can sign`() {
        val (repo, dir) = repository()
        val record = repo.createGenerated(spec(), "Moj release ključ")

        assertEquals(1, repo.list().size)
        assertEquals("Moj release ključ", record.displayName)
        assertEquals("generated", record.source)
        assertTrue(record.encStorePassword.startsWith("fake-"))
        assertFalse("plain password must never be stored", record.encStorePassword.contains("super-secret"))

        val (store, keys) = repo.passwords(record)
        assertEquals("super-secret-1", String(store))
        assertEquals("super-secret-1", String(keys["release"]!!))

        val identity = repo.resolveIdentity(record)
        val outcome = SigningEngine.signApk(
            Fixtures.apkFile(dir), File(dir, "out.apk"), identity, SchemeOptions(), minSdk = 26
        )
        assertTrue(outcome.report.verified)
        assertEquals(record.fingerprintSha256, outcome.report.signers.first().sha256)
    }

    @Test
    fun `imported PKCS12 and JKS keystores are usable`() {
        val sourceDir = Fixtures.tempDir("import-src")
        val (pkcs12, pkcs12Identity) = Fixtures.identity(sourceDir, alias = "p12key")
        val (jks, jksIdentity) = Fixtures.identity(
            sourceDir, alias = "jkskey", password = "jks-password-1", storeType = KeystoreTools.TYPE_JKS
        )
        val (repo, _) = repository()

        val record1 = repo.importKeystore(
            KeyImportRequest(pkcs12, "Uvezeni p12", Fixtures.PASSWORD.toCharArray())
        )
        val record2 = repo.importKeystore(
            KeyImportRequest(jks, "Uvezeni jks", "jks-password-1".toCharArray())
        )

        assertEquals(2, repo.list().size)
        assertEquals(CertUtils.sha256Fingerprint(pkcs12Identity.certificate), record1.fingerprintSha256)
        assertEquals(CertUtils.sha256Fingerprint(jksIdentity.certificate), record2.fingerprintSha256)
        assertEquals(KeystoreTools.TYPE_JKS, record2.storeType)
        assertNotNull(repo.resolveIdentity(record2))
        assertTrue("the original imported file must not be moved or deleted", pkcs12.exists())
    }

    @Test
    fun `import with a wrong password stores nothing`() {
        val sourceDir = Fixtures.tempDir("import-wrong")
        val (file, _) = Fixtures.identity(sourceDir)
        val (repo, dir) = repository()

        try {
            repo.importKeystore(KeyImportRequest(file, "x", "wrong-password".toCharArray()))
            fail("Expected KeystoreException")
        } catch (e: KeystoreException) {
            assertTrue(e.message!!.isNotBlank())
        }
        assertTrue(repo.list().isEmpty())
        assertEquals(0, File(dir, "stores").listFiles()?.size ?: 0)
    }

    @Test
    fun `delete removes the file and the record`() {
        val (repo, _) = repository()
        val record = repo.createGenerated(spec(), "temp")
        val file = repo.keystoreFile(record)
        assertTrue(file.exists())

        assertTrue(repo.delete(record.id))
        assertFalse(file.exists())
        assertTrue(repo.list().isEmpty())
        assertFalse(repo.delete(record.id))
    }

    @Test
    fun `rename keeps the same key material`() {
        val (repo, _) = repository()
        val record = repo.createGenerated(spec(), "old name")
        val renamed = repo.rename(record.id, "new name")

        assertEquals("new name", renamed.displayName)
        assertEquals(record.fingerprintSha256, repo.get(record.id)!!.fingerprintSha256)
    }

    @Test
    fun `a lost device key locks passwords but never deletes the keystore`() {
        val dir = Fixtures.tempDir("repo-locked")
        val first = KeyRepository(dir, Fixtures.FakeCipher(keyId = "device-a"))
        val record = first.createGenerated(spec(), "locked key")

        // Simulate app restart on a device where the Android Keystore key is gone.
        val second = KeyRepository(dir, Fixtures.FakeCipher(keyId = "device-b"))
        assertNotNull(second.get(record.id))
        try {
            second.resolveIdentity(record)
            fail("Expected VaultLockedException")
        } catch (e: VaultLockedException) {
            assertTrue(e.message!!.contains("ne može se otključati"))
        }
        assertTrue("the keystore file must survive", second.keystoreFile(record).exists())

        // Re-entering the password recovers the key without regenerating anything.
        val fixed = second.setPasswords(
            record.id, "super-secret-1".toCharArray(), mapOf("release" to "super-secret-1".toCharArray())
        )
        assertNotNull(second.resolveIdentity(fixed))
        assertEquals(record.fingerprintSha256, fixed.fingerprintSha256)
    }

    @Test
    fun `backup and restore move keys to a fresh install`() {
        val originalDir = Fixtures.tempDir("repo-original")
        val original = KeyRepository(originalDir, Fixtures.FakeCipher(keyId = "device-a"))
        val record = original.createGenerated(spec(), "backup key")
        val backupFile = File(Fixtures.tempDir("repo-backup-out"), "keys.sgnbak")

        BackupManager.write(
            backupFile,
            "backup-passphrase".toCharArray(),
            original.backupEntries(listOf(record)),
        )

        // Fresh install: new storage directory and new device cipher key.
        val restoredDir = Fixtures.tempDir("repo-restored")
        val fresh = KeyRepository(restoredDir, Fixtures.FakeCipher(keyId = "device-b"))
        val summary = BackupManager.read(backupFile, "backup-passphrase".toCharArray())
        val restored = fresh.restore(summary.keys)

        assertEquals(1, restored.size)
        assertEquals(
            record.fingerprintSha256,
            fresh.resolveIdentity(restored.first()).let {
                CertUtils.sha256Fingerprint(it.certificate)
            }
        )
        val outcome = SigningEngine.signApk(
            Fixtures.apkFile(restoredDir, "after-restore.apk"),
            File(restoredDir, "signed.apk"),
            fresh.resolveIdentity(restored.first()),
            SchemeOptions(),
            minSdk = 26,
        )
        assertTrue(outcome.report.verified)
    }

    @Test
    fun `restoring the same backup twice does not overwrite the first copy`() {
        val dir = Fixtures.tempDir("repo-duplicate")
        val repo = KeyRepository(dir, Fixtures.FakeCipher())
        val record = repo.createGenerated(spec(), "dup")
        val entries = repo.backupEntries(listOf(record))

        repo.restore(entries).forEach { assertNotEquals(record.id, it.id) }
        assertEquals(2, repo.list().size)
        repo.list().forEach { assertNotNull(repo.resolveIdentity(it)) }
    }

    @Test
    fun `export writes a readable keystore file`() {
        val (repo, dir) = repository()
        val record = repo.createGenerated(spec(), "export me")
        val exported = File(dir, "exported.p12")

        exported.outputStream().use { repo.exportKeystore(record, it) }

        val ks = KeystoreTools.load(exported, KeystoreTools.TYPE_PKCS12, "super-secret-1".toCharArray())
        assertEquals("release", KeystoreTools.aliases(ks).first().alias)
    }

    @Test
    fun `repository index survives a reopen`() {
        val dir = Fixtures.tempDir("repo-reopen")
        val cipher = Fixtures.FakeCipher()
        val repo = KeyRepository(dir, cipher)
        val record = repo.createGenerated(spec(), "persisted")

        val reopened = KeyRepository(dir, cipher)
        val loaded = reopened.get(record.id)
        assertNotNull(loaded)
        assertEquals("persisted", loaded!!.displayName)
        assertNotNull(reopened.resolveIdentity(loaded))
        assertNull(reopened.get("does-not-exist"))
    }

    @Test
    fun `multi-alias keystore with a different password per alias is imported and usable`() {
        val dir = Fixtures.tempDir("repo-multi-alias")
        val (_, idA) = Fixtures.identity(dir, alias = "alias-a", password = "key-pass-a-1")
        val (_, idB) = Fixtures.identity(dir, alias = "alias-b", password = "key-pass-b-1")

        // Build a real JKS with two private-key entries protected by different key passwords.
        KeystoreTools.ensureProviders()
        val storePassword = "store-password-1"
        val jks = KeyStore.getInstance(KeystoreTools.TYPE_JKS, JksKeyStoreSpi.PROVIDER_NAME)
        jks.load(null, storePassword.toCharArray())
        jks.setKeyEntry("alias-a", idA.privateKey, "key-pass-a-1".toCharArray(), arrayOf(idA.certificate))
        jks.setKeyEntry("alias-b", idB.privateKey, "key-pass-b-1".toCharArray(), arrayOf(idB.certificate))
        val jksFile = File(dir, "multi.jks")
        FileOutputStream(jksFile).use { jks.store(it, storePassword.toCharArray()) }

        val (repo, _) = repository()
        val record = repo.importKeystore(
            KeyImportRequest(
                sourceFile = jksFile,
                displayName = "multi alias",
                storePassword = storePassword.toCharArray(),
                keyPasswords = mapOf(
                    "alias-a" to "key-pass-a-1".toCharArray(),
                    "alias-b" to "key-pass-b-1".toCharArray(),
                ),
            )
        )

        assertEquals(listOf("alias-a", "alias-b"), record.aliases)
        val identityA = repo.resolveIdentity(record, "alias-a")
        val identityB = repo.resolveIdentity(record, "alias-b")
        assertEquals(CertUtils.sha256Fingerprint(idA.certificate), CertUtils.sha256Fingerprint(identityA.certificate))
        assertEquals(CertUtils.sha256Fingerprint(idB.certificate), CertUtils.sha256Fingerprint(identityB.certificate))

        // Both aliases must be able to actually sign.
        for ((alias, identity) in listOf("alias-a" to identityA, "alias-b" to identityB)) {
            val outcome = SigningEngine.signApk(
                Fixtures.apkFile(dir, "$alias.apk"),
                File(dir, "$alias-signed.apk"),
                SigningIdentity(alias, identity.privateKey, identity.certificates),
                SchemeOptions(),
                minSdk = 26,
            )
            assertTrue("$alias must sign", outcome.report.verified)
        }
    }

    // ---------------------------------------------------------------- B1 / B11 / B3

    /** Builds a real JKS with two private-key entries protected by different key passwords. */
    private fun multiAliasKeystore(dir: File): Triple<File, SigningIdentity, SigningIdentity> {
        val (_, idA) = Fixtures.identity(dir, alias = "alias-a", password = "key-pass-a-1")
        val (_, idB) = Fixtures.identity(dir, alias = "alias-b", password = "key-pass-b-1")
        KeystoreTools.ensureProviders()
        val storePassword = "store-password-1"
        val jks = KeyStore.getInstance(KeystoreTools.TYPE_JKS, JksKeyStoreSpi.PROVIDER_NAME)
        jks.load(null, storePassword.toCharArray())
        jks.setKeyEntry("alias-a", idA.privateKey, "key-pass-a-1".toCharArray(), arrayOf(idA.certificate))
        jks.setKeyEntry("alias-b", idB.privateKey, "key-pass-b-1".toCharArray(), arrayOf(idB.certificate))
        val jksFile = File(dir, "multi-${System.nanoTime()}.jks")
        FileOutputStream(jksFile).use { jks.store(it, storePassword.toCharArray()) }
        return Triple(jksFile, idA, idB)
    }

    private fun importMultiAlias(repo: KeyRepository, dir: File): KeyRecord {
        val (file, _, _) = multiAliasKeystore(dir)
        return repo.importKeystore(
            KeyImportRequest(
                sourceFile = file,
                displayName = "multi alias",
                storePassword = "store-password-1".toCharArray(),
                keyPasswords = mapOf(
                    "alias-a" to "key-pass-a-1".toCharArray(),
                    "alias-b" to "key-pass-b-1".toCharArray(),
                ),
            )
        )
    }

    @Test
    fun `B1 multi-alias keystore survives backup and restore with per-alias key passwords`() {
        val work = Fixtures.tempDir("b1-multi")
        val original = KeyRepository(File(work, "vault-a"), Fixtures.FakeCipher(keyId = "device-a"))
        val record = importMultiAlias(original, work)
        assertEquals(listOf("alias-a", "alias-b"), record.aliases)

        // The backup must accept the keystore (verification uses the per-alias passwords) ...
        val backupFile = File(work, "multi.sgnbak")
        BackupManager.write(
            backupFile,
            "backup-passphrase-1".toCharArray(),
            original.backupEntries(listOf(record)),
        )
        assertTrue(backupFile.exists())

        // ... and restoring onto a fresh install must reproduce a fully usable keystore.
        val fresh = KeyRepository(File(work, "vault-b"), Fixtures.FakeCipher(keyId = "device-b"))
        val summary = BackupManager.read(backupFile, "backup-passphrase-1".toCharArray())
        val restored = fresh.restore(summary.keys).single()

        assertEquals(record.fingerprintSha256, restored.fingerprintSha256)
        assertEquals(listOf("alias-a", "alias-b"), restored.aliases)
        for (alias in listOf("alias-a", "alias-b")) {
            val identity = fresh.resolveIdentity(restored, alias)
            val outcome = SigningEngine.signApk(
                Fixtures.apkFile(work, "restored-$alias.apk"),
                File(work, "restored-$alias-signed.apk"),
                SigningIdentity(alias, identity.privateKey, identity.certificates),
                SchemeOptions(),
                minSdk = 26,
            )
            assertTrue("$alias must still sign after a backup/restore", outcome.report.verified)
        }
    }

    @Test
    fun `B1 the repository index never stores a password in clear text`() {
        val work = Fixtures.tempDir("b1-index")
        val repo = KeyRepository(File(work, "vault"), Fixtures.FakeCipher())
        importMultiAlias(repo, work)
        repo.createGenerated(spec(password = "another-secret-9"), "generated")

        val indexText = File(File(work, "vault"), "index.properties").readText(Charsets.ISO_8859_1)
        for (secret in listOf("store-password-1", "key-pass-a-1", "key-pass-b-1", "another-secret-9")) {
            assertFalse("index.properties must not contain \"$secret\"", indexText.contains(secret))
        }
    }

    @Test
    fun `B11 a failed restore leaves no orphan keystore files behind`() {
        val work = Fixtures.tempDir("b11-rollback")
        val source = KeyRepository(File(work, "vault-a"), Fixtures.FakeCipher())
        val good = source.createGenerated(spec(alias = "first", password = "first-pass-1"), "first")
        val second = source.createGenerated(spec(alias = "second", password = "second-pass-1"), "second")
        val entries = source.backupEntries(listOf(good, second))

        val fresh = KeyRepository(File(work, "vault-b"), Fixtures.FakeCipher())
        // Corrupt only the *second* entry: the first one is already written when it fails.
        val broken = listOf(entries[0], entries[1].copy(fingerprintSha256 = "AA:BB:CC"))
        try {
            fresh.restore(broken)
            fail("Expected the restore to fail")
        } catch (_: KeystoreException) {
            // expected
        }
        assertTrue("no record may be registered", fresh.list().isEmpty())
        val stores = File(File(work, "vault-b"), "stores")
        assertEquals(
            "a failed restore must not leave orphan keystores behind",
            0,
            stores.listFiles()?.size ?: 0,
        )
    }

    @Test
    fun `B3 unlocking with wrong passwords changes nothing`() {
        val work = Fixtures.tempDir("b3-unlock-wrong")
        val repo = KeyRepository(work, Fixtures.FakeCipher())
        val record = repo.createGenerated(spec(), "keep me")
        val before = File(work, "index.properties").readText()

        try {
            repo.setPasswords(record.id, "not-the-password".toCharArray(), emptyMap())
            fail("Expected a wrong password to be rejected")
        } catch (e: KeystoreException) {
            assertEquals(KeystoreExceptionCodes.WRONG_STORE_PASSWORD, e.code)
        }
        assertEquals("a rejected unlock must not rewrite the index", before, File(work, "index.properties").readText())
        assertNotNull(repo.resolveIdentity(record))
    }

    @Test
    fun `B3 re-import repairs a damaged keystore without creating a duplicate record`() {
        val work = Fixtures.tempDir("b3-reimport")
        val sourceDir = File(work, "source").apply { mkdirs() }
        val (original, _) = Fixtures.identity(sourceDir, alias = "repair", password = "repair-pass-1")
        val repo = KeyRepository(File(work, "vault"), Fixtures.FakeCipher())
        val record = repo.importKeystore(
            KeyImportRequest(original, "repair me", "repair-pass-1".toCharArray())
        )

        // Simulate a lost/corrupt stored copy.
        val stored = repo.keystoreFile(record)
        stored.writeBytes(ByteArray(32) { 0x00 })

        val repaired = repo.reimportKeystore(
            record.id,
            KeyImportRequest(original, "", "repair-pass-1".toCharArray()),
        )

        assertEquals(record.id, repaired.id)
        assertEquals(record.fingerprintSha256, repaired.fingerprintSha256)
        assertEquals("the record must not be duplicated", 1, repo.list().size)
        assertEquals("no staging leftovers", 1, File(work, "vault/stores").listFiles()?.size)
        assertNotNull(repo.resolveIdentity(repaired))
    }

    @Test
    fun `B3 re-import refuses a different key`() {
        val work = Fixtures.tempDir("b3-reimport-mismatch")
        val sourceDir = File(work, "source").apply { mkdirs() }
        val (first, _) = Fixtures.identity(sourceDir, alias = "key-one", password = "first-pass-1")
        val (other, _) = Fixtures.identity(sourceDir, alias = "key-two", password = "other-pass-1")
        val repo = KeyRepository(File(work, "vault"), Fixtures.FakeCipher())
        val record = repo.importKeystore(KeyImportRequest(first, "one", "first-pass-1".toCharArray()))

        try {
            repo.reimportKeystore(
                record.id,
                KeyImportRequest(other, "", "other-pass-1".toCharArray()),
            )
            fail("Expected the mismatched key to be rejected")
        } catch (e: KeystoreException) {
            assertEquals(KeystoreExceptionCodes.REIMPORT_MISMATCH, e.code)
        }
        assertEquals(1, repo.list().size)
        assertNotNull("the original key must remain usable", repo.resolveIdentity(record))
    }

    @Test
    fun `B6 a missing device key stops key creation instead of storing a secret`() {
        val work = Fixtures.tempDir("b6-locked-create")
        val repo = KeyRepository(work, Fixtures.FakeCipher().apply { available = false })

        try {
            repo.createGenerated(spec(), "no vault")
            fail("Expected VaultLockedException")
        } catch (_: VaultLockedException) {
            // expected: the password can never be stored in clear text
        }
        assertTrue(repo.list().isEmpty())
        assertEquals(
            "no keystore file may survive when its password cannot be encrypted",
            0,
            File(work, "stores").listFiles()?.size ?: 0,
        )
    }
}

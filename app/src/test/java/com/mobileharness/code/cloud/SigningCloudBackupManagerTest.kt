package com.mobileharness.code.cloud

import com.mobileharness.code.signing.BackupException
import com.mobileharness.code.signing.BackupExceptionCodes
import com.mobileharness.code.signing.Fixtures
import com.mobileharness.code.signing.KeyRecord
import com.mobileharness.code.signing.JksKeyStoreSpi
import com.mobileharness.code.signing.KeyImportRequest
import com.mobileharness.code.signing.KeyRepository
import com.mobileharness.code.signing.KeystoreTools
import com.mobileharness.code.signing.SecretCipher
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class SigningCloudBackupManagerTest {

    private val passphrase = "cloud-passphrase-123".toCharArray()

    private fun addKey(repo: KeyRepository): KeyRecord = repo.createGenerated(
        KeystoreTools.KeyGenSpec(
            alias = "testkey",
            password = "test-password-123".toCharArray(),
            keyAlgorithm = "RSA",
            keySize = 2048,
            validityDays = 365,
            commonName = "Cloud Test",
            organization = "Test",
            countryCode = "RS",
        ),
        displayName = "Cloud Test Key",
    )

    private fun repo(dir: File, cipher: SecretCipher): KeyRepository = KeyRepository(dir, cipher)

    @Test
    fun backupAndRestorePreserveFingerprintAcrossDevices() {
        val storage = LocalDirectoryStorageProvider(Fixtures.tempDir("scb-storage")).apply { connect() }

        val repo1 = repo(Fixtures.tempDir("scb-a"), Fixtures.FakeCipher("k1"))
        val key1 = addKey(repo1)
        val manager1 = SigningCloudBackupManager(repo1)
        val outcome = manager1.backup(storage, passphrase, 5, Fixtures.tempDir("scb-tmp-a"))
        assertEquals(1, outcome.keyCount)
        assertEquals(listOf(key1.fingerprintSha256), outcome.fingerprints)

        // "New device": a different device-bound cipher key, empty vault.
        val repo2 = repo(Fixtures.tempDir("scb-b"), Fixtures.FakeCipher("k2"))
        val manager2 = SigningCloudBackupManager(repo2)
        val restored = manager2.restore(storage, passphrase, Fixtures.tempDir("scb-tmp-b"))

        assertEquals(1, restored.restored)
        assertEquals(outcome.fingerprints, restored.fingerprints)
        assertEquals(key1.fingerprintSha256, repo2.list().single().fingerprintSha256)
    }

    @Test
    fun keepsOnlyLatestVersions() {
        val repo = repo(Fixtures.tempDir("scb-vault"), Fixtures.FakeCipher("k1"))
        addKey(repo)
        val storage = LocalDirectoryStorageProvider(Fixtures.tempDir("scb-ver-storage")).apply { connect() }
        var now = 1_000L
        val manager = SigningCloudBackupManager(repo) { now }
        repeat(7) {
            manager.backup(storage, passphrase, 3, Fixtures.tempDir("scb-ver-tmp"))
            now += 1_000L
        }
        assertEquals(3, manager.listBackups(storage).size)
        // Newest first: the last backup ran with timestamp 7000.
        val newest = manager.listBackups(storage).first()
        assertEquals("signing/backup-7000.sgnbak", newest.name)
    }

    @Test
    fun propagatesProviderUploadErrors() {
        val repo = repo(Fixtures.tempDir("scb-err"), Fixtures.FakeCipher("k1"))
        addKey(repo)
        val failing = object : CloudStorageProvider {
            override val id: String = "failing"
            override val displayName: String = "Failing"
            override val isConnected: Boolean = true
            override fun connect() {}
            override fun disconnect() {}
            override fun list(prefix: String): List<CloudObject> = emptyList()
            override fun upload(name: String, bytes: ByteArray) { throw CloudNetworkException("sync failed") }
            override fun download(name: String): ByteArray = byteArrayOf()
            override fun delete(name: String) {}
            override fun exists(name: String): Boolean = false
        }
        val manager = SigningCloudBackupManager(repo)
        try {
            manager.backup(failing, passphrase, 5, Fixtures.tempDir("scb-err-tmp"))
            fail("expected CloudNetworkException")
        } catch (_: CloudNetworkException) {
            // expected
        }
    }

    @Test
    fun restoreWithWrongPassphraseFails() {
        val storage = LocalDirectoryStorageProvider(Fixtures.tempDir("scb-wp-storage")).apply { connect() }
        val repo1 = repo(Fixtures.tempDir("scb-wp-a"), Fixtures.FakeCipher("k1"))
        addKey(repo1)
        SigningCloudBackupManager(repo1).backup(storage, passphrase, 5, Fixtures.tempDir("scb-wp-tmp"))

        val repo2 = repo(Fixtures.tempDir("scb-wp-b"), Fixtures.FakeCipher("k2"))
        try {
            SigningCloudBackupManager(repo2).restore(storage, "wrong-passphrase".toCharArray(), Fixtures.tempDir("scb-wp-tmp2"))
            fail("expected BackupException")
        } catch (_: BackupException) {
            // expected
        }
        assertEquals(0, repo2.list().size)
    }

    @Test
    fun backupWithNoKeysFails() {
        val repo = repo(Fixtures.tempDir("scb-empty"), Fixtures.FakeCipher("k1"))
        val storage = LocalDirectoryStorageProvider(Fixtures.tempDir("scb-empty-storage")).apply { connect() }
        try {
            SigningCloudBackupManager(repo).backup(storage, passphrase, 5, Fixtures.tempDir("scb-empty-tmp"))
            fail("expected BackupException")
        } catch (e: BackupException) {
            // The UI relies on this stable code to explain "create a key first" in the user's language.
            assertEquals(BackupExceptionCodes.NO_KEYS, e.code)
        }
    }

    @Test
    fun restoreWithNoBackupsFails() {
        val repo = repo(Fixtures.tempDir("scb-nb"), Fixtures.FakeCipher("k1"))
        val storage = LocalDirectoryStorageProvider(Fixtures.tempDir("scb-nb-storage")).apply { connect() }
        try {
            SigningCloudBackupManager(repo).restore(storage, passphrase, Fixtures.tempDir("scb-nb-tmp"))
            fail("expected BackupException")
        } catch (e: BackupException) {
            assertEquals(BackupExceptionCodes.NO_BACKUPS, e.code)
        }
    }

    @Test
    fun backupRequiresConnectedProvider() {
        val repo = repo(Fixtures.tempDir("scb-nc"), Fixtures.FakeCipher("k1"))
        addKey(repo)
        val notConnected = LocalDirectoryStorageProvider(Fixtures.tempDir("scb-nc-storage"))
        try {
            SigningCloudBackupManager(repo).backup(notConnected, passphrase, 5, Fixtures.tempDir("scb-nc-tmp"))
            fail("expected CloudNotConnectedException")
        } catch (_: CloudNotConnectedException) {
            // expected
        }
    }

    // ---------------------------------------------------------------- B14 / B1

    @Test
    fun `B14 a failed prune does not turn a successful upload into a failure`() {
        val repo = repo(Fixtures.tempDir("b14"), Fixtures.FakeCipher("k1"))
        addKey(repo)
        val uploaded = mutableListOf<String>()
        val storage = object : CloudStorageProvider {
            override val id: String = "prune-fails"
            override val displayName: String = "Prune fails"
            override val isConnected: Boolean = true
            override fun connect() {}
            override fun disconnect() {}
            override fun list(prefix: String): List<CloudObject> =
                uploaded.map { CloudObject(it, 0L, 0L) }
            override fun upload(name: String, bytes: ByteArray) { uploaded += name }
            override fun download(name: String): ByteArray = byteArrayOf()
            override fun delete(name: String) { throw CloudNetworkException("delete quota exceeded") }
            override fun exists(name: String): Boolean = uploaded.contains(name)
        }
        // Three previous backups exist, so pruning definitely has something to remove.
        uploaded += listOf(
            "signing/backup-1.sgnbak",
            "signing/backup-2.sgnbak",
            "signing/backup-3.sgnbak",
        )

        val outcome = SigningCloudBackupManager(repo).backup(storage, passphrase, 1, Fixtures.tempDir("b14-tmp"))

        assertEquals("the new backup must be reported as uploaded", 1, outcome.keyCount)
        assertTrue("upload must really have happened", uploaded.size == 4)
        assertNotNull("the prune failure must be surfaced, not swallowed", outcome.pruneError)
        assertEquals(0, outcome.pruned)
    }

    @Test
    fun `B1 multi-alias keystore is backed up and restored through the cloud manager`() {
        val repo1 = repo(Fixtures.tempDir("b1-cloud-a"), Fixtures.FakeCipher("k1"))
        val record = multiAliasRecord(repo1)
        val storage = LocalDirectoryStorageProvider(Fixtures.tempDir("b1-cloud-storage")).apply { connect() }

        val outcome = SigningCloudBackupManager(repo1).backup(storage, passphrase, 5, Fixtures.tempDir("b1-cloud-tmp"))
        assertEquals(1, outcome.keyCount)

        val repo2 = repo(Fixtures.tempDir("b1-cloud-b"), Fixtures.FakeCipher("k2"))
        val restored = SigningCloudBackupManager(repo2).restore(storage, passphrase, Fixtures.tempDir("b1-cloud-tmp2"))

        assertEquals(1, restored.restored)
        val restoredRecord = repo2.list().single()
        assertEquals(record.fingerprintSha256, restoredRecord.fingerprintSha256)
        assertEquals(listOf("alias-a", "alias-b"), restoredRecord.aliases)
        // Both aliases must be usable after the round trip.
        listOf("alias-a", "alias-b").forEach { alias ->
            assertNotNull(repo2.resolveIdentity(restoredRecord, alias))
        }
    }

    private fun multiAliasRecord(target: KeyRepository): KeyRecord {
        val dir = Fixtures.tempDir("b1-cloud-src")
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
        val file = java.io.File(dir, "multi.jks")
        file.outputStream().use { jks.store(it, storePassword.toCharArray()) }
        return target.importKeystore(
            KeyImportRequest(
                sourceFile = file,
                displayName = "multi alias",
                storePassword = storePassword.toCharArray(),
                keyPasswords = mapOf(
                    "alias-a" to "key-pass-a-1".toCharArray(),
                    "alias-b" to "key-pass-b-1".toCharArray(),
                ),
            ),
        )
    }
}

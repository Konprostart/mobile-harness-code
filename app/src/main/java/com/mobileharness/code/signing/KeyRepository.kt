package com.mobileharness.code.signing

import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.nio.charset.StandardCharsets
import java.util.Base64
import java.util.Properties
import java.util.UUID

/** A keystore managed by Mobile Harness (one file, one or more key aliases). */
data class KeyRecord(
    val id: String,
    val displayName: String,
    val fileName: String,
    val storeType: String,
    val aliases: List<String>,
    val primaryAlias: String,
    val fingerprintSha256: String,
    val source: String,
    val createdAt: Long,
    val encStorePassword: String,
    val encKeyPasswords: Map<String, String>,
) {
    val aliasCount: Int get() = aliases.size
    val isMultiAlias: Boolean get() = aliases.size > 1
}

data class KeyImportRequest(
    val sourceFile: File,
    val displayName: String,
    val storePassword: CharArray,
    val keyPasswords: Map<String, CharArray> = emptyMap(),
)

/** A keystore file that was already copied into the repository. */
data class StoredKeystore(
    val record: KeyRecord,
    val file: File,
)

/**
 * Stores keystores in app private storage and keeps their passwords encrypted with
 * [SecretCipher]. No password is ever written in clear text, logged or sent anywhere.
 *
 * The class has no Android dependency so its behaviour can be unit tested on the JVM.
 */
class KeyRepository(
    private val baseDir: File,
    private val cipher: SecretCipher,
    private val clock: () -> Long = { System.currentTimeMillis() },
) {

    private val storesDir = File(baseDir, "stores")
    private val indexFile = File(baseDir, "index.properties")

    init {
        storesDir.mkdirs()
    }

    fun list(): List<KeyRecord> =
        loadIndex().sortedByDescending { it.createdAt }

    fun get(id: String): KeyRecord? = loadIndex().firstOrNull { it.id == id }

    fun keystoreFile(record: KeyRecord): File = File(storesDir, record.fileName)

    /**
     * Nothing may be stored while the device cipher is unavailable: the password could not be
     * encrypted, so the keystore file would be unusable forever. Failing here means no half-created
     * entry and no plaintext password anywhere.
     */
    private fun requireAvailableCipher() {
        if (!cipher.isAvailable) {
            throw VaultLockedException(
                "Skladište lozinki (Android Keystore) nije dostupno na ovom uređaju."
            )
        }
    }

    // ------------------------------------------------------------------ create

    /** Generates a new key and registers it. Never overwrites an existing keystore. */
    fun createGenerated(
        spec: KeystoreTools.KeyGenSpec,
        displayName: String = "",
    ): KeyRecord {
        requireAvailableCipher()
        val id = newId()
        val fileName = "$id.${extensionFor(spec.storeType)}"
        val file = File(storesDir, fileName)
        if (file.exists()) {
            throw KeystoreException(
                "Keystore sa ovim ID-om već postoji.",
                code = KeystoreExceptionCodes.STORE_WRITE_FAILED,
            )
        }
        try {
            val keyStore = KeystoreTools.generate(file, spec)
            val cert = keyStore.getCertificate(spec.alias) as? java.security.cert.X509Certificate
                ?: throw KeystoreException(
                    "Generisani ključ nema sertifikat.",
                    code = KeystoreExceptionCodes.NO_PRIVATE_KEY,
                )
            val record = KeyRecord(
                id = id,
                displayName = displayName.ifBlank { "Ključ ${spec.alias}" },
                fileName = fileName,
                storeType = spec.storeType,
                aliases = listOf(spec.alias),
                primaryAlias = spec.alias,
                fingerprintSha256 = CertUtils.sha256Fingerprint(cert),
                source = "generated",
                createdAt = clock(),
                encStorePassword = cipher.encrypt(String(spec.password)),
                encKeyPasswords = mapOf(spec.alias to cipher.encrypt(String(spec.password))),
            )
            save(listOf(record) + loadIndex())
            return record
        } catch (t: Throwable) {
            file.delete()
            throw t
        }
    }

    // ------------------------------------------------------------------ import

    /**
     * Copies and validates an existing JKS/PKCS12 file.
     *
     * The original file is only ever read; the repository keeps its own copy.
     */
    fun importKeystore(request: KeyImportRequest): KeyRecord {
        requireAvailableCipher()
        if (!request.sourceFile.exists()) {
            throw KeystoreException(
                "Izabrani keystore fajl ne postoji.",
                code = KeystoreExceptionCodes.MISSING_FILE,
            )
        }
        val type = KeystoreTools.detectType(request.sourceFile)
        val keyStore = KeystoreTools.load(request.sourceFile, type, request.storePassword)
        val keyAliases = KeystoreTools.aliases(keyStore).filter { it.hasPrivateKey }
        if (keyAliases.isEmpty()) {
            throw KeystoreException(
                "Keystore ne sadrži privatni ključ (samo sertifikati).",
                code = KeystoreExceptionCodes.NO_PRIVATE_KEY,
            )
        }
        // Prove every private key can be used before storing anything.
        val resolved = LinkedHashMap<String, CharArray>()
        for (info in keyAliases) {
            val password = request.keyPasswords[info.alias] ?: request.storePassword
            resolved[info.alias] =
                KeystoreTools.workingKeyPassword(keyStore, info.alias, password, request.storePassword)
        }
        val primary = keyAliases.first()
        val id = newId()
        val fileName = "$id.${extensionFor(type)}"
        val target = File(storesDir, fileName)
        try {
            request.sourceFile.inputStream().use { input ->
                FileOutputStream(target).use { output -> input.copyTo(output) }
            }
            KeystoreTools.load(target, type, request.storePassword)
            val cert = primary.certificate
                ?: throw KeystoreException(
                    "Ključ \"${primary.alias}\" nema sertifikat.",
                    code = KeystoreExceptionCodes.NO_PRIVATE_KEY,
                )
            val record = KeyRecord(
                id = id,
                displayName = request.displayName.ifBlank { request.sourceFile.name },
                fileName = fileName,
                storeType = type,
                aliases = keyAliases.map { it.alias },
                primaryAlias = primary.alias,
                fingerprintSha256 = CertUtils.sha256Fingerprint(cert),
                source = "imported",
                createdAt = clock(),
                encStorePassword = cipher.encrypt(String(request.storePassword)),
                encKeyPasswords = resolved.mapValues { cipher.encrypt(String(it.value)) },
            )
            save(listOf(record) + loadIndex())
            return record
        } catch (t: Throwable) {
            target.delete()
            throw t
        }
    }

    // ------------------------------------------------------------------ delete

    /**
     * Removes a keystore from the app. The UI must confirm with the user first; the
     * signing key itself is never regenerated or silently replaced.
     */
    fun delete(id: String): Boolean {
        val record = get(id) ?: return false
        val file = keystoreFile(record)
        val backup = File(file.parentFile, file.name + ".deleting")
        if (file.exists()) {
            file.copyTo(backup, overwrite = true)
            if (!file.delete()) {
                throw KeystoreException(
                    "Fajl ključa nije moguće obrisati.",
                    code = KeystoreExceptionCodes.DELETE_FAILED,
                )
            }
        }
        return try {
            save(loadIndex().filterNot { it.id == id })
            backup.delete()
            true
        } catch (t: Throwable) {
            if (backup.exists()) backup.copyTo(file, overwrite = true)
            throw t
        }
    }

    fun rename(id: String, newName: String): KeyRecord {
        val record = get(id) ?: throw KeystoreException(
            "Ključ nije pronađen.",
            code = KeystoreExceptionCodes.KEY_NOT_FOUND,
        )
        val updated = record.copy(displayName = newName.trim().ifBlank { record.displayName })
        save(listOf(updated) + loadIndex().filterNot { it.id == id })
        return updated
    }

    // ------------------------------------------------------------- passwords

    fun passwords(record: KeyRecord): Pair<CharArray, Map<String, CharArray>> {
        if (!cipher.isAvailable) {
            throw VaultLockedException(
                "Skladište lozinki (Android Keystore) nije dostupno na ovom uređaju."
            )
        }
        val store = cipher.decrypt(record.encStorePassword)
            ?: throw VaultLockedException(
                "Lozinka za \"${record.displayName}\" ne može se otključati na ovom uređaju. " +
                    "Unesite je ponovo da biste nastavili."
            )
        val keyPasswords = record.aliases.associateWith { alias ->
            cipher.decrypt(record.encKeyPasswords[alias] ?: record.encStorePassword)
                ?: throw VaultLockedException(
                    "Lozinka ključa \"$alias\" ne može se otključati. Unesite je ponovo."
                )
        }
        return store.toCharArray() to keyPasswords.mapValues { it.value.toCharArray() }
    }

    /** Re-encrypts passwords after the user re-entered them (lost device key, restore). */
    fun setPasswords(
        id: String,
        storePassword: CharArray,
        keyPasswords: Map<String, CharArray>,
    ): KeyRecord {
        val record = get(id) ?: throw KeystoreException(
            "Ključ nije pronađen.",
            code = KeystoreExceptionCodes.KEY_NOT_FOUND,
        )
        if (!cipher.isAvailable) {
            throw VaultLockedException(
                "Skladište lozinki (Android Keystore) nije dostupno na ovom uređaju."
            )
        }
        val file = keystoreFile(record)
        if (!file.exists()) {
            throw KeystoreException(
                "Keystore fajl nedostaje sa uređaja.",
                code = KeystoreExceptionCodes.MISSING_FILE,
            )
        }
        val keyStore = KeystoreTools.load(file, record.storeType, storePassword)
        // Prove every alias opens before anything is written back, and store the password that
        // actually works (an entry may use the store password even though another was typed).
        val verified = record.aliases.associateWith { alias ->
            KeystoreTools.workingKeyPassword(
                keyStore,
                alias,
                keyPasswords[alias] ?: storePassword,
                storePassword,
            )
        }
        val updated = record.copy(
            encStorePassword = cipher.encrypt(String(storePassword)),
            encKeyPasswords = verified.mapValues { cipher.encrypt(String(it.value)) },
        )
        save(listOf(updated) + loadIndex().filterNot { it.id == id })
        return updated
    }

    /**
     * Replaces the keystore file of an existing record with a fresh copy of the *same* key.
     *
     * Used when the stored keystore file was lost or damaged but the user still has a copy of it
     * elsewhere. The record keeps its id and its project bindings, so no duplicate entry and no
     * orphan file can appear. The imported key must be the same one (certificate fingerprint
     * compared) — a different key has to be imported as a new entry instead.
     */
    fun reimportKeystore(id: String, request: KeyImportRequest): KeyRecord {
        requireAvailableCipher()
        val record = get(id) ?: throw KeystoreException(
            "Ključ nije pronađen.",
            code = KeystoreExceptionCodes.KEY_NOT_FOUND,
        )
        if (!request.sourceFile.exists()) {
            throw KeystoreException(
                "Izabrani keystore fajl ne postoji.",
                code = KeystoreExceptionCodes.MISSING_FILE,
            )
        }
        val type = KeystoreTools.detectType(request.sourceFile)
        val keyStore = KeystoreTools.load(request.sourceFile, type, request.storePassword)
        val keyAliases = KeystoreTools.aliases(keyStore).filter { it.hasPrivateKey }
        if (keyAliases.isEmpty()) {
            throw KeystoreException(
                "Keystore ne sadrži privatni ključ (samo sertifikati).",
                code = KeystoreExceptionCodes.NO_PRIVATE_KEY,
            )
        }
        val primary = keyAliases.firstOrNull { it.alias == record.primaryAlias } ?: keyAliases.first()
        val fingerprint = primary.certificate?.let { CertUtils.sha256Fingerprint(it) }
            ?: throw KeystoreException(
                "Ključ \"${primary.alias}\" nema sertifikat.",
                code = KeystoreExceptionCodes.NO_PRIVATE_KEY,
            )
        if (!fingerprint.equals(record.fingerprintSha256, ignoreCase = true)) {
            throw KeystoreException(
                "Izabrani keystore ne sadrži isti ključ kao \"${record.displayName}\" " +
                    "(otisak sertifikata se ne poklapa). Uvezite ga kao novi ključ.",
                code = KeystoreExceptionCodes.REIMPORT_MISMATCH,
            )
        }
        val resolved = LinkedHashMap<String, CharArray>()
        for (info in keyAliases) {
            val candidate = request.keyPasswords[info.alias] ?: request.storePassword
            resolved[info.alias] =
                KeystoreTools.workingKeyPassword(keyStore, info.alias, candidate, request.storePassword)
        }
        val target = keystoreFile(record)
        val staging = File(storesDir, target.name + ".repair")
        val previous = File(storesDir, target.name + ".repair-old")
        try {
            request.sourceFile.inputStream().use { input ->
                FileOutputStream(staging).use { output -> input.copyTo(output) }
            }
            KeystoreTools.load(staging, type, request.storePassword)
            if (target.exists()) {
                target.copyTo(previous, overwrite = true)
                if (!target.delete()) {
                    throw KeystoreException(
                        "Fajl ključa nije moguće zameniti.",
                        code = KeystoreExceptionCodes.STORE_WRITE_FAILED,
                    )
                }
            }
            if (!staging.renameTo(target)) {
                staging.copyTo(target, overwrite = true)
            }
            val updated = record.copy(
                storeType = type,
                aliases = keyAliases.map { it.alias },
                primaryAlias = primary.alias,
                fingerprintSha256 = fingerprint,
                encStorePassword = cipher.encrypt(String(request.storePassword)),
                encKeyPasswords = resolved.mapValues { cipher.encrypt(String(it.value)) },
            )
            save(listOf(updated) + loadIndex().filterNot { it.id == id })
            previous.delete()
            return updated
        } catch (t: Throwable) {
            if (previous.exists()) previous.copyTo(target, overwrite = true)
            throw t
        } finally {
            staging.delete()
            previous.delete()
        }
    }

    fun resolveIdentity(record: KeyRecord, alias: String = record.primaryAlias): SigningIdentity {
        val (storePassword, keyPasswords) = passwords(record)
        val file = keystoreFile(record)
        if (!file.exists()) throw KeystoreException("Keystore fajl nedostaje sa uređaja.")
        val keyStore = KeystoreTools.load(file, record.storeType, storePassword)
        val keyPassword = keyPasswords[alias] ?: storePassword
        val (key, chain) = KeystoreTools.privateKey(keyStore, alias, keyPassword)
        return SigningIdentity(alias = alias, privateKey = key, certificates = chain)
    }

    // ------------------------------------------------------------------ export

    /** Streams the raw keystore file out; the caller decides where it goes. */
    fun exportKeystore(record: KeyRecord, output: java.io.OutputStream) {
        val file = keystoreFile(record)
        if (!file.exists()) {
            throw KeystoreException(
                "Keystore fajl nedostaje sa uređaja.",
                code = KeystoreExceptionCodes.MISSING_FILE,
            )
        }
        FileInputStream(file).use { it.copyTo(output) }
        output.flush()
    }

    fun keystoreBytes(record: KeyRecord): ByteArray {
        val file = keystoreFile(record)
        if (!file.exists()) {
            throw KeystoreException(
                "Keystore fajl nedostaje sa uređaja.",
                code = KeystoreExceptionCodes.MISSING_FILE,
            )
        }
        val out = ByteArrayOutputStream()
        FileInputStream(file).use { it.copyTo(out) }
        return out.toByteArray()
    }

    /** Builds the plaintext entries that [BackupManager] encrypts. */
    fun backupEntries(records: List<KeyRecord> = list()): List<BackupEntry> =
        records.map { record ->
            val (store, keys) = passwords(record)
            BackupEntry(
                id = record.id,
                displayName = record.displayName,
                storeType = record.storeType,
                keystoreBytes = keystoreBytes(record),
                storePassword = store,
                primaryAlias = record.primaryAlias,
                aliases = record.aliases,
                keyPasswords = keys,
                fingerprintSha256 = record.fingerprintSha256,
                source = record.source,
            )
        }

    /**
     * Restores previously backed up keystores.
     *
     * Every keystore is validated against its recorded fingerprint — and every alias against its
     * own password — before it is registered. Restoring is all-or-nothing: if any entry fails, the
     * files already written by this call are removed again so a failed restore can never leave
     * orphan keystores behind or a half-updated index.
     */
    fun restore(entries: List<BackupEntry>): List<KeyRecord> {
        requireAvailableCipher()
        if (entries.isEmpty()) return emptyList()
        val restored = mutableListOf<KeyRecord>()
        val written = mutableListOf<File>()
        try {
            for (entry in entries) {
                val id = if (get(entry.id) != null) newId() else entry.id
                val fileName = "$id.${extensionFor(entry.storeType)}"
                val target = File(storesDir, fileName)
                if (target.exists()) {
                    // Never overwrite an existing keystore: pick a fresh id instead.
                    throw KeystoreException(
                        "Keystore sa ovim ID-om već postoji.",
                        code = KeystoreExceptionCodes.STORE_WRITE_FAILED,
                    )
                }
                target.writeBytes(entry.keystoreBytes)
                written += target
                KeystoreTools.verifyKeystore(
                    target,
                    entry.storePassword,
                    entry.fingerprintSha256,
                    entry.keyPasswords,
                )
                restored += KeyRecord(
                    id = id,
                    displayName = entry.displayName,
                    fileName = fileName,
                    storeType = KeystoreTools.detectType(target),
                    aliases = entry.aliases.ifEmpty { listOf(entry.primaryAlias) },
                    primaryAlias = entry.primaryAlias,
                    fingerprintSha256 = entry.fingerprintSha256,
                    source = "restored",
                    createdAt = clock(),
                    encStorePassword = cipher.encrypt(String(entry.storePassword)),
                    encKeyPasswords = entry.aliases.associateWith { alias ->
                        cipher.encrypt(String(entry.keyPasswords[alias] ?: entry.storePassword))
                    },
                )
            }
            save(restored + loadIndex())
            return restored
        } catch (t: Throwable) {
            // Roll back every file this call produced so nothing is left orphaned.
            written.forEach { file -> runCatching { file.delete() } }
            throw if (t is KeystoreException || t is VaultLockedException) t else KeystoreException(
                "Vraćanje ključeva nije uspelo: ${t.message}",
                t,
                KeystoreExceptionCodes.RESTORE_FAILED,
            )
        }
    }

    // --------------------------------------------------------------- internals

    private fun extensionFor(type: String): String =
        if (type.equals(KeystoreTools.TYPE_JKS, ignoreCase = true)) "jks" else "p12"

    private fun newId(): String = UUID.randomUUID().toString().replace("-", "").take(16)

    @Synchronized
    private fun loadIndex(): List<KeyRecord> {
        if (!indexFile.exists()) return emptyList()
        val properties = Properties()
        return try {
            FileInputStream(indexFile).use { properties.load(it) }
            if (properties.getProperty("version") != INDEX_VERSION) return emptyList()
            val count = properties.getProperty("count")?.toIntOrNull() ?: return emptyList()
            (0 until count).mapNotNull { index -> readRecord(properties, index) }
        } catch (t: Throwable) {
            emptyList()
        }
    }

    private fun readRecord(properties: Properties, index: Int): KeyRecord? {
        val p = "k.$index."
        fun value(name: String): String? = properties.getProperty(p + name)
        val id = value("id") ?: return null
        val aliases = unb64(value("aliases") ?: "").split("\u0000").filter { it.isNotEmpty() }
        if (aliases.isEmpty()) return null
        val keyPasswords = aliases.mapIndexedNotNull { aliasIndex, alias ->
            value("keyPw.$aliasIndex")?.let { alias to it }
        }.toMap()
        return KeyRecord(
            id = id,
            displayName = unb64(value("name") ?: "").ifBlank { "Ključ" },
            fileName = value("file") ?: return null,
            storeType = value("type") ?: KeystoreTools.TYPE_PKCS12,
            aliases = aliases,
            primaryAlias = unb64(value("primary") ?: aliases.first()),
            fingerprintSha256 = value("fp") ?: "",
            source = value("source") ?: "imported",
            createdAt = value("created")?.toLongOrNull() ?: 0L,
            encStorePassword = value("storePw") ?: return null,
            encKeyPasswords = keyPasswords,
        )
    }

    @Synchronized
    private fun save(records: List<KeyRecord>) {
        baseDir.mkdirs()
        val properties = Properties()
        properties["version"] = INDEX_VERSION
        properties["count"] = records.size.toString()
        records.forEachIndexed { index, record ->
            val p = "k.$index."
            properties[p + "id"] = record.id
            properties[p + "name"] = b64(record.displayName)
            properties[p + "file"] = record.fileName
            properties[p + "type"] = record.storeType
            properties[p + "source"] = record.source
            properties[p + "created"] = record.createdAt.toString()
            properties[p + "fp"] = record.fingerprintSha256
            properties[p + "primary"] = b64(record.primaryAlias)
            properties[p + "aliases"] = b64(record.aliases.joinToString("\u0000"))
            properties[p + "storePw"] = record.encStorePassword
            record.aliases.forEachIndexed { aliasIndex, alias ->
                record.encKeyPasswords[alias]?.let { properties["${p}keyPw.$aliasIndex"] = it }
            }
        }
        val temp = File(baseDir, "index.tmp")
        FileOutputStream(temp).use { properties.store(it, null) }
        if (!temp.renameTo(indexFile)) {
            temp.copyTo(indexFile, overwrite = true)
            temp.delete()
        }
    }

    private fun b64(value: String): String =
        Base64.getEncoder().encodeToString(value.toByteArray(StandardCharsets.UTF_8))

    private fun unb64(value: String): String = runCatching {
        String(Base64.getDecoder().decode(value), StandardCharsets.UTF_8)
    }.getOrDefault("")

    companion object {
        private const val INDEX_VERSION = "1"
    }
}

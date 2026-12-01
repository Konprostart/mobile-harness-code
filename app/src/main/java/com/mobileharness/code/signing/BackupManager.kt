package com.mobileharness.code.signing

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.nio.charset.StandardCharsets
import java.security.SecureRandom
import java.util.Base64
import java.util.Properties
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * Expected, user-facing backup problem.
 *
 * [code] is a stable, non-localised identifier (see [BackupExceptionCodes]) so the UI can show a
 * translated, actionable message instead of the raw internal text. [message] is diagnostics only:
 * it is never rendered, so it may stay in any language.
 *
 * [code] is deliberately **required**: a throw site without a code would fall back to generic text
 * in the UI, which is precisely the defect (B15) this design prevents.
 */
class BackupException(
    message: String,
    cause: Throwable? = null,
    val code: String,
) : Exception(message, cause)

/** Stable identifiers for the backup failures the UI knows how to explain. */
object BackupExceptionCodes {
    const val NO_KEYS = "no_keys"
    const val NO_BACKUPS = "no_backups"
    const val WEAK_PASSPHRASE = "weak_passphrase"
    const val WRONG_PASSPHRASE = "wrong_passphrase"
    const val INVALID_BACKUP = "invalid_backup"
    const val MISSING_FILE = "missing_file"
    const val NOT_A_BACKUP = "not_a_backup"
    const val UNSUPPORTED_VERSION = "unsupported_version"
    const val TOO_LARGE = "too_large"

    /** The file was written but could not be read back and validated. */
    const val VERIFY_FAILED = "verify_failed"

    /** This device cannot provide the cryptography a backup needs. */
    const val ENCRYPTION_UNSUPPORTED = "encryption_unsupported"

    /** A project backup was requested while no signing key is bound to the project. */
    const val NO_PROJECT_KEY = "no_project_key"

    /** No project backup exists in the configured storage yet. */
    const val NO_PROJECT_BACKUPS = "no_project_backups"

    /** The selected file is not a Mobile Harness project backup. */
    const val NOT_A_PROJECT_BACKUP = "not_a_project_backup"

    /** Only used if a future throw site genuinely cannot be classified. */
    const val OTHER = "other"

    /** Every code a [BackupException] may carry; used to prove the UI maps all of them. */
    val ALL: List<String> = listOf(
        NO_KEYS, NO_BACKUPS, WEAK_PASSPHRASE, WRONG_PASSPHRASE, INVALID_BACKUP, MISSING_FILE,
        NOT_A_BACKUP, UNSUPPORTED_VERSION, TOO_LARGE, VERIFY_FAILED, ENCRYPTION_UNSUPPORTED,
        NO_PROJECT_KEY, NO_PROJECT_BACKUPS, NOT_A_PROJECT_BACKUP, OTHER,
    )
}

/** One keystore inside a backup archive. */
data class BackupEntry(
    val id: String,
    val displayName: String,
    val storeType: String,
    val keystoreBytes: ByteArray,
    val storePassword: CharArray,
    val primaryAlias: String,
    val aliases: List<String>,
    val keyPasswords: Map<String, CharArray>,
    val fingerprintSha256: String,
    val source: String,
)

/** Result of opening (and fully validating) a backup. */
data class BackupSummary(
    val createdAtMillis: Long,
    val appLabel: String,
    val keys: List<BackupEntry>,
)

/**
 * Passphrase encrypted backup container.
 *
 * Layout: `"SGNBK1" | version(1) | salt(16) | iterations(4) | iv(12) | AES-GCM ciphertext`
 *
 * The ciphertext is a ZIP holding the standard keystore files plus a `backup.properties`
 * manifest with the keystore passwords, so a restore needs only the backup passphrase.
 * Nothing is sent anywhere; the file is written where the user points SAF.
 *
 * Passwords are only ever inside the AES-256-GCM encrypted payload. PBKDF2-HMAC-SHA256
 * with a random 16 byte salt is used for key derivation.
 */
object BackupManager {

    private val MAGIC = "SGNBK1".toByteArray(StandardCharsets.US_ASCII)
    private const val FORMAT_VERSION = 1
    private const val SALT_BYTES = 16
    private const val IV_BYTES = 12
    private const val TAG_BITS = 128
    private const val ITERATIONS = 210_000
    private const val MANIFEST = "backup.properties"

    // Defensive bounds so a malicious or corrupt file can never exhaust memory or disk.
    private const val MAX_BACKUP_BYTES = 512L * 1024 * 1024 // 512 MiB on-disk backup file
    private const val MAX_ZIP_ENTRIES = 5_000
    private const val MAX_ZIP_ENTRY_BYTES = 64 * 1024 * 1024 // 64 MiB per keystore member
    private val SAFE_ID = Regex("[A-Za-z0-9_-]{1,64}")

    const val MIN_PASSPHRASE_LENGTH = 8

    val isAvailable: Boolean
        get() = runCatching { SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256") }.isSuccess

    fun isBackupFile(file: File): Boolean {
        if (!file.exists() || file.length() < MAGIC.size) return false
        val header = ByteArray(MAGIC.size)
        FileInputStream(file).use { if (it.read(header) != MAGIC.size) return false }
        return header.contentEquals(MAGIC)
    }

    /** Writes an encrypted, self-contained backup. */
    fun write(
        file: File,
        passphrase: CharArray,
        entries: List<BackupEntry>,
        verifyAfterWrite: Boolean = true,
    ) {
        if (entries.isEmpty()) {
            throw BackupException("Nema ključeva za backup.", code = BackupExceptionCodes.NO_KEYS)
        }
        if (passphrase.size < MIN_PASSPHRASE_LENGTH) {
            throw BackupException(
                "Backup lozinka mora imati najmanje $MIN_PASSPHRASE_LENGTH karaktera.",
                code = BackupExceptionCodes.WEAK_PASSPHRASE,
            )
        }
        val salt = ByteArray(SALT_BYTES).also { SecureRandom().nextBytes(it) }
        val iv = ByteArray(IV_BYTES).also { SecureRandom().nextBytes(it) }
        val plaintext = buildZip(entries)
        val key = deriveKey(passphrase, salt, ITERATIONS)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(TAG_BITS, iv))
        val ciphertext = cipher.doFinal(plaintext)

        file.parentFile?.mkdirs()
        FileOutputStream(file).use { out ->
            out.write(MAGIC)
            out.write(FORMAT_VERSION)
            out.write(salt)
            out.write(intToBytes(ITERATIONS))
            out.write(iv)
            out.write(ciphertext)
            out.fd.sync()
        }
        // Immediately verify the file we just produced with the same passphrase.
        if (verifyAfterWrite) {
            val check = read(file, passphrase, verifyKeys = true)
            if (check.keys.size != entries.size) {
                throw BackupException(
                    "Backup nije moguće pročitati nakon snimanja.",
                    code = BackupExceptionCodes.VERIFY_FAILED,
                )
            }
        }
    }

    /**
     * Opens and fully validates a backup.
     *
     * @param verifyKeys when true (always recommended) every keystore is opened with its
     *   stored password and the certificate fingerprint is compared with the manifest.
     */
    fun read(
        file: File,
        passphrase: CharArray,
        verifyKeys: Boolean = true,
        tempDir: File? = null,
    ): BackupSummary {
        if (!file.exists()) {
            throw BackupException(
                "Backup fajl ne postoji.",
                code = BackupExceptionCodes.MISSING_FILE,
            )
        }
        if (file.length() > MAX_BACKUP_BYTES) {
            throw BackupException(
                "Backup fajl je prevelik (više od ${MAX_BACKUP_BYTES / (1024 * 1024)} MB).",
                code = BackupExceptionCodes.TOO_LARGE,
            )
        }
        val bytes = file.readBytes()
        if (bytes.size < MAGIC.size + 1 + SALT_BYTES + 4 + IV_BYTES + 16) {
            throw BackupException(
                "Fajl je previše mali da bi bio Mobile Harness backup.",
                code = BackupExceptionCodes.NOT_A_BACKUP,
            )
        }
        val magic = bytes.copyOfRange(0, MAGIC.size)
        if (!magic.contentEquals(MAGIC)) {
            throw BackupException(
                "Fajl nije Mobile Harness backup.",
                code = BackupExceptionCodes.NOT_A_BACKUP,
            )
        }
        var offset = MAGIC.size
        val version = bytes[offset].toInt() and 0xFF
        offset += 1
        if (version != FORMAT_VERSION) {
            throw BackupException(
                "Nepodržana verzija backup formata ($version).",
                code = BackupExceptionCodes.UNSUPPORTED_VERSION,
            )
        }
        val salt = bytes.copyOfRange(offset, offset + SALT_BYTES); offset += SALT_BYTES
        val iterations = bytesToInt(bytes, offset); offset += 4
        if (iterations < 10_000 || iterations > 5_000_000) {
            throw BackupException(
                "Backup header je oštećen (neispravan broj iteracija).",
                code = BackupExceptionCodes.INVALID_BACKUP,
            )
        }
        val iv = bytes.copyOfRange(offset, offset + IV_BYTES); offset += IV_BYTES
        val ciphertext = bytes.copyOfRange(offset, bytes.size)
        val key = deriveKey(passphrase, salt, iterations)
        val plaintext = try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(TAG_BITS, iv))
            cipher.doFinal(ciphertext)
        } catch (e: AEADBadTagException) {
            throw BackupException(
                "Pogrešna backup lozinka ili je backup oštećen.",
                e,
                BackupExceptionCodes.WRONG_PASSPHRASE,
            )
        } catch (e: Throwable) {
            throw BackupException(
                "Backup nije moguće dešifrovati: ${e.message}",
                e,
                BackupExceptionCodes.INVALID_BACKUP,
            )
        }
        val archive = readZip(plaintext)
        val manifest = archive[MANIFEST]?.let { parseManifest(it) }
            ?: throw BackupException("Backup nema manifest.", code = BackupExceptionCodes.INVALID_BACKUP)
        val keys = manifest.keys.map { entry ->
            val data = archive[entry.fileName]
                ?: throw BackupException(
                    "Backup ne sadrži fajl ${entry.fileName}.",
                    code = BackupExceptionCodes.INVALID_BACKUP,
                )
            entry.toBackupEntry(data)
        }
        if (keys.isEmpty()) {
            throw BackupException("Backup ne sadrži nijedan ključ.", code = BackupExceptionCodes.NO_KEYS)
        }

        if (verifyKeys) {
            verifyKeyEntries(keys, tempDir ?: file.parentFile ?: File("."))
        }
        return BackupSummary(manifest.createdAt, manifest.appLabel, keys)
    }

    /**
     * Encodes key entries into the same inner ZIP layout a `.sgnbak` uses (manifest + keystores)
     * but WITHOUT the outer AES-GCM encryption. Used by the per-project backup container, which
     * applies its own encryption around the whole project (source + keys) in one pass.
     */
    fun encodeKeysArchive(entries: List<BackupEntry>): ByteArray {
        if (entries.isEmpty()) throw BackupException("Nema ključeva za backup.", code = BackupExceptionCodes.NO_KEYS)
        return buildZip(entries)
    }

    /**
     * Decodes an inner keys ZIP (produced by [encodeKeysArchive]). When [verifyKeys] is true each
     * keystore is opened with its stored password and its certificate fingerprint is compared with
     * the manifest before being returned.
     */
    fun decodeKeysArchive(
        bytes: ByteArray,
        verifyKeys: Boolean = false,
        tempDir: File? = null,
    ): List<BackupEntry> {
        val archive = readZip(bytes)
        val manifest = archive[MANIFEST]?.let { parseManifest(it) }
            ?: throw BackupException("Backup nema manifest.", code = BackupExceptionCodes.INVALID_BACKUP)
        val keys = manifest.keys.map { entry ->
            val data = archive[entry.fileName]
                ?: throw BackupException(
                    "Backup ne sadrži fajl ${entry.fileName}.",
                    code = BackupExceptionCodes.INVALID_BACKUP,
                )
            entry.toBackupEntry(data)
        }
        if (keys.isEmpty()) throw BackupException("Backup ne sadrži nijedan ključ.", code = BackupExceptionCodes.NO_KEYS)
        if (verifyKeys) verifyKeyEntries(keys, tempDir ?: File("."))
        return keys
    }

    // ---------------------------------------------------------------- internals

    private fun verifyKeyEntries(keys: List<BackupEntry>, workDir: File) {
        workDir.mkdirs()
        keys.forEach { entry ->
            val temp = File(workDir, "backup-check-" + entry.id + ".keystore")
            try {
                temp.writeBytes(entry.keystoreBytes)
                try {
                    // Each alias may be protected by its own password, so the per-alias passwords
                    // from the manifest must be used; the store password alone is not enough.
                    KeystoreTools.verifyKeystore(
                        temp,
                        entry.storePassword,
                        entry.fingerprintSha256,
                        entry.keyPasswords,
                    )
                } catch (e: KeystoreException) {
                    throw BackupException(
                        "Backup nije ispravan (${entry.displayName}): ${e.message}",
                        e,
                        BackupExceptionCodes.INVALID_BACKUP,
                    )
                }
            } finally {
                temp.delete()
            }
        }
    }

    private data class ManifestKey(
        val id: String,
        val displayName: String,
        val storeType: String,
        val fileName: String,
        val storePassword: String,
        val primaryAlias: String,
        val aliases: List<String>,
        val keyPasswords: Map<String, String>,
        val fingerprint: String,
        val source: String,
    )

    private data class Manifest(
        val createdAt: Long,
        val appLabel: String,
        val keys: List<ManifestKey>,
    )

    private fun buildZip(entries: List<BackupEntry>): ByteArray {
        val manifest = Properties()
        manifest["format"] = "signiffia-backup"
        manifest["version"] = FORMAT_VERSION.toString()
        manifest["created"] = System.currentTimeMillis().toString()
        manifest["app"] = "Mobile Harness Code"
        manifest["count"] = entries.size.toString()
        entries.forEachIndexed { index, entry ->
            val prefix = "key.$index."
            manifest[prefix + "id"] = entry.id
            manifest[prefix + "name"] = entry.displayName
            manifest[prefix + "type"] = entry.storeType
            manifest[prefix + "file"] = "keystores/${entry.id}.keystore"
            manifest[prefix + "fp"] = entry.fingerprintSha256
            manifest[prefix + "source"] = entry.source
            manifest[prefix + "primary"] = b64(entry.primaryAlias)
            manifest[prefix + "storePassword"] = b64(String(entry.storePassword))
            manifest[prefix + "aliases"] = b64(entry.aliases.joinToString("\u0000"))
            entry.aliases.forEachIndexed { aliasIndex, alias ->
                val password = entry.keyPasswords[alias] ?: entry.storePassword
                manifest["$prefix$aliasIndex.password"] = b64(String(password))
            }
        }
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            zip.putNextEntry(ZipEntry(MANIFEST))
            val manifestBytes = ByteArrayOutputStream().also { manifest.store(it, null) }.toByteArray()
            zip.write(manifestBytes)
            zip.closeEntry()
            entries.forEach { entry ->
                zip.putNextEntry(ZipEntry("keystores/${entry.id}.keystore"))
                zip.write(entry.keystoreBytes)
                zip.closeEntry()
            }
        }
        return out.toByteArray()
    }

    private fun readZip(bytes: ByteArray): Map<String, ByteArray> {
        val result = mutableMapOf<String, ByteArray>()
        try {
            ZipInputStream(ByteArrayInputStream(bytes)).use { zip ->
                var entry = zip.nextEntry
                var count = 0
                while (entry != null) {
                    count++
                    if (count > MAX_ZIP_ENTRIES) {
                        throw BackupException(
                            "Backup sadrži previše stavki (više od $MAX_ZIP_ENTRIES).",
                            code = BackupExceptionCodes.INVALID_BACKUP,
                        )
                    }
                    val name = entry.name
                    requireSafeMemberName(name)
                    if (!name.endsWith("/") && (name.startsWith("keystores/") || name == MANIFEST)) {
                        result[name] = readEntryBounded(zip, MAX_ZIP_ENTRY_BYTES)
                    }
                    entry = zip.nextEntry
                }
            }
        } catch (e: BackupException) {
            throw e
        } catch (e: Throwable) {
            throw BackupException(
                "Sadržaj backup-a je oštećen: ${e.message}",
                e,
                BackupExceptionCodes.INVALID_BACKUP,
            )
        }
        return result
    }

    private fun requireSafeMemberName(name: String) {
        if (name.isBlank()) {
            throw BackupException("Backup sadrži prazno ime stavke.", code = BackupExceptionCodes.INVALID_BACKUP)
        }
        if (name.startsWith("/") || name.contains("\\") || name.split('/').any { it == ".." }) {
            throw BackupException("Backup sadrži sumnjivu putanju: $name", code = BackupExceptionCodes.INVALID_BACKUP)
        }
    }

    private fun readEntryBounded(input: InputStream, limit: Int): ByteArray {
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(16 * 1024)
        var total = 0
        while (true) {
            val read = input.read(buffer)
            if (read <= 0) break
            total += read
            if (total > limit) {
                throw BackupException(
                    "Stavka backup-a prelazi dozvoljenu veličinu ($limit bajtova).",
                    code = BackupExceptionCodes.TOO_LARGE,
                )
            }
            out.write(buffer, 0, read)
        }
        return out.toByteArray()
    }

    private fun parseManifest(bytes: ByteArray): Manifest {
        val properties = Properties()
        try {
            properties.load(ByteArrayInputStream(bytes))
        } catch (e: Throwable) {
            throw BackupException("Manifest backup-a je neispravan.", e, BackupExceptionCodes.INVALID_BACKUP)
        }
        if (properties.getProperty("format") != "signiffia-backup") {
            throw BackupException("Manifest nije Mobile Harness backup.", code = BackupExceptionCodes.NOT_A_BACKUP)
        }
        val count = properties.getProperty("count")?.toIntOrNull()
            ?: throw BackupException("Manifest nema broj ključeva.", code = BackupExceptionCodes.INVALID_BACKUP)
        if (count < 1 || count > 500) {
            throw BackupException("Manifest ima neispravan broj ključeva.", code = BackupExceptionCodes.INVALID_BACKUP)
        }
        val keys = (0 until count).map { index ->
            val p = "key.$index."
            fun required(name: String): String = properties.getProperty(p + name)
                ?: throw BackupException(
                    "Manifest nema polje $name za ključ #$index.",
                    code = BackupExceptionCodes.INVALID_BACKUP,
                )
            val aliases = unb64(required("aliases")).split("\u0000").filter { it.isNotEmpty() }
            val id = required("id")
            val storeType = required("type")
            val fileName = required("file")
            if (!id.matches(SAFE_ID)) {
                throw BackupException("Backup sadrži neispravan ID ključa (#$index).", code = BackupExceptionCodes.INVALID_BACKUP)
            }
            if (storeType != KeystoreTools.TYPE_JKS && storeType != KeystoreTools.TYPE_PKCS12) {
                throw BackupException("Backup sadrži nepodržan tip keystore-a (#$index).", code = BackupExceptionCodes.INVALID_BACKUP)
            }
            if (fileName != "keystores/$id.keystore") {
                throw BackupException("Backup sadrži neispravnu putanju keystore-a (#$index).", code = BackupExceptionCodes.INVALID_BACKUP)
            }
            ManifestKey(
                id = id,
                displayName = required("name"),
                storeType = storeType,
                fileName = fileName,
                storePassword = unb64(required("storePassword")),
                primaryAlias = unb64(required("primary")),
                aliases = aliases,
                keyPasswords = aliases.mapIndexed { aliasIndex, alias ->
                    alias to unb64(properties.getProperty("$p$aliasIndex.password")
                        ?: required("storePassword"))
                }.toMap(),
                fingerprint = required("fp"),
                source = properties.getProperty(p + "source") ?: "backup",
            )
        }
        return Manifest(
            createdAt = properties.getProperty("created")?.toLongOrNull() ?: 0L,
            appLabel = properties.getProperty("app") ?: "Mobile Harness Code",
            keys = keys,
        )
    }

    private fun ManifestKey.toBackupEntry(bytes: ByteArray) = BackupEntry(
        id = id,
        displayName = displayName,
        storeType = storeType,
        keystoreBytes = bytes,
        storePassword = storePassword.toCharArray(),
        primaryAlias = primaryAlias,
        aliases = aliases,
        keyPasswords = keyPasswords.mapValues { it.value.toCharArray() },
        fingerprintSha256 = fingerprint,
        source = source,
    )

    private fun deriveKey(passphrase: CharArray, salt: ByteArray, iterations: Int): ByteArray {
        val factory = try {
            SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
        } catch (e: Throwable) {
            throw BackupException("Ovaj uređaj ne podržava PBKDF2-HMAC-SHA256.", e, BackupExceptionCodes.ENCRYPTION_UNSUPPORTED)
        }
        val spec = PBEKeySpec(passphrase, salt, iterations, 256)
        return try {
            factory.generateSecret(spec).encoded
        } finally {
            spec.clearPassword()
        }
    }

    private fun b64(value: String): String =
        Base64.getEncoder().encodeToString(value.toByteArray(StandardCharsets.UTF_8))

    private fun unb64(value: String): String {
        val decoded = try {
            Base64.getDecoder().decode(value)
        } catch (e: Throwable) {
            throw BackupException("Manifest sadrži neispravan zapis.", e, BackupExceptionCodes.INVALID_BACKUP)
        }
        return String(decoded, StandardCharsets.UTF_8)
    }

    private fun intToBytes(value: Int): ByteArray = byteArrayOf(
        (value ushr 24).toByte(), (value ushr 16).toByte(), (value ushr 8).toByte(), value.toByte()
    )

    private fun bytesToInt(bytes: ByteArray, offset: Int): Int =
        ((bytes[offset].toInt() and 0xFF) shl 24) or
            ((bytes[offset + 1].toInt() and 0xFF) shl 16) or
            ((bytes[offset + 2].toInt() and 0xFF) shl 8) or
            (bytes[offset + 3].toInt() and 0xFF)
}

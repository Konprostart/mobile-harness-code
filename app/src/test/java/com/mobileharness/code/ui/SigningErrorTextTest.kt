package com.mobileharness.code.ui

import com.mobileharness.code.R
import com.mobileharness.code.signing.BackupException
import com.mobileharness.code.signing.BackupExceptionCodes
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/**
 * B15: user-visible signing/backup text must always come from a string resource keyed by a stable
 * error code. The previous defect returned `BackupException.message` for the unclassified codes,
 * which put Serbian diagnostics ("Backup nije moguće pročitati…") into the English UI.
 *
 * These tests are plain JVM because [SigningErrorText] takes the resource resolver as a parameter.
 */
class SigningErrorTextTest {

    /** Serbian text every throw site used to leak; it must never reach a rendered message. */
    private val serbianDiagnostics = listOf(
        "Backup nije moguće pročitati nakon snimanja.",
        "Nema ključeva za backup.",
        "Backup nema manifest.",
        "Backup sadrži neispravan ID ključa",
        "Pogrešna backup lozinka ili je backup oštećen.",
        "Ovaj uređaj ne podržava PBKDF2-HMAC-SHA256.",
        "Projekat nema sačuvan signing ključ za backup.",
        "U skladištu nema sačuvanih backup-a za ovaj projekat.",
        "Manifest nije Mobile Harness project backup.",
        "Stavka backup-a prelazi dozvoljenu veličinu.",
        "Backup lozinka mora imati najmanje 8 karaktera.",
    )

    private fun resolverOf(ids: MutableList<Int>): (Int) -> String = { id ->
        ids += id
        "res:$id"
    }

    @Test
    fun `every backup code maps to its own resource and never to a message`() {
        val genericBackup = R.string.signing_vault_backup_failed
        val mapped = mutableMapOf<String, Int>()
        BackupExceptionCodes.ALL.forEach { code ->
            val ids = mutableListOf<Int>()
            val text = SigningErrorText.backup(code, resolverOf(ids))
            assertFalse("code '$code' must render a resource, not a message", text.startsWith("res:").not())
            assertFalse("code '$code' must not leak raw text", serbianDiagnostics.any { text.contains(it) })
            mapped[code] = ids.single()
        }
        // Every code except the explicit unknown-fallback has its own string.
        BackupExceptionCodes.ALL.filter { it != BackupExceptionCodes.OTHER }.forEach { code ->
            assertTrue(
                "code '$code' still falls through to the generic backup message",
                mapped[code] != genericBackup,
            )
        }
        val distinct = mapped.filterKeys { it != BackupExceptionCodes.OTHER }.values.toSet()
        assertEquals(
            "each known code must have a distinct message",
            mapped.keys.count { it != BackupExceptionCodes.OTHER },
            distinct.size,
        )
    }

    @Test
    fun `backup exception text ignores the exception message even when it is Serbian`() {
        serbianDiagnostics.forEach { message ->
            val ids = mutableListOf<Int>()
            val text = SigningErrorText.of(BackupException(message, code = BackupExceptionCodes.INVALID_BACKUP), resolverOf(ids))
            assertEquals("res:${R.string.signing_vault_invalid_backup}", text)
            assertFalse(text.contains(message))
        }
        // The unknown code path is the one that used to show `e.message`.
        val ids = mutableListOf<Int>()
        val other = SigningErrorText.of(
            BackupException("Nema ključeva za backup.", code = BackupExceptionCodes.OTHER),
            resolverOf(ids),
        )
        assertEquals("res:${R.string.signing_vault_backup_failed}", other)
    }

    @Test
    fun `keystore errors are code driven too`() {
        val ids = mutableListOf<Int>()
        val text = SigningErrorText.of(
            com.mobileharness.code.signing.KeystoreException("Pogrešna lozinka keystore-a.", code = "wrong_store_password"),
            resolverOf(ids),
        )
        assertEquals("res:${R.string.signing_vault_wrong_store_password}", text)
        assertFalse(text.contains("Pogrešna lozinka"))
    }

    // --- H9: internal diagnostics must never be rendered ---------------------

    @Test
    fun `unclassified failures never expose their internal message`() {
        val leaks = listOf(
            "java.io.IOException: /data/user/0/com.mobileharness.code/files/release/app.jks (No such file)",
            "javax.crypto.AEADBadTagException: mac check in GCM failed",
            "KeyStoreException: KeyStore JKS not found",
            "java.lang.IllegalStateException: kS=9f8e7d6c5b4a",
        )
        leaks.forEach { message ->
            val ids = mutableListOf<Int>()
            val text = SigningErrorText.of(IllegalStateException(message), resolverOf(ids))
            assertEquals(
                "the internal message must be replaced by the generic sentence",
                "res:${R.string.signing_vault_failed}",
                text,
            )
            assertFalse("internal diagnostics leaked into the UI: $text", text.contains(message))
            assertFalse("file paths must never reach the UI", text.contains("/data/user/0"))
        }
    }

    @Test
    fun `marked user facing failures keep their localised text`() {
        val ids = mutableListOf<Int>()

        val text = SigningErrorText.of(UserFacingException("Choose a backup passphrase first"), resolverOf(ids))

        assertEquals("Choose a backup passphrase first", text)
    }

    @Test
    fun `a user facing failure without a message still renders generic text`() {
        val ids = mutableListOf<Int>()

        val text = SigningErrorText.of(UserFacingException(""), resolverOf(ids))

        assertEquals("res:${R.string.signing_vault_failed}", text)
        assertTrue(ids.isNotEmpty())
    }

    /**
     * Source guard: a localised throw inside the signing flows must use [UserFacingException], the
     * only type whose message is rendered. A plain `IllegalStateException(str(...))` would now be
     * swallowed into the generic sentence, silently degrading the UI copy.
     */
    @Test
    fun `signing flows throw user facing exceptions for localised messages`() {
        val roots = listOf(File("src/main/java/com/mobileharness/code"), File("app/src/main/java/com/mobileharness/code"))
        val root = roots.firstOrNull { it.isDirectory }
        assumeTrue("app sources are not reachable from this working directory", root != null)
        val viewModel = File(root, "ui/MainViewModel.kt")
        assumeTrue("MainViewModel is not reachable", viewModel.isFile)

        val source = viewModel.readText()

        assertFalse(
            "MainViewModel must not render an IllegalStateException message through the signing text",
            source.contains("IllegalStateException(str("),
        )
        assertTrue(
            "expected the localised signing throws to be typed",
            source.contains("UserFacingException(str("),
        )
    }

    @Test
    fun `the rendered signing text never reads a raw throwable message`() {
        val roots = listOf(File("src/main/java/com/mobileharness/code"), File("app/src/main/java/com/mobileharness/code"))
        val root = roots.firstOrNull { it.isDirectory }
        assumeTrue("app sources are not reachable from this working directory", root != null)
        val errorText = File(root!!, "ui/SigningErrorText.kt").readText()

        // The only allowed source of free text is the explicitly marked exception type. The word
        // boundary keeps prose such as `Throwable.message` in the KDoc from matching.
        val throwableMessage = Regex("\\be\\.message")
        val rawMessageUses = errorText.lines().filter { line ->
            throwableMessage.containsMatchIn(line) &&
                !line.trimStart().startsWith("*") &&
                !line.trimStart().startsWith("//") &&
                !line.contains("is UserFacingException")
        }
        assertTrue(
            "SigningErrorText must not forward Throwable.message: $rawMessageUses",
            rawMessageUses.isEmpty(),
        )
    }

    /**
     * Source guard: a new `BackupException` without a code would silently fall back to generic text.
     * The constructor makes `code` required, and this test pins that no throw site regressed.
     */
    @Test
    fun `every backup exception is thrown with a stable code`() {
        val roots = listOf(File("src/main/java/com/mobileharness/code"), File("app/src/main/java/com/mobileharness/code"))
        val root = roots.firstOrNull { it.isDirectory }
        assumeTrue("app sources are not reachable from this working directory", root != null)
        val files = root!!.walkTopDown().filter { it.isFile && it.extension == "kt" }.toList()
        assertTrue("expected to scan the whole source tree", files.size > 100)
        var checked = 0
        files.forEach { file ->
            val source = file.readText()
            // `\b`-style lookbehind so `InvalidBackupException(` / `NewerBackupException(` (the
            // separate, already-English exceptions in `backup/BackupCrypto.kt`) are not matched.
            Regex("(?<![A-Za-z])BackupException\\(").findAll(source).forEach { match ->
                if (source.substring(maxOf(0, match.range.first - 6), match.range.first).trimEnd().endsWith("class")) {
                    return@forEach
                }
                val call = callText(source, match.range.first + "BackupException(".length - 1) ?: return@forEach
                checked++
                assertTrue(
                    "${file.name}: BackupException without a stable code: ${call.take(90)}",
                    call.contains("code =") || call.contains("BackupExceptionCodes."),
                )
            }
        }
        assertTrue("the scan must actually find throw sites", checked >= 30)
    }

    /** Source guard: no user-visible signing/backup string may contain Serbian letters. */
    @Test
    fun `signing and backup strings contain no Serbian text`() {
        val candidates = listOf(
            File("src/main/res/values/strings.xml"),
            File("app/src/main/res/values/strings.xml"),
        )
        val strings = candidates.firstOrNull { it.isFile }
        assumeTrue("resources are not reachable from this working directory", strings != null)
        val serbian = Regex("[čćšžđČĆŠŽĐ]")
        val offenders = strings!!.readLines().filter { line ->
            val names = listOf(
                "signing_", "project_backup_", "project_restore_", "project_cloud_", "release_signing_",
            )
            names.any { line.contains("name=\"$it") } && serbian.containsMatchIn(line)
        }
        assertTrue("Serbian text found in user-visible strings: $offenders", offenders.isEmpty())
    }

    private fun callText(source: String, parenIndex: Int): String? {
        var depth = 0
        for (index in parenIndex until source.length) {
            when (source[index]) {
                '(' -> depth++
                ')' -> {
                    depth--
                    if (depth == 0) return source.substring(parenIndex, index + 1)
                }
            }
        }
        return null
    }
}

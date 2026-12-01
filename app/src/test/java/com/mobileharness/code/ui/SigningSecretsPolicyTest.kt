package com.mobileharness.code.ui

import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/**
 * B7: signing/session secrets must not use `rememberSaveable`.
 *
 * `rememberSaveable` writes the value into the saved-state `Bundle`, which is parcelled out of
 * app-private storage (and, depending on the platform, persisted for "recents"). A keystore
 * password, an SSH private key, an API key or a backup passphrase must therefore only ever live
 * in `remember`.
 *
 * Android UI code cannot be exercised from a plain JVM test here (the project has no Robolectric
 * and no instrumented tests), so this guards the rule at the source level. It scans the whole
 * `ui` package and matches on the *declared variable name* rather than on the line contents:
 * matching on contents produces false positives such as
 * `var authType by rememberSaveable { mutableStateOf((…).name) }` (the literal `SshAuthType.PASSWORD`
 * appears on the line but no secret is stored).
 */
class SigningSecretsPolicyTest {

    /** Substrings that make a declared variable name a secret. */
    private val secretTokens = listOf("password", "passphrase", "privatekey", "apikey", "secret")

    /**
     * Names that look like secrets but are acknowledged non-secrets (booleans, display flags,
     * or a human-readable *name* for a key, which is not itself secret).
     */
    private val acknowledgedNonSecrets = setOf(
        "tokenvisible",
        "passphraserequired",
        "newkeyname",
        "apikeyconfigured",
        "hastoken",
    )

    private val declaration = Regex("""var\s+(\w+)\s+by\s+(rememberSaveable|remember)\b""")

    private fun isSecretName(name: String): Boolean {
        val normalized = name.lowercase()
        if (normalized in acknowledgedNonSecrets) return false
        if (secretTokens.any { normalized.contains(it) }) return true
        return normalized == "token" || normalized.endsWith("token")
    }

    private fun uiSources(): List<File> {
        val roots = listOf(File("src/main/java/com/mobileharness/code/ui"), File("app/src/main/java/com/mobileharness/code/ui"))
        val root = roots.firstOrNull { it.isDirectory } ?: return emptyList()
        return root.listFiles { file -> file.isFile && file.name.endsWith(".kt") }?.sortedBy { it.name }.orEmpty()
    }

    @Test
    fun noSecretFieldInTheUiUsesRememberSaveable() {
        val sources = uiSources()
        assumeTrue("UI sources are not reachable from this working directory", sources.isNotEmpty())

        val offenders = mutableListOf<String>()
        val rememberedSecrets = mutableSetOf<String>()

        sources.forEach { file ->
            file.readLines().forEachIndexed { index, line ->
                val match = declaration.find(line) ?: return@forEachIndexed
                val (name, holder) = match.destructured
                if (!isSecretName(name)) return@forEachIndexed
                if (holder == "rememberSaveable") {
                    offenders += "${file.name}:${index + 1}: ${line.trim()}"
                } else {
                    rememberedSecrets += name
                }
            }
        }

        assertTrue(
            "secrets must use remember{}, not rememberSaveable{} (saved-state Bundle):\n" +
                offenders.joinToString("\n"),
            offenders.isEmpty(),
        )
        // Guard against the scan silently matching nothing (e.g. regex drift).
        assertTrue("expected the scan to see the vault/SSH/API-key secret fields, saw: $rememberedSecrets",
            rememberedSecrets.containsAll(listOf("password", "privateKey", "passphrase", "apiKey", "token")))
    }

    @Test
    fun vaultSecretFieldsUsePlainRemember() {
        val file = uiSources().firstOrNull { it.name == "AdvancedSettingsScreens.kt" }
        assumeTrue("UI sources are not reachable from this working directory", file != null)
        val text = file!!.readText()

        listOf(
            "var storePassword by remember {",
            "var keyPassword by remember {",
            "var keyPasswordsText by remember {",
        ).forEach { declaration ->
            assertTrue("expected '$declaration' in ${file.name}", text.contains(declaration))
        }
    }

    /** Non-secret look-alikes must stay `rememberSaveable` so their state survives rotation. */
    @Test
    fun nonSecretLookAlikesRemainSaveable() {
        val files = uiSources().associateBy { it.name }
        val expected = mapOf(
            "AdvancedSettingsScreens.kt" to "var passphraseRequired by rememberSaveable {",
            "PocketDevApp.kt" to "var tokenVisible by rememberSaveable {",
        )
        assumeTrue("UI sources are not reachable from this working directory", files.isNotEmpty())
        expected.forEach { (fileName, declaration) ->
            val file = files[fileName] ?: return@forEach
            assertTrue("expected '$declaration' to remain in $fileName", file.readText().contains(declaration))
        }
    }
}

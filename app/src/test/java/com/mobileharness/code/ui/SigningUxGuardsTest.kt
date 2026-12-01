package com.mobileharness.code.ui

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/**
 * Regression guards for the B2/B3/B5/B6/B9/B10/B13 fixes.
 *
 * These live in the Compose UI and in `MainViewModel`, neither of which can be exercised from a
 * plain JVM test here (no Robolectric, no instrumented tests, no ViewModel test harness). Instead
 * of leaving the fixes unguarded, this class pins the *shape* of the code that makes each fix
 * true — so re-introducing the unsafe pattern fails the build.
 */
class SigningUxGuardsTest {

    private fun uiSource(name: String): File? {
        val roots = listOf(File("src/main/java/com/mobileharness/code/ui"), File("app/src/main/java/com/mobileharness/code/ui"))
        return roots.map { File(it, name) }.firstOrNull { it.isFile }
    }

    /** Source text of a `fun` body, found by brace matching from the declaration. */
    private fun bodyOf(file: File, signature: String): String? {
        val text = file.readText()
        val start = text.indexOf(signature)
        if (start < 0) return null
        val brace = text.indexOf('{', start)
        if (brace < 0) return null
        var depth = 0
        for (index in brace until text.length) {
            when (text[index]) {
                '{' -> depth++
                '}' -> {
                    depth--
                    if (depth == 0) return text.substring(brace, index + 1)
                }
            }
        }
        return null
    }

    @Test
    fun deletingAKeyAlwaysGoesThroughTheConfirmationDialog() {
        val file = uiSource("AdvancedSettingsScreens.kt")
        assumeTrue("UI sources are not reachable from this working directory", file != null)
        val text = file!!.readText()

        assertTrue("the delete confirmation dialog must exist", text.contains("DeleteKeyDialog("))
        // The row action may only arm the dialog; it must never delete directly.
        assertTrue(
            "the delete row action must arm deleteTarget, not delete",
            text.contains("IconButton(onClick = { deleteTarget = key })"),
        )
        assertEquals(
            "actions.deleteKey( must be called from exactly one place",
            1,
            Regex("""actions\.deleteKey\(""").findAll(text).count(),
        )
        val armed = text.indexOf("deleteTarget?.let {")
        val performDelete = text.indexOf("actions.deleteKey(")
        assertTrue("deleteTarget must be armed before use", armed >= 0)
        assertTrue(
            "actions.deleteKey( must only be reachable through the deleteTarget dialog block",
            performDelete > armed,
        )
    }

    @Test
    fun deleteDialogWarnsAboutProjectsThatStillBindTheKey() {
        val file = uiSource("AdvancedSettingsScreens.kt")
        assumeTrue("UI sources are not reachable from this working directory", file != null)
        val text = file!!.readText()
        // B2: warning that deletion can be irreversible.
        assertTrue(text.contains("signing_vault_delete_confirm_message"))
        // B10: how many projects still reference the key.
        assertTrue(text.contains("boundProjects > 0"))
        assertTrue(text.contains("signing_vault_delete_confirm_bound"))
        // A cancel path that leaves the key untouched.
        assertTrue(text.contains("onDismiss = { deleteTarget = null }"))
    }

    @Test
    fun bindingAKeyRequiresItToExistInTheVault() {
        val vm = uiSource("MainViewModel.kt")
        assumeTrue("UI sources are not reachable from this working directory", vm != null)
        // B9
        val body = bodyOf(vm!!, "fun bindSigningKeyToProject(")
        assertNotNull("bindSigningKeyToProject must exist", body)
        assertTrue("binding must look the key up in the vault", body!!.contains("signingKeys.get(keyId)"))
        assertTrue("a missing key must be reported, not bound", body.contains("project_signing_key_missing"))
    }

    @Test
    fun savingAPassphraseCannotCrashTheApp() {
        val vm = uiSource("MainViewModel.kt")
        assumeTrue("UI sources are not reachable from this working directory", vm != null)
        // B5: both passphrase entry points run from a Compose onClick and must not throw.
        listOf("fun setSigningCloudPassphrase(", "fun setProjectCloudPassphrase(").forEach { signature ->
            val body = bodyOf(vm!!, signature)
            assertNotNull("$signature must exist", body)
            assertTrue("$signature must wrap the cipher in runCatching", body!!.contains("runCatching"))
            assertTrue("$signature must encrypt through signingCipher", body.contains("signingCipher.encrypt"))
        }
    }

    @Test
    fun theDeviceCipherIsCreatedLazily() {
        val vm = uiSource("MainViewModel.kt")
        assumeTrue("UI sources are not reachable from this working directory", vm != null)
        // B6: a broken Android Keystore must degrade the vault, never the whole ViewModel.
        assertTrue(
            "signingCipher must be lazy and degrade instead of throwing during construction",
            vm!!.readText().contains("private val signingCipher: SecretCipher by lazy {"),
        )
        assertTrue(vm.readText().contains("UnavailableSecretCipher("))
    }

    @Test
    fun autoBackupDoesNotTouchTheDiskOnTheMainThread() {
        val vm = uiSource("MainViewModel.kt")
        assumeTrue("UI sources are not reachable from this working directory", vm != null)
        // B13
        val body = bodyOf(vm!!, "fun maybeAutoBackupSigning(")
        assertNotNull("maybeAutoBackupSigning must exist", body)
        assertTrue("the vault listing must run off the main thread", body!!.contains("Dispatchers.IO"))
    }

    @Test
    fun repairingAKeyReusesTheSameVaultRecord() {
        val vm = uiSource("MainViewModel.kt")
        assumeTrue("UI sources are not reachable from this working directory", vm != null)
        // B3: repair must not create a duplicate record next to the broken one.
        val body = bodyOf(vm!!, "fun reimportSigningKey(")
        assertNotNull("reimportSigningKey must exist", body)
        assertTrue("repair must update the existing record by id", body!!.contains("signingKeys.reimportKeystore"))
    }
}

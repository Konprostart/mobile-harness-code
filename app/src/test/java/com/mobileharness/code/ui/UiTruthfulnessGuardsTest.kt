package com.mobileharness.code.ui

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/**
 * Regression guards for the "UI promises something the code does not do" findings from the full
 * audit (H2 account wording, Share/Invite status, `{step}` placeholder, Server sync, Grom
 * disconnect, SSH send gate, Voice auto-read, and the installed-skills / permission-scope wiring).
 *
 * The affected screens and the ViewModel cannot be exercised from a plain JVM test in this project
 * (no Robolectric, no instrumented tests), so these tests pin the *shape* that makes each fix true:
 * re-introducing the misleading text or removing the wiring fails the build.
 */
class UiTruthfulnessGuardsTest {

    private fun source(relative: String): File? {
        val roots = listOf(".", "app")
        return roots.map { File(it, relative) }.firstOrNull { it.isFile }
    }

    private fun ui(name: String) = source("src/main/java/com/mobileharness/code/ui/$name")

    private fun main(name: String) = source("src/main/java/com/mobileharness/code/$name")

    /** Every `strings*.xml` under every locale folder. */
    private fun allStringResources(): List<File> {
        val res = resRoot() ?: return emptyList()
        return res.listFiles().orEmpty()
            .filter { it.isDirectory && it.name.startsWith("values") }
            .flatMap { it.listFiles().orEmpty().filter { f -> f.name.endsWith(".xml") } }
    }

    private fun resRoot(): File? =
        listOf(File("src/main/res"), File("app/src/main/res")).firstOrNull { it.isDirectory }

    /** The default-locale (English) resource file that defines [name], if any. */
    private fun defaultString(name: String): String? {
        val res = resRoot() ?: return null
        val defaultDir = res.listFiles().orEmpty().firstOrNull { it.isDirectory && it.name == "values" } ?: return null
        val regex = Regex("""<string name="${Regex.escape(name)}"[^>]*>(.*?)</string>""", RegexOption.DOT_MATCHES_ALL)
        return defaultDir.listFiles().orEmpty()
            .filter { it.name.endsWith(".xml") }
            .firstNotNullOfOrNull { file -> regex.find(file.readText())?.groupValues?.get(1) }
    }

    private fun stringValue(files: List<File>, name: String): String? {
        val regex = Regex("""<string name="${Regex.escape(name)}"[^>]*>(.*?)</string>""", RegexOption.DOT_MATCHES_ALL)
        for (file in files) {
            regex.find(file.readText())?.let { return it.groupValues[1] }
        }
        return null
    }

    // --------------------------------------------------------------- H2 account wording

    @Test
    fun `the account screen never claims the account password encrypts backups`() {
        val files = allStringResources()
        assumeTrue("string resources are not reachable from this working directory", files.isNotEmpty())
        val description = defaultString("account_description")
        assertTrue("account_description must exist", description != null)
        assertFalse(
            "the account password verifies locally; it must not be presented as the backup key: $description",
            description!!.contains("password encrypts", ignoreCase = true),
        )
        assertTrue(
            "the description must state that the account password is verified on this phone: $description",
            description.contains("verified on this phone", ignoreCase = true),
        )
        val hint = defaultString("account_backup_hint")
        assertTrue("account_backup_hint must exist", hint != null)
        assertTrue(
            "the hint must tell the user that the *backup* password is the one that matters",
            hint!!.contains("backup password", ignoreCase = true),
        )
        // The old English claim must not survive anywhere as an untranslated string either.
        val offenders = files.filter { it.readText().contains("encrypts your backup", ignoreCase = true) }.map { it.path }
        assertTrue("these resources still claim the account password encrypts the backup: $offenders", offenders.isEmpty())
    }

    // ------------------------------------------------------------ Share/Invite honesty

    @Test
    fun `the invite status no longer promises inactive crypto rewards`() {
        val files = allStringResources()
        assumeTrue("string resources are not reachable from this working directory", files.isNotEmpty())
        val status = stringValue(files, "invite_status_active")
        assertTrue("invite_status_active must exist", status != null)
        assertFalse(
            "the status must not read as an active crypto programme: $status",
            status!!.contains("ready for future crypto rewards", ignoreCase = true),
        )
    }

    // ------------------------------------------------------------------ {step} placeholder

    @Test
    fun `no string still renders a literal step placeholder`() {
        val files = allStringResources()
        assumeTrue("string resources are not reachable from this working directory", files.isNotEmpty())
        val offenders = files.filter { it.readText().contains("{step}") }.map { it.path }
        assertTrue("these resources still contain the literal {step}: $offenders", offenders.isEmpty())
    }

    // ------------------------------------------------------------------- Server sync honesty

    @Test
    fun `server sync says that it stores configuration only`() {
        val file = ui("AdvancedSettingsScreens.kt")
        assumeTrue("UI sources are not reachable from this working directory", file != null)
        val text = file!!.readText()
        assertTrue(
            "ServerSyncSettings must render the configuration-only disclosure",
            text.contains("R.string.server_sync_config_only"),
        )
    }

    // --------------------------------------------------------------------- Grom disconnect

    @Test
    fun `the grom disconnect button really turns the connection off`() {
        val file = ui("GromConnectScreen.kt")
        assumeTrue("UI sources are not reachable from this working directory", file != null)
        val text = file!!.readText()
        assertTrue(
            "disconnect must clear the enabled flag, not merely drop the client",
            text.contains("manager.setEnabled(false)"),
        )
        assertFalse(
            "the bare manager.disconnect() left the switch on",
            text.contains("manager.disconnect() }") || text.contains("onClick = { manager.disconnect() }"),
        )
    }

    // ----------------------------------------------------------------------- SSH send gate

    @Test
    fun `the ssh send button is disabled while the input is empty`() {
        val file = ui("SshTerminalScreen.kt")
        assumeTrue("UI sources are not reachable from this working directory", file != null)
        val text = file!!.readText()
        assertTrue(
            "the send surface must carry the blank-input gate",
            text.contains("enabled = input.isNotBlank()"),
        )
    }

    // ------------------------------------------------------------------- Voice auto-read

    @Test
    fun `the inert auto-read switch is no longer offered`() {
        val file = ui("VoiceSettingsScreen.kt")
        assumeTrue("UI sources are not reachable from this working directory", file != null)
        assertFalse(
            "autoRead does nothing (there is no TTS engine), so it must not be shown",
            file!!.readText().contains("Auto-read replies aloud"),
        )
    }

    // ------------------------------------------------------- installed skills reach the model

    @Test
    fun `installed skills are injected into the sidekick prompt`() {
        val file = main("sidekick/SidekickEngine.kt")
        assumeTrue("sources are not reachable from this working directory", file != null)
        assertTrue(
            "SidekickEngine must render installed SKILL.md skills",
            file!!.readText().contains("buildInstalledInstructionBlock"),
        )
    }

    @Test
    fun `installed skills are injected into the agent prompt`() {
        val file = main("runtime/ClaudeRuntimeBridge.kt")
        assumeTrue("sources are not reachable from this working directory", file != null)
        assertTrue(
            "ClaudeRuntimeBridge must append the skill block to the context prompt",
            file!!.readText().contains("buildInstalledInstructionBlock"),
        )
    }

    // ------------------------------------------------------------ permission scope wiring

    @Test
    fun `the view model publishes and withdraws the permission scope`() {
        val file = main("ui/MainViewModel.kt")
        assumeTrue("sources are not reachable from this working directory", file != null)
        val text = file!!.readText()
        assertTrue("scope must be published on project open", text.contains("PermissionController.setRuntimeScope("))
        assertTrue("scope must be withdrawn when the project closes", text.contains("PermissionController.clearRuntimeScope()"))
        assertTrue("the workspace root must come from the pure resolver", text.contains("PermissionScope.workspaceRoot("))
    }

    @Test
    fun `the claude bridge forwards the target path to the policy`() {
        val file = main("runtime/ClaudeRuntimeBridge.kt")
        assumeTrue("sources are not reachable from this working directory", file != null)
        val text = file!!.readText()
        assertTrue("the guest target must be translated", text.contains("PermissionScope.hostTargetFor("))
        assertTrue("the request must carry the target path", text.contains("targetPath = targetPath"))
    }

    @Test
    fun `deep research no longer hard-codes an empty key map silently`() {
        val file = main("ui/MainViewModel.kt")
        assumeTrue("sources are not reachable from this working directory", file != null)
        val text = file!!.readText()
        assertFalse(
            "the empty map must live in a named val so the reduced pass can be disclosed",
            text.contains("providerRegistry.search(q, emptyMap()"),
        )
        assertTrue(
            "the reduced pass must be disclosed to the user",
            text.contains("R.string.research_keyless_only"),
        )
    }
}

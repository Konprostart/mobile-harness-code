package com.mobileharness.code.runtime

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Structural guards for the Antigravity CLI upgrade path.
 *
 * These pin the parts a refactor could quietly drop without breaking compilation:
 *
 * * the release is fetched from the pinned URL and checked against its SHA-512;
 * * the offline bundle keeps working (it is the only way to install on a phone with no network)
 *   while still reporting the version it really contains, so the upgrade stays visible;
 * * a staged binary must report the exact requested version before it replaces a working one;
 * * a cached model list is refreshed after an upgrade and dropped when the account changes.
 */
class AntigravityUpdateWiringTest {

    private fun projectFile(relative: String): File? {
        val roots = listOf(File("."), File(".."), File("../.."))
        return roots.map { File(it, relative) }.firstOrNull { it.isFile }
    }

    private fun installerSource(): String? = projectFile(
        "app/src/main/java/com/mobileharness/code/runtime/RuntimeInstaller.kt",
    )?.readText()

    private fun viewModelSource(): String? = projectFile(
        "app/src/main/java/com/mobileharness/code/ui/MainViewModel.kt",
    )?.readText()

    private fun preferencesSource(): String? = projectFile(
        "app/src/main/java/com/mobileharness/code/data/AppPreferences.kt",
    )?.readText()

    // --- pinned, verified release ------------------------------------------------------------

    @Test
    fun `the upgrade is pinned to the verified ARM64 release`() {
        val source = installerSource() ?: return
        assertTrue(source.contains("AGY_MINIMUM_VERSION = \"1.5.20\""))
        assertTrue(source.contains("antigravity-cli/1.5.20-6722198040346624/linux-arm/cli_linux_arm64.tar.gz"))
        assertTrue(
            source.contains(
                "03b1ead36217ab57eb10ab7ddeb2957133da12011b8b579786419a35c51a94757a66240af2cbd0e6de20a29020f9c8447d46baf8e812330f3f351e247f3755df",
            ),
        )
    }

    @Test
    fun `the download is checked with SHA-512`() {
        val source = installerSource() ?: return
        assertTrue(source.contains("downloadVerified("))
        assertTrue(source.contains("algorithm = \"SHA-512\""))
        // The expected digest and size travel with the release, not with the response.
        assertTrue(source.contains("expectedBytes = AGY_RELEASE_BYTES"))
    }

    @Test
    fun `the staged binary must report the exact requested version`() {
        val source = installerSource() ?: return
        // Verifying the running install would pass even after a partial swap, so the staged
        // binary is executed from its temporary name before the rename.
        assertTrue(source.contains("val stagedGuestPath ="))
        assertTrue(source.contains("reported.lineSequence().any { it.trim() == version }"))
    }

    @Test
    fun `upgrades are serialised so two paths cannot stage the same binary`() {
        val source = installerSource() ?: return
        assertTrue(source.contains("private val agyInstallMutex = Mutex()"))
        assertTrue(source.contains("agyInstallMutex.withLock"))
    }

    // --- offline installation is preserved ---------------------------------------------------

    @Test
    fun `the offline bundle is still installed and still referenced`() {
        val source = installerSource() ?: return
        assertTrue(source.contains("pocketdev-agy-arm64-2026.09.1.tar.zst"))
        assertTrue(source.contains("a659ab9188956fc4721ca86fb21b5118e0e489f47a5e02ae6b4f2fb423659d78"))
        assertTrue(source.contains("forceEmbedded = true"))
    }

    @Test
    fun `an offline install records the version the bundle really contains`() {
        val source = installerSource() ?: return
        // Writing the newer floor here would hide the pending upgrade forever.
        assertTrue(source.contains("agyMarker.writeText(AGY_BUNDLED_VERSION)"))
        assertFalse(source.contains("agyMarker.writeText(AGY_VERSION)"))
    }

    // --- the upgrade is offered even when the manifest is unreachable ------------------------

    @Test
    fun `a below-minimum install is always offered the pinned release`() {
        val source = installerSource() ?: return
        assertTrue(source.contains("internal fun requiredAntigravityUpdate()"))
        assertTrue(source.contains("?.takeIf { it.matches(AGY_VERSION_PATTERN) && !isBelowAntigravityMinimum(it) }"))
        assertTrue(source.contains("?: AGY_MINIMUM_VERSION"))
    }

    @Test
    fun `the view model surfaces required upgrades without a network check`() {
        val source = viewModelSource() ?: return
        assertTrue(source.contains("installer.requiredAntigravityUpdate()"))
        assertTrue(source.contains("agentUpdates = requiredAgentUpdates()"))
    }

    // --- model cache -------------------------------------------------------------------------

    @Test
    fun `the model list is cached and restored`() {
        val prefs = preferencesSource() ?: return
        assertTrue(prefs.contains("agent_antigravity_models"))
        assertTrue(prefs.contains("agent_antigravity_models_refreshed"))
        val vm = viewModelSource() ?: return
        assertTrue(vm.contains("antigravityModels = preferences.antigravityModels"))
        assertTrue(vm.contains("preferences.antigravityModels = models"))
    }

    @Test
    fun `the model list is refreshed after a successful upgrade`() {
        val source = viewModelSource() ?: return
        assertTrue(source.contains("if (result.isSuccess && kind == AgentKind.ANTIGRAVITY)"))
        assertTrue(source.contains("refreshAntigravityModels(quiet = true)"))
    }

    @Test
    fun `the model cache is dropped on sign-out and on account change`() {
        val source = viewModelSource() ?: return
        assertTrue(source.contains("private fun clearAntigravityModelCache()"))
        assertTrue(source.contains("if (auth.status == AntigravityAuthStatus.SIGNED_OUT || accountChanged)"))
        assertTrue(source.contains("preferences.antigravityModels = emptyList()"))
    }

    @Test
    fun `signing out no longer wipes the account on a stale auth line`() {
        val source = viewModelSource() ?: return
        // Loose matching on "authentication" was what turned a quota error into a sign-out loop.
        assertTrue(source.contains("event.reason.contains(ANTIGRAVITY_SIGN_IN_MESSAGE, ignoreCase = true)"))
        assertFalse(source.contains("event.reason.contains(\"sign-in\", true)"))
    }
}

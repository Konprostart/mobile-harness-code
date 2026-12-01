package com.mobileharness.code.runtime

import java.io.File
import java.nio.file.Files
import java.nio.file.attribute.PosixFilePermission
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * B4: a private signing key must never sit in the Git workspace, and the temporary copy used while
 * `apksigner` runs has to disappear again on success, failure and cancellation.
 */
class ReleaseKeystoreStagingTest {

    private fun tempDir(prefix: String): File =
        File(System.getProperty("java.io.tmpdir"), "release-staging-$prefix-${System.nanoTime()}")
            .also { it.mkdirs() }

    /** A rootfs-shaped directory plus a workspace-shaped Git repository next to it. */
    private fun fixture(): Pair<File, File> {
        val base = tempDir("root")
        val rootfs = File(base, "rootfs").apply { mkdirs() }
        val workspace = File(base, "workspace").apply { mkdirs() }
        File(workspace, ".git").mkdirs()
        return rootfs to workspace
    }

    private fun keystore(dir: File, name: String = "release.jks"): File =
        File(dir, name).apply { writeBytes(ByteArray(2048) { (it % 251).toByte() }) }

    @Test
    fun `staged keystore lives outside the workspace and is deleted on close`() {
        val (rootfs, workspace) = fixture()
        val source = keystore(tempDir("source"))

        val staged = ReleaseKeystoreStaging.stage(rootfs, source)
        assertTrue("staged copy must exist while the pipeline runs", staged.hostFile.isFile)
        assertTrue("staged copy must not be inside the Git workspace", !staged.hostFile.absolutePath.startsWith(workspace.absolutePath))
        assertTrue(staged.guestPath.startsWith(ReleaseKeystoreStaging.GUEST_BASE))
        assertEquals(ReleaseKeystoreStaging.FILE_NAME, staged.hostFile.name)

        staged.close()
        assertFalse("staged copy must be gone after close", staged.hostFile.exists())
        assertFalse("staging directory must be gone after close", staged.stagingDir.exists())
        // The base directory itself is not a secret and is reused by the next run.
        assertTrue(ReleaseKeystoreStaging.baseDir(rootfs).isDirectory)
    }

    @Test
    fun `staged keystore is removed when the pipeline fails or is cancelled`() {
        val (rootfs, _) = fixture()
        val source = keystore(tempDir("source-fail"))
        var seen: File? = null

        try {
            ReleaseKeystoreStaging.stage(rootfs, source).use { staged ->
                seen = staged.hostFile
                assertTrue(seen!!.isFile)
                throw IllegalStateException("build failed mid-pipeline")
            }
        } catch (_: IllegalStateException) {
            // expected
        }

        assertFalse("cleanup must run in finally, not only on success", seen!!.exists())
    }

    @Test
    fun `staged keystore is owner only`() {
        val (rootfs, _) = fixture()
        val source = keystore(tempDir("source-perm"))
        ReleaseKeystoreStaging.stage(rootfs, source).use { staged ->
            val permissions = runCatching {
                Files.getPosixFilePermissions(staged.hostFile.toPath())
            }.getOrNull() ?: return@use
            assertFalse("group must not read the keystore", PosixFilePermission.GROUP_READ in permissions)
            assertFalse("others must not read the keystore", PosixFilePermission.OTHERS_READ in permissions)
            assertTrue("owner must read the keystore", PosixFilePermission.OWNER_READ in permissions)
        }
    }

    @Test
    fun `stale staging directories from a killed process are purged`() {
        val (rootfs, _) = fixture()
        val base = ReleaseKeystoreStaging.baseDir(rootfs).apply { mkdirs() }
        val stale = File(base, "dead-beef").apply { mkdirs() }
        File(stale, ReleaseKeystoreStaging.FILE_NAME).writeBytes(ByteArray(16))

        assertEquals(1, ReleaseKeystoreStaging.purgeStale(rootfs))
        assertFalse(stale.exists())
    }

    @Test
    fun `workspace guard recognises private keystores and release staging paths`() {
        listOf(
            "upload-keystore.jks",
            ".release/upload-keystore.jks",
            "app/release/keys.p12",
            "keys/release.keystore",
            "cert.pfx",
            ".mh-release-keys/abc/upload-keystore.jks",
        ).forEach { path ->
            assertTrue("$path must be treated as a private keystore", ReleaseWorkspaceGuard.isPrivateKeystorePath(path))
        }
        listOf("README.md", "app/build.gradle.kts", ".release-output/signed.apk", "src/main/AndroidManifest.xml")
            .forEach { path ->
                assertFalse("$path must not be treated as a private keystore", ReleaseWorkspaceGuard.isPrivateKeystorePath(path))
            }
    }

    @Test
    fun `legacy staged keystores left in the workspace are purged`() {
        val workspace = tempDir("legacy-workspace")
        val legacy = File(workspace, ".release").apply { mkdirs() }
        val keystore = File(legacy, "upload-keystore.jks").apply { writeBytes(ByteArray(64)) }
        val readme = File(workspace, "README.md").apply { writeText("keep me") }

        assertEquals(1, ReleaseWorkspaceGuard.purgeLegacyStagedKeystores(workspace))
        assertFalse(keystore.exists())
        assertTrue("unrelated files must be untouched", readme.exists())
    }

    @Test
    fun `generated gitignore covers keystore artefacts`() {
        val entries = ReleaseWorkspaceGuard.GITIGNORE_ENTRIES.lines()
        listOf(".mh-release-keys/", ".release/", "*.jks", "*.keystore", "*.p12").forEach { expected ->
            assertTrue("gitignore must contain $expected", entries.any { it.trim() == expected })
        }
    }
}

package com.mobileharness.code.runtime

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * B4 / staging-path verification.
 *
 * The guest only sees the rootfs plus explicit `-b` bind mounts, so an Android host path
 * (`/data/user/0/<pkg>/files/release/key.jks`) and a guest path (`/workspace/...`, `/root/...`) are
 * different namespaces. Deciding "already a guest path" with `startsWith("/")` is always true for
 * host paths and silently skipped staging, which handed `apksigner` a path that does not exist
 * inside the guest. [ReleaseKeystorePlacement] decides on observable facts instead.
 */
class ReleaseKeystorePlacementTest {

    private fun tempDir(prefix: String): File =
        File(System.getProperty("java.io.tmpdir"), "release-placement-$prefix-${System.nanoTime()}")
            .also { it.mkdirs() }

    @Test
    fun `an existing host keystore is staged even though it is an absolute path`() {
        val host = File(tempDir("host"), "release.jks").apply { writeBytes(ByteArray(64) { it.toByte() }) }
        val placement = ReleaseKeystorePlacement.resolve(host.absolutePath)
        assertTrue("absolute host paths must still be staged", placement is KeystorePlacement.Stage)
        assertEquals(host, (placement as KeystorePlacement.Stage).hostFile)
    }

    @Test
    fun `guest workspace paths are passed through untouched`() {
        assertEquals(
            KeystorePlacement.AlreadyGuest,
            ReleaseKeystorePlacement.resolve("/workspace/.release/upload-keystore.jks"),
        )
    }

    @Test
    fun `the staging directory itself is recognised as an already-guest path`() {
        // Re-running the pipeline with the staged path must not stage the staged file again.
        assertEquals(
            KeystorePlacement.AlreadyGuest,
            ReleaseKeystorePlacement.resolve("${ReleaseKeystoreStaging.GUEST_BASE}/0123456789abcdef/upload-keystore.jks"),
        )
    }

    @Test
    fun `an unresolvable path is reported instead of being guessed`() {
        assertEquals(
            KeystorePlacement.Unresolved,
            ReleaseKeystorePlacement.resolve("/data/user/0/com.mobileharness.code/files/release/missing.jks"),
        )
        assertEquals(KeystorePlacement.Unresolved, ReleaseKeystorePlacement.resolve(""))
        assertEquals(KeystorePlacement.Unresolved, ReleaseKeystorePlacement.resolve("relative/key.jks"))
    }

    @Test
    fun `guest path of a staged keystore maps exactly onto its host file`() {
        val base = tempDir("map")
        val rootfs = File(base, "rootfs").apply { mkdirs() }
        val source = File(tempDir("map-src"), "release.jks").apply { writeBytes(ByteArray(128) { it.toByte() }) }

        ReleaseKeystoreStaging.stage(rootfs, source).use { staged ->
            // This is exactly how RuntimeInstaller builds the proot command: `-r <rootfs>` with no
            // bind over /root, so guest `/root/...` is `<rootfs>/root/...` on the host.
            assertEquals(staged.hostFile, File(rootfs, staged.guestPath.removePrefix("/")))
            assertTrue(staged.guestPath.startsWith("/root/${ReleaseKeystoreStaging.BASE_DIR}/"))
            assertTrue(staged.hostFile.absolutePath.startsWith(File(rootfs, "root").absolutePath))
        }
    }

    @Test
    fun `staging fails closed when the rootfs is not writable and leaves nothing behind`() {
        val base = tempDir("ro")
        val rootfs = File(base, "rootfs").apply { mkdirs() }
        // A regular file where the rootfs expects its `root` directory: mkdirs can never succeed.
        File(rootfs, "root").writeText("not a directory")
        val source = File(tempDir("ro-src"), "release.jks").apply { writeBytes(ByteArray(64) { it.toByte() }) }

        val failure = runCatching { ReleaseKeystoreStaging.stage(rootfs, source) }
        assertTrue("staging must throw instead of pretending to succeed", failure.isFailure)
        assertNotNull(failure.exceptionOrNull())
        assertEquals("the source keystore must not be modified", 64, source.readBytes().size)
        assertEquals(
            "no stray staging directory may survive a failed stage",
            listOf("root"),
            rootfs.listFiles().orEmpty().map { it.name }.sorted(),
        )
    }

    @Test
    fun `purgeStale removes leftovers but keeps the reusable base directory`() {
        val base = tempDir("purge")
        val rootfs = File(base, "rootfs").apply { mkdirs() }
        val stagingBase = ReleaseKeystoreStaging.baseDir(rootfs).apply { mkdirs() }
        val staleDir = File(stagingBase, "abcdef0123456789").apply { mkdirs() }
        File(staleDir, ReleaseKeystoreStaging.FILE_NAME).writeBytes(ByteArray(32))

        assertEquals(1, ReleaseKeystoreStaging.purgeStale(rootfs))
        assertFalse(staleDir.exists())
        assertTrue(ReleaseKeystoreStaging.baseDir(rootfs).isDirectory)
        // Purging twice is harmless.
        assertEquals(0, ReleaseKeystoreStaging.purgeStale(rootfs))
    }

    /**
     * Source guard: the staged key must always be removed, including on failure and cancellation,
     * and the staging decision must not regress to "any absolute path is a guest path".
     */
    @Test
    fun `the pipeline cleans the staged keystore in a finally block and never guesses by prefix`() {
        val roots = listOf(
            File("src/main/java/com/mobileharness/code/runtime"),
            File("app/src/main/java/com/mobileharness/code/runtime"),
        )
        val dir = roots.firstOrNull { it.isDirectory }
        org.junit.Assume.assumeTrue("runtime sources are not reachable from this working directory", dir != null)
        val text = File(dir, "ReleasePipelineRunner.kt").readText()
        val body = bodyOf(text, "fun runProjectRelease(")
        assertNotNull("runProjectRelease must still exist", body)
        assertTrue("staged cleanup must run from a finally block", body!!.contains("finally {"))
        assertTrue("staged cleanup must be called", body.contains("staged?.cleanup()"))
        assertFalse(
            "staging must not be decided by a leading slash (always true for host paths)",
            body.contains("keystorePath.startsWith(\"/\")"),
        )
    }

    /** Source text of a `fun` body, found by brace matching from the declaration. */
    private fun bodyOf(text: String, signature: String): String? {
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
}

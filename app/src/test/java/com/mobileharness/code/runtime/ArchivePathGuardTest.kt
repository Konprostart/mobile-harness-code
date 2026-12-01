package com.mobileharness.code.runtime

import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull

import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * The runtime installer unpacks rootfs, Node.js and stack overlays from tar
 * archives into app-private storage. Before [ArchivePathGuard] existed, tar
 * symlink targets were passed to `Os.symlink` verbatim, so an archive could
 * create a link that leaves the extraction root and then write **through** it.
 *
 * These tests pin the containment rules from both directions: hostile archives
 * must be rejected, and the legitimate links that a real Ubuntu rootfs or the
 * official Node.js tarball contains must survive untouched (or be rewritten to
 * the equivalent in-root link) so installation still works.
 */
class ArchivePathGuardTest {

    @get:Rule
    val temp = TemporaryFolder()

    private fun root(): File = temp.newFolder("rootfs")

    // --- legitimate archives keep working -----------------------------------

    @Test
    fun ordinaryRelativeTargetIsStoredVerbatim() {
        val root = root()
        val link = File(root, "usr/local/bin/npm").apply { parentFile!!.mkdirs() }

        val target = ArchivePathGuard.safeSymlinkTarget(root, link, "../lib/nodejs/bin/npm")

        assertEquals(
            "A relative link inside the root must be stored byte-for-byte",
            "../lib/nodejs/bin/npm",
            target,
        )
    }

    @Test
    fun ubuntuStyleTopLevelLinkIsStoredVerbatim() {
        val root = root()
        val link = File(root, "bin")

        val target = ArchivePathGuard.safeSymlinkTarget(root, link, "usr/bin")

        assertEquals("usr/bin", target)
    }

    @Test
    fun relativeTargetThatTraversesButStaysInsideIsKept() {
        val root = root()
        val link = File(root, "usr/bin/python3.8").apply { parentFile!!.mkdirs() }

        val target = ArchivePathGuard.safeSymlinkTarget(root, link, "../../etc/alternatives/python3")

        assertEquals("../../etc/alternatives/python3", target)
    }

    @Test
    fun guestAbsoluteTargetIsRewrittenAndStillResolvesInsideTheRoot() {
        val root = root()
        // A real Ubuntu rootfs link: /usr/bin/awk -> /etc/alternatives/awk
        File(root, "etc/alternatives").mkdirs()
        File(root, "etc/alternatives/awk").writeText("gawk")
        File(root, "usr/bin").mkdirs()
        val link = File(root, "usr/bin/awk")

        val target = ArchivePathGuard.safeSymlinkTarget(root, link, "/etc/alternatives/awk")

        assertFalse(
            "An absolute target must never be created verbatim on the host",
            target.startsWith('/'),
        )
        Files.createSymbolicLink(link.toPath(), File(target).toPath())
        assertEquals(
            "The rewritten link must resolve to the same guest path",
            File(root, "etc/alternatives/awk").canonicalPath,
            link.canonicalPath,
        )
        assertTrue("The guest still reads the file through the link", link.readText() == "gawk")
    }

    @Test
    fun absoluteTargetForTopLevelLinkStaysInsideTheRoot() {
        val root = root()
        File(root, "etc").mkdirs()
        File(root, "etc/hostname").writeText("guest")
        val link = File(root, "hostname")

        val target = ArchivePathGuard.safeSymlinkTarget(root, link, "/etc/hostname")

        assertEquals("etc/hostname", target)
        Files.createSymbolicLink(link.toPath(), File(target).toPath())
        assertEquals(File(root, "etc/hostname").canonicalPath, link.canonicalPath)
    }

    @Test
    fun absoluteTargetIsMappedIntoTheRootForBinLinks() {
        val root = root()
        val link = File(root, "usr/bin/env").apply { parentFile!!.mkdirs() }

        val target = ArchivePathGuard.safeSymlinkTarget(root, link, "/usr/bin/coreutils")

        assertFalse(target.startsWith('/'))
        assertEquals(
            File(root, "usr/bin/coreutils").canonicalPath,
            File(link.parentFile, target).canonicalPath,
        )
    }

    // --- hostile archives are rejected --------------------------------------

    @Test
    fun relativeTargetEscapingTheRootIsRejected() {
        val root = root()
        val link = File(root, "bin").apply { mkdirs() }
        val hostile = File(root, "bin/escape").apply { parentFile!!.mkdirs() }

        try {
            ArchivePathGuard.safeSymlinkTarget(root, hostile, "../../../shared_prefs/x.xml")
            fail("A symlink escaping the extraction root must be rejected")
        } catch (expected: IllegalArgumentException) {
            assertNotNull(expected.message)
        }
        assertFalse(
            "No link may be created for a rejected target",
            Files.isSymbolicLink(hostile.toPath()),
        )
    }

    @Test
    fun absoluteTargetWithTraversalIsRejected() {
        val root = root()

        try {
            ArchivePathGuard.safeSymlinkTarget(root, File(root, "escape"), "/../../shared_prefs/x.xml")
            fail("An absolute symlink escaping the extraction root must be rejected")
        } catch (expected: IllegalArgumentException) {
            assertNotNull(expected.message)
        }
    }

    @Test
    fun blankTargetIsRejected() {
        val root = root()

        try {
            ArchivePathGuard.safeSymlinkTarget(root, File(root, "link"), "   ")
            fail("A blank symlink target must be rejected")
        } catch (expected: IllegalArgumentException) {
            assertNotNull(expected.message)
        }
    }

    @Test
    fun nulByteInTargetIsRejected() {
        val root = root()
        val link = File(root, "usr/bin/evil").apply { parentFile!!.mkdirs() }

        try {
            ArchivePathGuard.safeSymlinkTarget(root, link, "/usr/bin/\u0000evil")
            fail("A symlink target containing a NUL byte must be rejected")
        } catch (expected: IllegalArgumentException) {
            assertNotNull(expected.message)
        }
    }

    // --- the write-through escape -------------------------------------------

    @Test
    fun clearingALinkPreventsWritingThroughItOutsideTheRoot() {
        val root = root()
        val outside = temp.newFile("host-secret.txt").apply { writeText("original") }
        // Hostile archive: link inside the root that points at a device file...
        val link = File(root, "redir")
        Files.createSymbolicLink(link.toPath(), outside.toPath())
        assertTrue(Files.isSymbolicLink(link.toPath()))

        // ...followed by a regular-file entry with the same name.
        val removed = ArchivePathGuard.clearSymlink(link)

        assertTrue("The pre-existing link must be removed", removed)
        assertFalse(Files.isSymbolicLink(link.toPath()))
        link.writeText("attacker-controlled")
        assertEquals(
            "The file outside the root must never be modified",
            "original",
            outside.readText(),
        )
        assertEquals("attacker-controlled", link.readText())
    }

    @Test
    fun clearingALinkLeavesRegularFilesAndDirectoriesIntact() {
        val root = root()
        val regular = File(root, "usr/bin/bash").apply {
            parentFile!!.mkdirs()
            writeText("binary")
        }
        val directory = File(root, "etc").apply { mkdirs() }

        assertFalse(ArchivePathGuard.clearSymlink(regular))
        assertFalse(ArchivePathGuard.clearSymlink(directory))
        assertEquals("binary", regular.readText())
        assertTrue(directory.isDirectory)
    }

    @Test
    fun clearingAMissingPathIsANoOp() {
        val root = root()

        assertFalse(ArchivePathGuard.clearSymlink(File(root, "does-not-exist")))
    }
}

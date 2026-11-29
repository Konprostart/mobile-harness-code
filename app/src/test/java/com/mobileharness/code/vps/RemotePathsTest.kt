package com.mobileharness.code.vps

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RemotePathsTest {

    @Test
    fun normalizeRootAcceptsAbsolutePosixPaths() {
        assertEquals("/srv/app", RemotePaths.normalizeRoot("/srv/app"))
        assertEquals("/srv/app", RemotePaths.normalizeRoot("  /srv//app/  "))
        assertEquals("/srv/app", RemotePaths.normalizeRoot("/srv/./app"))
        assertEquals("/root", RemotePaths.normalizeRoot("/root"))
    }

    @Test
    fun normalizeRootRejectsUnsafeRoots() {
        assertNull(RemotePaths.normalizeRoot(""))
        assertNull(RemotePaths.normalizeRoot("/"))                 // whole server is not a workspace
        assertNull(RemotePaths.normalizeRoot("srv/app"))           // relative
        assertNull(RemotePaths.normalizeRoot("/srv/../etc"))       // traversal
        assertNull(RemotePaths.normalizeRoot("/srv/app\nrm -rf"))  // control char
        assertNull(RemotePaths.normalizeRoot("/" + "a".repeat(RemotePaths.MAX_PATH_CHARS)))
    }

    @Test
    fun normalizeRelativeCollapsesAndResolvesSegments() {
        assertEquals("", RemotePaths.normalizeRelative(""))
        assertEquals("a/b", RemotePaths.normalizeRelative("a//b"))
        assertEquals("a/b", RemotePaths.normalizeRelative("./a/./b"))
        assertEquals("b", RemotePaths.normalizeRelative("a/../b"))
        assertEquals("a b/c", RemotePaths.normalizeRelative("a b/c"))
    }

    @Test
    fun normalizeRelativeRejectsEscapesAndAbsolutePaths() {
        assertNull(RemotePaths.normalizeRelative("/etc/passwd"))
        assertNull(RemotePaths.normalizeRelative("../etc"))
        assertNull(RemotePaths.normalizeRelative("a/../../b"))
        assertNull(RemotePaths.normalizeRelative("a\u0000b"))
        assertNull(RemotePaths.normalizeRelative("a\nb"))
    }

    @Test
    fun resolveJoinsAndConfines() {
        val ok = RemotePaths.resolve("/srv/app", "src/main.kt")
        assertTrue(ok is RemotePaths.Verdict.Ok)
        assertEquals("/srv/app/src/main.kt", (ok as RemotePaths.Verdict.Ok).absolute)

        val rootItself = RemotePaths.resolve("/srv/app", "")
        assertEquals("/srv/app", (rootItself as RemotePaths.Verdict.Ok).absolute)

        assertTrue(RemotePaths.resolve("/srv/app", "../../etc/passwd") is RemotePaths.Verdict.Denied)
        assertTrue(RemotePaths.resolve("/srv/app", "/etc/passwd") is RemotePaths.Verdict.Denied)
        assertTrue(RemotePaths.resolve("/", "etc/passwd") is RemotePaths.Verdict.Denied)
    }

    @Test
    fun isWithinIsPrefixAware() {
        assertTrue(RemotePaths.isWithin("/srv/app", "/srv/app"))
        assertTrue(RemotePaths.isWithin("/srv/app", "/srv/app/src"))
        assertTrue(RemotePaths.isWithin("/srv/app", "/srv/app/./src/../lib"))
        // "/srv/app2" must never count as being inside "/srv/app".
        assertFalse(RemotePaths.isWithin("/srv/app", "/srv/app2"))
        assertFalse(RemotePaths.isWithin("/srv/app", "/etc"))
        assertFalse(RemotePaths.isWithin("/srv/app", "relative/path"))
    }

    @Test
    fun parentAndName() {
        assertEquals("/srv", RemotePaths.parent("/srv/app"))
        assertEquals("/", RemotePaths.parent("/srv"))
        assertEquals("app", RemotePaths.name("/srv/app"))
        assertEquals("srv", RemotePaths.name("/srv/"))
    }
}

package com.mobileharness.code.vps

import java.io.File
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class RemoteFileSystemHandleTest {

    @get:Rule
    val temp = TemporaryFolder()

    private fun newFs(root: String = "/srv/app"): Pair<FakeSftpSession, RemoteFileSystemHandle> {
        val session = FakeSftpSession()
        session.addDirectory(root)
        session.addFile("$root/README.md", "hello".toByteArray())
        session.addDirectory("$root/src")
        session.addFile("$root/src/Main.kt", "fun main() {}".toByteArray())
        session.addDirectory("/etc")
        session.addFile("/etc/passwd", "root:x:0:0".toByteArray())
        return session to RemoteFileSystemHandle(session, root, "profile-1")
    }

    @Test
    fun listsAndReadsInsideRoot() {
        val (_, fs) = newFs()
        val entries = fs.list("")
        assertEquals(listOf("src", "README.md"), entries.map { it.name })
        assertEquals("hello", fs.readText("README.md"))
        assertEquals("fun main() {}", fs.readText("src/Main.kt"))
        assertTrue(fs.isRemote)
        assertEquals("/srv/app", fs.root)
    }

    @Test
    fun writesCreatesParentsAndStats() {
        val (session, fs) = newFs()
        fs.writeText("new/dir/file.txt", "payload")
        assertEquals("payload", fs.readText("new/dir/file.txt"))
        val stat = fs.stat("new/dir/file.txt")
        assertEquals("file.txt", stat!!.name)
        assertFalse(stat.isDirectory)
        assertTrue(stat.sizeBytes > 0)
        assertNotNull(session.readFile("/srv/app/new/dir/file.txt"))
    }

    @Test
    fun mkdirRenameAndDelete() {
        val (_, fs) = newFs()
        fs.mkdir("tmp")
        assertTrue(fs.stat("tmp")!!.isDirectory)
        fs.rename("README.md", "tmp/README.md")
        assertFalse(fs.exists("README.md"))
        assertEquals("hello", fs.readText("tmp/README.md"))

        assertTrue(fs.delete("tmp/README.md"))
        assertFalse(fs.delete("tmp/README.md"))
        assertTrue(fs.delete("tmp"))
        assertFalse(fs.exists("tmp"))
    }

    @Test
    fun recursiveDeleteNestedTree() {
        val (_, fs) = newFs()
        fs.writeText("build/out/app.txt", "a")
        fs.writeText("build/out/deep/log.txt", "b")
        assertTrue(fs.deleteRecursive("build"))
        assertFalse(fs.exists("build"))
    }

    @Test
    fun absolutePathsAndTraversalAreRejected() {
        val (_, fs) = newFs()
        assertDenied { fs.readText("/etc/passwd") }
        assertDenied { fs.readText("../etc/passwd") }
        assertDenied { fs.writeText("../../etc/passwd", "x") }
        assertDenied { fs.list("/etc") }
        assertDenied { fs.delete("../../../etc") }
    }

    @Test
    fun symlinkOutOfRootIsRejectedBothForReadAndWrite() {
        val (session, fs) = newFs()
        session.addSymlink("/srv/app/escape", "/etc")
        session.addSymlink("/srv/app/evil.txt", "/etc/passwd")

        // Reading through a symlinked file outside the root must fail.
        assertDenied { fs.readText("evil.txt") }
        // Writing through a symlinked directory outside the root must fail.
        assertDenied { fs.writeText("escape/added.txt", "x") }
        // The file must not exist on the "server" side.
        assertNull(session.readFile("/etc/added.txt"))
    }

    @Test
    fun symlinkInsideRootIsAllowed() {
        val (session, fs) = newFs()
        session.addSymlink("/srv/app/link", "/srv/app/src")
        assertEquals("fun main() {}", fs.readText("link/Main.kt"))
    }

    @Test
    fun deletingSymlinkRemovesLinkNotTarget() {
        val (session, fs) = newFs()
        session.addSymlink("/srv/app/escape", "/etc")
        assertTrue(fs.delete("escape"))
        assertNull(session.lstat("/srv/app/escape"))
        assertNotNull(session.stat("/etc/passwd"))
    }

    @Test
    fun missingRootFailsClosed() {
        val session = FakeSftpSession()
        var failed = false
        try {
            RemoteFileSystemHandle(session, "/does/not/exist", "p").list("")
        } catch (t: FsException) {
            failed = true
        }
        assertTrue(failed)
    }

    @Test
    fun invalidRootIsRejectedAtConstruction() {
        val session = FakeSftpSession()
        assertDenied { RemoteFileSystemHandle(session, "relative/path", "p") }
        assertDenied { RemoteFileSystemHandle(session, "/", "p") }
    }

    @Test
    fun binaryRoundTripAndCaps() {
        val (_, fs) = newFs()
        val binary = ByteArray(2048) { (it % 256).toByte() }
        fs.writeBytes("blob.bin", binary)
        assertArrayEquals(binary, fs.readBytes("blob.bin"))

        val tooBig = ByteArray(FileSystemHandle.MAX_WRITE_BYTES + 1)
        assertDenied { fs.writeBytes("too-big.bin", tooBig) }
    }

    @Test
    fun largeUploadAndDownloadStreamThrough() {
        val (session, fs) = newFs()
        val large = ByteArray(700 * 1024) { (it % 240).toByte() }
        val source = temp.newFile("apk.bin").apply { writeBytes(large) }
        assertEquals(large.size.toLong(), fs.uploadFrom("artifacts/app.apk", source))
        assertArrayEquals(large, session.readFile("/srv/app/artifacts/app.apk"))

        val target = File(temp.root, "pulled.apk")
        assertEquals(large.size.toLong(), fs.downloadTo("artifacts/app.apk", target))
        assertArrayEquals(large, target.readBytes())
    }

    @Test
    fun writeFailureSurfacesAsException() {
        val (session, fs) = newFs()
        session.failNextWrite = true
        var failed = false
        try {
            fs.writeText("broken.txt", "x")
        } catch (t: Throwable) {
            failed = true
        }
        assertTrue(failed)
    }

    @Test
    fun closedSessionRejectsFurtherUse() {
        val (session, fs) = newFs()
        fs.closeQuietly()
        assertTrue(session.closed)
        assertDenied { fs.readText("README.md") }
    }

    @Test
    fun writesAreConfinedWhenParentIsSymlinkThatStaysInsideRoot() {
        val (session, fs) = newFs()
        session.addSymlink("/srv/app/inner", "/srv/app/src")
        fs.writeText("inner/added.kt", "// ok")
        assertNotNull(session.readFile("/srv/app/src/added.kt"))
    }

    private fun assertDenied(block: () -> Unit) {
        try {
            block()
        } catch (t: FsException) {
            return
        } catch (t: Throwable) {
            throw AssertionError("Expected FsException but got $t", t)
        }
        throw AssertionError("Expected FsException to be thrown")
    }

    private fun assertNotNull(value: Any?) {
        if (value == null) throw AssertionError("Expected a non-null value")
    }
}

package com.mobileharness.code.vps

import java.io.File
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class LocalFileSystemHandleTest {

    @get:Rule
    val temp = TemporaryFolder()

    private fun handle(): LocalFileSystemHandle {
        val root = temp.newFolder("workspace")
        return LocalFileSystemHandle(root)
    }

    @Test
    fun writeReadAndStat() {
        val fs = handle()
        fs.writeText("src/main.kt", "fun main() = Unit")
        assertEquals("fun main() = Unit", fs.readText("src/main.kt"))

        val stat = fs.stat("src/main.kt")
        assertNotNull(stat)
        assertEquals("main.kt", stat!!.name)
        assertFalse(stat.isDirectory)
        assertTrue(stat.sizeBytes > 0)
        assertTrue(fs.exists("src/main.kt"))
        assertNull(fs.stat("missing.txt"))
    }

    @Test
    fun listSortsDirectoriesFirst() {
        val fs = handle()
        fs.writeText("b.txt", "b")
        fs.mkdir("a-dir")
        fs.writeText("a-dir/x.txt", "x")
        val entries = fs.list("")
        assertEquals(listOf("a-dir", "b.txt"), entries.map { it.name })
        assertTrue(entries.first().isDirectory)
    }

    @Test
    fun mkdirRenameAndDelete() {
        val fs = handle()
        fs.mkdir("dir/sub")
        assertTrue(fs.stat("dir/sub")!!.isDirectory)
        fs.writeText("dir/sub/file.txt", "v1")
        fs.rename("dir/sub/file.txt", "dir/sub/renamed.txt")
        assertFalse(fs.exists("dir/sub/file.txt"))
        assertEquals("v1", fs.readText("dir/sub/renamed.txt"))

        assertTrue(fs.delete("dir/sub/renamed.txt"))
        assertFalse(fs.delete("dir/sub/renamed.txt"))
        assertTrue(fs.deleteRecursive("dir"))
        assertFalse(fs.exists("dir"))
    }

    @Test
    fun absoluteAndTraversalPathsAreRejected() {
        val fs = handle()
        assertThrows<FsException> { fs.readText("/etc/passwd") }
        assertThrows<FsException> { fs.readText("../outside.txt") }
        assertThrows<FsException> { fs.writeText("a/../../outside.txt", "x") }
    }

    @Test
    fun binaryRoundTripAndLargeTransfer() {
        val fs = handle()
        val binary = ByteArray(1024) { (it % 256).toByte() }
        fs.writeBytes("blob.bin", binary)
        assertArrayEquals(binary, fs.readBytes("blob.bin"))

        val large = ByteArray(512 * 1024) { (it % 251).toByte() }
        val localFile = temp.newFile("big.bin").apply { writeBytes(large) }
        val uploaded = fs.uploadFrom("artifacts/big.bin", localFile)
        assertEquals(large.size.toLong(), uploaded)

        val target = File(temp.root, "downloaded.bin")
        val downloaded = fs.downloadTo("artifacts/big.bin", target)
        assertEquals(large.size.toLong(), downloaded)
        assertArrayEquals(large, target.readBytes())
    }

    @Test
    fun readIsCappedAtMaxReadBytes() {
        val fs = handle()
        val big = ByteArray(FileSystemHandle.MAX_READ_BYTES + 1024) { 'a'.code.toByte() }
        fs.writeBytes("big.txt", big)
        assertEquals(FileSystemHandle.MAX_READ_BYTES, fs.readBytes("big.txt").size)
    }

    @Test
    fun writeOverCapIsRejected() {
        val fs = handle()
        val tooBig = ByteArray(FileSystemHandle.MAX_WRITE_BYTES + 1)
        assertThrows<FsException> { fs.writeBytes("too-big.bin", tooBig) }
    }

    private inline fun <reified T : Throwable> assertThrows(block: () -> Unit) {
        try {
            block()
        } catch (t: Throwable) {
            if (t is T) return
            throw AssertionError("Expected ${T::class.java.simpleName} but got $t", t)
        }
        throw AssertionError("Expected ${T::class.java.simpleName} to be thrown")
    }
}

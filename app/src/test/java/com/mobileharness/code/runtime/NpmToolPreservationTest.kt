package com.mobileharness.code.runtime

import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * `/usr/local/lib/nodejs` is both the Node.js installation and the npm global
 * prefix. These tests pin that replacing Node.js keeps the globally installed
 * tools and never deletes the only copy of them.
 */
class NpmToolPreservationTest {

    @Test
    fun mergeKeepsGlobalToolsAndNeverOverwritesNewNodeFiles() {
        withTempDir { root ->
            val preserved = File(root, "nodejs")
            val fresh = File(root, "nodejs.fresh")
            createUserTools(preserved)
            createFreshNode(fresh)

            NpmToolPreservation.merge(preserved, fresh)

            // User packages survive, including scoped packages and npm bookkeeping.
            assertEquals("typescript", File(fresh, "lib/node_modules/typescript/bin/tsc").readText())
            assertEquals("scoped-tool", File(fresh, "lib/node_modules/@scope/tool/index.js").readText())
            assertEquals("lock", File(fresh, "lib/node_modules/.package-lock.json").readText())

            // Global executables survive as symlinks pointing at the copied packages.
            assertTrue(Files.isSymbolicLink(File(fresh, "bin/claude").toPath()))
            assertEquals(
                "../lib/node_modules/@scope/tool/index.js",
                Files.readSymbolicLink(File(fresh, "bin/claude").toPath()).toString(),
            )
            assertTrue(Files.isSymbolicLink(File(fresh, "lib/node_modules/.bin/tsc").toPath()))
            assertEquals(
                "../typescript/bin/tsc",
                Files.readSymbolicLink(File(fresh, "lib/node_modules/.bin/tsc").toPath()).toString(),
            )

            // Files owned by the new Node.js release are never replaced.
            assertEquals("new-npm", File(fresh, "lib/node_modules/npm/package.json").readText())
            assertEquals("new-corepack", File(fresh, "lib/node_modules/corepack/package.json").readText())
            assertEquals("new-node", File(fresh, "bin/node").readText())
        }
    }

    @Test
    fun replacingNodeKeepsUserToolsAndRemovesThePreservedCopy() {
        withTempDir { root ->
            val nodeHome = File(root, "nodejs")
            createUserTools(nodeHome)
            File(nodeHome, "bin/node").apply { parentFile!!.mkdirs(); writeText("old-node") }

            NpmToolPreservation.replace(nodeHome) { staging -> createFreshNode(staging) }

            assertEquals(
                "scoped-tool",
                File(nodeHome, "lib/node_modules/@scope/tool/index.js").readText(),
            )
            assertTrue(Files.isSymbolicLink(File(nodeHome, "bin/claude").toPath()))
            assertEquals("new-node", File(nodeHome, "bin/node").readText())
            assertEquals("new-npm", File(nodeHome, "lib/node_modules/npm/package.json").readText())
            assertFalse(File(root, "nodejs.previous").exists())
            assertFalse(File(root, "nodejs.installing").exists())
        }
    }

    @Test
    fun interruptedReplacementRestoresToolsFromPreservedCopy() {
        withTempDir { root ->
            val nodeHome = File(root, "nodejs")
            val previous = File(root, "nodejs.previous")
            createFreshNode(nodeHome)
            createUserTools(previous)

            NpmToolPreservation.replace(nodeHome) { staging -> createFreshNode(staging) }

            assertEquals(
                "scoped-tool",
                File(nodeHome, "lib/node_modules/@scope/tool/index.js").readText(),
            )
            assertTrue(Files.isSymbolicLink(File(nodeHome, "bin/claude").toPath()))
            assertFalse(previous.exists())
        }
    }

    @Test
    fun failedRestorePutsThePreviousInstallationBack() {
        withTempDir { root ->
            val nodeHome = File(root, "nodejs")
            createUserTools(nodeHome)

            val failure = runCatching {
                NpmToolPreservation.replace(nodeHome) { staging ->
                    createFreshNode(staging)
                    // Force the merge to fail after the new tree was activated.
                    File(staging, "lib/node_modules").deleteRecursively()
                    File(staging, "lib/node_modules").writeText("not-a-directory")
                }
            }.exceptionOrNull()

            assertNotNull("Replacing Node.js must fail when old tools cannot be restored", failure)
            assertEquals(
                "scoped-tool",
                File(nodeHome, "lib/node_modules/@scope/tool/index.js").readText(),
            )
            assertTrue(Files.isSymbolicLink(File(nodeHome, "bin/claude").toPath()))
            assertFalse(File(root, "nodejs.previous").exists())
        }
    }

    @Test
    fun recoveryRestoresToolsAfterInterruptionBetweenActivationAndMerge() {
        withTempDir { root ->
            val nodeHome = File(root, "nodejs")
            val previous = File(root, "nodejs.previous")
            // The new Node.js was activated, but the old tools were not merged yet.
            createFreshNode(nodeHome)
            createUserTools(previous)
            // The pre-existing launcher still resolves, so the installer would
            // take its early return unless recovery runs first.
            File(root, "bin").mkdirs()
            Files.createSymbolicLink(
                File(root, "bin/node").toPath(),
                File("../nodejs/bin/node").toPath(),
            )
            assertTrue("The early-return guard would trigger", File(root, "bin/node").exists())

            NpmToolPreservation.recover(nodeHome)

            assertEquals(
                "scoped-tool",
                File(nodeHome, "lib/node_modules/@scope/tool/index.js").readText(),
            )
            assertTrue(Files.isSymbolicLink(File(nodeHome, "bin/claude").toPath()))
            assertEquals("new-node", File(nodeHome, "bin/node").readText())
            assertFalse("The preserved copy is removed only after the merge", previous.exists())
        }
    }

    @Test
    fun recoveryIsANoOpWithoutAPreservedCopy() {
        withTempDir { root ->
            val nodeHome = File(root, "nodejs")
            createFreshNode(nodeHome)

            NpmToolPreservation.recover(nodeHome)

            assertEquals("new-node", File(nodeHome, "bin/node").readText())
            assertFalse(File(root, "nodejs.previous").exists())
        }
    }

    @Test
    fun unreadablePreservedPackagesFailTheMergeInsteadOfDroppingTools() {
        withTempDir { root ->
            val preserved = File(root, "nodejs")
            val fresh = File(root, "nodejs.fresh")
            createUserTools(preserved)
            createFreshNode(fresh)

            val failure = runCatching {
                NpmToolPreservation.merge(preserved, fresh) { directory ->
                    if (directory.name == "node_modules") null else directory.listFiles()
                }
            }.exceptionOrNull()

            assertNotNull("A merge that cannot read the preserved tools must fail", failure)
            // The only copy of the tools is still there.
            assertEquals(
                "scoped-tool",
                File(preserved, "lib/node_modules/@scope/tool/index.js").readText(),
            )
            assertTrue(Files.isSymbolicLink(File(preserved, "bin/claude").toPath()))
        }
    }

    private fun createUserTools(nodeHome: File) {
        File(nodeHome, "lib/node_modules/typescript/bin/tsc").apply {
            parentFile!!.mkdirs()
            writeText("typescript")
        }
        File(nodeHome, "lib/node_modules/@scope/tool/index.js").apply {
            parentFile!!.mkdirs()
            writeText("scoped-tool")
        }
        File(nodeHome, "lib/node_modules/.package-lock.json").apply {
            parentFile!!.mkdirs()
            writeText("lock")
        }
        File(nodeHome, "lib/node_modules/.bin").apply { mkdirs() }
        Files.createSymbolicLink(
            File(nodeHome, "lib/node_modules/.bin/tsc").toPath(),
            File("../typescript/bin/tsc").toPath(),
        )
        File(nodeHome, "bin").mkdirs()
        Files.createSymbolicLink(
            File(nodeHome, "bin/claude").toPath(),
            File("../lib/node_modules/@scope/tool/index.js").toPath(),
        )
    }

    private fun createFreshNode(nodeHome: File) {
        File(nodeHome, "bin").mkdirs()
        File(nodeHome, "lib/node_modules/npm").mkdirs()
        File(nodeHome, "lib/node_modules/corepack").mkdirs()
        File(nodeHome, "bin/node").writeText("new-node")
        File(nodeHome, "lib/node_modules/npm/package.json").writeText("new-npm")
        File(nodeHome, "lib/node_modules/corepack/package.json").writeText("new-corepack")
    }

    private fun withTempDir(block: (File) -> Unit) {
        val directory = Files.createTempDirectory("mh-npm-preservation-test").toFile()
        try {
            block(directory)
        } finally {
            directory.deleteRecursively()
        }
    }
}

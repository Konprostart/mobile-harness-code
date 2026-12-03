package com.mobileharness.code.runtime

import java.io.File
import java.nio.file.Files

/**
 * Replaces the Node.js installation inside the rootfs without losing the npm
 * packages the user installed globally.
 *
 * `/usr/local/lib/nodejs` doubles as the npm global prefix, so deleting it also
 * deletes every globally installed tool (Claude Code, Goose, ...). The previous
 * installation is renamed aside and only removed after all of its tools have
 * been copied into the new installation. If anything fails, the previous
 * installation is put back: the only copy of those tools is never deleted.
 */
internal object NpmToolPreservation {
    private const val PREVIOUS_SUFFIX = ".previous"
    private const val INSTALLING_SUFFIX = ".installing"

    /** Directories that belong to the new Node.js release, never to the user. */
    private val CORE_MODULES = setOf("npm", "corepack")
    private val CORE_BINARIES = setOf("node", "npm", "npx", "corepack")

    /**
     * Installs a fresh Node.js tree at [nodeHome]. [extract] receives an empty
     * staging directory whose contents become the new installation.
     */
    fun replace(nodeHome: File, extract: (staging: File) -> Unit) {
        val parent = nodeHome.parentFile
            ?: error("Node.js installation has no parent directory: $nodeHome")
        val previous = File(parent, nodeHome.name + PREVIOUS_SUFFIX)

        // Recover from an interrupted replacement before starting a new one. The
        // preserved tree is only deleted once its tools reach the live install.
        recover(nodeHome)

        val staging = File(parent, nodeHome.name + INSTALLING_SUFFIX)
        staging.deleteRecursively()
        staging.mkdirs()
        extract(staging)

        val hadInstallation = nodeHome.exists() || Files.isSymbolicLink(nodeHome.toPath())
        if (hadInstallation) {
            check(nodeHome.renameTo(previous)) { "Could not preserve the existing npm global tools" }
        }

        try {
            check(staging.renameTo(nodeHome)) { "Could not activate Node.js" }
            if (previous.exists()) {
                merge(previous, nodeHome)
                check(previous.deleteRecursively()) { "Could not remove the preserved npm global tools" }
            }
        } catch (error: Throwable) {
            if (previous.exists()) {
                runCatching {
                    nodeHome.deleteRecursively()
                    check(previous.renameTo(nodeHome)) { "Could not restore the previous npm global tools" }
                }.onFailure(error::addSuppressed)
            }
            throw error
        }
    }

    /**
     * Completes an interrupted replacement: if both the live installation and a
     * preserved copy exist, the preserved tools are merged back into the live
     * installation and only then removed.
     *
     * Callers must run this before deciding that Node.js is already installed,
     * otherwise a setup killed between activation and merge would leave the
     * tools invisible in `nodejs.previous` forever.
     */
    fun recover(nodeHome: File) {
        val parent = nodeHome.parentFile
            ?: error("Node.js installation has no parent directory: $nodeHome")
        val previous = File(parent, nodeHome.name + PREVIOUS_SUFFIX)
        if (!previous.exists() || !nodeHome.exists()) return
        merge(previous, nodeHome)
        check(previous.deleteRecursively()) { "Could not remove the preserved npm global tools" }
    }

    /** Copies every tool from [preservedHome] that the new installation lacks. */
    fun merge(
        preservedHome: File,
        newNodeHome: File,
        listDirectory: (File) -> Array<File>? = { it.listFiles() },
    ) {
        val preservedModules = File(preservedHome, "lib/node_modules")
        if (preservedModules.isDirectory) {
            mergeDirectory(
                source = preservedModules,
                target = File(newNodeHome, "lib/node_modules"),
                skip = CORE_MODULES,
                listDirectory = listDirectory,
            )
        }
        val preservedBinaries = File(preservedHome, "bin")
        if (preservedBinaries.isDirectory) {
            mergeDirectory(
                source = preservedBinaries,
                target = File(newNodeHome, "bin"),
                skip = CORE_BINARIES,
                listDirectory = listDirectory,
            )
        }
    }

    private fun mergeDirectory(
        source: File,
        target: File,
        skip: Set<String> = emptySet(),
        listDirectory: (File) -> Array<File>? = { it.listFiles() },
    ) {
        if (!source.isDirectory) return
        // A directory that cannot be listed is not an empty directory: fail so
        // the caller keeps the preserved copy instead of deleting the only one.
        val children = listDirectory(source)
            ?: error("Could not read the preserved npm files in ${source.absolutePath}")
        Files.createDirectories(target.toPath())
        children.sortedBy { it.name }.forEach { child ->
            if (child.name in skip) return@forEach
            val destination = File(target, child.name)
            when {
                Files.isSymbolicLink(child.toPath()) -> {
                    if (!existsOrLink(destination)) {
                        Files.createSymbolicLink(destination.toPath(), Files.readSymbolicLink(child.toPath()))
                    }
                }
                child.isDirectory -> {
                    if (existsOrLink(destination)) {
                        if (destination.isDirectory) {
                            mergeDirectory(child, destination, listDirectory = listDirectory)
                        }
                    } else {
                        Files.createDirectories(destination.toPath())
                        mergeDirectory(child, destination, listDirectory = listDirectory)
                    }
                }
                child.isFile -> {
                    if (!existsOrLink(destination)) Files.copy(child.toPath(), destination.toPath())
                }
            }
        }
    }

    private fun existsOrLink(file: File): Boolean =
        file.exists() || Files.isSymbolicLink(file.toPath())
}

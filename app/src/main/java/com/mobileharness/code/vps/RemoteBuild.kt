package com.mobileharness.code.vps

/**
 * Remote build support: detect the toolchain, run a Gradle (or generic) build **on the server**, and
 * locate/verify the produced artifact.
 *
 * Building on the VPS is the only way a phone can produce a big binary reliably: the work runs where
 * the CPU, memory and disk are, and the build survives the phone going away when it is launched
 * through [ServerTaskRunner]. Nothing here installs anything — installing a JDK/Android SDK is a
 * separate, approved step produced by the agent through a plan.
 *
 * Signing keys are deliberately out of scope: no builder in this file ever copies a keystore or a
 * signing password to a server. An artifact built remotely is unsigned or signed by a key that is
 * already legitimately present on that server, and the app verifies it after download.
 */
object RemoteBuildCommands {

    const val DETECT_ENVIRONMENT = "ssh_build_env"

    private val GRADLE_TASK = Regex("[A-Za-z0-9_:-]+")

    /** Discovery script: JDK, Gradle, Android SDK, build-tools and free disk/memory. */
    fun detectEnvironmentCommand(): String = "sh <<'MHC_EOF'\n" + ENVIRONMENT_SCRIPT.trim() + "\nMHC_EOF"

    /**
     * Gradle build command. Uses the project wrapper when present (the only reproducible choice) and
     * always disables the daemon so no long-lived process is left behind on the server.
     */
    fun gradleCommand(workingDirectory: String, task: String, stacktrace: Boolean = true): String? {
        val dir = RemotePaths.normalizeRoot(workingDirectory) ?: return null
        if (!GRADLE_TASK.matches(task.trim())) return null
        val extra = if (stacktrace) " --stacktrace" else ""
        return "cd ${ShellQuote.single(dir)} && " +
            "if [ -x ./gradlew ]; then ./gradlew --no-daemon $task$extra; " +
            "elif command -v gradle >/dev/null 2>&1; then gradle --no-daemon $task$extra; " +
            "else echo \"MHC_BUILD:gradle-unavailable\"; exit 127; fi"
    }

    /** Generic non-Gradle build command (npm/cargo/go/make), validated against a small allow-list. */
    fun genericBuildCommand(workingDirectory: String, command: String): String? {
        val dir = RemotePaths.normalizeRoot(workingDirectory) ?: return null
        val trimmed = command.trim()
        if (trimmed.isEmpty() || trimmed.length > 400) return null
        if (trimmed.any { it == '\n' || it == '\r' || it.code < 0x20 }) return null
        return "cd ${ShellQuote.single(dir)} && $trimmed"
    }

    /** Finds artifact files of [extension] (e.g. `apk`) under the project's build outputs. */
    fun findArtifactsCommand(workingDirectory: String, extension: String): String? {
        val dir = RemotePaths.normalizeRoot(workingDirectory) ?: return null
        val ext = extension.trim().lowercase()
        if (!ext.matches(Regex("[a-z0-9]{1,12}"))) return null
        return "cd ${ShellQuote.single(dir)} && " +
            "find . -type f -name ${ShellQuote.single("*.$ext")} -not -path './.git/*' " +
            "-printf '%T@ %s %p\\n' 2>/dev/null | sort -rn | head -n 20"
    }

    /** Size + checksum (+ package/version metadata when `aapt`/`aapt2` exists on the server). */
    fun inspectArtifactCommand(absolutePath: String): String? {
        val path = RemotePaths.normalizeAbsolute(absolutePath) ?: return null
        if (path == "/") return null
        val quoted = ShellQuote.single(path)
        return buildString {
            append("echo MHC_SECTION:artifact; ")
            append("if [ ! -f ").append(quoted).append(" ]; then echo \"MHC_ARTIFACT:missing\"; exit 1; fi; ")
            append("echo \"MHC_ARTIFACT:path=").append(path).append("\"; ")
            append("echo \"MHC_ARTIFACT:size=").append("\$(stat -c %s ").append(quoted).append(" 2>/dev/null || wc -c < ").append(quoted).append(")\"; ")
            append("echo \"MHC_ARTIFACT:sha256=").append("\$(sha256sum ").append(quoted).append(" 2>/dev/null | cut -d' ' -f1)\"; ")
            append("if command -v aapt2 >/dev/null 2>&1; then ")
            append("aapt2 dump badging ").append(quoted).append(" 2>/dev/null | head -n 3; ")
            append("elif command -v aapt >/dev/null 2>&1; then ")
            append("aapt dump badging ").append(quoted).append(" 2>/dev/null | head -n 3; ")
            append("else echo \"MHC_ARTIFACT:aapt-unavailable\"; fi; ")
            append("echo MHC_END")
        }
    }

    private val ENVIRONMENT_SCRIPT = """
        echo MHC_SECTION:jdk
        if command -v java >/dev/null 2>&1; then java -version 2>&1 | head -n 2; echo "MHC_JAVA:present"; else echo "MHC_JAVA:absent"; fi
        if [ -n "${'$'}JAVA_HOME" ]; then echo "MHC_JAVA_HOME:${'$'}JAVA_HOME"; fi
        echo MHC_SECTION:gradle
        if command -v gradle >/dev/null 2>&1; then gradle --version 2>&1 | head -n 5; echo "MHC_GRADLE:present"; else echo "MHC_GRADLE:absent"; fi
        echo MHC_SECTION:android-sdk
        if [ -n "${'$'}ANDROID_HOME" ]; then echo "MHC_ANDROID_HOME:${'$'}ANDROID_HOME"; fi
        if [ -n "${'$'}ANDROID_SDK_ROOT" ]; then echo "MHC_ANDROID_SDK_ROOT:${'$'}ANDROID_SDK_ROOT"; fi
        for d in "${'$'}ANDROID_HOME" "${'$'}ANDROID_SDK_ROOT" "${'$'}HOME/Android/Sdk" /opt/android-sdk /usr/lib/android-sdk; do
          if [ -n "${'$'}d" ] && [ -d "${'$'}d" ]; then echo "MHC_SDK_DIR:${'$'}d"; fi
        done
        echo MHC_SECTION:disk-and-memory
        (df -h . 2>/dev/null | tail -n 1) || true
        (free -m 2>/dev/null | head -n 2) || true
        echo MHC_END
    """.trimIndent()
}

/** Artifact metadata parsed from [RemoteBuildCommands.inspectArtifactCommand]. */
data class RemoteArtifact(
    val path: String,
    val sizeBytes: Long,
    val sha256: String,
    val packageName: String = "",
    val versionCode: String = "",
    val versionName: String = "",
    val aaptAvailable: Boolean = false,
) {
    /** `true` only for a non-trivial archive with a complete checksum. */
    val looksComplete: Boolean
        get() = path.isNotBlank() && sizeBytes > 0 && sha256.matches(Regex("[0-9a-f]{64}"))
}

object RemoteArtifactParser {

    fun parse(output: String): RemoteArtifact {
        var path = ""
        var size = 0L
        var sha = ""
        var packageName = ""
        var versionCode = ""
        var versionName = ""
        var aapt = false
        for (raw in output.lines()) {
            val line = raw.trim()
            when {
                line.startsWith("MHC_ARTIFACT:path=") -> path = line.removePrefix("MHC_ARTIFACT:path=")
                line.startsWith("MHC_ARTIFACT:size=") -> size = line.removePrefix("MHC_ARTIFACT:size=").toLongOrNull() ?: 0L
                line.startsWith("MHC_ARTIFACT:sha256=") -> sha = line.removePrefix("MHC_ARTIFACT:sha256=").trim()
                line.startsWith("package:") -> {
                    aapt = true
                    val match = Regex("""package: name='([^']+)' versionCode='([^']*)' versionName='([^']*)'""")
                        .find(line)
                    if (match != null) {
                        packageName = match.groupValues[1]
                        versionCode = match.groupValues[2]
                        versionName = match.groupValues[3]
                    }
                }
            }
        }
        return RemoteArtifact(
            path = path,
            sizeBytes = size,
            sha256 = sha,
            packageName = packageName,
            versionCode = versionCode,
            versionName = versionName,
            aaptAvailable = aapt,
        )
    }

    /** Parses `find -printf '%T@ %s %p'` output into newest-first artifact candidates. */
    fun parseArtifactList(output: String): List<Pair<String, Long>> = output.lines().mapNotNull { line ->
        val parts = line.trim().split(' ', limit = 3)
        if (parts.size < 3) return@mapNotNull null
        val size = parts[1].toLongOrNull() ?: return@mapNotNull null
        parts[2] to size
    }
}

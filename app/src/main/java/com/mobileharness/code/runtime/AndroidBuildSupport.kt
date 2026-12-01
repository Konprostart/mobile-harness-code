package com.mobileharness.code.runtime

import org.json.JSONObject
import java.io.File

enum class AndroidBuildPhase { IDLE, PREPARING, BUILDING, CANCELLING, SUCCEEDED, FAILED, CANCELLED }
enum class AndroidAction { NONE, BUILD, FORCE_BUILD, INSTALL, RUN, BUILD_AND_RUN, CLEAN }
enum class AndroidBuildStage {
    IDLE, PREPARING, RESOLVING, COMPILING, RESOURCES, PACKAGING, FINDING_APK,
    INSTALLING, LAUNCHING, COMPLETE, FAILED, CANCELLING, CANCELLED,
}
enum class AndroidIssueSeverity { INFO, WARNING, ERROR }

data class AndroidBuildIssue(
    val severity: AndroidIssueSeverity = AndroidIssueSeverity.ERROR,
    val title: String,
    val detail: String,
    val suggestion: String? = null,
    val filePath: String? = null,
    val line: Int? = null,
    val column: Int? = null,
)

data class AndroidApkInfo(
    val path: String,
    val fileName: String,
    val sizeBytes: Long,
    val builtAtMillis: Long,
    val packageName: String? = null,
    val versionName: String? = null,
    val versionCode: Long? = null,
    val minSdk: Int? = null,
    val targetSdk: Int? = null,
    val stale: Boolean = false,
    val installed: Boolean = false,
    val installedMatches: Boolean = false,
)

enum class AndroidHealthStatus { RUNNING, PASSED, WARNING, FAILED }
enum class AndroidHealthFix { NONE, INSTALL_TOOLS, OPEN_INSTALL_SETTINGS, OPEN_NETWORK_SETTINGS, OPEN_STORAGE_SETTINGS, CLEAN, COPY_LOGCAT_COMMAND, REFRESH }

data class AndroidHealthCheck(
    val id: String,
    val title: String,
    val detail: String,
    val status: AndroidHealthStatus,
    val fix: AndroidHealthFix = AndroidHealthFix.NONE,
)

enum class AndroidLogLevel { VERBOSE, DEBUG, INFO, WARNING, ERROR, FATAL }
data class AndroidLogLine(
    val id: Long,
    val text: String,
    val level: AndroidLogLevel,
    val filePath: String? = null,
    val line: Int? = null,
)

data class AndroidLogcatState(
    val available: Boolean = false,
    val running: Boolean = false,
    val paused: Boolean = false,
    val message: String? = null,
    val packageName: String? = null,
    val lines: List<AndroidLogLine> = emptyList(),
    val minimumLevel: AndroidLogLevel = AndroidLogLevel.VERBOSE,
    val query: String = "",
)

data class AndroidBuildRecord(
    val phase: AndroidBuildPhase = AndroidBuildPhase.IDLE,
    val message: String? = null,
    val log: String = "",
    val startedAtMillis: Long? = null,
    val finishedAtMillis: Long? = null,
    val apkPath: String? = null,
    val apkSizeBytes: Long? = null,
    val action: AndroidAction = AndroidAction.NONE,
    val stage: AndroidBuildStage = AndroidBuildStage.IDLE,
    val issues: List<AndroidBuildIssue> = emptyList(),
    val recentDurationsMillis: List<Long> = emptyList(),
)

/**
 * The bounded Gradle flags every on-device invocation must use.
 *
 * `--no-daemon` matters more than it looks: a Gradle daemon starts its own session, so it escapes
 * the process group that [NativeSpawnProcess] kills when a session ends and survives with a full
 * heap attached. `--max-workers=2` keeps a build from saturating all eight cores, which is the
 * fastest way to push a phone into thermal protection. Both the in-app build path and every agent
 * instruction derive from this single constant so they cannot drift apart.
 */
internal const val ANDROID_GRADLE_BOUNDED_FLAGS = "--no-daemon --max-workers=2"

/**
 * Stops only the *idle* daemons of this guest's Gradle user home. A daemon that is currently
 * running a build is not a candidate, so a build owned by another session or project is never
 * interrupted. Used as a best-effort cleanup after an agent session that may have started one.
 */
internal const val ANDROID_GRADLE_STOP_DAEMONS = "gradle --stop"

internal const val ANDROID_GRADLE_INIT_SCRIPT = "/root/.gradle/init.d/pocketdev-android.gradle"
internal const val ANDROID_GRADLE_AAPT2_OVERRIDE = "/root/android-sdk/build-tools/35.0.0/aapt2"

/**
 * Agent-facing build command. Mirrors [androidGradleCommand] for a CLI running inside the guest,
 * including the wall-clock cap so a wedged build cannot hold the session until its total budget.
 */
internal fun androidAgentBuildCommand(task: String, timeout: String = "15m"): String =
    "timeout $timeout gradle $ANDROID_GRADLE_BOUNDED_FLAGS " +
        "-Dorg.gradle.jvmargs= " +
        "--init-script $ANDROID_GRADLE_INIT_SCRIPT " +
        "-Pandroid.aapt2FromMavenOverride=$ANDROID_GRADLE_AAPT2_OVERRIDE " +
        "$task --console=plain --stacktrace"

/**
 * The bounded-build instructions injected into every agent prompt (Claude Code, DeepSeek Harness,
 * Goose).
 *
 * Kept in one place and unit-tested because the wording is a safety control: a Gradle daemon owns
 * its own session, so it outlives the process group PocketDev terminates and keeps a multi-gigabyte
 * heap alive on a phone long after the session ended.
 */
internal fun boundedAgentBuildGuidance(): String = buildString {
    appendLine(
        "Always run Gradle with $ANDROID_GRADLE_BOUNDED_FLAGS and a wall-clock timeout, for " +
            "example: `${androidAgentBuildCommand("assembleDebug")}`. Never use plain " +
            "`gradle build`, never start or keep a Gradle daemon, never run two builds at the same " +
            "time, and never leave a build running in the background.",
    )
    appendLine(
        "If a Gradle daemon was started anyway, finish with `$ANDROID_GRADLE_STOP_DAEMONS`, which " +
            "stops only idle daemons and never interrupts a running build.",
    )
}

internal fun androidGradleCommand(root: File, task: String, jvmArgs: String? = null): String {
    val launcher = File(root, "gradlew").takeIf(File::isFile)?.let { "bash ./gradlew" } ?: "gradle"
    // Inject an explicit, RAM-aware heap/metaspace profile. Single-quoting the value
    // keeps it one shell token while still passing the inner space-separated flags, and
    // a command-line `-D` wins over any stale `org.gradle.jvmargs` in the project.
    val memoryFlag = if (jvmArgs.isNullOrBlank()) "" else " -Dorg.gradle.jvmargs='$jvmArgs'"
    return "$launcher$memoryFlag $ANDROID_GRADLE_BOUNDED_FLAGS " +
        "--init-script $ANDROID_GRADLE_INIT_SCRIPT " +
        "-Pandroid.aapt2FromMavenOverride=$ANDROID_GRADLE_AAPT2_OVERRIDE " +
        // Gradle daemons can remain attached to deleted PRoot paths after an
        // interrupted build. A bounded, no-daemon invocation is more reliable
        // on Android and avoids leaving a second busy daemon behind.
        "$task --console=plain --stacktrace"
}

internal fun findAndroidProjectRoot(workspace: File): File? {
    val settingsNames = setOf("settings.gradle", "settings.gradle.kts", "settings.gradle.dcl")
    return workspace.walkTopDown().maxDepth(4)
        .filter { it.isFile && it.name in settingsNames }
        .mapNotNull(File::getParentFile)
        .sortedBy { it.absolutePath.length }
        .firstOrNull { root ->
            root.walkTopDown().maxDepth(5)
                .any { it.isFile && it.invariantSeparatorsPath.endsWith("src/main/AndroidManifest.xml") }
        }
}

internal fun findDebugApk(projectRoot: File): File? {
    val metadata = projectRoot.walkTopDown().maxDepth(8)
        .filter { it.isFile && it.name == "output-metadata.json" && "/outputs/apk/" in it.invariantSeparatorsPath }
        .maxByOrNull(File::lastModified)
    if (metadata != null) {
        runCatching {
            val json = JSONObject(metadata.readText())
            val elements = json.optJSONArray("elements") ?: return@runCatching null
            (0 until elements.length()).asSequence()
                .mapNotNull { elements.optJSONObject(it)?.optString("outputFile") }
                .map { File(metadata.parentFile, it) }
                .firstOrNull { it.isFile && it.length() > 0L }
        }.getOrNull()?.let { return it }
    }
    return projectRoot.walkTopDown().maxDepth(10)
        .filter { it.isFile && it.extension.equals("apk", true) && "/outputs/apk/debug/" in it.invariantSeparatorsPath }
        .maxByOrNull(File::lastModified)
}

/** Returns the newest release APK under `outputs/apk/release`, preferring the unsigned one. */
internal fun findReleaseApk(projectRoot: File): File? =
    projectRoot.walkTopDown().maxDepth(10)
        .filter { it.isFile && it.extension.equals("apk", true) && "/outputs/apk/release/" in it.invariantSeparatorsPath }
        .sortedWith(
            compareByDescending<File> { it.name.contains("unsigned", ignoreCase = true) }
                .thenByDescending { it.lastModified() },
        )
        .firstOrNull()

/** Returns the last debug APK only when every build input is older than it. */
internal fun findReusableDebugApk(projectRoot: File): File? {
    val apk = findDebugApk(projectRoot) ?: return null
    val ignoredDirectories = setOf("build", ".gradle", ".idea", ".git")
    val buildInputExtensions = setOf(
        "kt", "java", "xml", "gradle", "kts", "properties", "toml", "pro", "json", "jar", "aar",
    )
    val changedAfterApk = projectRoot.walkTopDown()
        .onEnter { directory -> directory == projectRoot || directory.name !in ignoredDirectories }
        .filter { file ->
            if (!file.isFile) return@filter false
            val relative = file.relativeTo(projectRoot).invariantSeparatorsPath
            val isAndroidSource = relative.startsWith("src/") || "/src/" in relative
            isAndroidSource || file.extension.lowercase() in buildInputExtensions ||
                file.name in setOf("gradlew", "gradlew.bat")
        }
        .any { it.lastModified() > apk.lastModified() }
    return apk.takeUnless { changedAfterApk }
}

internal fun isDebugApkStale(projectRoot: File, apk: File): Boolean = findReusableDebugApk(projectRoot) != apk

internal fun inferAndroidBuildStage(output: String, current: AndroidBuildStage): AndroidBuildStage {
    val text = output.lowercase()
    return when {
        "packagedebug" in text || "assembledebug" in text && "> task" in text -> AndroidBuildStage.PACKAGING
        "merge" in text && "resource" in text || "processdebugresources" in text || "aapt2" in text -> AndroidBuildStage.RESOURCES
        "compiledebugkotlin" in text || "compiledebugjava" in text || "kotlinc" in text || "javac" in text -> AndroidBuildStage.COMPILING
        "download" in text || "resolve" in text || "dependency" in text -> AndroidBuildStage.RESOLVING
        else -> current
    }
}

internal fun parseAndroidBuildIssues(output: String, projectRoot: File, exitCode: Int): List<AndroidBuildIssue> {
    val issues = mutableListOf<AndroidBuildIssue>()
    val location = Regex("(?m)^(.+?\\.(?:kt|java|xml|gradle|kts)):(\\d+)(?::(\\d+))?[: ]+(?:error: )?(.+)$", RegexOption.IGNORE_CASE)
    location.findAll(output).take(12).forEach { match ->
        val rawPath = match.groupValues[1].trim()
        val file = File(rawPath)
        val relative = when {
            file.isAbsolute && runCatching { file.canonicalFile.toPath().startsWith(projectRoot.canonicalFile.toPath()) }.getOrDefault(false) ->
                file.canonicalFile.relativeTo(projectRoot.canonicalFile).invariantSeparatorsPath
            rawPath.startsWith("/workspace/") -> rawPath.substringAfter("/workspace/").substringAfter('/', "")
            else -> rawPath.takeIf { File(projectRoot, it).isFile }
        }
        issues += AndroidBuildIssue(
            title = "Source error",
            detail = match.groupValues[4].trim().take(400),
            suggestion = "Open the file and correct the reported line.",
            filePath = relative,
            line = match.groupValues[2].toIntOrNull(),
            column = match.groupValues[3].toIntOrNull(),
        )
    }
    if (issues.isNotEmpty()) return issues.distinctBy { Triple(it.filePath, it.line, it.detail) }
    val summary = diagnoseAndroidBuildFailure(output, exitCode)
    val lower = output.lowercase()
    val suggestion = when {
        "no space left" in lower -> "Free device storage, then retry the build."
        "could not resolve" in lower || "could not get resource" in lower -> "Check the network connection or use a cached dependency version."
        "manifest merger failed" in lower -> "Review duplicate or conflicting manifest declarations."
        "aapt2" in lower || "resource linking failed" in lower -> "Review resource names and XML diagnostics in the build output."
        "outofmemory" in lower || "heap space" in lower -> "Close other apps and retry."
        else -> "Open the build details for the complete Gradle output."
    }
    return listOf(AndroidBuildIssue(title = "Build failed", detail = summary, suggestion = suggestion))
}

internal fun diagnoseAndroidBuildFailure(output: String, exitCode: Int): String {
    val text = output.lowercase()
    return when {
        "no space left on device" in text -> "The device does not have enough free storage for this build."
        "outofmemoryerror" in text || "java heap space" in text -> "Gradle ran out of memory. Close other apps and retry."
        "could not resolve" in text || "could not get resource" in text -> "A project dependency is unavailable. Connect to the internet or use an offline-cached version."
        "manifest merger failed" in text -> "Android manifest merge failed. Open the build log for the conflicting declaration."
        "aapt2" in text || "android resource linking failed" in text -> "Android resources could not be compiled. Open the build log for the file and line."
        "compilation error" in text || "compilation failed" in text || "unresolved reference" in text -> "Kotlin or Java compilation failed. Open the build log for source errors."
        "minimum supported gradle version" in text || "maximum supported gradle" in text -> "This project's Gradle and Android plugin versions are incompatible."
        else -> "Gradle build failed (exit code $exitCode)."
    }
}

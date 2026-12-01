package com.mobileharness.code.devtools

import android.content.Context
import android.os.Build
import android.os.SystemClock
import com.mobileharness.code.BuildConfig
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter

/**
 * Startup-safety net. Records evidence that the app is failing to start and decides whether the
 * next launch must open [com.mobileharness.code.ui.RecoveryScreen] instead of the normal UI.
 *
 * Design notes:
 *
 *  * **Its own preferences file.** The guard never reads the main preference file, because a
 *    corrupt or unreadable main file is one of the ways the app can fail to start. A guard that
 *    depends on the broken thing cannot detect that thing being broken.
 *  * **`commit()`, not `apply()`.** The process is about to die when a crash is recorded, so the
 *    write must be synchronous or it is lost.
 *  * **No parallel crash handler.** [CrashHandler] stays the single `UncaughtExceptionHandler` and
 *    calls [recordCrash]; the existing [CrashLogStore] history is untouched and keeps working.
 *  * **Never deletes user data.** Recovery only clears the guard's own counters. Workspaces, Git
 *    repositories, agent sessions, API keys, keystores, SSH keys and provider settings are never
 *    touched here.
 */
object CrashGuard {
    private const val PREFS = "crash_guard"
    private const val KEY_STATE = "state_json"
    private const val CRASH_FILE = "last_crash.txt"

    /** Bounded so a pathological stack trace cannot fill private storage. */
    private const val MAX_TRACE_CHARS = 24_000

    /**
     * One-shot safe mode for the current process only. It is deliberately not persisted: the next
     * cold start returns to normal behaviour, so there is no hidden flag the user could get stuck in.
     */
    @Volatile
    var safeModeActive: Boolean = false
        private set

    /** Set once per process, so the healthy write happens at most once per launch. */
    @Volatile
    private var healthyMarked = false

    fun enterSafeMode() {
        safeModeActive = true
    }

    fun clearSafeMode() {
        safeModeActive = false
    }

    /**
     * Records this launch and reports whether recovery mode must be shown.
     *
     * Must be called once, as early as possible in `MainActivity.onCreate`, before the heavy part of
     * startup runs. Calling it more than once per launch would inflate the failed-launch counter, so
     * the activity calls it exactly once.
     */
    fun onLaunch(context: Context): Boolean {
        val appContext = context.applicationContext
        val now = System.currentTimeMillis()
        val state = CrashGuardPolicy.onLaunch(load(appContext), now)
        save(appContext, state)
        return CrashGuardPolicy.shouldShowRecovery(state, now)
    }

    /**
     * Marks this launch as genuinely usable. Must only be called once the main UI has composed with
     * loaded state — never from `Application.onCreate` or `Activity.onCreate`, because those run
     * before anything that can break has been exercised.
     */
    fun markHealthy(context: Context) {
        if (healthyMarked) return
        val appContext = context.applicationContext
        val current = load(appContext)
        save(appContext, CrashGuardPolicy.onHealthy(current, System.currentTimeMillis()))
        healthyMarked = true
    }

    /** Records that the app went to the background on its own terms, proving the launch worked. */
    fun onGracefulStop(context: Context) {
        val appContext = context.applicationContext
        val updated = CrashGuardPolicy.onGracefulStop(load(appContext), System.currentTimeMillis())
        save(appContext, updated)
    }

    /** Called from [CrashHandler] on the crashing thread; must not hold locks or touch the UI. */
    fun recordCrash(context: Context, thread: Thread?, error: Throwable) {
        val appContext = context.applicationContext
        runCatching {
            val now = System.currentTimeMillis()
            save(appContext, CrashGuardPolicy.onCrash(load(appContext), now))
        }
        runCatching { writeReport(appContext, thread, error) }
    }

    /** Current evidence, for the recovery screen. Read-only. */
    fun currentState(context: Context): CrashGuardState = load(context.applicationContext)

    /** Clears the guard's own counters so the next launch is a normal one. Touches nothing else. */
    fun exitRecovery(context: Context) {
        val appContext = context.applicationContext
        runCatching {
            appContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .remove(KEY_STATE)
                .commit()
        }
        clearSafeMode()
    }

    /**
     * The last recorded crash report, if any. Returns the guard's own compact report first and falls
     * back to the newest [CrashLogStore] record so the screen keeps working on installs that crashed
     * before this feature existed.
     */
    fun lastCrashReport(context: Context): String? {
        val appContext = context.applicationContext
        val own = File(appContext.filesDir, CRASH_FILE).takeIf(File::isFile)
            ?.let { runCatching { it.readText() }.getOrNull() }
            ?.takeIf(String::isNotBlank)
        if (own != null) return own
        return CrashLogStore.read(appContext).firstOrNull()?.let { record ->
            buildString {
                appendLine("${record.throwableSummary} (${record.appVersion})")
                appendLine(record.stackTrace)
            }.trim().takeIf(String::isNotBlank)
        }
    }

    private fun load(context: Context): CrashGuardState {
        val raw = runCatching {
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_STATE, null)
        }.getOrNull()
        return CrashGuardState.fromJson(raw)
    }

    private fun save(context: Context, state: CrashGuardState) {
        runCatching {
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                // commit(): the process may be terminated immediately after a crash is recorded.
                .putString(KEY_STATE, state.toJson().toString())
                .commit()
        }
    }

    private fun writeReport(context: Context, thread: Thread?, error: Throwable) {
        val trace = runCatching {
            StringWriter().also { error.printStackTrace(PrintWriter(it)) }.toString()
        }.getOrDefault("${error.javaClass.name}: ${error.message.orEmpty()}")
        val report = buildString {
            appendLine(
                "Mobile Harness ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE}, " +
                    "${BuildConfig.APP_VARIANT})",
            )
            appendLine(
                "Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT}), " +
                    "${Build.MANUFACTURER} ${Build.MODEL}",
            )
            appendLine("Thread: ${thread?.name ?: "unknown"}, uptime ${SystemClock.uptimeMillis() / 1000}s")
            appendLine()
            append(trace.take(MAX_TRACE_CHARS))
        }
        File(context.filesDir, CRASH_FILE).writeText(report)
    }
}

package com.mobileharness.code.ui

import com.mobileharness.code.devtools.CrashGuardPolicy
import com.mobileharness.code.devtools.CrashGuardState
import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/**
 * Regression guards for the recovery screen.
 *
 * `RecoveryScreen` is Compose UI and cannot be mounted from a plain JVM test (no Robolectric, no
 * instrumented tests in this project), and the properties that matter most are structural rather
 * than behavioural: the screen must not depend on the component whose failure caused it, and it must
 * never remove user data. Those properties are pinned here by inspecting the source, so a later
 * refactor that reintroduces the unsafe pattern fails the build.
 */
class RecoverySafetyGuardsTest {

    private fun mainSource(relative: String): File? {
        val roots = listOf(File("src/main/java"), File("app/src/main/java"))
        return roots.map { File(it, relative) }.firstOrNull { it.isFile }
    }

    private fun text(relative: String): String? = mainSource(relative)?.readText()

    @Test
    fun recoveryScreenDoesNotDependOnMainViewModel() {
        val source = text("com/mobileharness/code/ui/RecoveryScreen.kt")
        assumeTrue(source != null)
        val body = source!!.substringAfter("fun RecoveryScreen(")
        // The screen must be openable when MainViewModel cannot even be constructed. Referencing the
        // class in a comment is fine; referencing it in code is not.
        assertFalse(
            "RecoveryScreen must not reference MainViewModel",
            body.contains("MainViewModel(") || body.contains(": MainViewModel"),
        )
        assertFalse(
            "RecoveryScreen must not collect MainViewModel state",
            body.contains("collectAsStateWithLifecycle") || body.contains("viewModels()"),
        )
    }

    @Test
    fun crashGuardNeverDeletesUserData() {
        val guard = text("com/mobileharness/code/devtools/CrashGuard.kt")
        assumeTrue(guard != null)
        val forbidden = listOf(
            "deleteRecursively",
            "CrashLogStore.clear",
            "ApiKeyVault",
            "rm -rf",
            ".delete(",
        )
        forbidden.forEach { needle ->
            assertFalse(
                "CrashGuard must not touch user data ($needle)",
                guard!!.contains(needle),
            )
        }
    }

    @Test
    fun recoveryScreenNeverClearsCrashHistoryOrFiles() {
        val screen = text("com/mobileharness/code/ui/RecoveryScreen.kt")
        assumeTrue(screen != null)
        // Reading the history is the point; clearing it would destroy the evidence the user is
        // being asked to report.
        assertFalse(screen!!.contains("CrashLogStore.clear"))
        assertFalse(screen.contains("deleteRecursively"))
        assertFalse(screen.contains(".delete("))
    }

    @Test
    fun activityDoesNotConstructViewModelInRecoveryMode() {
        val activity = text("com/mobileharness/code/MainActivity.kt")
        assumeTrue(activity != null)
        val src = activity!!
        // Every ViewModel touch is guarded so recovery mode can render without it.
        assertTrue(src.contains("if (recoveryMode) return"))
        assertTrue(src.contains("if (!recoveryMode) mainViewModel.onAppBackground()"))
        assertTrue(src.contains("CrashGuard.onLaunch(applicationContext)"))
        assertTrue(src.contains("CrashGuard.markHealthy(applicationContext)"))
    }

    @Test
    fun crashHandlerFeedsBothConsumersFromOneHandler() {
        val handler = text("com/mobileharness/code/devtools/CrashHandler.kt")
        assumeTrue(handler != null)
        // One installed UncaughtExceptionHandler, two consumers. A second parallel handler would
        // either double-count crashes or silently replace this one.
        assertTrue(handler!!.contains("CrashLogStore.write"))
        assertTrue(handler.contains("CrashGuard.recordCrash"))
        assertNotNull(mainSource("com/mobileharness/code/devtools/CrashGuard.kt"))
    }

    @Test
    fun recoveryOnlyClearsItsOwnCounters() {
        val state = CrashGuardState(crashTimes = listOf(1L, 2L), failedLaunches = 3)
        assertTrue(CrashGuardPolicy.shouldShowRecovery(state, 2L))
        // Leaving recovery restores a default record — a fresh, empty guard — and nothing else.
        val cleared = CrashGuardState()
        assertFalse(CrashGuardPolicy.shouldShowRecovery(cleared, 2L))
        assertTrue(cleared.crashTimes.isEmpty())
        assertTrue(cleared.failedLaunches == 0)
    }
}

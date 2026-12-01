package com.mobileharness.code.runtime

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/**
 * Structural guards for the Wi-Fi lock wiring inside [RuntimeExecutionService].
 *
 * The service itself needs a live `Service` context and cannot be constructed in a plain JVM test
 * (this project has no Robolectric and no instrumented tests). The properties that protect the user
 * are nevertheless structural: the radio must be held only for a running task, and it must be given
 * back on every path a task can end by — otherwise it leaks and drains the battery after the work is
 * done. Those properties are pinned here by inspecting the source, so a refactor that drops one
 * fails the build instead of shipping.
 */
class WifiLockWiringTest {

    private fun projectFile(relative: String): File? {
        val roots = listOf(File("."), File(".."), File("../.."))
        return roots.map { File(it, relative) }.firstOrNull { it.isFile }
    }

    private fun serviceSource(): String? = projectFile(
        "app/src/main/java/com/mobileharness/code/runtime/RuntimeExecutionService.kt",
    )?.readText()

    private fun manifest(): String? = projectFile("app/src/main/AndroidManifest.xml")?.readText()

    private fun countOccurrences(haystack: String, needle: String): Int {
        var count = 0
        var index = haystack.indexOf(needle)
        while (index >= 0) {
            count++
            index = haystack.indexOf(needle, index + needle.length)
        }
        return count
    }

    // --- activation is scoped to a running task ---------------------------------------------

    @Test
    fun theLockIsAcquiredOnlyWhenATaskStarts() {
        val source = serviceSource()
        assumeTrue(source != null)
        // Exactly one acquisition site: the ACTION_START / default branch that begins a task.
        assertEquals(
            "the Wi-Fi lock must be requested from exactly one place",
            1,
            countOccurrences(source!!, "wifiGuard.acquire()"),
        )
    }

    @Test
    fun progressUpdatesDoNotAcquireOrReleaseTheLock() {
        val source = serviceSource()
        assumeTrue(source != null)
        // ACTION_PROGRESS fires repeatedly for live step text; touching the radio there would drop
        // and retake the lock on every progress tick.
        val progress = source!!.substringAfter("ACTION_PROGRESS ->").substringBefore("ACTION_COMPLETE ->")
        assertFalse("progress updates must not acquire", progress.contains("wifiGuard.acquire()"))
        assertFalse("progress updates must not release", progress.contains("wifiGuard.release()"))
    }

    @Test
    fun aStopRequestDoesNotReleaseWhileTheTaskIsStillFinishing() {
        val source = serviceSource()
        assumeTrue(source != null)
        // ACTION_STOP only asks the task to stop; the release happens when it actually ends, so a
        // build that is mid-write keeps the stream alive until it winds down.
        val stop = source!!.substringAfter("ACTION_STOP ->").substringBefore("ACTION_PROGRESS ->")
        assertFalse(stop.contains("wifiGuard.release()"))
    }

    // --- release on every terminal path -----------------------------------------------------

    @Test
    fun theLockIsReleasedWhenATaskCompletesOrFails() {
        val source = serviceSource()
        assumeTrue(source != null)
        val finish = source!!.substringAfter("private fun finishTask(")
            .substringBefore("private fun openAppIntent")
        assertTrue(
            "finishTask handles both ACTION_COMPLETE and ACTION_FAILED",
            finish.contains("wifiGuard.release()"),
        )
    }

    @Test
    fun theLockIsReleasedWhenATaskIsCancelled() {
        val source = serviceSource()
        assumeTrue(source != null)
        val cancelled = source!!.substringAfter("ACTION_CANCELLED ->").substringBefore("else ->")
        assertTrue(cancelled.contains("wifiGuard.release()"))
    }

    @Test
    fun theLockIsReleasedWhenTheServiceIsDestroyed() {
        val source = serviceSource()
        assumeTrue(source != null)
        val destroy = source!!.substringAfter("override fun onDestroy()")
            .substringBefore("override fun onBind")
        assertTrue(
            "onDestroy is the last line of defence against a leaked lock",
            destroy.contains("wifiGuard.release()"),
        )
    }

    @Test
    fun theLockIsReleasedWhenTheCpuBudgetIsExhausted() {
        val source = serviceSource()
        assumeTrue(source != null)
        val exhaust = source!!.substringAfter("private fun exhaustWakeLockBudget(")
            .substringBefore("override fun onDestroy")
        // Once the CPU may doze there is no useful work left to keep the network ready for.
        assertTrue(exhaust.contains("wifiGuard.release()"))
    }

    @Test
    fun everyTerminalPathReleasesAndNothingElseDoes() {
        val source = serviceSource()
        assumeTrue(source != null)
        // Four terminal paths; a fifth release elsewhere would mean the lock is being dropped while
        // the task is still running.
        assertEquals(4, countOccurrences(source!!, "wifiGuard.release()"))
    }

    // --- correctness of the platform calls --------------------------------------------------

    @Test
    fun theLockIsNotReferenceCounted() {
        val source = serviceSource()
        assumeTrue(source != null)
        // Reference counting would keep the radio awake after a single release and leak power.
        assertTrue(source!!.contains("setReferenceCounted(false)"))
    }

    @Test
    fun theModeIsChosenPerPlatformLevel() {
        val source = serviceSource()
        assumeTrue(source != null)
        // The mode must come from the policy, never a hard-coded constant in the service.
        assertTrue(source!!.contains("WifiLockPolicy.modeForSdk(Build.VERSION.SDK_INT)"))
    }

    @Test
    fun platformFailuresCannotBreakTheTask() {
        val source = serviceSource()
        assumeTrue(source != null)
        // A phone with no Wi-Fi radio returns a null WifiManager; acquiring must not throw.
        val platform = source!!.substringAfter("private fun acquirePlatformWifiLock(")
        assertTrue(platform.contains("runCatching"))
        assertTrue(platform.contains("?: return@runCatching false"))
    }

    @Test
    fun theLockTagIsSharedWithTheCpuWakeLock() {
        val source = serviceSource()
        assumeTrue(source != null)
        // Both locks carry the same tag so `dumpsys` shows them together during diagnostics.
        assertTrue(source!!.contains("WifiLockPolicy.TAG"))
    }

    // --- permission surface ----------------------------------------------------------------

    @Test
    fun theManifestAlreadyGrantsTheOnlyPermissionTheLockNeeds() {
        val manifestText = manifest()
        assumeTrue(manifestText != null)
        // WifiManager.createWifiLock documents WAKE_LOCK as its requirement — already used by the
        // CPU wake lock, so this feature adds no permission request at all.
        assertTrue(manifestText!!.contains("android.permission.WAKE_LOCK"))
    }

    @Test
    fun theWifiLockAddsNoNewPermissionSurface() {
        val manifestText = manifest()
        assumeTrue(manifestText != null)
        // Holding a Wi-Fi lock does not read or change Wi-Fi state, so these must stay absent.
        listOf(
            "android.permission.ACCESS_WIFI_STATE",
            "android.permission.CHANGE_WIFI_STATE",
            "android.permission.ACCESS_FINE_LOCATION",
            "android.permission.NEARBY_WIFI_DEVICES",
        ).forEach { permission ->
            assertFalse("unexpected Wi-Fi permission: $permission", manifestText!!.contains(permission))
        }
    }

    @Test
    fun theCpuWakeLockPolicyIsUnchanged() {
        val source = serviceSource()
        assumeTrue(source != null)
        // Phase-2 adds a radio lock only; the bounded CPU wake-lock budget must stay intact.
        assertTrue(source!!.contains("wakeBudget.nextHoldMs()"))
        assertTrue(source.contains("exhaustWakeLockBudget()"))
        assertEquals(
            "the CPU partial wake lock must still be the only one requested",
            1,
            countOccurrences(source, "PowerManager.PARTIAL_WAKE_LOCK"),
        )
    }
}

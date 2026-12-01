package com.mobileharness.code.runtime

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Antigravity CLI 1.5.20 upgrade and Google sign-in fixes.
 *
 * Two problems are pinned here:
 *
 * 1. **Version floor.** Builds older than [RuntimeInstaller.AGY_MINIMUM_VERSION] cannot hold a
 *    usable Google sign-in, so they must always be offered the upgrade — even offline, and even
 *    when the live release manifest still serves an older build.
 * 2. **License picker.** agy shows a license picker after OAuth that lists "Google AI Pro".
 *    Treating it as the finished main screen saved the token without its license tier, and every
 *    task afterwards failed with "authentication required".
 */
class AntigravityCliUpdateTest {

    // --- version floor -----------------------------------------------------------------------

    @Test
    fun `installs below the supported release are flagged`() {
        assertTrue(isBelowAntigravityMinimum("1.1.27"))
        assertTrue(isBelowAntigravityMinimum("1.5.9"))
        assertTrue(isBelowAntigravityMinimum("1.4.99"))
    }

    @Test
    fun `the supported release and anything newer is not flagged`() {
        assertFalse(isBelowAntigravityMinimum("1.5.20"))
        assertFalse(isBelowAntigravityMinimum("1.5.21"))
        assertFalse(isBelowAntigravityMinimum("1.10.0"))
    }

    @Test
    fun `an unknown or blank installed version is treated as below the floor`() {
        // A missing marker must never be mistaken for an up-to-date install.
        assertTrue(isBelowAntigravityMinimum(""))
        assertTrue(isBelowAntigravityMinimum("unknown"))
    }

    @Test
    fun `the pinned release is the documented one`() {
        assertEquals("1.5.20", RuntimeInstaller.AGY_MINIMUM_VERSION)
        // The offline bundle still ships the older CLI; bumping the floor must not pretend
        // the bundle contains the newer build, otherwise the upgrade would never be offered.
        assertEquals("1.1.27", RuntimeInstaller.AGY_BUNDLED_VERSION)
        assertTrue(isBelowAntigravityMinimum(RuntimeInstaller.AGY_BUNDLED_VERSION))
    }

    @Test
    fun `version comparison is numeric rather than lexical`() {
        assertTrue(isVersionNewer("1.10.0", "1.9.9"))
        assertTrue(isVersionNewer("1.5.20", "1.5.9"))
        assertFalse(isVersionNewer("1.5.9", "1.5.20"))
        assertFalse(isVersionNewer("1.5.20", "1.5.20"))
    }

    // --- license picker ----------------------------------------------------------------------

    @Test
    fun `the license picker is detected`() {
        val screen = """
            Select available license
            > Google AI Pro
              Google AI Ultra
        """.trimIndent()
        assertTrue(latestLicensePrompt(screen) >= 0)
    }

    @Test
    fun `the license picker alone is not a finished sign-in`() {
        val picker = """
            Antigravity CLI
            Google AI
            Select available license
            > Google AI Pro
              Google AI Ultra
        """.trimIndent()
        // The picker lists "Google AI Pro", which used to satisfy the old check.
        assertTrue(picker.contains("Antigravity CLI"))
        assertTrue(picker.contains("Google AI"))
        assertFalse("the picker is not the main screen", isSignedInScreen(picker))
    }

    @Test
    fun `the main screen after the picker does finish the sign-in`() {
        val output = """
            Select available license
            > Google AI Pro
            Antigravity CLI v1.5.20 — me@example.com
            ? for shortcuts
        """.trimIndent()
        assertTrue(isSignedInScreen(output))
    }

    @Test
    fun `a main screen without any picker still finishes the sign-in`() {
        assertTrue(isSignedInScreen("Antigravity CLI — Google AI\n? for shortcuts"))
    }

    @Test
    fun `an ineligible account is never reported as signed in`() {
        val output = """
            Select available license
            ? for shortcuts
            Account ineligible: this Google account has no eligible plan
        """.trimIndent()
        assertFalse(isSignedInScreen(output))
    }

    @Test
    fun `the most recent license prompt wins`() {
        val output = "Select License\nfoo\nSelect available license\nbar"
        assertEquals(output.lastIndexOf("Select available license"), latestLicensePrompt(output))
        assertEquals(-1, latestLicensePrompt("no prompt here"))
    }

    // --- error classification ----------------------------------------------------------------

    @Test
    fun `a quota error is not hidden behind a stale auth line in the log tail`() {
        val message = antigravityFriendlyError(
            "Error: resource_exhausted: quota exceeded for gemini-3-pro",
            "… earlier: You are not logged into Antigravity …",
        )
        assertEquals(
            "Your Antigravity account is out of credits. Check the account plan or wait for credits to reset.",
            message,
        )
    }

    @Test
    fun `an unknown model error is not hidden behind a stale auth line`() {
        val message = antigravityFriendlyError(
            "invalid model: gemini-9-nova",
            "… earlier: authentication required …",
        )
        assertEquals("The selected Antigravity model is unavailable. Refresh models in Settings.", message)
    }

    @Test
    fun `an ineligible account gets its own explanation`() {
        val message = antigravityFriendlyError(
            "Account ineligible: this Google account has no Antigravity plan",
            "… earlier: not logged in …",
        )
        assertTrue(message.contains("can't use Antigravity CLI"))
        assertFalse(message.contains("sign-in"))
    }

    @Test
    fun `a genuine missing sign-in still asks for Google sign-in`() {
        assertEquals(
            ANTIGRAVITY_SIGN_IN_MESSAGE,
            antigravityFriendlyError("You are not logged into Antigravity"),
        )
    }

    @Test
    fun `a network failure is never reported as a missing sign-in`() {
        val message = antigravityFriendlyError(
            "You are not logged into Antigravity",
            "userinfo request failed: dial tcp: lookup www.googleapis.com: i/o timeout",
        )
        assertTrue(message.contains("could not reach Google"))
    }
}

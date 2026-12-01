package com.mobileharness.code.grom

import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * GROM used to accept `http://` for any host, so an API password, the user's prompts and model
 * output could travel in clear text to an arbitrary server. The app's documented HTTP rule (see
 * `network/LocalNetwork.kt` and the network-security config comment) is that plain HTTP is only
 * acceptable for loopback/private/link-local/Tailscale addresses, because the platform config has
 * to permit cleartext globally for self-hosted LAN servers.
 *
 * These tests pin both directions: the shipped local default must keep working, and a remote plain
 * HTTP endpoint must be refused.
 */
class GromUrlPolicyTest {

    @Test
    fun `the shipped local default is accepted`() {
        assertNull(GromUrlPolicy.rejectionMessage(GromConfig.DEFAULT_BASE_URL))
        assertNull(GromUrlPolicy.rejectionMessage("http://127.0.0.1:47002"))
        assertNull(GromUrlPolicy.rejectionMessage("http://localhost:47002"))
        assertNull(GromUrlPolicy.rejectionMessage("http://[::1]:47002"))
    }

    @Test
    fun `private lan and tailscale addresses keep working over plain http`() {
        listOf(
            "http://192.168.1.20:8080",
            "http://10.0.0.5:47002",
            "http://172.16.4.9:47002",
            "http://100.101.102.103:47002",
            "http://169.254.10.10:47002",
            "http://grom.local:47002",
            "http://my-pc:47002",
            "http://grom.tailnet-name.ts.net",
        ).forEach { url ->
            assertNull("local URL must be allowed: $url", GromUrlPolicy.rejectionMessage(url))
        }
    }

    @Test
    fun `plain http to a public host is refused`() {
        listOf(
            "http://grom.example.com:47002",
            "http://93.184.216.34:47002",
            "http://api.openai.com",
        ).forEach { url ->
            val reason = GromUrlPolicy.rejectionMessage(url)
            assertNotNull("remote cleartext URL must be refused: $url", reason)
            assertTrue(
                "the refusal must explain the fix: $reason",
                reason!!.contains("https://"),
            )
        }
    }

    @Test
    fun `https to a public host is still allowed`() {
        assertNull(GromUrlPolicy.rejectionMessage("https://grom.example.com:443"))
        assertNull(GromUrlPolicy.rejectionMessage("https://grom.example.com"))
    }

    @Test
    fun `an unparseable url is refused`() {
        assertNotNull(GromUrlPolicy.rejectionMessage("http://"))
        assertNotNull(GromUrlPolicy.rejectionMessage("not a url at all"))
    }

    @Test
    fun `a hostless http url is refused`() {
        val reason = GromUrlPolicy.rejectionMessage("http:///path")

        assertNotNull("a hostless cleartext URL must be refused", reason)
    }
}

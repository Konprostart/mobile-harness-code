package com.mobileharness.code.model

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AiCompatibilityTest {
    private fun provider(vararg capabilities: AiCapability) = AiProvider(
        id = "p", name = "P", category = AiProviderCategory.OFFICIAL,
        baseUrl = "https://api.example.com/v1", wireProtocol = AiWireProtocol.OPENAI_CHAT,
        defaultModel = "m", authType = AiAuthType.API_KEY,
        apiFormats = setOf(AiWireProtocol.OPENAI_CHAT),
        capabilities = capabilities.toSet(),
        docsUrl = "https://docs.example.com",
    )

    @Test
    fun providerCapabilitiesAreUsedWhenModelIsUnknown() {
        val p = provider(AiCapability.CHAT_COMPLETIONS, AiCapability.STREAMING)
        assertTrue(AiCompatibility.supports(p, "some-unlisted-model", AiCapability.STREAMING))
        assertFalse(AiCompatibility.supports(p, "some-unlisted-model", AiCapability.VISION))
    }

    @Test
    fun modelOverrideWinsOverProvider() {
        // Provider claims vision, but deepseek-v4-pro replaces images with a placeholder.
        val p = provider(AiCapability.CHAT_COMPLETIONS, AiCapability.VISION)
        assertFalse(AiCompatibility.supports(p, "deepseek-v4-pro", AiCapability.VISION))
        assertTrue(AiCompatibility.supports(p, "deepseek-v4-pro", AiCapability.TOOL_CALLING))
    }

    @Test
    fun deepSeekVisionIsModelSpecific() {
        // Documented: deepseek-flash reads images; deepseek-v4-pro does not. A provider-wide
        // "DeepSeek has no vision" override was wrong and is gone.
        val p = provider(AiCapability.CHAT_COMPLETIONS)
        assertTrue(AiCompatibility.supports(p, "deepseek-flash", AiCapability.VISION))
        assertFalse(AiCompatibility.supports(p, "deepseek-v4-pro", AiCapability.VISION))
        // The legacy alias is routed to V4.1-Flash, so it inherits Flash's capability set.
        assertTrue(AiCompatibility.supports(p, "deepseek-v4-flash", AiCapability.VISION))
    }

    @Test
    fun prefixedModelIdsMatchOverrides() {
        val p = provider(AiCapability.CHAT_COMPLETIONS, AiCapability.VISION)
        assertFalse(AiCompatibility.supports(p, "openai/deepseek-v4-pro", AiCapability.VISION))
        // A `:free` variant keeps the base model's knowledge instead of inheriting the provider's.
        assertFalse(AiCompatibility.supports(p, "deepseek-v4-pro:free", AiCapability.VISION))
    }

    @Test
    fun unknownModelFailsClosedForEverything() {
        val p = provider(AiCapability.CHAT_COMPLETIONS)
        assertFalse(AiCompatibility.supportsStreaming(p, "model-with-no-override"))
    }
}

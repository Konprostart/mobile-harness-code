package com.mobileharness.code.runtime

import com.mobileharness.code.model.AgentKind
import com.mobileharness.code.model.GOOSE_PROVIDERS
import com.mobileharness.code.model.ProviderKind
import com.mobileharness.code.model.providersForAgent
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Structural guards for the Goose provider wiring.
 *
 * The bridge needs a live Android `Context` and cannot be constructed in a plain JVM test (this
 * project has no Robolectric and no instrumented tests). The properties that matter here are still
 * structural: the corrected provider environment must actually reach the spawned process, the
 * missing-key path must be classified before the rejected-key path, and no source may reintroduce
 * the variables Goose does not read.
 */
class GooseProviderWiringTest {

    private fun projectFile(relative: String): File? {
        val roots = listOf(File("."), File(".."), File("../.."))
        return roots.map { File(it, relative) }.firstOrNull { it.isFile }
    }

    private fun bridgeSource(): String? = projectFile(
        "app/src/main/java/com/mobileharness/code/runtime/GooseRuntimeBridge.kt",
    )?.readText()

    private fun acpSource(): String? = projectFile(
        "app/src/main/java/com/mobileharness/code/runtime/GooseAcp.kt",
    )?.readText()

    private fun mainSources(): List<File> {
        val root = listOf(File("app/src/main"), File("../app/src/main"), File("../../app/src/main"))
            .firstOrNull { it.isDirectory } ?: return emptyList()
        return root.walkTopDown().filter { it.isFile && it.extension in setOf("kt", "java") }.toList()
    }

    /** Source lines that are not comments, so documentation mentioning a variable is ignored. */
    private fun codeLines(text: String): List<String> = text.lineSequence()
        .map { it.trim() }
        .filterNot { it.startsWith("//") || it.startsWith("*") || it.startsWith("/*") }
        .toList()

    // --- the corrected environment reaches the process ---------------------------------------

    @Test
    fun bridgeFeedsTheProviderEnvironmentIntoTheLaunchEnvironment() {
        val source = bridgeSource()
        assertTrue("GooseRuntimeBridge.kt must be readable", source != null)
        assertTrue(
            "the spawned process must receive gooseProviderEnvironment(provider, secret)",
            source!!.contains("putAll(gooseProviderEnvironment(provider, secret))"),
        )
    }

    @Test
    fun theLegacyCredentialVariableIsGoneFromMainSources() {
        val offenders = mainSources().filter { file ->
            codeLines(file.readText()).any { "GOOSE_PROVIDER__API_KEY" in it }
        }
        assertTrue(
            "Goose never reads GOOSE_PROVIDER__API_KEY; offenders: ${offenders.map { it.name }}",
            offenders.isEmpty(),
        )
    }

    @Test
    fun theLegacyHostVariableIsGoneFromMainSources() {
        val offenders = mainSources().filter { file ->
            codeLines(file.readText()).any { "GOOSE_PROVIDER__HOST" in it }
        }
        assertTrue(
            "Goose never reads GOOSE_PROVIDER__HOST; offenders: ${offenders.map { it.name }}",
            offenders.isEmpty(),
        )
    }

    // --- error classification ----------------------------------------------------------------

    @Test
    fun bridgeClassifiesCredentialsBeforeBlamingTheSavedKey() {
        val source = bridgeSource()!!
        val classifyAt = source.indexOf("gooseCredentialFailure(message)")
        val blameAt = source.indexOf("The provider rejected the saved API key.")
        assertTrue("the classifier must be consulted", classifyAt >= 0)
        assertTrue("the rejection message must still exist", blameAt >= 0)
        assertTrue("classification must run before the rejection message", classifyAt < blameAt)
        assertTrue(
            "the missing-key branch must return a distinct message",
            source.contains("GooseCredentialFailure.MISSING_KEY"),
        )
    }

    @Test
    fun missingKeyMessageIsLocalizedInEveryLocale() {
        val locales = listOf("values", "values-ar", "values-el", "values-es", "values-hi", "values-ru", "values-zh")
        locales.forEach { locale ->
            val file = projectFile("app/src/main/res/$locale/strings_runtime.xml")
            assertTrue("$locale/strings_runtime.xml must exist", file != null)
            assertTrue(
                "$locale must define rt_goose_api_key_missing",
                file!!.readText().contains("name=\"rt_goose_api_key_missing\""),
            )
        }
    }

    // --- no regressions in what Goose may be paired with --------------------------------------

    @Test
    fun theOfferedProviderSetIsUnchanged() {
        // This fix corrects how providers are wired, not which providers Goose offers.
        assertEquals(
            setOf(
                ProviderKind.ANTHROPIC,
                ProviderKind.LLM_ROUTER,
                ProviderKind.DEEPSEEK,
                ProviderKind.KIMI,
                ProviderKind.NVIDIA_NIM,
                ProviderKind.CUSTOM,
            ),
            GOOSE_PROVIDERS,
        )
        assertEquals(GOOSE_PROVIDERS, providersForAgent(AgentKind.GOOSE).toSet())
    }

    @Test
    fun everyOfferedProviderHasAResolvableNameAndKeyVariable() {
        // A provider added to GOOSE_PROVIDERS without a mapping would silently fall back to
        // anthropic and send the wrong key to the wrong host.
        val known = setOf(
            ProviderKind.ANTHROPIC,
            ProviderKind.LLM_ROUTER,
            ProviderKind.DEEPSEEK,
            ProviderKind.KIMI,
            ProviderKind.NVIDIA_NIM,
            ProviderKind.CUSTOM,
        )
        assertEquals(known, GOOSE_PROVIDERS)
        assertTrue(acpSource()!!.contains("fun gooseProviderName"))
        assertTrue(acpSource()!!.contains("fun gooseApiKeyVariable"))
    }
}

package com.mobileharness.code.network

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ModelResponseParserTest {
    @Test
    fun parsesOpenAiStyleDataList() {
        val models = ModelResponseParser.parse(
            """{"data":[{"id":"model-b"},{"id":"model-a","display_name":"Model A"}]}""",
        )

        assertEquals(listOf("model-a", "model-b"), models.map { it.id })
        assertEquals("Model A", models.first().displayName)
    }

    @Test
    fun parsesModelsAndStringArrays() {
        assertEquals(
            listOf("alpha"),
            ModelResponseParser.parse("""{"models":[{"name":"alpha"}]}""").map { it.id },
        )
        assertEquals(
            listOf("alpha", "beta"),
            ModelResponseParser.parse("""["beta","alpha"]""").map { it.id },
        )
    }

    @Test
    fun malformedResponseReturnsEmptyList() {
        assertEquals(emptyList<DiscoveredModel>(), ModelResponseParser.parse("not json"))
    }

    // ── Label: the `name` field ───────────────────────────────────────────────────────

    @Test
    fun readsTheNameFieldAsTheLabel() {
        // DeepSeek sends `name`, not `display_name`. Without this the picker showed a raw id.
        val models = ModelResponseParser.parse(
            """{"data":[{"id":"deepseek-flash","name":"DeepSeek-V4.1-Flash"}]}""",
        )
        assertEquals("DeepSeek-V4.1-Flash", models.single().displayName)
        // The id is still the API id, never the label.
        assertEquals("deepseek-flash", models.single().id)
    }

    @Test
    fun explicitDisplayNameStillWinsOverName() {
        val models = ModelResponseParser.parse(
            """{"data":[{"id":"m","display_name":"Pretty","name":"Other"}]}""",
        )
        assertEquals("Pretty", models.single().displayName)
    }

    @Test
    fun aNameEqualToTheIdDoesNotBecomeTheLabel() {
        val models = ModelResponseParser.parse("""{"data":[{"id":"m","name":"m"}]}""")
        assertEquals("m", models.single().displayName)
    }

    // ── Metadata: context window, output ceiling, vision ─────────────────────────────

    @Test
    fun parsesDeepSeekMetadata() {
        val models = ModelResponseParser.parse(
            """
            {"data":[
              {"id":"deepseek-flash","name":"DeepSeek-V4.1-Flash",
               "context_window":1048576,"max_output_tokens":393216,
               "input_modalities":["text","image"]},
              {"id":"deepseek-v4-pro","name":"DeepSeek-V4-Pro",
               "context_window":1048576,"max_output_tokens":393216,
               "input_modalities":["text"]}
            ]}
            """.trimIndent(),
        )
        val flash = models.first { it.id == "deepseek-flash" }
        assertEquals(1_048_576L, flash.contextWindow)
        assertEquals(393_216L, flash.maxOutputTokens)
        assertEquals(true, flash.supportsVision)

        val pro = models.first { it.id == "deepseek-v4-pro" }
        assertEquals(1_048_576L, pro.contextWindow)
        assertEquals(false, pro.supportsVision)
    }

    @Test
    fun parsesOpenRouterStyleMetadata() {
        val models = ModelResponseParser.parse(
            """
            {"data":[{"id":"vendor/m","context_length":200000,
              "top_provider":{"context_length":200000,"max_completion_tokens":8192},
              "architecture":{"input_modalities":["text","image"]}}]}
            """.trimIndent(),
        )
        val model = models.single()
        assertEquals(200_000L, model.contextWindow)
        assertEquals(8_192L, model.maxOutputTokens)
        assertEquals(true, model.supportsVision)
    }

    @Test
    fun absentMetadataStaysNullRatherThanGuessed() {
        // A provider that says nothing must not be turned into "0 tokens" or "no vision".
        val model = ModelResponseParser.parse("""{"data":[{"id":"m"}]}""").single()
        assertNull(model.contextWindow)
        assertNull(model.maxOutputTokens)
        assertNull(model.supportsVision)
    }

    @Test
    fun zeroAndNegativeLimitsAreTreatedAsNotStated() {
        val model = ModelResponseParser.parse(
            """{"data":[{"id":"m","context_window":0,"max_output_tokens":-5}]}""",
        ).single()
        assertNull(model.contextWindow)
        assertNull(model.maxOutputTokens)
    }

    @Test
    fun explicitSupportsVisionFlagIsHonoured() {
        val yes = ModelResponseParser.parse("""{"data":[{"id":"m","supports_vision":true}]}""").single()
        assertEquals(true, yes.supportsVision)
        val no = ModelResponseParser.parse("""{"data":[{"id":"m","supports_vision":false}]}""").single()
        assertEquals(false, no.supportsVision)
    }

    @Test
    fun aPricingObjectWithNoFieldsIsNotFree() {
        // An empty `pricing` object used to satisfy the all-zero test and mark a model free.
        val model = ModelResponseParser.parse("""{"data":[{"id":"m","pricing":{}}]}""").single()
        assertFalse(model.isFree)
    }

    @Test
    fun anExplicitlyZeroPricedModelIsFree() {
        val model = ModelResponseParser.parse(
            """{"data":[{"id":"m","pricing":{"prompt":"0","completion":"0"}}]}""",
        ).single()
        assertTrue(model.isFree)
    }

    @Test
    fun aPaidModelIsNotFree() {
        val model = ModelResponseParser.parse(
            """{"data":[{"id":"m","pricing":{"prompt":"0.000001","completion":"0.000002"}}]}""",
        ).single()
        assertFalse(model.isFree)
    }

    @Test
    fun anUnknownFutureModelIsParsedRatherThanFiltered() {
        // The whole point of live discovery: a model this build has never heard of must show up.
        val model = ModelResponseParser.parse(
            """{"data":[{"id":"deepseek-v9-omni","name":"DeepSeek V9 Omni","context_window":2000000}]}""",
        ).single()
        assertEquals("deepseek-v9-omni", model.id)
        assertEquals("DeepSeek V9 Omni", model.displayName)
        assertEquals(2_000_000L, model.contextWindow)
    }
}

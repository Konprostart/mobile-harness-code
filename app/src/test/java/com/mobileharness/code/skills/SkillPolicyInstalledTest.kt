package com.mobileharness.code.skills

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Regression tests for the "installed skills never reached the prompt" finding.
 *
 * `InstalledSkill` (SKILL.md) entries used to be visible and enable-able in the UI while nothing in
 * the agent pipeline ever read them. These tests pin the bounded renderer that now feeds both the
 * Sidekick and the agent prompt.
 */
class SkillPolicyInstalledTest {

    private fun skill(
        name: String = "pdf-tools",
        body: String = "Use qpdf to split PDFs.",
        enabled: Boolean = true,
    ) = InstalledSkill(
        id = name,
        name = name,
        description = "d",
        category = "docs",
        body = body,
        raw = "---\nname: $name\n---\n$body",
        source = SkillSource.USER,
        sourceRef = "local",
        relativeDir = name,
        enabled = enabled,
    )

    @Test
    fun `the feature switch off produces no block at all`() {
        assertTrue(SkillPolicy.buildInstalledInstructionBlock(listOf(skill()), featureEnabled = false).isEmpty())
    }

    @Test
    fun `no enabled skill produces no block`() {
        assertTrue(SkillPolicy.buildInstalledInstructionBlock(listOf(skill(enabled = false))).isEmpty())
    }

    @Test
    fun `an enabled skill contributes its name and body`() {
        val block = SkillPolicy.buildInstalledInstructionBlock(listOf(skill()))
        assertTrue(block.contains("## Skill: pdf-tools"))
        assertTrue(block.contains("Use qpdf to split PDFs."))
    }

    @Test
    fun `the block tells the model that a skill cannot override permissions`() {
        val block = SkillPolicy.buildInstalledInstructionBlock(listOf(skill()))
        assertTrue(block.contains("never overrides this app's permission prompts"))
    }

    @Test
    fun `a skill body is truncated to the per-skill cap`() {
        val huge = "A".repeat(SkillPolicy.MAX_INSTALLED_SKILL_CHARS * 2)
        val block = SkillPolicy.buildInstalledInstructionBlock(listOf(skill(body = huge)))
        assertTrue(block.length < SkillPolicy.MAX_INSTALLED_SKILL_CHARS * 2)
        assertFalse(block.contains(huge))
    }

    @Test
    fun `the whole block never exceeds the hard cap`() {
        val skills = (1..20).map { index ->
            skill(name = "skill-$index", body = "B".repeat(SkillPolicy.MAX_INSTALLED_SKILL_CHARS))
        }
        val block = SkillPolicy.buildInstalledInstructionBlock(skills)
        assertTrue(
            "block was ${block.length} chars, cap is ${SkillPolicy.MAX_INSTALLED_BLOCK_CHARS}",
            block.length <= SkillPolicy.MAX_INSTALLED_BLOCK_CHARS + 256,
        )
    }

    @Test
    fun `a body with control characters is skipped`() {
        val block = SkillPolicy.buildInstalledInstructionBlock(
            listOf(skill(name = "bad", body = "run\u0000this"), skill(name = "good")),
        )
        assertFalse(block.contains("## Skill: bad"))
        assertTrue(block.contains("## Skill: good"))
    }

    @Test
    fun `skills are rendered in a deterministic order`() {
        val block = SkillPolicy.buildInstalledInstructionBlock(
            listOf(skill(name = "zeta"), skill(name = "alpha")),
        )
        assertTrue(block.indexOf("## Skill: alpha") < block.indexOf("## Skill: zeta"))
    }
}

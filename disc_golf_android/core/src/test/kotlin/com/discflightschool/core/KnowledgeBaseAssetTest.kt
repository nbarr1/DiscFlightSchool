package com.discflightschool.core

import com.discflightschool.core.knowledge.KnowledgeSearch
import com.discflightschool.core.model.KnowledgeBaseContent
import kotlin.math.pow
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class KnowledgeBaseAssetTest {

    private val kb: KnowledgeBaseContent by lazy {
        val json = Json { ignoreUnknownKeys = true }
        json.decodeFromString<KnowledgeBaseContent>(TestAssets.readDataText("knowledge_base.json"))
    }

    private data class Rgb(val r: Double, val g: Double, val b: Double)

    private fun argbToRgb(argb: Long): Rgb = Rgb(
        r = ((argb shr 16) and 0xFF).toDouble(),
        g = ((argb shr 8) and 0xFF).toDouble(),
        b = (argb and 0xFF).toDouble(),
    )

    private fun blendAlpha(fg: Rgb, bg: Rgb, alpha: Double): Rgb = Rgb(
        r = fg.r * alpha + bg.r * (1.0 - alpha),
        g = fg.g * alpha + bg.g * (1.0 - alpha),
        b = fg.b * alpha + bg.b * (1.0 - alpha),
    )

    private fun linearize(channel255: Double): Double {
        val s = channel255 / 255.0
        return if (s <= 0.04045) s / 12.92 else ((s + 0.055) / 1.055).pow(2.4)
    }

    private fun relativeLuminance(rgb: Rgb): Double =
        0.2126 * linearize(rgb.r) + 0.7152 * linearize(rgb.g) + 0.0722 * linearize(rgb.b)

    private fun contrastRatio(fg: Rgb, bg: Rgb): Double {
        val l1 = relativeLuminance(fg)
        val l2 = relativeLuminance(bg)
        return (maxOf(l1, l2) + 0.05) / (minOf(l1, l2) + 0.05)
    }

    @Test
    fun `parses bundled knowledge_base json with complete referential integrity`() {
        assertEquals(11, kb.studies.size)
        assertEquals(4, kb.categories.size)
        assertEquals(38, kb.articles.size)

        val studyIds = kb.studies.map { it.id }
        val categoryIds = kb.categories.map { it.id }
        val articleIds = kb.articles.map { it.id }

        assertEquals(studyIds.size, studyIds.toSet().size)
        assertEquals(categoryIds.size, categoryIds.toSet().size)
        assertEquals(articleIds.size, articleIds.toSet().size)

        val validCategories = categoryIds.toSet()
        val validStudies = studyIds.toSet()

        for (article in kb.articles) {
            assertTrue("Article ${article.id} references unknown category ${article.category}", article.category in validCategories)
            assertTrue("Article ${article.id} has invalid type ${article.type}", article.isFaq || article.isTip)
            for (sourceId in article.sourceIds) {
                assertTrue("Article ${article.id} references unknown study $sourceId", sourceId in validStudies)
            }
            if (article.id.startsWith("drill_")) {
                assertTrue("Drill ${article.id} should include step-by-step keyFindings", article.keyFindings.size >= 3)
            }
        }
    }

    @Test
    fun `every category color meets WCAG 2_2 AA contrast on dark surfaces and 14 percent tinted cards`() {
        val mental = kb.categories.first { it.id == "mental" }
        assertEquals(4283283116L, mental.colorValue)

        val surfaceBg = argbToRgb(0xFF1A1A2EL)
        val cardBg = argbToRgb(0xFF16213EL)

        for (category in kb.categories) {
            val fg = argbToRgb(category.colorValue)
            val tintOnSurface = blendAlpha(fg, surfaceBg, 0.14)
            val tintOnCard = blendAlpha(fg, cardBg, 0.14)

            val checks = mapOf(
                "#1A1A2E" to contrastRatio(fg, surfaceBg),
                "#16213E" to contrastRatio(fg, cardBg),
                "14% tint on #1A1A2E" to contrastRatio(fg, tintOnSurface),
                "14% tint on #16213E" to contrastRatio(fg, tintOnCard),
            )
            for ((label, ratio) in checks) {
                assertTrue(
                    "Category '${category.id}' failed WCAG AA ($ratio < 4.5) on $label",
                    ratio >= 4.5,
                )
            }
        }
    }

    @Test
    fun `real-asset search matches hyphenated and slash-joined disc golf queries`() {
        val queries = listOf(
            "follow-through",
            "lift-to-drag",
            "mid-range",
            "run-up",
            "sub-900",
            "turn/fade",
            "x-step",
        )
        for (query in queries) {
            val result = KnowledgeSearch.searchLocal(query, kb.articles, kb.studies)
            assertFalse(
                "Query '$query' unexpectedly returned no matches: $result",
                result.contains("No matching research") || result.contains("more specific"),
            )
        }

        // Verify mid-range hits real midrange/mid-range articles.
        val midRangeKeywords = KnowledgeSearch.tokenize("mid-range")
        val matchingIds = kb.articles.filter { article ->
            KnowledgeSearch.countMatches(midRangeKeywords, article.question) > 0 ||
                KnowledgeSearch.countMatches(midRangeKeywords, article.answer) > 0 ||
                article.keyFindings.any { KnowledgeSearch.countMatches(midRangeKeywords, it) > 0 }
        }.map { it.id }.toSet()
        assertTrue("Expected bio_faq_5 in mid-range hits: $matchingIds", "bio_faq_5" in matchingIds)
        assertTrue("Expected flight_faq_3 in mid-range hits: $matchingIds", "flight_faq_3" in matchingIds)
    }
}

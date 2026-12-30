package com.discflightschool.core

import com.discflightschool.core.model.DiscCatalog
import com.discflightschool.core.model.DiscCategories
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Verifies the bundled offline `disc_catalog.json` asset schema, bounds, and search ranking. */
class DiscCatalogAssetTest {

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    private fun loadCatalog(): DiscCatalog =
        json.decodeFromString(DiscCatalog.serializer(), TestAssets.readDataText("disc_catalog.json"))

    @Test
    fun `bundled disc catalog parses cleanly with valid bounds and unique ids`() {
        val catalog = loadCatalog()

        assertEquals(1, catalog.version)
        assertTrue("Expected at least 250 catalog molds, got ${catalog.discs.size}", catalog.discs.size >= 250)
        assertTrue("Expected at least 15 brands, got ${catalog.brands.size}", catalog.brands.size >= 15)

        val seenIds = HashSet<String>(catalog.discs.size)
        for (disc in catalog.discs) {
            assertTrue("Blank id on ${disc.displayName}", disc.id.isNotBlank())
            assertTrue("Duplicate catalog id: ${disc.id}", seenIds.add(disc.id))
            assertTrue("Blank brand on ${disc.id}", disc.brand.isNotBlank())
            assertTrue("Blank mold on ${disc.id}", disc.mold.isNotBlank())
            assertTrue(
                "Invalid category '${disc.category}' on ${disc.id}",
                disc.category in DiscCategories.ALL,
            )
            assertTrue("Speed out of range on ${disc.id}: ${disc.speed}", disc.speed in 1.0..15.0)
            assertTrue("Glide out of range on ${disc.id}: ${disc.glide}", disc.glide in 1.0..7.0)
            assertTrue("Turn out of range on ${disc.id}: ${disc.turn}", disc.turn in -5.0..2.0)
            assertTrue("Fade out of range on ${disc.id}: ${disc.fade}", disc.fade in 0.0..6.0)
        }

        // Spot-check widely known staple molds exist across major manufacturers
        val displayNames = catalog.discs.map { it.displayName }.toSet()
        assertTrue("Innova Destroyer" in displayNames)
        assertTrue("Discraft Buzzz" in displayNames)
        assertTrue("Axiom Envy" in displayNames)
        assertTrue("Latitude 64 River" in displayNames)
    }

    @Test
    fun `catalog search ranks exact mold matches first and supports brand and category filters`() {
        val catalog = loadCatalog()

        val buzzzHits = catalog.search(query = "buzzz")
        assertTrue(buzzzHits.isNotEmpty())
        assertEquals("Buzzz", buzzzHits.first().mold)
        assertEquals("Discraft", buzzzHits.first().brand)

        val multiToken = catalog.search(query = "innova tee")
        assertTrue(multiToken.isNotEmpty())
        assertTrue(multiToken.all { it.brand == "Innova" })
        assertTrue(multiToken.any { it.mold.equals("TeeBird", ignoreCase = true) })

        val puttersOnly = catalog.search(category = DiscCategories.PUTTER)
        assertTrue(puttersOnly.isNotEmpty())
        assertTrue(puttersOnly.all { it.category == DiscCategories.PUTTER })

        val mvpFairways = catalog.search(category = DiscCategories.FAIRWAY_DRIVER, brand = "MVP")
        assertTrue(mvpFairways.isNotEmpty())
        assertTrue(mvpFairways.all { it.brand == "MVP" && it.category == DiscCategories.FAIRWAY_DRIVER })

        assertTrue(catalog.search(query = "nonexistent_mold_xyz").isEmpty())
        assertEquals(catalog.discs.size, catalog.search().size)
    }

    @Test
    fun `disc category formatting, speed classification, and stability helpers work cleanly`() {
        assertEquals("12 | 5 | -1 | 3", DiscCategories.formatFlightNumbers(12.0, 5.0, -1.0, 3.0))
        assertEquals("6.5 | 5 | -1.5 | 0", DiscCategories.formatFlightNumbers(6.5, 5.0, -1.5, -0.0))
        assertEquals("0", DiscCategories.formatNumber(Double.NaN))

        assertEquals(DiscCategories.PUTTER, DiscCategories.fromSpeed(2.0))
        assertEquals(DiscCategories.APPROACH, DiscCategories.fromSpeed(4.0))
        assertEquals(DiscCategories.MIDRANGE, DiscCategories.fromSpeed(5.0))
        assertEquals(DiscCategories.FAIRWAY_DRIVER, DiscCategories.fromSpeed(9.0))
        assertEquals(DiscCategories.DISTANCE_DRIVER, DiscCategories.fromSpeed(12.0))

        assertEquals("Overstable", DiscCategories.stabilityLabel(turn = 0.0, fade = 3.0))
        assertEquals("Neutral", DiscCategories.stabilityLabel(turn = -1.0, fade = 1.0))
        assertEquals("Understable", DiscCategories.stabilityLabel(turn = -3.0, fade = 1.0))
        assertFalse(DiscCategories.ALL.isEmpty())
    }
}

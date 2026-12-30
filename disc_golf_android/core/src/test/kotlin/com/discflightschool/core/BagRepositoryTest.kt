package com.discflightschool.core

import com.discflightschool.core.data.BagRepository
import com.discflightschool.core.data.InMemoryKeyValueStore
import com.discflightschool.core.model.CatalogDisc
import com.discflightschool.core.model.DiscCategories
import com.discflightschool.core.model.DiscSnapshot
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Pure-JVM verification of Personal Bag persistence, sorting, snapshot isolation, and Roulette filtering. */
class BagRepositoryTest {

    private val destroyer = CatalogDisc(
        id = "innova_destroyer",
        brand = "Innova",
        mold = "Destroyer",
        category = DiscCategories.DISTANCE_DRIVER,
        speed = 12.0,
        glide = 5.0,
        turn = -1.0,
        fade = 3.0,
    )

    private val envy = CatalogDisc(
        id = "axiom_envy",
        brand = "Axiom",
        mold = "Envy",
        category = DiscCategories.PUTTER,
        speed = 3.0,
        glide = 3.0,
        turn = 0.0,
        fade = 2.0,
    )

    private val buzzz = CatalogDisc(
        id = "discraft_buzzz",
        brand = "Discraft",
        mold = "Buzzz",
        category = DiscCategories.MIDRANGE,
        speed = 5.0,
        glide = 4.0,
        turn = -1.0,
        fade = 1.0,
    )

    @Test
    fun `addFromCatalog, addCustom, setInBag, sorting, and reload persist accurately`() {
        val store = InMemoryKeyValueStore()
        val repo = BagRepository(store)
        val t0 = Instant.parse("2026-07-01T12:00:00Z")

        val addedDriver = repo.addFromCatalog(
            catalogDisc = destroyer,
            plastic = "Star",
            weightGrams = 173,
            color = "Orange",
            notes = "Main headwind driver",
            now = t0,
            id = "disc-driver",
        )
        val addedPutter = repo.addFromCatalog(
            catalogDisc = envy,
            plastic = "Electron",
            weightGrams = 174,
            now = t0.plusSeconds(1),
            id = "disc-putter",
        )
        val addedCustom = repo.addCustom(
            brand = "  Mint Discs  ",
            mold = "  Lobster  ",
            speed = 5.0,
            glide = 5.0,
            turn = -3.0,
            fade = 1.0,
            plastic = "Apex",
            weightGrams = 176,
            now = t0.plusSeconds(2),
            id = "disc-custom",
        )

        assertEquals(DiscCategories.MIDRANGE, addedCustom.category)
        assertEquals("Innova Destroyer (Star)", addedDriver.labelWithPlastic)
        // Active discs sorted by speed ascending: Envy (3), Lobster (5), Destroyer (12)
        assertEquals(listOf("disc-putter", "disc-custom", "disc-driver"), repo.discs.value.map { it.id })

        // Move putter to shelf -> active discs come first, shelved discs move after
        assertTrue(repo.setInBag(addedPutter.id, inBag = false))
        assertFalse(repo.setInBag("missing-id", inBag = false))
        assertEquals(listOf("disc-custom", "disc-driver", "disc-putter"), repo.discs.value.map { it.id })
        assertEquals(2, repo.activeBag.size)

        // Reload in fresh repository verifies persistence
        val reloaded = BagRepository(store)
        assertEquals(3, reloaded.discs.value.size)
        val driverReloaded = reloaded.discById("disc-driver")
        assertNotNull(driverReloaded)
        assertEquals("Star", driverReloaded!!.plastic)
        assertEquals(173, driverReloaded.weightGrams)
        assertEquals("Orange", driverReloaded.color)
        assertEquals("Main headwind driver", driverReloaded.notes)
        assertTrue(driverReloaded.inBag)
        assertFalse(reloaded.discById("disc-putter")!!.inBag)

        // Delete & clear
        reloaded.deleteDisc("disc-custom")
        assertNull(reloaded.discById("disc-custom"))
        assertEquals(2, reloaded.discs.value.size)
        reloaded.clearBag()
        assertTrue(reloaded.discs.value.isEmpty())
        assertNull(store.getStringList(BagRepository.KEY))
    }

    @Test
    fun `corrupt persisted entries are skipped without dropping valid discs`() {
        val store = InMemoryKeyValueStore()
        val writer = BagRepository(store)
        val valid = writer.addFromCatalog(buzzz, plastic = "ESP", id = "disc-buzzz")

        val raw = store.getStringList(BagRepository.KEY).orEmpty()
        store.putStringList(BagRepository.KEY, listOf("{corrupt json", raw.first(), "{}"))

        val reader = BagRepository(store)
        assertEquals(1, reader.discs.value.size)
        assertEquals(valid.id, reader.discs.value.first().id)
        assertEquals("ESP", reader.discs.value.first().plastic)
    }

    @Test
    fun `DiscSnapshot preserves original values after bag disc is edited or deleted`() {
        val repo = BagRepository(InMemoryKeyValueStore())
        val original = repo.addFromCatalog(destroyer, plastic = "Star", weightGrams = 171, id = "d-1")
        val snapshot = original.toSnapshot()

        // Edit and delete the bag disc
        repo.upsertDisc(original.copy(plastic = "Halo Star", weightGrams = 175, turn = -2.0))
        repo.deleteDisc("d-1")

        // Snapshot remains unchanged and round-trips through JSON cleanly
        val roundTripped = DiscSnapshot.fromJson(snapshot.toJson())
        assertEquals(snapshot, roundTripped)
        assertEquals("Star", roundTripped.plastic)
        assertEquals(171, roundTripped.weightGrams)
        assertEquals(-1.0, roundTripped.turn, 1e-9)
        assertEquals("Innova Destroyer (Star)", roundTripped.labelWithPlastic)
    }

    @Test
    fun `rouletteDiscNames filters by mode, ignores shelved discs, and returns empty when none match`() {
        val repo = BagRepository(InMemoryKeyValueStore())

        // Empty bag -> empty list (caller falls back to generic DiscLists)
        assertTrue(repo.rouletteDiscNames(isPutting = false).isEmpty())
        assertTrue(repo.rouletteDiscNames(isPutting = true).isEmpty())

        repo.addFromCatalog(envy, plastic = "Electron", id = "p-1")
        repo.addFromCatalog(buzzz, plastic = "ESP", id = "m-1")
        repo.addFromCatalog(destroyer, plastic = "Star", id = "d-1")
        // Shelved putter must be excluded
        repo.addFromCatalog(envy, plastic = "Plasma", inBag = false, id = "p-shelf")

        assertEquals(
            listOf("Axiom Envy (Electron)"),
            repo.rouletteDiscNames(isPutting = true, scoringRound = false),
        )
        assertEquals(
            listOf("Axiom Envy (Electron)", "Discraft Buzzz (ESP)"),
            repo.rouletteDiscNames(isPutting = false, scoringRound = true),
        )
        assertEquals(
            listOf("Axiom Envy (Electron)", "Discraft Buzzz (ESP)", "Innova Destroyer (Star)"),
            repo.rouletteDiscNames(isPutting = false, scoringRound = false),
        )

        // Shelve the active putter -> putting roulette returns empty list so caller falls back cleanly
        repo.setInBag("p-1", inBag = false)
        assertTrue(repo.rouletteDiscNames(isPutting = true).isEmpty())
    }
}

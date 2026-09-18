package com.superin.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * [appAccentIndex]'s two guarantees: it is stable per id and it actually spreads.
 *
 * A plain JVM test, no Robolectric: the index is pure arithmetic over `String.hashCode`,
 * so it runs even on a checkout path with a space in it (which breaks Robolectric here).
 * That is the whole reason the selection was split out of the `@Composable` accessor.
 */
class AppAccentTest {

    // Real ids covering all three slots — hashCode is fixed by the language spec, so these
    // outcomes never drift: todo=0, notes=1, journal=2 (the rest fill in between).
    private val ids = listOf("todo", "notes", "diary", "wallet", "journal", "calendar", "expenses", "habits")

    @Test
    fun `same id always maps to the same slot`() {
        for (id in ids) assertEquals(appAccentIndex(id), appAccentIndex(id))
    }

    @Test
    fun `every slot is in 0 until 3`() {
        for (id in ids) assertTrue("$id out of range", appAccentIndex(id) in 0..2)
    }

    @Test
    fun `a negative hashCode still yields a non-negative slot`() {
        // "expenses".hashCode() is negative; floorMod, not %, is what keeps this in range.
        assertTrue(appAccentIndex("expenses") in 0..2)
    }

    @Test
    fun `realistic ids spread across all three slots`() {
        assertEquals(setOf(0, 1, 2), ids.map(::appAccentIndex).toSet())
    }
}

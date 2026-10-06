package com.superin.app.store

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StoreSearchTest {
    @Test
    fun `case and Vietnamese accents are ignored, d-bar included`() {
        assertTrue(matchesQuery("viec", "Việc cần làm"))
        assertTrue(matchesQuery("VIỆC", "viec can lam"))
        assertTrue(matchesQuery("di cho", "Đi chợ"))
    }

    @Test
    fun `any field may match, a null field never does, and a blank query matches everything`() {
        assertTrue(matchesQuery("spend", "Expenses", "Log spending in one line"))
        assertFalse(matchesQuery("todo", "Expenses", null))
        assertTrue(matchesQuery("  ", "Expenses"))
    }
}

package com.superin.apps.shopping

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test

/** The Activity rows and chat history written before the rename still carry `shopping.remove`. */
class ShoppingAppEntryTest {
    private val entry = ShoppingAppEntry()

    @Test
    fun `shopping delete is labelled like the shopping remove that old rows carry`() {
        assertNotNull(entry.toolLabel("shopping.delete"))
        assertEquals(entry.toolLabel("shopping.remove"), entry.toolLabel("shopping.delete"))
    }
}

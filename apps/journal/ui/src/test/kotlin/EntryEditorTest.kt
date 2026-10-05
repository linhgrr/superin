package com.superin.apps.journal

import com.superin.apps.journal.generated.EntryIn
import com.superin.apps.journal.generated.EntryOut
import com.superin.apps.journal.generated.EntryUpdate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneOffset

class EntryEditorTest {
    private val day = LocalDate.of(2026, 10, 5)

    @Test
    fun `blank text cannot be saved, and the 5000 limit counts characters as the server does`() {
        assertFalse(EntryDraft("", Mood.Okay, day).isValid)
        assertFalse(EntryDraft(" \n ", Mood.Okay, day).isValid)
        assertTrue(EntryDraft("x".repeat(5000), Mood.Okay, day).isValid)
        assertFalse(EntryDraft("x".repeat(5001), Mood.Okay, day).isValid)
        // An emoji is two UTF-16 chars but one character to Python: 5000 of them fit.
        assertTrue(EntryDraft("😀".repeat(5000), Mood.Okay, day).isValid)
        assertFalse(EntryDraft("😀".repeat(5001), Mood.Okay, day).isValid)
    }

    @Test
    fun `the draft becomes the wire bodies with only outer whitespace trimmed`() {
        val draft = EntryDraft("  Hôm nay 🌤️\nrất ổn  \n", Mood.Great, day)

        assertEquals(
            EntryIn(text = "Hôm nay 🌤️\nrất ổn", mood = EntryIn.Mood.great, day = "2026-10-05"),
            draft.toInput(),
        )
        assertEquals(
            EntryUpdate(text = "Hôm nay 🌤️\nrất ổn", mood = EntryUpdate.Mood.great, day = "2026-10-05"),
            draft.toUpdate(),
        )
    }

    @Test
    fun `a blank draft is today and Okay, and an entry reads back into its draft`() {
        assertEquals(EntryDraft("", Mood.Okay, day), EntryDraft.blank(day))
        val stored = EntryOut(
            id = "e1",
            text = "Ran 5k",
            mood = EntryOut.Mood.low,
            day = "2026-10-02",
            createdAt = "2026-10-05T08:00:00Z",
            updatedAt = "2026-10-05T08:00:00Z",
        )
        assertEquals(EntryDraft("Ran 5k", Mood.Low, LocalDate.of(2026, 10, 2)), EntryDraft.of(stored))
    }

    @Test
    fun `the picker offers today and earlier, never a later day or year`() {
        val selectable = notAfter(day)
        fun millis(d: LocalDate) = d.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()

        assertTrue(selectable.isSelectableDate(millis(day)))
        assertTrue(selectable.isSelectableDate(millis(day.minusDays(1))))
        assertFalse(selectable.isSelectableDate(millis(day.plusDays(1))))
        assertTrue(selectable.isSelectableYear(day.year))
        assertFalse(selectable.isSelectableYear(day.year + 1))
    }
}

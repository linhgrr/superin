package com.superin.apps.notes

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * The editor's one piece of logic: what a comma-separated field means.
 *
 * A pure function, so it is tested here rather than through a Compose rule. The sheet
 * around it has three branches -- new note or existing, and a failed save's message above
 * the fields -- and each has a preview of its own in `NotesEditor.kt`, which is what the
 * Route/Screen split buys. `TodoFilterTest` covers `visibleTasks` the same way.
 */
class NotesEditorTest {

    @Test
    fun `a comma-separated field becomes trimmed tags`() {
        assertEquals(listOf("work", "standup"), parseTags(" work ,  standup"))
    }

    @Test
    fun `blank segments and repeats do not become tags`() {
        // A trailing comma is what a user typing the next tag leaves behind on every
        // keystroke in between, so an empty tag is the common case, not the odd one -- and
        // the backend would take two identical tags as two.
        assertEquals(listOf("work"), parseTags("work,,  ,"))
        assertEquals(listOf("work"), parseTags("work, work"))
    }

    @Test
    fun `the server's tag caps are mirrored rather than discovered by a 422`() {
        // Truncated and cut rather than refused, because the editor renders this list back
        // as the chips under the field: what the user sees is what will be stored.
        val long = "x".repeat(NOTE_TAG_MAX + 5)
        assertEquals(NOTE_TAG_MAX, parseTags(long).single().length)

        val many = (1..NOTE_TAG_LIMIT + 5).joinToString(",") { "t$it" }
        assertEquals(NOTE_TAG_LIMIT, parseTags(many).size)
    }
}

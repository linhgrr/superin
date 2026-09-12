package com.superin.apps.todo

import com.superin.apps.todo.generated.TodoTaskOut
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * The chips partition the loaded list — every task shows under exactly one of
 * "to do" and "done", and both counts add up to "all". A filter that quietly
 * drops a task looks identical to a short list.
 */
class TodoFilterTest {

    // createdAt is required: the generated DTO is id/title/done/created_at.
    private fun task(id: String, title: String, done: Boolean) =
        TodoTaskOut(id = id, title = title, done = done, dueAt = null, createdAt = "2026-09-06T09:00:00Z")

    private val tasks = listOf(
        task("1", "Mua sữa", done = false),
        task("2", "Gửi báo cáo", done = true),
        task("3", "Tập thể dục", done = false),
    )

    @Test
    fun `all keeps every task in order`() {
        assertEquals(listOf("1", "2", "3"), visibleTasks(tasks, TodoFilter.ALL).map { it.id })
    }

    @Test
    fun `open keeps only the unfinished ones`() {
        assertEquals(listOf("1", "3"), visibleTasks(tasks, TodoFilter.OPEN).map { it.id })
    }

    @Test
    fun `done keeps only the finished ones`() {
        assertEquals(listOf("2"), visibleTasks(tasks, TodoFilter.DONE).map { it.id })
    }

    @Test
    fun `the two halves partition the whole`() {
        val open = visibleTasks(tasks, TodoFilter.OPEN)
        val done = visibleTasks(tasks, TodoFilter.DONE)

        assertEquals(tasks.size, open.size + done.size)
        assertEquals(emptyList<TodoTaskOut>(), open.filter { it in done })
    }

    @Test
    fun `an empty list filters to empty rather than throwing`() {
        assertEquals(emptyList<TodoTaskOut>(), visibleTasks(emptyList(), TodoFilter.DONE))
    }
}

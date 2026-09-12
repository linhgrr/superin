package com.superin.apps.todo

import com.superin.apps.todo.generated.TodoTaskCreate
import com.superin.apps.todo.generated.TodoTaskOut
import com.superin.apps.todo.generated.TodoTaskPage
import com.superin.apps.todo.generated.TodoTaskUpdate
import com.superin.platform.sdk.PlatformHttp
import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.request.delete
import io.ktor.client.request.get
import io.ktor.client.request.patch
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject

// The platform's PlatformHttp allocates a single per-process HttpClient (see PlatformContext),
// so TodoApi is always constructed from the PlatformHttp handed down via AppEntry.Content()'s
// PlatformContext parameter — never a new PlatformHttp. Unit tests drive this exact production
// class by constructing a real PlatformHttp over a MockEngine (see TodoViewModelTest), rather
// than via a test-only seam.
class TodoApi(http: PlatformHttp) {
    private val client: HttpClient = http.client

    // No status-code handling here: PlatformHttp's response validator turns any non-2xx into
    // an ApiException carrying the backend's parsed error code (app_not_installed,
    // todo_task_not_found, ...) before .body() would run. Let it propagate to the ViewModel,
    // which maps the code to a message via toUserMessage().
    suspend fun list(limit: Int = 20, cursor: String? = null): TodoTaskPage = client.get("/v1/apps/todo/tasks") {
        url {
            parameters.append("limit", limit.toString())
            cursor?.let { parameters.append("cursor", it) }
        }
    }.body()

    suspend fun create(title: String): TodoTaskOut = client.post("/v1/apps/todo/tasks") {
        setBody(TodoTaskCreate(title = title))
    }.body()

    suspend fun setDone(id: String, done: Boolean): TodoTaskOut = client.patch("/v1/apps/todo/tasks/$id") {
        setBody(TodoTaskUpdate(done = done))
    }.body()

    suspend fun setDueAt(id: String, dueAt: String?): TodoTaskOut = client.patch("/v1/apps/todo/tasks/$id") {
        // Generated nullable properties use null as their default, which kotlinx.serialization
        // omits. Build this one-field patch explicitly so null reaches Pydantic as "clear"
        // instead of disappearing as "leave unchanged".
        setBody(buildJsonObject { put("due_at", dueAt?.let { JsonPrimitive(it) } ?: JsonNull) })
    }.body()

    suspend fun delete(id: String) {
        client.delete("/v1/apps/todo/tasks/$id")
    }
}

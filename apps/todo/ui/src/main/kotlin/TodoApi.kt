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

/**
 * An interface, not a bare class, for the same reason `ChatApi` is one in `:app`: it is the
 * seam a screen or ViewModel test constructs a fake against, without a real HttpClient
 * underneath it. `TodoViewModelTest` still drives the real [TodoApiImpl] over a Ktor
 * MockEngine -- this seam is for `TodoScreenTest`'s `FakeTodoApi`, which needs to answer,
 * hang, or fail without a wire format at all.
 */
interface TodoApi {
    suspend fun list(limit: Int = 20, cursor: String? = null): TodoTaskPage

    suspend fun create(title: String): TodoTaskOut

    suspend fun setDone(id: String, done: Boolean): TodoTaskOut

    suspend fun delete(id: String)
}

// The platform's PlatformHttp allocates a single per-process HttpClient (see PlatformContext),
// so TodoApiImpl is always constructed from the PlatformHttp handed down via AppEntry.Content()'s
// PlatformContext parameter — never a new PlatformHttp. TodoViewModelTest drives this exact
// production class by constructing a real PlatformHttp over a MockEngine, rather than via the
// FakeTodoApi seam.
class TodoApiImpl(http: PlatformHttp) : TodoApi {
    private val client: HttpClient = http.client

    // No status-code handling here: PlatformHttp's response validator turns any non-2xx into
    // an ApiException carrying the backend's parsed error code (app_not_installed,
    // todo_task_not_found, ...) before .body() would run. Let it propagate to the ViewModel,
    // which maps the code to a message via toUserMessage().
    override suspend fun list(limit: Int, cursor: String?): TodoTaskPage = client.get("/v1/apps/todo/tasks") {
        url {
            parameters.append("limit", limit.toString())
            cursor?.let { parameters.append("cursor", it) }
        }
    }.body()

    override suspend fun create(title: String): TodoTaskOut = client.post("/v1/apps/todo/tasks") {
        setBody(TodoTaskCreate(title = title))
    }.body()

    override suspend fun setDone(id: String, done: Boolean): TodoTaskOut = client.patch("/v1/apps/todo/tasks/$id") {
        setBody(TodoTaskUpdate(done = done))
    }.body()

    override suspend fun delete(id: String) {
        client.delete("/v1/apps/todo/tasks/$id")
    }
}

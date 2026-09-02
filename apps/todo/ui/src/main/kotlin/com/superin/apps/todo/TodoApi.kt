package com.superin.apps.todo

import com.superin.apps.todo.generated.TodoTaskCreate
import com.superin.apps.todo.generated.TodoTaskOut
import com.superin.apps.todo.generated.TodoTaskUpdate
import com.superin.platform.sdk.PlatformHttp
import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.request.delete
import io.ktor.client.request.get
import io.ktor.client.request.patch
import io.ktor.client.request.post
import io.ktor.client.request.setBody

interface TodoApi {
    suspend fun list(): List<TodoTaskOut>
    suspend fun create(title: String): TodoTaskOut
    suspend fun setDone(id: String, done: Boolean): TodoTaskOut
    suspend fun delete(id: String)
}

// The platform's PlatformHttp allocates a single per-process HttpClient (see PlatformContext),
// so TodoApiImpl is always constructed from the PlatformHttp handed down from AppEntry.register()
// — never a new PlatformHttp. The internal(client: HttpClient) constructor exists solely so unit
// tests can drive this exact production class through a Ktor MockEngine (see TodoViewModelTest).
class TodoApiImpl internal constructor(private val client: HttpClient) : TodoApi {
    constructor(http: PlatformHttp) : this(http.client)

    // No status-code handling here: PlatformHttp's client sets expectSuccess = true, so any
    // non-2xx response (403 app_not_installed, 404 task_not_found, ...) already raises a Ktor
    // ResponseException before .body() would even run. Let it propagate to the ViewModel.
    override suspend fun list(): List<TodoTaskOut> =
        client.get("/v1/apps/todo/tasks").body()

    override suspend fun create(title: String): TodoTaskOut =
        client.post("/v1/apps/todo/tasks") {
            setBody(TodoTaskCreate(title = title))
        }.body()

    override suspend fun setDone(id: String, done: Boolean): TodoTaskOut =
        client.patch("/v1/apps/todo/tasks/$id") {
            setBody(TodoTaskUpdate(done = done))
        }.body()

    override suspend fun delete(id: String) {
        client.delete("/v1/apps/todo/tasks/$id")
    }
}

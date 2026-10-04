package com.superin.apps.reminders

import com.superin.apps.reminders.generated.ReminderIn
import com.superin.apps.reminders.generated.ReminderList
import com.superin.apps.reminders.generated.ReminderOut
import com.superin.platform.sdk.PlatformHttp
import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.request.delete
import io.ktor.client.request.get
import io.ktor.client.request.post
import io.ktor.client.request.put
import io.ktor.client.request.setBody

private const val REMINDERS_PATH = "/v1/apps/reminders/reminders"

// Always built from the PlatformHttp that AppEntry.Content() hands down. No status
// handling: PlatformHttp turns a non-2xx into an ApiException carrying the backend code.
class RemindersApi(http: PlatformHttp) {
    private val client: HttpClient = http.client

    suspend fun list(): ReminderList = client.get(REMINDERS_PATH).body()

    suspend fun create(input: ReminderIn): ReminderOut = client.post(REMINDERS_PATH) { setBody(input) }.body()

    suspend fun update(id: String, input: ReminderIn): ReminderOut =
        client.put("$REMINDERS_PATH/$id") { setBody(input) }.body()

    /** Undo of a delete: back under [id], so whatever names it -- a chat card, a list row -- stays right. */
    suspend fun restore(id: String, input: ReminderIn): ReminderOut =
        client.post("$REMINDERS_PATH/$id/restore") { setBody(input) }.body()

    suspend fun delete(id: String) {
        client.delete("$REMINDERS_PATH/$id")
    }
}

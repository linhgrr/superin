package com.superin.apps.journal

import com.superin.apps.journal.generated.EntryIn
import com.superin.apps.journal.generated.EntryMonth
import com.superin.apps.journal.generated.EntryOut
import com.superin.apps.journal.generated.EntryRestore
import com.superin.apps.journal.generated.EntryUpdate
import com.superin.platform.sdk.PlatformHttp
import com.superin.platform.sdk.UserMessage
import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.request.delete
import io.ktor.client.request.get
import io.ktor.client.request.patch
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import java.time.YearMonth

private const val ENTRIES_PATH = "/v1/apps/journal/entries"

// Journal's own error codes (apps/journal/service/api.py). The SDK maps only the platform's.
internal val JOURNAL_MESSAGES = mapOf("journal_not_found" to UserMessage(R.string.journal_not_found))

// Always built from the PlatformHttp that AppEntry.Content() hands down. No status handling:
// PlatformHttp turns a non-2xx into an ApiException carrying the backend code.
class JournalApi(http: PlatformHttp) {
    private val client: HttpClient = http.client

    /** One month, newest day first and newest written first within a day (<= 300 rows server-side). */
    suspend fun month(month: YearMonth): EntryMonth =
        client.get(ENTRIES_PATH) { url { parameters.append("month", month.toString()) } }.body()

    suspend fun create(input: EntryIn): EntryOut = client.post(ENTRIES_PATH) { setBody(input) }.body()

    suspend fun update(id: String, input: EntryUpdate): EntryOut =
        client.patch("$ENTRIES_PATH/$id") { setBody(input) }.body()

    /** The row as it was when deleted, edits included: the only body [restore] may be given. */
    suspend fun delete(id: String): EntryOut = client.delete("$ENTRIES_PATH/$id").body()

    /** Undo of a delete: back under [id] with its times, so a chat card that names it stays right. */
    suspend fun restore(id: String, input: EntryRestore): EntryOut =
        client.post("$ENTRIES_PATH/$id/restore") { setBody(input) }.body()
}

package com.superin.apps.notes

import com.superin.apps.notes.generated.NoteCreate
import com.superin.apps.notes.generated.NoteOut
import com.superin.apps.notes.generated.NotePage
import com.superin.apps.notes.generated.NoteUpdate
import com.superin.platform.sdk.PlatformHttp
import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.request.delete
import io.ktor.client.request.get
import io.ktor.client.request.patch
import io.ktor.client.request.post
import io.ktor.client.request.setBody

// A constant rather than a literal at the four call sites below: ktlint puts the first
// line of an expression body beside the signature, and that line grows with the app id
// until it breaks max_line_length. Every path this plugin adds belongs here.
private const val NOTES_PATH = "/v1/apps/notes/notes"

// Always constructed from the PlatformHttp handed down by AppEntry.Content()'s
// PlatformContext -- never a new one. That instance owns the single per-process
// HttpClient and sets the base URL, the device id and the auth refresh;
// check_isolation.py fails a plugin that builds its own.
class NotesApi(http: PlatformHttp) {
    private val client: HttpClient = http.client

    /**
     * One page of notes, newest first.
     *
     * No `limit`: the endpoint's own default (server/pagination.py's DEFAULT_LIMIT)
     * decides the page size, so the client has one fewer knob to disagree with it on.
     *
     * No status-code handling either: PlatformHttp's response validator turns any
     * non-2xx into an ApiException carrying the backend's parsed error code before
     * `.body()` would run. Let it propagate to the ViewModel, which maps the code
     * through `toUserMessage()`.
     *
     * @param q free text over title and body, or null for no search.
     * @param tag a single tag to filter on, or null for no filter. Independent of [q] and
     *   combined with it by the backend rather than overriding it, so both go out whenever
     *   both are set -- see `list_notes` in apps/notes/service/api.py.
     */
    suspend fun list(cursor: String?, q: String?, tag: String?): NotePage = client.get(NOTES_PATH) {
        url {
            cursor?.let { parameters.append("cursor", it) }
            q?.let { parameters.append("q", it) }
            tag?.let { parameters.append("tag", it) }
        }
    }.body()

    suspend fun create(title: String, body: String, tags: List<String>): NoteOut = client.post(NOTES_PATH) {
        setBody(NoteCreate(title = title, body = body, tags = tags))
    }.body()

    /**
     * Sends all three fields, not only the ones the user touched: `NoteUpdate` reads a
     * null as "leave this alone" (see its Pydantic model), so a null body would make
     * clearing a body impossible. The editor holds the whole note anyway.
     */
    suspend fun update(id: String, title: String, body: String, tags: List<String>): NoteOut =
        client.patch("$NOTES_PATH/$id") {
            setBody(NoteUpdate(title = title, body = body, tags = tags))
        }.body()

    suspend fun delete(id: String) {
        client.delete("$NOTES_PATH/$id")
    }
}

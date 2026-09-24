package com.superin.apps.reminders

import com.superin.platform.sdk.PlatformHttp
import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.request.get
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * Hand-written so a freshly stamped plugin compiles before anyone has run codegen --
 * and the one thing to replace **before the first commit**.
 *
 * `tools/codegen/generate.py` writes these same two shapes into
 * `com.superin.apps.reminders.generated` from the OpenAPI schema, so leaving these here
 * means CI's codegen-drift step reports two files the author never wrote, and keeping
 * both means two `RemindersItemOut` types in sibling packages with the explicit import
 * winning in one file only. Run codegen, import the generated pair here and in
 * `RemindersViewModel.kt` and `RemindersScreen.kt`, then delete these two and the
 * `kotlinx.serialization` imports above that only they used: the wire format gets
 * exactly one source. README §"Thêm một app con (plugin) mới" step 1.
 */
@Serializable
data class RemindersItemOut(
    val id: String,
    val title: String,
    @SerialName("created_at") val createdAt: String,
)

@Serializable
data class RemindersItemPage(
    val items: List<RemindersItemOut>,
    // Null on the last page. The comment is also what keeps ktlint from collapsing a
    // two-property signature onto one line, which for a long app id would then be the
    // line that breaks max_line_length.
    @SerialName("next_cursor") val nextCursor: String? = null,
)

// A constant rather than a literal at the one call site: ktlint puts the first line of
// an expression body beside the signature, and that line grows with the app id until it
// breaks max_line_length. Every path this plugin adds belongs here for the same reason.
private const val ITEMS_PATH = "/v1/apps/reminders/items"

// Always constructed from the PlatformHttp handed down by AppEntry.Content()'s
// PlatformContext -- never a new one. That instance owns the single per-process
// HttpClient and sets the base URL, the device id and the auth refresh;
// check_isolation.py fails a plugin that builds its own.
class RemindersApi(http: PlatformHttp) {
    private val client: HttpClient = http.client

    // No `limit`: the endpoint's own default (server/pagination.py's DEFAULT_LIMIT)
    // decides the page size, so the client has one fewer knob to disagree with it on.
    //
    // No status-code handling either: PlatformHttp's response validator turns any
    // non-2xx into an ApiException carrying the backend's parsed error code before
    // .body() would run. Let it propagate to the ViewModel, which maps the code
    // through toUserMessage().
    suspend fun list(cursor: String?): RemindersItemPage = client.get(ITEMS_PATH) {
        url { cursor?.let { parameters.append("cursor", it) } }
    }.body()
}

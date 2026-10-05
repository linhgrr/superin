package com.superin.apps.shopping

import com.superin.apps.shopping.generated.ShoppingAdd
import com.superin.apps.shopping.generated.ShoppingAddResult
import com.superin.apps.shopping.generated.ShoppingCleared
import com.superin.apps.shopping.generated.ShoppingItemIn
import com.superin.apps.shopping.generated.ShoppingItemOut
import com.superin.apps.shopping.generated.ShoppingItemPatch
import com.superin.apps.shopping.generated.ShoppingItems
import com.superin.platform.sdk.PlatformHttp
import com.superin.platform.sdk.UserMessage
import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.request.delete
import io.ktor.client.request.get
import io.ktor.client.request.patch
import io.ktor.client.request.post
import io.ktor.client.request.setBody

private const val ITEMS_PATH = "/v1/apps/shopping/items"

// Shopping's own error codes (apps/shopping/service/api.py). The SDK maps only the platform's.
internal val SHOPPING_MESSAGES = mapOf(
    "shopping_not_found" to UserMessage(R.string.shopping_not_found),
    "shopping_list_full" to UserMessage(R.string.shopping_list_full),
)

/**
 * Always built from the PlatformHttp that AppEntry.Content() hands down. No status handling:
 * PlatformHttp turns a non-2xx into an ApiException carrying the backend code.
 */
class ShoppingApi(http: PlatformHttp) {
    private val client: HttpClient = http.client

    /** The whole list (<= 300 server-side), oldest first. */
    suspend fun list(): List<ShoppingItemOut> = client.get(ITEMS_PATH).body<ShoppingItems>().items

    /** One add of 1..30 items; a name already listed is reported, not added twice. */
    suspend fun add(items: List<ShoppingItemIn>): ShoppingAddResult =
        client.post(ITEMS_PATH) { setBody(ShoppingAdd(items = items)) }.body()

    suspend fun update(id: String, patch: ShoppingItemPatch): ShoppingItemOut =
        client.patch("$ITEMS_PATH/$id") { setBody(patch) }.body()

    /** The row as it was when deleted: the only body [restore] may be given. */
    suspend fun delete(id: String): ShoppingItemOut = client.delete("$ITEMS_PATH/$id").body()

    /** Undo of a delete: [row], exactly as DELETE returned it, back under its own id. */
    suspend fun restore(row: ShoppingItemOut): ShoppingItemOut =
        client.post("$ITEMS_PATH/${row.id}/restore") { setBody(row) }.body()

    /** Removes every bought item; how many went. There is no undo. */
    suspend fun clearChecked(): Int = client.post("$ITEMS_PATH/clear-checked").body<ShoppingCleared>().removed
}

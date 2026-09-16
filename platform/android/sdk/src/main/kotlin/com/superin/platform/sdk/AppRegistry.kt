package com.superin.platform.sdk

import io.ktor.http.formUrlEncode
import io.ktor.http.parametersOf
import io.ktor.http.parseQueryString
import java.util.Base64
import java.util.ServiceLoader

object AppRegistry {
    /**
     * The one navigation argument a plugin route carries: whatever a
     * [com.superin.platform.sdk.generated.ChatCard] put in `params`, encoded as a
     * single opaque value.
     *
     * One argument rather than one per key, because Navigation Compose can only
     * read query arguments a route pattern declared, and the platform cannot
     * declare a plugin's key names -- it does not know them, and learning them
     * would make every new card parameter a platform change. So the whole map
     * travels as one string the platform never interprets.
     */
    const val PARAMS_ARG: String = "params"

    /** The single place a plugin's navigation route is named. */
    fun routeOf(appId: String): String = "apps/$appId"

    /** App id carried by one of this registry's routes, ignoring opaque params. */
    fun appIdOfRoute(route: String): String? {
        val path = route.substringBefore('?')
        if (!path.startsWith("apps/")) return null
        return path.removePrefix("apps/").takeIf { it.isNotBlank() && '/' !in it }
    }

    /**
     * [routeOf] plus the card's parameters, or exactly [routeOf] when there are
     * none -- so a route with no parameters is byte-identical to what it was
     * before parameters existed, and `launchSingleTop`/back-stack comparisons
     * behave the same.
     */
    fun routeOf(appId: String, params: Map<String, String>): String =
        if (params.isEmpty()) routeOf(appId) else "${routeOf(appId)}?$PARAMS_ARG=${encodeParams(params)}"

    /**
     * The pattern the shell registers for a plugin: the route plus an optional
     * [PARAMS_ARG]. Declared here rather than in the shell so the pattern and
     * the routes built by [routeOf] cannot drift apart.
     */
    fun routePatternOf(appId: String): String = "${routeOf(appId)}?$PARAMS_ARG={$PARAMS_ARG}"

    /**
     * The map as one URL-opaque token: form-urlencoded, then Base64url without
     * padding.
     *
     * Base64url specifically, and not percent-encoding, because Navigation
     * Compose performs a decode of its own when it hands a query argument back.
     * The first version of this used `encodeURLParameter()` and had
     * [decodeParams] undo it -- which round-tripped perfectly in a unit test and
     * was wrong through a real NavHost: Navigation had already undone the outer
     * layer, so the second decode turned an `&` *inside a value* back into query
     * structure and `{"note": "a=b&c=d"}` arrived as `{"note": "a=b", "c": "d"}`.
     * Base64url's alphabet (`A-Za-z0-9-_`) contains nothing any URL decoder
     * alters, so this token survives however many decodes the navigation library
     * chooses to apply, and these two functions are exact inverses everywhere --
     * in a unit test and through a NavHost alike.
     */
    fun encodeParams(params: Map<String, String>): String {
        val form = parametersOf(params.mapValues { listOf(it.value) }).formUrlEncode()
        return Base64.getUrlEncoder().withoutPadding().encodeToString(form.toByteArray())
    }

    /** Reverses [encodeParams]. A null, blank, or unreadable argument is an empty map. */
    fun decodeParams(raw: String?): Map<String, String> {
        if (raw.isNullOrBlank()) return emptyMap()
        // A hand-typed or truncated deep link is a user-supplied string reaching a
        // decoder, so it must not be able to crash the screen it opens. An
        // unreadable token means "no parameters", which lands the user on the
        // plugin's front page -- the same place the Apps tab would.
        val form = try {
            String(Base64.getUrlDecoder().decode(raw))
        } catch (_: IllegalArgumentException) {
            return emptyMap()
        }
        // firstOrNull, not first: Ktor maps a key with no `=` to an EMPTY list, so
        // `first()` throws NoSuchElementException -- outside the catch above, and on
        // input as ordinary as a token truncated to `bm90` ("not"). A key present
        // with no value is an empty value, which is what form encoding means by it.
        return parseQueryString(form).entries().associate { (key, values) -> key to values.firstOrNull().orEmpty() }
    }

    fun load(): List<AppEntry> =
        validate(ServiceLoader.load(AppEntry::class.java, AppEntry::class.java.classLoader).toList())

    /**
     * Rejects a plugin set that cannot be registered unambiguously, and
     * returns it sorted by app id so the Apps list has a stable order.
     *
     * Separate from [load] so it is testable without a ServiceLoader.
     */
    fun validate(entries: List<AppEntry>): List<AppEntry> {
        entries.forEach { entry ->
            check(entry.appId.isNotBlank()) {
                "AppEntry ${entry::class.java.name} has a blank appId"
            }
        }
        val duplicates = entries.groupBy { it.appId }.filterValues { it.size > 1 }
        check(duplicates.isEmpty()) {
            "duplicate appId(s) ${duplicates.keys.sorted()} — each plugin must have a unique " +
                "id; two plugins claiming one id would resolve to one route and one would " +
                "silently win"
        }
        return entries.sortedBy { it.appId }
    }
}

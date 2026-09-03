package com.superin.platform.sdk

import java.util.ServiceLoader

object AppRegistry {
    /** The single place a plugin's navigation route is named. */
    fun routeOf(appId: String): String = "apps/$appId"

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

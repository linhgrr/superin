package com.superin.apps.habits

import com.superin.apps.habits.generated.HabitIn
import com.superin.apps.habits.generated.HabitPatch
import com.superin.apps.habits.generated.HabitStats
import com.superin.apps.habits.generated.HabitSummary
import com.superin.platform.sdk.PlatformHttp
import com.superin.platform.sdk.UserMessage
import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.request.delete
import io.ktor.client.request.get
import io.ktor.client.request.parameter
import io.ktor.client.request.patch
import io.ktor.client.request.post
import io.ktor.client.request.put
import io.ktor.client.request.setBody
import java.time.LocalDate

private const val HABITS_PATH = "/v1/apps/habits/habits"

// Habits' own error codes (apps/habits/service/api.py). The SDK maps only the platform's.
internal val HABITS_MESSAGES = mapOf(
    "habits_not_found" to UserMessage(R.string.habits_not_found),
    "habits_limit_reached" to UserMessage(R.string.habits_limit_reached),
    "habits_bad_day" to UserMessage(R.string.habits_bad_day),
)

/**
 * Always built from the PlatformHttp that AppEntry.Content() hands down. No status handling:
 * PlatformHttp turns a non-2xx into an ApiException carrying the backend code.
 *
 * Every call that answers with a streak or dots sends the device's `today`: REST carries no zone,
 * so the client says what day it is (spec §1.2).
 */
class HabitsApi(http: PlatformHttp) {
    private val client: HttpClient = http.client

    /** Every habit (<= 50 server-side), in creation order. */
    suspend fun list(today: LocalDate): List<HabitSummary> =
        client.get(HABITS_PATH) { parameter("today", today) }.body()

    suspend fun create(name: String, today: LocalDate): HabitSummary = client.post(HABITS_PATH) {
        parameter("today", today)
        setBody(HabitIn(name = name))
    }.body()

    suspend fun rename(id: String, name: String, today: LocalDate): HabitSummary = client.patch("$HABITS_PATH/$id") {
        parameter("today", today)
        setBody(HabitPatch(name = name))
    }.body()

    /** The habit and its whole history; there is no undo (spec §3.5). */
    suspend fun delete(id: String) {
        client.delete("$HABITS_PATH/$id")
    }

    /** Streak, best, total and the check-in days of the last 84. */
    suspend fun stats(id: String, today: LocalDate): HabitStats =
        client.get("$HABITS_PATH/$id/stats") { parameter("today", today) }.body()

    suspend fun checkIn(id: String, day: LocalDate, today: LocalDate): HabitSummary =
        client.put("$HABITS_PATH/$id/checkins/$day") { parameter("today", today) }.body()

    suspend fun undoCheckIn(id: String, day: LocalDate, today: LocalDate): HabitSummary =
        client.delete("$HABITS_PATH/$id/checkins/$day") { parameter("today", today) }.body()
}

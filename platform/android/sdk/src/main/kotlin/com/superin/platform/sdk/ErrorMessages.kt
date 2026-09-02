package com.superin.platform.sdk

import io.ktor.client.plugins.ResponseException

/**
 * Maps a Throwable caught around a PlatformHttp call to a short, user-facing Vietnamese
 * message. PlatformHttp sets expectSuccess = true, so any non-2xx response arrives here as a
 * Ktor ResponseException (ClientRequestException for 4xx, ServerResponseException for 5xx) —
 * branch on its HTTP status rather than surfacing the exception's technical message, which
 * looks like "Client request(GET http://.../v1/apps/todo/tasks) invalid: 403 Forbidden. ...".
 * This is intentionally just a status -> message mapping, not an error-handling framework.
 */
fun Throwable.toUserMessage(): String = when (this) {
    is ResponseException -> when (response.status.value) {
        403 -> "Ứng dụng chưa được cài đặt."
        404 -> "Không tìm thấy."
        else -> "Lỗi máy chủ (${response.status.value})."
    }
    else -> "Lỗi kết nối."
}

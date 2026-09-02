package com.superin.platform.sdk

import io.ktor.client.plugins.ResponseException
import kotlinx.serialization.SerializationException

/**
 * Maps a Throwable caught around a PlatformHttp call to a short, user-facing Vietnamese
 * message. PlatformHttp sets expectSuccess = true, so any non-2xx response arrives here as a
 * Ktor ResponseException (ClientRequestException for 4xx, ServerResponseException for 5xx) —
 * branch on its HTTP status rather than surfacing the exception's technical message, which
 * looks like "Client request(GET http://.../v1/apps/todo/tasks) invalid: 403 Forbidden. ...".
 *
 * A SerializationException (Ktor's JsonConvertException extends it) is called out separately
 * from the generic connection-error bucket: in a Pydantic -> OpenAPI -> Kotlin codegen
 * pipeline, a response that doesn't match the generated DTO is a distinct and likely failure
 * mode, not a dropped connection, and this sub-project has no logging seam to tell the two
 * apart otherwise.
 *
 * This is intentionally just a status -> message mapping, not an error-handling framework.
 */
fun Throwable.toUserMessage(): String = when (this) {
    is ResponseException -> when (response.status.value) {
        403 -> "Ứng dụng chưa được cài đặt."
        404 -> "Không tìm thấy."
        else -> "Lỗi máy chủ (${response.status.value})."
    }
    is SerializationException -> "Lỗi xử lý dữ liệu từ máy chủ."
    else -> "Lỗi kết nối."
}

package com.superin.platform.sdk

import kotlinx.serialization.SerializationException

/**
 * Maps a Throwable caught around a PlatformHttp call to a short, user-facing
 * Vietnamese message.
 *
 * Branching is on the backend's error `code`, not the HTTP status: one status
 * covers several distinct failures (403 is both "app not installed" and a
 * genuine permission denial; 429 is a rate limit or an exhausted plan quota),
 * so a status-based mapping is guaranteed to show a wrong message eventually.
 *
 * A SerializationException (Ktor's JsonConvertException extends it) stays its
 * own branch: in a Pydantic -> OpenAPI -> Kotlin codegen pipeline, a response
 * that doesn't match the generated DTO is a distinct and likely failure, not a
 * dropped connection.
 *
 * The strings here are hardcoded Vietnamese. Sub-project 2b replaces them with
 * string resources; the `when (code)` structure is what makes that a mechanical
 * change rather than a rewrite.
 */
fun Throwable.toUserMessage(): String = when (this) {
    is ApiException -> when (error.code) {
        "missing_device_id", "unauthorized" -> "Chưa xác định được thiết bị."
        "app_not_installed" -> "Ứng dụng chưa được cài đặt."
        "forbidden" -> "Không có quyền truy cập."
        "unknown_app" -> "Không tìm thấy ứng dụng."
        "task_not_found", "not_found" -> "Không tìm thấy."
        "rate_limited" -> "Bạn đã dùng hết lượt, thử lại sau."
        "invalid_cursor" -> "Danh sách đã thay đổi, hãy tải lại."
        "validation_error", "bad_request" -> "Dữ liệu không hợp lệ."
        "internal_error", "not_ready" -> "Máy chủ đang gặp sự cố."
        else -> "Lỗi máy chủ ($httpStatus)."
    }
    is SerializationException -> "Lỗi xử lý dữ liệu từ máy chủ."
    else -> "Lỗi kết nối."
}

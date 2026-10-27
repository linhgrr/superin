import type { UserMessage } from "./userMessage";

export const UNKNOWN_ERROR_CODE = "unknown_error";

/** The server's error envelope `{"error": {code, params, request_id}}`, thrown (ApiError.kt). */
export class ApiError extends Error {
  constructor(
    readonly code: string,
    readonly status: number,
    readonly params: Record<string, unknown> = {},
    readonly requestId?: string,
  ) {
    super(`${code} (HTTP ${status})`);
  }
  paramString(name: string): string | null {
    const v = this.params[name];
    return v === null || v === undefined || typeof v === "object" ? null : String(v);
  }
}

/** A /v1/chat stream that ended without `done` or `error`: the connection dropped mid-turn. */
export class ChatStreamTruncatedError extends Error {
  constructor() {
    super("Chat stream ended before a done/error event");
  }
}

const SERVER = "superin_error_server";

export function toUserMessage(e: unknown, pluginMessages: Record<string, UserMessage> = {}): UserMessage {
  if (e instanceof ApiError) {
    switch (e.code) {
      case "missing_token": case "invalid_token": case "token_reuse_detected": case "unauthorized":
        return { key: "superin_error_session_expired" };
      case "invalid_google_token": return { key: "superin_error_google_sign_in" };
      case "app_not_installed": return { key: "superin_error_app_not_installed" };
      case "premium_required": return { key: "superin_error_premium_required" };
      case "forbidden": return { key: "superin_error_forbidden" };
      case "unknown_app": return { key: "superin_error_unknown_app" };
      case "not_found": case "conversation_not_found": return { key: "superin_error_not_found" };
      case "rate_limited": return { key: "superin_error_rate_limited" };
      case "quota_exceeded": return { key: "superin_error_quota_exceeded" };
      case "invalid_cursor": return { key: "superin_error_invalid_cursor" };
      case "validation_error": case "bad_request": case "invalid_answer": return { key: "superin_error_invalid_input" };
      case "conflict": return { key: "superin_error_conflict" };
      case "schedule_limit_reached": return { key: "superin_error_schedule_limit" };
      case "schedule_ended": return { key: "superin_error_schedule_ended" };
      case "billing_disabled": return { key: "superin_error_billing_unavailable" };
      case "purchase_already_claimed": return { key: "superin_error_purchase_claimed" };
      case "purchase_verification_failed": return { key: "superin_error_purchase_verification_failed" };
      case "purchase_account_mismatch": return { key: "superin_error_purchase_account_mismatch" };
      case "internal_error": case "not_ready": case "service_unavailable":
        return { key: "superin_error_server_down" };
      case "method_not_allowed": case "http_error": return { key: SERVER, args: [e.status] };
      default: return pluginMessages[e.code] ?? { key: SERVER, args: [e.status] };
    }
  }
  if (e instanceof SyntaxError) return { key: "superin_error_parse" };
  return { key: "superin_error_network" };
}

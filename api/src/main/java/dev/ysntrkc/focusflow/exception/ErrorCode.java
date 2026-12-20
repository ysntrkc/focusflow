package dev.ysntrkc.focusflow.exception;

import java.util.Locale;

enum ErrorCode {
  VALIDATION_FAILED(400, "Validation failed"),
  UNAUTHENTICATED(401, "Unauthenticated"),
  CURRENT_PASSWORD_INCORRECT(403, "Current password incorrect"),
  INSUFFICIENT_SCOPE(403, "Insufficient scope"),
  RESOURCE_NOT_FOUND(404, "Resource not found"),
  CONFLICT(409, "Conflict"),
  OFFLINE_SYNC_REJECTED(422, "Offline sync rejected"),
  INVALID_EXCLUDE(422, "Invalid exclusion"),
  SEGMENT_LIMIT(422, "Segment limit exceeded"),
  DURATION_REQUIRED(422, "Duration is required"),
  FLOW_DURATION(422, "Flow mode does not accept a duration"),
  FLOW_EXTEND(422, "Flow sessions cannot be extended"),
  BUSINESS_RULE_VIOLATION(422, "Business rule violation"),
  RATE_LIMITED(429, "Rate limited"),
  INTERNAL_ERROR(500, "Internal error");

  private final int status;
  private final String title;

  ErrorCode(int status, String title) {
    this.status = status;
    this.title = title;
  }

  int status() {
    return status;
  }

  String title() {
    return title;
  }

  String type() {
    return "https://focusflow.ysntrkc.dev/errors/"
        + name().toLowerCase(Locale.ROOT).replace('_', '-');
  }
}

package dev.ysntrkc.focusflow.exception;

import java.util.Map;

public class ConflictException extends FocusFlowException {
  private final transient Map<String, ?> details;

  public ConflictException(String message) {
    this(message, Map.of());
  }

  public ConflictException(String message, Map<String, ?> details) {
    super(ErrorCode.CONFLICT, message);
    this.details = Map.copyOf(details);
  }

  Map<String, ?> details() {
    return details;
  }
}

package dev.ysntrkc.focusflow.exception;

import java.util.List;
import java.util.Map;

public class FieldViolationException extends FocusFlowException {
  private final transient List<Map<String, String>> errors;

  public FieldViolationException(String field, String message) {
    super(ErrorCode.VALIDATION_FAILED, "Request contains invalid fields");
    this.errors = List.of(Map.of("field", field, "message", message));
  }

  List<Map<String, String>> errors() {
    return errors;
  }
}

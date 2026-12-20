package dev.ysntrkc.focusflow.exception;

public class DurationRequiredException extends BusinessRuleException {
  public DurationRequiredException(String detail) {
    super(ErrorCode.DURATION_REQUIRED, detail);
  }
}

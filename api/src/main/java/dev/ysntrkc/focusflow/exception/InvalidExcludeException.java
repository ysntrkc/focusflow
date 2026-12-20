package dev.ysntrkc.focusflow.exception;

public class InvalidExcludeException extends BusinessRuleException {
  public InvalidExcludeException(String detail) {
    super(ErrorCode.INVALID_EXCLUDE, detail);
  }
}

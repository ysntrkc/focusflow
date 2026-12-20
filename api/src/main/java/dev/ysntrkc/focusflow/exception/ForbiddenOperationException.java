package dev.ysntrkc.focusflow.exception;

public class ForbiddenOperationException extends FocusFlowException {

  public ForbiddenOperationException(String message) {
    super(ErrorCode.INSUFFICIENT_SCOPE, message);
  }
}
